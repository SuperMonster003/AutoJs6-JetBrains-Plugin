package io.github.supermonster003.autojs6.jetbrains.debug

import com.google.gson.JsonObject
import com.intellij.execution.impl.ConsoleViewImpl
import com.intellij.execution.ui.RunContentDescriptor
import com.intellij.execution.ui.RunContentManager
import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.ui.TestDialog
import com.intellij.openapi.ui.TestDialogManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.SimpleTextAttributes
import com.intellij.xdebugger.XDebugProcess
import com.intellij.xdebugger.XDebugSession
import com.intellij.xdebugger.XDebugSessionListener
import com.intellij.xdebugger.XDebuggerManager
import com.intellij.xdebugger.XDebuggerManagerListener
import com.intellij.xdebugger.XDebuggerUtil
import com.intellij.xdebugger.breakpoints.XBreakpointProperties
import com.intellij.xdebugger.breakpoints.XLineBreakpoint
import com.intellij.xdebugger.breakpoints.XLineBreakpointType
import com.intellij.xdebugger.evaluation.XDebuggerEvaluator
import com.intellij.xdebugger.frame.XCompositeNode
import com.intellij.xdebugger.frame.XDebuggerTreeNodeHyperlink
import com.intellij.xdebugger.frame.XFullValueEvaluator
import com.intellij.xdebugger.frame.XStackFrame
import com.intellij.xdebugger.frame.XValue
import com.intellij.xdebugger.frame.XValueChildrenList
import com.intellij.xdebugger.frame.XValueContainer
import com.intellij.xdebugger.frame.XValueNode
import com.intellij.xdebugger.frame.XValuePlace
import com.intellij.xdebugger.frame.presentation.XValuePresentation
import com.intellij.xdebugger.impl.ui.tree.nodes.XValuePresentationUtil
import io.github.supermonster003.autojs6.devprotocol.debug.DebugPairing
import io.github.supermonster003.autojs6.devprotocol.debug.TcpUpstream
import io.github.supermonster003.autojs6.devprotocol.request.RequestMethod
import io.github.supermonster003.autojs6.devprotocol.testing.FakeAutoJs6
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import io.github.supermonster003.autojs6.jetbrains.run.RunTestCase
import java.nio.file.Files
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.swing.Icon

/**
 * Base of the debug platform tests (3-Probe P9.2 item 3): a fake AutoJs6 that answers `debug.info` / `debug.start`,
 * [FakeProbe] as 3-Probe Debugger behind the channel seam of [AutoJs6DebugSession], sessions started through
 * [AutoJs6DebugService] like the Debug button, and the helpers of the spike (breakpoints, frames, variables, evaluate).
 * Everything a test added (sessions, breakpoints, pairing keys, the channel seam) is undone in [tearDown].
 */
abstract class DebugTestCase : RunTestCase() {

    private var savedIgnoreHeadless: String? = null
    private val probes = ArrayList<FakeProbe>()
    private val breakpoints = ArrayList<XLineBreakpoint<*>>()
    private val identities = ArrayList<String>()
    private val startedSessions: MutableList<XDebugSession> = CopyOnWriteArrayList()

    /** How often a channel of [useChannel] was closed (T301 f / g: once per session). */
    protected val cleanups = AtomicInteger()

    /** Messages of the dialogs the IDE tried to show (none expected). */
    protected val dialogs: MutableList<String> = CopyOnWriteArrayList()

    override fun setUp() {
        super.setUp()
        // LSP4IJ starts the adapter in a backgroundable task, which headless tests otherwise run on the EDT.
        savedIgnoreHeadless = System.getProperty(IGNORE_HEADLESS)
        System.setProperty(IGNORE_HEADLESS, "true")
        TestDialogManager.setTestDialog(TestDialog { message -> dialogs += message; 0 })
        // Every session, also the ones that end by themselves before a test sees them: their consoles are released in tearDown.
        project.messageBus.connect(testRootDisposable).subscribe(
            XDebuggerManager.TOPIC,
            object : XDebuggerManagerListener {
                override fun processStarted(debugProcess: XDebugProcess) {
                    startedSessions += debugProcess.session
                }
            },
        )
    }

    override fun tearDown() {
        try {
            AutoJs6DebugSession.testChannel = null
            val manager = XDebuggerManager.getInstance(project)
            for (session in manager.debugSessions) {
                if (!session.isStopped) session.stop()
            }
            waitUntil("the debug sessions to stop", 20_000) { manager.debugSessions.isEmpty() }
            // A stopped session keeps its tab (and the console editor in it) until the tab is closed.
            val descriptors = LinkedHashSet<RunContentDescriptor>()
            for (session in startedSessions) {
                try {
                    descriptors += session.runContentDescriptor
                } catch (e: Throwable) {
                    // not shown yet
                }
            }
            descriptors += RunContentManager.getInstance(project).allDescriptors
            descriptors.forEach { Disposer.dispose(it) }
            WriteAction.runAndWait<RuntimeException> {
                val breakpointManager = manager.breakpointManager
                breakpoints.forEach { breakpointManager.removeBreakpoint(it) }
            }
            probes.forEach { it.close() }
            identities.forEach { PasswordSafe.instance.set(AutoJs6DebugSession.pairingAttributes(it), null) }
            TestDialogManager.setTestDialog(TestDialog.DEFAULT)
            savedIgnoreHeadless?.let { System.setProperty(IGNORE_HEADLESS, it) } ?: System.clearProperty(IGNORE_HEADLESS)
        } catch (e: Throwable) {
            addSuppressedException(e)
        } finally {
            super.tearDown()
        }
    }

