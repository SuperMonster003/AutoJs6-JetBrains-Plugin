package io.github.supermonster003.autojs6.devprotocol.debug

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.supermonster003.autojs6.devprotocol.ProtocolRuntime
import io.github.supermonster003.autojs6.devprotocol.awaitLoopbackPortClosed
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import java.io.BufferedInputStream
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** 3-Probe P9.2 item 2: the loopback relay between LSP4IJ and 3-Probe Debugger. */
@Timeout(30)
class DapRelayTest {

    private val runtime = ProtocolRuntime()
    private val closeables = ArrayList<AutoCloseable>()

    @AfterEach
    fun tearDown() {
        closeables.asReversed().forEach {
            try {
                it.close()
            } catch (e: Exception) {
                // Ignored.
            }
        }
        runtime.close()
    }

    private fun json(text: String): JsonObject = JsonParser.parseString(text).asJsonObject

    /** One connection to [FakeAdapter]; answers go back on the connection the request came from. */
    private inner class AdapterConnection(private val socket: Socket) {
        private var seq = 1L

        @Synchronized
        fun send(message: JsonObject) {
            message.addProperty("seq", seq++)
            val out = socket.getOutputStream()
            out.write(DapWire.encode(message))
            out.flush()
        }

        fun ok(request: JsonObject, body: JsonObject? = null) = send(Dap.response(0, request, null, body))

        fun event(name: String, body: String) = send(Dap.event(0, name, json(body)))

        fun close() = socket.close()
    }

    /** A DAP server standing in for 3-Probe Debugger: records what it gets and answers with [answer]. */
    private inner class FakeAdapter(private val answer: (JsonObject, AdapterConnection) -> Unit = { request, connection -> connection.ok(request) }) {
        val server = ServerSocket(0).also { closeables += it }
        val received = LinkedBlockingQueue<JsonObject>()
        val connections = LinkedBlockingQueue<AdapterConnection>()
        val ended = CountDownLatch(1)
        @Volatile
        private var latest: AdapterConnection? = null

        init {
            thread(isDaemon = true) {
                while (true) {
                    val accepted = try {
                        server.accept()
                    } catch (e: IOException) {
                        break
                    }
                    closeables += accepted
                    val connection = AdapterConnection(accepted)
                    latest = connection
                    connections += connection
                    thread(isDaemon = true) {
                        val reader = DapReader(BufferedInputStream(accepted.getInputStream()))
                        try {
                            while (true) {
                                val message = reader.read() ?: break
                                received += message
                                if (Dap.isRequest(message)) answer(message, connection)
                            }
                        } catch (e: IOException) {
                            // Closed.
                        }
                        ended.countDown()
                    }
                }
            }
        }

        val port: Int get() = server.localPort

        /** An event on the latest connection. */
        fun event(name: String, body: String) = latest!!.event(name, body)
    }

    /** The IDE side (LSP4IJ). */
    private inner class FakeIde(port: Int) {
        val socket = Socket("127.0.0.1", port).also { closeables += it }
        val received = LinkedBlockingQueue<JsonObject>()
        private var seq = 1L

        init {
            thread(isDaemon = true) {
                val reader = DapReader(BufferedInputStream(socket.getInputStream()))
                try {
                    while (true) received += reader.read() ?: break
                } catch (e: IOException) {
                    // Closed.
                }
            }
        }

        fun request(command: String, arguments: String = "{}"): Long {
            val current = seq++
            val message = json("""{"seq":$current,"type":"request","command":"$command","arguments":$arguments}""")
            socket.getOutputStream().apply {
                write(DapWire.encode(message))
                flush()
            }
            return current
        }

        fun next(): JsonObject = received.poll(10, TimeUnit.SECONDS) ?: throw AssertionError("nothing from the relay")

        fun responseTo(seq: Long): JsonObject {
            while (true) {
                val message = next()
                if (Dap.isResponse(message) && Dap.requestSeq(message) == seq) return message
            }
        }

        fun event(name: String): JsonObject {
            while (true) {
                val message = next()
                if (Dap.isEvent(message, name)) return message
            }
        }
    }

