package io.github.supermonster003.autojs6.jetbrains.debug.lsp4ij

import com.intellij.xdebugger.XDebuggerManager
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import io.github.supermonster003.autojs6.jetbrains.debug.AutoJs6DebugService
import io.github.supermonster003.autojs6.jetbrains.debug.DebugSettings

/**
 * 3-Probe N1 on a real device (E3, task `test`): a newly installed 3-Probe Debugger is in the Android stopped state and
 * its debug service does not start. "Debug on AutoJs6" says so with the hint to open the plugin center of AutoJs6 and
 * turn 3-Probe Debugger on there; done like that (the plugin center opened from AutoJs6, the switch turned on), the
 * next try debugs. Unlike [DebugRealDeviceE3Test], 3-Probe Debugger is not woken by the test. See [DebugRealDeviceE3Base]
 * for the device setup; run it with no 3-Probe Debugger installed (or one that may be force-stopped).
 *
 *     AUTOJS6_E3_SERIAL=<serial> AUTOJS6_E3_REPORT=<file> ./gradlew :plugin:test --tests "*DebugStoppedProbeRealDeviceE3Test*" --rerun --no-configuration-cache
 */
class DebugStoppedProbeRealDeviceE3Test : DebugRealDeviceE3Base() {

    fun testAStoppedDebuggerAsksToBeOpenedOnce() = onDevice(activate = false) { connection ->
        val deviceName = connection.deviceName
        // A new install: still stopped, and switched off in Plugin Center (stopped is reported first either way).
        helper("plugin-restore", PROBE_PKG, "none", expect = Regex("^plugin-restore "))
        check("3-Probe Debugger in the stopped state", probeStopped())
        val hint = AutoJs6Bundle.message("debug.problem.first.open")
        val file = script("e3-stopped.js", SCRIPT)

        stage("stopped: the hint") {
            val before = notifications.size
            AutoJs6DebugService.getInstance(project).start(DebugSettings(name = "e3-stopped.js", path = file.path))
            waitUntil("a notification of the debug start", 60_000) { notifications.size > before }
            val text = notifications.drop(before).joinToString(" | ") { it.content }
            val expected = AutoJs6Bundle.message("debug.problem.activation.required", deviceName) + " " + hint
            check("stopped: the notification asks to open 3-Probe Debugger once", text.contains(hint), text.substringBefore(hint).take(200))
            check("stopped: reported as activation_required", text.contains(expected))
            check("stopped: no debug session", XDebuggerManager.getInstance(project).debugSessions.isEmpty())
            check("stopped: still in the stopped state (not woken)", probeStopped())
        }

        stage("after the hint: debugging works") {
            val opened = helper("plugin-center", expect = Regex("^(plugin-center|error)"))
            check("plugin center of AutoJs6 opened", opened == "plugin-center started", opened)
            waitUntil("3-Probe Debugger out of the stopped state", 20_000) { !probeStopped() }
            val enabled = helper("plugin-enable", PROBE_PKG, expect = Regex("^plugin-enable "))
            check("3-Probe Debugger switched on in Plugin Center", enabled?.contains("enabled=true") == true)
            val tracked = startDebug(DebugSettings(name = "e3-stopped.js", path = file.path), 90_000)
            val ended = awaitEnd(tracked, 90_000)
            check("after the hint: the session runs the script to the end", ended)
            val console = consoleText(tracked.session)
            check("after the hint: console output of the script", console.contains("probe:n1 done"), "${console.lines().count { it.contains("probe:") }} probe line(s)")
        }
    }

    companion object {
        private val SCRIPT = """
            let a = 20;
            console.log('probe:n1 a=' + a);
            console.log('probe:n1 done');
        """.trimIndent() + "\n"
    }
}
