package io.github.supermonster003.autojs6.jetbrains.run

import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.filters.OpenFileHyperlinkInfo
import com.intellij.execution.runners.ExecutionEnvironmentBuilder
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import io.github.supermonster003.autojs6.devprotocol.adb.Adb
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionTarget
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.message.ByeReason
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6AdbService
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.withSettings
import io.github.supermonster003.autojs6.jetbrains.log.AutoJs6LogFilter
import io.github.supermonster003.autojs6.jetbrains.log.AutoJs6LogService
import io.github.supermonster003.autojs6.jetbrains.run.AutoJs6RunProcessHandler.Status
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CompletableFuture

/**
 * P3.1 - P3.5 on a real device (E3). Runs only when `AUTOJS6_E3_SERIAL` names the device; `AUTOJS6_E3_REPORT`
 * (optional) receives one PASS / FAIL line per check.
 *
 *     AUTOJS6_E3_SERIAL=<serial> AUTOJS6_E3_REPORT=<file> ./gradlew :plugin:test --tests "*RunE3Test*" --rerun --no-configuration-cache
 *
 * Without `--no-configuration-cache` a reused cache entry keeps the environment of the run that stored it, so a
 * changed `AUTOJS6_E3_REPORT` (or serial) is not seen by the test.
 *
 * AutoJs6 is switched to server mode by the helper script of `RealDeviceE3Test` (started through `RunIntentActivity`,
 * no taps) and connected over ADB. The checks: the actions (unsaved editor text, rerun, stop, stop all, save with and
 * without the relative path), a tight logging loop without loss, logs across a rotation and a night mode switch, run
 * configurations through the runner (hosts with `script.lifecycle`, P7.4: running, finished, stopped, failed, restart;
 * other hosts: "sent"), `file:line` links of device errors and the system line on disconnect. The device is left as
 * found: server mode and discovery, rotation, night mode; the saved files (names with a random tag) are deleted.
 * Device ids are not printed.
 */
class RunE3Test : RunTestCase() {

    private val serial: String? = System.getenv("AUTOJS6_E3_SERIAL")?.trim()?.takeIf { it.isNotEmpty() }
    private val results = ArrayList<String>()
    private val tag = "aj6e3" + UUID.randomUUID().toString().replace("-", "").take(8)
    private val logs: AutoJs6LogService get() = AutoJs6LogService.getInstance(project)

    private fun check(name: String, ok: Boolean, detail: String? = null) {
        results.add((if (ok) "PASS " else "FAIL ") + name + (detail?.let { " | $it" } ?: ""))
    }

    fun testRunOnRealDevice() {
        val serial = serial ?: return
        val adbService = AutoJs6AdbService.getInstance()
        val found = adbService.detect()
        check("adb detected", found != null, found?.let { "${it.source}, ${it.version}" })
        val device = E3Device(serial, adbService.adb)
        device.launchHost()
        Thread.sleep(2_000)
        val before = device.helper("state", expect = Regex("^state "))
        check("host helper script runs", before != null, before)
        if (before == null) return finish()
        val serverBefore = before.contains(" server=true")
        val normallyBefore = Regex(" normally=(\\w+)").find(before)?.groupValues?.get(1) ?: "true"
        val discoveryBefore = Regex(" discovery=(\\w+)").find(before)?.groupValues?.get(1) ?: "true"
        val display = device.display()
        try {
            if (serverBefore) device.helper("server-stop", "false", expect = Regex("^server-stop"))
            val started = device.helper("server-start", discoveryBefore, expect = Regex("^(server-start|error)"))
            check("server mode on", started?.contains("listening=true") == true, started)
            withDevices { devices, _ ->
                val connection = awaitAttached(devices.connect(ConnectionTarget.adb(serial)))
                check("ADB (server mode): attached", connection?.isAttached == true, connection?.let { describe(it) })
                if (connection == null) return@withDevices
                val lifecycle = connection.supportsScriptLifecycle
                check("script.lifecycle", true, if (lifecycle) "declared by the host (P7.4)" else "not declared (6.8.0 path)")
                actionChecks(device, connection)
                saveChecks(device)
                configurationChecks(connection, lifecycle)
                linkChecks(connection)

                connection.disconnect(ByeReason.USER)
                waitUntil("the ADB connection to close", 10_000) { devices.connections.isEmpty() }
                val channel = logs.channel(connection.deviceId)
                pollFor(10_000) { channel?.snapshot()?.lastOrNull()?.takeIf { it.system && !channel.connected } }
                val last = channel?.snapshot()?.lastOrNull()
                check("log tab: system line on disconnect, tab marked", last?.system == true && channel?.connected == false, last?.text)
                check("ADB: forward removed after the disconnect", device.forwards() == 0, "${device.forwards()} forward(s)")
            }
        } finally {
            device.restoreDisplay(display)
            device.helper("server-stop", normallyBefore, discoveryBefore, expect = Regex("^server-stop"))
            if (serverBefore) device.helper("server-start", discoveryBefore, expect = Regex("^(server-start|error)"))
            val after = device.helper("state", expect = Regex("^state "))
            check("device left as found (server mode, discovery)", after == before, after)
            check("device left as found (rotation, night mode)", device.display() == display, device.display().toString())
            device.removeSaved(tag)
            device.cleanup()
        }
        finish()
    }