    private fun relay(
        connector: (Int) -> DapRelaySession,
        unclaimedMillis: Long = DapRelayServer.UNCLAIMED_MILLIS,
        onFinished: () -> Unit = {},
    ): DapRelayServer = DapRelayServer(runtime, connector, unclaimedMillis = unclaimedMillis, onFinished = onFinished).also { closeables += it }

    @Test
    fun forwardsBothWaysAndAppliesHooks() {
        val adapter = FakeAdapter()
        val finished = CountDownLatch(1)
        val hooks = object : DapSessionHooks {
            override fun beforeSend(message: JsonObject) {
                DebugPairing.addArguments(message, "0123456789abcdef0123456789abcdef")
            }

            override fun consume(message: JsonObject): Boolean = Dap.isEvent(message, DebugPairing.KEY_EVENT)
        }
        val server = relay({ DapRelaySession(TcpUpstream.connect("127.0.0.1", adapter.port), hooks) }, onFinished = { finished.countDown() })

        // LSP4IJ's readiness probe connects and closes without a message: no session.
        Socket("127.0.0.1", server.port).close()
        val ide = FakeIde(server.port)
        val initialize = ide.request("initialize", """{"clientID":"autojs6-jetbrains"}""")
        assertTrue(ide.responseTo(initialize)["success"].asBoolean)
        val launch = ide.request("launch", """{"program":"/sdcard/a.js"}""")
        assertTrue(ide.responseTo(launch)["success"].asBoolean)
        assertEquals(1, server.sessions)

        adapter.received.poll(5, TimeUnit.SECONDS)
        val sentLaunch = adapter.received.poll(5, TimeUnit.SECONDS)!!
        assertEquals("0123456789abcdef0123456789abcdef", Dap.arguments(sentLaunch)!!["pairingKey"].asString)

        adapter.event(DebugPairing.KEY_EVENT, """{"action":"store","key":"00112233445566778899"}""")
        adapter.event("stopped", """{"reason":"breakpoint","threadId":1}""")
        assertEquals("breakpoint", Dap.body(ide.next())!!["reason"].asString)

        ide.socket.close()
        assertTrue(finished.await(10, TimeUnit.SECONDS))
        assertTrue(server.isFinished)
        // The upstream is closed with the IDE connection.
        assertTrue(adapter.ended.await(10, TimeUnit.SECONDS))
    }

    @Test
    fun answersPendingRequestsAndTerminatesWhenTheUpstreamEnds() {
        val adapter = FakeAdapter { request, a -> if (Dap.command(request) != "threads") a.ok(request) }
        val server = relay({ DapRelaySession(TcpUpstream.connect("127.0.0.1", adapter.port)) })
        val ide = FakeIde(server.port)
        ide.responseTo(ide.request("initialize"))
        val threads = ide.request("threads")
        adapter.received.poll(5, TimeUnit.SECONDS)
        adapter.received.poll(5, TimeUnit.SECONDS)
        adapter.connections.poll(5, TimeUnit.SECONDS)!!.close()

        val output = ide.event("output")
        assertEquals("important", Dap.body(output)!!["category"].asString)
        assertTrue(Dap.body(output)!!["output"].asString.startsWith("AutoJs6: the connection to 3-Probe Debugger ended: "))
        val failed = ide.responseTo(threads)
        assertFalse(failed["success"].asBoolean)
        assertEquals("the connection to 3-Probe Debugger closed", failed["message"].asString)
        assertNotNull(ide.event("terminated"))
        assertTrue(ide.responseTo(ide.request("disconnect"))["success"].asBoolean)
        assertFalse(ide.responseTo(ide.request("evaluate"))["success"].asBoolean)
    }

