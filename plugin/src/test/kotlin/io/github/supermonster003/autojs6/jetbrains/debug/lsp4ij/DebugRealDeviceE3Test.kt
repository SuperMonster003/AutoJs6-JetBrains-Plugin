package io.github.supermonster003.autojs6.jetbrains.debug.lsp4ij

import com.intellij.openapi.vfs.VirtualFile
import com.intellij.xdebugger.XDebugSession
import com.intellij.xdebugger.XDebuggerManager
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import io.github.supermonster003.autojs6.jetbrains.debug.DebugSettings
import io.github.supermonster003.autojs6.jetbrains.debug.Lsp4ijSupport

/**
 * The spike scenarios on a real device with the JavaScript debugger (3-Probe P9.2 item 3, E3, task `test`): JavaScript
 * line breakpoints (T222) with a condition and as a log point, variables and evaluate, the console, the Pause button on
 * a busy loop, a child session (P3.8, child script with `debugger`), the ADB forward of each session (removed when
 * it ends), and the Node.js attach (3-Probe P9.3: a `.node.js` launch on the Node.js runtime, the JavaScript debugger
 * attached through the Node Inspector relay, with and without `stopOnEntry`). See [DebugRealDeviceE3Base] for the
 * device setup; the Node.js stages need the Node.js runtime plugin on the device.
 *
 *     AUTOJS6_E3_SERIAL=<serial> AUTOJS6_E3_REPORT=<file> ./gradlew :plugin:test --tests "*DebugRealDeviceE3Test*" --rerun --no-configuration-cache
 */
class DebugRealDeviceE3Test : DebugRealDeviceE3Base() {

    fun testDebugOnRealDevice() = onDevice {
        check("JavaScript debugger present: JavaScript line breakpoints", Lsp4ijSupport.hasJavaScriptDebugger())
        stage("breakpoints, condition, evaluate") { breakpoints() }
        stage("condition false and log point") { logPoint() }
        stage("pause") { pauseBusyLoop() }
        stage("child session") { childSession() }
        stage("Node.js attach, stopOnEntry") { nodeAttach(stopOnEntry = true) }
        stage("Node.js attach, breakpoint") { nodeAttach(stopOnEntry = false) }
    }

    private fun breakpoints() {
        val file = script("e3-main.js", SCRIPT)
        addBreakpoint(JAVASCRIPT_BREAKPOINT, file, LINE_B)
        condition(addBreakpoint(JAVASCRIPT_BREAKPOINT, file, LINE_LOOP), "i == 2")
        val started = System.currentTimeMillis()
        val tracked = startDebug(DebugSettings(name = "e3-main.js", path = file.path), 90_000)
        awaitSuspended(tracked, 90_000)
        val session = tracked.session
        check("JavaScript breakpoint: stops at line ${LINE_B + 1}", session.currentStackFrame?.sourcePosition?.let { it.file == file && it.line == LINE_B } == true,
            "${position(session)}, ${System.currentTimeMillis() - started} ms after Debug")
        val frame = session.currentStackFrame!!
        val variables = variables(frame)
        check("variables a = 20, b = 42", variables["a"] == "20" && variables["b"] == "42", "a=${variables["a"]} b=${variables["b"]}")
        val sum = evaluate(frame, "a + b")
        check("evaluate a + b = 62", sum == "62", sum)
        check("ADB: one forward to the debugging port during the session", dapForwards() == 1, "${dapForwards()} forward(s)")

        session.resume()
        val atLoop = awaitLine(tracked, LINE_LOOP)
        val i = if (atLoop) evaluate(session.currentStackFrame!!, "i") else null
        check("condition i == 2: first stop in the loop has i = 2", i == "2", if (atLoop) "i=$i" else position(session))

        session.resume()
        val ended = awaitEnd(tracked)
        check("session ends with the script", ended)
        val console = consoleText(session)
        check("console: output of the script", console.contains("probe:b=42") && console.contains("probe:to stderr") && console.contains("probe:done"),
            "${console.lines().count { it.contains("probe:") }} probe line(s)")
        check("ADB: forward removed after the session", dapForwards() == 0, "${dapForwards()} forward(s)")
    }

    private fun logPoint() {
        val file = script("e3-log.js", SCRIPT)
        condition(addBreakpoint(JAVASCRIPT_BREAKPOINT, file, LINE_B), "a > 100")
        logPoint(addBreakpoint(JAVASCRIPT_BREAKPOINT, file, LINE_LOOP), "'e3:c=' + c")
        val tracked = startDebug(DebugSettings(name = "e3-log.js", path = file.path), 90_000)
        val ended = awaitEnd(tracked, 90_000)
        check("condition a > 100 and a log point: no stop, session ends", ended && tracked.paused.get() == 0, "ended=$ended, stops=${tracked.paused.get()}")
        val console = consoleText(tracked.session)
        check("log point: e3:c=0 and e3:c=2 in the console", console.contains("e3:c=0") && console.contains("e3:c=2"),
            console.lines().filter { it.contains("e3:c=") }.joinToString(", ") { it.trim() }.ifEmpty { "no log point line" })
    }

    private fun pauseBusyLoop() {
        val file = script("e3-busy.js", BUSY)
        val tracked = startDebug(DebugSettings(name = "e3-busy.js", path = file.path), 90_000)
        pause(4_000)
        tracked.session.pause()
        val paused = try {
            awaitSuspended(tracked, 20_000)
            true
        } catch (e: AssertionError) {
            false
        }
        check("Pause on a busy loop: suspended", paused, position(tracked.session))
        stopAndAwait(tracked)
        check("Stop: session ends", tracked.session.isStopped)
    }

