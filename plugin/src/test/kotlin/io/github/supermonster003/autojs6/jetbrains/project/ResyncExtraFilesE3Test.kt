package io.github.supermonster003.autojs6.jetbrains.project

import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionTarget
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.message.ByeReason
import io.github.supermonster003.autojs6.devprotocol.request.DeviceRequests
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6AdbService
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import io.github.supermonster003.autojs6.jetbrains.run.RunTestCase
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CompletableFuture

/**
 * Q81 = B on a real device (E3): "Resync AutoJs6 Project" lists the files only the device folder has and deletes the
 * checked ones. Runs only when `AUTOJS6_E3_SERIAL` names the device; `AUTOJS6_E3_REPORT` (optional) receives one
 * PASS / FAIL line per check.
 *
 *     AUTOJS6_E3_SERIAL=<serial> AUTOJS6_E3_REPORT=<file> ./gradlew :plugin:test --tests "*ResyncExtraFilesE3Test*" --rerun --no-configuration-cache
 *
 * No taps on the phone: server mode is switched on by the helper script (as in [ProjectRealDeviceE3Test]) when it is
 * off, and the plugin connects over ADB. The project is a folder `jb-q81-e3-<random>`, so on the device everything lands
 * in `<working directory>/jb-q81-e3-<random>`, which is deleted at the end and checked to be gone; server mode and
 * discovery are left as found. Device ids are not printed.
 *
 * The checks: cancel in the list cancels the resync (device changes stay); the device-only files are listed (ignored
 * files are not), the checked ones are deleted after the resync, the unchecked one and the emptied folder stay; nothing
 * checked keeps everything; without device-only files the resync asks nothing more.
 */
class ResyncExtraFilesE3Test : RunTestCase() {

    private val serial: String? = System.getenv("AUTOJS6_E3_SERIAL")?.trim()?.takeIf { it.isNotEmpty() }
    private val results = ArrayList<String>()
    private val tag = UUID.randomUUID().toString().replace("-", "").take(8)
    private val prefix = "jb-q81-e3-$tag"

    private lateinit var device: ProjectRealDeviceE3Test.E3Device
    private lateinit var connection: DeviceConnection

    /** The working directory of AutoJs6 on the device (`fs.roots`). */
    private var wd: String = ""

    private val service: AutoJs6ProjectService get() = AutoJs6ProjectService.getInstance(project)

    private fun check(name: String, ok: Boolean, detail: String? = null) {
        results.add((if (ok) "PASS " else "FAIL ") + name + (detail?.let { " | $it" } ?: ""))
    }

