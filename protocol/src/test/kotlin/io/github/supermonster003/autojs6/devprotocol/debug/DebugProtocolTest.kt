package io.github.supermonster003.autojs6.devprotocol.debug

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.supermonster003.autojs6.devprotocol.RemoteRequestException
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionOptions
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionType
import io.github.supermonster003.autojs6.devprotocol.connection.RequestChannel
import io.github.supermonster003.autojs6.devprotocol.message.Features
import io.github.supermonster003.autojs6.devprotocol.request.RequestMethod
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.EOFException
import java.nio.charset.StandardCharsets
import java.util.concurrent.CompletableFuture

/** 3-Probe P9.2: DAP framing, the tunnel, pairing keys, path rewriting, configurations and the bootstrap. */
class DebugProtocolTest {

    private fun json(text: String): JsonObject = JsonParser.parseString(text).asJsonObject

    @Test
    fun framesRoundTripAndKeepUnknownFields() {
        val first = json("""{"seq":1,"type":"request","command":"initialize","arguments":{"clientID":"autojs6-jetbrains","x":[1,{"y":"\u4e2d"}]}}""")
        val second = json("""{"seq":2,"type":"event","event":"output","body":{"output":"a\r\nb"}}""")
        val bytes = DapWire.encode(first) + DapWire.encode(second)
        val reader = DapReader(ByteArrayInputStream(bytes))
        assertEquals(first, reader.read())
        assertEquals(second, reader.read())
        assertNull(reader.read())
    }

    @Test
    fun headersAreCheckedStrictly() {
        fun read(text: String) = DapReader(ByteArrayInputStream(text.toByteArray(StandardCharsets.UTF_8))).read()
        assertEquals("event", Dap.type(read("content-length: 15\r\nX-Other: 1\r\n\r\n{\"type\":\"event\"}".replace("15", "16"))!!))
        assertThrows(DapWireException::class.java) { read("Content-Type: x\r\n\r\n{}") }
        assertThrows(DapWireException::class.java) { read("Content-Length: 99999999999\r\n\r\n") }
        assertThrows(DapWireException::class.java) { read("Content-Length: ${DapWire.MAX_MESSAGE_BYTES + 1}\r\n\r\n") }
        assertThrows(DapWireException::class.java) { read("Content-Length: 2\r\n\r\n[]") }
        assertThrows(DapWireException::class.java) { read("Content-Length: 12\r\n\r\n{\"type\":1.5}") }
        assertThrows(DapWireException::class.java) { read("garbage\r\n\r\n") }
        assertThrows(EOFException::class.java) { read("Content-Length: 10\r\n\r\n{}") }
        assertThrows(EOFException::class.java) { read("Content-Len") }
    }

    @Test
    fun failedResponsesCarryAUserVisibleError() {
        val request = json("""{"seq":7,"type":"request","command":"launch","arguments":{}}""")
        val response = Dap.response(1_000_000_000L, request, "cannot {reach} it")
        assertEquals(7L, Dap.requestSeq(response))
        assertEquals("launch", Dap.command(response))
        assertFalse(response["success"].asBoolean)
        assertEquals("cannot {reach} it", response["message"].asString)
        val error = Dap.body(response)!!["error"].asJsonObject
        assertEquals("AutoJs6: cannot reach it", error["format"].asString)
        assertTrue(error["showUser"].asBoolean)
        val described = DapWire.describe(json("""{"seq":3,"type":"request","command":"launch","arguments":{"pairingKey":"0123456789abcdef0123"}}"""))
        assertFalse(described.contains("0123456789abcdef"), described)
    }

