package io.github.supermonster003.autojs6.devprotocol.testing

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import io.github.supermonster003.autojs6.devprotocol.frame.FrameEncoder
import io.github.supermonster003.autojs6.devprotocol.frame.FrameReader
import io.github.supermonster003.autojs6.devprotocol.frame.FrameType
import io.github.supermonster003.autojs6.devprotocol.message.ClientHello
import io.github.supermonster003.autojs6.devprotocol.message.Features
import io.github.supermonster003.autojs6.devprotocol.message.MalformedMessageException
import io.github.supermonster003.autojs6.devprotocol.message.Message
import io.github.supermonster003.autojs6.devprotocol.message.MessageCodec
import io.github.supermonster003.autojs6.devprotocol.message.MessageType
import io.github.supermonster003.autojs6.devprotocol.message.Messages
import io.github.supermonster003.autojs6.devprotocol.message.ScriptEndReason
import io.github.supermonster003.autojs6.devprotocol.message.ScriptEvent
import io.github.supermonster003.autojs6.devprotocol.message.ScriptEventKind
import java.io.BufferedOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicLong

/**
 * Scriptable behaviour of [FakeAutoJs6]. Every field may be changed while connections are open; changes apply to the
 * next frame or connection. Defaults describe a released AutoJs6 6.8.0 (versionCode 6640, protocol 2).
 */
class FakeBehavior {
    @Volatile var deviceName: String = "Fake Device"
    @Volatile var deviceId: String = "fake-1"
    @Volatile var appVersion: String = "6.8.0"
    @Volatile var appVersionCode: Int = 6640

    /** `null` leaves `protocol_version` out (AutoJs6 before 6.8.0). */
    @Volatile var protocolVersion: Int? = 2

    /** `null` leaves `features` out. */
    @Volatile var features: List<String>? = listOf(Features.HEARTBEAT, Features.REQUEST, Features.FS, Features.BYE, Features.FS_CHUNKED, Features.PAIRING)

    /** Sent as `qr_token` in client mode. */
    @Volatile var qrToken: String? = null

    /** Delay before the device's hello. */
    @Volatile var helloDelayMillis: Long = 0

    /** `false`: never say hello (handshake timeout on the IDE side). */
    @Volatile var sendHello: Boolean = true

    /** `false`: ignore pings ("lost heartbeat"). */
    @Volatile var answerPings: Boolean = true

    /** `false`: never answer requests (request timeouts). */
    @Volatile var answerRequests: Boolean = true

    @Volatile var requestDelayMillis: Long = 0

    /** Close the socket without `bye` as soon as the IDE's hello arrives (a device rejecting the IDE). */
    @Volatile var closeAfterClientHello: Boolean = false

    /** Pause after every read of at most 64 KiB (a slow link); 0 reads at full speed. See `receiveBufferSize` of [FakeAutoJs6.listen]. */
    @Volatile var readPauseMillis: Long = 0

    /** Device-side idle ping interval; 0 disables (the real device pings after 20 s). */
    @Volatile var pingIntervalMillis: Long = 0

    /** Method -> error message: such requests fail with that message (the entry stays until removed). */
    val requestFailures: MutableMap<String, String> = ConcurrentHashMap()

    /** Answers a request instead of [FakeFileSystem] when it returns non-null. */
    @Volatile var requestHook: ((method: String, params: JsonObject) -> JsonElement?)? = null

    /*
     * Script lifecycle (protocol.md section 12). Events are sent only when [features] contains `script.lifecycle` and
     * the IDE declared it too, like AutoJs6 6.8.1+. Defaults (6.8.0) do not declare it.
     */

    /** How long a script started by `run` / `rerun` / `run_project` runs; `null` until it is stopped. */
    @Volatile var scriptRunMillis: Long? = null

    /** When set, scripts end with reason `error` and this summary instead of `success`. */
    @Volatile var scriptError: String? = null

