package io.github.supermonster003.autojs6.devprotocol.message

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.supermonster003.autojs6.devprotocol.command.Commands
import io.github.supermonster003.autojs6.devprotocol.command.ProjectCommand
import io.github.supermonster003.autojs6.devprotocol.command.ScriptCommand
import io.github.supermonster003.autojs6.devprotocol.command.ScriptPayload
import io.github.supermonster003.autojs6.devprotocol.connection.ClientIdentity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** P1.1: the message model (hello, command, bytes_command, log, ping, pong, bye, request, response) and payload checks. */
class MessageCodecTest {

    private fun roundTrip(message: Message): Message = MessageCodec.decode(MessageCodec.encode(message))

    private fun wire(message: Message): JsonObject = JsonParser.parseString(MessageCodec.encode(message).toString(Charsets.UTF_8)).asJsonObject

    @Test
    fun everyMessageTypeRoundTrips() {
        val hello = roundTrip(Messages.hello(ClientIdentity("1.0.0", ide = "WebStorm 2026.2", name = "PC", platform = "darwin").hello()).withId(1))
        assertEquals(MessageType.HELLO, hello.type)
        assertEquals(1L, hello.id)

        val run = roundTrip(Commands.script(ScriptCommand.RUN, ScriptPayload("D:\\demo\\main.js", "main.js", "toast('<hi> & 你好')", "lib\\main.js")))
        assertEquals("run", run.dataObject["command"].asString)
        assertEquals("toast('<hi> & 你好')", run.dataObject["script"].asString)
        assertEquals("lib/main.js", run.dataObject["path"].asString, "relative paths are sent as POSIX paths")

        val bytesCommand = roundTrip(Commands.projectCommand(ProjectCommand.SAVE_PROJECT, "0123456789abcdef0123456789abcdef", "D:\\demo", "demo", true, listOf("a\\b.js")))
        assertEquals(MessageType.BYTES_COMMAND, bytesCommand.type)
        assertEquals("0123456789abcdef0123456789abcdef", bytesCommand.md5)
        assertEquals("save_project", bytesCommand.dataObject["command"].asString)
        assertTrue(bytesCommand.dataObject["override"].asBoolean)
        assertEquals("a/b.js", bytesCommand.dataObject["deletedFiles"].asJsonArray[0].asString)

        assertEquals("line 1", roundTrip(Messages.log("line 1")).dataObject["log"].asString)
        assertEquals(42L, roundTrip(Messages.ping(42)).dataObject["ts"].asLong)
        val pong = roundTrip(Messages.pong(Messages.ping(7).data))
        assertEquals(7L, pong.dataObject["ts"].asLong)
        assertNull(pong.id)
        assertEquals("replaced", roundTrip(Messages.bye(ByeReason.REPLACED)).dataObject["reason"].asString)

        val request = roundTrip(Messages.request(12, "fs.list", JsonObject().apply { addProperty("path", "/sdcard/脚本") }))
        assertEquals(12L, request.id)
        assertEquals("fs.list", request.dataObject["method"].asString)
        assertEquals("/sdcard/脚本", request.dataObject["params"].asJsonObject["path"].asString)

        val ok = ResponseData.parse(roundTrip(Messages.response(12, true, JsonObject().apply { addProperty("x", 1) }, null)).dataObject)
        assertTrue(ok.ok)
        assertEquals(1, ok.result!!.asJsonObject["x"].asInt)
        val failed = ResponseData.parse(roundTrip(Messages.response(13, false, null, "Not found: /sdcard/x")).dataObject)
        assertFalse(failed.ok)
        assertEquals("Not found: /sdcard/x", failed.error)
    }

