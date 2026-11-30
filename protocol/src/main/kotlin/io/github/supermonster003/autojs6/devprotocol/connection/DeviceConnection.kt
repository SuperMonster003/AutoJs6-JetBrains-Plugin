package io.github.supermonster003.autojs6.devprotocol.connection

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import io.github.supermonster003.autojs6.devprotocol.ConnectionClosedException
import io.github.supermonster003.autojs6.devprotocol.NotConnectedException
import io.github.supermonster003.autojs6.devprotocol.ProtocolDefaults
import io.github.supermonster003.autojs6.devprotocol.ProtocolRuntime
import io.github.supermonster003.autojs6.devprotocol.RemoteErrors
import io.github.supermonster003.autojs6.devprotocol.RequestTimeoutException
import io.github.supermonster003.autojs6.devprotocol.frame.FrameDesyncException
import io.github.supermonster003.autojs6.devprotocol.frame.FrameEncoder
import io.github.supermonster003.autojs6.devprotocol.frame.FrameReader
import io.github.supermonster003.autojs6.devprotocol.frame.FrameType
import io.github.supermonster003.autojs6.devprotocol.message.ByeReason
import io.github.supermonster003.autojs6.devprotocol.message.DeviceHello
import io.github.supermonster003.autojs6.devprotocol.message.Features
import io.github.supermonster003.autojs6.devprotocol.message.MalformedMessageException
import io.github.supermonster003.autojs6.devprotocol.message.Message
import io.github.supermonster003.autojs6.devprotocol.message.MessageCodec
import io.github.supermonster003.autojs6.devprotocol.message.MessageType
import io.github.supermonster003.autojs6.devprotocol.message.Messages
import io.github.supermonster003.autojs6.devprotocol.message.ResponseData
import io.github.supermonster003.autojs6.devprotocol.message.ScriptEvent
import io.github.supermonster003.autojs6.devprotocol.message.stringOrNull
import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** What request helpers need from a connection; implemented by [DeviceConnection] (and by fakes in tests). */
interface RequestChannel {
    val deviceName: String

    fun hasFeature(name: String): Boolean

    /** Sends a `request` and completes with the response's `result` (may be `null`). */
    fun request(method: String, params: JsonObject = JsonObject(), timeoutMillis: Long? = null): CompletableFuture<JsonElement?>

    /** Timeouts for ordinary and file requests. */
    val options: ConnectionOptions
}

/** Settings shared by every connection of one manager. */
class ConnectionSettings(
    val runtime: ProtocolRuntime,
    val identity: ClientIdentity,
    val optionsProvider: () -> ConnectionOptions = { ConnectionOptions.DEFAULT },
    val texts: HandshakeTexts = HandshakeTexts.ENGLISH,
)

/**
 * One AutoJs6 connection, in either direction. The device always speaks first (`hello`), this side answers (T5);
 * after that commands, requests and heartbeats work.
 *
 * Threads: a reader thread parses frames and drives the state machine; a writer thread sends queued frames in order;
 * timers run on the runtime's scheduler; listener callbacks and request completions run on the runtime's workers.
 */