    @Test
    fun tunnelFramesFollowProtocol112() {
        assertEquals("""{"kind":"open","clientName":"IntelliJ IDEA"}""", DapTunnel.openFrame(" IntelliJ\u0001 IDEA ").toString())
        assertEquals("""{"kind":"open"}""", DapTunnel.openFrame("\u0000").toString())
        val long = "\u4e2d".repeat(200)
        val truncated = DapTunnel.openFrame(long)["clientName"].asString
        assertTrue(truncated.toByteArray(StandardCharsets.UTF_8).size <= DapTunnel.MAX_CLIENT_NAME_BYTES)
        assertEquals(85, truncated.length)

        val message = json("""{"seq":1,"type":"request","command":"threads"}""")
        val frame = DapTunnel.messageFrame(message)
        val incoming = DapTunnel.read(frame) as DapTunnel.Incoming.Dap
        assertEquals(message, incoming.message)

        val closed = DapTunnel.read(json("""{"kind":"close","errorCode":"not_running","errorMessage":""}""")) as DapTunnel.Incoming.Closed
        assertEquals("not_running", closed.errorCode)
        assertNull(closed.errorMessage)
        assertTrue(DapTunnel.read(json("""{"kind":"open"}""")) is DapTunnel.Incoming.Ignored)
        assertTrue(DapTunnel.read(null) is DapTunnel.Incoming.Ignored)
        assertThrows(TunnelFrameException::class.java) { DapTunnel.read(json("""{"kind":"message"}""")) }
        assertThrows(TunnelFrameException::class.java) { DapTunnel.read(json("""{"kind":"message","payload":"[1]"}""")) }
        assertEquals("the debug service of 3-Probe Debugger is not running (not_running)", DebugTexts.ENGLISH.tunnelClosed("not_running", null))
    }

    @Test
    fun pairingArgumentsGoIntoLaunchAndAttachOnly() {
        assertEquals("device:abc", DebugPairing.identity("abc", "10.0.0.2"))
        assertEquals("address:host.lan", DebugPairing.identity(null, "Host.LAN"))
        assertNull(DebugPairing.identity("", null))

        val key = "0123456789abcdef0123456789abcdef"
        val launch = json("""{"seq":1,"type":"request","command":"launch","arguments":{"program":"/a.js"}}""")
        assertTrue(DebugPairing.addArguments(launch, key))
        assertEquals(key, Dap.arguments(launch)!!["pairingKey"].asString)
        assertTrue(Dap.arguments(launch)!!["savesPairingKey"].asBoolean)

        val withToken = json("""{"seq":1,"type":"request","command":"attach","arguments":{"token":"t"}}""")
        assertFalse(DebugPairing.addArguments(withToken, key))
        assertNull(Dap.arguments(withToken)!!["pairingKey"])
        assertTrue(Dap.arguments(withToken)!!["savesPairingKey"].asBoolean)

        val noArguments = json("""{"seq":1,"type":"request","command":"attach"}""")
        assertFalse(DebugPairing.addArguments(noArguments, null))
        assertTrue(Dap.arguments(noArguments)!!["savesPairingKey"].asBoolean)

        val threads = json("""{"seq":1,"type":"request","command":"threads"}""")
        assertFalse(DebugPairing.addArguments(threads, key))
        assertNull(threads["arguments"])

        val store = DebugPairing.readKeyEvent(json("""{"action":"store","key":"$key","deviceName":"Pixel"}""")) as DebugPairing.Action.Store
        assertEquals(key, store.key)
        assertEquals("Pixel", store.deviceName)
        assertTrue(DebugPairing.readKeyEvent(json("""{"action":"forget"}""")) is DebugPairing.Action.Forget)
        assertNull(DebugPairing.readKeyEvent(json("""{"action":"store","key":"xyz"}""")))
        assertNull(DebugPairing.readKeyEvent(json("""{"action":"other"}""")))
    }

