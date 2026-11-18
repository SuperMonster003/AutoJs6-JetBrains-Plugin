package io.github.supermonster003.autojs6.devprotocol.testing

import com.google.gson.JsonObject
import io.github.supermonster003.autojs6.devprotocol.frame.FrameEncoder
import io.github.supermonster003.autojs6.devprotocol.frame.FrameReader
import io.github.supermonster003.autojs6.devprotocol.frame.FrameType
import io.github.supermonster003.autojs6.devprotocol.message.ClientHello
import io.github.supermonster003.autojs6.devprotocol.message.Message
import io.github.supermonster003.autojs6.devprotocol.message.MessageCodec
import io.github.supermonster003.autojs6.devprotocol.message.MessageType
import io.github.supermonster003.autojs6.devprotocol.message.Messages
import io.github.supermonster003.autojs6.devprotocol.message.ResponseData
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.Base64

/**
 * P1.2: the fake AutoJs6 itself, driven by a raw socket (no production connection code), so that later tests can trust
 * it. Covers both modes, the scripted behaviours and the in-memory `fs.*` handler.
 */
class FakeAutoJs6Test {

    private val fake = FakeAutoJs6()

    @AfterEach
    fun tearDown() = fake.close()

    /** Minimal raw IDE side. */
    private class RawIde(val socket: Socket) {
        private val reader = FrameReader(socket.getInputStream())
        private val out = socket.getOutputStream()

        init {
            socket.soTimeout = 3_000
        }

        fun next(): Message? = reader.read()?.let { MessageCodec.decode(it.payload) }

        fun send(message: Message) {
            FrameEncoder.write(out, FrameType.JSON, MessageCodec.encode(message))
            out.flush()
        }

        fun request(id: Long, method: String, params: JsonObject = JsonObject()): ResponseData {
            send(Messages.request(id, method, params))
            while (true) {
                val message = next() ?: error("closed")
                if (message.type == MessageType.RESPONSE && message.id == id) return ResponseData.parse(message.dataObject)
            }
        }
    }

    private fun serverModeIde(): RawIde = RawIde(Socket("127.0.0.1", fake.listen()))

    private fun clientHello(pending: Boolean = false, error: String? = null) =
        Messages.hello(ClientHello("1.1.0", 2, listOf("heartbeat"), "PC", "win32", "jetbrains", "1.0.0", null, error, pending))

    @Test
    fun serverModeSaysHelloFirstAndAnswersPings() {
        fake.behavior.qrToken = null
        val ide = serverModeIde()
        val hello = ide.next()!!
        assertEquals(MessageType.HELLO, hello.type)
        assertEquals("6.8.0", hello.dataObject["app_version"].asString)
        assertEquals(6640, hello.dataObject["app_version_code"].asInt)
        assertEquals(2, hello.dataObject["protocol_version"].asInt)
        assertTrue(hello.dataObject["features"].asJsonArray.map { it.asString }.contains("fs.chunked"))
        ide.send(clientHello())
        ide.send(Messages.ping(5).withId(2))
        val pong = ide.next()!!
        assertEquals(MessageType.PONG, pong.type)
        assertEquals(5L, pong.dataObject["ts"].asLong)
        val peer = fake.awaitPeers(1)[0]
        peer.awaitHellos(1)
        assertEquals("jetbrains", peer.clientHellos[0].client)
    }

    @Test
    fun scriptedBehaviours() {
        fake.behavior.answerPings = false
        fake.behavior.protocolVersion = null
        fake.behavior.features = null
        fake.behavior.helloDelayMillis = 200
        val started = System.nanoTime()
        val ide = serverModeIde()
        val hello = ide.next()!!
        assertTrue((System.nanoTime() - started) / 1_000_000 >= 150, "hello delay")
        assertFalse(hello.dataObject.has("protocol_version"))
        assertFalse(hello.dataObject.has("features"))
        ide.send(Messages.ping(1).withId(1))
        ide.socket.soTimeout = 400
        assertThrows(SocketTimeoutException::class.java) { ide.next() }

        val silent = FakeAutoJs6(FakeBehavior().apply { sendHello = false })
        try {
            val raw = RawIde(Socket("127.0.0.1", silent.listen()))
            raw.socket.soTimeout = 300
            assertThrows(SocketTimeoutException::class.java) { raw.next() }
        } finally {
            silent.close()
        }

        val rejecting = FakeAutoJs6(FakeBehavior().apply { closeAfterClientHello = true })
        try {
            val raw = RawIde(Socket("127.0.0.1", rejecting.listen()))
            raw.next()
            raw.send(clientHello())
            assertNull(raw.next(), "the device closes without bye")
        } finally {
            rejecting.close()
        }
    }

    @Test
    fun deviceSideActions() {
        val ide = serverModeIde()
        ide.next()
        val peer = fake.awaitPeers(1)[0]
        peer.sendLog("hello log")
        assertEquals("hello log", ide.next()!!.dataObject["log"].asString)
        peer.sendCommand(JsonObject().apply { addProperty(" cmd ", "run") })
        assertEquals(MessageType.COMMAND, ide.next()!!.type)
        peer.sendBye("user")
        val bye = ide.next()!!
        assertEquals("user", bye.dataObject["reason"].asString)
        assertNull(ide.next(), "closed after bye")
    }