    // P3.1 actions and P3.4 logs: one editor file whose unsaved text changes between the runs.
    private fun actionChecks(device: E3Device, connection: DeviceConnection) {
        val file = myFixture.addFileToProject("e3/$tag/main.js", "console.log('$tag disk 1');").virtualFile
        myFixture.openFileInEditor(file)

        setText(burst("a", BURST))
        val sent = System.currentTimeMillis()
        perform("AutoJs6.RunScript", file)
        val end = pollFor(60_000) { lines(connection).firstOrNull { it.contains("$tag a end") } }
        val a = numbers(connection, "a")
        check("run: the unsaved editor text runs, not the saved file", end != null && numbers(connection, "disk").isEmpty(),
            if (end != null) "${System.currentTimeMillis() - sent} ms until the last line" else "no end line")
        check("log: tight loop of $BURST lines arrives complete and in order", a == (1..BURST).toList(), "${a.size} lines, ${a.distinct().size} distinct")

        setText(loop("b"))
        perform("AutoJs6.RunScript", file)
        check("run: looping script logs", awaitCount(connection, "b", 10), "${numbers(connection, "b").size} lines")
        device.launchHost()
        Thread.sleep(1_500)
        val resumed = device.resumed()
        val beforeRotation = numbers(connection, "b").size
        device.shell("settings put system accelerometer_rotation 0; settings put system user_rotation 1")
        Thread.sleep(3_000)
        device.shell("settings put system user_rotation 0")
        Thread.sleep(3_000)
        val afterRotation = numbers(connection, "b")
        check("log: continues across a rotation (AutoJs6 in front)", afterRotation.size >= beforeRotation + 40 && afterRotation == (1..afterRotation.size).toList(),
            "$beforeRotation -> ${afterRotation.size} lines, no gap: ${afterRotation == (1..afterRotation.size).toList()}, resumed $resumed")
        val night = device.night()
        device.shell("cmd uimode night ${if (night == "yes") "no" else "yes"}")
        Thread.sleep(3_000)
        device.shell("cmd uimode night $night")
        Thread.sleep(3_000)
        val afterNight = numbers(connection, "b")
        check("log: continues across a night mode switch (AutoJs6 in front)", afterNight.size >= afterRotation.size + 40 && afterNight == (1..afterNight.size).toList(),
            "${afterRotation.size} -> ${afterNight.size} lines, no gap: ${afterNight == (1..afterNight.size).toList()}")

        setText(loop("c"))
        perform("AutoJs6.RerunScript", file)
        val rerun = awaitCount(connection, "c", 10)
        val bAtRerun = numbers(connection, "b").size
        Thread.sleep(1_500)
        check("rerun: the host stops the running instance and runs the new text", rerun && numbers(connection, "b").size == bAtRerun,
            "b stopped at $bAtRerun, c ${numbers(connection, "c").size} lines")

        perform("AutoJs6.StopScript", file)
        Thread.sleep(1_500)
        val cAtStop = numbers(connection, "c").size
        Thread.sleep(2_000)
        check("stop: the script of the editor stops", numbers(connection, "c").size == cAtStop, "c stopped at $cAtStop")

        setText(loop("d"))
        perform("AutoJs6.RunScript", file)
        val d = awaitCount(connection, "d", 10)
        perform("AutoJs6.StopAllScripts", null, contextMenu = false)
        Thread.sleep(1_500)
        val dAtStop = numbers(connection, "d").size
        Thread.sleep(2_000)
        check("stop all: every script stops", d && numbers(connection, "d").size == dAtStop, "d stopped at $dAtStop")
    }

