package io.github.supermonster003.autojs6.devprotocol.debug

import com.google.gson.JsonObject
import io.github.supermonster003.autojs6.devprotocol.ProtocolRuntime
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/** [DapUpstream] over TCP to the DAP port of 3-Probe Debugger (ADB forward, LAN, or a manual host and port). */
class TcpUpstream private constructor(
    private val socket: Socket,
    override val description: String,
    private val texts: DebugTexts,
    private val log: (String) -> Unit,
) : DapUpstream {

    private val closed = AtomicBoolean()
    private val output = BufferedOutputStream(socket.getOutputStream())

    @Volatile
    private var closedLocally = false

    @Volatile
    private var sink: DapUpstream.Sink? = null

    override val isClosed: Boolean get() = closed.get()

    override fun start(sink: DapUpstream.Sink) {
        this.sink = sink
        thread(name = "AutoJs6 DAP upstream ($description)", isDaemon = true) {
            var reason = texts.peerClosed()
            try {
                val reader = DapReader(BufferedInputStream(socket.getInputStream()))
                while (true) {
                    val message = reader.read() ?: break
                    sink.onMessage(message, reader.lastSize)
                }
            } catch (e: IOException) {
                reason = e.message ?: e.javaClass.simpleName
            } catch (e: RuntimeException) {
                log("[dap] upstream reader of $description failed: $e")
                reason = e.message ?: e.javaClass.simpleName
            }
            end(if (closedLocally) null else reason)
        }
    }

    override fun send(message: JsonObject) {
        if (closed.get()) throw IOException(texts.connectionClosed())
        val bytes = DapWire.encode(message)
        synchronized(output) {
            output.write(bytes)
            output.flush()
        }
    }

    override fun close() {
        closedLocally = true
        end(null)
    }

    private fun end(reason: String?) {
        if (!closed.compareAndSet(false, true)) return
        try {
            socket.close()
        } catch (e: IOException) {
            // Already gone.
        }
        sink?.onClosed(reason)
    }

    companion object {
        /** VSCode extension `createAdapter`: 8 s to reach the DAP port. */
        const val CONNECT_TIMEOUT_MILLIS: Int = 8_000

        /** Connects to [host]:[port]; throws [IOException] when the port cannot be reached in [timeoutMillis]. */
        fun connect(
            host: String,
            port: Int,
            texts: DebugTexts = DebugTexts.ENGLISH,
            log: (String) -> Unit = {},
            timeoutMillis: Int = CONNECT_TIMEOUT_MILLIS,
        ): TcpUpstream {
            val socket = Socket()
            try {
                socket.tcpNoDelay = true
                socket.connect(InetSocketAddress(host, port), timeoutMillis)
            } catch (e: IOException) {
                try {
                    socket.close()
                } catch (ignored: IOException) {
                }
                throw e
            }
            return TcpUpstream(socket, "tcp $host:$port", texts, log)
        }
    }
}

/**
 * What the plugin does with the messages of one relayed session (VSCode extension `ForwardingDebugAdapter` options):
 * path rewriting, pairing keys, the pairing prompt. Hooks run on reader threads and must not block.
 */
interface DapSessionHooks {
    /** Changes a message from the IDE before it goes to 3-Probe Debugger. */
    fun toAdapter(message: JsonObject) {}

    /** Changes a message from 3-Probe Debugger before it reaches the IDE. */
    fun toClient(message: JsonObject) {}

    /** Sees (and may change) a message from the IDE right before it is sent, after [toAdapter]. */
    fun beforeSend(message: JsonObject) {}

    /** Returns `true` to keep a message from 3-Probe Debugger away from the IDE (and from the DAP trace). */
    fun consume(message: JsonObject): Boolean = false

    /** Sees every message from 3-Probe Debugger that reaches the IDE. */
    fun observe(message: JsonObject) {}

    /** The upstream ended (either side). Called once. */
    fun onEnd() {}

    companion object {
        val NONE: DapSessionHooks = object : DapSessionHooks {}
    }
}

/**
 * Forwards one DAP session between the IDE and an upstream (VSCode extension `ForwardingDebugAdapter`): requests the
 * upstream never answered are answered locally when it ends, and the IDE always gets a `terminated` event.
 *
 * [childLaunchAsAttach]: LSP4IJ starts child sessions in the mode of their parent and so sends `launch` for a
 * `startDebugging` configuration that names a target; such a `launch` goes upstream as `attach` and its response comes
 * back as `launch` (3-Probe P9.2 item 2, T221). The arguments of a child session's `launch` / `attach` get their whole
 * numbers back as integers ([DebugConfigs.wholeNumbers]).
 *
 * [trace] gets one line per message: its type, command or event name and sequence numbers, never its arguments or body.
 */
