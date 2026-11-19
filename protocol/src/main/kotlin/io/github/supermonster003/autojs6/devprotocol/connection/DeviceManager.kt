package io.github.supermonster003.autojs6.devprotocol.connection

import com.google.gson.JsonObject
import io.github.supermonster003.autojs6.devprotocol.AlreadyConnectedException
import io.github.supermonster003.autojs6.devprotocol.AlreadyConnectingException
import io.github.supermonster003.autojs6.devprotocol.ConnectTimeoutException
import io.github.supermonster003.autojs6.devprotocol.ConnectionClosedException
import io.github.supermonster003.autojs6.devprotocol.DeviceConnectException
import io.github.supermonster003.autojs6.devprotocol.HandshakeRejectedException
import io.github.supermonster003.autojs6.devprotocol.ListenException
import io.github.supermonster003.autojs6.devprotocol.PortInUseException
import io.github.supermonster003.autojs6.devprotocol.unwrapProtocolError
import io.github.supermonster003.autojs6.devprotocol.message.ByeReason
import io.github.supermonster003.autojs6.devprotocol.message.Message
import java.io.IOException
import java.net.BindException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import java.util.concurrent.ScheduledFuture

/** Manager events. Called one at a time, in order, on the runtime's workers; must not block. */
interface DeviceManagerListener {
    fun onAttached(connection: DeviceConnection) {}
    fun onDetached(connection: DeviceConnection, reason: DisconnectReason) {}
    fun onAwaitingApproval(connection: DeviceConnection) {}
    fun onRejected(connection: DeviceConnection, kind: RejectKind, message: String) {}
    fun onLog(connection: DeviceConnection, line: String) {}
    fun onCommand(connection: DeviceConnection, data: JsonObject) {}
    fun onMessage(connection: DeviceConnection, message: Message) {}
    fun onScriptEvent(connection: DeviceConnection, event: io.github.supermonster003.autojs6.devprotocol.message.ScriptEvent) {}
    fun onReconnecting(target: ConnectionTarget, attempt: Int) {}
    fun onReconnected(connection: DeviceConnection, attempts: Int) {}

    /** The reconnect window or attempt limit ran out; reported once per session. */
    fun onReconnectFailed(target: ConnectionTarget, lastError: String, attempts: Int) {}
    fun onReconnectCancelled(target: ConnectionTarget) {}

    /** The listener socket failed after it had started. */
    fun onServerError(error: Throwable) {}

    /** Connections, reconnect sessions or the listener changed. */
    fun onChanged() {}
}

/**
 * The record of connections this side opened, so that they can be restored on startup (P2.3). The plugin persists it;
 * an explicit disconnect (`bye(user)` from either side) forgets the target (protocol.md 5.1).
 */
interface LastConnectionStore {
    fun load(): List<ConnectionTarget>
    fun remember(target: ConnectionTarget)
    fun forget(target: ConnectionTarget)

    companion object {
        val NONE: LastConnectionStore = object : LastConnectionStore {
            override fun load(): List<ConnectionTarget> = emptyList()
            override fun remember(target: ConnectionTarget) {}
            override fun forget(target: ConnectionTarget) {}
        }
    }
}

/** Snapshot of one automatic reconnect loop. */
data class ReconnectSession(
    val target: ConnectionTarget,
    val attempts: Int,
    val startedAt: Long,
    val lastError: String,
    /** Epoch milliseconds of the next attempt; 0 while an attempt runs. */
    val nextAttemptAt: Long,
)

/** Delays of the automatic reconnect (protocol.md 5.2): 1 s, 2 s, 4 s, ... capped at the configured maximum. */
object ReconnectBackoff {
    fun delayMillis(attemptsSoFar: Int, maxDelayMillis: Long): Long {
        val cap = maxOf(100L, maxDelayMillis)
        if (attemptsSoFar >= 30) return cap
        return minOf(1_000L shl attemptsSoFar, cap)
    }
}

