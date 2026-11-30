package io.github.supermonster003.autojs6.jetbrains.debug

import com.intellij.execution.ExecutionException
import com.intellij.execution.RunManager
import com.intellij.execution.configurations.ConfigurationTypeUtil
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.execution.executors.DefaultDebugExecutor
import com.intellij.execution.runners.ExecutionEnvironmentBuilder
import com.intellij.execution.runners.ProgramRunner
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.xdebugger.XDebugSession
import com.intellij.xdebugger.XDebugSessionListener
import com.intellij.xdebugger.XDebuggerManager
import com.intellij.xdebugger.XDebuggerUtil
import com.intellij.xdebugger.breakpoints.XBreakpointProperties
import com.intellij.xdebugger.breakpoints.XLineBreakpoint
import com.intellij.xdebugger.breakpoints.XLineBreakpointType
import io.github.supermonster003.autojs6.devprotocol.debug.NodeAttach
import io.github.supermonster003.autojs6.devprotocol.debug.NodeAttachRoots
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The Node.js attach of one debug session (3-Probe P9.3, T157, T303): when 3-Probe Debugger reports the Node Inspector
 * relay of a Node.js launch (`autojs6.nodeInspector`), the JavaScript debugger of the IDE (WebStorm, IntelliJ IDEA
 * Ultimate) attaches to it with an "Attach to Node.js/Chrome" configuration made by reflection: the plugin does not
 * depend on the JavaScript debugger. Without it the person gets the way to Chrome DevTools instead, in a notification
 * and, with the same sentences, on the debug console ([console]): the balloon is collapsed at first (T317).
 *
 * The launch always stops at the first line (`stopOnEntry` goes to 3-Probe Debugger): the JavaScript debugger places
 * the breakpoints in that pause and goes on by itself. When the person asked for `stopOnEntry`, a temporary JavaScript
 * line breakpoint on the first line of the local entry keeps it there; it is removed at the first pause. The attach
 * sessions end with their debug session ([stopAll]).
 */
class NodeInspectorAttach(private val project: Project, private val console: (String) -> Unit = {}) {

    /** One Inspector to attach to. */
    class Target(
        /** The local port of the relay (the ADB forward, the pipe). */
        val port: Int,
        /** The name of the script, for the session name and the texts. */
        val name: String,
        /** The local and remote roots, or `null` to let the debugger find the files by name. */
        val mapping: NodeAttachRoots?,
        /** The local entry file, for the temporary breakpoint. */
        val entry: VirtualFile?,
        /** The person asked to stop at the first line. */
        val stopOnEntry: Boolean,
        /** How long the script waits for a debugger (`waitForFrontendTimeoutMs`), for the DevTools text. */
        val waitMillis: Long?,
    )

    private val sessions = CopyOnWriteArrayList<XDebugSession>()
    private val breakpoints = CopyOnWriteArrayList<XLineBreakpoint<*>>()

    @Volatile
    private var stopped = false

    /** Attaches to [target] (background thread); failures are reported to the person. */
    fun attach(target: Target) {
        if (stopped || project.isDisposed) return
        val configuration = if (Lsp4ijSupport.hasJavaScriptDebugger()) configuration(target) else null
        if (configuration == null) {
            offerDevtools(target)
            return
        }
        val breakpoint = if (target.stopOnEntry) target.entry?.let { entryBreakpoint(it) } else null
        try {
            start(configuration, breakpoint)
        } catch (e: Exception) {
            breakpoint?.let { remove(it) }
            LOG.info("the Node.js attach did not start: ${e.javaClass.simpleName}")
            DebugMessages.error(project, AutoJs6Bundle.message("debug.node.attach.failed", e.message ?: e.javaClass.simpleName))
        }
    }

    /** Ends the attach sessions and removes the temporary breakpoints (the debug session ended). */
    fun stopAll() {
        stopped = true
        for (session in sessions) {
            if (!session.isStopped) session.stop()
        }
        for (breakpoint in breakpoints) remove(breakpoint)
    }

