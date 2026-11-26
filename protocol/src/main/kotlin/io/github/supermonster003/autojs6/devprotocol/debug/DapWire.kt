package io.github.supermonster003.autojs6.devprotocol.debug

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import io.github.supermonster003.autojs6.devprotocol.message.MessageCodec
import io.github.supermonster003.autojs6.devprotocol.message.booleanOrNull
import io.github.supermonster003.autojs6.devprotocol.message.longOrNull
import io.github.supermonster003.autojs6.devprotocol.message.stringOrNull
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets

/** A stream that cannot be DAP: bad header, oversized body, or a body that is not a message object. */
class DapWireException(message: String) : IOException(message)

/**
 * Base protocol of the Debug Adapter Protocol: `Content-Length` framed UTF-8 JSON, as spoken on the TCP port of
 * 3-Probe Debugger and by LSP4IJ (3-Probe P9.2; VSCode extension `dapWire.ts`).
 */
object DapWire {
    const val MAX_MESSAGE_BYTES: Int = 16 * 1024 * 1024
    const val MAX_HEADER_BYTES: Int = 16 * 1024

    /** Frames [message]; throws [DapWireException] above [MAX_MESSAGE_BYTES]. */
    fun encode(message: JsonObject): ByteArray {
        val body = MessageCodec.gson.toJson(message).toByteArray(StandardCharsets.UTF_8)
        if (body.size > MAX_MESSAGE_BYTES) throw DapWireException("DAP message of ${body.size} bytes exceeds $MAX_MESSAGE_BYTES bytes")
        val header = "Content-Length: ${body.size}\r\n\r\n".toByteArray(StandardCharsets.US_ASCII)
        return header + body
    }

    /** Parses a body: a JSON object with a string `type`. */
    fun parseBody(text: String): JsonObject {
        val element = try {
            JsonParser.parseString(text)
        } catch (e: JsonParseException) {
            throw DapWireException("DAP body is not JSON")
        }
        val obj = element as? JsonObject ?: throw DapWireException("DAP body is not a message object")
        if (Dap.string(obj["type"]) == null) throw DapWireException("DAP body is not a message object")
        return obj
    }

    /**
     * A short description for logs: kind, command or event, sequence numbers and size, never arguments or bodies (they
     * may hold script sources, evaluated expressions, variable values, tokens or pairing keys).
     */
    fun describe(message: JsonObject, bytes: Int? = null): String {
        val type = message.stringOrNull("type") ?: "?"
        val what = if (type == "event") message.stringOrNull("event") else message.stringOrNull("command")
        val parts = mutableListOf(type, what ?: "?", "seq ${message.longOrNull("seq") ?: "?"}")
        if (type == "response") {
            parts += "request_seq ${message.longOrNull("request_seq") ?: "?"}"
            parts += if (message.booleanOrNull("success") == true) "ok" else "failed ${message.stringOrNull("message").orEmpty()}".take(80)
        }
        if (bytes != null) parts += "$bytes bytes"
        return parts.joinToString(" | ")
    }

    /** Parses the header block (without the blank line); returns the body length. */
    internal fun parseHeader(header: String): Int {
        var length = -1
        for (line in header.split("\r\n")) {
            val colon = line.indexOf(':')
            if (colon <= 0) throw DapWireException("malformed DAP header line \"${line.take(64)}\"")
            if (!line.substring(0, colon).trim().equals("content-length", ignoreCase = true)) continue
            val value = line.substring(colon + 1).trim()
            if (!value.matches(Regex("\\d{1,10}")) || length >= 0) throw DapWireException("invalid Content-Length")
            val parsed = value.toLong()
            if (parsed > MAX_MESSAGE_BYTES) throw DapWireException("DAP message of $parsed bytes exceeds $MAX_MESSAGE_BYTES bytes")
            length = parsed.toInt()
        }
        if (length < 0) throw DapWireException("missing Content-Length")
        return length
    }
}

/** Blocking reader of framed messages. */
class DapReader(private val input: InputStream) {