    fun testResyncDeletesCheckedDeviceOnlyFiles() {
        val serial = serial ?: return
        val adbService = AutoJs6AdbService.getInstance()
        val found = adbService.detect()
        check("adb detected", found != null, found?.let { "${it.source}, ${it.version}" })
        device = ProjectRealDeviceE3Test.E3Device(serial, adbService.adb)
        device.launchHost()
        Thread.sleep(2_000)
        val before = device.helper("state", expect = Regex("^state "))
        check("host helper script runs", before != null, before)
        if (before == null) return finish()
        val serverBefore = before.contains(" server=true")
        val normallyBefore = Regex(" normally=(\\w+)").find(before)?.groupValues?.get(1) ?: "true"
        val discoveryBefore = Regex(" discovery=(\\w+)").find(before)?.groupValues?.get(1) ?: "true"
        val saved = Triple(service.background, service.confirmResync, service.chooseExtraFiles)
        service.background = false
        service.confirmResync = { true }
        try {
            if (serverBefore) device.helper("server-stop", "false", expect = Regex("^server-stop"))
            val started = device.helper("server-start", discoveryBefore, expect = Regex("^(server-start|error)"))
            check("server mode on", started?.contains("listening=true") == true, started)
            withDevices { devices, _ ->
                val attached = awaitAttached(devices.connect(ConnectionTarget.adb(serial)))
                check("ADB (server mode): attached", attached?.isAttached == true,
                    attached?.let { a -> a.device?.let { "${a.deviceName}, AutoJs6 ${it.appVersion} (${it.appVersionCode})" } })
                if (attached == null) return@withDevices
                connection = attached
                val roots = DeviceRequests(connection).roots()
                pollFor(15_000) { roots.isDone.takeIf { it } }
                wd = roots.getNow(null)?.workingDir.orEmpty()
                check("working directory known", wd.startsWith("/"), wd)
                if (!wd.startsWith("/")) return@withDevices
                try {
                    resyncChecks(tempDir().resolve(prefix))
                } catch (e: Throwable) {
                    check("resync: no unexpected error", false, e.toString().lines().first().take(300))
                }
                connection.disconnect(ByeReason.USER)
                waitUntil("the ADB connection to close", 10_000) { devices.connections.isEmpty() }
            }
        } finally {
            service.background = saved.first
            service.confirmResync = saved.second
            service.chooseExtraFiles = saved.third
            device.helper("server-stop", normallyBefore, discoveryBefore, expect = Regex("^server-stop"))
            if (serverBefore) device.helper("server-start", discoveryBefore, expect = Regex("^(server-start|error)"))
            val after = device.helper("state", expect = Regex("^state "))
            check("device left as found (server mode, discovery)", after == before, after)
            if (wd.startsWith("/")) {
                device.shell("rm -rf $wd/$prefix")
                val left = device.shell("ls -d $wd/$prefix* 2>/dev/null").trim()
                check("the temporary folder on the device is deleted", left.isEmpty(), left.ifEmpty { "none left" })
            }
            device.cleanup()
        }
        finish()
    }