    /** When `true`, commands start nothing: a single `ended` event with `executionId` null and reason `error`. */
    @Volatile var scriptStartFails: Boolean = false
}

/**
 * Process-internal AutoJs6 for tests (P1.2, T25). Server mode: [listen] accepts IDE connections and says hello first,
 * like AutoJs6 server mode. Client mode: [connect] dials the IDE's listener, says hello and waits for the answer
 * (pending, error or final hello), like AutoJs6 client mode. Requests are served by [fs]. Close with [close].
 */
class FakeAutoJs6(val behavior: FakeBehavior = FakeBehavior()) : AutoCloseable {

    val fs: FakeFileSystem = FakeFileSystem()

    private val peerList = CopyOnWriteArrayList<FakePeer>()

    /** Execution ids are unique per device process, like AutoJs6. */
    internal val executionIds: AtomicLong = AtomicLong()
    private var server: ServerSocket? = null
    internal val timers: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "FakeAutoJs6-timer").apply { isDaemon = true } }

    /** Connections in the order they were opened (server and client mode). */
    val peers: List<FakePeer> get() = peerList.toList()

    val port: Int get() = server?.localPort ?: 0

    /* Server mode. */

    /** [receiveBufferSize] bounds what the system reads ahead of a slow [FakeBehavior.readPauseMillis]. */
    fun listen(port: Int = 0, host: String = "127.0.0.1", receiveBufferSize: Int? = null): Int {
        val socket = ServerSocket()
        receiveBufferSize?.let { socket.receiveBufferSize = it }
        // Tests restart a device on the same port right after closing it; connections in TIME_WAIT must not block that.
        socket.reuseAddress = true
        socket.bind(InetSocketAddress(InetAddress.getByName(host), port))
        server = socket
        Thread({
            while (!socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (e: IOException) {
                    return@Thread
                }
                val peer = FakePeer(this, client, clientMode = false)
                peerList.add(peer)
                peer.start()
            }
        }, "FakeAutoJs6-accept").apply { isDaemon = true }.start()
        return socket.localPort
    }

    fun stopListening() {
        try {
            server?.close()
        } catch (e: IOException) {
            // Ignored.
        }
        server = null
    }

    /* Client mode. */

    fun connect(host: String, port: Int): FakePeer {
        val socket = Socket()
        socket.connect(InetSocketAddress(InetAddress.getByName(host), port), 5_000)
        val peer = FakePeer(this, socket, clientMode = true)
        peerList.add(peer)
        peer.start()
        return peer
    }

    /* Whole-device actions. */

    /** Closes every connection without `bye` (process killed). */
    fun crash() = peerList.forEach { it.crash() }

    /** Says `bye` with [reason] on every connection, then closes them. */
    fun byeAll(reason: String) = peerList.forEach { it.sendBye(reason) }

    fun awaitPeers(count: Int, timeoutMillis: Long = 5_000): List<FakePeer> {
        waitUntil(timeoutMillis, "$count peer(s)") { peerList.size >= count }
        return peers
    }

    internal fun sysInfo(): JsonObject = JsonObject().apply {
        addProperty("appVersion", behavior.appVersion)
        addProperty("appVersionCode", behavior.appVersionCode)
        addProperty("protocolVersion", behavior.protocolVersion ?: 1)
        add("features", JsonArray().apply { behavior.features.orEmpty().forEach { add(it) } })
        addProperty("deviceName", behavior.deviceName)
        addProperty("sdk", 35)
        addProperty("workingDir", fs.workingDir)
        addProperty("externalStorage", fs.storageRoot)
    }

    internal fun hello(): Message = Message(MessageType.HELLO, data = JsonObject().apply {
        addProperty("device_name", behavior.deviceName)
        addProperty("app_version", behavior.appVersion)
        addProperty("app_version_code", behavior.appVersionCode)
        addProperty("device_id", behavior.deviceId)
        behavior.protocolVersion?.let { addProperty("protocol_version", it) }
        behavior.features?.let { features -> add("features", JsonArray().apply { features.forEach { add(it) } }) }
        behavior.qrToken?.let { addProperty("qr_token", it) }
    })

    override fun close() {
        stopListening()
        crash()
        timers.shutdownNow()
    }

    companion object {
        fun waitUntil(timeoutMillis: Long, what: String, condition: () -> Boolean) {
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
            while (!condition()) {
                if (System.nanoTime() > deadline) throw TimeoutException("Timed out after $timeoutMillis ms waiting for $what")
                Thread.sleep(10)
            }
        }
    }
}

