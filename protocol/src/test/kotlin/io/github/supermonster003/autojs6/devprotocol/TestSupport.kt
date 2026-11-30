package io.github.supermonster003.autojs6.devprotocol

import com.google.gson.JsonObject
import io.github.supermonster003.autojs6.devprotocol.connection.ClientIdentity
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionOptions
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionSettings
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionTarget
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceManager
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceManagerListener
import io.github.supermonster003.autojs6.devprotocol.connection.DisconnectReason
import io.github.supermonster003.autojs6.devprotocol.connection.LastConnectionStore
import io.github.supermonster003.autojs6.devprotocol.connection.RejectKind
import io.github.supermonster003.autojs6.devprotocol.connection.TargetHooks
import io.github.supermonster003.autojs6.devprotocol.message.MessageType
import io.github.supermonster003.autojs6.devprotocol.testing.FakeAutoJs6
import io.github.supermonster003.autojs6.devprotocol.testing.FakePeer
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/** Short timeouts so that heartbeat and reconnect tests finish quickly (like the VSCode extension's FAST options). */
val FAST = ConnectionOptions(
    connectTimeoutMillis = 1_000,
    handshakeTimeoutMillis = 1_000,
    heartbeatIntervalMillis = 150,
    heartbeatTimeoutMillis = 200,
    autoReconnect = true,
    maxReconnectAttempts = 0,
    reconnectTimeoutMillis = 3_000,
    reconnectMaxDelayMillis = 200,
    requestTimeoutMillis = 2_000,
    fileRequestTimeoutMillis = 5_000,
    pairingTimeoutMillis = 2_000,
)

/**
 * [FAST] without the heartbeat, for tests that move large frames and are not about the heartbeat. [FakePeer] decodes and
 * answers on its reader thread; a 4 MiB frame in a cold JVM keeps that thread busy for about 130 ms on an idle machine and
 * for more than 350 ms on a busy one, and pings are not read meanwhile. The 200 ms of [FAST] would therefore measure the
 * speed of the machine (3-Probe T323: `heartbeat timed out` on the ubuntu runner).
 */
val FAST_WITHOUT_HEARTBEAT = FAST.copy(heartbeatIntervalMillis = 0)

val TEST_IDENTITY = ClientIdentity(clientVersion = "1.0.0", ide = "IntelliJ IDEA 2024.2.6", name = "TEST-PC", platform = "win32")

/** Everything a test needs: a runtime, a manager with a recording listener, and cleanup. */
class Harness(
    options: ConnectionOptions = FAST,
    identity: ClientIdentity = TEST_IDENTITY,
    hooks: TargetHooks = TargetHooks.NONE,
    val store: MemoryStore = MemoryStore(),
) : AutoCloseable {
    @Volatile var options: ConnectionOptions = options
    val uncaught: MutableList<Throwable> = CopyOnWriteArrayList()
    val runtime = ProtocolRuntime(object : ProtocolLogger {
        override fun warn(message: String, error: Throwable?) {
            if (error != null && message.startsWith("uncaught")) uncaught.add(error)
        }
    })
    val settings = ConnectionSettings(runtime, identity, { this.options })
    val manager = DeviceManager(settings, hooks, store)
    val events = RecordingListener().also { manager.addListener(it) }
    private val fakes = CopyOnWriteArrayList<FakeAutoJs6>()

    fun fake(configure: FakeAutoJs6.() -> Unit = {}): FakeAutoJs6 = FakeAutoJs6().also { it.configure(); fakes.add(it) }

    /** A fake in server mode and a target pointing at it. */
    fun serverFake(configure: FakeAutoJs6.() -> Unit = {}): Pair<FakeAutoJs6, ConnectionTarget> {
        val fake = fake(configure)
        val port = fake.listen()
        return fake to ConnectionTarget.lan("127.0.0.1", port)
    }

    fun connect(target: ConnectionTarget): DeviceConnection = manager.connect(target).get(5, TimeUnit.SECONDS)

    override fun close() {
        manager.dispose()
        fakes.forEach { it.close() }
        Thread.sleep(50)
        runtime.close()
    }
}

class MemoryStore : LastConnectionStore {
    val targets: MutableList<ConnectionTarget> = CopyOnWriteArrayList()
    val forgotten: MutableList<ConnectionTarget> = CopyOnWriteArrayList()