/**
 * All AutoJs6 connections of the IDE: listens for devices in client mode, connects to devices in server mode, keeps
 * one connection per device, reconnects after unexpected disconnects and records the last connections.
 * Thread-safe. Close with [dispose].
 */
class DeviceManager(
    private val settings: ConnectionSettings,
    private val hooks: TargetHooks = TargetHooks.NONE,
    private val lastConnections: LastConnectionStore = LastConnectionStore.NONE,
) {
    private val runtime get() = settings.runtime
    private val logger get() = settings.runtime.logger
    private val options get() = settings.optionsProvider()

    private val lock = Any()
    private val listeners = CopyOnWriteArrayList<DeviceManagerListener>()
    private val lane: Executor = runtime.newSerialExecutor()
    private val attached = ArrayList<DeviceConnection>()
    private val connecting = HashSet<String>()
    private val reconnects = LinkedHashMap<String, Session>()
    private var server: ServerSocket? = null

    /** Applied to every incoming device. `null` accepts all devices (tests, "confirm unknown devices" off). */
    @Volatile
    var pairing: PairingHandler? = null

    fun addListener(listener: DeviceManagerListener) {
        listeners.add(listener)
    }

    fun removeListener(listener: DeviceManagerListener) {
        listeners.remove(listener)
    }

    /** Attached connections, oldest first. */
    val connections: List<DeviceConnection> get() = synchronized(lock) { attached.toList() }

    val reconnectSessions: List<ReconnectSession> get() = synchronized(lock) { reconnects.values.map { it.snapshot() } }

    val isReconnecting: Boolean get() = synchronized(lock) { reconnects.isNotEmpty() }

    val listeningPort: Int get() = synchronized(lock) { server?.localPort ?: 0 }

    val isListening: Boolean get() = synchronized(lock) { server?.isClosed == false }

    fun findByTarget(target: ConnectionTarget): DeviceConnection? = synchronized(lock) { attached.firstOrNull { it.target?.key == target.key } }

    fun findByDeviceId(deviceId: String): DeviceConnection? = synchronized(lock) { attached.firstOrNull { it.deviceId == deviceId } }

    /* Listening (AutoJs6 client mode). */

    /**
     * Starts listening on [port] (0 picks a free one) and returns the bound port. Throws [PortInUseException] when the
     * port is taken and [ListenException] for other failures; never leaves a half-open listener behind. Calling it
     * again with the port already in use by this manager returns at once.
     */
    fun startServer(port: Int, host: String? = null): Int {
        synchronized(lock) {
            val current = server
            if (current != null && !current.isClosed) {
                if (current.localPort == port) return port
                stopServerLocked()
            }
        }
        val socket = ServerSocket()
        try {
            val address = if (host == null) InetSocketAddress(port) else InetSocketAddress(InetAddress.getByName(host), port)
            socket.bind(address, 50)
        } catch (e: BindException) {
            closeQuietly(socket)
            throw PortInUseException(port, e)
        } catch (e: IOException) {
            closeQuietly(socket)
            throw ListenException(port, e)
        } catch (e: SecurityException) {
            closeQuietly(socket)
            throw ListenException(port, e)
        }
        synchronized(lock) { server = socket }
        logger.debug("listening on port ${socket.localPort}")
        runtime.newThread("AutoJs6-devconn-accept") { acceptLoop(socket) }.start()
        emitChanged()
        return socket.localPort
    }

    fun stopServer() {
        val stopped = synchronized(lock) { stopServerLocked() }
        if (stopped) emitChanged()
    }

    private fun stopServerLocked(): Boolean {
        val current = server ?: return false
        server = null
        closeQuietly(current)
        return true
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (!socket.isClosed) {
            val client = try {
                socket.accept()
            } catch (e: IOException) {
                if (!socket.isClosed) {
                    logger.warn("listener failed", e)
                    emit { it.onServerError(e) }
                    synchronized(lock) { if (server === socket) server = null }
                    closeQuietly(socket)
                    emitChanged()
                }
                return
            }
            try {
                configure(client)
                val connection = DeviceConnection(client, ConnectionType.CLIENT_LAN, null, null, settings, pairing)
                track(connection, null)
                connection.start()
            } catch (e: IOException) {
                logger.warn("cannot set up incoming connection", e)
                closeQuietly(client)
            }
        }
    }

    /* Connecting (AutoJs6 server mode). */

    /**
     * Connects to [target] and completes once the hello was exchanged. A manual call cancels a reconnect loop for the
     * same target. Fails with [AlreadyConnectedException], [AlreadyConnectingException], [DeviceConnectException]
     * ([ConnectTimeoutException]), [HandshakeRejectedException] or [ConnectionClosedException].
     */
    fun connect(target: ConnectionTarget): CompletableFuture<DeviceConnection> = connect(target, fromReconnect = false)

    private fun connect(target: ConnectionTarget, fromReconnect: Boolean): CompletableFuture<DeviceConnection> {
        val key = target.key
        synchronized(lock) {
            attached.firstOrNull { it.target?.key == key }?.let { return CompletableFuture.failedFuture(AlreadyConnectedException(it)) }
            if (!connecting.add(key)) return CompletableFuture.failedFuture(AlreadyConnectingException(key))
        }
        if (!fromReconnect) cancelReconnect(key)
        val result = CompletableFuture<DeviceConnection>()
        runtime.execute {
            try {
                val endpoint = hooks.prepare(target)
                val socket = openSocket(target, endpoint)
                val connection = DeviceConnection(socket, target.type, target, endpoint, settings, null)
                track(connection, result)
                connection.start()
            } catch (e: Throwable) {
                result.completeExceptionally(e)
            }
        }
        result.whenComplete { _, _ -> synchronized(lock) { connecting.remove(key) } }
        return result
    }

    private fun openSocket(target: ConnectionTarget, endpoint: Endpoint): Socket {
        val description = endpoint.toString()
        val timeout = options.connectTimeoutMillis
        val address = try {
            InetSocketAddress(InetAddress.getByName(endpoint.host), endpoint.port)
        } catch (e: UnknownHostException) {
            throw DeviceConnectException(description, "Unknown host: ${endpoint.host}", e)
        }
        val socket = Socket()
        try {
            socket.connect(address, timeout.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt())
            configure(socket)
            return socket
        } catch (e: SocketTimeoutException) {
            closeQuietly(socket)
            throw ConnectTimeoutException(description, timeout)
        } catch (e: IOException) {
            closeQuietly(socket)
            throw DeviceConnectException(description, "Cannot connect to ${target.describe()}: ${e.message}", e)
        }
    }

    private fun configure(socket: Socket) {
        socket.tcpNoDelay = true
        socket.keepAlive = true
        // Keep-alive probes after 10 s idle like the VSCode extension, where the JDK supports it.
        try {
            val option = jdk.net.ExtendedSocketOptions.TCP_KEEPIDLE
            if (socket.supportedOptions().contains(option)) socket.setOption(option, 10)
        } catch (e: Throwable) {
            // Not supported on this platform.
        }
    }

    /** Wires a new connection into the manager before it starts reading. */
    private fun track(connection: DeviceConnection, result: CompletableFuture<DeviceConnection>?) {
        connection.addListener(object : ConnectionListener {
            override fun onAttached(connection: DeviceConnection) {
                attach(connection)
                result?.complete(connection)
            }

            override fun onAwaitingApproval(connection: DeviceConnection) = emit { it.onAwaitingApproval(connection) }

            override fun onRejected(connection: DeviceConnection, kind: RejectKind, message: String) {
                emit { it.onRejected(connection, kind, message) }
                result?.completeExceptionally(HandshakeRejectedException(kind, message))
            }

            override fun onLog(connection: DeviceConnection, line: String) = emit { it.onLog(connection, line) }

            override fun onCommand(connection: DeviceConnection, data: JsonObject) = emit { it.onCommand(connection, data) }

            override fun onMessage(connection: DeviceConnection, message: Message) = emit { it.onMessage(connection, message) }

            override fun onScriptEvent(connection: DeviceConnection, event: io.github.supermonster003.autojs6.devprotocol.message.ScriptEvent) =
                emit { it.onScriptEvent(connection, event) }

            override fun onDisconnected(connection: DeviceConnection, reason: DisconnectReason) {
                result?.completeExceptionally(ConnectionClosedException(reason))
                detach(connection, reason)
            }
        })
    }

    private fun attach(connection: DeviceConnection) {
        val stale: DeviceConnection?
        synchronized(lock) {
            if (!connection.isOpen) return
            // One connection per device: a new connection of the same device replaces the old one (protocol.md 5.1).
            stale = attached.firstOrNull { it !== connection && it.deviceId == connection.deviceId }
            if (stale != null) attached.remove(stale)
            attached.add(connection)
        }
        stale?.disconnect(ByeReason.REPLACED)
        connection.target?.let { lastConnections.remember(it) }
        logger.debug("attached: $connection")
        emit { it.onAttached(connection) }
        emitChanged()
    }

    private fun detach(connection: DeviceConnection, reason: DisconnectReason) {
        val wasAttached = synchronized(lock) { attached.remove(connection) }
        val target = connection.target
        if (target != null) {
            connection.endpoint?.let { endpoint -> runtime.runGuarded("target cleanup") { hooks.cleanup(target, endpoint) } }
            // An explicit disconnect on either side also means "do not restore it on startup".
            if (isExplicitUserClose(reason)) lastConnections.forget(target)
        }
        if (wasAttached) {
            emit { it.onDetached(connection, reason) }
            emitChanged()
        }
        if (wasAttached && shouldReconnect(connection, reason)) {
            startReconnect(target!!, reason.description)
        }
    }

    private fun isExplicitUserClose(reason: DisconnectReason): Boolean =
        (reason is DisconnectReason.Local && reason.reason == ByeReason.USER) ||
            (reason is DisconnectReason.PeerBye && reason.byeReason == ByeReason.USER)

    /** Whether [reason] ending [connection] is followed by automatic reconnection (protocol.md 5.2). */
    fun shouldReconnect(connection: DeviceConnection, reason: DisconnectReason): Boolean {
        if (connection.target == null || connection.type.isIncoming) return false
        if (connection.isClosedByUs) return false
        if (!reason.allowsReconnect) return false
        return options.autoReconnect
    }

    /* Reconnecting. */

    /**
     * Starts (or keeps) a reconnect loop for [target]. [immediate] makes the first attempt at once, which restoring
     * connections on startup and "retry" need.
     */
    fun startReconnect(target: ConnectionTarget, cause: String = "", immediate: Boolean = false): ReconnectSession {
        val session: Session
        synchronized(lock) {
            reconnects[target.key]?.let { return it.snapshot() }
            session = Session(target, System.currentTimeMillis(), cause)
            reconnects[target.key] = session
        }
        emitChanged()
        scheduleAttempt(session, if (immediate) 0L else null)
        return session.snapshot()
    }

    /** Restores the recorded connections (IDE startup, roadmap P2.3). */
    fun restoreLastConnections(): List<ReconnectSession> = lastConnections.load().map { startReconnect(it, "restore", immediate = true) }

    /** Skips the pending delay of the session for [key] and tries now. */
    fun retryNow(key: String): Boolean {
        val session = synchronized(lock) { reconnects[key] } ?: return false
        synchronized(session) {
            if (!session.active || session.timer == null) return false
            session.timer?.cancel(false)
            session.timer = null
        }
        attempt(session)
        return true
    }

    /** Cancels the reconnect loop for [key], or every loop when [key] is `null`. */
    fun cancelReconnect(key: String? = null) {
        val cancelled = synchronized(lock) {
            val keys = if (key == null) reconnects.keys.toList() else listOfNotNull(key.takeIf { reconnects.containsKey(it) })
            keys.mapNotNull { reconnects.remove(it) }
        }
        cancelled.forEach { session ->
            synchronized(session) {
                session.active = false
                session.timer?.cancel(false)
                session.timer = null
            }
            emit { it.onReconnectCancelled(session.target) }
        }
        if (cancelled.isNotEmpty()) emitChanged()
    }

    private fun scheduleAttempt(session: Session, delayOverride: Long?) {
        val current = options
        val delay = delayOverride ?: ReconnectBackoff.delayMillis(session.attempts, current.reconnectMaxDelayMillis)
        synchronized(session) {
            if (!session.active) return
            if (current.maxReconnectAttempts > 0 && session.attempts >= current.maxReconnectAttempts) {
                finishReconnect(session, null)
                return
            }
            if (current.reconnectTimeoutMillis > 0 && System.currentTimeMillis() + delay - session.startedAt > current.reconnectTimeoutMillis) {
                finishReconnect(session, null)
                return
            }
            session.nextAttemptAt = System.currentTimeMillis() + delay
            logger.debug("reconnect #${session.attempts + 1} to ${session.target.key} in $delay ms")
            session.timer = runtime.schedule(delay) {
                synchronized(session) { session.timer = null }
                attempt(session)
            }
        }
    }

    private fun attempt(session: Session) {
        val number = synchronized(session) {
            if (!session.active) return
            session.attempts += 1
            session.nextAttemptAt = 0
            session.attempts
        }
        emit { it.onReconnecting(session.target, number) }
        connect(session.target, fromReconnect = true).whenComplete { connection, error ->
            if (error == null) {
                finishReconnect(session, connection)
            } else {
                val cause = unwrapProtocolError(error)
                synchronized(session) { session.lastError = cause.message ?: cause.javaClass.simpleName }
                logger.debug("reconnect #$number to ${session.target.key} failed: ${session.lastError}")
                val permanent = cause is HandshakeRejectedException && cause.kind == RejectKind.VERSION
                if (permanent) finishReconnect(session, null) else scheduleAttempt(session, null)
            }
        }
    }

    private fun finishReconnect(session: Session, connection: DeviceConnection?) {
        val removed = synchronized(lock) {
            synchronized(session) {
                if (!session.active) return
                session.active = false
                session.timer?.cancel(false)
                session.timer = null
            }
            reconnects.remove(session.target.key, session)
        }
        if (!removed) return
        if (connection != null) {
            logger.debug("reconnected to ${session.target.key} after ${session.attempts} attempt(s)")
            emit { it.onReconnected(connection, session.attempts) }
        } else {
            logger.warn("giving up reconnecting to ${session.target.key} after ${session.attempts} attempt(s): ${session.lastError}")
            emit { it.onReconnectFailed(session.target, session.lastError, session.attempts) }
        }
        emitChanged()
    }

    /* Closing. */

    /** Closes every connection and stops reconnecting; [ByeReason.USER] also tells the devices not to reconnect. */
    fun disconnectAll(reason: ByeReason = ByeReason.USER) {
        cancelReconnect()
        val all = synchronized(lock) { attached.toList() }
        all.forEach { it.disconnect(reason) }
    }

    /** IDE shutdown: `bye(shutdown)` to every device (they may reconnect later), stop listening. */
    fun dispose() {
        disconnectAll(ByeReason.SHUTDOWN)
        stopServer()
    }

    private fun emit(event: (DeviceManagerListener) -> Unit) {
        lane.execute { listeners.forEach { listener -> runtime.runGuarded("manager listener") { event(listener) } } }
    }

    private fun emitChanged() = emit { it.onChanged() }

    private class Session(val target: ConnectionTarget, val startedAt: Long, var lastError: String) {
        var attempts = 0
        var nextAttemptAt = 0L
        var active = true
        var timer: ScheduledFuture<*>? = null

        fun snapshot(): ReconnectSession = synchronized(this) { ReconnectSession(target, attempts, startedAt, lastError, nextAttemptAt) }
    }

    private companion object {
        fun closeQuietly(closeable: AutoCloseable) {
            try {
                closeable.close()
            } catch (e: Exception) {
                // Ignored.
            }
        }
    }
}
