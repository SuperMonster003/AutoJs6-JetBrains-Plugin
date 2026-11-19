package io.github.supermonster003.autojs6.jetbrains.project

import com.intellij.diff.contents.DocumentContent
import com.intellij.diff.contents.EmptyContent
import com.intellij.notification.NotificationType
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VfsUtilCore
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.sync.ChangeKind
import io.github.supermonster003.autojs6.devprotocol.sync.PullPlan
import io.github.supermonster003.autojs6.devprotocol.sync.RemoteChange
import io.github.supermonster003.autojs6.devprotocol.sync.RemoteProjectMissingException
import io.github.supermonster003.autojs6.devprotocol.testing.FakeAutoJs6
import io.github.supermonster003.autojs6.devprotocol.testing.FakeFileSystem
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import io.github.supermonster003.autojs6.jetbrains.run.RunTestCase
import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections

/**
 * "Pull Project Changes from Device..." (P4.5, T137) against fake devices: the comparison (added, modified, ignored and
 * local-only files), the checked files only, the chunked download, the refresh of the local files, a second comparison
 * without changes, the missing folder, a failure half-way, the device choice, the diff and the rows of the dialog.
 */
class ProjectPullTest : RunTestCase() {

    private val pull: AutoJs6ProjectPull get() = AutoJs6ProjectPull.getInstance(project)

    private lateinit var savedChoose: (AutoJs6Project, DeviceConnection, PullPlan) -> List<RemoteChange>?

    private lateinit var savedPick: (List<DeviceConnection>, String, (DeviceConnection) -> Unit) -> Unit

    /** The plans the dialog was shown with. */
    private val shown = ArrayList<PullPlan>()

    /** What the dialog answers: the changes to pull, `null` for Cancel. */
    private var answer: (PullPlan) -> List<RemoteChange>? = { it.changes }

    override fun setUp() {
        super.setUp()
        savedChoose = pull.chooseChanges
        savedPick = pull.pickDevice
        pull.background = false
        pull.chooseChanges = { _, _, plan -> shown.add(plan); answer(plan) }
    }

    override fun tearDown() {
        try {
            pull.background = true
            pull.chooseChanges = savedChoose
            pull.pickDevice = savedPick
        } catch (e: Throwable) {
            addSuppressedException(e)
        } finally {
            super.tearDown()
        }
    }

    private val config = """{"name": "Demo App", "main": "main.js", "ignore": ["build"]}"""

    /** The local project: `notes/local.md` only exists here. */
    private fun demo(): Pair<Path, AutoJs6Project> {
        val dir = tempDir().resolve("demo")
        write(dir, "project.json", config)
        write(dir, "main.js", "require('./lib/a.js')")
        write(dir, "lib/a.js", "module.exports = 1")
        write(dir, "notes/local.md", "local only")
        return dir to resolve(dir)
    }

    /** The same project as saved on [fake], then changed there: `lib/a.js` modified, `lib/new.js` added. */
    private fun device(fake: FakeAutoJs6, a: String = "module.exports = 'device'"): String {
        val remote = fake.fs.workingDir + "/demo"
        fake.fs.writeText("$remote/project.json", config)
        fake.fs.writeText("$remote/main.js", "require('./lib/a.js')")
        fake.fs.writeText("$remote/lib/a.js", a)
        fake.fs.writeText("$remote/lib/new.js", "added on the device")
        fake.fs.writeText("$remote/build/out.js", "ignored")
        return remote
    }

    private fun write(dir: Path, relative: String, text: String) {
        val file = dir.resolve(relative)
        Files.createDirectories(file.parent)
        Files.writeString(file, text)
    }

    private fun resolve(dir: Path): AutoJs6Project {
        val file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(dir)!!
        VfsUtil.markDirtyAndRefresh(false, true, true, file)
        return AutoJs6Projects.resolve(file)
    }

    /** The text the IDE has for [relative] (without a refresh of its own). */
    private fun ideText(dir: Path, relative: String): String? =
        LocalFileSystem.getInstance().findFileByNioFile(dir.resolve(relative))?.let { VfsUtilCore.loadText(it) }

    private fun pullNow(target: AutoJs6Project, device: DeviceConnection): AutoJs6ProjectPull.Outcome {
        var outcome: AutoJs6ProjectPull.Outcome? = null
        pull.pull(target, device) { outcome = it }
        return outcome!!
    }