    @Test
    fun pathsAreRewrittenBothWays() {
        val rewriter = DebugPaths.rewriter(
            toDevice = { if (it == "C:/copies/main.js") "/sdcard/Scripts/main.js" else null },
            toLocal = { if (it == "/sdcard/Scripts/main.js") "C:/copies/main.js" else null },
        )
        val request = json("""{"seq":1,"type":"request","command":"setBreakpoints","arguments":{"source":{"path":"C:/copies/main.js"},"lines":[3]}}""")
        rewriter.toAdapter(request)
        assertEquals("/sdcard/Scripts/main.js", Dap.arguments(request)!!["source"].asJsonObject["path"].asString)

        val response = json(
            """{"seq":2,"type":"response","request_seq":5,"command":"stackTrace","success":true,"body":{"stackFrames":[
            {"id":1,"source":{"path":"/sdcard/Scripts/main.js"}},
            {"id":2,"source":{"path":"/sdcard/Scripts/main.js","sourceReference":4}},
            {"id":3,"source":{"path":"/sdcard/Scripts/other.js"}},
            {"id":4,"source":{"path":"//sdcard/Scripts/main.js"}}]}}""",
        )
        rewriter.toClient(response)
        val paths = Dap.body(response)!!["stackFrames"].asJsonArray.map { it.asJsonObject["source"].asJsonObject["path"].asString }
        assertEquals(listOf("C:/copies/main.js", "/sdcard/Scripts/main.js", "/sdcard/Scripts/other.js", "//sdcard/Scripts/main.js"), paths)

        val event = json("""{"seq":3,"type":"event","event":"loadedSource","body":{"source":{"path":"/sdcard/Scripts/main.js","sources":[{"path":"/sdcard/Scripts/main.js"}]}}}""")
        rewriter.toClient(event)
        val source = Dap.body(event)!!["source"].asJsonObject
        assertEquals("C:/copies/main.js", source["path"].asString)
        assertEquals("C:/copies/main.js", source["sources"].asJsonArray[0].asJsonObject["path"].asString)
    }

    @Test
    fun scriptKindsFollowTheFileNameRules() {
        val kinds = mapOf(
            "main.js" to ScriptKind.JAVASCRIPT, "a/b/Main.JS" to ScriptKind.JAVASCRIPT, "c:\\x\\app.ts" to ScriptKind.TYPESCRIPT,
            "view.tsx" to ScriptKind.TYPESCRIPT, "server.mjs" to ScriptKind.NODE, "lib.cjs" to ScriptKind.NODE,
            "x.mts" to ScriptKind.NODE, "x.cts" to ScriptKind.NODE, "index.node.js" to ScriptKind.NODE,
            "types.d.ts" to ScriptKind.UNSUPPORTED, "x.d.mts" to ScriptKind.UNSUPPORTED, "a.bun.js" to ScriptKind.UNSUPPORTED,
            "a.quickjs.ts" to ScriptKind.UNSUPPORTED, "main.py" to ScriptKind.UNSUPPORTED, "project.json" to ScriptKind.UNSUPPORTED,
        )
        for ((name, kind) in kinds) assertEquals(kind, DebugConfigs.scriptKindOf(name), name)
        assertTrue(ScriptKind.TYPESCRIPT.isRhino)
        assertFalse(ScriptKind.NODE.isRhino)
        assertTrue(ScriptKind.NODE.isDebuggable)
        assertTrue(ScriptKind.JAVASCRIPT.isDebuggable)
        assertFalse(ScriptKind.UNSUPPORTED.isDebuggable)
    }

    @Test
    fun childLaunchesAreRecognized() {
        assertTrue(DebugConfigs.isChildLaunch(json("""{"seq":1,"type":"request","command":"launch","arguments":{"targetId":"t1","targetName":"x"}}""")))
        assertFalse(DebugConfigs.isChildLaunch(json("""{"seq":1,"type":"request","command":"launch","arguments":{"targetId":"t1","program":"/a.js"}}""")))
        assertFalse(DebugConfigs.isChildLaunch(json("""{"seq":1,"type":"request","command":"launch","arguments":{"targetId":""}}""")))
        assertFalse(DebugConfigs.isChildLaunch(json("""{"seq":1,"type":"request","command":"attach","arguments":{"targetId":"t1"}}""")))
        // Gson's JsonPrimitive.equals takes 60000 and 60000.0 as equal, so compare the text.
        assertEquals(
            """{"a":60000,"b":[1,2.5,0],"c":{"d":-3,"e":"7.0","f":true},"g":1.0E20}""",
            DebugConfigs.wholeNumbers(json("""{"a":60000.0,"b":[1.0,2.5,0.0],"c":{"d":-3.0,"e":"7.0","f":true},"g":1.0E20}""")).toString(),
        )
        assertEquals("a/b.js", DebugConfigs.posixRelativeInside("/sdcard/p/", "/sdcard/p/a/b.js"))
        assertNull(DebugConfigs.posixRelativeInside("/sdcard/p", "/sdcard/pq/b.js"))
        assertEquals("/sdcard/Scripts/x", DebugConfigs.joinRemotePath("/sdcard/Scripts", "x"))
        assertEquals(DebugTransport.TUNNEL, DebugTransport.of("tunnel"))
        assertNull(DebugTransport.of("udp"))
    }

