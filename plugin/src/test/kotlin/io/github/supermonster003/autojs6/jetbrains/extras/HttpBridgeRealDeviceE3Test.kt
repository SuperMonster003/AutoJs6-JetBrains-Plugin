package io.github.supermonster003.autojs6.jetbrains.extras

import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.notification.Notification
import com.intellij.notification.Notifications
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.testFramework.PlatformTestUtil
import io.github.supermonster003.autojs6.devprotocol.adb.Adb
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionTarget
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.message.ByeReason
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6AdbService
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import io.github.supermonster003.autojs6.jetbrains.extras.http.AutoJs6HttpBridge
import io.github.supermonster003.autojs6.jetbrains.log.AutoJs6LogService
import io.github.supermonster003.autojs6.jetbrains.run.RunTestCase
import java.io.File
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * P6.1 on a real device (E3): commands sent with the real `curl` to the HTTP command bridge reach the device. Runs only
 * when `AUTOJS6_E3_SERIAL` names the device; `AUTOJS6_E3_REPORT` (optional) receives one PASS / FAIL line per check.
 *
 *     AUTOJS6_E3_SERIAL=<serial> AUTOJS6_E3_REPORT=<file> ./gradlew :plugin:test --tests "*HttpBridgeRealDeviceE3Test*" --rerun --no-configuration-cache
 *
 * AutoJs6 is switched to server mode by the helper script of `RealDeviceE3Test` (started through `RunIntentActivity`, no
 * taps) and connected over ADB. A bridge with the real dispatch listens on a free local port. The checks: `run` (the
 * answer, then the script's log line), `run` of a looping script and `stopAll`, `rerun`, `save` (the file arrives in the
 * working directory), `runProject` of a project folder, errors for an unknown command and a missing path. Local files
 * and the files saved on the device are named `jb-p6-e3-<tag>...` and deleted; the device is left as found (server
 * mode, discovery, forward). Device ids are not printed.
 */
class HttpBridgeRealDeviceE3Test : RunTestCase() {

    private val serial: String? = System.getenv("AUTOJS6_E3_SERIAL")?.trim()?.takeIf { it.isNotEmpty() }
    private val results = ArrayList<String>()
    private val tag = "jb-p6-e3-" + UUID.randomUUID().toString().replace("-", "").take(8)
    private val logs: AutoJs6LogService get() = AutoJs6LogService.getInstance(project)
    private val appNotifications: MutableList<Notification> = CopyOnWriteArrayList()

    private fun check(name: String, ok: Boolean, detail: String? = null) {
        // A failed check also names the last notification (a rejected command, a file that was not sent, ...).
        val note = if (ok) null else (notifications + appNotifications).lastOrNull()?.content?.take(120)
        results.add((if (ok) "PASS " else "FAIL ") + name + (detail?.let { " | $it" } ?: "") + (note?.let { " | last notification: $it" } ?: ""))
    }

    fun testHttpBridgeOnRealDevice() {
        val serial = serial ?: return
        // The headless data manager of tests ignores the data of the bridge's context component; the IDE's own one reads it.
        HeadlessDataManager.fallbackToProductionDataManager(testRootDisposable)
        ApplicationManager.getApplication().messageBus.connect(testRootDisposable).subscribe(Notifications.TOPIC, object : Notifications {
            override fun notify(notification: Notification) {
                appNotifications += notification
            }
        })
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
        try {
            if (serverBefore) device.helper("server-stop", "false", expect = Regex("^server-stop"))
            val started = device.helper("server-start", discoveryBefore, expect = Regex("^(server-start|error)"))
            check("server mode on", started?.contains("listening=true") == true, started)
            withDevices { devices, _ ->
                val connection = awaitAttached(devices.connect(ConnectionTarget.adb(serial)))
                check("ADB (server mode): attached", connection?.isAttached == true, connection?.let { describe(it) })
                if (connection == null) return@withDevices
                val bridge = AutoJs6HttpBridge().also { Disposer.register(testRootDisposable, it) }
                val address = bridge.start("127.0.0.1", 0)
                check("bridge listens (real dispatch)", address != null, address?.let { "127.0.0.1:<free port>" })
                if (address == null) return@withDevices
                bridgeChecks(device, connection, address.port)
                bridge.stop()

                connection.disconnect(ByeReason.USER)
                waitUntil("the ADB connection to close", 10_000) { devices.connections.isEmpty() }
                // The forward goes asynchronously after the connection has closed (a moment later on a slow device).
                val forwardGone = pollFor(10_000) { device.forwards().takeIf { it == 0 } }
                check("ADB: forward removed after the disconnect", forwardGone == 0, "${device.forwards()} forward(s)")
            }
        } finally {
            device.helper("server-stop", normallyBefore, discoveryBefore, expect = Regex("^server-stop"))
            if (serverBefore) device.helper("server-start", discoveryBefore, expect = Regex("^(server-start|error)"))
            val after = device.helper("state", expect = Regex("^state "))
            check("device left as found (server mode, discovery)", after == before, after)
            device.removeSaved(tag)
            device.cleanup()
            check("device: no $tag files, project cache or helper left", device.find("$tag*").isEmpty() && device.projectCaches(tag).isEmpty() && !device.helperLeft(),
                "${device.find("$tag*").size} file(s), ${device.projectCaches(tag).size} project cache(s), helper left ${device.helperLeft()}")
        }
        finish()
    }