    @Test
    fun clientModeFollowsPendingAndRejection() {
        ServerSocket(0).use { server ->
            fake.behavior.qrToken = "tok"
            val peer = fake.connect("127.0.0.1", server.localPort)
            val ide = RawIde(server.accept())
            val hello = ide.next()!!
            assertEquals("tok", hello.dataObject["qr_token"].asString)
            ide.send(clientHello(pending = true))
            FakeAutoJs6.waitUntil(2_000, "pending") { peer.sawPending }
            assertFalse(peer.isAttached)
            ide.send(clientHello())
            FakeAutoJs6.waitUntil(2_000, "attached") { peer.isAttached }

            val second = fake.connect("127.0.0.1", server.localPort)
            val ide2 = RawIde(server.accept())
            ide2.next()
            ide2.send(clientHello(error = "denied"))
            second.awaitClosed()
            assertEquals("denied", second.rejection)
        }
    }

    @Test
    fun requestsAreServedByTheFileSystem() {
        val ide = serverModeIde()
        ide.next()
        val info = ide.request(1, "sys.info")
        assertTrue(info.ok)
        assertEquals(fake.fs.workingDir, info.result!!.asJsonObject["workingDir"].asString)

        fake.behavior.requestFailures["fs.roots"] = "Access denied: scripted"
        assertEquals("Access denied: scripted", ide.request(2, "fs.roots").error)
        fake.behavior.requestFailures.clear()
        fake.behavior.requestHook = { method, _ -> if (method == "fs.roots") JsonObject().apply { addProperty("hooked", true) } else null }
        assertTrue(ide.request(3, "fs.roots").result!!.asJsonObject["hooked"].asBoolean)
    }

    @Test
    fun fileSystemSemanticsMatchTheHost() {
        val fs = FakeFileSystem()
        val sys = { JsonObject() }
        fun call(method: String, vararg params: Pair<String, Any>): Any = try {
            fs.handle(method, JsonObject().apply {
                params.forEach { (k, v) ->
                    when (v) {
                        is String -> addProperty(k, v)
                        is Boolean -> addProperty(k, v)
                        is Number -> addProperty(k, v)
                    }
                }
            }, sys)
        } catch (e: FakeFileSystem.FsError) {
            e.message!!
        }

        val root = fs.storageRoot
        assertEquals("Access denied: /data/x", call("fs.stat", "path" to "/data/x"))
        assertEquals("Access denied: ../x", call("fs.stat", "path" to "../x"))
        assertEquals("Not found: $root/a.txt", call("fs.read", "path" to "$root/a.txt"))
        val created = call("fs.write", "path" to "/sdcard/dir/a.txt", "content" to Base64.getEncoder().encodeToString("abc".toByteArray()), "encoding" to "base64") as JsonObject
        assertEquals("$root/dir/a.txt", created["path"].asString, "/sdcard is the storage root and parents are created")
        assertEquals("Already exists: $root/dir/a.txt", call("fs.write", "path" to "$root/dir/a.txt", "content" to "x", "overwrite" to false))
        assertEquals("Not found: $root/new.txt", call("fs.write", "path" to "$root/new.txt", "content" to "x", "create" to false))
        assertEquals("Not found (cannot append): $root/none.txt", call("fs.write", "path" to "$root/none.txt", "content" to "x", "append" to true))
        call("fs.write", "path" to "$root/dir/a.txt", "content" to "def", "append" to true)
        assertEquals("abcdef", fs.readText("$root/dir/a.txt"))
        assertEquals("Is a directory: $root/dir", call("fs.read", "path" to "$root/dir"))
        assertEquals("Not a directory: $root/dir/a.txt", call("fs.list", "path" to "$root/dir/a.txt"))

        val piece = call("fs.read", "path" to "$root/dir/a.txt", "encoding" to "base64", "offset" to 2, "length" to 3) as JsonObject
        assertArrayEquals("cde".toByteArray(), Base64.getDecoder().decode(piece["content"].asString))
        assertEquals(6, piece["size"].asInt)
        assertFalse(piece["eof"].asBoolean)
        val tail = call("fs.read", "path" to "$root/dir/a.txt", "offset" to 5, "length" to 10) as JsonObject
        assertEquals("f", tail["content"].asString)
        assertTrue(tail["eof"].asBoolean)

        fs.mkdirs("$root/dir/B")
        fs.writeText("$root/dir/c.txt", "c")
        val listing = call("fs.list", "path" to "$root/dir", "hash" to true) as JsonObject
        val entries = listing["entries"].asJsonArray.map { it.asJsonObject }
        assertEquals(listOf("B", "a.txt", "c.txt"), entries.map { it["name"].asString }, "directories first, then by lower-case name")
        assertEquals(FakeFileSystem.md5("abcdef".toByteArray()), entries[1]["md5"].asString)
        assertFalse(entries[0].has("md5"))
        assertFalse((call("fs.list", "path" to "$root/dir") as JsonObject)["entries"].asJsonArray[1].asJsonObject.has("md5"))

        assertEquals("Directory not empty: $root/dir", call("fs.delete", "path" to "$root/dir"))
        assertEquals("Access denied: $root", call("fs.delete", "path" to root, "recursive" to true))
        assertEquals("Already exists: $root/dir/c.txt", call("fs.rename", "path" to "$root/dir/a.txt", "newPath" to "$root/dir/c.txt"))
        call("fs.rename", "path" to "$root/dir", "newPath" to "$root/moved")
        assertEquals("abcdef", fs.readText("$root/moved/a.txt"))
        assertFalse(fs.exists("$root/dir"))
        call("fs.delete", "path" to "$root/moved", "recursive" to true)
        assertFalse(fs.exists("$root/moved/a.txt"))

        fs.writeText("$root/run.js", "log(1)")
        call("script.run", "path" to "$root/run.js")
        assertEquals(listOf("$root/run.js"), fs.scriptRuns)
        assertEquals("Unknown method: x.y", call("x.y"))
        assertEquals("Missing parameter: path", call("fs.stat"))
    }
}