    @Test
    fun clientHelloCarriesTheIdentityOfAppendixB() {
        val data = wire(Messages.hello(ClientIdentity("1.0.0", ide = "  WebStorm 2026.2  ", name = "DESKTOP-PC", platform = "win32").hello())).getAsJsonObject("data")
        assertEquals("1.1.0", data["extensionVersion"].asString, "compatibility value for released hosts (T5)")
        assertEquals(2, data["protocolVersion"].asInt)
        assertEquals(listOf("heartbeat", "request", "fs", "bye", "fs.chunked", "pairing", "script.lifecycle"), data["features"].asJsonArray.map { it.asString })
        assertEquals("DESKTOP-PC", data["name"].asString)
        assertEquals("win32", data["platform"].asString)
        assertEquals("jetbrains", data["client"].asString)
        assertEquals("1.0.0", data["clientVersion"].asString)
        assertEquals("WebStorm 2026.2", data["ide"].asString)
        assertFalse(data.has("errorMessage"))
        assertFalse(data.has("pending"))

        val long = ClientIdentity("1.0.0", ide = "x".repeat(100)).hello(errorMessage = "too old", pending = true)
        assertEquals(64, long.ide!!.length, "the host cuts ide to 64 characters, so do we")
        val json = long.toJson()
        assertEquals("too old", json["errorMessage"].asString)
        assertTrue(json["pending"].asBoolean)
        assertNull(ClientIdentity("1.0.0", ide = "   ").hello().ide)
    }

    @Test
    fun platformNamesFollowNodeJs() {
        assertEquals("win32", ClientIdentity.currentPlatform("Windows 11"))
        assertEquals("darwin", ClientIdentity.currentPlatform("Mac OS X"))
        assertEquals("linux", ClientIdentity.currentPlatform("Linux"))
    }

    @Test
    fun deviceHelloIsParsedLeniently() {
        val full = DeviceHello.parse(JsonParser.parseString(
            """{"device_name":"Xiaomi M2004J19C","app_version":"6.8.0","app_version_code":"6640","device_id":"abc","protocol_version":2,"features":["fs.chunked","pairing"],"qr_token":"k3J"}""",
        ).asJsonObject, "1.2.3.4")
        assertEquals(DeviceHello("Xiaomi M2004J19C", "abc", "6.8.0", 6640, 2, listOf("fs.chunked", "pairing"), "k3J"), full)
        assertTrue(full.hasFeature("pairing"))

        val legacy = DeviceHello.parse(JsonParser.parseString("""{"app_version":"6.7.0","app_version_code":3591}""").asJsonObject, "1.2.3.4")
        assertEquals(1, legacy.protocolVersion, "a missing protocol_version means v1")
        assertEquals("1.2.3.4", legacy.deviceId, "the remote address stands in for a missing device id")
        assertEquals("unknown device", legacy.deviceName)
        assertEquals(emptyList<String>(), legacy.features)
        assertNull(legacy.qrToken)
    }

    @Test
    fun invalidPayloadsAreRejectedWithoutGuessing() {
        // Lone continuation byte and a truncated 3-byte sequence: not UTF-8.
        val notUtf8 = byteArrayOf('{'.code.toByte(), '"'.code.toByte(), 0x80.toByte(), '"'.code.toByte(), '}'.code.toByte())
        assertThrows(MalformedMessageException::class.java) { MessageCodec.decode(notUtf8) }
        assertThrows(MalformedMessageException::class.java) { MessageCodec.decode(byteArrayOf(0xE4.toByte(), 0xB8.toByte())) }
        assertThrows(MalformedMessageException::class.java) { MessageCodec.decode("not json {".toByteArray()) }
        assertThrows(MalformedMessageException::class.java) { MessageCodec.decode("[1,2]".toByteArray()) }
        assertThrows(MalformedMessageException::class.java) { MessageCodec.decode("""{"data":{}}""".toByteArray()) }
        assertThrows(MalformedMessageException::class.java) { MessageCodec.decode("""{"type":{"x":1}}""".toByteArray()) }
        val ok = MessageCodec.decode("""{"type":"log","data":{"log":"日志"}}""".toByteArray(Charsets.UTF_8))
        assertEquals("日志", ok.dataObject["log"].asString)
    }

    @Test
    fun byeReasonsAndReconnectRules() {
        assertEquals(ByeReason.USER, ByeReason.of("user"))
        assertEquals(ByeReason.SHUTDOWN, ByeReason.of("SHUTDOWN"))
        assertNull(ByeReason.of("other"))
        assertFalse(ByeReason.USER.allowsReconnect)
        assertTrue(ByeReason.SHUTDOWN.allowsReconnect)
        assertTrue(ByeReason.RESTART.allowsReconnect)
        assertFalse(ByeReason.REPLACED.allowsReconnect)
    }
}
