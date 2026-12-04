package io.github.supermonster003.autojs6.jetbrains.project

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import io.github.supermonster003.autojs6.devprotocol.adb.Adb
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionTarget
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.message.ByeReason
import io.github.supermonster003.autojs6.devprotocol.request.DeviceRequests
import io.github.supermonster003.autojs6.devprotocol.sync.ChangeKind
import io.github.supermonster003.autojs6.devprotocol.sync.PullPlan
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6AdbService
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.withSettings
import io.github.supermonster003.autojs6.jetbrains.log.AutoJs6LogService
import io.github.supermonster003.autojs6.jetbrains.run.RunTestCase
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList

/**
 * P4.2 - P4.6 on a real device (E3). Runs only when `AUTOJS6_E3_SERIAL` names the device; `AUTOJS6_E3_REPORT`
 * (optional) receives one PASS / FAIL line per check.
 *
 *     AUTOJS6_E3_SERIAL=<serial> AUTOJS6_E3_REPORT=<file> ./gradlew :plugin:test --tests "*ProjectRealDeviceE3Test*" --rerun --no-configuration-cache
 *
 * No taps on the phone: server mode is switched on by the helper script of `RealDeviceE3Test` (started through
 * `RunIntentActivity`) when it is off, and the plugin connects over ADB. Every local project is a folder
 * `jb-p4-e3-<random>[-suffix]`, so on the device everything lands in `<working directory>/jb-p4-e3-<random>*`, which is
 * deleted at the end and checked to be gone; server mode and discovery are left as found. Device ids are not printed.
 *
 * The checks: a new project from the template runs (P4.2); save with subfolders, ignored files left out, a file deleted
 * locally is deleted on the device by the next save (P4.3); a full resync puts the device folder back to the local one
 * after changes on the device (P4.4); a modified, an added and a 2.5 MiB file (chunked reads) on the device are pulled,
 * the local-only file is reported and kept, a second compare finds nothing (P4.5); with save-time sync on, saving a
 * project file and a script outside projects updates the device, an ignored file is not sent (P4.6).
 */
class ProjectRealDeviceE3Test : RunTestCase() {

    private val serial: String? = System.getenv("AUTOJS6_E3_SERIAL")?.trim()?.takeIf { it.isNotEmpty() }
    private val results = ArrayList<String>()
    private val tag = UUID.randomUUID().toString().replace("-", "").take(8)
    private val prefix = "jb-p4-e3-$tag"
    private val statuses: MutableList<String> = CopyOnWriteArrayList()

    private lateinit var device: E3Device
    private lateinit var connection: DeviceConnection

    /** The working directory of AutoJs6 on the device (`fs.roots`). */
    private var wd: String = ""

    private val service: AutoJs6ProjectService get() = AutoJs6ProjectService.getInstance(project)
    private val pull: AutoJs6ProjectPull get() = AutoJs6ProjectPull.getInstance(project)
    private val autoSync: AutoJs6AutoSync get() = AutoJs6AutoSync.getInstance(project)

    private fun check(name: String, ok: Boolean, detail: String? = null) {
        results.add((if (ok) "PASS " else "FAIL ") + name + (detail?.let { " | $it" } ?: ""))
    }