    private class FakeChannel(private val features: Set<String>, private val answers: MutableList<Pair<String, Any?>>) : RequestChannel {
        val methods = ArrayList<String>()
        override val deviceName: String = "Pixel"
        override fun hasFeature(name: String): Boolean = name in features
        override val options: ConnectionOptions get() = ConnectionOptions.DEFAULT
        override fun request(method: String, params: JsonObject, timeoutMillis: Long?): CompletableFuture<JsonElement?> {
            methods += method
            val (expected, answer) = answers.removeAt(0)
            assertEquals(expected, method)
            return when (answer) {
                is Throwable -> CompletableFuture<JsonElement?>().apply { completeExceptionally(answer) }
                is String -> CompletableFuture.completedFuture(JsonParser.parseString(answer))
                else -> CompletableFuture.completedFuture(null)
            }
        }
    }

    @Test
    fun bootstrapStartsAStoppedServiceOnce() {
        val running = """{"supported":true,"available":true,"state":"running","dapPort":7781,"relayPort":0}"""
        val channel = FakeChannel(
            setOf(Features.REQUEST, Features.DAP),
            mutableListOf(
                RequestMethod.DEBUG_INFO to """{"supported":true,"available":true,"state":"stopped"}""",
                RequestMethod.DEBUG_START to running,
            ),
        )
        assertEquals(DebugReady(7781, null), DebugBootstrap.ready(channel, "6.8.1"))
        assertEquals(listOf(RequestMethod.DEBUG_INFO, RequestMethod.DEBUG_START), channel.methods)

        val failing = FakeChannel(
            setOf(Features.REQUEST, Features.DAP),
            mutableListOf(
                RequestMethod.DEBUG_INFO to """{"supported":true,"available":true,"state":"failed","lastError":"port in use"}""",
                RequestMethod.DEBUG_START to """{"supported":true,"available":true,"state":"failed","lastError":"port in use"}""",
            ),
        )
        val error = assertThrows(DebugProblemException::class.java) { DebugBootstrap.ready(failing, "6.8.1") }
        assertEquals("port in use", (error.problem as DebugProblem.StartFailed).detail)
    }

    @Test
    fun bootstrapExplainsWhyItCannotDebug() {
        fun problem(features: Set<String>, answer: Any?): DebugProblem =
            assertThrows(DebugProblemException::class.java) {
                DebugBootstrap.ready(FakeChannel(features, mutableListOf(RequestMethod.DEBUG_INFO to answer)), "6.8.0")
            }.problem

        assertTrue(problem(setOf(Features.REQUEST), RemoteRequestException(RequestMethod.DEBUG_INFO, "unknown method")) is DebugProblem.HostTooOld)
        assertTrue(problem(setOf(Features.REQUEST, Features.DAP), """{"supported":false}""") === DebugProblem.NoRemoteDebugging)
        val unavailable = problem(setOf(Features.REQUEST, Features.DAP), """{"supported":true,"available":false,"reason":"incompatible","pluginVersion":"1.0.0"}""")
        assertEquals(listOf(GuidanceAction.RETRY, GuidanceAction.AUTOJS6_RELEASES, GuidanceAction.LEARN_MORE), unavailable.actions)
        assertTrue(unavailable.englishText("Pixel").startsWith("3-Probe Debugger 1.0.0 on Pixel does not work"))
        assertFalse(unavailable.englishText("Pixel").contains(DebugProblem.FIRST_OPEN))
        // 3-Probe N1: a new install in the stopped state (activation_required) is told how to end that state.
        val stopped = problem(setOf(Features.REQUEST, Features.DAP), """{"supported":true,"available":false,"reason":"activation_required","state":"stopped"}""")
        assertEquals("3-Probe Debugger on Pixel has to be activated first. " + DebugProblem.FIRST_OPEN, stopped.englishText("Pixel"))
        assertEquals("Cannot reach 3-Probe Debugger on Pixel (adb: refused). " + DebugProblem.FIRST_OPEN, DebugProblem.Unreachable(listOf("adb: refused")).englishText("Pixel"))
        assertFalse(problem(setOf(Features.REQUEST, Features.DAP), """{"supported":true,"available":false,"reason":"plugin_disabled"}""").englishText("Pixel").contains(DebugProblem.FIRST_OPEN))
        assertThrows(DebugProblemException::class.java) { DebugBootstrap.ready(FakeChannel(emptySet(), mutableListOf()), "5.0.0") }
    }