    private fun bridgeChecks(device: E3Device, connection: DeviceConnection, port: Int) {
        val root = tempDir()
        val once = write(root.resolve("$tag-once.js"), "console.log('$tag once ' + 1);\n")
        val looping = write(root.resolve("$tag-loop.js"), loop("loop"))
        val again = write(root.resolve("$tag-again.js"), loop("again"))
        val saved = write(root.resolve("$tag-save.js"), "console.log('$tag saved');\n")
        val projectDir = root.resolve("$tag-project").also { Files.createDirectories(it) }
        write(projectDir.resolve("project.json"), """{"name": "$tag", "main": "main.js"}""")
        write(projectDir.resolve("main.js"), "console.log('$tag project ' + 1);\n")
        LocalFileSystem.getInstance().refreshAndFindFileByNioFile(root)!!.refresh(false, true)

        // run: the answer comes first, like the extension's, then the script runs on the device.
        val sent = System.currentTimeMillis()
        val answer = curl(port, "run", once)
        check("curl run: answer", answer == "command: run --> $once", answer)
        val logged = pollFor(20_000) { lines(connection).firstOrNull { it.contains("$tag once 1") } }
        check("curl run: the script runs and logs", logged != null, if (logged != null) "${System.currentTimeMillis() - sent} ms until the log line" else "no log line")

        // run of a looping script, then stopAll.
        curl(port, "run", looping)
        val loopRuns = awaitCount(connection, "loop", 10)
        check("curl run: looping script logs", loopRuns, "${numbers(connection, "loop").size} lines")
        val stopAll = curl(port, "stopAll", null)
        val atStop = settled(connection, "loop")
        check("curl stopAll: every script stops", stopAll == "command: stopAll" && loopRuns && atStop != null, stoppedDetail("loop", atStop))

        // rerun runs the file again (the host stops a running instance first), stop stops it.
        curl(port, "rerun", again)
        val rerun = awaitCount(connection, "again", 10)
        val stop = curl(port, "stop", again)
        val againAtStop = settled(connection, "again")
        check("curl rerun / stop: the file runs, then stops", rerun && stop == "command: stop --> $again" && againAtStop != null, stoppedDetail("again", againAtStop))

        // save: a file outside the project lands with its plain name in the working directory.
        curl(port, "save", saved)
        val name = saved.fileName.toString()
        val onDevice = pollFor(15_000) { device.find(name).firstOrNull() }
        check("curl save: the file arrives on the device", onDevice != null && device.cat(onDevice).trim() == "console.log('$tag saved');",
            onDevice?.removePrefix("/storage/emulated/0/") ?: "not found")

        // runProject: the project folder runs with its main file.
        curl(port, "runProject", projectDir)
        val projectRan = pollFor(30_000) { lines(connection).firstOrNull { it.contains("$tag project 1") } }
        val projectProblem = (notifications + appNotifications).lastOrNull { it.content.contains(tag) || it.content.contains("runProject") }?.content
        check("curl runProject: the project runs and logs", projectRan != null, projectProblem ?: if (projectRan != null) null else "no log line")

        // Errors: an unknown command, a missing file.
        val missing = root.resolve("$tag-missing.js")
        curl(port, "jbP6E3Unknown", null)
        curl(port, "run", missing)
        val unknown = AutoJs6Bundle.message("extras.http.unknown", "jbP6E3Unknown")
        val notFound = AutoJs6Bundle.message("extras.http.not.found", "run", missing.toString())
        val errors = pollFor(10_000) { appNotifications.map { it.content }.takeIf { unknown in it && notFound in it } }
        check("curl: unknown command and missing file are reported", errors != null, appNotifications.joinToString(" / ") { it.content.take(60) })
    }