    /** Runs one part; an unexpected error fails it (and the next part still runs). */
    private fun part(name: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            check("$name: no unexpected error", false, e.toString().lines().first().take(300))
        }
    }

    fun testProjectsOnRealDevice() {
        val serial = serial ?: return
        val adbService = AutoJs6AdbService.getInstance()
        val found = adbService.detect()
        check("adb detected", found != null, found?.let { "${it.source}, ${it.version}" })
        device = E3Device(serial, adbService.adb)
        device.launchHost()
        Thread.sleep(2_000)
        val before = device.helper("state", expect = Regex("^state "))
        check("host helper script runs", before != null, before)
        if (before == null) return finish()
        val serverBefore = before.contains(" server=true")
        val normallyBefore = Regex(" normally=(\\w+)").find(before)?.groupValues?.get(1) ?: "true"
        val discoveryBefore = Regex(" discovery=(\\w+)").find(before)?.groupValues?.get(1) ?: "true"
        val savedService = Triple(service.background, pull.background, autoSync.status)
        val savedChoose = pull.chooseChanges
        service.background = false
        pull.background = false
        autoSync.status = { statuses.add(it) }
        try {
            if (serverBefore) device.helper("server-stop", "false", expect = Regex("^server-stop"))
            val started = device.helper("server-start", discoveryBefore, expect = Regex("^(server-start|error)"))
            check("server mode on", started?.contains("listening=true") == true, started)
            withDevices { devices, _ ->
                val attached = awaitAttached(devices.connect(ConnectionTarget.adb(serial)))
                check("ADB (server mode): attached", attached?.isAttached == true, attached?.let { describe(it) })
                if (attached == null) return@withDevices
                connection = attached
                val roots = DeviceRequests(connection).roots()
                pollFor(15_000) { roots.isDone.takeIf { it } }
                wd = roots.getNow(null)?.workingDir.orEmpty()
                check("working directory known", wd.startsWith("/"), wd)
                if (!wd.startsWith("/")) return@withDevices

                part("new project") { newProjectChecks() }
                val dir = tempDir().resolve(prefix)
                part("save") { saveChecks(dir) }
                part("resync") { resyncChecks(dir) }
                part("pull") { pullChecks(dir) }
                part("auto sync") { autoSyncChecks(dir) }

                connection.disconnect(ByeReason.USER)
                waitUntil("the ADB connection to close", 10_000) { devices.connections.isEmpty() }
                check("ADB: forward removed after the disconnect", device.forwards() == 0, "${device.forwards()} forward(s)")
            }
        } finally {
            service.background = savedService.first
            pull.background = savedService.second
            autoSync.status = savedService.third
            pull.chooseChanges = savedChoose
            FileEditorManager.getInstance(project).openFiles.forEach { FileEditorManager.getInstance(project).closeFile(it) }
            device.helper("server-stop", normallyBefore, discoveryBefore, expect = Regex("^server-stop"))
            if (serverBefore) device.helper("server-start", discoveryBefore, expect = Regex("^(server-start|error)"))
            val after = device.helper("state", expect = Regex("^state "))
            check("device left as found (server mode, discovery)", after == before, after)
            if (wd.startsWith("/")) {
                device.shell("rm -rf $wd/$prefix $wd/$prefix-*")
                val left = device.shell("ls -d $wd/$prefix* 2>/dev/null").trim()
                check("the temporary folders and files on the device are deleted", left.isEmpty(), left.ifEmpty { "none left" })
            }
            device.cleanup()
        }
        finish()
    }

    // P4.2: the template of the action / IDE generator (copy only: opening a project is not part of a light test).
    private fun newProjectChecks() {
        val dir = tempDir().resolve("$prefix-new")
        val result = ProjectTemplate.create(dir)
        val folder = NewProjects.refresh(dir)!!
        check("new project: template copied", result.created.size == ProjectTemplate.FILES.size && result.kept.isEmpty(),
            "${result.created.size} file(s): ${result.created.joinToString()}")
        val target = AutoJs6Projects.resolve(folder)
        check("new project: is an AutoJs6 project", target.name == "$prefix-new" && target.mainFile()?.name == "main.js", "name ${target.name}, main ${target.mainFile()?.name}")
        var outcome: AutoJs6ProjectService.Outcome? = null
        service.runProject(target, listOf(connection)) { outcome = it }
        pollFor(30_000) { outcome }
        check("new project: run_project sent", outcome?.sent == listOf(connection) && outcome?.error == null, outcome?.error?.toString())
        val hello = pollFor(30_000) { lines().firstOrNull { it.contains("Hello, ") && it.contains("AutoJs6") } }
        check("new project: runs on the device (template's toastLog)", hello != null, hello ?: "no log line")
    }

    // P4.3: incremental saves, ignored files, deletions; the manifest kept per device and project.
    private fun saveChecks(dir: Path) {
        write(dir, "project.json", """{"name": "$prefix", "main": "main.js", "versionName": "1.0.0", "versionCode": 1, "ignore": ["/build/"]}""")
        write(dir, "main.js", "console.log('$tag main');\n")
        write(dir, "lib/a.js", "module.exports = 'a1';\n")
        write(dir, "lib/deep/b.js", "module.exports = 'b';\n")
        write(dir, "assets/data.txt", "data $tag\n")
        write(dir, "build/out.js", "// ignored\n")
        val target = AutoJs6Projects.resolve(refresh(dir))
        val remote = "$wd/$prefix"

        val first = save(target)
        val expected = setOf("project.json", "main.js", "lib/a.js", "lib/deep/b.js", "assets/data.txt")
        val arrived = pollFor(20_000) { device.files(remote).takeIf { it == expected } }
        check("save: the project arrives with its subfolders, the ignored folder is left out", arrived != null,
            device.files(remote).sorted().joinToString())
        check("save: device files equal the local ones (md5)", sameAsLocal(dir, remote, expected), mismatch(dir, remote, expected))
        check("save: first save sends every file", first?.archives?.get(connection)?.modifiedFiles?.toSet() == expected,
            first?.archives?.get(connection)?.modifiedFiles?.joinToString())
        val manifest = AutoJs6ProjectSync.getInstance(project).folderManifest(connection.deviceId, target.id).entries.keys
        check("save: the device folder's manifest is kept (workspace)", manifest == expected, manifest.joinToString())

        Files.delete(dir.resolve("lib/deep/b.js"))
        write(dir, "lib/a.js", "module.exports = 'a2';\n")
        refresh(dir)
        val second = save(AutoJs6Projects.resolve(refresh(dir)))
        val archive = second?.archives?.get(connection)
        check("save again: only the changed file, the deleted one listed", archive?.modifiedFiles == listOf("lib/a.js") && archive.deletedFiles == listOf("lib/deep/b.js"),
            "modified ${archive?.modifiedFiles}, deleted ${archive?.deletedFiles}")
        val after = expected - "lib/deep/b.js"
        val gone = pollFor(20_000) { device.files(remote).takeIf { it == after } }
        check("save again: the file deleted locally is deleted on the device", gone != null, device.files(remote).sorted().joinToString())
        check("save again: the changed file is updated (md5)", sameAsLocal(dir, remote, after), mismatch(dir, remote, after))
    }

    // P4.4: changes made on the device are put back by a full resync (override, manifests reset).
    private fun resyncChecks(dir: Path) {
        val remote = "$wd/$prefix"
        val local = localFiles(dir)
        device.shell("echo device-$tag > $remote/lib/a.js; rm -f $remote/main.js; rm -rf $remote/assets")
        check("resync: device changed first", device.files(remote) == local - "main.js" - "assets/data.txt", device.files(remote).sorted().joinToString())
        var outcome: AutoJs6ProjectService.Outcome? = null
        service.resyncProject(AutoJs6Projects.resolve(refresh(dir)), listOf(connection), confirm = false) { outcome = it }
        pollFor(30_000) { outcome }
        val archive = outcome?.archives?.get(connection)
        check("resync: a full archive with every file", archive?.full == true && archive.modifiedFiles.toSet() == local,
            "full ${archive?.full}, ${archive?.modifiedFiles?.size} file(s)")
        val same = pollFor(20_000) { device.files(remote).takeIf { it == local && sameAsLocal(dir, remote, local) } }
        check("resync: the device folder equals the local one", same != null, mismatch(dir, remote, local) ?: device.files(remote).sorted().joinToString())
    }

    // P4.5: compare, pull (chunked for the big file), local-only files kept, a second compare finds nothing.
    private fun pullChecks(dir: Path) {
        val remote = "$wd/$prefix"
        device.shell("echo '// device $tag' > $remote/lib/a.js; echo '// new $tag' > $remote/lib/new.js; " +
            "dd if=/dev/urandom of=$remote/assets/big.bin bs=1024 count=2560 2>/dev/null")
        write(dir, "notes/local.md", "only here\n")
        refresh(dir)
        var plan: PullPlan? = null
        pull.chooseChanges = { _, _, p -> plan = p; p.changes }
        val first = pullOnce(dir)
        val changes = plan?.changes.orEmpty().associate { it.relativePath to it.kind }
        check("pull: changes found (modified, added, big file)",
            changes == mapOf("lib/a.js" to ChangeKind.MODIFIED, "lib/new.js" to ChangeKind.ADDED, "assets/big.bin" to ChangeKind.ADDED),
            changes.entries.joinToString { "${it.key} ${it.value}" })
        check("pull: the local-only file is reported", plan?.missingOnDevice == listOf("notes/local.md"), plan?.missingOnDevice?.joinToString())
        check("pull: every checked file pulled", first?.pulled?.toSet() == changes.keys && first.error == null,
            "pulled ${first?.pulled}, error ${first?.error}")
        val pulled = setOf("lib/a.js", "lib/new.js", "assets/big.bin")
        check("pull: local files equal the device files (md5, 2.5 MiB file in chunks)", sameAsLocal(dir, remote, pulled), mismatch(dir, remote, pulled))
        check("pull: the local-only file is kept", Files.readString(dir.resolve("notes/local.md")) == "only here\n")
        val vfs = LocalFileSystem.getInstance().findFileByNioFile(dir.resolve("lib/new.js"))
        check("pull: the IDE sees the pulled files", vfs?.isValid == true)

        plan = null
        val second = pullOnce(dir)
        check("pull again: nothing left to pull", second?.plan?.changes?.isEmpty() == true && plan == null,
            "${second?.plan?.changes?.size} change(s), scanned ${second?.plan?.scanned}")
        val expected = AutoJs6Bundle.message("project.pull.same", prefix, connection.deviceName, second?.plan?.scanned ?: -1)
        // Notifications arrive through the message bus, after the pull returned.
        val same = pollFor(10_000) { notifications.map { it.content }.lastOrNull { it.startsWith(expected) } }
        check("pull again: \"same\" notification with the local-only hint", same?.contains(AutoJs6Bundle.message("project.pull.local.only", 1)) == true,
            same?.take(200) ?: notifications.lastOrNull()?.content?.take(200))
    }

    // P4.6: saves of a project file, an ignored file and a script outside projects with the setting on.
    private fun autoSyncChecks(dir: Path) {
        val remote = "$wd/$prefix"
        val tool = tempDir().resolve("$prefix-tool.js")
        Files.writeString(tool, "console.log('tool 1');\n")
        withSettings({ autoSyncOnSave = true; keepRelativePath = false }) {
            statuses.clear()
            edit(dir.resolve("lib/a.js"), "module.exports = 'auto $tag';\n")
            val updated = pollFor(20_000) { device.md5("$remote/lib/a.js").takeIf { it == md5(dir.resolve("lib/a.js")) } }
            check("auto sync: saving a project file updates the device", updated != null, device.shell("cat $remote/lib/a.js").trim().take(80))
            val status = pollFor(10_000) { statuses.firstOrNull() }
            check("auto sync: status bar text for the project",
                status == AutoJs6Bundle.message("project.autosync.status.project", prefix, connection.deviceName), status)

            statuses.clear()
            edit(dir.resolve("build/out.js"), "// ignored $tag\n")
            Thread.sleep(autoSync.delayMillis + 2_000)
            check("auto sync: an ignored file is not sent", !device.exists("$remote/build") && statuses.isEmpty(),
                "build on device ${device.exists("$remote/build")}, ${statuses.size} status text(s)")

            statuses.clear()
            edit(tool, "console.log('tool $tag');\n")
            val saved = pollFor(20_000) { device.shell("cat $wd/$prefix-tool.js 2>/dev/null").trim().takeIf { it == "console.log('tool $tag');" } }
            check("auto sync: a script outside projects is saved to the device", saved != null, device.shell("ls $wd/$prefix-tool.js 2>&1").trim())
            val toolStatus = pollFor(10_000) { statuses.firstOrNull() }
            check("auto sync: status bar text for the script",
                toolStatus == AutoJs6Bundle.message("project.autosync.status.scripts", "$prefix-tool.js", connection.deviceName), toolStatus)
        }
        statuses.clear()
        edit(dir.resolve("lib/a.js"), "module.exports = 'off $tag';\n")
        Thread.sleep(autoSync.delayMillis + 2_000)
        check("auto sync off: saving does not send", device.shell("cat $remote/lib/a.js").trim() == "module.exports = 'auto $tag';" && statuses.isEmpty())
    }

    private fun pullOnce(dir: Path): AutoJs6ProjectPull.Outcome? {
        var outcome: AutoJs6ProjectPull.Outcome? = null
        pull.pull(AutoJs6Projects.resolve(refresh(dir)), connection) { outcome = it }
        return pollFor(60_000) { outcome }
    }

    private fun save(target: AutoJs6Project): AutoJs6ProjectService.Outcome? {
        var outcome: AutoJs6ProjectService.Outcome? = null
        service.saveProject(target, listOf(connection)) { outcome = it }
        return pollFor(30_000) { outcome }
    }

    /** Changes [path] in an editor and saves it, like Ctrl+S. */
    private fun edit(path: Path, text: String) {
        val file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path)!!
        myFixture.openFileInEditor(file)
        val document = FileDocumentManager.getInstance().getDocument(file)!!
        WriteCommandAction.runWriteCommandAction(project) { document.setText(text) }
        FileDocumentManager.getInstance().saveDocument(document)
    }

    private fun write(dir: Path, relative: String, text: String) {
        val file = dir.resolve(relative)
        Files.createDirectories(file.parent)
        Files.writeString(file, text)
    }

    private fun refresh(dir: Path): VirtualFile =
        LocalFileSystem.getInstance().refreshAndFindFileByNioFile(dir)!!.also { it.refresh(false, true) }

    /** Files of the project below [dir] that are sent (not ignored), as relative paths. */
    private fun localFiles(dir: Path): Set<String> {
        val target = AutoJs6Projects.resolve(refresh(dir))
        return Files.walk(dir).use { paths ->
            paths.filter { Files.isRegularFile(it) }.map { FileUtil.toSystemIndependentName(dir.relativize(it).toString()) }
                .filter { relative -> LocalFileSystem.getInstance().findFileByNioFile(dir.resolve(relative))?.let { target.includes(it) } == true }
                .toList().toSet()
        }
    }

    private fun sameAsLocal(dir: Path, remote: String, files: Set<String>): Boolean = mismatch(dir, remote, files) == null

    /** The first file whose md5 differs between [dir] and [remote], or `null`. */
    private fun mismatch(dir: Path, remote: String, files: Set<String>): String? =
        files.sorted().firstOrNull { device.md5("$remote/$it") != md5(dir.resolve(it)) }?.let { "$it differs" }

    private fun md5(path: Path): String =
        MessageDigest.getInstance("MD5").digest(Files.readAllBytes(path)).joinToString("") { "%02x".format(it) }

    private fun lines(): List<String> =
        AutoJs6LogService.getInstance(project).channel(connection.deviceId)?.snapshot().orEmpty().filterNot { it.system }.map { it.text }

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

    /** The device: adb as the plugin runs it, the helper script of `RealDeviceE3Test`, files (also [ResyncExtraFilesE3Test]). */
    internal class E3Device(val serial: String, private val adb: Adb) {
        private val helperSource = E3Device::class.java.getResource("/e3/aj6-jb-e3-helper.js")!!.readText()

        fun adb(vararg args: String): String = adb.exec("-s", serial, *args, timeoutMillis = 60_000).stdout

        fun shell(command: String): String = adb("shell", command)

        fun forwards(): Int = adb.exec("forward", "--list", timeoutMillis = 30_000).stdout.lines().count { it.startsWith("$serial ") && it.trim().endsWith("tcp:7347") }

        /** Relative paths of the files below [dir] (empty when it does not exist). */
        fun files(dir: String): Set<String> =
            shell("cd $dir 2>/dev/null && find . -type f").lines().map { it.trim().removePrefix("./") }.filter { it.isNotEmpty() }.toSet()

        fun md5(path: String): String? = shell("md5sum $path 2>/dev/null").trim().split(Regex("\\s+")).firstOrNull()?.takeIf { it.length == 32 }

        fun exists(path: String): Boolean = shell("[ -e $path ] && echo yes || echo no").trim() == "yes"

        /** Starts the launcher activity of AutoJs6 (a debug host also declares the launcher of LeakCanary, which monkey may pick). */
        fun launchHost() {
            val component = shell("cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER $PKG")
                .lines().map { it.trim() }.firstOrNull { it.startsWith("$PKG/") && !it.contains("leakcanary") }
            if (component != null) shell("am start -n $component") else shell("monkey -p $PKG -c android.intent.category.LAUNCHER 1")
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
            val path = place()
            adb("logcat", "-c")
            shell("am start -n $RUN_INTENT -e path $path")
            try {
                val deadline = System.currentTimeMillis() + 25_000
                while (System.currentTimeMillis() < deadline) {
                    markerLines().firstOrNull { expect.containsMatchIn(it) }?.let { return it }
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

        private fun markerLines(): List<String> = adb("logcat", "-d", "-v", "brief").lines()
            .filter { "$MARKER " in it }
            .map { it.substringAfter("$MARKER ").trim().removeSuffix("\"}}") }

        fun cleanup() {
            shell("run-as $PKG rm -f files/$NAME; rm -f $TMP_PATH $SHARED_PATH")
        }

        companion object {
            const val PKG = "org.autojs.autojs6"
            const val RUN_INTENT = "$PKG/org.autojs.autojs.external.open.RunIntentActivity"
            const val NAME = "aj6-jb-e3-helper.js"
            const val TMP_PATH = "/data/local/tmp/$NAME"
            const val SHARED_PATH = "/sdcard/Download/$NAME"
            const val PLACED = "AJ6JBE3-PLACED"
            const val MARKER = "AJ6JBE3"
        }
    }
}