    /**
     * The "Attach to Node.js/Chrome" configuration (`ChromiumRemoteDebugType`, `JSRemoteDebugConfiguration`): host
     * 127.0.0.1, the local port and one mapping of the local root to `file://` + the remote root. `null` when the IDE
     * has no such configuration or it cannot be set up (a JavaScript debugger with another API).
     */
    private fun configuration(target: Target): RunConfiguration? {
        val type = ConfigurationTypeUtil.findConfigurationType(CHROMIUM_REMOTE_TYPE) ?: return null
        val factory = type.configurationFactories.firstOrNull() ?: return null
        return try {
            val name = AutoJs6Bundle.message("debug.node.attach.name", target.name)
            val configuration = RunManager.getInstance(project).createConfiguration(name, factory).configuration
            val type = configuration.javaClass
            type.getMethod("setHost", String::class.java).invoke(configuration, LOOPBACK)
            type.getMethod("setPort", Int::class.javaPrimitiveType).invoke(configuration, target.port)
            try {
                type.getMethod("setRestartOnDisconnect", Boolean::class.javaPrimitiveType).invoke(configuration, false)
            } catch (e: NoSuchMethodException) {
                // older or newer debuggers: the default does not reconnect either
            }
            target.mapping?.let { roots ->
                @Suppress("UNCHECKED_CAST")
                val mappings = type.getMethod("getMappings").invoke(configuration) as MutableList<Any>
                val bean = Class.forName(MAPPING_BEAN, true, type.classLoader)
                    .getConstructor(String::class.java, String::class.java)
                    .newInstance(FileUtil.toSystemIndependentName(roots.localRoot), NodeAttach.remoteUrl(roots.remotePath))
                mappings.add(bean)
            }
            configuration
        } catch (e: Exception) {
            LOG.warn("the Attach to Node.js configuration cannot be set up: ${e.javaClass.simpleName}")
            null
        } catch (e: LinkageError) {
            LOG.warn("the Attach to Node.js configuration cannot be set up: ${e.javaClass.simpleName}")
            null
        }
    }

    /**
     * A JavaScript line breakpoint on the first line of [file] that keeps the first pause (T303); `null` when the
     * person has one there already (it keeps the pause too) or the IDE has no JavaScript breakpoints.
     */
    private fun entryBreakpoint(file: VirtualFile): XLineBreakpoint<*>? {
        @Suppress("UNCHECKED_CAST")
        val type = XDebuggerUtil.getInstance().lineBreakpointTypes.firstOrNull { it.id == JAVASCRIPT_BREAKPOINT_TYPE }
            as? XLineBreakpointType<XBreakpointProperties<*>> ?: return null
        return WriteAction.computeAndWait<XLineBreakpoint<*>?, RuntimeException> {
            val manager = XDebuggerManager.getInstance(project).breakpointManager
            if (project.isDisposed || manager.findBreakpointsAtLine(type, file, 0).isNotEmpty()) {
                null
            } else {
                manager.addLineBreakpoint(type, file.url, 0, type.createBreakpointProperties(file, 0))
            }
        }?.also { breakpoints += it }
    }

    private fun start(configuration: RunConfiguration, breakpoint: XLineBreakpoint<*>?) {
        var failure: ExecutionException? = null
        ApplicationManager.getApplication().invokeAndWait {
            if (stopped || project.isDisposed) {
                breakpoint?.let { remove(it) }
                return@invokeAndWait
            }
            try {
                val manager = XDebuggerManager.getInstance(project)
                val before = manager.debugSessions.toSet()
                val environment = ExecutionEnvironmentBuilder.create(project, DefaultDebugExecutor.getDebugExecutorInstance(), configuration)
                    .build(
                        ProgramRunner.Callback { descriptor ->
                            val created = manager.debugSessions.filter { it !in before }
                            // By the console, not XDebugSession.getRunContentDescriptor: deprecated since 261 (P9.4).
                            val byConsole = descriptor.executionConsole?.let { manager.getDebugSession(it) }?.takeIf { it in created }
                            started(byConsole ?: created.firstOrNull { it.sessionName == configuration.name }, breakpoint)
                        },
                    )
                environment.runner.execute(environment)
            } catch (e: ExecutionException) {
                failure = e
            }
        }
        failure?.let { throw it }
    }