    fun testComparePullCheckedFilesThenNothingLeft() = withDevices { devices, port ->
        val (dir, target) = demo()
        val fake = fake("pl-1", "Pull Phone")
        val remote = device(fake)
        // Large enough for more than one piece (fs.chunked).
        val big = ByteArray(2 * 1024 * 1024 + 123) { (it % 251).toByte() }
        fake.fs.writeFile("$remote/assets/big.bin", big)
        val reads = Collections.synchronizedList(ArrayList<String>())
        fake.behavior.requestHook = { method, params ->
            if (method == "fs.read") reads += params.get("path").asString
            null
        }
        connect(fake, port, devices)
        val device = devices.connection("pl-1")

        // Cancel in the dialog: nothing is written.
        answer = { null }
        val cancelled = pullNow(target, device)
        assertTrue(cancelled.cancelled)
        val plan = shown.single()
        assertEquals("$remote", plan.remoteDir)
        assertEquals(
            listOf("assets/big.bin" to ChangeKind.ADDED, "lib/a.js" to ChangeKind.MODIFIED, "lib/new.js" to ChangeKind.ADDED),
            plan.changes.map { it.relativePath to it.kind },
        )
        // Ignored files are not compared; files only the local project has are reported.
        assertEquals(listOf("notes/local.md"), plan.missingOnDevice)
        assertEquals(5, plan.scanned)
        assertEquals("module.exports = 1", Files.readString(dir.resolve("lib/a.js")))
        assertEquals(emptyList<String>(), reads)

        // Only the checked files.
        answer = { p -> p.changes.filter { it.relativePath != "lib/new.js" } }
        val first = pullNow(target, device)
        assertNull(first.error)
        assertEquals(listOf("assets/big.bin", "lib/a.js"), first.pulled)
        assertEquals("module.exports = 'device'", Files.readString(dir.resolve("lib/a.js")))
        assertTrue(big.contentEquals(Files.readAllBytes(dir.resolve("assets/big.bin"))))
        assertFalse(Files.exists(dir.resolve("lib/new.js")))
        // The IDE sees the pulled files at once.
        assertEquals("module.exports = 'device'", ideText(dir, "lib/a.js"))
        // In pieces: more than one read of the large file.
        assertTrue(reads.toString(), reads.count { it.endsWith("/assets/big.bin") } >= 3)
        val done = AutoJs6Bundle.message("project.pull.done", 2, "Pull Phone", "Demo App") + " " +
            AutoJs6Bundle.message("project.pull.local.only", 1)
        assertEquals(NotificationType.INFORMATION, awaitNotification(done).type)

        // The rest; the files pulled before are no longer different.
        answer = { it.changes }
        val second = pullNow(target, device)
        assertEquals(listOf("lib/new.js"), second.pulled)
        assertEquals(listOf("lib/new.js"), shown.last().changes.map { it.relativePath })
        assertEquals("added on the device", ideText(dir, "lib/new.js"))

        // A third comparison finds nothing: no dialog, a notification; the local-only file is still there.
        val dialogs = shown.size
        val third = pullNow(target, device)
        assertEquals(emptyList<RemoteChange>(), third.plan!!.changes)
        assertEquals(dialogs, shown.size)
        awaitNotification(AutoJs6Bundle.message("project.pull.same", "Demo App", "Pull Phone", 5) + " " + AutoJs6Bundle.message("project.pull.local.only", 1))
        assertEquals("local only", Files.readString(dir.resolve("notes/local.md")))
    }

    fun testMissingFolderOnTheDevice() = withDevices { devices, port ->
        val (_, target) = demo()
        val fake = fake("pl-2", "Empty Phone")
        connect(fake, port, devices)
        val outcome = pullNow(target, devices.connection("pl-2"))
        val error = outcome.error as RemoteProjectMissingException
        assertEquals(fake.fs.workingDir + "/demo", error.remoteDir)
        assertTrue(shown.isEmpty())
        val text = AutoJs6Bundle.message("project.pull.missing", "Demo App", fake.fs.workingDir + "/demo", "Empty Phone")
        assertEquals(NotificationType.WARNING, awaitNotification(text).type)
    }

    fun testFailureHalfWayKeepsThePulledFiles() = withDevices { devices, port ->
        val (dir, target) = demo()
        val fake = fake("pl-3", "Broken Phone")
        device(fake)
        fake.behavior.requestHook = { method, params ->
            if (method == "fs.read" && params.get("path").asString.endsWith("/lib/new.js")) throw FakeFileSystem.FsError("Permission denied")
            null
        }
        connect(fake, port, devices)
        val outcome = pullNow(target, devices.connection("pl-3"))
        assertNotNull(outcome.error)
        assertFalse(outcome.cancelled)
        assertEquals(listOf("lib/a.js"), outcome.pulled)
        assertEquals("module.exports = 'device'", ideText(dir, "lib/a.js"))
        val prefix = AutoJs6Bundle.message("project.pull.failed", "Demo App", "Broken Phone", "")
        val partly = AutoJs6Bundle.message("project.pull.partly", 1, 2)
        waitUntilNotified { it.startsWith(prefix) && it.endsWith(partly) && it.contains("Permission denied") }
    }

