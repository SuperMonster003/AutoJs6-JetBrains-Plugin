package io.github.supermonster003.autojs6.jetbrains.debug.lsp4ij

import io.github.supermonster003.autojs6.jetbrains.debug.DebugSettings
import io.github.supermonster003.autojs6.jetbrains.debug.Lsp4ijSupport

/**
 * The spike scenarios on a real device with the JavaScript debugger (3-Probe P9.2 item 3, E3, task `test`): JavaScript
 * line breakpoints (T222) with a condition and as a log point, variables and evaluate, the console, the Pause button on
 * a busy loop, a child session (P3.8, child script with `debugger`), and the ADB forward of each session (removed when
 * it ends). See [DebugRealDeviceE3Base] for the device setup.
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

    companion object {
        const val JAVASCRIPT_BREAKPOINT = "javascript"

        /** About 20 s of a busy loop (the spike's Pause scenario). */
        val BUSY: String = "var end = Date.now() + 20000;\nvar n = 0;\nwhile (Date.now() < end) {\n  n++;\n}\nconsole.log('e3:busy done');\n"

        val CHILD: String = "var x = 5;\ndebugger;\nconsole.log('e3:child x=' + x);\n"
    }
}
