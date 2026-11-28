package io.github.supermonster003.autojs6.devprotocol.debug

import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpServer
import io.github.supermonster003.autojs6.devprotocol.awaitLoopbackPortClosed
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** 3-Probe P9.3: the `autojs6.nodeInspector` event, the roots of the Node.js attach, the DevTools address and the pipe. */
class NodeAttachTest {

    private fun json(text: String) = JsonParser.parseString(text).asJsonObject

    @Test
    fun eventIsParsedAndOtherMessagesAreNot() {
        val event = NodeAttach.event(
            json(
                """{"seq":9,"type":"event","event":"autojs6.nodeInspector","body":{"protocol":"cdp","host":"127.0.0.1","port":8348.0,""" +
                    """"targetId":"node:1","name":"hello.node.js","entryUrl":"file:///data/s/hello.node.js","remoteRoot":"/data/s","waitForFrontendTimeoutMs":30000}}""",
            ),
        )
        assertEquals(NodeInspectorEvent(8348, "node:1", "hello.node.js", "file:///data/s/hello.node.js", "/data/s", 30_000L), event)
        assertNull(NodeAttach.event(json("""{"seq":1,"type":"event","event":"output","body":{}}""")))
        assertNull(NodeAttach.event(json("""{"seq":1,"type":"request","command":"autojs6.nodeInspector"}""")))
        // No usable port: 0, so that the caller reports it (VSCode "3-Probe Debugger gave no relay port").
        for (port in listOf("0", "-1", "1.5", "70000", "\"8348\"")) {
            val body = """{"seq":1,"type":"event","event":"autojs6.nodeInspector","body":{"port":$port}}"""
            assertEquals(0, NodeAttach.event(json(body))!!.port, port)
        }
        assertEquals(NodeInspectorEvent(0, null, null, null, null, null), NodeAttach.event(json("""{"seq":1,"type":"event","event":"autojs6.nodeInspector"}""")))
    }

    @Test
    fun rootsLineTheLocalEntryUpWithTheDeviceEntry() {
        // The cases of the VSCode extension (debug.test.ts).
        assertEquals(
            NodeAttachRoots("D:\\work\\proj", "/data/user/0/x/files/run-1"),
            NodeAttach.roots("D:\\work\\proj\\src\\main.mts", "/data/user/0/x/files/run-1/src/main.mts", "/data/user/0/x/files/run-1"),
        )
        assertEquals(
            NodeAttachRoots("/home/me", "/data/cache/probe-text-1"),
            NodeAttach.roots("/home/me/a.node.js", "/data/cache/probe-text-1/a.node.js", "/data/cache/probe-text-1/"),
        )
        // Names that do not line up fall back to the parent folders.
        assertEquals(NodeAttachRoots("/home/me", "/data/run"), NodeAttach.roots("/home/me/a.node.js", "/data/run/entry.js", "/data/run"))
        assertEquals(NodeAttachRoots("E:\\", "/data"), NodeAttach.roots("E:\\a.node.js", "/data/b.js", null))
        assertEquals(NodeAttachRoots("E:/w", "/"), NodeAttach.roots("E:/w/a.node.js", "/a.node.js", ""))
        assertEquals(NodeAttachRoots("E:/w", "/"), NodeAttach.roots("E:/w/a.node.js", "/a.node.js", "/"))
    }

    @Test
    fun mappingFollowsTheEntryUrl() {
        assertEquals(NodeAttachRoots("/home/me/p", "/data/run-1"), NodeAttach.mapping("/home/me/p/main.ts", "file:///data/run-1/main.ts", "/data/run-1"))
        assertEquals(
            NodeAttachRoots("E:/w/node", "/data/data/x/sandbox"),
            NodeAttach.mapping("E:/w/node/hello.node.js", "file:///data/data/x/sandbox/hello.node.js", "/data/data/x/sandbox"),
        )
        // Percent-encoded names (spaces, CJK) are decoded.
        assertEquals(
            NodeAttachRoots("E:\\w\\中文 目录", "/data/s"),
            NodeAttach.mapping("E:\\w\\中文 目录\\lib\\a b.mjs", "file:///data/s/lib/a%20b.mjs", "/data/s"),
        )
        assertEquals(
            NodeAttachRoots("E:\\w", "/data/s"),
            NodeAttach.mapping("E:\\w\\中文.node.js", "file:///data/s/%E4%B8%AD%E6%96%87.node.js", "/data/s"),
        )
        // A bare name (the compiled entry of a TypeScript text, T114): no roots, the IDE finds the file by its name.
        assertNull(NodeAttach.mapping("E:/w/node/hello.node.js", "hello.node.js", "/data/sandbox"))
        assertNull(NodeAttach.mapping("E:\\w\\entry.mts", "autojs-typescript-entry.generated.mjs", "/data/sandbox"))
        assertEquals("/data/user/0/a b.mjs", NodeAttach.fileUrlToPath("file:///data/user/0/a%20b.mjs"))
        assertEquals("/plain/path.js", NodeAttach.fileUrlToPath("/plain/path.js"))
        assertEquals("file://bad url", NodeAttach.fileUrlToPath("file://bad url"))
        assertEquals("file:///data/run-1", NodeAttach.remoteUrl("/data/run-1"))
        assertEquals("file:///data/s/a b", NodeAttach.remoteUrl("/data/s/a b"))
        assertEquals("file:///", NodeAttach.remoteUrl("/"))
    }