    private fun write(path: Path, text: String): Path = Files.writeString(path, text)

    /** `curl` of the system, without proxy; returns the answer's body. */
    private fun curl(port: Int, cmd: String, path: Path?): String {
        val query = "cmd=" + URLEncoder.encode(cmd, Charsets.UTF_8) + (path?.let { "&path=" + URLEncoder.encode(it.toString(), Charsets.UTF_8) } ?: "")
        val process = ProcessBuilder(if (SystemInfo.isWindows) "curl.exe" else "curl", "-s", "--noproxy", "*", "--max-time", "10", "http://127.0.0.1:$port/exec?$query")
            .redirectErrorStream(true).start()
        val output = process.inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
        process.waitFor(15, TimeUnit.SECONDS)
        return output.trim()
    }

    private fun lines(connection: DeviceConnection): List<String> =
        logs.channel(connection.deviceId)?.snapshot().orEmpty().filterNot { it.system }.map { it.text }

    /** Numbers of the lines `<tag> <label> <n>`, in the order they arrived. */
    private fun numbers(connection: DeviceConnection, label: String): List<Int> {
        val pattern = Regex(Regex.escape("$tag $label ") + "(\\d+)")
        return lines(connection).mapNotNull { pattern.find(it)?.groupValues?.get(1)?.toInt() }
    }

    private class Settled(val lines: Int, val lastLineMillis: Long)

    /**
     * Waits until no `<label>` line has arrived for 2 s and returns the count then, with the time from the call to the last
     * new line; `null` when lines still arrive after 20 s. The EDT is pumped meanwhile: the bridge runs its commands with
     * `invokeLater` and the test runs on the EDT, so a plain sleep would hold the stop command back until the next wait.
     */
    private fun settled(connection: DeviceConnection, label: String): Settled? {
        val start = System.currentTimeMillis()
        var count = numbers(connection, label).size
        var changed = start
        while (System.currentTimeMillis() - start < 20_000) {
            pump(250)
            val now = numbers(connection, label).size
            if (now != count) {
                count = now
                changed = System.currentTimeMillis()
            } else if (System.currentTimeMillis() - changed >= 2_000) {
                return Settled(count, changed - start)
            }
        }
        return null
    }

    /** Sleeps for [millis] with the EDT pumped (see [settled]). */
    private fun pump(millis: Long) {
        val end = System.currentTimeMillis() + millis
        while (System.currentTimeMillis() < end) {
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            Thread.sleep(20)
        }
    }

    private fun stoppedDetail(label: String, settled: Settled?): String =
        if (settled == null) "$label still logs 20 s after the command" else "$label stopped at ${settled.lines}, last line ${settled.lastLineMillis} ms after the command"

    private fun awaitCount(connection: DeviceConnection, label: String, count: Int): Boolean =
        pollFor(20_000) { numbers(connection, label).size.takeIf { it >= count } } != null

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

    /** The device: adb as the plugin runs it, the helper script of `RealDeviceE3Test`, files (as in `RunE3Test`). */
    private class E3Device(val serial: String, private val adb: Adb) {
        private val helperSource = E3Device::class.java.getResource("/e3/aj6-jb-e3-helper.js")!!.readText()

        fun adb(vararg args: String): String = adb.exec("-s", serial, *args, timeoutMillis = 30_000).stdout

        fun shell(command: String): String = adb("shell", command)

        fun forwards(): Int = adb.exec("forward", "--list", timeoutMillis = 30_000).stdout.lines().count { it.startsWith("$serial ") && it.trim().endsWith("tcp:7347") }

        /** Starts the launcher activity of AutoJs6 (a debug host also declares the launcher of LeakCanary, which monkey may pick). */
        fun launchHost() {
            val component = shell("cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER $PKG")
                .lines().map { it.trim() }.firstOrNull { it.startsWith("$PKG/") && !it.contains("leakcanary") }
            if (component != null) shell("am start -n $component") else shell("monkey -p $PKG -c android.intent.category.LAUNCHER 1")
        }

        /** Paths of the files named [name] (a pattern) below the shared storage (the working directory is there). */
        fun find(name: String): List<String> =
            shell("find /storage/emulated/0/ -maxdepth 5 -type f -name '$name' 2>/dev/null").lines().map { it.trim() }.filter { it.isNotEmpty() }

        fun cat(path: String): String = shell("cat '$path'")

        /** Whether `run-as` works: a debuggable host. The published AutoJs6 is a release build, its files are reached by the helper. */
        private val debuggable: Boolean by lazy { shell("run-as $PKG id").contains("uid=") }

