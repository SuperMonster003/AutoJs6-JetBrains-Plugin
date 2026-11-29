package io.github.supermonster003.autojs6.jetbrains.debug.lsp4ij

import com.intellij.xml.util.XmlStringUtil
import com.redhat.devtools.lsp4ij.dap.DebugAdapterManager
import com.sun.net.httpserver.HttpServer
import io.github.supermonster003.autojs6.devprotocol.debug.Dap
import io.github.supermonster003.autojs6.devprotocol.debug.DebugConfigs
import io.github.supermonster003.autojs6.devprotocol.debug.NodeAttach
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import io.github.supermonster003.autojs6.jetbrains.debug.AutoJs6DebugSession
import io.github.supermonster003.autojs6.jetbrains.debug.DebugSettings
import io.github.supermonster003.autojs6.jetbrains.debug.DebugTestCase
import io.github.supermonster003.autojs6.jetbrains.debug.FakeProbe
import io.github.supermonster003.autojs6.jetbrains.debug.Lsp4ijSupport
import io.github.supermonster003.autojs6.jetbrains.debug.NodeInspectorAttach
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger

/**
 * 3-Probe P9.2 item 3 in an IDE without the JavaScript debugger (task `testWithoutJavaScript`, the JavaScript plugin
 * disabled, LSP4IJ present): breakpoints are LSP4IJ's DAP line breakpoints (T222), and a session stops at one; a
 * Node.js launch gets the way to Chrome DevTools instead of an attach (3-Probe P9.3) and asks for a longer wait (Q235).
 */
class DebugWithoutJavaScriptTest : DebugTestCase() {

    fun testDapBreakpointsStopASession() = withDevices { devices, port ->
        assertFalse(Lsp4ijSupport.hasJavaScriptDebugger())
        val factory = DebugAdapterManager.getInstance().getDebugAdapterServerById(DebugConfigs.DEBUG_TYPE)!!.factory
        assertTrue(factory.supportsBreakpointType(lineType(DAP_BREAKPOINT)))

        val probe = probe()
        connect(debugFake("dbg-dap", "Fake Phone", probe), port, devices)
        useChannel()
        val file = script("dap.js", SCRIPT)
        addBreakpoint(DAP_BREAKPOINT, file, 2)

        val tracked = startDebug(DebugSettings(name = "dap.js", path = file.path))
        awaitSuspended(tracked)
        val frame = tracked.session.currentStackFrame!!
        assertEquals(file, frame.sourcePosition?.file)
        assertEquals(2, frame.sourcePosition?.line)
        assertEquals(mapOf("a" to "20", "b" to "42"), variables(frame))
        assertEquals("62", evaluate(frame, "a + b"))
        // Only a Node.js launch waits for Chrome DevTools (Q235).
        assertNull(Dap.arguments(probe.requests("launch").single())!![NodeAttach.WAIT_ARGUMENT])

        stopAndAwait(tracked)
        assertEquals(emptyList<String>(), dialogs)
    }

    /** 3-Probe Debugger 1.1.0 with an AutoJs6 of Q236: the script waits as long as the launch asked for. */
    fun testANodeLaunchOffersTheChromeDevToolsAddress() = nodeLaunchOffersDevTools("dbg-node-devtools") { asked -> asked }

    /** 3-Probe Debugger 1.0.x, or an AutoJs6 from before Q236, ignores the wait: the launch works, the texts name its own 30 s. */
    fun testAProbeThatIgnoresTheWaitStillGetsTheOffer() = nodeLaunchOffersDevTools("dbg-node-old-probe") { 30_000 }

