package io.github.supermonster003.autojs6.jetbrains.connection

import com.intellij.openapi.Disposable
import com.intellij.ide.ActivityTracker
import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ApplicationNamesInfo
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.ControlFlowException
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.util.Disposer
import com.intellij.util.messages.Topic
import io.github.supermonster003.autojs6.devprotocol.ListenException
import io.github.supermonster003.autojs6.devprotocol.PortInUseException
import io.github.supermonster003.autojs6.devprotocol.ProtocolLogger
import io.github.supermonster003.autojs6.devprotocol.ProtocolRuntime
import io.github.supermonster003.autojs6.devprotocol.adb.AdbForwardHooks
import io.github.supermonster003.autojs6.devprotocol.connection.ClientIdentity
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionSettings
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionTarget
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionType
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceManager
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceManagerListener
import io.github.supermonster003.autojs6.devprotocol.connection.DisconnectReason
import io.github.supermonster003.autojs6.devprotocol.connection.HandshakeTexts
import io.github.supermonster003.autojs6.devprotocol.connection.RejectKind
import io.github.supermonster003.autojs6.devprotocol.message.ByeReason
import io.github.supermonster003.autojs6.devprotocol.message.DeviceHello
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Plugin
import io.github.supermonster003.autojs6.jetbrains.settings.AutoJs6Settings
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.jetbrains.annotations.TestOnly

/**
 * The AutoJs6 connections of the IDE process (P2.1, T4): one [ProtocolRuntime] and one [DeviceManager] shared by all
 * project windows, the listener on 6347 for AutoJs6 client mode (T8), ADB forwards (P2.4), pairing (P2.7) and the
 * restore of the connections this IDE opened (P2.3). Disposed with the application: every device gets `bye(shutdown)`
 * (they may reconnect to the next IDE session) before the runtime stops.
 *
 * Events: [TOPIC] (`devicesChanged`, on any thread) for views that only redraw; [addListener] for consumers that need
 * the individual protocol events (logs in P3.4).
 */
@Service(Service.Level.APP)
class AutoJs6DeviceService : Disposable {

    private val settings get() = AutoJs6Settings.getInstance()
    private val store get() = AutoJs6ConnectionStore.getInstance()

    val runtime: ProtocolRuntime = ProtocolRuntime(IdeProtocolLogger)

    val manager: DeviceManager = DeviceManager(
        ConnectionSettings(runtime, identity(), { settings.connectionOptions() }, LocalizedHandshakeTexts),
        AdbForwardHooks(AutoJs6AdbService.getInstance().adb, devicePort = { settings.clientPort }),
        AutoJs6ConnectionStore.getInstance(),
    )

    private val started = AtomicBoolean(false)

    /** Last listening failure, shown by the views (`null` while listening or before the first attempt). */
    @Volatile
    var listenError: Throwable? = null
        private set

    init {
        manager.pairing = AutoJs6PairingService.getInstance()
        manager.addListener(ServiceEvents())
        val connection = ApplicationManager.getApplication().messageBus.connect(this)
        connection.subscribe(AutoJs6Settings.TOPIC, AutoJs6Settings.Listener { old, new ->
            // "Listen for devices" switched or the port changed: restart, or stop when switched off.
            if (old.serverPort != new.serverPort || old.listenOnStartup != new.listenOnStartup) {
                if (new.listenOnStartup) startListening(notify = true) else stopListening()
            }
        })
    }

    /**
     * First project opened (T8): start listening and restore the connections recorded when the IDE last closed. Runs
     * once per IDE session; later projects share the same connections.
     */
    fun ensureStarted() {
        if (!started.compareAndSet(false, true)) return
        if (settings.state.listenOnStartup) startListening(notify = true)
        if (settings.state.restoreOnStartup) manager.restoreLastConnections()
    }