    @Test
    fun debugInfoParsesPortsStrictly() {
        val info = DebugInfo.parse(json("""{"supported":true,"available":true,"state":"running","dapPort":7781.0,"relayPort":70000,"tunnel":true}"""))!!
        assertEquals(7781, info.dapPort)
        assertNull(info.relayPort)
        assertEquals(true, info.tunnel)
        assertNull(DebugInfo.parse(JsonParser.parseString("[]")))
        assertTrue(DebugBootstrap.judge(info) is DebugBootstrap.Verdict.Ready)
        assertTrue(DebugBootstrap.judge(info.copy(state = "starting")) === DebugBootstrap.Verdict.Wait)
        assertTrue(DebugBootstrap.judge(info.copy(state = "running", dapPort = null)) === DebugBootstrap.Verdict.Start)
    }

    @Test
    fun channelsArePlannedPerTransport() {
        fun kinds(transport: DebugTransport, type: ConnectionType, address: String?, serial: String?, dap: Boolean) =
            DebugBootstrap.planChannels(transport, type, address, serial, dap, "Pixel").map { it.kind }

        assertEquals(listOf("adb", "tunnel"), kinds(DebugTransport.AUTO, ConnectionType.SERVER_ADB, "127.0.0.1", "SERIAL", true))
        assertEquals(listOf("lan", "tunnel"), kinds(DebugTransport.AUTO, ConnectionType.CLIENT_LAN, "192.168.1.8", null, true))
        assertEquals(listOf("tunnel"), kinds(DebugTransport.AUTO, ConnectionType.SERVER_LAN, "::ffff:127.0.0.1", null, true))
        assertEquals(listOf("lan"), kinds(DebugTransport.TCP, ConnectionType.SERVER_LAN, "192.168.1.8", null, true))
        assertEquals(listOf("tunnel"), kinds(DebugTransport.TUNNEL, ConnectionType.SERVER_ADB, null, "SERIAL", true))
        val noTunnel = assertThrows(DebugProblemException::class.java) { kinds(DebugTransport.TUNNEL, ConnectionType.SERVER_ADB, null, "S", false) }
        assertEquals(DebugProblem.NoChannel.Kind.NO_TUNNEL, (noTunnel.problem as DebugProblem.NoChannel).kind)
        val noRoute = assertThrows(DebugProblemException::class.java) { kinds(DebugTransport.TCP, ConnectionType.SERVER_LAN, "127.0.0.1", null, true) }
        assertEquals(DebugProblem.NoChannel.Kind.NO_DIRECT_ROUTE, (noRoute.problem as DebugProblem.NoChannel).kind)
        assertThrows(DebugProblemException::class.java) { kinds(DebugTransport.AUTO, ConnectionType.SERVER_LAN, "localhost", null, false) }
        assertFalse(DebugBootstrap.childSessionsAllowed(DebugChannelPlan.Tunnel))
        assertTrue(DebugBootstrap.childSessionsAllowed(DebugChannelPlan.Adb("S")))
        assertEquals(1234, io.github.supermonster003.autojs6.devprotocol.adb.Adb.parseForwardPort("1234\n"))
        assertNull(io.github.supermonster003.autojs6.devprotocol.adb.Adb.parseForwardPort("error: closed\n"))
    }
}