class DapForwarder(
    private val upstream: DapUpstream,
    private val hooks: DapSessionHooks,
    private val texts: DebugTexts,
    private val log: (String) -> Unit,
    private val toIde: (JsonObject) -> Unit,
    private val childLaunchAsAttach: Boolean = false,
    private val trace: (String) -> Unit = {},
) {
    private val localSeq = AtomicLong(LOCAL_SEQ_START)
    private val pending = ConcurrentHashMap<Long, JsonObject>()
    private val launchesSentAsAttach: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    @Volatile
    private var transportClosed = false

    @Volatile
    private var disposed = false

    @Volatile
    var terminatedSent: Boolean = false
        private set

    /**
     * The adapter refused `launch` / `attach` (T310): the session never started, the IDE already has the reason, so the
     * end of the connection that follows is not reported as a lost connection.
     */
    @Volatile
    private var startRefused = false

    val isUpstreamClosed: Boolean get() = transportClosed

    /** Starts the upstream; [onUpstreamClosed] runs after the IDE got its final messages. */
    fun start(onUpstreamClosed: () -> Unit = {}) {
        upstream.start(object : DapUpstream.Sink {
            override fun onMessage(message: JsonObject, bytes: Int) {
                try {
                    fromAdapter(message)
                } catch (e: RuntimeException) {
                    log("[dap] dropped ${DapWire.describe(message, bytes)}: $e")
                }
            }

            override fun onClosed(reason: String?) {
                onTransportClosed(reason)
                onUpstreamClosed()
            }
        })
    }

    /** A message from the IDE. */
    fun fromIde(message: JsonObject) {
        val request = if (Dap.isRequest(message)) stub(message) else null
        if (transportClosed) {
            request?.let { answerLocally(it) }
            return
        }
        if (childLaunchAsAttach && DebugConfigs.isChildLaunch(message)) {
            message.addProperty("command", "attach")
            Dap.seq(message)?.let { launchesSentAsAttach.add(it) }
        }
        if (childLaunchAsAttach && (Dap.isRequest(message, "launch") || Dap.isRequest(message, "attach"))) {
            Dap.arguments(message)?.let { message.add("arguments", DebugConfigs.wholeNumbers(it)) }
        }
        trace("ide > ${DapWire.describe(message)}")
        hooks.toAdapter(message)
        hooks.beforeSend(message)
        val seq = request?.let { Dap.seq(it) }
        if (seq != null) pending[seq] = request
        try {
            upstream.send(message)
        } catch (e: IOException) {
            log("[dap] cannot send ${DapWire.describe(message)} to ${upstream.description}: ${e.message}")
            if (seq != null && pending.remove(seq) != null) respond(request, e.message ?: texts.connectionClosed())
            return
        }
        // The upstream may have ended between the check above and the send.
        if (transportClosed && seq != null) pending.remove(seq)?.let { answerLocally(it) }
    }

    private fun fromAdapter(message: JsonObject) {
        if (disposed) return
        trace("adapter > ${DapWire.describe(message)}")
        if (Dap.isResponse(message)) {
            Dap.requestSeq(message)?.let { seq ->
                pending.remove(seq)
                if (launchesSentAsAttach.remove(seq)) message.addProperty("command", "launch")
            }
        }
        if (Dap.isResponse(message) && message["success"]?.takeIf { it.isJsonPrimitive }?.asBoolean == false) {
            val command = Dap.command(message)
            if (command == "launch" || command == "attach") startRefused = true
        }
        hooks.toClient(message)
        if (Dap.isEvent(message, "terminated")) terminatedSent = true
        if (hooks.consume(message)) return
        hooks.observe(message)
        toIde(message)
    }

    private fun onTransportClosed(reason: String?) {
        transportClosed = true
        try {
            hooks.onEnd()
        } catch (e: RuntimeException) {
            log("[dap] onEnd failed: $e")
        }
        if (disposed) return
        if (!terminatedSent && !startRefused && reason != null) toIde(Dap.output(nextSeq(), "important", texts.connectionEnded(reason)))
        // LSP4IJ waits for its `disconnect` response, so requests are answered even after `terminated`.
        for (seq in pending.keys.toList()) pending.remove(seq)?.let { answerLocally(it) }
        if (!terminatedSent) {
            terminatedSent = true
            toIde(Dap.event(nextSeq(), "terminated", JsonObject()))
        }
    }

    private fun answerLocally(request: JsonObject) {
        when (Dap.command(request)) {
            "disconnect", "terminate" -> respond(request, null)
            else -> respond(request, texts.connectionClosed())
        }
    }

    private fun respond(request: JsonObject, error: String?) {
        toIde(Dap.response(nextSeq(), request, error))
    }

    private fun nextSeq(): Long = localSeq.getAndIncrement()

    /** The IDE side ended: closes the upstream without telling the IDE anything more. */
    fun dispose() {
        disposed = true
        upstream.close()
    }

    companion object {
        /** Sequence numbers of messages made up by the relay, far above those of 3-Probe Debugger. */
        const val LOCAL_SEQ_START: Long = 1_000_000_000L

        /** `seq` and `command` of a request (enough to answer it), without its arguments. */
        private fun stub(request: JsonObject): JsonObject = JsonObject().apply {
            request["seq"]?.let { add("seq", it) }
            addProperty("command", Dap.command(request) ?: "")
        }
    }
}