    // P3.1 save: the relative path below the content root, and the plain name with keepRelativePath off.
    private fun saveChecks(device: E3Device) {
        val name = "save-$tag.js"
        val file = myFixture.addFileToProject("aj6-jb-e3-$tag/sub/$name", "console.log('$tag saved disk');").virtualFile
        myFixture.openFileInEditor(file)
        val text = "console.log('$tag saved editor');"
        setText(text)
        perform("AutoJs6.SaveToDevice", file)
        val notified = pollFor(10_000) { notifications.firstOrNull { it.content == AutoJs6Bundle.message("run.notify.saved", name, 1) } } != null
        val nested = pollFor(15_000) { device.find(name).firstOrNull { it.endsWith("/aj6-jb-e3-$tag/sub/$name") } }
        check("save: the file arrives with its relative path, notification shown", nested != null && notified,
            nested?.removePrefix("/storage/emulated/0/") ?: "not found, notified $notified")
        check("save: the editor text is saved", nested != null && device.catByName(name, nested = true).trim() == text)
        withSettings({ keepRelativePath = false }) {
            perform("AutoJs6.SaveToDevice", file)
            val flat = pollFor(15_000) { device.find(name).firstOrNull { !it.contains("/aj6-jb-e3-$tag/") } }
            check("save: keepRelativePath off saves the plain name in the working directory", flat != null,
                flat?.removePrefix("/storage/emulated/0/") ?: "not found")
        }
        device.removeSaved(tag)
        check("save: the saved files are deleted again", device.find(name).isEmpty())
    }

    // P3.2 / P3.3: run configurations through the runner, as Shift+F10 starts them.
    private fun configurationChecks(connection: DeviceConnection, lifecycle: Boolean) {
        val root = tempDir()
        val simple = Files.writeString(root.resolve("cfg-main.js"), "console.log('$tag cfg ' + 1);")
        val error = Files.writeString(root.resolve("cfg-error.js"), "console.log('$tag cfg-error 1');\nthrow new Error('$tag cfg boom');\n")
        val looping = Files.writeString(root.resolve("cfg-loop.js"), loop("e"))
        LocalFileSystem.getInstance().refreshAndFindFileByNioFile(root)!!.refresh(false, true)

        val first = execute(simple.toString())
        first.startNotify()
        val firstExit = awaitEnd(first)
        val target = first.targets.single()
        val logged = pollFor(15_000) { lines(connection).firstOrNull { it.contains("$tag cfg 1") } } != null
        if (lifecycle) {
            check("configuration: the session ends with the script (FINISHED, duration)", target.status == Status.FINISHED && firstExit == 0 && target.durationMs != null,
                "${target.status}, ${target.durationMs} ms, exit $firstExit, \"${AutoJs6RunStatusView.statusText(target)}\"")
        } else {
            check("configuration: the session ends once sent (SENT, exit 0)", target.status == Status.SENT && firstExit == 0,
                "${target.status}, exit $firstExit, \"${AutoJs6RunStatusView.statusText(target)}\"")
        }
        check("configuration: the script runs and logs", logged)

        val failing = execute(error.toString())
        failing.startNotify()
        val failingExit = awaitEnd(failing)
        failing.targets.single().let {
            if (lifecycle) {
                check("configuration: a script error ends the session with FAILED, exit 1", it.status == Status.FAILED && failingExit == 1 && it.detail?.contains("cfg boom") == true,
                    "${it.status}, exit $failingExit, \"${AutoJs6RunStatusView.statusText(it)}\"")
            } else {
                check("configuration: a failing script is still SENT on this host", it.status == Status.SENT && failingExit == 0, "${it.status}, exit $failingExit")
            }
        }
        val errorFile = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(error)!!
        linkCheck("link: an error of a configuration's script opens the local file", connection, "$tag cfg boom", errorFile, 1)

        if (!lifecycle) return
        for (round in listOf("stop", "restart")) {
            val handler = execute(looping.toString())
            handler.startNotify()
            val running = pollFor(20_000) { handler.targets.single().status.takeIf { it == Status.RUNNING } } != null
            awaitCount(connection, "e", numbers(connection, "e").size + 10)
            handler.destroyProcess()
            val exit = awaitEnd(handler)
            Thread.sleep(1_500)
            val atStop = numbers(connection, "e").size
            Thread.sleep(2_000)
            val status = handler.targets.single().status
            check("configuration ($round): RUNNING, Stop sends stop, STOPPED, the device stops", running && status == Status.STOPPED && exit == 0 && numbers(connection, "e").size == atStop,
                "running $running, $status, exit $exit, ${handler.targets.single().durationMs} ms")
        }
    }