    fun testDeviceChoice() = withDevices { devices, port ->
        val (dir, target) = demo()
        val one = fake("pl-4", "Phone One")
        val two = fake("pl-5", "Phone Two")
        device(one, a = "module.exports = 'one'")
        device(two, a = "module.exports = 'two'")
        connect(one, port, devices)
        connect(two, port, devices)
        val connections = runService.connections()
        assertEquals(2, connections.size)
        answer = { p -> p.changes.filter { it.relativePath == "lib/a.js" } }

        // Two devices, no target selected: asked.
        val titles = ArrayList<String>()
        pull.pickDevice = { offered, title, chosen ->
            titles += title
            assertEquals(connections.toSet(), offered.toSet())
            chosen(offered.first { it.deviceId == "pl-5" })
        }
        pull.pull(target, connections, runService.targets(connections))
        assertEquals(listOf(AutoJs6Bundle.message("project.pull.choose.device", "Demo App")), titles)
        assertEquals("module.exports = 'two'", Files.readString(dir.resolve("lib/a.js")))

        // One target device (D15): that one, without asking.
        pull.pickDevice = { _, _, _ -> fail("asked although a target device is selected") }
        val first = devices.connection("pl-4")
        pull.pull(resolve(dir), connections, listOf(first))
        assertEquals("module.exports = 'one'", Files.readString(dir.resolve("lib/a.js")))
    }

    fun testDiffShowsTheLocalFileAgainstTheDeviceFile() = withDevices { devices, port ->
        val (_, target) = demo()
        val fake = fake("pl-6", "Diff Phone")
        val remote = device(fake)
        connect(fake, port, devices)
        val device = devices.connection("pl-6")

        val modified = RemoteChange("lib/a.js", ChangeKind.MODIFIED, "$remote/lib/a.js", 25, 0)
        val request = pull.diffRequest(target, device, modified, "module.exports = 'device'".toByteArray())
        assertEquals(AutoJs6Bundle.message("project.pull.diff.title", "lib/a.js", "Diff Phone"), request.title)
        assertEquals(listOf(AutoJs6Bundle.message("project.pull.diff.local"), "Diff Phone"), request.contentTitles)
        assertEquals("module.exports = 1", (request.contents[0] as DocumentContent).document.text)
        assertEquals("module.exports = 'device'", (request.contents[1] as DocumentContent).document.text)

        // Added on the device: nothing on the left.
        val added = RemoteChange("lib/new.js", ChangeKind.ADDED, "$remote/lib/new.js", 19, 0)
        val addedRequest = pull.diffRequest(target, device, added, "added on the device".toByteArray())
        assertInstanceOf(addedRequest.contents[0], EmptyContent::class.java)
        assertEquals("added on the device", (addedRequest.contents[1] as DocumentContent).document.text)
    }

    fun testDialogRowsAndChecks() = withDevices { devices, port ->
        val (_, target) = demo()
        val fake = fake("pl-7", "Dialog Phone")
        connect(fake, port, devices)
        val a = RemoteChange("lib/a.js", ChangeKind.MODIFIED, "/x/demo/lib/a.js", 2048, 0)
        val b = RemoteChange("lib/new.js", ChangeKind.ADDED, "/x/demo/lib/new.js", 10, 0)
        val plan = PullPlan("/x/demo", listOf(a, b), listOf("notes/local.md"), 4)
        val dialog = PullChangesDialog(project, target, devices.connection("pl-7"), plan)
        try {
            assertEquals(AutoJs6Bundle.message("project.pull.dialog.title", "Demo App", "Dialog Phone", 2), dialog.title)
            // Every change starts checked.
            assertEquals(listOf(a, b), dialog.checked())
            dialog.setChecked(a, false)
            assertEquals(listOf(b), dialog.checked())
        } finally {
            Disposer.dispose(dialog.disposable)
        }
        val row = PullChangesDialog.text(b)
        assertTrue(row, row.startsWith("lib/new.js  (" + AutoJs6Bundle.message("project.pull.dialog.added") + ", "))
        assertTrue(row, row.endsWith(", -)"))
    }

    private fun waitUntilNotified(predicate: (String) -> Boolean) {
        waitUntil("the notification") {
            notifications.any { predicate(it.content) }
        }
    }
}
