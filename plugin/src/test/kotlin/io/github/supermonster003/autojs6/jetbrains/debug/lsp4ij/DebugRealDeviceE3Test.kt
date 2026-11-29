package io.github.supermonster003.autojs6.jetbrains.debug.lsp4ij

import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.xdebugger.XDebugSession
import com.intellij.xdebugger.XDebuggerManager
import com.intellij.xdebugger.impl.XDebugSessionImpl
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.debug.DebugConfigs
import io.github.supermonster003.autojs6.devprotocol.request.DeviceRequests
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import io.github.supermonster003.autojs6.jetbrains.debug.AutoJs6DebugSession
import io.github.supermonster003.autojs6.jetbrains.debug.DebugMessages
import io.github.supermonster003.autojs6.jetbrains.debug.DebugSettings
import io.github.supermonster003.autojs6.jetbrains.debug.Lsp4ijSupport
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * The spike scenarios on a real device with the JavaScript debugger (3-Probe P9.2 item 3, E3, task `test`): JavaScript
 * line breakpoints (T222) with a condition and as a log point, variables and evaluate, the console, the Pause button on
 * a busy loop, a child session (P3.8, child script with `debugger`), the ADB forward of each session (removed when
 * it ends), and the Node.js attach (3-Probe P9.3: a `.node.js` launch on the Node.js runtime, the JavaScript debugger
 * attached through the Node Inspector relay, with and without `stopOnEntry`). See [DebugRealDeviceE3Base] for the
 * device setup; the Node.js stages need the Node.js runtime plugin on the device.
 *
 * Batch 21 (E4 2026-11-27): the console says "preparing" once (T311), Pause and Resume on a busy loop (T312), a project
 * debug saves in a task of its own (T313), steps and continues each shown as paused (3-Probe ba68a2f), an unattended
 * pairing timeout explained (T310, needs a debug build of 3-Probe for its E2E alias), and TypeScript stepping
 * (`AUTOJS6_E3_TS=1`: a host with c9a3a53fc and TypeScript Engine 0.7.0 or later on the device).
 *
 *     AUTOJS6_E3_SERIAL=<serial> AUTOJS6_E3_REPORT=<file> ./gradlew :plugin:test --tests "*DebugRealDeviceE3Test*" --rerun --no-configuration-cache
 */
class DebugRealDeviceE3Test : DebugRealDeviceE3Base() {

    fun testDebugOnRealDevice() = onDevice { connection ->
        check("JavaScript debugger present: JavaScript line breakpoints", Lsp4ijSupport.hasJavaScriptDebugger())
        stage("breakpoints, condition, evaluate") { breakpoints(connection) }
        stage("condition false and log point") { logPoint() }
        stage("pause") { pauseBusyLoop() }
        stage("steps and continues") { stepsAndContinues() }
        stage("project debug") { projectDebug(connection) }
        stage("child session") { childSession() }
        stage("Node.js attach, stopOnEntry") { nodeAttach(stopOnEntry = true) }
        stage("Node.js attach, breakpoint") { nodeAttach(stopOnEntry = false) }
        stage("TypeScript step") { typeScriptStep() }
        stage("pairing timeout") { pairingTimeout(connection) }
    }