    private fun started(session: XDebugSession?, breakpoint: XLineBreakpoint<*>?) {
        if (session == null) {
            breakpoint?.let { remove(it) }
            return
        }
        sessions += session
        session.addSessionListener(object : XDebugSessionListener {
            override fun sessionPaused() {
                breakpoint?.let { remove(it) }
            }

            override fun sessionStopped() {
                sessions -= session
                breakpoint?.let { remove(it) }
            }
        })
        // Paused or ended before the listener was there.
        if (session.isSuspended || session.isStopped) breakpoint?.let { remove(it) }
        if (session.isStopped) sessions -= session
        if (stopped && !session.isStopped) session.stop()
    }

    private fun remove(breakpoint: XLineBreakpoint<*>) {
        if (!breakpoints.remove(breakpoint)) return
        ApplicationManager.getApplication().invokeLater(
            { WriteAction.run<RuntimeException> { XDebuggerManager.getInstance(project).breakpointManager.removeBreakpoint(breakpoint) } },
            project.disposed,
        )
    }

    /** No JavaScript debugger: the ways to Chrome DevTools, with Copy (3-Probe P9.3, T315, T317). */
    private fun offerDevtools(target: Target) {
        val offer = devtoolsOffer(target.name, target.port, NodeAttach.devtoolsUrl(target.port), target.waitMillis)
        LOG.info("no JavaScript debugger: the ways to Chrome DevTools were offered (port ${target.port}, wait ${target.waitMillis} ms)")
        for (line in offer.lines) console(line)
        DebugMessages.copyable(project, offer.text, offer.copies)
    }

    /** What [offerDevtools] says: the sentences (one line each on the console) and the Copy actions (label to copied text). */
    class DevtoolsOffer(val lines: List<String>, val copies: List<Pair<String, String>>) {
        /** The text of the notification. */
        val text: String get() = lines.joinToString(" ")
    }

    companion object {
        private val LOG = Logger.getInstance(NodeInspectorAttach::class.java)

        /**
         * What a Node.js launch says in an IDE without a JavaScript debugger (T315, T317): chrome://inspect first (at the
         * Node.js default port 9229 it lists the script without configuration, else `127.0.0.1:<port>` is added under
         * "Configure..."). The person finds the entry by its port: while the script waits, the Inspector calls itself
         * `Node.js[<process ID>]` and `file:///` (Q235). Then how long the script waits, as 3-Probe Debugger reported it,
         * and the direct DevTools address, which a Chrome profile that never opened DevTools answers with ERR_INVALID_URL
         * (E4 2026-11-27, P9.3 item 3).
         */
        fun devtoolsOffer(name: String, port: Int, devtools: String?, waitMillis: Long?): DevtoolsOffer {
            val target = "$LOOPBACK:$port"
            val lines = buildList {
                add(AutoJs6Bundle.message("debug.node.devtools", port.toString()))
                add(AutoJs6Bundle.message("debug.node.devtools.entry", name))
                add(AutoJs6Bundle.message("debug.node.devtools.configure", target))
                waitMillis?.takeIf { it > 0 }?.let { add(AutoJs6Bundle.message("debug.node.devtools.wait", (it + 999) / 1000)) }
                if (devtools != null) add(AutoJs6Bundle.message("debug.node.devtools.direct", devtools))
            }
            val copies = buildList {
                if (devtools != null) add(AutoJs6Bundle.message("debug.node.devtools.copy") to devtools)
                add(AutoJs6Bundle.message("debug.node.devtools.copy.target", target) to target)
            }
            return DevtoolsOffer(lines, copies)
        }

        /** "Attach to Node.js/Chrome" of the JavaScript debugger. */
        const val CHROMIUM_REMOTE_TYPE: String = "ChromiumRemoteDebugType"
        private const val MAPPING_BEAN = "com.intellij.javascript.debugger.execution.RemoteUrlMappingBean"

        /** The line breakpoints of the JavaScript debugger. */
        const val JAVASCRIPT_BREAKPOINT_TYPE: String = "javascript"
        private const val LOOPBACK = "127.0.0.1"
    }
}
