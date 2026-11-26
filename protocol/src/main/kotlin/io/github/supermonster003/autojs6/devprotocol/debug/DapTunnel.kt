package io.github.supermonster003.autojs6.devprotocol.debug

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionListener
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.connection.DisconnectReason
import io.github.supermonster003.autojs6.devprotocol.message.Message
import io.github.supermonster003.autojs6.devprotocol.message.MessageCodec
import io.github.supermonster003.autojs6.devprotocol.message.MessageType
import io.github.supermonster003.autojs6.devprotocol.message.stringOrNull
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

/** A `dap` frame that breaks protocol.md 11.2 (message without payload, payload that is no DAP message, too large). */
class TunnelFrameException(message: String) : IOException(message)

/**
 * Development connection tunnel (protocol.md 11.2; VSCode extension `debugTunnel.ts`): DAP messages travel as
 * `{"type": "dap", "data": {"kind": "open" | "message" | "close", ...}}` frames of the development connection.
 */
object DapTunnel {
    const val MAX_CLIENT_NAME_BYTES: Int = 256

    /** `errorCode` values of `close` frames sent by AutoJs6, including the codes 3-Probe Debugger passes on. */
    object Close {
        const val NOT_RUNNING: String = "not_running"
        const val NOT_OPEN: String = "not_open"
        const val MESSAGE_TOO_LARGE: String = "message_too_large"
        const val INVALID_FRAME: String = "invalid_frame"
        const val NOT_SUPPORTED: String = "not_supported"
        const val HANDSHAKE_REQUIRED: String = "handshake_required"
        const val INTERNAL: String = "internal"
        const val TOO_MANY_SESSIONS: String = "too_many_sessions"
        const val HOST_DIED: String = "host_died"
        const val HOST_SHUTDOWN: String = "host_shutdown"
    }

    sealed class Incoming {
        class Dap(val message: JsonObject, val bytes: Int) : Incoming()
        class Closed(val errorCode: String?, val errorMessage: String?) : Incoming()
        class Ignored(val reason: String) : Incoming()
    }

    fun truncateUtf8(text: String, maxBytes: Int): String {
        if (text.toByteArray(StandardCharsets.UTF_8).size <= maxBytes) return text
        var bytes = 0
        var end = 0
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            val chars = Character.charCount(codePoint)
            val size = String(Character.toChars(codePoint)).toByteArray(StandardCharsets.UTF_8).size
            if (bytes + size > maxBytes) break
            bytes += size
            index += chars
            end = index
        }
        return text.substring(0, end)
    }

    fun openFrame(clientName: String?): JsonObject = JsonObject().apply {
        addProperty("kind", "open")
        val name = clientName?.replace(Regex("[\\u0000-\\u001f\\u007f]"), "")?.trim()
        if (!name.isNullOrEmpty()) addProperty("clientName", truncateUtf8(name, MAX_CLIENT_NAME_BYTES))
    }

    fun messageFrame(message: JsonObject): JsonObject {
        val payload = MessageCodec.gson.toJson(message)
        val bytes = payload.toByteArray(StandardCharsets.UTF_8).size
        if (bytes > DapWire.MAX_MESSAGE_BYTES) throw TunnelFrameException("DAP message of $bytes bytes exceeds ${DapWire.MAX_MESSAGE_BYTES} bytes")
        return JsonObject().apply {
            addProperty("kind", "message")
            addProperty("payload", payload)
        }
    }

    fun closeFrame(): JsonObject = JsonObject().apply { addProperty("kind", "close") }

    /** Reads the `data` of a `dap` frame from AutoJs6; unknown kinds (and `open`, which AutoJs6 never sends) are ignored. */
    fun read(data: JsonElement?): Incoming {
        val frame = data as? JsonObject ?: return Incoming.Ignored("frame without data")
        return when (val kind = frame.stringOrNull("kind")) {
            "message" -> {
                val payload = Dap.string(frame["payload"]) ?: throw TunnelFrameException("a message frame needs a payload")
                val bytes = payload.toByteArray(StandardCharsets.UTF_8).size
                if (bytes > DapWire.MAX_MESSAGE_BYTES) throw TunnelFrameException("DAP message of $bytes bytes exceeds ${DapWire.MAX_MESSAGE_BYTES} bytes")
                try {
                    Incoming.Dap(DapWire.parseBody(payload), bytes)
                } catch (e: DapWireException) {
                    throw TunnelFrameException(e.message ?: "bad payload")
                }
            }
            "close" -> Incoming.Closed(
                Dap.string(frame["errorCode"])?.takeIf { it.isNotEmpty() },
                Dap.string(frame["errorMessage"])?.takeIf { it.isNotEmpty() },
            )
            else -> Incoming.Ignored("unknown kind \"$kind\"")
        }
    }

    /** For logs: kind, size and error code, never the payload. */
    fun describe(data: JsonObject): String {
        val parts = mutableListOf("dap ${data.stringOrNull("kind")}")
        Dap.string(data["payload"])?.let { parts += "${it.toByteArray(StandardCharsets.UTF_8).size} bytes" }
        Dap.string(data["errorCode"])?.let { parts += it }
        return parts.joinToString(" | ")
    }
}

