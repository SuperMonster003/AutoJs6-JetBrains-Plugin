package io.github.supermonster003.autojs6.jetbrains.project

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import io.github.supermonster003.autojs6.devprotocol.command.ProjectCommand
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.message.Message
import io.github.supermonster003.autojs6.devprotocol.message.MessageType
import io.github.supermonster003.autojs6.devprotocol.sync.ChangeKind
import io.github.supermonster003.autojs6.devprotocol.sync.ProjectArchive
import io.github.supermonster003.autojs6.devprotocol.sync.ProjectTooLargeException
import io.github.supermonster003.autojs6.devprotocol.sync.RemoteChange
import io.github.supermonster003.autojs6.devprotocol.testing.FakeAutoJs6
import io.github.supermonster003.autojs6.devprotocol.testing.FakeFileSystem
import io.github.supermonster003.autojs6.devprotocol.testing.FakePeer
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.project.AutoJs6ProjectService.DeviceFile
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6DeviceService
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import io.github.supermonster003.autojs6.jetbrains.run.ProjectPacker
import io.github.supermonster003.autojs6.jetbrains.run.RunTestCase
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections
import java.util.zip.ZipInputStream

/**
 * Run, save, resync and rerun of a project (P4.3, P4.4) against fake devices: incremental archives, deleted files,
 * the manifests per connection and per device folder (T132), the confirmation of a resync and the files only the device
 * folder has (Q81 = B).
 */
class ProjectSyncTest : RunTestCase() {

    private val service: AutoJs6ProjectService get() = AutoJs6ProjectService.getInstance(project)

    private val sync: AutoJs6ProjectSync get() = AutoJs6ProjectSync.getInstance(project)

    private lateinit var savedConfirm: (AutoJs6Project) -> Boolean

    private lateinit var savedChoose: (AutoJs6Project, List<DeviceFile>) -> List<DeviceFile>?

    override fun setUp() {
        super.setUp()
        savedConfirm = service.confirmResync
        savedChoose = service.chooseExtraFiles
        // A list nobody expects fails the test instead of opening a dialog.
        service.chooseExtraFiles = { _, files -> throw AssertionError("Unexpected device-only files ${paths(files)}") }
        service.background = false
        sync.clear()
    }

    override fun tearDown() {
        try {
            service.background = true
            service.confirmResync = savedConfirm
            service.chooseExtraFiles = savedChoose
            service.rerunDelayMillis = 1000
            sync.clear()
        } catch (e: Throwable) {
            addSuppressedException(e)
        } finally {
            super.tearDown()
        }
    }

    /** One `bytes_command` as the device got it, with the names in its zip. */
    private class Sent(val command: String, val override: Boolean, val deleted: List<String>, val files: List<String>)

    private fun sent(peer: FakePeer, count: Int): List<Sent> {
        waitUntil("$count project archives") { peer.messages(MessageType.BYTES_COMMAND).size >= count && peer.receivedBytes.size >= count }
        val commands = peer.messages(MessageType.BYTES_COMMAND)
        assertEquals(count, commands.size)
        return commands.mapIndexed { index, message -> parse(message, peer.receivedBytes[index]) }
    }

    private fun parse(message: Message, zip: ByteArray): Sent {
        val data = message.dataObject
        val names = ArrayList<String>()
        ZipInputStream(ByteArrayInputStream(zip)).use { input ->
            while (true) names += (input.nextEntry ?: break).name
        }
        return Sent(
            data.get("command").asString,
            data.get("override").asBoolean,
            data.getAsJsonArray("deletedFiles").map { it.asString },
            names.sorted(),
        )
    }

