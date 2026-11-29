package io.github.supermonster003.autojs6.jetbrains.debug.lsp4ij

import com.intellij.execution.impl.ConsoleViewImpl
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.util.io.FileUtil
import com.intellij.xdebugger.XDebugSession
import com.intellij.xdebugger.XDebuggerManager
import com.intellij.xdebugger.breakpoints.SuspendPolicy
import com.intellij.xdebugger.breakpoints.XBreakpointProperties
import com.intellij.xdebugger.breakpoints.XLineBreakpoint
import com.intellij.xdebugger.impl.breakpoints.XExpressionImpl
import io.github.supermonster003.autojs6.devprotocol.adb.Adb
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionTarget
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.message.ByeReason
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6AdbService
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import io.github.supermonster003.autojs6.jetbrains.debug.DebugTestCase
import io.github.supermonster003.autojs6.jetbrains.project.ProjectRealDeviceE3Test.E3Device
import java.io.File
import java.util.UUID
import java.util.concurrent.CompletableFuture

/**
 * Debug sessions on a real device (3-Probe P9.2 item 3, E3): AutoJs6 with the debugging service, 3-Probe Debugger
 * (installed for the run from `AUTOJS6_E3_PROBE_APK`, or the newest debug APK of the sibling 3-Probe repository, when it
 * is not installed), connected over ADB in server mode, sessions started like the Debug button. Runs only when
 * `AUTOJS6_E3_SERIAL` names the device; `AUTOJS6_E3_REPORT` (optional) receives one PASS / FAIL line per check.
 *
 * Plugin Center's choice for 3-Probe Debugger, the debugging service switch, server mode and discovery are put back
 * afterwards, the pushed files are deleted and a 3-Probe Debugger installed by the run is uninstalled again. Phone
 * dialogs are not touched: a run that needs one (an authorization) fails with the state in the report. No ids, tokens
 * or pairing keys are printed.
 */
abstract class DebugRealDeviceE3Base : DebugTestCase() {

    protected val serial: String? = System.getenv("AUTOJS6_E3_SERIAL")?.trim()?.takeIf { it.isNotEmpty() }
    private val results = ArrayList<String>()

    /** A random tag for the names of the files the run pushes. */
    protected val tag = "aj6jbdbg" + UUID.randomUUID().toString().replace("-", "").take(8)
    private lateinit var device: E3Device
    private lateinit var adb: Adb

    protected fun check(name: String, ok: Boolean, detail: String? = null) {
        results.add((if (ok) "PASS " else "FAIL ") + name + (detail?.let { " | $it" } ?: ""))
    }

    /** A stage that did not run, with the reason (not a failure). */
    protected fun skip(name: String, reason: String) {
        results.add("SKIP $name | $reason")
    }

    /** A shell command on the device. */
    protected fun deviceShell(command: String): String = device.shell(command)

    /**
     * A broadcast to the E2E control receiver of a debug build of 3-Probe Debugger (`e2e.ALIAS` and so on, T144); returns
     * its result data. The receiver needs the DUMP permission of adb shell.
     */
    protected fun probeControl(action: String, extras: String = ""): String {
        val output = device.shell("am broadcast -n $PROBE_PKG/.debugsupport.E2eControlReceiver -a $PROBE_PKG.e2e.$action$extras")
        return Regex("data=\"([^\"]*)\"").find(output)?.groupValues?.get(1) ?: output.trim().takeLast(80)
    }