    protected fun probe(): FakeProbe = FakeProbe().also { probes.add(it) }

    /**
     * A fake AutoJs6 with 3-Probe Debugger: `debug.info` answers [info] (by default installed, not running), `debug.start`
     * answers that the service runs on the port of [probe].
     */
    protected fun debugFake(id: String, name: String, probe: FakeProbe, info: JsonObject = stoppedInfo()): FakeAutoJs6 = fake(id, name) {
        requestHook = { method, _ ->
            when (method) {
                RequestMethod.DEBUG_INFO -> info
                RequestMethod.DEBUG_START -> FakeProbe.obj(
                    "supported" to true, "available" to true, "pluginVersion" to "1.1.0", "state" to "running", "dapPort" to probe.port,
                )
                else -> null
            }
        }
    }

    protected fun stoppedInfo(): JsonObject = FakeProbe.obj("supported" to true, "available" to true, "pluginVersion" to "1.1.0", "state" to "stopped")

    /**
     * Sessions reach 3-Probe Debugger over loopback TCP to the port `debug.start` named (instead of ADB / LAN / tunnel);
     * [lan] makes the channel a LAN one (pairing, Q122 B), with [host] for the pairing identity; [relayRouter] makes the
     * local ports of other ports on the phone (the Node Inspector relay, 3-Probe P9.3) from the remote port and the
     * preferred local port (T315).
     */
    protected fun useChannel(
        lan: Boolean = false,
        host: String? = null,
        relayRouter: ((remotePort: Int, preferredLocalPort: Int) -> AutoJs6DebugSession.RelayRoute)? = null,
    ) {
        AutoJs6DebugSession.testChannel = { device, ready ->
            if (lan) DebugPairing.identity(device.deviceId, host)?.let { identities.add(it) }
            AutoJs6DebugSession.DebugChannel(
                kind = if (lan) "lan" else "test",
                host = host,
                lan = lan,
                childSessions = true,
                opener = { TcpUpstream.connect("127.0.0.1", ready.dapPort) },
                cleanup = { cleanups.incrementAndGet() },
                relayRouter = relayRouter,
            )
        }
    }