        /** Deletes the files `<tag>*` that the checks saved, and the host's cache of the project that `runProject` sent. */
        fun removeSaved(tag: String) {
            shell("find /storage/emulated/0/ -maxdepth 5 -name '$tag*' -exec rm -rf {} + 2>/dev/null")
            if (debuggable) for (dir in projectCaches(tag)) shell("run-as $PKG rm -rf '$dir'")
            else helper("project-caches", tag, "remove", expect = Regex("^project-caches "))
        }

        /**
         * Folders of the host's project cache (`run_project` unpacks there) whose `project.json` names [tag]. On a release
         * host the helper counts them (placeholders stand for the folders; a helper that does not answer counts as one).
         */
        fun projectCaches(tag: String): List<String> =
            if (debuggable) {
                shell("run-as $PKG sh -c 'grep -l $tag $PROJECT_CACHE/*/project.json 2>/dev/null'").lines().map { it.trim() }
                    .filter { it.startsWith("$PROJECT_CACHE/") && it.endsWith("/project.json") }.map { it.removeSuffix("/project.json") }
            } else {
                val count = helper("project-caches", tag, expect = Regex("^project-caches "))
                    ?.removePrefix("project-caches ")?.substringBefore(' ')?.toIntOrNull() ?: 1
                List(count) { "$PROJECT_CACHE/<$tag $it>" }
            }

        /** Runs the helper and returns its first marker line that matches [expect] (`null` after 25 s). */
        fun helper(mode: String, arg: String = "", arg2: String = "", expect: Regex): String? {
            // A marker of its own per run: the project cache is counted after it was removed, and the log may still hold the
            // line of the removal (logcat -c does not always clear it in time), which the same marker would match.
            val marker = "$MARKER-${System.nanoTime().toString(36)}"
            val script = helperSource.replace("%MODE%", mode).replace("%ARG%", arg).replace("%ARG2%", arg2).replace("%MARKER%", marker)
            val local = FileUtil.createTempFile("aj6-jb-e3", ".js")
            try {
                local.writeText(script)
                adb("push", local.path, TMP_PATH)
            } finally {
                local.delete()
            }
            val path = place()
            adb("logcat", "-c")
            shell("am start -n $RUN_INTENT -e path $path")
            try {
                val deadline = System.currentTimeMillis() + 25_000
                while (System.currentTimeMillis() < deadline) {
                    markerLines(marker).firstOrNull { expect.containsMatchIn(it) }?.let { return it }
                    Thread.sleep(400)
                }
                return null
            } finally {
                if (path == SHARED_PATH) shell("rm -f $SHARED_PATH")
            }
        }

        /**
         * Puts the pushed helper where `RunIntentActivity` runs it from: the host's files directory through `run-as` on a
         * debuggable host, or the shared Download folder on a release host such as the published AutoJs6 6.8.1, which
         * `run-as` refuses (deleted there as soon as the helper has answered).
         */
        private fun place(): String {
            val placed = shell("chmod 644 $TMP_PATH && run-as $PKG sh -c 'mkdir -p files && cp $TMP_PATH files/$NAME && echo $PLACED'")
            val path = if (PLACED in placed) "/data/user/0/$PKG/files/$NAME" else SHARED_PATH.also { shell("cp $TMP_PATH $it") }
            shell("rm -f $TMP_PATH")
            return path
        }

        private fun markerLines(marker: String): List<String> = adb("logcat", "-d", "-v", "brief").lines()
            .filter { "$marker " in it }
            .map { it.substringAfter("$marker ").trim().removeSuffix("\"}}") }

        fun cleanup() {
            shell("run-as $PKG rm -f files/$NAME; rm -f $TMP_PATH $SHARED_PATH")
        }

        fun helperLeft(): Boolean =
            shell("ls $TMP_PATH $SHARED_PATH 2>/dev/null; run-as $PKG ls files/$NAME 2>/dev/null").lines().any { it.trim().endsWith(NAME) }

        companion object {
            const val PKG = "org.autojs.autojs6"
            const val RUN_INTENT = "$PKG/org.autojs.autojs.external.open.RunIntentActivity"
            const val NAME = "aj6-jb-e3-helper.js"
            const val TMP_PATH = "/data/local/tmp/$NAME"
            const val SHARED_PATH = "/sdcard/Download/$NAME"
            const val PLACED = "AJ6JBE3-PLACED"
            const val MARKER = "AJ6JBE3"
            const val PROJECT_CACHE = "cache/remote_project"
        }
    }
}