/** One connection of [FakeAutoJs6]. Records everything the IDE sent. */
class FakePeer internal constructor(private val device: FakeAutoJs6, val socket: Socket, val clientMode: Boolean) {

    private val output: OutputStream = BufferedOutputStream(socket.getOutputStream())
    private val writeLock = Any()
    private val closed = CompletableFuture<Unit>()

    /** Every JSON message from the IDE, in order. */
    val received: MutableList<Message> = CopyOnWriteArrayList()

    /** Every BYTES frame from the IDE, in order. */
    val receivedBytes: MutableList<ByteArray> = CopyOnWriteArrayList()

    /** JSON frames that could not be decoded. */
    val malformed: MutableList<String> = CopyOnWriteArrayList()

    @Volatile var lastInboundAt: Long = System.currentTimeMillis()
        private set

    /** Client mode: set when the IDE answered with its final hello (neither `pending` nor `errorMessage`). */
    @Volatile var isAttached: Boolean = false
        private set

    /** Client mode: the IDE's `errorMessage`, if it rejected this device. */
    @Volatile var rejection: String? = null
        private set

    @Volatile var sawPending: Boolean = false
        private set

    val isClosed: Boolean get() = closed.isDone

    val clientHellos: List<ClientHello> get() = received.filter { it.type == MessageType.HELLO }.map { ClientHello.parse(it.dataObject) }

    fun messages(type: String): List<Message> = received.filter { it.type == type }

    internal fun start() {
        Thread({ readLoop() }, "FakePeer-reader").apply { isDaemon = true }.start()
        if (device.behavior.sendHello) {
            val delay = device.behavior.helloDelayMillis
            if (delay > 0) device.timers.schedule({ send(device.hello()) }, delay, TimeUnit.MILLISECONDS) else send(device.hello())
        }
        val pingInterval = device.behavior.pingIntervalMillis
        if (pingInterval > 0) {
            device.timers.scheduleWithFixedDelay({
                if (!isClosed && System.currentTimeMillis() - lastInboundAt >= pingInterval) send(Messages.ping(System.currentTimeMillis()).withId(0))
            }, pingInterval, pingInterval, TimeUnit.MILLISECONDS)
        }
    }

    private fun readLoop() {
        try {
            val reader = FrameReader(LinkInputStream(socket.getInputStream()))
            while (true) {
                val frame = reader.read() ?: break
                lastInboundAt = System.currentTimeMillis()
                if (frame.type == FrameType.BYTES) {
                    receivedBytes.add(frame.payload)
                    continue
                }
                val message = try {
                    MessageCodec.decode(frame.payload)
                } catch (e: MalformedMessageException) {
                    malformed.add(e.message ?: "malformed")
                    continue
                }
                received.add(message)
                onMessage(message)
            }
        } catch (e: IOException) {
            // Closed.
        } finally {
            closeSocket()
            closed.complete(Unit)
        }
    }