    /** Runs [block]; a timeout or other failure in it becomes a FAIL line named [name] instead of ending the run. */
    protected fun stage(name: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            check(name, false, (e.message ?: e.javaClass.simpleName).lineSequence().first().take(300))
        }
    }

    /**
     * Runs [checks] with 3-Probe Debugger switched on and AutoJs6 connected over ADB, then puts the device back. With
     * [activate] false, 3-Probe Debugger is left in (or put into) the Android stopped state of a new install (3-Probe N1).
     */
    protected fun onDevice(activate: Boolean = true, checks: (DeviceConnection) -> Unit) {
        val serial = serial ?: return
        val adbService = AutoJs6AdbService.getInstance()
        val found = adbService.detect()
        check("adb detected", found != null, found?.let { "${it.source}, ${it.version}" })
        adb = adbService.adb
        device = E3Device(serial, adb)
        val installedBefore = probeInstalled()
        if (!installedBefore) {
            val apk = probeApk()
            if (apk == null) {
                check("3-Probe Debugger APK", false, "not installed and no APK: set AUTOJS6_E3_PROBE_APK")
                return finish()
            }
            adb.exec("-s", serial, "install", "-r", "-d", apk.path, timeoutMillis = 600_000)
            check("3-Probe Debugger installed for the run", probeInstalled(), apk.name)
            if (!probeInstalled()) return finish()
        }
        device.launchHost()
        Thread.sleep(3_000)
        val before = device.helper("state", expect = Regex("^state "))
        check("host helper script runs", before != null, before)
        if (before == null) {
            if (!installedBefore) uninstallProbe()
            return finish()
        }
        // A new install (or a force-stopped package) is in the stopped state, which AutoJs6 reports as
        // "activation_required" and does not start; the wake activity of the plugin brings it out, like opening it once.
        val activated = if (activate) activateProbe() else true
        if (activate) check("3-Probe Debugger activated (not in the stopped state)", activated)
        if (!activate && !probeStopped()) device.shell("am force-stop $PROBE_PKG")
        if (!activated) {
            if (!installedBefore) uninstallProbe()
            return finish()
        }
        val serverBefore = before.contains(" server=true")
        val normallyBefore = Regex(" normally=(\\w+)").find(before)?.groupValues?.get(1) ?: "true"
        val discoveryBefore = Regex(" discovery=(\\w+)").find(before)?.groupValues?.get(1) ?: "true"
        val debugBefore = device.helper("debug-state", expect = Regex("^debug-state "))
        val scriptsBefore = device.helper("scripts", expect = Regex("^scripts "))
        val enabled = device.helper("plugin-enable", PROBE_PKG, expect = Regex("^plugin-enable "))
        val choiceBefore = Regex(" previous=(\\w+)").find(enabled.orEmpty())?.groupValues?.get(1)
        check("3-Probe Debugger switched on in Plugin Center", enabled?.contains("enabled=true") == true, "debugging service before: ${debugBefore?.substringAfter(' ')}")
        try {
            if (serverBefore) device.helper("server-stop", "false", expect = Regex("^server-stop"))
            val started = device.helper("server-start", discoveryBefore, expect = Regex("^(server-start|error)"))
            check("server mode on", started?.contains("listening=true") == true, started)
            withDevices { devices, _ ->
                val connection = awaitAttached(devices.connect(ConnectionTarget.adb(serial)))
                check("ADB (server mode): attached", connection?.isAttached == true, connection?.let { "AutoJs6 ${it.device?.appVersion} (${it.device?.appVersionCode})" })
                if (connection == null) return@withDevices
                stage("checks ran to the end") { checks(connection) }
                stopAllSessions()
                connection.disconnect(ByeReason.USER)
                waitUntil("the ADB connection to close", 10_000) { devices.connections.isEmpty() }
            }
        } finally {
            if (scriptsBefore?.endsWith(" others=0") == true) device.helper("stop-others", expect = Regex("^stop-others "))
            val stopped = if (debugBefore?.endsWith(" RUNNING") != true) device.helper("debug-stop", expect = Regex("^debug-stop ")) else null
            val restored = choiceBefore?.let { device.helper("plugin-restore", PROBE_PKG, it, expect = Regex("^plugin-restore ")) }
            check("Plugin Center choice put back", restored != null, "choice before: $choiceBefore")
            device.helper("server-stop", normallyBefore, discoveryBefore, expect = Regex("^server-stop"))
            if (serverBefore) device.helper("server-start", discoveryBefore, expect = Regex("^(server-start|error)"))
            val after = device.helper("state", expect = Regex("^state "))
            check("device left as found (server mode, discovery)", after == before, after)
            if (stopped != null) check("debugging service switched off again", stopped.endsWith(" STOPPED"), stopped)
            device.shell("rm -rf $PUSH_ROOT/$tag")
            device.cleanup()
            if (!installedBefore) {
                uninstallProbe()
                check("3-Probe Debugger uninstalled again", !probeInstalled())
            }
            check("ADB: no forward to the debugging port left", dapForwards() == 0, "${dapForwards()} forward(s)")
            check("ADB: no forward to the Node Inspector relay left", forwards(NODE_RELAY_PORT) == 0, "${forwards(NODE_RELAY_PORT)} forward(s)")
        }
        finish()
    }

    /** ADB forwards of the device to the debugging port of 3-Probe Debugger (T301: one per session, none after it). */
    protected fun dapForwards(): Int = forwards(DAP_PORT)

    /** ADB forwards of the device to [remotePort] (the Node Inspector relay of a Node.js launch, 3-Probe P9.3). */
    protected fun forwards(remotePort: Int): Int = adb.exec("forward", "--list", timeoutMillis = 30_000).stdout.lines()
        .count { it.startsWith("${device.serial} ") && it.trim().endsWith("tcp:$remotePort") }

    /** Pushes [text] to the device as [name] below a directory of the run and returns its device path. */
    protected fun push(name: String, text: String): String {
        val dir = "$PUSH_ROOT/$tag"
        val local = FileUtil.createTempFile("aj6-jb-e3", ".js")
        try {
            local.writeText(text)
            device.shell("mkdir -p $dir")
            device.adb("push", local.path, "$dir/$name")
        } finally {
            local.delete()
        }
        return "$dir/$name"
    }

    protected fun condition(breakpoint: XLineBreakpoint<*>, expression: String) {
        WriteAction.runAndWait<RuntimeException> { breakpoint.conditionExpression = XExpressionImpl.fromText(expression) }
    }

    /** A log point: no suspend, [expression] logged (the spike's IntelliJ log breakpoint). */
    protected fun logPoint(breakpoint: XLineBreakpoint<*>, expression: String) {
        WriteAction.runAndWait<RuntimeException> {
            breakpoint.suspendPolicy = SuspendPolicy.NONE
            breakpoint.logExpressionObject = XExpressionImpl.fromText(expression)
        }
    }

    /** The hit condition of a DAP line breakpoint (LSP4IJ 0.30.0, `DAPBreakpointProperties.setHitCondition`). */
    protected fun hitCondition(breakpoint: XLineBreakpoint<XBreakpointProperties<*>>, condition: String) {
        val properties = breakpoint.properties
        properties.javaClass.getMethod("setHitCondition", String::class.java).invoke(properties, condition)
    }

    /** Waits until [tracked] ends by itself (the script ended); `false` after [timeoutMillis]. */
    protected fun awaitEnd(tracked: Tracked, timeoutMillis: Long = 60_000): Boolean = try {
        waitUntil("the session to end", timeoutMillis) { tracked.stopped.get() || tracked.session.isStopped }
        true
    } catch (e: AssertionError) {
        false
    }

    /** Waits until [tracked] stops at the 0-based [line0]; `false` after [timeoutMillis]. */
    protected fun awaitLine(tracked: Tracked, line0: Int, timeoutMillis: Long = 30_000): Boolean = try {
        waitUntil("the session to stop at line ${line0 + 1}", timeoutMillis) {
            tracked.session.isSuspended && tracked.session.currentStackFrame?.sourcePosition?.line == line0
        }
        true
    } catch (e: AssertionError) {
        false
    }

    /** The text of the debug console of [session] (DAP `output` events), after the pending text was flushed. */
    protected fun consoleText(session: XDebugSession): String {
        pause(1_000)
        return when (val console = session.consoleView) {
            is ConsoleViewImpl -> {
                console.flushDeferredText()
                console.text
            }
            else -> "<console ${console?.javaClass?.name}>"
        }
    }

    protected fun position(session: XDebugSession): String =
        session.currentStackFrame?.sourcePosition?.let { "${it.file.name}:${it.line + 1}" } ?: "no position"

    private fun stopAllSessions() {
        val manager = XDebuggerManager.getInstance(project)
        manager.debugSessions.filter { !it.isStopped }.forEach { it.stop() }
        try {
            waitUntil("the debug sessions to stop", 20_000) { manager.debugSessions.isEmpty() }
        } catch (e: AssertionError) {
            check("all debug sessions stopped", false, "${manager.debugSessions.size} left")
        }
    }

    private fun probeInstalled(): Boolean = device.shell("pm list packages $PROBE_PKG").lines().any { it.trim() == "package:$PROBE_PKG" }

    protected fun probeStopped(): Boolean = device.shell("dumpsys package $PROBE_PKG").lines().any { it.contains(" stopped=true") }

    /**
     * Starts the wake activity of 3-Probe Debugger from AutoJs6 (it needs the plugin permission, which adb shell does not
     * have; the activity finishes at once) and waits until the package is not stopped.
     */
    /** Runs the device helper script in AutoJs6 (see [E3Device.helper]). */
    protected fun helper(mode: String, arg: String = "", arg2: String = "", expect: Regex): String? = device.helper(mode, arg, arg2, expect)

    private fun activateProbe(): Boolean {
        if (!probeStopped()) return true
        device.helper("plugin-wake", PROBE_PKG, expect = Regex("^(plugin-wake|error)"))
        return try {
            waitUntil("3-Probe Debugger out of the stopped state", 20_000) { !probeStopped() }
            true
        } catch (e: AssertionError) {
            false
        }
    }

    private fun uninstallProbe() {
        adb.exec("-s", device.serial, "uninstall", PROBE_PKG, timeoutMillis = 120_000)
    }

    private fun probeApk(): File? {
        System.getenv("AUTOJS6_E3_PROBE_APK")?.trim()?.takeIf { it.isNotEmpty() }?.let { return File(it).takeIf { file -> file.isFile } }
        // The plugin module runs its tests in its own directory; 3-Probe is a sibling of the repository.
        val dir = File("../../AutoJs6-Plugin-Three-Probe-Debugger/app/build/outputs/apk/debug")
        return dir.listFiles { file -> file.name.endsWith(".apk") }?.maxByOrNull { it.lastModified() }
    }

    private fun awaitAttached(future: CompletableFuture<DeviceConnection>): DeviceConnection? {
        try {
            waitUntil("the ADB connection", 30_000) { future.isDone }
        } catch (e: AssertionError) {
            return null
        }
        return if (!future.isCompletedExceptionally) future.join() else null
    }

    private fun finish() {
        System.getenv("AUTOJS6_E3_REPORT")?.takeIf { it.isNotBlank() }?.let { File(it).writeText(results.joinToString("\n", postfix = "\n")) }
        val failed = results.filter { it.startsWith("FAIL") }
        assertTrue("E3 failures:\n" + failed.joinToString("\n"), failed.isEmpty())
    }

    companion object {
        const val PROBE_PKG = "io.github.supermonster003.autojs6.plugin.three.probe.debugger"
        const val DAP_PORT = 8347
        const val NODE_RELAY_PORT = 8348
        const val PUSH_ROOT = "/sdcard/Download"

        /** The address 3-Probe's E2E alias gives the ADB-forwarded computer (TEST-NET-2, like `check_p35_pairing.py`). */
        const val OTHER_ADDRESS = "198.51.100.7"

        /** A Node.js script; 0-based line [NODE_LINE_C] is `var c = a + b;`. */
        val NODE: String = "var a = 1;\nvar b = 2;\nvar c = a + b;\nconsole.log('e3:node c=' + c);\n"
        const val NODE_LINE_C = 2

        /** The line of 3-Probe Debugger on the console that names the wait of a Node.js launch (`DapTexts.nodeWaiting`). */
        val WAIT = Regex("waits for a CDP debugger.* within (\\d+) s")

        /** 0-based lines of [SCRIPT]: the line after `b = b + a;` (a = 20, b = 42) and the body of the loop. */
        const val LINE_B = 3
        const val LINE_LOOP = 6
    }
}