    /** LSP4IJ runs a child session (`startDebugging`) as a child client of the same debug session: its stop shows there. */
    private fun childSession() {
        val child = push("child.js", CHILD)
        val file = script("e3-parent.js", listOf("engines.execScriptFile('$child');", "sleep(4000);", "console.log('e3:parent done');", "").joinToString("\n"))
        val tracked = startDebug(DebugSettings(name = "e3-parent.js", path = file.path, childSessions = true, debugChildScripts = true), 90_000)
        val stopped = try {
            awaitSuspended(tracked, 60_000)
            true
        } catch (e: AssertionError) {
            false
        }
        val x = if (stopped) evaluate(tracked.session.currentStackFrame!!, "x") else null
        val session = tracked.session
        val stacks = session.suspendContext?.executionStacks?.joinToString("/") { it.displayName } ?: "-"
        check("child session: stops at debugger in the child script, x = 5", x == "5",
            if (stopped) "${position(session)}, x=$x" else "no stop: stops=${tracked.paused.get()}, suspended=${session.isSuspended}, stacks=$stacks")
        if (stopped) tracked.session.resume()
        val ended = awaitEnd(tracked)
        check("session ends with the parent and child scripts", ended)
        val console = consoleText(tracked.session)
        check("console: output of the parent", console.contains("e3:parent done"), "child line: ${console.contains("e3:child x=5")}")
    }

    /**
     * A Node.js launch (3-Probe P9.3): the attach session of the JavaScript debugger stops at the first line of the
     * local script with `stopOnEntry` (the temporary breakpoint goes away), else at the breakpoint on line 3; the
     * script runs to its end, the attach session ends with the debug session, the ADB forward to the relay is removed.
     */
    private fun nodeAttach(stopOnEntry: Boolean) {
        val name = if (stopOnEntry) "e3-entry.node.js" else "e3-break.node.js"
        val file = script(name, NODE)
        if (!stopOnEntry) addBreakpoint(JAVASCRIPT_BREAKPOINT, file, NODE_LINE_C)
        val manager = XDebuggerManager.getInstance(project)
        val before = manager.debugSessions.toSet()
        val started = System.currentTimeMillis()
        val tracked = startDebug(DebugSettings(name = name, path = file.path, stopOnEntry = stopOnEntry), 90_000)
        val child = try {
            waitUntil("the Node.js attach session", 90_000) { manager.debugSessions.any { it !in before && it !== tracked.session } }
            manager.debugSessions.first { it !in before && it !== tracked.session }
        } catch (e: AssertionError) {
            null
        }
        check("Node.js ($name): attach session started", child != null,
            child?.let { "${it.sessionName}, ${System.currentTimeMillis() - started} ms after Debug" } ?: "no attach session")
        if (child == null) {
            stopAndAwait(tracked)
            return
        }
        check("ADB: one forward to the Node Inspector relay during the session", forwards(NODE_RELAY_PORT) == 1, "${forwards(NODE_RELAY_PORT)} forward(s)")
        val line0 = if (stopOnEntry) 0 else NODE_LINE_C
        val paused = awaitNodeLine(child, file, line0)
        check("Node.js ($name): stops at line ${line0 + 1} of the local script", paused, nodePosition(child))
        if (paused && stopOnEntry) {
            val type = lineType(JAVASCRIPT_BREAKPOINT)
            val left = try {
                waitUntil("the temporary breakpoint to go", 10_000) { manager.breakpointManager.findBreakpointsAtLine(type, file, 0).isEmpty() }
                0
            } catch (e: AssertionError) {
                manager.breakpointManager.findBreakpointsAtLine(type, file, 0).size
            }
            check("Node.js: temporary first-line breakpoint removed", left == 0, "$left left")
        }
        if (paused && !stopOnEntry) {
            val sum = evaluate(child.currentStackFrame!!, "a + b")
            check("Node.js evaluate a + b = 3", sum == "3", sum)
        }
        if (paused) child.resume()
        val ended = awaitEnd(tracked, 60_000)
        check("Node.js ($name): debug session ends with the script", ended, "stopped=${tracked.session.isStopped}")
        if (!ended) stopAndAwait(tracked)
        val childEnded = try {
            waitUntil("the attach session to end", 20_000) { child.isStopped }
            true
        } catch (e: AssertionError) {
            false
        }
        check("Node.js: attach session ends with the debug session", childEnded)
        check("ADB: Node Inspector relay forward removed after the session", forwards(NODE_RELAY_PORT) == 0, "${forwards(NODE_RELAY_PORT)} forward(s)")
    }

    private fun awaitNodeLine(session: XDebugSession, file: VirtualFile, line0: Int): Boolean = try {
        waitUntil("the attach session to stop at line ${line0 + 1}", 60_000) {
            session.isSuspended && session.currentPosition?.let { it.file == file && it.line == line0 } == true
        }
        true
    } catch (e: AssertionError) {
        false
    }

    private fun nodePosition(session: XDebugSession): String =
        session.currentPosition?.let { "${it.file.name}:${it.line + 1}" } ?: "no position (suspended=${session.isSuspended})"

    companion object {
        const val JAVASCRIPT_BREAKPOINT = "javascript"

        /** A Node.js script; 0-based line [NODE_LINE_C] is `var c = a + b;`. */
        val NODE: String = "var a = 1;\nvar b = 2;\nvar c = a + b;\nconsole.log('e3:node c=' + c);\n"
        const val NODE_LINE_C = 2

        /** About 20 s of a busy loop (the spike's Pause scenario). */
        val BUSY: String = "var end = Date.now() + 20000;\nvar n = 0;\nwhile (Date.now() < end) {\n  n++;\n}\nconsole.log('e3:busy done');\n"

        val CHILD: String = "var x = 5;\ndebugger;\nconsole.log('e3:child x=' + x);\n"
    }
}
