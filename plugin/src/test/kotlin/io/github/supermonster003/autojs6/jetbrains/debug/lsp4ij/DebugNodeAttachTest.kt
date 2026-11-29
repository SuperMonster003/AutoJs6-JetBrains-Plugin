package io.github.supermonster003.autojs6.jetbrains.debug.lsp4ij

import com.google.gson.JsonObject
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.common.ThreadLeakTracker
import com.intellij.xdebugger.XDebugSession
import com.intellij.xdebugger.XDebuggerManager
import com.intellij.xdebugger.breakpoints.XBreakpoint
import com.intellij.xdebugger.breakpoints.XBreakpointListener
import com.intellij.xdebugger.breakpoints.XLineBreakpoint
import io.github.supermonster003.autojs6.devprotocol.debug.Dap
import io.github.supermonster003.autojs6.devprotocol.debug.NodeAttach
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import io.github.supermonster003.autojs6.jetbrains.debug.AutoJs6DebugSession
import io.github.supermonster003.autojs6.jetbrains.debug.DebugSettings
import io.github.supermonster003.autojs6.jetbrains.debug.DebugTestCase
import io.github.supermonster003.autojs6.jetbrains.debug.FakeProbe
import io.github.supermonster003.autojs6.jetbrains.debug.Lsp4ijSupport
import io.github.supermonster003.autojs6.jetbrains.debug.NodeInspectorAttach
import java.io.IOException
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The Node.js attach in an IDE with the JavaScript debugger (3-Probe P9.3, T157, T303): [FakeProbe] reports the Node
 * Inspector relay of a Node.js launch (`autojs6.nodeInspector`), the relay route of the channel leads to a real
 * `node --inspect-brk` (standing in for the Node.js runtime, which waits for a debugger in a debug launch), and the
 * "Attach to Node.js/Chrome" configuration made by reflection attaches to it: the mapping lines the local copy up with
 * the remote folder, the temporary first-line breakpoint keeps the first pause only when `stopOnEntry` was asked for,
 * and the attach session ends with its debug session. Skipped when `node` is not on the PATH.
 */
class DebugNodeAttachTest : DebugTestCase() {

    private val processes = ArrayList<Process>()
    private val added: MutableList<XBreakpoint<*>> = CopyOnWriteArrayList()

    override fun setUp() {
        super.setUp()
        // The JavaScript debugger keeps its Netty threads for the application's lifetime.
        ThreadLeakTracker.longRunningThreadCreated(ApplicationManager.getApplication(), "nioEventLoopGroup", "Netty", "WipConnection")
        project.messageBus.connect(testRootDisposable).subscribe(
            XBreakpointListener.TOPIC,
            object : XBreakpointListener<XBreakpoint<*>> {
                override fun breakpointAdded(breakpoint: XBreakpoint<*>) {
                    added += breakpoint
                }
            },
        )
    }

    override fun tearDown() {
        try {
            for (process in processes) {
                process.destroyForcibly()
                process.waitFor(10, TimeUnit.SECONDS)
            }
        } catch (e: Throwable) {
            addSuppressedException(e)
        } finally {
            super.tearDown()
        }
    }

    fun testANodeLaunchAttachesAndStopsOnEntry() = withDevices { devices, port ->
        val node = nodeScript() ?: return@withDevices
        val probe = probe()
        connect(debugFake("dbg-node", "Fake Phone", probe), port, devices)
        val router = Router(node.port)
        useChannel(relayRouter = router::route)
        assertTrue(Lsp4ijSupport.hasJavaScriptDebugger())

        val parent = startDebug(DebugSettings(name = ENTRY, path = node.local.path, stopOnEntry = true))
        waitUntil("the launch", 20_000) { probe.requests("launch").isNotEmpty() }
        assertTrue(Dap.arguments(probe.requests("launch").single())!!["stopOnEntry"].asBoolean)
        // The JavaScript debugger attaches by itself: the default wait stays (Q235).
        assertNull(Dap.arguments(probe.requests("launch").single())!![NodeAttach.WAIT_ARGUMENT])

        val child = attach(probe, node)
        assertEquals(AutoJs6Bundle.message("debug.node.attach.name", ENTRY), child.sessionName)
        awaitPaused(child)
        assertEquals(node.local, child.currentPosition?.file)
        assertEquals(0, child.currentPosition?.line)
        // The temporary breakpoint kept the first pause and went away with it.
        val temporary = added.filterIsInstance<XLineBreakpoint<*>>().single { it.type.id == NodeInspectorAttach.JAVASCRIPT_BREAKPOINT_TYPE }
        assertEquals(0, temporary.line)
        assertEquals(node.local.url, temporary.fileUrl)
        waitUntil("the temporary breakpoint to be removed", 10_000) { breakpointsAt(node.local, 0).isEmpty() }
        assertEquals(listOf(RELAY_PORT), router.remotePorts)
        // With a JavaScript debugger any local port does (T315).
        assertEquals(listOf(0), router.preferredPorts)

        // The debug session ends: the attach session ends with it, the route is undone once.
        stopAndAwait(parent)
        waitUntil("the attach session to end", 20_000) { child.isStopped }
        waitUntil("the relay route to be undone", 10_000) { router.undone.get() == 1 }
        assertEquals(listOf(RELAY_PORT), router.remotePorts)
        assertEquals(emptyList<String>(), dialogs)
    }