/** The upstream and hooks of one IDE connection of a [DapRelayServer]. */
class DapRelaySession(val upstream: DapUpstream, val hooks: DapSessionHooks = DapSessionHooks.NONE)

/** Why the session of an IDE connection cannot start; [message] reaches the person (debug console, failed responses). */
class DapRelayRefusedException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * The loopback relay of the IDE (3-Probe P9.2 item 2): LSP4IJ connects to `127.0.0.1:<port>` of the session, the relay
 * forwards to 3-Probe Debugger over TCP or the development connection tunnel, and adds what LSP4IJ cannot do (pairing
 * keys, path rewriting, child sessions).
 *
 * - An IDE connection becomes a session with its first message, so the readiness probe of LSP4IJ (connect, close) is not
 *   one. The first session is the main one (index 0); later ones are child sessions (`startDebugging`).
 * - [connector] opens the upstream of a session on the connection's thread; until it returns, the IDE's messages wait in
 *   the socket. When it throws, the requests of that connection fail with its message and the IDE gets `terminated`.
 * - [onFinished] runs once: when the last session ended, when no session started within [unclaimedMillis] (VSCode
 *   `newResourceKey`), or on [close]. The relay stops listening then.
 */
class DapRelayServer(
    private val runtime: ProtocolRuntime,
    private val connector: (index: Int) -> DapRelaySession,
    private val texts: DebugTexts = DebugTexts.ENGLISH,
    private val log: (String) -> Unit = {},
    private val unclaimedMillis: Long = UNCLAIMED_MILLIS,
    private val onFinished: () -> Unit = {},
) : Closeable {

    private val server = ServerSocket(0, 16, InetAddress.getByName(HOST))
    private val sessionCount = AtomicInteger()
    private val activeCount = AtomicInteger()
    private val finished = AtomicBoolean()
    private val sockets: MutableSet<Socket> = ConcurrentHashMap.newKeySet()
    private val forwarders: MutableSet<DapForwarder> = ConcurrentHashMap.newKeySet()

    @Volatile
    private var unclaimedTimer: ScheduledFuture<*>? = null

    val host: String get() = HOST
    val port: Int = server.localPort

    /** Number of sessions started so far. */
    val sessions: Int get() = sessionCount.get()

    val isFinished: Boolean get() = finished.get()

    init {
        unclaimedTimer = runtime.schedule(unclaimedMillis) {
            if (sessionCount.get() == 0) {
                log("[dap] relay $port: no session within $unclaimedMillis ms")
                finish()
            }
        }
        thread(name = "AutoJs6 DAP relay $port", isDaemon = true) { acceptLoop() }
    }

    private fun acceptLoop() {
        while (!finished.get()) {
            val socket = try {
                server.accept()
            } catch (e: IOException) {
                if (!finished.get()) log("[dap] relay $port stopped accepting: ${e.message}")
                break
            }
            sockets.add(socket)
            if (finished.get()) {
                closeQuietly(socket)
                break
            }
            thread(name = "AutoJs6 DAP relay $port connection", isDaemon = true) { serve(socket) }
        }
    }

    private fun serve(socket: Socket) {
        val ideOpen = AtomicBoolean(true)
        val writeLock = Any()
        var counted = false
        var forwarder: DapForwarder? = null
        try {
            socket.tcpNoDelay = true
            val output = BufferedOutputStream(socket.getOutputStream())
            val toIde: (JsonObject) -> Unit = toIde@{ message ->
                if (!ideOpen.get()) return@toIde
                try {
                    val bytes = DapWire.encode(message)
                    synchronized(writeLock) {
                        output.write(bytes)
                        output.flush()
                    }
                } catch (e: IOException) {
                    if (ideOpen.compareAndSet(true, false)) {
                        log("[dap] relay $port: cannot write to the IDE: ${e.message}")
                        closeQuietly(socket)
                    }
                }
            }
            val reader = DapReader(BufferedInputStream(socket.getInputStream()))
            val first = try {
                reader.read()
            } catch (e: IOException) {
                null
            } ?: return
            if (finished.get()) return
            counted = true
            activeCount.incrementAndGet()
            val index = sessionCount.getAndIncrement()
            unclaimedTimer?.cancel(false)
            log("[dap] relay $port: session $index started")
            val session = try {
                connector(index)
            } catch (e: Exception) {
                val reason = e.message ?: e.javaClass.simpleName
                log("[dap] relay $port: session $index refused: $reason")
                refuse(reader, first, reason, toIde, socket)
                return
            }
            val current = DapForwarder(session.upstream, session.hooks, texts, log, toIde, childLaunchAsAttach = index > 0) {
                log("[dap] relay $port session $index: $it")
            }
            forwarder = current
            forwarders.add(current)
            current.start { closeLater(socket) }
            current.fromIde(first)
            while (true) {
                val message = reader.read() ?: break
                current.fromIde(message)
            }
        } catch (e: SocketException) {
            // The IDE or close() closed the socket.
        } catch (e: IOException) {
            log("[dap] relay $port: IDE connection failed: ${e.message}")
        } catch (e: RuntimeException) {
            log("[dap] relay $port: IDE connection failed: $e")
        } finally {
            ideOpen.set(false)
            forwarder?.let {
                forwarders.remove(it)
                it.dispose()
            }
            closeQuietly(socket)
            sockets.remove(socket)
            if (counted && activeCount.decrementAndGet() == 0) finish()
        }
    }

    /** Answers the requests of a connection whose session could not start, then ends it. */
    private fun refuse(reader: DapReader, first: JsonObject, reason: String, toIde: (JsonObject) -> Unit, socket: Socket) {
        val seq = AtomicLong(DapForwarder.LOCAL_SEQ_START)
        var terminated = false
        fun answer(message: JsonObject) {
            if (!Dap.isRequest(message)) return
            val command = Dap.command(message)
            val error = if (command == "disconnect" || command == "terminate") null else reason
            toIde(Dap.response(seq.getAndIncrement(), message, error))
            if (!terminated) {
                terminated = true
                toIde(Dap.event(seq.getAndIncrement(), "terminated", JsonObject()))
            }
        }
        toIde(Dap.output(seq.getAndIncrement(), "important", "AutoJs6: $reason\n"))
        answer(first)
        closeLater(socket)
        while (true) {
            val message = try {
                reader.read()
            } catch (e: IOException) {
                null
            } ?: break
            answer(message)
        }
    }

    /** Closes an IDE connection that the IDE keeps open after the session ended. */
    private fun closeLater(socket: Socket) {
        runtime.schedule(LINGER_MILLIS) { closeQuietly(socket) }
    }

    private fun finish() {
        if (!finished.compareAndSet(false, true)) return
        unclaimedTimer?.cancel(false)
        closeQuietly(server)
        try {
            onFinished()
        } catch (e: RuntimeException) {
            log("[dap] relay $port: onFinished failed: $e")
        }
    }

    /** Ends every session (the IDE gets nothing more) and stops the relay. */
    override fun close() {
        for (forwarder in forwarders.toList()) forwarder.dispose()
        for (socket in sockets.toList()) closeQuietly(socket)
        finish()
    }

    private fun closeQuietly(closeable: Closeable) {
        try {
            closeable.close()
        } catch (e: IOException) {
            // Ignored.
        }
    }

    companion object {
        const val HOST: String = "127.0.0.1"

        /** VSCode extension `newResourceKey`: resources of a session nobody started are released after 60 s. */
        const val UNCLAIMED_MILLIS: Long = 60_000L

        /** How long an IDE connection may stay open after its session ended. */
        const val LINGER_MILLIS: Long = 30_000L
    }
}