    // P3.5: a script of the editor fails; its error and stack lines link to the local file.
    private fun linkChecks(connection: DeviceConnection) {
        val file = myFixture.addFileToProject(
            "e3/$tag/err.js",
            "console.log('$tag link 1');\nfunction boom() {\n    throw new Error('$tag link boom');\n}\nboom();\n",
        ).virtualFile
        perform("AutoJs6.RunScript", file)
        linkCheck("link: an error of an editor script opens the file at the line", connection, "$tag link boom", file, 2)
    }

    /** Waits for the log lines of [marker] and follows their links: one of them opens [file] at 0-based [line]. */
    private fun linkCheck(name: String, connection: DeviceConnection, marker: String, file: VirtualFile, line: Int) {
        pollFor(20_000) { lines(connection).firstOrNull { it.contains(marker) } }
        Thread.sleep(1_000)
        val all = lines(connection)
        val from = all.indexOfFirst { it.contains(marker) }
        if (from < 0) return check(name, false, "no log line with the error")
        val filter = AutoJs6LogFilter(project)
        val texts = all.drop(from).take(20).flatMap { it.lines() }
        val links = texts.flatMap { text ->
            filter.applyFilter(text, text.length)?.resultItems.orEmpty().mapNotNull { item ->
                (item.hyperlinkInfo as? OpenFileHyperlinkInfo)?.let { text.substring(item.highlightStartOffset, item.highlightEndOffset) to it }
            }
        }
        // A descriptor made from an offset has no line: take it from the document.
        fun target(info: OpenFileHyperlinkInfo): Pair<VirtualFile, Int>? {
            val descriptor = info.descriptor ?: return null
            val document = FileDocumentManager.getInstance().getDocument(descriptor.file)
            val at = if (descriptor.line >= 0) descriptor.line else document?.getLineNumber(descriptor.offset.coerceIn(0, document.textLength)) ?: -1
            return descriptor.file to at
        }
        val hit = links.firstOrNull { (_, info) -> target(info) == (file to line) }
        hit?.second?.navigate(project)
        val opened = hit != null && FileEditorManager.getInstance(project).selectedFiles.contains(file)
        check(name, hit != null && opened, "${links.size} link(s): " + links.joinToString { (text, info) -> "\"$text\" -> " + (target(info)?.let { "${it.first.name}:${it.second + 1}" } ?: "?") } + ", opened $opened")
    }

    private fun execute(path: String): AutoJs6RunProcessHandler {
        val configuration = (AutoJs6ScriptConfigurationType.getInstance().factory.createTemplateConfiguration(project) as AutoJs6RunConfiguration).apply { this.path = path }
        val executor = DefaultRunExecutor.getRunExecutorInstance()
        val environment = ExecutionEnvironmentBuilder.create(project, executor, configuration).build()
        val result = (configuration.getState(executor, environment) as AutoJs6RunState).execute(executor, environment.runner)
        (result.executionConsole as? AutoJs6RunStatusView)?.let { Disposer.register(testRootDisposable, it) }
        return result.processHandler as AutoJs6RunProcessHandler
    }