    /** (Re)starts the listener on the configured port; a taken port only produces a notification (T8). */
    fun startListening(notify: Boolean): Boolean {
        val port = settings.serverPort
        return try {
            manager.startServer(port)
            listenError = null
            fireChanged()
            true
        } catch (e: PortInUseException) {
            onListenFailed(e, notify)
        } catch (e: ListenException) {
            onListenFailed(e, notify)
        }
    }

    private fun onListenFailed(error: Throwable, notify: Boolean): Boolean {
        LOG.info("cannot listen on ${settings.serverPort}: ${error.message}")
        listenError = error
        if (notify) ConnectionNotifications.listenFailed(error)
        fireChanged()
        return false
    }

    fun stopListening() {
        manager.stopServer()
        fireChanged()
    }

    val connections: List<DeviceConnection> get() = manager.connections

    /** Connections waiting for the person to allow them (P2.7). */
    val awaitingApproval: List<DeviceConnection> get() = AutoJs6PairingService.getInstance().pending()

    /** Connects to [target]; the future completes after the hello. */
    fun connect(target: ConnectionTarget): CompletableFuture<DeviceConnection> = manager.connect(target)

    /** Disconnects everything on purpose: devices do not reconnect and nothing is restored on the next start. */
    fun disconnectAll(): Pair<Int, Int> {
        val devices = manager.connections
        val sessions = manager.reconnectSessions
        devices.mapNotNull { it.target }.forEach { store.forget(it) }
        sessions.forEach { store.forget(it.target) }
        manager.disconnectAll(ByeReason.USER)
        return devices.size to sessions.size
    }

    /** Targets recorded for restoring that are neither connected nor reconnecting. */
    fun restorableTargets(): List<ConnectionTarget> {
        val busy = (manager.connections.mapNotNull { it.target?.key } + manager.reconnectSessions.map { it.target.key }).toSet()
        return store.load().filterNot { it.key in busy }
    }

    /** Retries running reconnect loops now, or restores the recorded targets (VSCode extension `reconnect`). */
    fun reconnect(): List<ConnectionTarget> {
        val sessions = manager.reconnectSessions
        if (sessions.isNotEmpty()) {
            sessions.forEach { manager.retryNow(it.target.key) }
            return sessions.map { it.target }
        }
        return restorableTargets().onEach { manager.startReconnect(it, "manual restore", immediate = true) }
    }

    fun addListener(listener: DeviceManagerListener, parent: Disposable) {
        manager.addListener(listener)
        Disposer.register(parent) { manager.removeListener(listener) }
    }

    fun fireChanged() {
        // Connections still close while the IDE exits (dispose below); the application's message bus is gone by then (T189).
        val app = ApplicationManager.getApplication() ?: return
        if (app.isDisposed) return
        app.messageBus.syncPublisher(TOPIC).devicesChanged()
        // Toolbars (the target selector, the run buttons) update on activity only: a device that connects, drops or is
        // disconnected from a menu would show there only after the next mouse move (E4 3.8, T191).
        ActivityTracker.getInstance().inc()
    }

    override fun dispose() {
        val open = manager.connections
        manager.dispose()
        // Let the writer threads flush `bye(shutdown)` before the runtime stops (the device then shows a normal close).
        try {
            CompletableFuture.allOf(*open.map { it.closeFuture }.toTypedArray()).get(SHUTDOWN_WAIT_MILLIS, TimeUnit.MILLISECONDS)
        } catch (e: Exception) {
            LOG.debug("connections still open at shutdown: ${e.message}")
        }
        runtime.close()
    }