    /** A Node.js launch whose script waits [waits] (the wait the launch asked for) ms. */
    private fun nodeLaunchOffersDevTools(id: String, waits: (Long) -> Long) = withDevices { devices, port ->
        // The Inspector behind the relay route: only `/json/list` is asked.
        val inspector = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        val devtools = "devtools://devtools/bundled/js_app.html?experiments=true&v8only=true&ws=127.0.0.1:${inspector.address.port}/9f1c"
        inspector.createContext("/json/list") { exchange ->
            val body = """[{"id":"9f1c","devtoolsFrontendUrl":"$devtools","webSocketDebuggerUrl":"ws://127.0.0.1:${inspector.address.port}/9f1c"}]"""
                .toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        inspector.start()
        try {
            val probe = probe()
            connect(debugFake(id, "Fake Phone", probe), port, devices)
            val remotePorts = ArrayList<Int>()
            val preferredPorts = ArrayList<Int>()
            val undone = AtomicInteger()
            useChannel(relayRouter = { remote, preferred ->
                synchronized(remotePorts) {
                    remotePorts += remote
                    preferredPorts += preferred
                }
                AutoJs6DebugSession.RelayRoute(inspector.address.port) { undone.incrementAndGet() }
            })
            val file = script("server.node.js", "console.log('server');\n")

            val parent = startDebug(DebugSettings(name = "server.node.js", path = file.path))
            waitUntil("the launch", 20_000) { probe.requests("launch").isNotEmpty() }
            val asked = Dap.arguments(probe.requests("launch").single())!![NodeAttach.WAIT_ARGUMENT].asLong
            assertEquals(120_000L, asked)
            val wait = waits(asked)
            probe.event(
                NodeAttach.EVENT,
                FakeProbe.obj(
                    "port" to 8348, "targetId" to "node:1", "name" to "server.node.js", "entryUrl" to "file:///data/s/server.node.js",
                    "remoteRoot" to "/data/s", "waitForFrontendTimeoutMs" to wait,
                ),
            )
            // chrome://inspect first (the entry by its port, and the address to add under "Configure..."), then the wait
            // 3-Probe Debugger reported and the direct address (T315, T317).
            val target = "127.0.0.1:${inspector.address.port}"
            val lines = listOf(
                AutoJs6Bundle.message("debug.node.devtools", "server.node.js", inspector.address.port.toString()),
                AutoJs6Bundle.message("debug.node.devtools.entry"),
                AutoJs6Bundle.message("debug.node.devtools.configure", target),
                AutoJs6Bundle.message("debug.node.devtools.wait", wait / 1000),
                AutoJs6Bundle.message("debug.node.devtools.direct", devtools),
            )
            val notification = awaitNotification(XmlStringUtil.escapeString(lines.joinToString(" ")))
            // The same sentences on the console, one line each: the balloon is collapsed at first (T317).
            waitUntil("the steps on the console", 10_000) { consoleOf(parent.session).lines().containsAll(lines) }
            assertEquals(lines, consoleOf(parent.session).lines().filter { it in lines })
            assertEquals(
                listOf(AutoJs6Bundle.message("debug.node.devtools.copy"), AutoJs6Bundle.message("debug.node.devtools.copy.target", target)),
                notification.actions.map { it.templateText },
            )
            assertEquals(listOf(8348), synchronized(remotePorts) { remotePorts.toList() })
            // Without a JavaScript debugger the relay asks for the Node.js default port, which chrome://inspect lists.
            assertEquals(listOf(NodeAttach.DEVTOOLS_DEFAULT_PORT), synchronized(remotePorts) { preferredPorts.toList() })

            stopAndAwait(parent)
            waitUntil("the relay route to be undone", 10_000) { undone.get() == 1 }
            assertEquals(emptyList<String>(), dialogs)
        } finally {
            inspector.stop(0)
        }
    }

    /** T315: the notification without a DevTools address (the Inspector did not answer `/json/list`). */
    fun testTheDevToolsOfferWithoutAnAddressNamesChromeInspect() {
        val offer = NodeInspectorAttach.devtoolsOffer("a.node.js", NodeAttach.DEVTOOLS_DEFAULT_PORT, null, null)
        assertEquals(
            listOf(
                AutoJs6Bundle.message("debug.node.devtools", "a.node.js", "9229"),
                AutoJs6Bundle.message("debug.node.devtools.entry"),
                AutoJs6Bundle.message("debug.node.devtools.configure", "127.0.0.1:9229"),
            ),
            offer.lines,
        )
        // The first sentence (what a collapsed balloon shows) says where to go and by what to find the entry (Q235).
        assertTrue(offer.lines[0], listOf("a.node.js", "chrome://inspect", "9229", "\"inspect\"").all { it in offer.lines[0] })
        // What the entry looks like while the script waits: the Inspector's title and URL, not the script name.
        assertTrue(offer.lines[1], listOf("Node.js[<", "]", "file:///", "Sources").all { it in offer.lines[1] })
        assertFalse(offer.lines[1], "a.node.js" in offer.lines[1])
        assertEquals(listOf(AutoJs6Bundle.message("debug.node.devtools.copy.target", "127.0.0.1:9229") to "127.0.0.1:9229"), offer.copies)

        val devtools = "devtools://devtools/bundled/js_app.html?experiments=true&v8only=true&ws=127.0.0.1:9229/9f1c"
        val direct = NodeInspectorAttach.devtoolsOffer("a.node.js", 9229, devtools, 5_500)
        assertEquals(AutoJs6Bundle.message("debug.node.devtools.wait", 6), direct.lines[3])
        assertTrue(direct.text, direct.lines.last().contains(devtools) && direct.lines.last().contains("ERR_INVALID_URL"))
        assertEquals(direct.lines.joinToString(" "), direct.text)
        assertEquals(listOf(devtools, "127.0.0.1:9229"), direct.copies.map { it.second })
    }

    companion object {
        const val DAP_BREAKPOINT = "dap-breakpoint"
    }
}