    private fun awaitEnd(handler: AutoJs6RunProcessHandler): Int? {
        pollFor(30_000) { handler.isProcessTerminated.takeIf { it } }
        return handler.exitCode
    }

    private fun setText(text: String) {
        WriteCommandAction.runWriteCommandAction(project) { myFixture.editor.document.setText(text) }
    }

    private fun perform(id: String, file: VirtualFile?, contextMenu: Boolean = true) {
        val action = ActionManager.getInstance().getAction(id)
        val context = SimpleDataContext.builder().add(CommonDataKeys.PROJECT, project).add(CommonDataKeys.VIRTUAL_FILE, file).build()
        val place = if (contextMenu) ActionPlaces.PROJECT_VIEW_POPUP else ActionPlaces.MAIN_TOOLBAR
        val e = AnActionEvent(null, context, place, action.templatePresentation.clone(), ActionManager.getInstance(), 0, contextMenu, !contextMenu)
        action.update(e)
        if (!e.presentation.isEnabled) check("action $id enabled", false)
        if (e.presentation.isEnabled) action.actionPerformed(e)
    }

    private fun lines(connection: DeviceConnection): List<String> =
        logs.channel(connection.deviceId)?.snapshot().orEmpty().filterNot { it.system }.map { it.text }

    /** Numbers of the lines `<tag> <label> <n>`, in the order they arrived. */
    private fun numbers(connection: DeviceConnection, label: String): List<Int> {
        val pattern = Regex("$tag $label (\\d+)")
        return lines(connection).mapNotNull { pattern.find(it)?.groupValues?.get(1)?.toInt() }
    }

    private fun awaitCount(connection: DeviceConnection, label: String, count: Int): Boolean =
        pollFor(20_000) { numbers(connection, label).size.takeIf { it >= count } } != null

    private fun burst(label: String, count: Int): String =
        "for (var i = 1; i <= $count; i++) console.log('$tag $label ' + i);\nconsole.log('$tag $label end');\n"

    private fun loop(label: String): String =
        "var n = 0;\nsetInterval(function () { console.log('$tag $label ' + (++n)); }, 50);\n"

    private fun describe(connection: DeviceConnection): String {
        val hello = connection.device
        return "${connection.deviceName}, AutoJs6 ${hello?.appVersion} (${hello?.appVersionCode}), protocol ${hello?.protocolVersion}"
    }

    private fun awaitAttached(future: CompletableFuture<DeviceConnection>): DeviceConnection? {
        pollFor(30_000) { future.isDone.takeIf { it } }
        return if (future.isDone && !future.isCompletedExceptionally) future.join() else null
    }

    /** Polls [value] with the EDT pumped until it is not null. */
    private fun <T> pollFor(timeoutMillis: Long, value: () -> T?): T? {
        var result: T? = null
        try {
            waitUntil("value", timeoutMillis) { value().also { result = it } != null }
        } catch (e: AssertionError) {
            return null
        }
        return result
    }

    private fun finish() {
        System.getenv("AUTOJS6_E3_REPORT")?.takeIf { it.isNotBlank() }?.let { File(it).writeText(results.joinToString("\n", postfix = "\n")) }
        val failed = results.filter { it.startsWith("FAIL") }
        assertTrue("E3 failures:\n" + failed.joinToString("\n"), failed.isEmpty())
    }

    /** The device: adb as the plugin runs it, the helper script of `RealDeviceE3Test`, files and display settings. */
    private class E3Device(val serial: String, private val adb: Adb) {
        private val helperSource = E3Device::class.java.getResource("/e3/aj6-jb-e3-helper.js")!!.readText()

        data class Display(val autoRotate: String, val rotation: String, val night: String)

        fun adb(vararg args: String): String = adb.exec("-s", serial, *args, timeoutMillis = 30_000).stdout

        fun shell(command: String): String = adb("shell", command)

        fun forwards(): Int = adb.exec("forward", "--list", timeoutMillis = 30_000).stdout.lines().count { it.startsWith("$serial ") && it.trim().endsWith("tcp:7347") }