    private fun demo(name: String = "demo"): Pair<Path, AutoJs6Project> {
        val dir = tempDir().resolve(name)
        write(dir, "project.json", """{"name": "Demo App", "main": "main.js", "ignore": ["build"]}""")
        write(dir, "main.js", "require('./lib/a.js')")
        write(dir, "lib/a.js", "module.exports = 1")
        write(dir, "lib/b.js", "module.exports = 2")
        write(dir, "build/out.js", "ignored")
        return dir to resolve(dir)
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

    private fun AutoJs6DeviceService.attached(id: String): DeviceConnection = connections.first { it.deviceId == id && it.isAttached }

    private val allFiles = listOf("lib/a.js", "lib/b.js", "main.js", "project.json")

    fun testRunAndSaveSendOnlyChangesAndDeletedFiles() = withDevices { devices, port ->
        val (dir, target) = demo()
        val peer = connect(fake("ps-1", "Project Phone"), port, devices)
        val device = devices.attached("ps-1")

        service.runProject(target, listOf(device))
        val first = sent(peer, 1).last()
        assertEquals("run_project", first.command)
        // The first command of a connection carries every file that is not ignored.
        assertTrue(first.override)
        assertEquals(allFiles, first.files)
        assertEquals(emptyList<String>(), first.deleted)
        val bytes = peer.messages(MessageType.BYTES_COMMAND).first().dataObject
        assertEquals(target.id, bytes.get("id").asString)
        assertEquals("demo", bytes.get("name").asString)

        write(dir, "lib/a.js", "module.exports = 'changed'")
        service.saveProject(resolve(dir), listOf(device))
        val second = sent(peer, 2).last()
        assertEquals("save_project", second.command)
        assertFalse(second.override)
        assertEquals(listOf("lib/a.js"), second.files)
        assertEquals(emptyList<String>(), second.deleted)

        Files.delete(dir.resolve("lib/b.js"))
        service.saveProject(resolve(dir), listOf(device))
        val third = sent(peer, 3).last()
        assertFalse(third.override)
        assertEquals(emptyList<String>(), third.files)
        assertEquals(listOf("lib/b.js"), third.deleted)
        awaitNotification(AutoJs6Bundle.message("project.notify.saved", "Demo App", "Project Phone", 0, 1))

        // Ignored files never take part, changed or not.
        write(dir, "build/out.js", "still ignored, longer now")
        service.runProject(resolve(dir), listOf(device))
        val fourth = sent(peer, 4).last()
        assertEquals(emptyList<String>(), fourth.files)
        assertEquals(emptyList<String>(), fourth.deleted)
    }

    fun testUnsavedEditorsOfTheProjectAreSavedFirst() = withDevices { devices, port ->
        val (dir, target) = demo()
        val outside = tempDir().resolve("outside.js")
        Files.writeString(outside, "toast(1)")
        val peer = connect(fake("ps-6", "Project Phone"), port, devices)
        val device = devices.attached("ps-6")
        service.saveProject(target, listOf(device))
        sent(peer, 1)

        val manager = FileDocumentManager.getInstance()
        val main = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(dir.resolve("main.js"))!!
        val other = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(outside)!!
        WriteCommandAction.runWriteCommandAction(project) {
            manager.getDocument(main)!!.setText("toast('edited')")
            manager.getDocument(other)!!.setText("toast(2)")
        }
        service.saveProject(resolve(dir), listOf(device))
        assertEquals(listOf("main.js"), sent(peer, 2).last().files)
        assertEquals("toast('edited')", Files.readString(dir.resolve("main.js")))
        // Editors of other files stay unsaved.
        assertTrue(manager.isFileModified(other))
        assertEquals("toast(1)", Files.readString(outside))
        WriteCommandAction.runWriteCommandAction(project) { manager.getDocument(other)!!.setText("toast(1)") }
        manager.saveAllDocuments()
    }

    fun testDeletionsReachTheDeviceFolderOnALaterConnection() = withDevices { devices, port ->
        val (dir, target) = demo()
        val phone = fake("ps-2", "Folder Phone")
        val firstPeer = connect(phone, port, devices)
        service.saveProject(target, listOf(devices.attached("ps-2")))
        assertEquals(allFiles, sent(firstPeer, 1).last().files)
        assertEquals(allFiles.toSet(), sync.folderManifest("ps-2", target.id).entries.keys)

        firstPeer.sendBye("user")
        waitUntil("the first connection to close") { devices.connections.none { it.deviceId == "ps-2" && it.isAttached } }
        // Deleted while no device was connected.
        Files.delete(dir.resolve("lib/b.js"))

        val secondPeer = phone.connect("127.0.0.1", port)
        waitUntil("the second connection") { devices.connections.any { it.deviceId == "ps-2" && it.isAttached } }
        service.saveProject(resolve(dir), listOf(devices.attached("ps-2")))
        val save = sent(secondPeer, 1).last()
        // A new connection: AutoJs6 may have restarted and emptied its project cache, so everything again ...
        assertTrue(save.override)
        assertEquals(listOf("lib/a.js", "main.js", "project.json"), save.files)
        // ... and the device folder still has the file deleted offline.
        assertEquals(listOf("lib/b.js"), save.deleted)
        assertEquals(setOf("lib/a.js", "main.js", "project.json"), sync.folderManifest("ps-2", target.id).entries.keys)

        // The folder manifests survive an IDE restart (workspace file).
        val restored = AutoJs6ProjectSync().apply { loadState(sync.state) }
        assertEquals(sync.folderManifest("ps-2", target.id), restored.folderManifest("ps-2", target.id))
        assertEquals(1, restored.state.folders.size)
    }

    fun testResyncAsksFirstAndSendsEverything() = withDevices { devices, port ->
        val (dir, target) = demo()
        val peer = connect(fake("ps-3", "Resync Phone"), port, devices)
        val device = devices.attached("ps-3")
        service.saveProject(target, listOf(device))
        sent(peer, 1)

        val asked = ArrayList<String>()
        service.confirmResync = { asked += it.name; false }
        service.resyncProject(target, listOf(device), confirm = true)
        assertEquals(listOf("Demo App"), asked)

        Files.delete(dir.resolve("lib/b.js"))
        service.confirmResync = { asked += it.name; true }
        service.resyncProject(resolve(dir), listOf(device), confirm = true)
        assertEquals(listOf("Demo App", "Demo App"), asked)
        // Declined: nothing went out; confirmed: the whole project, deleted files included.
        val resync = sent(peer, 2).last()
        assertEquals("save_project", resync.command)
        assertTrue(resync.override)
        assertEquals(listOf("lib/a.js", "main.js", "project.json"), resync.files)
        assertEquals(listOf("lib/b.js"), resync.deleted)
        awaitNotification(AutoJs6Bundle.message("project.notify.saved.full", "Demo App", "Resync Phone", 3, 1))

        // Afterwards the manifests start from the resync.
        service.saveProject(resolve(dir), listOf(device))
        val next = sent(peer, 3).last()
        assertFalse(next.override)
        assertEquals(emptyList<String>(), next.files)
        assertEquals(emptyList<String>(), next.deleted)

        // Without confirmation (P6 calls), nothing is asked.
        service.resyncProject(resolve(dir), listOf(device), confirm = false)
        assertTrue(sent(peer, 4).last().override)
        assertEquals(2, asked.size)
    }

    /** The project as saved on [fake] earlier (other contents), an ignored file and [extra] files only the device has. */
    private fun deviceCopy(fake: FakeAutoJs6, vararg extra: String): String {
        val remote = fake.fs.workingDir + "/demo"
        allFiles.forEach { fake.fs.writeText("$remote/$it", "old") }
        fake.fs.writeText("$remote/build/x.js", "ignored")
        extra.forEach { fake.fs.writeText("$remote/$it", "made on the device") }
        return remote
    }

    private fun paths(files: List<DeviceFile>): List<String> = files.map { it.change.relativePath }

    private fun waitUntilNotified(predicate: (String) -> Boolean) {
        waitUntil("the notification") { notifications.any { predicate(it.content) } }
    }

    fun testResyncListsDeviceOnlyFilesAndDeletesTheCheckedOnes() = withDevices { devices, port ->
        val (dir, target) = demo()
        val fake = fake("ps-6", "Extra Phone")
        val remote = deviceCopy(fake, "data.txt", "logs/run.log")
        val deletes = Collections.synchronizedList(ArrayList<String>())
        fake.behavior.requestHook = { method, params ->
            if (method == "fs.delete") deletes += params.get("path").asString
            null
        }
        val peer = connect(fake, port, devices)
        val device = devices.attached("ps-6")
        service.confirmResync = { true }
        val shown = ArrayList<List<String>>()

        // Cancel in the list: the resync is cancelled, nothing is sent or deleted.
        service.chooseExtraFiles = { _, files -> shown += paths(files); null }
        service.resyncProject(target, listOf(device), confirm = true)
        // Ignored files and files the local project has are not listed.
        assertEquals(listOf(listOf("data.txt", "logs/run.log")), shown)
        assertTrue(peer.messages(MessageType.BYTES_COMMAND).isEmpty())

        // One checked: deleted once the project arrived; the other one and the ignored file stay.
        service.chooseExtraFiles = { _, files -> shown += paths(files); files.filter { it.change.relativePath == "data.txt" } }
        service.resyncProject(target, listOf(device), confirm = true)
        val resync = sent(peer, 1).last()
        assertTrue(resync.override)
        assertEquals(allFiles, resync.files)
        assertEquals(listOf("$remote/data.txt"), deletes)
        assertFalse(fake.fs.exists("$remote/data.txt"))
        assertTrue(fake.fs.exists("$remote/logs/run.log"))
        assertTrue(fake.fs.exists("$remote/build/x.js"))
        val extras = AutoJs6Bundle.message("project.notify.extras.deleted", 1)
        waitUntilNotified { it.contains("Demo App") && it.endsWith(" $extras") }

        // Nothing checked: every file is kept.
        service.chooseExtraFiles = { _, files -> shown += paths(files); emptyList() }
        service.resyncProject(resolve(dir), listOf(device), confirm = true)
        sent(peer, 2)
        assertEquals(listOf("logs/run.log"), shown.last())
        assertEquals(1, deletes.size)
        assertTrue(fake.fs.exists("$remote/logs/run.log"))

        // A local file of that name since the list (T176) is sent, not deleted.
        service.chooseExtraFiles = { _, files -> write(dir, "logs/run.log", "local now"); files }
        service.resyncProject(resolve(dir), listOf(device), confirm = true)
        sent(peer, 3)
        assertEquals(1, deletes.size)

        // Without confirmation (P6 calls) nothing is compared or deleted.
        Files.delete(dir.resolve("logs/run.log"))
        service.chooseExtraFiles = { _, files -> throw AssertionError("Unexpected list ${paths(files)}") }
        service.resyncProject(resolve(dir), listOf(device), confirm = false)
        assertTrue(sent(peer, 4).last().override)
        assertEquals(1, deletes.size)
    }

    fun testResyncGoesOnWhenTheDeviceFilesCannotBeListed() = withDevices { devices, port ->
        val (_, target) = demo()
        val fake = fake("ps-7", "Listing Phone")
        val remote = deviceCopy(fake, "data.txt")
        fake.behavior.requestHook = { method, _ -> if (method == "fs.list") throw FakeFileSystem.FsError("Permission denied") else null }
        val peer = connect(fake, port, devices)
        service.confirmResync = { true }
        service.resyncProject(target, listOf(devices.attached("ps-7")), confirm = true)
        assertTrue(sent(peer, 1).last().override)
        awaitNotification(AutoJs6Bundle.message("project.resync.compare.failed", "Listing Phone"))
        assertTrue(fake.fs.exists("$remote/data.txt"))
    }

    fun testResyncReportsDeviceOnlyFilesThatCannotBeDeleted() = withDevices { devices, port ->
        val (_, target) = demo()
        val fake = fake("ps-8", "Locked Phone")
        val remote = deviceCopy(fake, "a.txt", "b.txt")
        fake.behavior.requestHook = { method, params ->
            if (method == "fs.delete" && params.get("path").asString.endsWith("/a.txt")) throw FakeFileSystem.FsError("Permission denied") else null
        }
        val peer = connect(fake, port, devices)
        service.confirmResync = { true }
        service.chooseExtraFiles = { _, files -> files }
        var outcome: AutoJs6ProjectService.Outcome? = null
        service.resyncProject(target, listOf(devices.attached("ps-8")), confirm = true) { outcome = it }
        sent(peer, 1)
        assertTrue(fake.fs.exists("$remote/a.txt"))
        assertFalse(fake.fs.exists("$remote/b.txt"))
        assertEquals(listOf("b.txt"), outcome!!.deletedExtras.values.single())
        assertEquals(listOf("a.txt"), outcome!!.failedExtras.values.single())
        val prefix = AutoJs6Bundle.message("project.notify.extras.failed", 1, "Locked Phone", "")
        waitUntilNotified { it.startsWith(prefix) && it.contains("Permission denied") }
        waitUntilNotified { it.endsWith(" " + AutoJs6Bundle.message("project.notify.extras.deleted", 1)) }
    }

    fun testExtraFilesDialogStartsUnchecked() = withDevices { devices, port ->
        val (_, target) = demo()
        connect(fake("ps-9", "Dialog Phone"), port, devices)
        val device = devices.attached("ps-9")
        val a = DeviceFile(device, RemoteChange("data.txt", ChangeKind.ADDED, "/x/demo/data.txt", 2048, 0))
        val b = DeviceFile(device, RemoteChange("logs/run.log", ChangeKind.ADDED, "/x/demo/logs/run.log", 10, 0))
        val dialog = ResyncExtraFilesDialog(project, target, listOf(a, b))
        try {
            assertEquals(AutoJs6Bundle.message("project.resync.extra.title", "Demo App", 2), dialog.title)
            // Q95: nothing is deleted unless checked.
            assertEquals(emptyList<DeviceFile>(), dialog.checked())
            assertEquals(AutoJs6Bundle.message("project.resync.extra.keep"), dialog.summaryText)
            dialog.setChecked(b, true)
            assertEquals(listOf(b), dialog.checked())
            assertEquals(AutoJs6Bundle.message("project.resync.extra.delete", 1), dialog.summaryText)
        } finally {
            Disposer.dispose(dialog.disposable)
        }
        val row = ResyncExtraFilesDialog.text(a, withDevice = false)
        assertTrue(row, row.startsWith("data.txt  ("))
        assertTrue(row, row.endsWith(", -)"))
        assertTrue(ResyncExtraFilesDialog.text(a, withDevice = true).startsWith("data.txt  (Dialog Phone, "))
    }

    fun testRerunStopsAllThenRunsTheProject() = withDevices { devices, port ->
        val (_, target) = demo()
        val peer = connect(fake("ps-4", "Rerun Phone"), port, devices)
        service.rerunDelayMillis = 0
        service.rerunProject(target, listOf(devices.attached("ps-4")))
        awaitCommand(peer, "stopAll")
        val run = sent(peer, 1).last()
        assertEquals("run_project", run.command)
        val stopAt = peer.received.indexOfFirst { it.type == "command" && it.dataObject.get("command")?.asString == "stopAll" }
        val runAt = peer.received.indexOfFirst { it.type == MessageType.BYTES_COMMAND }
        assertTrue("stopAll comes first", stopAt in 0 until runAt)
    }

    fun testFailureIsReportedOnceAndOtherDevicesAreSkipped() = withDevices { devices, port ->
        val (dir, _) = demo()
        val peer = connect(fake("ps-5", "Phone One"), port, devices)
        val other = connect(fake("ps-6", "Phone Two"), port, devices)
        // Larger than one frame can carry.
        runService.projectPacker = object : ProjectPacker {
            override fun pack(command: ProjectCommand, target: DeviceConnection, project: AutoJs6Project, full: Boolean): ProjectArchive =
                throw ProjectTooLargeException(200L * 1024 * 1024)
        }
        var outcome: AutoJs6ProjectService.Outcome? = null
        service.saveProject(resolve(dir), listOf(devices.attached("ps-5"), devices.attached("ps-6"))) { outcome = it }
        assertNotNull(outcome!!.error)
        assertEquals(emptyList<DeviceConnection>(), outcome!!.sent)
        val reason = AutoJs6Bundle.message("run.project.too.large", 200) + ". " + AutoJs6Bundle.message("project.error.too.large.hint")
        awaitNotification(AutoJs6Bundle.message("run.project.failed", "Demo App", reason))
        assertEquals(1, notifications.count { it.content.startsWith(AutoJs6Bundle.message("run.project.failed", "Demo App", "")) })
        assertEquals(0, peer.messages(MessageType.BYTES_COMMAND).size + other.messages(MessageType.BYTES_COMMAND).size)
    }
}
