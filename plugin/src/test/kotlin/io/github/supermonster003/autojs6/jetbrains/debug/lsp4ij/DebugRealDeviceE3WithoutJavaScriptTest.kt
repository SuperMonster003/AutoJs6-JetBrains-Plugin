package io.github.supermonster003.autojs6.jetbrains.debug.lsp4ij

import com.intellij.xdebugger.impl.XDebugSessionImpl
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import io.github.supermonster003.autojs6.jetbrains.debug.DebugSettings
import io.github.supermonster003.autojs6.jetbrains.debug.Lsp4ijSupport

/**
 * The spike scenarios on a real device without the JavaScript debugger (3-Probe P9.2 item 3, E3, task
 * `testWithoutJavaScript`): LSP4IJ's DAP line breakpoints (T222) with variables and evaluate, a hit condition (LSP4IJ
 * 0.30.0), a false condition and a log point, and Pause Program and Resume (T312: the Community case of E4 2026-11-27
 * P9.2 item 12). See [DebugRealDeviceE3Base] for the device setup.
 *
 *     AUTOJS6_E3_SERIAL=<serial> AUTOJS6_E3_REPORT=<file> ./gradlew :plugin:testWithoutJavaScript --tests "*DebugRealDeviceE3WithoutJavaScriptTest*" --rerun --no-configuration-cache
 */
class DebugRealDeviceE3WithoutJavaScriptTest : DebugRealDeviceE3Base() {

    fun testDapBreakpointsOnRealDevice() = onDevice {
        check("no JavaScript debugger: DAP line breakpoints", !Lsp4ijSupport.hasJavaScriptDebugger())
        stage("DAP breakpoint and hit condition") { breakpoints() }
        stage("DAP condition false and log point") { logPoint() }
        stage("Pause and Resume without the JavaScript debugger") { pauseAndResume() }
    }

    /** T312: Pause Program is enabled while the script runs, pauses it, and Resume runs it to its end. */
    private fun pauseAndResume() {
        val file = script("e3-dap-busy.js", BUSY)
        val tracked = startDebug(DebugSettings(name = "e3-dap-busy.js", path = file.path), 90_000)
        pause(4_000)
        val running = !tracked.session.isSuspended && !tracked.session.isStopped
        check("Pause Program enabled while the script runs", running && (tracked.session as XDebugSessionImpl).isPauseActionSupported, "running=$running")
        tracked.session.pause()
        val paused = try {
            awaitSuspended(tracked, 20_000)
            true
        } catch (e: AssertionError) {
            false
        }
        check("Pause: suspended in the busy loop", paused, position(tracked.session))
        if (!paused) {
            stopAndAwait(tracked)
            return
        }
        tracked.session.resume()
        val resumed = try {
            waitUntil("the session to run again", 10_000) { !tracked.session.isSuspended }
            true
        } catch (e: AssertionError) {
            false
        }
        check("Resume after Pause: running again", resumed)
        val ended = awaitEnd(tracked, 60_000)
        check("Resume after Pause: the loop runs to its end", ended && consoleText(tracked.session).contains("e3:busy done"), "ended=$ended")
        if (!ended) stopAndAwait(tracked)
    }

    private fun breakpoints() {
        val file = script("e3-dap.js", SCRIPT)
        addBreakpoint(DAP_BREAKPOINT, file, LINE_B)
        hitCondition(addBreakpoint(DAP_BREAKPOINT, file, LINE_LOOP), "== 2")
        val tracked = startDebug(DebugSettings(name = "e3-dap.js", path = file.path), 90_000)
        awaitSuspended(tracked, 90_000)
        val session = tracked.session
        check("DAP breakpoint: stops at line ${LINE_B + 1}", session.currentStackFrame?.sourcePosition?.let { it.file == file && it.line == LINE_B } == true, position(session))
        val frame = session.currentStackFrame!!
        val variables = variables(frame)
        check("variables a = 20, b = 42", variables["a"] == "20" && variables["b"] == "42", "a=${variables["a"]} b=${variables["b"]}")
        val sum = evaluate(frame, "a + b")
        check("evaluate a + b = 62", sum == "62", sum)

        session.resume()
        val atLoop = awaitLine(tracked, LINE_LOOP)
        val i = if (atLoop) evaluate(session.currentStackFrame!!, "i") else null
        check("hit condition == 2: stops on the second hit, i = 1", i == "1", if (atLoop) "i=$i" else position(session))

        session.resume()
        check("session ends with the script", awaitEnd(tracked))
        check("ADB: forward removed after the session", dapForwards() == 0, "${dapForwards()} forward(s)")
    }

    private fun logPoint() {
        val file = script("e3-dap-log.js", SCRIPT)
        condition(addBreakpoint(DAP_BREAKPOINT, file, LINE_B), "a > 100")
        logPoint(addBreakpoint(DAP_BREAKPOINT, file, LINE_LOOP), "'e3:c=' + c")
        val tracked = startDebug(DebugSettings(name = "e3-dap-log.js", path = file.path), 90_000)
        val ended = awaitEnd(tracked, 90_000)
        check("DAP condition a > 100 and a log point: no stop, session ends", ended && tracked.paused.get() == 0, "ended=$ended, stops=${tracked.paused.get()}")
        val console = consoleText(tracked.session)
        check("DAP log point: e3:c=0 and e3:c=2 in the console", console.contains("e3:c=0") && console.contains("e3:c=2"),
            console.lines().filter { it.contains("e3:c=") }.joinToString(", ") { it.trim() }.ifEmpty { "no log point line" })
    }

    companion object {
        const val DAP_BREAKPOINT = "dap-breakpoint"

        /** About 20 s of a busy loop. */
        val BUSY: String = "var end = Date.now() + 20000;\nvar n = 0;\nwhile (Date.now() < end) {\n  n++;\n}\nconsole.log('e3:busy done');\n"
    }
}