        fun night(): String = Regex("Night mode: (\\w+)").find(shell("cmd uimode night"))?.groupValues?.get(1) ?: "no"

        fun display(): Display = Display(
            shell("settings get system accelerometer_rotation").trim(),
            shell("settings get system user_rotation").trim(),
            night(),
        )

        fun restoreDisplay(display: Display) {
            shell("settings put system user_rotation ${display.rotation}; settings put system accelerometer_rotation ${display.autoRotate}")
            if (night() != display.night) shell("cmd uimode night ${display.night}")
        }

        /** Starts the launcher activity of AutoJs6 (a debug host also declares the launcher of LeakCanary, which monkey may pick). */
        fun launchHost() {
            val component = shell("cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER $PKG")
                .lines().map { it.trim() }.firstOrNull { it.startsWith("$PKG/") && !it.contains("leakcanary") }
            if (component != null) shell("am start -n $component") else shell("monkey -p $PKG -c android.intent.category.LAUNCHER 1")
        }

        /** The resumed activity (package and class only). */
        fun resumed(): String = shell("dumpsys activity activities | grep -m1 mResumedActivity").substringAfter("ActivityRecord{").substringBefore("}")
            .split(' ').firstOrNull { it.contains('/') } ?: "?"

        /** Paths of the files named [name] below the shared storage (the working directory is there). */
        fun find(name: String): List<String> =
            shell("find /storage/emulated/0/ -maxdepth 5 -type f -name '$name' 2>/dev/null").lines().map { it.trim() }.filter { it.isNotEmpty() }

        fun catByName(name: String, nested: Boolean): String {
            val where = if (nested) "-path '*/sub/$name'" else "-name '$name'"
            return shell("find /storage/emulated/0/ -maxdepth 5 -type f $where -exec cat {} \\; 2>/dev/null")
        }

        /** Deletes what the save checks left: the directory `aj6-jb-e3-<tag>` and the files `save-<tag>.js`. */
        fun removeSaved(tag: String) {
            shell("find /storage/emulated/0/ -maxdepth 4 -type d -name 'aj6-jb-e3-$tag' -exec rm -rf {} + 2>/dev/null; find /storage/emulated/0/ -maxdepth 5 -type f -name 'save-$tag.js' -exec rm -f {} + 2>/dev/null")
        }

        /** Runs the helper and returns its first marker line that matches [expect] (`null` after 25 s). */
        fun helper(mode: String, arg: String = "", arg2: String = "", expect: Regex): String? {
            val script = helperSource.replace("%MODE%", mode).replace("%ARG%", arg).replace("%ARG2%", arg2).replace("%MARKER%", MARKER)
            val local = FileUtil.createTempFile("aj6-jb-e3", ".js")
            try {
                local.writeText(script)
                adb("push", local.path, TMP_PATH)
            } finally {
                local.delete()
            }
            shell("chmod 644 $TMP_PATH && run-as $PKG sh -c 'mkdir -p files && cp $TMP_PATH files/$NAME'; rm -f $TMP_PATH")
            adb("logcat", "-c")
            shell("am start -n $RUN_INTENT -e path /data/user/0/$PKG/files/$NAME")
            val deadline = System.currentTimeMillis() + 25_000
            while (System.currentTimeMillis() < deadline) {
                markerLines().firstOrNull { expect.containsMatchIn(it) }?.let { return it }
                Thread.sleep(400)
            }
            return null
        }

        private fun markerLines(): List<String> = adb("logcat", "-d", "-v", "brief").lines()
            .filter { "$MARKER " in it }
            .map { it.substringAfter("$MARKER ").trim().removeSuffix("\"}}") }

        fun cleanup() {
            shell("run-as $PKG rm -f files/$NAME; rm -f $TMP_PATH")
        }

        companion object {
            const val PKG = "org.autojs.autojs6"
            const val RUN_INTENT = "$PKG/org.autojs.autojs.external.open.RunIntentActivity"
            const val NAME = "aj6-jb-e3-helper.js"
            const val TMP_PATH = "/data/local/tmp/$NAME"
            const val MARKER = "AJ6JBE3"
        }
    }

    companion object {
        private const val BURST = 2_000
    }
}