class DeviceConnection internal constructor(
    private val socket: Socket,
    val type: ConnectionType,
    /** The target this side connected to; `null` for incoming connections. */
    val target: ConnectionTarget?,
    /** The address actually used (the ADB forward port for ADB targets). */
    val endpoint: Endpoint?,
    private val settings: ConnectionSettings,
    private val pairing: PairingHandler?,
) : RequestChannel {

    val id: Long = SEQUENCE.incrementAndGet()
    val remoteAddress: String = normalizeAddress(socket.inetAddress?.hostAddress) ?: endpoint?.host ?: "unknown"
    val connectedAt: Long = System.currentTimeMillis()

    private val runtime: ProtocolRuntime get() = settings.runtime
    private val logger get() = settings.runtime.logger
    override val options: ConnectionOptions get() = settings.optionsProvider()

    private val lock = Any()
    private val listeners = CopyOnWriteArrayList<ConnectionListener>()
    private val lane: Executor = runtime.newSerialExecutor()
    private val outgoing = LinkedBlockingQueue<Outgoing>()
    private val pending = ConcurrentHashMap<Long, PendingRequest>()
    private val nextId = AtomicLong(1)
    private val pingCount = AtomicInteger()
    private val closed = CompletableFuture<DisconnectReason>()

    @Volatile
    var state: ConnectionState = ConnectionState.HANDSHAKING
        private set

    /** The device's hello; `null` until it arrived. */
    @Volatile
    var device: DeviceHello? = null
        private set

    /** Why the last hello was rejected by this side. */
    @Volatile
    var rejectKind: RejectKind? = null
        private set

    /** Reason of the device's `bye`, if it sent one. */
    @Volatile
    var peerByeReason: String? = null
        private set

    /** Set when this side closed on purpose ([disconnect]). */
    @Volatile
    var isClosedByUs: Boolean = false
        private set

    @Volatile
    private var localReason: DisconnectReason? = null

    @Volatile
    private var lastInboundNanos = System.nanoTime()

    /** When the socket last took bytes of an outgoing frame ([System.nanoTime]); a blocked write leaves it as it was. */
    @Volatile
    private var lastOutboundNanos = System.nanoTime()

    private var handshakeTimer: ScheduledFuture<*>? = null
    private var heartbeatTimer: ScheduledFuture<*>? = null
    @Volatile
    private var pingTimeout: ScheduledFuture<*>? = null

    /** When the pending ping was queued ([System.nanoTime]); guarded by [lock]. */
    private var pingSentAt = 0L

    /** When the pending ping was handed to the socket; `null` while it waits behind other frames. Guarded by [lock]. */
    private var pingWrittenAt: Long? = null
    private var readerThread: Thread? = null
    private var writerThread: Thread? = null

    override val deviceName: String get() = device?.deviceName ?: "unknown device"

    /** Device id from the hello, or the remote address before it arrived. */
    val deviceId: String get() = device?.deviceId ?: remoteAddress

    val isAttached: Boolean get() = state == ConnectionState.ATTACHED

    val isOpen: Boolean get() = state != ConnectionState.CLOSED

    /** Completes with the reason once the connection ended. */
    val closeFuture: CompletableFuture<DisconnectReason> get() = closed.thenApply { it }

    val pingsSent: Int get() = pingCount.get()

    /** Milliseconds since the last inbound byte. */
    val idleMillis: Long get() = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - lastInboundNanos)

    /** Whether the device declared [name] in its hello. */
    override fun hasFeature(name: String): Boolean = device?.hasFeature(name) == true

    /** Features both sides declared. */
    val sharedFeatures: List<String> get() = settings.identity.features.filter { hasFeature(it) }

    /**
     * Whether `script` lifecycle events arrive for scripts this connection starts (both sides declared
     * `script.lifecycle`, protocol.md 12.1). Without it, a run is over as soon as its command is sent.
     */
    val supportsScriptLifecycle: Boolean get() = Features.SCRIPT_LIFECYCLE in sharedFeatures

    fun addListener(listener: ConnectionListener) {
        listeners.add(listener)
    }

    fun removeListener(listener: ConnectionListener) {
        listeners.remove(listener)
    }

    override fun toString(): String {
        val address = if (type == ConnectionType.SERVER_ADB && target?.adbSerial != null) "ADB ${target.adbSerial}" else remoteAddress
        return "$deviceName ($address)"
    }

    /* Lifecycle. */

    internal fun start() {
        val input = ActivityInputStream(socket.getInputStream()) { onInboundActivity() }
        try {
            // Bytes that only reached the system's buffer say nothing about the device. Keep few of them, so that a ping
            // behind a large frame is written when the device has read nearly all of that frame ([onPingTimeout]).
            socket.sendBufferSize = SEND_BUFFER_BYTES
        } catch (e: SocketException) {
            logger.debug("send buffer size unchanged ($this): ${e.message}")
        }
        val output = BufferedOutputStream(ActivityOutputStream(socket.getOutputStream()) { lastOutboundNanos = System.nanoTime() }, 64 * 1024)
        val handshakeTimeout = options.handshakeTimeoutMillis
        synchronized(lock) {
            handshakeTimer = runtime.schedule(handshakeTimeout) {
                if (state == ConnectionState.HANDSHAKING) {
                    logger.debug("handshake timed out ($this)")
                    setLocalReason(DisconnectReason.HandshakeTimeout)
                    destroy()
                }
            }
        }
        writerThread = runtime.newThread("AutoJs6-devconn-writer") { writeLoop(output) }.also { it.start() }
        readerThread = runtime.newThread("AutoJs6-devconn-reader") { readLoop(input) }.also { it.start() }
    }

    /**
     * Closes on purpose. When the hello had been exchanged a `bye` with [reason] goes first; [ByeReason.USER] tells the
     * device not to reconnect (protocol.md 5.1).
     */
    fun disconnect(reason: ByeReason = ByeReason.USER) {
        if (state == ConnectionState.CLOSED) return
        isClosedByUs = true
        setLocalReason(DisconnectReason.Local(reason))
        if (state == ConnectionState.ATTACHED) {
            send(Messages.bye(reason))
            closeGracefully()
        } else {
            destroy()
        }
    }

    /* Sending. */

    /** Queues a JSON message. Messages without an id get the next one (pongs keep none). Returns `false` once closed. */
    fun send(message: Message): Boolean = send(message, onWritten = null)

    /** [onWritten] runs on the writer thread once the socket took the whole frame. */
    private fun send(message: Message, onWritten: (() -> Unit)?): Boolean {
        val withId = if (message.id == null && message.type != MessageType.PONG) message.withId(nextId.getAndIncrement()) else message
        return enqueue(Outgoing.FrameOut(FrameType.JSON, MessageCodec.encode(withId), withId.type, onWritten))
    }

    /** Queues a BYTES frame (project zip archives). Throws for payloads over the frame limit. */
    fun sendBytes(bytes: ByteArray): Boolean {
        FrameEncoder.checkSize(bytes.size.toLong())
        return enqueue(Outgoing.FrameOut(FrameType.BYTES, bytes, "bytes"))
    }

    private fun enqueue(item: Outgoing): Boolean {
        if (state == ConnectionState.CLOSED) {
            logger.debug("write skipped, connection closed ($this)")
            return false
        }
        outgoing.add(item)
        return true
    }

    override fun request(method: String, params: JsonObject, timeoutMillis: Long?): CompletableFuture<JsonElement?> {
        if (state != ConnectionState.ATTACHED) {
            return CompletableFuture.failedFuture(NotConnectedException(toString()))
        }
        val id = nextId.getAndIncrement()
        val timeout = timeoutMillis ?: options.requestTimeoutMillis
        val future = CompletableFuture<JsonElement?>()
        val request = PendingRequest(method, future)
        pending[id] = request
        if (state == ConnectionState.CLOSED && pending.remove(id) != null) {
            // Closed between the check above and the registration; finish() may already have failed the others.
            future.completeExceptionally(ConnectionClosedException(localReason))
            return future
        }
        request.timer = runtime.schedule(timeout) {
            if (pending.remove(id) != null) future.completeExceptionally(RequestTimeoutException(method, timeout))
        }
        if (!send(Messages.request(id, method, params))) {
            pending.remove(id)?.timer?.cancel(false)
            future.completeExceptionally(ConnectionClosedException(localReason))
        }
        return future
    }

    /* Reading. */

    private fun readLoop(input: InputStream) {
        var failure: Throwable? = null
        try {
            val reader = FrameReader(input)
            while (true) {
                val frame = reader.read() ?: break
                if (frame.type != FrameType.JSON) {
                    logger.debug("ignored bytes frame of ${frame.size} bytes ($this)")
                    continue
                }
                val message = try {
                    MessageCodec.decode(frame.payload)
                } catch (e: MalformedMessageException) {
                    logger.warn("ignored malformed message ($this): ${e.message}")
                    continue
                }
                onMessage(message)
            }
        } catch (e: FrameDesyncException) {
            logger.warn("${e.message} ($this), closing")
            setLocalReason(DisconnectReason.ProtocolDesync(e.message ?: "invalid frame"))
            failure = e
        } catch (e: IOException) {
            failure = e
        } finally {
            finish(failure)
        }
    }

    private fun onMessage(message: Message) {
        when (message.type) {
            MessageType.HELLO -> onHello(message.dataObject)
            MessageType.LOG -> {
                val line = message.dataObject.stringOrNull("log").orEmpty()
                emit { it.onLog(this, line) }
            }
            MessageType.PING -> send(Messages.pong(message.data))
            MessageType.PONG -> Unit
            MessageType.RESPONSE -> onResponse(message)
            MessageType.COMMAND -> {
                val data = message.dataObject
                emit { it.onCommand(this, data) }
            }
            MessageType.BYE -> {
                val reason = message.dataObject.stringOrNull("reason")?.takeIf { it.isNotBlank() } ?: "unknown"
                peerByeReason = reason
                logger.debug("bye from $this: $reason")
            }
            MessageType.SCRIPT -> {
                val event = ScriptEvent.parse(message.dataObject)
                if (event != null) emit { it.onScriptEvent(this, event) } else logger.debug("ignored malformed script event ($this)")
            }
            else -> Unit
        }
        emit { it.onMessage(this, message) }
    }

    private fun onHello(data: JsonObject) {
        if (state != ConnectionState.HANDSHAKING) {
            logger.debug("ignored repeated hello ($this)")
            return
        }
        val hello = DeviceHello.parse(data, remoteAddress)
        device = hello
        logger.debug("hello from $this: ${hello.appVersion} (${hello.appVersionCode}), protocol ${hello.protocolVersion}, features ${hello.features}")
        if (hello.appVersionCode < ProtocolDefaults.MIN_HOST_VERSION_CODE || hello.protocolVersion < ProtocolDefaults.PROTOCOL_VERSION) {
            reject(RejectKind.VERSION, settings.texts.hostTooOld(hello))
            return
        }
        val handler = pairing
        if (handler != null && type.isIncoming) {
            val token = hello.qrToken
            if (token != null && handler.consumeToken(token, this)) {
                handler.remember(this)
            } else if (!handler.isTrusted(this)) {
                askForApproval(handler, hello)
                return
            }
        }
        accept()
    }

    private fun accept() {
        synchronized(lock) {
            if (state == ConnectionState.CLOSED) return
            send(Messages.hello(settings.identity.hello()))
            state = ConnectionState.ATTACHED
            handshakeTimer?.cancel(false)
            handshakeTimer = null
            startHeartbeat()
        }
        emit { it.onAttached(this) }
    }

    private fun reject(kind: RejectKind, message: String) {
        rejectKind = kind
        setLocalReason(DisconnectReason.Rejected(kind, message))
        send(Messages.hello(settings.identity.hello(errorMessage = message)))
        emit { it.onRejected(this, kind, message) }
        closeGracefully()
    }

    private fun askForApproval(handler: PairingHandler, hello: DeviceHello) {
        synchronized(lock) {
            if (state != ConnectionState.HANDSHAKING) return
            state = ConnectionState.AWAITING_APPROVAL
            handshakeTimer?.cancel(false)
            handshakeTimer = null
        }
        // AutoJs6 6.8.0+ shows "waiting for approval" instead of running into its own handshake timeout.
        if (hello.hasFeature(Features.PAIRING)) {
            send(Messages.hello(settings.identity.hello(pending = true)))
        }
        emit { it.onAwaitingApproval(this) }
        val verdict = CompletableFuture<PairingVerdict>()
        val timeout = runtime.schedule(options.pairingTimeoutMillis) { verdict.complete(PairingVerdict.DENY) }
        try {
            handler.confirm(this).whenComplete { value, error ->
                if (error != null) verdict.completeExceptionally(error) else verdict.complete(value ?: PairingVerdict.DENY)
            }
        } catch (e: Exception) {
            verdict.completeExceptionally(e)
        }
        verdict.whenCompleteAsync({ value, error ->
            timeout?.cancel(false)
            if (state != ConnectionState.AWAITING_APPROVAL) return@whenCompleteAsync
            when {
                error != null -> reject(RejectKind.ERROR, settings.texts.pairingFailed(hello, error))
                value == PairingVerdict.DENY -> reject(RejectKind.PAIRING, settings.texts.pairingDenied(hello))
                else -> {
                    if (value == PairingVerdict.TRUST) handler.remember(this)
                    accept()
                }
            }
        }, runtime.workers)
    }

    private fun onResponse(message: Message) {
        val id = message.id ?: return
        val request = pending.remove(id)
        if (request == null) {
            logger.debug("response with unknown id $id ($this)")
            return
        }
        request.timer?.cancel(false)
        val data = ResponseData.parse(message.dataObject)
        // Completed on a worker, so that continuations never run on (and stall) the reader thread.
        runtime.execute {
            if (data.ok) request.future.complete(data.result) else request.future.completeExceptionally(RemoteErrors.map(request.method, data.error))
        }
    }

    /* Heartbeat (protocol.md section 5). */

    private fun startHeartbeat() {
        val interval = options.heartbeatIntervalMillis
        if (interval <= 0) return
        // Poll a few times per interval so that the idle check follows setting changes.
        val tick = interval.coerceIn(200L, 5_000L)
        heartbeatTimer = try {
            runtime.scheduler.scheduleWithFixedDelay({ runtime.runGuarded("heartbeat") { heartbeatTick() } }, tick, tick, TimeUnit.MILLISECONDS)
        } catch (e: java.util.concurrent.RejectedExecutionException) {
            null
        }
    }

    private fun heartbeatTick() {
        val current = options
        synchronized(lock) {
            if (state != ConnectionState.ATTACHED || pingTimeout != null) return
            if (idleMillis < current.heartbeatIntervalMillis) return
            pingCount.incrementAndGet()
            // Armed before the ping goes out: on loopback the pong can arrive before send() returns.
            val sentAt = System.nanoTime()
            val timeout = current.heartbeatTimeoutMillis
            pingSentAt = sentAt
            pingWrittenAt = null
            pingTimeout = runtime.schedule(timeout) { onPingTimeout(sentAt, timeout) }
            send(Messages.ping(System.currentTimeMillis()), onWritten = { onPingWritten(sentAt) })
        }
    }

    private fun onPingWritten(sentAt: Long) {
        synchronized(lock) {
            if (pingSentAt == sentAt) pingWrittenAt = System.nanoTime()
        }
    }

    /**
     * No inbound byte for [timeout] milliseconds after a ping. The device cannot answer it before it has read what was sent
     * earlier, and one large frame (a project archive) on a slow network takes longer than that. The time therefore counts
     * from when the ping was written and, while it still waits behind other frames, from when the device last took bytes of
     * them. Other outgoing traffic does not count: a device that stopped reading or answering is dropped as before
     * (3-Probe Q239, T325).
     */
    private fun onPingTimeout(sentAt: Long, timeout: Long) {
        synchronized(lock) {
            if (pingSentAt != sentAt) return // A stale timer whose cancel came too late; a newer ping is pending.
            pingTimeout = null
            if (state == ConnectionState.CLOSED) return
            // Anything received after the ping proves the peer is alive, even if the cancel raced with this timer.
            if (lastInboundNanos - sentAt >= 0) return
            val waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - (pingWrittenAt ?: lastOutboundNanos))
            if (waited < timeout) {
                pingTimeout = runtime.schedule(timeout - waited) { onPingTimeout(sentAt, timeout) }
                return
            }
        }
        logger.warn("heartbeat timed out ($this)")
        setLocalReason(DisconnectReason.HeartbeatTimeout)
        destroy()
    }

    /** Any inbound byte proves the peer is alive. */
    private fun onInboundActivity() {
        lastInboundNanos = System.nanoTime()
        if (pingTimeout != null) {
            synchronized(lock) {
                pingTimeout?.cancel(false)
                pingTimeout = null
            }
        }
    }

    /* Writing and closing. */

    private fun writeLoop(output: java.io.OutputStream) {
        try {
            while (true) {
                val item = outgoing.take()
                when (item) {
                    is Outgoing.FrameOut -> {
                        if (item.label != MessageType.PING && item.label != MessageType.PONG) logger.debug(">> $this: ${item.label} (${item.payload.size} bytes)")
                        FrameEncoder.write(output, item.type, item.payload)
                        if (outgoing.isEmpty() || item.onWritten != null) output.flush()
                        item.onWritten?.invoke()
                    }
                    Outgoing.HalfClose -> {
                        output.flush()
                        try {
                            socket.shutdownOutput()
                        } catch (e: IOException) {
                            destroy()
                        }
                        // Give the device a moment to read the last frames and close its side, then force it.
                        runtime.schedule(GRACEFUL_CLOSE_MILLIS) { destroy() }
                    }
                    Outgoing.Stop -> return
                }
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (e: IOException) {
            if (state != ConnectionState.CLOSED) {
                logger.debug("write failed ($this): ${e.message}")
                setLocalReason(DisconnectReason.SocketError(e.message ?: e.javaClass.simpleName))
                destroy()
            }
        }
    }

    private fun closeGracefully() {
        outgoing.add(Outgoing.HalfClose)
    }

    private fun destroy() {
        try {
            socket.close()
        } catch (e: IOException) {
            // Already closed.
        }
    }

    private fun setLocalReason(reason: DisconnectReason) {
        synchronized(lock) {
            if (localReason == null) localReason = reason
        }
    }

    private fun finish(failure: Throwable?) {
        val reason: DisconnectReason
        synchronized(lock) {
            if (state == ConnectionState.CLOSED) return
            state = ConnectionState.CLOSED
            handshakeTimer?.cancel(false)
            heartbeatTimer?.cancel(false)
            pingTimeout?.cancel(false)
            handshakeTimer = null
            heartbeatTimer = null
            pingTimeout = null
            val bye = peerByeReason
            reason = localReason
                ?: if (bye != null) DisconnectReason.PeerBye(bye)
                else when (failure) {
                    null -> DisconnectReason.PeerClosed
                    is EOFException -> DisconnectReason.SocketError(failure.message ?: "stream ended inside a frame")
                    else -> DisconnectReason.SocketError(failure.message ?: failure.javaClass.simpleName)
                }
        }
        destroy()
        outgoing.clear()
        outgoing.add(Outgoing.Stop)
        val closedError = ConnectionClosedException(reason)
        pending.values.forEach { request ->
            request.timer?.cancel(false)
            runtime.execute { request.future.completeExceptionally(closedError) }
        }
        pending.clear()
        logger.debug("closed ($this): ${reason.description}")
        emit { it.onDisconnected(this, reason) }
        runtime.execute { closed.complete(reason) }
    }

    private fun emit(event: (ConnectionListener) -> Unit) {
        lane.execute { listeners.forEach { listener -> runtime.runGuarded("listener") { event(listener) } } }
    }

    private class PendingRequest(val method: String, val future: CompletableFuture<JsonElement?>) {
        @Volatile
        var timer: ScheduledFuture<*>? = null
    }

    private sealed class Outgoing {
        class FrameOut(val type: FrameType, val payload: ByteArray, val label: String, val onWritten: (() -> Unit)? = null) : Outgoing()
        object HalfClose : Outgoing()
        object Stop : Outgoing()
    }

    /** Reports every successful read, so that a large frame in transit still counts as activity. */
    private class ActivityInputStream(input: InputStream, private val onActivity: () -> Unit) : FilterInputStream(input) {
        override fun read(): Int = super.read().also { if (it >= 0) onActivity() }

        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) onActivity() }
    }

    /** Writes in slices and reports each one the socket took, so that a large frame on a slow network shows its progress. */
    private class ActivityOutputStream(private val output: OutputStream, private val onProgress: () -> Unit) : OutputStream() {
        override fun write(b: Int) {
            output.write(b)
            onProgress()
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            var done = 0
            while (done < len) {
                val count = minOf(WRITE_SLICE_BYTES, len - done)
                output.write(b, off + done, count)
                done += count
                onProgress()
            }
        }

        override fun flush() = output.flush()

        override fun close() = output.close()
    }

    companion object {
        private val SEQUENCE = AtomicLong()

        /** Largest piece of a frame written at once. */
        private const val WRITE_SLICE_BYTES: Int = 16 * 1024

        /** Bound of the system's send buffer; enough for 25 MB/s at 10 ms round trip time. */
        private const val SEND_BUFFER_BYTES: Int = 256 * 1024

        /** Time the device gets to close its side after our last frame (`bye`, rejecting hello). */
        internal const val GRACEFUL_CLOSE_MILLIS: Long = 500

        internal fun normalizeAddress(address: String?): String? = address?.removePrefix("::ffff:")?.takeIf { it.isNotEmpty() }
    }
}