    /** Size of the body of the message last returned by [read]. */
    var lastSize: Int = 0
        private set

    /** The next message, or `null` at a clean end of stream (between messages). */
    fun read(): JsonObject? {
        val header = readHeader() ?: return null
        val length = DapWire.parseHeader(header)
        val body = ByteArray(length)
        var done = 0
        while (done < length) {
            val n = input.read(body, done, length - done)
            if (n < 0) throw EOFException("DAP stream ended inside a message")
            done += n
        }
        lastSize = length
        return DapWire.parseBody(String(body, StandardCharsets.UTF_8))
    }

    private fun readHeader(): String? {
        val buffer = ByteArrayOutputStream()
        var matched = 0
        while (true) {
            val b = input.read()
            if (b < 0) {
                if (buffer.size() == 0) return null
                throw EOFException("DAP stream ended inside a header")
            }
            buffer.write(b)
            matched = when {
                b == '\r'.code && (matched == 0 || matched == 2) -> matched + 1
                b == '\n'.code && (matched == 1 || matched == 3) -> matched + 1
                b == '\r'.code -> 1
                else -> 0
            }
            if (matched == 4) {
                val bytes = buffer.toByteArray()
                return String(bytes, 0, bytes.size - 4, StandardCharsets.US_ASCII)
            }
            if (buffer.size() > DapWire.MAX_HEADER_BYTES) throw DapWireException("DAP header too long")
        }
    }
}

/** Accessors and builders of DAP messages kept as JSON trees (unknown fields survive forwarding). */
object Dap {
    fun type(message: JsonObject): String? = message.stringOrNull("type")
    fun seq(message: JsonObject): Long? = message.longOrNull("seq")
    fun command(message: JsonObject): String? = message.stringOrNull("command")
    fun event(message: JsonObject): String? = message.stringOrNull("event")
    fun requestSeq(message: JsonObject): Long? = message.longOrNull("request_seq")
    fun arguments(message: JsonObject): JsonObject? = message["arguments"] as? JsonObject
    fun body(message: JsonObject): JsonObject? = message["body"] as? JsonObject

    fun isRequest(message: JsonObject, command: String? = null): Boolean =
        type(message) == "request" && (command == null || command(message) == command)

    fun isEvent(message: JsonObject, event: String? = null): Boolean =
        type(message) == "event" && (event == null || event(message) == event)

    fun isResponse(message: JsonObject): Boolean = type(message) == "response"

    /** A response to [request]; a failure carries [error] both as `message` and as a DAP `body.error` shown to the user. */
    fun response(seq: Long, request: JsonObject, error: String? = null, body: JsonObject? = null): JsonObject = JsonObject().apply {
        addProperty("seq", seq)
        addProperty("type", "response")
        addProperty("request_seq", seq(request) ?: 0)
        addProperty("command", command(request) ?: "")
        addProperty("success", error == null)
        if (error != null) {
            addProperty("message", error)
            add("body", JsonObject().apply {
                add("error", JsonObject().apply {
                    addProperty("id", 9000)
                    // Braces start DAP format variables (VSCode extension `ForwardingDebugAdapter.respond`).
                    addProperty("format", "AutoJs6: " + error.replace("{", "").replace("}", ""))
                    addProperty("showUser", true)
                })
            })
        } else if (body != null) {
            add("body", body)
        }
    }

    fun event(seq: Long, event: String, body: JsonObject? = null): JsonObject = JsonObject().apply {
        addProperty("seq", seq)
        addProperty("type", "event")
        addProperty("event", event)
        if (body != null) add("body", body)
    }

    fun output(seq: Long, category: String, text: String): JsonObject =
        event(seq, "output", JsonObject().apply {
            addProperty("category", category)
            addProperty("output", text)
        })

    /** Deep copy, so that hooks may change a message without touching the original. */
    fun copy(message: JsonObject): JsonObject = message.deepCopy()

    internal fun string(element: JsonElement?): String? = (element as? JsonPrimitive)?.takeIf { it.isString }?.asString
}
