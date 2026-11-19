package io.github.supermonster003.autojs6.devprotocol.message

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/** Message types of JSON frames (protocol.md sections 3 - 6, 11). */
object MessageType {
    const val HELLO: String = "hello"
    const val COMMAND: String = "command"
    const val BYTES_COMMAND: String = "bytes_command"
    const val LOG: String = "log"
    const val PING: String = "ping"
    const val PONG: String = "pong"
    const val BYE: String = "bye"
    const val REQUEST: String = "request"
    const val RESPONSE: String = "response"

    /** DAP tunnel frames, used by 3-Probe Debugger (protocol.md section 11). The protocol module only forwards them. */
    const val DAP: String = "dap"

    /** Script lifecycle events (protocol.md section 12, [ScriptEvent]). */
    const val SCRIPT: String = "script"
}

/** Capability names exchanged in hello frames (protocol.md section 3). */
object Features {
    const val HEARTBEAT: String = "heartbeat"
    const val REQUEST: String = "request"
    const val FS: String = "fs"
    const val BYE: String = "bye"

    /** `fs.read` accepts `offset` / `length` and `fs.write` accepts `append` (protocol.md 6.1). */
    const val FS_CHUNKED: String = "fs.chunked"

    /** The peer understands the `pending` hello and sends `qr_token` (protocol.md 3.1). */
    const val PAIRING: String = "pairing"

    /** Declared by AutoJs6 6.8.1+ builds that can reach 3-Probe Debugger (protocol.md 11.1). */
    const val DAP: String = "dap"

    /**
     * `script` frames for scripts started by this connection (protocol.md section 12, AutoJs6 6.8.1+). The VSCode
     * extension does not declare it; this client does, so that run sessions last until the script ends (P3.3).
     */
    const val SCRIPT_LIFECYCLE: String = "script.lifecycle"

    /** Features this client declares: the set of the VSCode extension plus [SCRIPT_LIFECYCLE]. */
    val CLIENT: List<String> = listOf(HEARTBEAT, REQUEST, FS, BYE, FS_CHUNKED, PAIRING, SCRIPT_LIFECYCLE)
}

/** Why a side closes the connection on purpose (protocol.md 5.1). */
enum class ByeReason(val wire: String, val allowsReconnect: Boolean) {
    /** Explicit disconnect by the person; the peer must not reconnect and must not restore it on startup. */
    USER("user", false),

    /** The process exits (IDE shutdown); the peer may reconnect later. */
    SHUTDOWN("shutdown", true),

    /** About to restart; the peer may reconnect. */
    RESTART("restart", true),

    /** A new connection to the same target replaced this one; the peer must not reconnect (the new one exists). */
    REPLACED("replaced", false);

    companion object {
        fun of(wire: String?): ByeReason? = entries.firstOrNull { it.wire.equals(wire, ignoreCase = true) }
    }
}

/**
 * Envelope of a JSON frame: `{ "id"?: number, "type": string, "data"?: any, "md5"?: string }`.
 * [data] is usually a [JsonObject]; it is kept as a tree so that unknown fields survive.
 */
class Message(
    val type: String,
    val id: Long? = null,
    val data: JsonElement? = null,
    val md5: String? = null,
) {

    /** [data] as an object, or an empty object when it is absent or not an object. */
    val dataObject: JsonObject get() = data as? JsonObject ?: JsonObject()

    fun withId(newId: Long): Message = Message(type, newId, data, md5)

    fun toJson(): JsonObject = JsonObject().apply {
        if (this@Message.id != null) addProperty("id", this@Message.id)
        addProperty("type", type)
        if (data != null) add("data", data)
        if (md5 != null) addProperty("md5", md5)
    }

    override fun toString(): String = "Message(type=$type, id=$id)"
}

/** A JSON frame whose payload is not valid UTF-8, not valid JSON, not an object or has no string `type`. */
class MalformedMessageException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Converts between [Message] and JSON frame payloads. */
object MessageCodec {