    override fun load(): List<ConnectionTarget> = targets.toList()

    override fun remember(target: ConnectionTarget) {
        if (targets.none { it.key == target.key }) targets.add(target)
    }

    override fun forget(target: ConnectionTarget) {
        targets.removeIf { it.key == target.key }
        forgotten.add(target)
    }
}

/** Records manager events as strings and objects; await helpers poll with a deadline. */
class RecordingListener : DeviceManagerListener {
    val log: MutableList<String> = CopyOnWriteArrayList()
    val attached: MutableList<DeviceConnection> = CopyOnWriteArrayList()
    val detached: MutableList<Pair<DeviceConnection, DisconnectReason>> = CopyOnWriteArrayList()
    val logs: MutableList<String> = CopyOnWriteArrayList()
    val commands: MutableList<JsonObject> = CopyOnWriteArrayList()
    val rejected: MutableList<Pair<RejectKind, String>> = CopyOnWriteArrayList()
    val reconnecting: MutableList<Int> = CopyOnWriteArrayList()
    val reconnected: MutableList<DeviceConnection> = CopyOnWriteArrayList()
    val reconnectFailed: MutableList<Triple<ConnectionTarget, String, Int>> = CopyOnWriteArrayList()
    val reconnectCancelled: MutableList<ConnectionTarget> = CopyOnWriteArrayList()
    val awaitingApproval: MutableList<DeviceConnection> = CopyOnWriteArrayList()

    override fun onAttached(connection: DeviceConnection) {
        attached.add(connection); log.add("attached")
    }

    override fun onDetached(connection: DeviceConnection, reason: DisconnectReason) {
        detached.add(connection to reason); log.add("detached:${reason.description}")
    }

    override fun onAwaitingApproval(connection: DeviceConnection) {
        awaitingApproval.add(connection); log.add("awaiting")
    }

    override fun onRejected(connection: DeviceConnection, kind: RejectKind, message: String) {
        rejected.add(kind to message); log.add("rejected:$kind")
    }

    override fun onLog(connection: DeviceConnection, line: String) {
        logs.add(line)
    }

    override fun onCommand(connection: DeviceConnection, data: JsonObject) {
        commands.add(data)
    }

    override fun onReconnecting(target: ConnectionTarget, attempt: Int) {
        reconnecting.add(attempt); log.add("reconnecting:$attempt")
    }

    override fun onReconnected(connection: DeviceConnection, attempts: Int) {
        reconnected.add(connection); log.add("reconnected")
    }

    override fun onReconnectFailed(target: ConnectionTarget, lastError: String, attempts: Int) {
        reconnectFailed.add(Triple(target, lastError, attempts)); log.add("reconnectFailed")
    }

    override fun onReconnectCancelled(target: ConnectionTarget) {
        reconnectCancelled.add(target); log.add("reconnectCancelled")
    }
}

fun await(what: String, timeoutMillis: Long = 5_000, condition: () -> Boolean) = FakeAutoJs6.waitUntil(timeoutMillis, what, condition)

/** Closing a listening socket can race with the thread leaving accept(). */
fun awaitLoopbackPortClosed(port: Int) {
    val address = InetSocketAddress("127.0.0.1", port)
    await("loopback port $port to refuse new connections") {
        Socket(Proxy.NO_PROXY).use { probe ->
            try {
                probe.connect(address, 500)
                false
            } catch (_: ConnectException) {
                true
            }
        }
    }
}

/** The cause of a failed future, unwrapped. */
fun <T> CompletableFuture<T>.failure(timeoutMillis: Long = 5_000): Throwable {
    try {
        get(timeoutMillis, TimeUnit.MILLISECONDS)
    } catch (e: java.util.concurrent.ExecutionException) {
        return unwrapProtocolError(e)
    }
    throw AssertionError("Expected the future to fail")
}

fun <T> CompletableFuture<T>.await(timeoutMillis: Long = 5_000): T = get(timeoutMillis, TimeUnit.MILLISECONDS)

/** The `params` of every request with [method] that the IDE sent to this peer, in order. */
fun FakePeer.requestParams(method: String): List<JsonObject> = messages(MessageType.REQUEST)
    .map { it.dataObject }
    .filter { it["method"]?.asString == method }
    .map { it["params"] as? JsonObject ?: JsonObject() }