    @Test
    fun devtoolsAddressComesFromTheTargetList() {
        assertEquals(
            "devtools://devtools/bundled/js_app.html?experiments=true&v8only=true&ws=127.0.0.1:5001/abc",
            NodeAttach.devtoolsUrlOf("""[{"devtoolsFrontendUrl":"devtools://devtools/bundled/js_app.html?experiments=true&v8only=true&ws=127.0.0.1:5001/abc","webSocketDebuggerUrl":"ws://127.0.0.1:5001/abc"}]"""),
        )
        assertEquals(
            "devtools://devtools/bundled/js_app.html?experiments=true&v8only=true&ws=127.0.0.1:5001/abc",
            NodeAttach.devtoolsUrlOf("""[{"webSocketDebuggerUrl":"ws://127.0.0.1:5001/abc"}]"""),
        )
        assertNull(NodeAttach.devtoolsUrlOf("[]"))
        assertNull(NodeAttach.devtoolsUrlOf("{}"))
        assertNull(NodeAttach.devtoolsUrlOf("not json"))

        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/json/list") { exchange ->
            val host = exchange.requestHeaders.getFirst("Host")
            val body = """[{"id":"t1","webSocketDebuggerUrl":"ws://$host/t1"}]""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val port = server.address.port
            assertEquals("devtools://devtools/bundled/js_app.html?experiments=true&v8only=true&ws=127.0.0.1:$port/t1", NodeAttach.devtoolsUrl(port))
        } finally {
            server.stop(0)
        }
        val closed = ServerSocket(0).use { it.localPort }
        assertNull(NodeAttach.devtoolsUrl(closed, 1_000))
    }

    @Test
    fun pipeForwardsBothWaysAndCloses() {
        val target = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        // An echo server that upper-cases what it reads.
        thread(isDaemon = true) {
            while (true) {
                val socket = try {
                    target.accept()
                } catch (e: IOException) {
                    break
                }
                thread(isDaemon = true) {
                    socket.use { s ->
                        val input = s.getInputStream()
                        val output = s.getOutputStream()
                        while (true) {
                            val b = input.read()
                            if (b < 0) break
                            output.write(Character.toUpperCase(b))
                            output.flush()
                        }
                    }
                }
            }
        }
        val logs = ArrayList<String>()
        val pipe = TcpPipe.open("127.0.0.1", target.localPort, { synchronized(logs) { logs += it } })
        try {
            repeat(2) {
                Socket("127.0.0.1", pipe.port).use { client ->
                    client.soTimeout = 5_000
                    client.getOutputStream().write("hello".toByteArray())
                    client.getOutputStream().flush()
                    val buffer = ByteArray(5)
                    var read = 0
                    while (read < 5) {
                        val n = client.getInputStream().read(buffer, read, 5 - read)
                        assertTrue(n > 0)
                        read += n
                    }
                    assertEquals("HELLO", String(buffer))
                    // Half close: the target sees the end and closes, the client then sees the end too.
                    client.shutdownOutput()
                    assertEquals(-1, client.getInputStream().read())
                }
            }
            // An open connection ends when the pipe closes.
            val port = pipe.port
            val open = Socket("127.0.0.1", port)
            open.soTimeout = 5_000
            open.getOutputStream().write("x".toByteArray())
            assertEquals('X'.code, open.getInputStream().read())
            pipe.close()
            assertTrue(pipe.isClosed)
            val end = try {
                open.getInputStream().read()
            } catch (e: IOException) {
                -1
            }
            assertEquals(-1, end)
            open.close()
            awaitLoopbackPortClosed(port)
        } finally {
            pipe.close()
            target.close()
        }
        // An unreachable target closes the client connection and is logged.
        val gone = ServerSocket(0).use { it.localPort }
        TcpPipe.open("127.0.0.1", gone, { synchronized(logs) { logs += it } }, connectTimeoutMillis = 1_000).use { unreachable ->
            Socket("127.0.0.1", unreachable.port).use { client ->
                client.soTimeout = 5_000
                val end = try {
                    client.getInputStream().read()
                } catch (e: IOException) {
                    -1
                }
                assertEquals(-1, end)
            }
        }
        assertTrue(synchronized(logs) { logs.any { it.contains("cannot reach 127.0.0.1:$gone") } }, "logs: $logs")
    }

    /** T315: a pipe takes the preferred local port (the Node.js default 9229) when it is free, else any free port. */
    @Test
    fun pipeTakesThePreferredPortWhenItIsFree() {
        val target = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        val preferred = ServerSocket(0, 50, InetAddress.getLoopbackAddress()).use { it.localPort }
        try {
            TcpPipe.open("127.0.0.1", target.localPort, preferredLocalPort = preferred).use { first ->
                assertEquals(preferred, first.port)
                TcpPipe.open("127.0.0.1", target.localPort, preferredLocalPort = preferred).use { second ->
                    assertTrue(second.port != preferred && second.port > 0, "port ${second.port}")
                }
            }
            TcpPipe.open("127.0.0.1", target.localPort, preferredLocalPort = 0).use { any ->
                assertTrue(any.port > 0)
            }
        } finally {
            target.close()
        }
    }
}
