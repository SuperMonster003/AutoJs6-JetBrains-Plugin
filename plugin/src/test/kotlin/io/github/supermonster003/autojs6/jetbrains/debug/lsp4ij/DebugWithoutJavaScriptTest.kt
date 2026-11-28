package io.github.supermonster003.autojs6.jetbrains.debug.lsp4ij

import com.intellij.xml.util.XmlStringUtil
import com.redhat.devtools.lsp4ij.dap.DebugAdapterManager
import com.sun.net.httpserver.HttpServer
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
 * Node.js launch gets the Chrome DevTools address instead of an attach (3-Probe P9.3).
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

        stopAndAwait(tracked)
        assertEquals(emptyList<String>(), dialogs)
    }

    fun testANodeLaunchOffersTheChromeDevToolsAddress() = withDevices { devices, port ->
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
            connect(debugFake("dbg-node-devtools", "Fake Phone", probe), port, devices)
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
            probe.event(
                NodeAttach.EVENT,
                FakeProbe.obj(
                    "port" to 8348, "targetId" to "node:1", "name" to "server.node.js", "entryUrl" to "file:///data/s/server.node.js",
                    "remoteRoot" to "/data/s", "waitForFrontendTimeoutMs" to 30_000,
                ),
            )
            // chrome://inspect first (with the address to add under "Configure..."), then the direct address (T315).
            val target = "127.0.0.1:${inspector.address.port}"
            val text = AutoJs6Bundle.message("debug.node.devtools", "server.node.js", target) + " " +
                AutoJs6Bundle.message("debug.node.devtools.direct", devtools) + " " +
                AutoJs6Bundle.message("debug.node.devtools.wait", 30)
            val notification = awaitNotification(XmlStringUtil.escapeString(text))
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
        assertEquals(AutoJs6Bundle.message("debug.node.devtools", "a.node.js", "127.0.0.1:9229"), offer.text)
        assertTrue(offer.text, offer.text.contains("chrome://inspect"))
        assertEquals(listOf(AutoJs6Bundle.message("debug.node.devtools.copy.target", "127.0.0.1:9229") to "127.0.0.1:9229"), offer.copies)

        val devtools = "devtools://devtools/bundled/js_app.html?experiments=true&v8only=true&ws=127.0.0.1:9229/9f1c"
        val direct = NodeInspectorAttach.devtoolsOffer("a.node.js", 9229, devtools, 5_500)
        assertTrue(direct.text, direct.text.endsWith(AutoJs6Bundle.message("debug.node.devtools.wait", 6)))
        assertTrue(direct.text, direct.text.contains(devtools) && direct.text.contains("ERR_INVALID_URL"))
        assertEquals(listOf(devtools, "127.0.0.1:9229"), direct.copies.map { it.second })
    }

    companion object {
        const val DAP_BREAKPOINT = "dap-breakpoint"
    }
}