    /** A script on disk (sessions send local paths), found through the local file system like a run. */
    protected fun script(name: String, text: String): VirtualFile {
        val path = tempDir().resolve(name)
        Files.writeString(path, text)
        return LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path) ?: throw AssertionError("no virtual file for $path")
    }

    /** A debug session as the tests see it. */
    protected class Tracked(val session: XDebugSession) {
        val stopped = AtomicBoolean()
        val resumed = AtomicInteger()
        val paused = AtomicInteger()
    }

    /** Starts [settings] like the Debug button and returns the new debug session. */
    protected fun startDebug(settings: DebugSettings, timeoutMillis: Long = 30_000): Tracked {
        val manager = XDebuggerManager.getInstance(project)
        val before = manager.debugSessions.toSet()
        AutoJs6DebugService.getInstance(project).start(settings)
        waitUntil("a debug session (dialogs: $dialogs, notifications: ${notifications.map { it.content }})", timeoutMillis) {
            manager.debugSessions.any { it !in before }
        }
        val session = manager.debugSessions.first { it !in before }
        val tracked = Tracked(session)
        session.addSessionListener(object : XDebugSessionListener {
            override fun sessionPaused() {
                tracked.paused.incrementAndGet()
            }

            override fun sessionResumed() {
                tracked.resumed.incrementAndGet()
            }

            override fun sessionStopped() {
                tracked.stopped.set(true)
            }
        })
        if (session.isStopped) tracked.stopped.set(true)
        return tracked
    }

    protected fun awaitSuspended(tracked: Tracked, timeoutMillis: Long = 30_000) {
        waitUntil("the session to stop at a breakpoint (notifications: ${notifications.map { it.content }})", timeoutMillis) {
            tracked.session.isSuspended && tracked.session.currentStackFrame != null
        }
    }

    protected fun stopAndAwait(tracked: Tracked) {
        if (!tracked.session.isStopped) tracked.session.stop()
        waitUntil("the session to end", 20_000) { tracked.stopped.get() || tracked.session.isStopped }
    }

    /** The text of the console of [session] so far. */
    protected fun consoleOf(session: XDebugSession): String = when (val console = session.consoleView) {
        is ConsoleViewImpl -> {
            console.flushDeferredText()
            console.text
        }
        else -> "<console ${console?.javaClass?.name}>"
    }

    /** Waits [millis] with the EDT pumped. */
    protected fun pause(millis: Long) {
        val until = System.currentTimeMillis() + millis
        waitUntil("$millis ms", millis + 5_000) { System.currentTimeMillis() >= until }
    }

    @Suppress("UNCHECKED_CAST")
    protected fun lineType(id: String): XLineBreakpointType<XBreakpointProperties<*>> =
        XDebuggerUtil.getInstance().lineBreakpointTypes.firstOrNull { it.id == id } as? XLineBreakpointType<XBreakpointProperties<*>>
            ?: throw AssertionError("no line breakpoint type $id")

    /** A line breakpoint of the type [typeId] at the 0-based [line0] of [file]. */
    protected fun addBreakpoint(typeId: String, file: VirtualFile, line0: Int): XLineBreakpoint<XBreakpointProperties<*>> {
        val type = lineType(typeId)
        return WriteAction.computeAndWait<XLineBreakpoint<XBreakpointProperties<*>>, RuntimeException> {
            XDebuggerManager.getInstance(project).breakpointManager.addLineBreakpoint(type, file.url, line0, type.createBreakpointProperties(file, line0))
        }.also { breakpoints.add(it) }
    }

    /** The variables of the first scope of [frame] that has any, as texts. */
    protected fun variables(frame: XStackFrame): Map<String, String> {
        for ((_, scope) in children(frame)) {
            val values = children(scope).mapValues { (_, value) -> text(value) }
            if (values.isNotEmpty()) return values
        }
        return emptyMap()
    }

    protected fun children(container: XValueContainer): Map<String, XValueContainer> {
        val result = LinkedHashMap<String, XValueContainer>()
        val done = CompletableFuture<Unit>()
        container.computeChildren(object : XCompositeNode {
            override fun addChildren(children: XValueChildrenList, last: Boolean) {
                synchronized(result) {
                    for (i in 0 until children.size()) result[children.getName(i)] = children.getValue(i)
                    children.topGroups.forEach { result[it.name] = it }
                    children.bottomGroups.forEach { result[it.name] = it }
                }
                if (last) done.complete(Unit)
            }

            override fun tooManyChildren(remaining: Int) {
                done.complete(Unit)
            }

            override fun setAlreadySorted(alreadySorted: Boolean) = Unit

            override fun setErrorMessage(errorMessage: String) {
                done.complete(Unit)
            }

            override fun setErrorMessage(errorMessage: String, link: XDebuggerTreeNodeHyperlink?) {
                done.complete(Unit)
            }

            override fun setMessage(message: String, icon: Icon?, attributes: SimpleTextAttributes, link: XDebuggerTreeNodeHyperlink?) = Unit
        })
        waitUntil("the children", 30_000) { done.isDone }
        return synchronized(result) { LinkedHashMap(result) }
    }

    protected fun text(value: XValueContainer): String {
        if (value !is XValue) return "<group>"
        val text = AtomicReference<String?>()
        value.computePresentation(object : XValueNode {
            override fun setPresentation(icon: Icon?, type: String?, value: String, hasChildren: Boolean) {
                text.set(value)
            }

            override fun setPresentation(icon: Icon?, presentation: XValuePresentation, hasChildren: Boolean) {
                text.set(XValuePresentationUtil.computeValueText(presentation))
            }

            override fun setFullValueEvaluator(fullValueEvaluator: XFullValueEvaluator) = Unit
        }, XValuePlace.TREE)
        waitUntil("the presentation", 30_000) { text.get() != null }
        return text.get()!!
    }

    protected fun evaluate(frame: XStackFrame, expression: String): String {
        val evaluator = frame.evaluator ?: throw AssertionError("no evaluator")
        val result = AtomicReference<Any?>()
        evaluator.evaluate(expression, object : XDebuggerEvaluator.XEvaluationCallback {
            override fun evaluated(value: XValue) {
                result.set(value)
            }

            override fun errorOccurred(errorMessage: String) {
                result.set("error: $errorMessage")
            }
        }, frame.sourcePosition)
        waitUntil("the evaluation", 30_000) { result.get() != null }
        return (result.get() as? XValue)?.let { text(it) } ?: result.get().toString()
    }

    companion object {
        private const val IGNORE_HEADLESS = "intellij.progress.task.ignoreHeadless"

        /** The spike's script (9 lines); the tests stop on line 3 (0-based 2). */
        val SCRIPT: String = listOf(
            "var a = 20;",
            "var b = 22;",
            "b = b + a;",
            "console.log('probe:b=' + b);",
            "console.error('probe:to stderr');",
            "for (var i = 0; i < 3; i++) {",
            "  var c = i * 2;",
            "}",
            "console.log('probe:done');",
            "",
        ).joinToString("\n")
    }
}