    /** Gson without HTML escaping, so that `<` and `=` in scripts stay readable on the wire. */
    val gson: Gson = GsonBuilder().disableHtmlEscaping().create()

    fun encode(message: Message): ByteArray = gson.toJson(message.toJson()).toByteArray(StandardCharsets.UTF_8)

    /** Parses a JSON frame payload. Throws [MalformedMessageException] instead of guessing at broken input. */
    fun decode(payload: ByteArray): Message {
        val text = try {
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(payload))
                .toString()
        } catch (e: CharacterCodingException) {
            throw MalformedMessageException("JSON frame payload is not valid UTF-8 (${payload.size} bytes)", e)
        }
        val element = try {
            JsonParser.parseString(text)
        } catch (e: JsonParseException) {
            throw MalformedMessageException("JSON frame payload is not valid JSON (${payload.size} bytes)", e)
        }
        val obj = element as? JsonObject ?: throw MalformedMessageException("JSON frame payload is not an object")
        val type = obj.stringOrNull("type") ?: throw MalformedMessageException("JSON message has no string type")
        val id = (obj["id"] as? JsonPrimitive)?.takeIf { it.isNumber }?.asNumber?.toLong()
        val md5 = obj.stringOrNull("md5")
        return Message(type, id, obj["data"]?.takeUnless { it.isJsonNull }, md5)
    }
}

/* Typed payloads. */