    /** Notifications and history for the protocol events; views only listen to [TOPIC]. */
    private inner class ServiceEvents : DeviceManagerListener {
        override fun onAttached(connection: DeviceConnection) {
            // Address history of the LAN connect dialog (VSCode extension `rememberIp`); ADB targets are not addresses.
            when (connection.type) {
                ConnectionType.CLIENT_LAN -> store.rememberAddress(connection.remoteAddress)
                ConnectionType.SERVER_LAN -> connection.target?.let { store.rememberAddress(AutoJs6ConnectionStore.historyAddress(it.endpoint)) }
                ConnectionType.SERVER_ADB -> Unit
            }
            ConnectionNotifications.attached(connection)
        }

        override fun onDetached(connection: DeviceConnection, reason: DisconnectReason) {
            val reconnecting = manager.shouldReconnect(connection, reason)
            ConnectionNotifications.detached(connection, reason, reconnecting)
        }

        override fun onRejected(connection: DeviceConnection, kind: RejectKind, message: String) {
            ConnectionNotifications.rejected(connection, kind, message)
        }

        override fun onReconnectFailed(target: ConnectionTarget, lastError: String, attempts: Int) {
            ConnectionNotifications.reconnectFailed(target, lastError, attempts)
        }

        override fun onServerError(error: Throwable) {
            listenError = error
            ConnectionNotifications.listenFailed(error)
        }

        override fun onAwaitingApproval(connection: DeviceConnection) = fireChanged()

        override fun onChanged() = fireChanged()
    }

    /** `devicesChanged` fires on protocol threads; listeners switch to the EDT themselves. */
    fun interface DevicesListener {
        fun devicesChanged()
    }

    private object LocalizedHandshakeTexts : HandshakeTexts {
        override fun hostTooOld(device: DeviceHello): String =
            AutoJs6Bundle.message("connection.handshake.host.too.old", io.github.supermonster003.autojs6.devprotocol.ProtocolDefaults.MIN_HOST_VERSION, device.appVersion.ifEmpty { "?" }, device.appVersionCode)

        override fun pairingDenied(device: DeviceHello): String = AutoJs6Bundle.message("connection.handshake.pairing.denied", device.deviceName)

        override fun pairingFailed(device: DeviceHello, error: Throwable): String =
            AutoJs6Bundle.message("connection.handshake.pairing.failed", device.deviceName, error.message ?: error.javaClass.simpleName)
    }

    /** Protocol logs go to idea.log (`#io.github.supermonster003.autojs6.devprotocol` enables debug output). */
    private object IdeProtocolLogger : ProtocolLogger {
        private val log = Logger.getInstance("#io.github.supermonster003.autojs6.devprotocol")
        override fun debug(message: String) = log.debug(message)
        override fun warn(message: String, error: Throwable?) = when {
            error == null -> log.warn(message)
            // Cancellation and disposal while the IDE exits are not errors, and the platform refuses to log them (T189).
            error is ControlFlowException || error is CancellationException -> log.debug("$message: $error")
            else -> log.warn(message, error)
        }
    }

    companion object {
        private val LOG = Logger.getInstance(AutoJs6DeviceService::class.java)
        private const val SHUTDOWN_WAIT_MILLIS = 1_500L

        @JvmField
        @Topic.AppLevel
        val TOPIC: Topic<DevicesListener> = Topic(DevicesListener::class.java, Topic.BroadcastDirection.NONE)

        @JvmStatic
        fun getInstance(): AutoJs6DeviceService = ApplicationManager.getApplication().getService(AutoJs6DeviceService::class.java)

        /** `null` when the service was not created yet (no need to start the runtime just to read it). */
        fun instanceIfCreated(): AutoJs6DeviceService? = ApplicationManager.getApplication().getServiceIfCreated(AutoJs6DeviceService::class.java)

        /**
         * `clientVersion` for the services created while it is set (tests only, T188). In platform tests the plugin
         * classes are on the test class path, so [AutoJs6Plugin.version] is `unknown`; a host with the client type
         * check (P7.1) refuses that version in client mode, so device tests set the build's plugin version here.
         */
        @Volatile
        @set:TestOnly
        var testClientVersion: String? = null

        /** The hello identity (T5, T60): plugin version and "<IDE product> <version>". */
        fun identity(): ClientIdentity {
            val ide = try {
                "${ApplicationNamesInfo.getInstance().fullProductName} ${ApplicationInfo.getInstance().fullVersion}"
            } catch (e: Exception) {
                null
            }
            return ClientIdentity(clientVersion = testClientVersion ?: AutoJs6Plugin.version, ide = ide)
        }
    }
}