    private fun breakpoints(connection: DeviceConnection) {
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
        val preparing = AutoJs6Bundle.message("debug.console.preparing", "e3-main.js", connection.deviceName)
        val preparingLines = consoleText(session).split(preparing).size - 1
        check("console: the preparing line once (T311)", preparingLines == 1, "$preparingLines time(s)")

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

    /** T312 (P9.2 item 12): Pause Program on a running busy loop, then Resume runs it to its end. */
    private fun pauseBusyLoop() {
        val file = script("e3-busy.js", BUSY)
        val tracked = startDebug(DebugSettings(name = "e3-busy.js", path = file.path), 90_000)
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
        check("Pause on a busy loop: suspended", paused, position(tracked.session))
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

    /**
     * 3-Probe ba68a2f (Q232 A, card C of batch 21): [STEP_ROUNDS] rounds of two Step Overs and a Resume to the breakpoint
     * of the next iteration; every stop has to show as paused in the IDE. Before the fix about 5 % of the stops showed
     * "running" while the script was stopped (a `continued` event after the `stopped` event).
     */
    private fun stepsAndContinues() {
        val file = script("e3-steps.js", STEPS)
        addBreakpoint(JAVASCRIPT_BREAKPOINT, file, STEPS_LINE_X)
        val tracked = startDebug(DebugSettings(name = "e3-steps.js", path = file.path), 90_000)
        awaitSuspended(tracked, 90_000)
        val session = tracked.session
        var operations = 0
        var shownRunning = 0
        var lost = 0
        var wrongLine = 0
        val started = System.currentTimeMillis()
        rounds@ for (round in 0 until STEP_ROUNDS) {
            for (step in 0 until 3) {
                val before = tracked.paused.get()
                if (step < 2) session.stepOver(false) else session.resume()
                operations++
                val stopped = try {
                    waitUntil("the next stop", 20_000) { tracked.paused.get() > before && session.isSuspended }
                    true
                } catch (e: AssertionError) {
                    false
                }
                if (!stopped) {
                    lost++
                    break@rounds
                }
                // A late `continued` would resume the view of the IDE while the script stays stopped.
                pause(STEP_SETTLE_MILLIS)
                if (!session.isSuspended) shownRunning++
                val expected = if (step < 2) STEPS_LINE_X + step + 1 else STEPS_LINE_X
                if (session.currentStackFrame?.sourcePosition?.line != expected) wrongLine++
            }
        }
        val millis = System.currentTimeMillis() - started
        check(
            "steps and continues: >= 50 in a row, every stop shown as paused",
            operations >= 50 && lost == 0 && shownRunning == 0 && wrongLine == 0,
            "operations=$operations shownRunning=$shownRunning lost=$lost wrongLine=$wrongLine, ${millis / 1000} s",
        )
        stopAndAwait(tracked)
    }

    /**
     * A project debug shows the save on its launch indicator, then stops at the main script's breakpoint.
     * The copy on the device is deleted afterwards.
     */
    private fun projectDebug(connection: DeviceConnection) {
        val name = "$tag-project"
        val dir = tempDir().resolve(name)
        Files.createDirectories(dir)
        Files.writeString(dir.resolve("project.json"), "{\"name\": \"$name\", \"main\": \"main.js\"}")
        Files.writeString(dir.resolve("main.js"), SCRIPT)
        val main = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(dir.resolve("main.js"))!!
        addBreakpoint(JAVASCRIPT_BREAKPOINT, main, LINE_B)
        val roots = DeviceRequests(connection).roots().get(15, TimeUnit.SECONDS)
        val remote = DebugConfigs.joinRemotePath(roots.workingDir, name)
        val titles = CopyOnWriteArrayList<String>()
        AutoJs6DebugSession.testProgress = { titles += it.text }
        try {
            val tracked = startDebug(DebugSettings(name = name, path = dir.toString(), isProject = true), 90_000)
            val stopped = try {
                awaitSuspended(tracked, 120_000)
                true
            } catch (e: AssertionError) {
                false
            }
            val title = AutoJs6Bundle.message("debug.project.saving.progress", name, connection.deviceName)
            check("project: launch progress names the project and device", titles.toList() == listOf(title), titles.joinToString().ifEmpty { "no progress" })
            check("project: stops at line ${LINE_B + 1} of main.js", stopped && tracked.session.currentStackFrame?.sourcePosition?.line == LINE_B, position(tracked.session))
            if (stopped) tracked.session.resume()
            val ended = awaitEnd(tracked)
            check("project: session ends with the script", ended)
            if (!ended) stopAndAwait(tracked)
            val saving = AutoJs6Bundle.message("debug.project.saving", name, connection.deviceName)
            val lines = consoleText(tracked.session).split(saving).size - 1
            check("project: the saving line once in the console", lines == 1, "$lines time(s)")
        } finally {
            AutoJs6DebugSession.testProgress = null
            deviceShell("rm -rf '$remote'")
        }
    }

    /**
     * T310 (P9.2 item 10), unattended: the E2E alias of a debug build of 3-Probe Debugger makes the ADB-forwarded
     * computer (127.0.0.1 on the phone) an unpaired LAN computer, so the phone asks and nobody answers; after 90 s the
     * IDE explains the timeout once, without exception classes or the error code, and the session ends.
     */
    private fun pairingTimeout(connection: DeviceConnection) {
        val set = probeControl("ALIAS", " --es from 127.0.0.1 --es to $OTHER_ADDRESS")
        check("pairing timeout: E2E alias set (debug build of 3-Probe Debugger)", set.startsWith("ok"), set)
        if (!set.startsWith("ok")) return
        try {
            val file = script("e3-pairing.js", SCRIPT)
            val started = System.currentTimeMillis()
            val tracked = startDebug(DebugSettings(name = "e3-pairing.js", path = file.path), 90_000)
            val ended = awaitEnd(tracked, 150_000)
            val waited = (System.currentTimeMillis() - started) / 1000
            check("pairing timeout: the session ends", ended, "$waited s after Debug")
            if (!ended) stopAndAwait(tracked)
            val text = AutoJs6Bundle.message("debug.start.pairing.timeout", connection.deviceName, DebugMessages.PAIRING_CONFIRM_SECONDS)
            val console = consoleText(tracked.session)
            val times = console.split(text).size - 1
            check("pairing timeout: the console explains it once", times == 1, "$times time(s)")
            val unwanted = listOf("Exception", "pairing_refused", "jsonrpc").filter { console.contains(it) }
            check("pairing timeout: no exception class or error code in the console", unwanted.isEmpty(), unwanted.joinToString().ifEmpty { null })
            val shown = notifications.count { it.content == text }
            check("pairing timeout: one notification", shown == 1, "$shown notification(s)")
        } finally {
            val cleared = probeControl("ALIAS", " --ez clear true")
            check("pairing timeout: E2E alias cleared", cleared.startsWith("ok"), cleared)
        }
    }

    /**
     * A local TypeScript script launched as text (the "AutoJs6 Script" way, probe-ts-step): stops at the breakpoint, then
     * Step Over goes line by line with the variables of each line. Needs a host with c9a3a53fc (T305 / T306) and
     * TypeScript Engine 0.7.0 or later on the device; runs only with `AUTOJS6_E3_TS=1`.
     */
    private fun typeScriptStep() {
        if (System.getenv("AUTOJS6_E3_TS")?.trim() != "1") {
            skip("TypeScript step", "AUTOJS6_E3_TS=1 not set (needs a host with c9a3a53fc and TypeScript Engine 0.7.0 or later)")
            return
        }
        // TypeScript Engine on in Plugin Center (and out of the stopped state of a new install) for the stage, put back after.
        val enabled = helper("plugin-enable", TS_PKG, expect = Regex("^plugin-enable "))
        val previous = Regex(" previous=(\\w+)").find(enabled.orEmpty())?.groupValues?.get(1)
        check("TypeScript Engine switched on in Plugin Center", enabled?.contains("enabled=true") == true)
        helper("plugin-wake", TS_PKG, expect = Regex("^(plugin-wake|error)"))
        try {
            typeScriptSteps()
        } finally {
            val restored = previous?.let { helper("plugin-restore", TS_PKG, it, expect = Regex("^plugin-restore ")) }
            check("TypeScript Engine: Plugin Center choice put back", restored != null, "choice before: $previous")
        }
    }

    private fun typeScriptSteps() {
        val file = script("e3-step.ts", TS)
        addBreakpoint(JAVASCRIPT_BREAKPOINT, file, TS_LINE_B)
        val tracked = startDebug(DebugSettings(name = "e3-step.ts", path = file.path), 120_000)
        val stopped = try {
            awaitSuspended(tracked, 120_000)
            true
        } catch (e: AssertionError) {
            false
        }
        val session = tracked.session
        check("TypeScript: stops at line ${TS_LINE_B + 1} of the .ts file", stopped && session.currentStackFrame?.sourcePosition?.let { it.file == file && it.line == TS_LINE_B } == true, position(session))
        if (!stopped) {
            stopAndAwait(tracked)
            return
        }
        val seen = ArrayList<String>()
        for ((line0, expected) in TS_STEPS) {
            val before = tracked.paused.get()
            session.stepOver(false)
            val next = try {
                waitUntil("the next TypeScript line", 20_000) { tracked.paused.get() > before && session.isSuspended }
                true
            } catch (e: AssertionError) {
                false
            }
            val frame = session.currentStackFrame
            val line = frame?.sourcePosition?.line
            val values = if (next && frame != null) variables(frame) else emptyMap()
            seen += "${(line ?: -2) + 1}:" + expected.keys.joinToString(",") { "$it=${values[it]}" }
            val ok = next && frame?.sourcePosition?.file == file && line == line0 && expected.all { (name, value) -> values[name] == value }
            check("TypeScript: Step Over to line ${line0 + 1} with ${expected.entries.joinToString { "${it.key} = ${it.value}" }}", ok, seen.last())
            if (!ok) break
        }
        session.resume()
        val ended = awaitEnd(tracked)
        check("TypeScript: session ends with the script", ended && consoleText(session).contains("e3:ts d=6"), "ended=$ended")
        if (!ended) stopAndAwait(tracked)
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
        // Q235: with the JavaScript debugger the launch asks for no wait of its own.
        val wait = consoleText(tracked.session).lines().firstNotNullOfOrNull { WAIT.find(it)?.groupValues?.get(1) }
        check("Node.js ($name): the script waits the default 30 s", wait == "30", "within $wait s")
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

        /** About 20 s of a busy loop (the spike's Pause scenario). */
        val BUSY: String = "var end = Date.now() + 20000;\nvar n = 0;\nwhile (Date.now() < end) {\n  n++;\n}\nconsole.log('e3:busy done');\n"

        val CHILD: String = "var x = 5;\ndebugger;\nconsole.log('e3:child x=' + x);\n"

        /** A loop for [stepsAndContinues]: 0-based line [STEPS_LINE_X] is the first line of its body. */
        val STEPS: String = listOf(
            "var total = 0;",
            "for (var i = 0; i < 1000; i++) {",
            "  var x = i * 2;",
            "  total = total + x;",
            "  var y = total % 7;",
            "}",
            "console.log('e3:steps total=' + total);",
            "",
        ).joinToString("\n")
        const val STEPS_LINE_X = 2

        /** 18 rounds of Step Over, Step Over, Resume: 54 operations. */
        const val STEP_ROUNDS = 18

        /** How long a stop has to stay paused in the IDE (a late `continued` came within some 10 ms before the fix). */
        const val STEP_SETTLE_MILLIS = 300L

        /** A TypeScript script: the breakpoint on 0-based line [TS_LINE_B], then Step Over to the lines of [TS_STEPS]. */
        val TS: String = listOf(
            "let a: number = 1;",
            "let b: number = a + 1;",
            "let c: number = a + b;",
            "let d: number = c * 2;",
            "console.log('e3:ts d=' + d);",
            "",
        ).joinToString("\n")
        const val TS_LINE_B = 1
        const val TS_PKG = "io.github.supermonster003.autojs6.plugin.typescript"
        val TS_STEPS: List<Pair<Int, Map<String, String>>> = listOf(
            2 to mapOf("a" to "1", "b" to "2"),
            3 to mapOf("c" to "3"),
            4 to mapOf("d" to "6"),
        )
    }
}