/** `hello` sent by AutoJs6 (protocol.md section 3). */
data class DeviceHello(
    val deviceName: String,
    val deviceId: String,
    val appVersion: String,
    val appVersionCode: Int,
    /** 1 when absent (AutoJs6 before 6.8.0). */
    val protocolVersion: Int,
    val features: List<String>,
    /** One-time token copied from the IDE's connection QR code. */
    val qrToken: String?,
) {
    fun hasFeature(name: String): Boolean = features.contains(name)

    fun toJson(): JsonObject = JsonObject().apply {
        addProperty("device_name", deviceName)
        addProperty("device_id", deviceId)
        addProperty("app_version", appVersion)
        addProperty("app_version_code", appVersionCode)
        addProperty("protocol_version", protocolVersion)
        add("features", JsonArray().apply { features.forEach { add(it) } })
        if (qrToken != null) addProperty("qr_token", qrToken)
    }

    companion object {
        /** Lenient like the VSCode extension: missing or malformed fields get neutral values. */
        fun parse(data: JsonObject, fallbackId: String): DeviceHello = DeviceHello(
            deviceName = data.stringOrNull("device_name")?.takeIf { it.isNotBlank() } ?: "unknown device",
            deviceId = data.stringOrNull("device_id")?.takeIf { it.isNotBlank() } ?: fallbackId,
            appVersion = data.stringOrNull("app_version") ?: "",
            appVersionCode = data.intOrNull("app_version_code") ?: 0,
            protocolVersion = data.intOrNull("protocol_version")?.takeIf { it > 0 } ?: 1,
            features = (data["features"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.asString } ?: emptyList(),
            qrToken = data.stringOrNull("qr_token")?.takeIf { it.isNotEmpty() },
        )
    }
}

/** `hello` sent by this client (protocol.md 3 and 3.2, roadmap appendix B). */
data class ClientHello(
    /** Compatibility value: the VSCode extension version whose protocol this client implements (T5). */
    val extensionVersion: String,
    val protocolVersion: Int,
    val features: List<String>,
    val name: String?,
    val platform: String?,
    val client: String,
    val clientVersion: String,
    val ide: String?,
    val errorMessage: String? = null,
    val pending: Boolean = false,
) {
    fun toJson(): JsonObject = JsonObject().apply {
        addProperty("extensionVersion", extensionVersion)
        addProperty("protocolVersion", protocolVersion)
        add("features", JsonArray().apply { features.forEach { add(it) } })
        if (name != null) addProperty("name", name)
        if (platform != null) addProperty("platform", platform)
        addProperty("client", client)
        addProperty("clientVersion", clientVersion)
        if (ide != null) addProperty("ide", ide)
        if (errorMessage != null) addProperty("errorMessage", errorMessage)
        if (pending) addProperty("pending", true)
    }

    companion object {
        fun parse(data: JsonObject): ClientHello = ClientHello(
            extensionVersion = data.stringOrNull("extensionVersion") ?: "",
            protocolVersion = data.intOrNull("protocolVersion") ?: 1,
            features = (data["features"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.asString } ?: emptyList(),
            name = data.stringOrNull("name"),
            platform = data.stringOrNull("platform"),
            client = data.stringOrNull("client") ?: "vscode",
            clientVersion = data.stringOrNull("clientVersion") ?: "",
            ide = data.stringOrNull("ide"),
            errorMessage = data.stringOrNull("errorMessage"),
            pending = (data["pending"] as? JsonPrimitive)?.let { it.isBoolean && it.asBoolean } ?: false,
        )
    }
}

/** Builders for the messages this client sends. */
object Messages {

    fun hello(hello: ClientHello): Message = Message(MessageType.HELLO, data = hello.toJson())

    fun ping(timestamp: Long): Message = Message(MessageType.PING, data = JsonObject().apply { addProperty("ts", timestamp) })

    /** Answers a ping with the same data; pongs carry no id (like the VSCode extension). */
    fun pong(pingData: JsonElement?): Message = Message(MessageType.PONG, data = (pingData as? JsonObject)?.deepCopy() ?: JsonObject())

    fun bye(reason: ByeReason): Message = Message(MessageType.BYE, data = JsonObject().apply { addProperty("reason", reason.wire) })

    fun request(id: Long, method: String, params: JsonObject): Message =
        Message(MessageType.REQUEST, id, JsonObject().apply {
            addProperty("method", method)
            add("params", params)
        })

    fun log(line: String): Message = Message(MessageType.LOG, data = JsonObject().apply { addProperty("log", line) })

    fun response(id: Long, ok: Boolean, result: JsonElement?, error: String?): Message =
        Message(MessageType.RESPONSE, id, JsonObject().apply {
            addProperty("ok", ok)
            if (result != null) add("result", result)
            if (error != null) addProperty("error", error)
        })
}

/** `response` data (protocol.md section 6). */
data class ResponseData(val ok: Boolean, val result: JsonElement?, val error: String?) {
    companion object {
        fun parse(data: JsonObject): ResponseData = ResponseData(
            ok = (data["ok"] as? JsonPrimitive)?.let { it.isBoolean && it.asBoolean } ?: false,
            result = data["result"]?.takeUnless { it.isJsonNull },
            error = data.stringOrNull("error"),
        )
    }
}

/* JSON helpers shared by the protocol module. */

internal fun JsonObject.stringOrNull(name: String): String? {
    val value = this[name] as? JsonPrimitive ?: return null
    return if (value.isString || value.isNumber || value.isBoolean) value.asString else null
}

internal fun JsonObject.intOrNull(name: String): Int? {
    val value = this[name] as? JsonPrimitive ?: return null
    return when {
        value.isNumber -> value.asNumber.toInt()
        value.isString -> value.asString.trim().toIntOrNull()
        else -> null
    }
}

internal fun JsonObject.longOrNull(name: String): Long? {
    val value = this[name] as? JsonPrimitive ?: return null
    return when {
        value.isNumber -> value.asNumber.toLong()
        value.isString -> value.asString.trim().toLongOrNull()
        else -> null
    }
}

internal fun JsonObject.booleanOrNull(name: String): Boolean? {
    val value = this[name] as? JsonPrimitive ?: return null
    return if (value.isBoolean) value.asBoolean else null
}