    private fun resyncChecks(dir: Path) {
        write(dir, "project.json", """{"name": "$prefix", "main": "main.js", "versionName": "1.0.0", "versionCode": 1, "ignore": ["/build/"]}""")
        write(dir, "main.js", "console.log('$tag main');\n")
        write(dir, "lib/a.js", "module.exports = 'a';\n")
        val local = setOf("project.json", "main.js", "lib/a.js")
        val remote = "$wd/$prefix"
        var saved: AutoJs6ProjectService.Outcome? = null
        service.saveProject(resolve(dir), listOf(connection)) { saved = it }
        pollFor(30_000) { saved }
        val arrived = pollFor(20_000) { device.files(remote).takeIf { it == local } }
        check("save: the project arrives", arrived != null, device.files(remote).sorted().joinToString())

        // Made on the device: two data files in their own folders, one beside the scripts, one in the ignored folder.
        device.shell("mkdir -p $remote/data $remote/logs $remote/build; echo out-$tag > $remote/data/out.txt; " +
            "echo log-$tag > $remote/logs/run.log; echo extra-$tag > $remote/lib/extra.js; echo ignored > $remote/build/x.js; " +
            "echo device-$tag > $remote/lib/a.js")
        val made = local + setOf("data/out.txt", "logs/run.log", "lib/extra.js", "build/x.js")
        check("device changed first", device.files(remote) == made, device.files(remote).sorted().joinToString())

        // Cancel in the list: nothing is sent, nothing deleted.
        val shown = ArrayList<List<String>>()
        service.chooseExtraFiles = { _, files -> shown += files.map { it.change.relativePath }; null }
        var cancelled: AutoJs6ProjectService.Outcome? = null
        service.resyncProject(resolve(dir), listOf(connection), confirm = true) { cancelled = it }
        Thread.sleep(3_000)
        check("list: the device-only files, ignored ones left out", shown.singleOrNull() == listOf("data/out.txt", "lib/extra.js", "logs/run.log"),
            shown.joinToString())
        check("cancel: the resync is cancelled (device unchanged)", cancelled == null && device.files(remote) == made &&
            device.shell("cat $remote/lib/a.js").trim() == "device-$tag", device.files(remote).sorted().joinToString())

        // Two checked: deleted after the resync; the unchecked file, the ignored one and the emptied folder stay.
        service.chooseExtraFiles = { _, files -> shown += files.map { it.change.relativePath }; files.filter { it.change.relativePath != "logs/run.log" } }
        var outcome: AutoJs6ProjectService.Outcome? = null
        service.resyncProject(resolve(dir), listOf(connection), confirm = true) { outcome = it }
        pollFor(60_000) { outcome }
        val archive = outcome?.archives?.get(connection)
        check("resync: a full archive with every file", archive?.full == true && archive.modifiedFiles.toSet() == local,
            "full ${archive?.full}, ${archive?.modifiedFiles?.size} file(s)")
        check("resync: the checked files are deleted", outcome?.deletedExtras?.get(connection) == listOf("data/out.txt", "lib/extra.js") &&
            outcome?.failedExtras?.isEmpty() == true, "deleted ${outcome?.deletedExtras?.get(connection)}, failed ${outcome?.failedExtras?.values}")
        val expected = local + setOf("logs/run.log", "build/x.js")
        val after = pollFor(20_000) { device.files(remote).takeIf { it == expected } }
        check("resync: device folder = local files + the unchecked and the ignored file", after != null, device.files(remote).sorted().joinToString())
        check("resync: the local version is back", device.shell("cat $remote/lib/a.js").trim() == "module.exports = 'a';")
        check("resync: the emptied folder stays (only files are deleted)", device.exists("$remote/data"))
        val notice = AutoJs6Bundle.message("project.notify.extras.deleted", 2)
        val text = pollFor(10_000) { notifications.map { it.content }.lastOrNull { it.endsWith(notice) } }
        check("resync: the notification counts the deleted files", text != null, text?.take(200) ?: notifications.lastOrNull()?.content?.take(200))

        // Nothing checked: everything is kept.
        service.chooseExtraFiles = { _, files -> shown += files.map { it.change.relativePath }; emptyList() }
        outcome = null
        service.resyncProject(resolve(dir), listOf(connection), confirm = true) { outcome = it }
        pollFor(60_000) { outcome }
        check("nothing checked: only the remaining device-only file is listed", shown.lastOrNull() == listOf("logs/run.log"), shown.lastOrNull()?.joinToString())
        check("nothing checked: everything is kept", outcome?.deletedExtras?.isEmpty() == true && device.files(remote) == expected,
            device.files(remote).sorted().joinToString())

        // The last one deleted, then a resync without device-only files asks nothing more.
        service.chooseExtraFiles = { _, files -> shown += files.map { it.change.relativePath }; files }
        outcome = null
        service.resyncProject(resolve(dir), listOf(connection), confirm = true) { outcome = it }
        pollFor(60_000) { outcome }
        check("last device-only file deleted", outcome?.deletedExtras?.get(connection) == listOf("logs/run.log") &&
            !device.exists("$remote/logs/run.log"), outcome?.deletedExtras?.values?.joinToString())
        val asked = shown.size
        outcome = null
        service.resyncProject(resolve(dir), listOf(connection), confirm = true) { outcome = it }
        pollFor(60_000) { outcome }
        check("no device-only files: no list, the resync is sent", shown.size == asked && outcome?.archives?.get(connection)?.full == true,
            "${shown.size - asked} list(s), sent ${outcome?.sent?.size}")
        check("device folder = local files + the ignored file", device.files(remote) == local + "build/x.js", device.files(remote).sorted().joinToString())
    }

    private fun write(dir: Path, relative: String, text: String) {
        val file = dir.resolve(relative)
        Files.createDirectories(file.parent)
        Files.writeString(file, text)
    }

    private fun resolve(dir: Path): AutoJs6Project = AutoJs6Projects.resolve(refresh(dir))

    private fun refresh(dir: Path): VirtualFile =
        LocalFileSystem.getInstance().refreshAndFindFileByNioFile(dir)!!.also { it.refresh(false, true) }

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
}