    fun testANodeLaunchWithoutStopOnEntryGoesOnToTheBreakpoints() = withDevices { devices, port ->
        val node = nodeScript() ?: return@withDevices
        val probe = probe()
        connect(debugFake("dbg-node-2", "Fake Phone", probe), port, devices)
        val router = Router(node.port)
        useChannel(relayRouter = router::route)
        addBreakpoint(JAVASCRIPT_BREAKPOINT, node.local, 2)
        val addedBefore = added.size

        val parent = startDebug(DebugSettings(name = ENTRY, path = node.local.path))
        waitUntil("the launch", 20_000) { probe.requests("launch").isNotEmpty() }
        // A Node.js launch always stops at the first line: the JavaScript debugger places the breakpoints there.
        assertTrue(Dap.arguments(probe.requests("launch").single())!!["stopOnEntry"].asBoolean)

        val child = attach(probe, node)
        awaitPaused(child)
        assertEquals(node.local, child.currentPosition?.file)
        assertEquals(2, child.currentPosition?.line)
        assertEquals("3", evaluate(child.currentStackFrame!!, "a + b"))
        assertEquals("no temporary breakpoint without stopOnEntry", addedBefore, added.size)

        stopAndAwait(parent)
        waitUntil("the attach session to end", 20_000) { child.isStopped }
        waitUntil("the relay route to be undone", 10_000) { router.undone.get() == 1 }
        assertEquals(emptyList<String>(), dialogs)
    }

    /** The relay routes of the channel: every remote port asked for leads to the local Inspector at [inspector]. */
    private class Router(private val inspector: Int) {
        val remotePorts: MutableList<Int> = CopyOnWriteArrayList()
        val preferredPorts: MutableList<Int> = CopyOnWriteArrayList()
        val undone = AtomicInteger()

        fun route(remotePort: Int, preferredLocalPort: Int): AutoJs6DebugSession.RelayRoute {
            remotePorts += remotePort
            preferredPorts += preferredLocalPort
            return AutoJs6DebugSession.RelayRoute(inspector) { undone.incrementAndGet() }
        }
    }

    /** A Node.js script waiting for a debugger: [remote] is where it runs ("the phone"), [local] its local copy. */
    private class NodeScript(val remote: Path, val local: VirtualFile, val port: Int)

    private fun nodeScript(): NodeScript? {
        val root = tempDir()
        val remote = Files.createDirectories(root.resolve("R"))
        // The local copy lies elsewhere, in a folder with spaces and non-ASCII letters.
        val localDir = Files.createDirectories(root.resolve("本地 L"))
        Files.writeString(remote.resolve(ENTRY), NODE_SCRIPT)
        Files.writeString(localDir.resolve(ENTRY), NODE_SCRIPT)
        val inspector = ServerSocket(0).use { it.localPort }
        val process = try {
            ProcessBuilder("node", "--inspect-brk=127.0.0.1:$inspector", remote.resolve(ENTRY).toString())
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start()
        } catch (e: IOException) {
            println("node is not on the PATH, skipped: ${e.message}")
            return null
        }
        processes += process
        waitUntil("the Node.js Inspector", 20_000) { NodeAttach.devtoolsUrl(inspector, 500) != null || !process.isAlive }
        assertTrue("node ended early (exit ${if (process.isAlive) "-" else process.exitValue()})", process.isAlive)
        val local = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(localDir.resolve(ENTRY)) ?: throw AssertionError("no virtual file")
        return NodeScript(remote, local, inspector)
    }

    /** Reports the relay like 3-Probe Debugger (the Node.js runtime's `entryUrl` and `remoteRoot`) and returns the attach session. */
    private fun attach(probe: FakeProbe, node: NodeScript): XDebugSession {
        val manager = XDebuggerManager.getInstance(project)
        val before = manager.debugSessions.toSet()
        probe.event(NodeAttach.EVENT, inspectorEvent(node))
        waitUntil("the Node.js attach session (notifications: ${notifications.map { it.content }})", 30_000) {
            manager.debugSessions.any { it !in before }
        }
        return manager.debugSessions.first { it !in before }
    }

    private fun inspectorEvent(node: NodeScript): JsonObject = FakeProbe.obj(
        "port" to RELAY_PORT,
        "targetId" to "node:1",
        "name" to ENTRY,
        "executionId" to 7,
        "entryUrl" to node.remote.resolve(ENTRY).toUri().toASCIIString(),
        "remoteRoot" to "/" + node.remote.toString().replace('\\', '/').removePrefix("/"),
        "waitForFrontendTimeoutMs" to 30_000,
    )

    private fun awaitPaused(session: XDebugSession) {
        waitUntil("the attach session to pause (notifications: ${notifications.map { it.content }})", 30_000) {
            session.isSuspended && session.currentPosition != null
        }
    }

    private fun breakpointsAt(file: VirtualFile, line0: Int): Collection<XLineBreakpoint<*>> =
        XDebuggerManager.getInstance(project).breakpointManager.findBreakpointsAtLine(lineType(JAVASCRIPT_BREAKPOINT), file, line0)

    companion object {
        const val JAVASCRIPT_BREAKPOINT = "javascript"
        const val ENTRY = "main.node.js"

        /** The port of the Node Inspector relay on the phone. */
        const val RELAY_PORT = 8348

        val NODE_SCRIPT: String = "var a = 1;\nvar b = 2;\nvar c = a + b;\nconsole.log('c=' + c);\n"
    }
}