    /** The link to the device: slow while [FakeBehavior.readPauseMillis] is set. */
    private inner class LinkInputStream(input: InputStream) : FilterInputStream(input) {
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val pause = device.behavior.readPauseMillis
            if (pause <= 0) return super.read(b, off, len)
            val count = super.read(b, off, minOf(len, 64 * 1024))
            Thread.sleep(pause)
            return count
        }
    }

    private fun onMessage(message: Message) {
        val behavior = device.behavior
        when (message.type) {
            MessageType.PING -> if (behavior.answerPings) send(Messages.pong(message.data))
            MessageType.HELLO -> {
                if (behavior.closeAfterClientHello) {
                    crash()
                    return
                }
                if (clientMode) {
                    val hello = ClientHello.parse(message.dataObject)
                    when {
                        hello.errorMessage != null -> {
                            rejection = hello.errorMessage
                            crash()
                        }
                        hello.pending -> sawPending = true
                        else -> isAttached = true
                    }
                }
            }
            MessageType.REQUEST -> onRequest(message)
            MessageType.BYE -> crash()
            MessageType.COMMAND -> onCommand(message.dataObject)
            MessageType.BYTES_COMMAND -> {
                val data = message.dataObject
                if ((data["command"] as? JsonPrimitive)?.asString == ScriptEvent.COMMAND_RUN_PROJECT) {
                    startScript((data["id"] as? JsonPrimitive)?.asString.orEmpty(), ScriptEvent.COMMAND_RUN_PROJECT)
                }
            }
            else -> Unit
        }
    }

    /* Script lifecycle simulation. */

    private class Execution(val id: String, val command: String, val executionId: Long, val startedAt: Long) {
        @Volatile var end: ScheduledFuture<*>? = null
    }

    private val executions = ConcurrentHashMap<Long, Execution>()

    /** Scripts started by this connection that have not ended, as `(id, executionId)`. */
    val runningScripts: List<Pair<String, Long>> get() = executions.values.sortedBy { it.executionId }.map { it.id to it.executionId }

    private val lifecycleEnabled: Boolean
        get() = device.behavior.features.orEmpty().contains(Features.SCRIPT_LIFECYCLE) &&
            clientHellos.lastOrNull()?.features?.contains(Features.SCRIPT_LIFECYCLE) == true

    private fun onCommand(data: JsonObject) {
        val command = (data["command"] as? JsonPrimitive)?.asString ?: return
        val id = (data["id"] as? JsonPrimitive)?.asString.orEmpty()
        when (command) {
            ScriptEvent.COMMAND_RUN -> startScript(id, command)
            ScriptEvent.COMMAND_RERUN -> {
                executions.values.filter { it.id == id }.sortedBy { it.executionId }.forEach { endScript(it, ScriptEndReason.STOPPED, null) }
                startScript(id, command)
            }
            "stop" -> executions.values.filter { it.id == id }.sortedBy { it.executionId }.forEach { endScript(it, ScriptEndReason.STOPPED, null) }
            "stopAll" -> executions.values.sortedBy { it.executionId }.forEach { endScript(it, ScriptEndReason.STOPPED, null) }
        }
    }

    private fun startScript(id: String, command: String) {
        if (!lifecycleEnabled) return
        val behavior = device.behavior
        val now = System.currentTimeMillis()
        if (behavior.scriptStartFails) {
            sendScriptEvent(ScriptEvent(ScriptEventKind.ENDED, id, command, null, ts = now, reason = ScriptEndReason.ERROR, error = "Failed to start script", durationMs = 0))
            return
        }
        val execution = Execution(id, command, device.executionIds.incrementAndGet(), now)
        executions[execution.executionId] = execution
        sendScriptEvent(ScriptEvent(ScriptEventKind.STARTED, id, command, execution.executionId, name = scriptName(id), ts = now))
        val runMillis = behavior.scriptRunMillis ?: return
        val error = behavior.scriptError
        execution.end = device.timers.schedule({
            endScript(execution, if (error != null) ScriptEndReason.ERROR else ScriptEndReason.SUCCESS, error)
        }, runMillis, TimeUnit.MILLISECONDS)
    }

    private fun endScript(execution: Execution, reason: ScriptEndReason, error: String?) {
        if (executions.remove(execution.executionId) == null) return
        execution.end?.cancel(false)
        val now = System.currentTimeMillis()
        sendScriptEvent(
            ScriptEvent(
                ScriptEventKind.ENDED, execution.id, execution.command, execution.executionId, name = scriptName(execution.id),
                ts = now, reason = reason, error = error, durationMs = now - execution.startedAt,
            )
        )
    }

    private fun scriptName(id: String): String = "\$remote/" + id.substringAfterLast('/').substringAfterLast('\\')

    private fun onRequest(message: Message) {
        val behavior = device.behavior
        if (!behavior.answerRequests) return
        val id = message.id ?: return
        val data = message.dataObject
        val method = (data["method"] as? JsonPrimitive)?.asString
        if (method == null) {
            send(Messages.response(id, false, null, "Invalid request: missing method"))
            return
        }
        val params = data["params"] as? JsonObject ?: JsonObject()
        val answer = Runnable {
            val failure = behavior.requestFailures[method]
            val response = when {
                failure != null -> Messages.response(id, false, null, failure)
                else -> try {
                    val result = behavior.requestHook?.invoke(method, params) ?: device.fs.handle(method, params, device::sysInfo)
                    Messages.response(id, true, result, null)
                } catch (e: FakeFileSystem.FsError) {
                    Messages.response(id, false, null, e.message)
                }
            }
            send(response)
        }
        val delay = behavior.requestDelayMillis
        if (delay > 0) device.timers.schedule(answer, delay, TimeUnit.MILLISECONDS) else answer.run()
    }

    /* Device-side actions. */

    fun send(message: Message): Boolean = writeFrame(FrameType.JSON, MessageCodec.encode(message))

    fun sendLog(line: String): Boolean = send(Messages.log(line))

    /** Sends a `script` lifecycle event as is (whatever the features). */
    fun sendScriptEvent(event: ScriptEvent): Boolean = send(event.toMessage())

    /** Sends a `command` from the device (reserved by the protocol). */
    fun sendCommand(data: JsonObject): Boolean = send(Message(MessageType.COMMAND, data = data))

    /** `bye` with [reason], then half-close and close shortly after (like AutoJs6). */
    fun sendBye(reason: String) {
        send(Message(MessageType.BYE, data = JsonObject().apply { addProperty("reason", reason) }))
        try {
            socket.shutdownOutput()
        } catch (e: IOException) {
            // Ignored.
        }
        device.timers.schedule({ closeSocket() }, 300, TimeUnit.MILLISECONDS)
    }

    /** Writes raw bytes (for desync tests). */
    fun sendRaw(bytes: ByteArray): Boolean = synchronized(writeLock) {
        try {
            output.write(bytes)
            output.flush()
            true
        } catch (e: IOException) {
            false
        }
    }

    private fun writeFrame(type: FrameType, payload: ByteArray): Boolean = synchronized(writeLock) {
        try {
            FrameEncoder.write(output, type, payload)
            output.flush()
            true
        } catch (e: IOException) {
            false
        }
    }

    /** Closes without `bye` (process killed, network gone). */
    fun crash() = closeSocket()

    private fun closeSocket() {
        try {
            socket.close()
        } catch (e: IOException) {
            // Ignored.
        }
    }

    /* Waiting. */

    fun awaitMessage(type: String, timeoutMillis: Long = 5_000, predicate: (Message) -> Boolean = { true }): Message {
        FakeAutoJs6.waitUntil(timeoutMillis, "a \"$type\" message") { received.any { it.type == type && predicate(it) } }
        return received.first { it.type == type && predicate(it) }
    }

    fun awaitHellos(count: Int, timeoutMillis: Long = 5_000): List<ClientHello> {
        FakeAutoJs6.waitUntil(timeoutMillis, "$count hello(s) from the IDE") { messages(MessageType.HELLO).size >= count }
        return clientHellos
    }

    fun awaitClosed(timeoutMillis: Long = 5_000) {
        closed.get(timeoutMillis, TimeUnit.MILLISECONDS)
    }
}