/**
 * The upstream side of a relayed session: TCP to the DAP port of 3-Probe Debugger, or the tunnel of a development
 * connection. [start] begins delivering messages to the sink; the sink's `onClosed` is called once, last.
 */
interface DapUpstream {
    val description: String
    val isClosed: Boolean

    fun start(sink: Sink)

    /** Throws [IOException] when the message cannot be sent. */
    fun send(message: JsonObject)

    fun close()

    interface Sink {
        fun onMessage(message: JsonObject, bytes: Int)

        /** [reason]: `null` when this side closed it, else a text for the person. */
        fun onClosed(reason: String?)
    }
}

/** [DapUpstream] over the tunnel of [connection] (protocol.md 11.2). At most one tunnel per connection. */
class TunnelUpstream(
    private val connection: DeviceConnection,
    private val clientName: String,
    private val texts: DebugTexts = DebugTexts.ENGLISH,
    private val log: (String) -> Unit = {},
) : DapUpstream {

    override val description: String = "tunnel ${connection.deviceName}"

    private val closed = AtomicBoolean()
    private var peerClosed = false
    private var sink: DapUpstream.Sink? = null

    override val isClosed: Boolean get() = closed.get()

    private val listener = object : ConnectionListener {
        override fun onMessage(connection: DeviceConnection, message: Message) {
            if (message.type == MessageType.DAP) onFrame(message.data)
        }

        override fun onDisconnected(connection: DeviceConnection, reason: DisconnectReason) {
            end(texts.developmentConnectionClosed(reason.description))
        }
    }

    override fun start(sink: DapUpstream.Sink) {
        this.sink = sink
        connection.addListener(listener)
        if (!connection.isOpen) {
            end(texts.developmentConnectionClosed("closed"))
            return
        }
        sendFrame(DapTunnel.openFrame(clientName))
    }

    private fun onFrame(data: JsonElement?) {
        if (closed.get()) return
        val incoming = try {
            DapTunnel.read(data)
        } catch (e: TunnelFrameException) {
            log("[dap] bad tunnel frame from ${connection.deviceName}: ${e.message}")
            sendFrame(DapTunnel.closeFrame())
            end(e.message ?: "bad tunnel frame")
            return
        }
        when (incoming) {
            is DapTunnel.Incoming.Dap -> sink?.onMessage(incoming.message, incoming.bytes)
            is DapTunnel.Incoming.Closed -> {
                peerClosed = true
                end(texts.tunnelClosed(incoming.errorCode, incoming.errorMessage))
            }
            is DapTunnel.Incoming.Ignored -> log("[dap] ignored tunnel frame: ${incoming.reason}")
        }
    }

    override fun send(message: JsonObject) {
        if (closed.get()) throw IOException("the tunnel is closed")
        val frame = DapTunnel.messageFrame(message)
        if (!sendFrame(frame)) throw IOException("the development connection is closed")
    }

    private fun sendFrame(data: JsonObject): Boolean = connection.send(Message(MessageType.DAP, data = data))

    override fun close() {
        if (!closed.get() && !peerClosed && connection.isOpen) sendFrame(DapTunnel.closeFrame())
        end(null)
    }

    private fun end(reason: String?) {
        if (!closed.compareAndSet(false, true)) return
        connection.removeListener(listener)
        sink?.onClosed(reason)
    }
}