    /** T310: after a refused `launch` the adapter closes; the IDE has the reason, not a "connection ended" line. */
    @Test
    fun aRefusedLaunchEndsWithoutAConnectionEndedLine() {
        val adapter = FakeAdapter { request, connection ->
            if (Dap.command(request) == "launch") {
                connection.send(Dap.response(0, request, "pairing_refused"))
                connection.close()
            } else {
                connection.ok(request)
            }
        }
        val server = relay({ DapRelaySession(TcpUpstream.connect("127.0.0.1", adapter.port)) })
        val ide = FakeIde(server.port)
        ide.responseTo(ide.request("initialize"))
        val launch = ide.request("launch", """{"program":"/sdcard/a.js"}""")
        val seen = ArrayList<JsonObject>()
        while (true) {
            val message = ide.next()
            seen += message
            if (Dap.isEvent(message, "terminated")) break
        }
        val refused = seen.single { Dap.isResponse(it) && Dap.requestSeq(it) == launch }
        assertFalse(refused["success"].asBoolean)
        assertEquals("pairing_refused", refused["message"].asString)
        assertEquals(emptyList<JsonObject>(), seen.filter { Dap.isEvent(it, "output") })
        assertTrue(ide.responseTo(ide.request("disconnect"))["success"].asBoolean)
    }

    @Test
    fun childSessionsAttachToTheirTarget() {
        val adapter = FakeAdapter()
        val indexes = LinkedBlockingQueue<Int>()
        val server = relay({ index ->
            indexes += index
            DapRelaySession(TcpUpstream.connect("127.0.0.1", adapter.port))
        })
        val main = FakeIde(server.port)
        main.responseTo(main.request("initialize"))
        val child = FakeIde(server.port)
        val launch = child.request("launch", """{"targetId":"t-2","targetName":"child.js","uiThreadPauseTimeoutMs":60000.0,"ratio":0.5}""")
        val response = child.responseTo(launch)
        assertEquals("launch", Dap.command(response))
        assertTrue(response["success"].asBoolean)
        assertEquals(listOf(0, 1), listOf(indexes.take(), indexes.take()))

        var forwarded: JsonObject?
        do {
            forwarded = adapter.received.poll(5, TimeUnit.SECONDS)
        } while (forwarded != null && Dap.arguments(forwarded)?.has("targetId") != true)
        assertEquals("attach", Dap.command(forwarded!!))
        // LSP4IJ (LSP4J, Gson) turns whole numbers of the configuration into 60000.0; 3-Probe reads integers strictly.
        assertEquals("60000", Dap.arguments(forwarded)!!["uiThreadPauseTimeoutMs"].toString())
        assertEquals("0.5", Dap.arguments(forwarded)!!["ratio"].toString())

        // The main session's own launch stays a launch.
        main.responseTo(main.request("launch", """{"targetId":"t-1","program":"/a.js"}"""))
        var mainLaunch: JsonObject?
        do {
            mainLaunch = adapter.received.poll(5, TimeUnit.SECONDS)
        } while (mainLaunch != null && Dap.arguments(mainLaunch)?.get("targetId")?.asString != "t-1")
        assertEquals("launch", Dap.command(mainLaunch!!))
    }

    @Test
    fun refusedSessionsFailTheirRequests() {
        val server = relay({ throw DapRelayRefusedException("Cannot reach 3-Probe Debugger on Pixel") })
        val ide = FakeIde(server.port)
        val initialize = ide.request("initialize")
        val output = ide.event("output")
        assertEquals("AutoJs6: Cannot reach 3-Probe Debugger on Pixel\n", Dap.body(output)!!["output"].asString)
        val failed = ide.responseTo(initialize)
        assertEquals("Cannot reach 3-Probe Debugger on Pixel", failed["message"].asString)
        assertNotNull(ide.event("terminated"))
        assertTrue(ide.responseTo(ide.request("disconnect"))["success"].asBoolean)
    }

    @Test
    fun unclaimedRelaysFinish() {
        val finished = CountDownLatch(1)
        val server = relay({ throw AssertionError("no session expected") }, unclaimedMillis = 200, onFinished = { finished.countDown() })
        assertTrue(finished.await(5, TimeUnit.SECONDS))
        assertEquals(0, server.sessions)
        awaitLoopbackPortClosed(server.port)
    }

    @Test
    fun upstreamThatCannotBeReachedFailsFast() {
        val closed = ServerSocket(0).apply { close() }
        val error = try {
            TcpUpstream.connect("127.0.0.1", closed.localPort, timeoutMillis = 2_000)
            null
        } catch (e: IOException) {
            e
        }
        assertNotNull(error)
    }
}
