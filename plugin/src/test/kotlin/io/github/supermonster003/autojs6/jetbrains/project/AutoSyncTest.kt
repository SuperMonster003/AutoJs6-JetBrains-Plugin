package io.github.supermonster003.autojs6.jetbrains.project

import com.intellij.notification.NotificationType
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.PlatformTestUtil
import io.github.supermonster003.autojs6.devprotocol.command.ProjectCommand
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.message.MessageType
import io.github.supermonster003.autojs6.devprotocol.sync.ProjectArchive
import io.github.supermonster003.autojs6.devprotocol.sync.ProjectTooLargeException
import io.github.supermonster003.autojs6.devprotocol.testing.FakePeer
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6TargetDeviceService
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import io.github.supermonster003.autojs6.jetbrains.run.ProjectPacker
import io.github.supermonster003.autojs6.jetbrains.run.RunTestCase
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.ZipInputStream

/**
 * Save-time sync (P4.6, D9 (c), T20, T138) with editors saved for real: when it triggers (setting, project files,
 * ignored files, scripts outside projects, other files, broken `project.json`, connected target devices), the debounce,
 * the incremental project save, the status bar texts and the one notification per streak of failures.
 */
class AutoSyncTest : RunTestCase() {

    private val autoSync: AutoJs6AutoSync get() = AutoJs6AutoSync.getInstance(project)

    private val statuses: MutableList<String> = CopyOnWriteArrayList()

    /** Waits on a busy machine: saves, flushes and status texts take their time there. */
    private val LONG = 30_000L

    private lateinit var savedStatus: (String) -> Unit

    override fun setUp() {
        super.setUp()
        savedStatus = autoSync.status
        autoSync.status = { statuses += it }
        autoSync.delayMillis = AutoJs6AutoSync.DELAY_MILLIS
        autoSync.flushes.set(0)
        autoSync.syncs.set(0)
        AutoJs6ProjectSync.getInstance(project).clear()
    }

    override fun tearDown() {
        try {
            // Saves of this test still waiting must not reach the next one.
            waitUntil("the saves of this test", LONG) { autoSync.idle() }
            autoSync.status = savedStatus
            autoSync.delayMillis = AutoJs6AutoSync.DELAY_MILLIS
            FileEditorManager.getInstance(project).openFiles.forEach { FileEditorManager.getInstance(project).closeFile(it) }
        } catch (e: Throwable) {
            addSuppressedException(e)
        } finally {
            super.tearDown()
        }
    }

    private fun write(dir: Path, relative: String, text: String): Path {
        val file = dir.resolve(relative)
        Files.createDirectories(file.parent)
        Files.writeString(file, text)
        return file
    }

    private fun file(path: Path): VirtualFile = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path)!!

    /** Changes [path] in an editor and saves it, like Ctrl+S. */
    private fun edit(path: Path, text: String) {
        val file = file(path)
        myFixture.openFileInEditor(file)
        val document = FileDocumentManager.getInstance().getDocument(file)!!
        WriteCommandAction.runWriteCommandAction(project) { document.setText(text) }
        FileDocumentManager.getInstance().saveDocument(document)
    }

    /** Waits [millis] with the EDT pumped. */
    private fun pause(millis: Long) {
        val end = System.currentTimeMillis() + millis
        while (System.currentTimeMillis() < end) {
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            Thread.sleep(20)
        }
    }

    private fun demo(): Path {
        val dir = tempDir().resolve("sync-demo")
        write(dir, "project.json", """{"name": "Sync Demo", "main": "main.js", "ignore": ["build"]}""")
        write(dir, "main.js", "require('./lib/a.js')")
        write(dir, "lib/a.js", "module.exports = 1")
        write(dir, "build/out.js", "ignored")
        write(dir, "README.md", "readme")
        return dir
    }

    /** The project archives [peer] got: `override` and the names in each zip. */
    private fun archives(peer: FakePeer): List<Pair<Boolean, List<String>>> {
        val commands = peer.messages(MessageType.BYTES_COMMAND)
        waitUntil("the archive data", LONG) { peer.receivedBytes.size >= commands.size }
        return commands.mapIndexed { index, message ->
            assertEquals("save_project", message.dataObject.get("command").asString)
            val names = ArrayList<String>()
            ZipInputStream(ByteArrayInputStream(peer.receivedBytes[index])).use { input ->
                while (true) names += (input.nextEntry ?: break).name
            }
            message.dataObject.get("override").asBoolean to names.sorted()
        }
    }

    fun testProjectFilesSaveTheProjectOnceAfterTheLastSave() = withDevices({ autoSyncOnSave = true }) { devices, port ->
        val dir = demo()
        val peer = connect(fake("as-1", "Sync Phone"), port, devices)
        autoSync.delayMillis = 5_000

        // Two files saved in a row: one project save, after the last one.
        val start = System.currentTimeMillis()
        edit(dir.resolve("main.js"), "require('./lib/a.js'); toast(1)")
        edit(dir.resolve("lib/a.js"), "module.exports = 2")
        val inTime = System.currentTimeMillis() - start < autoSync.delayMillis
        waitUntil("the saves", LONG) { autoSync.idle() }
        waitUntil("the project saves", LONG) { peer.messages(MessageType.BYTES_COMMAND).size == autoSync.syncs.get() }
        // The first save of a connection carries every file the project does not ignore.
        val all = true to listOf("README.md", "lib/a.js", "main.js", "project.json")
        val archives = archives(peer)
        if (inTime) assertEquals(1, autoSync.flushes.get())
        if (inTime || archives.size == 1) {
            assertEquals(listOf(all), archives)
        } else {
            // Too busy to save twice within the delay: the second file came in a save of its own.
            assertEquals(listOf(all, false to listOf("lib/a.js")), archives)
        }
        waitUntil("the status text", LONG) { statuses.size == autoSync.syncs.get() }
        assertEquals(AutoJs6Bundle.message("project.autosync.status.project", "Sync Demo", "Sync Phone"), statuses.last())
        // Saving to the device after saving reports in the status bar only.
        assertEquals(emptyList<String>(), notifications.map { it.content }.filter { "Sync Demo" in it })
        // Project files are not also sent as scripts.
        assertTrue(commands(peer, "save").isEmpty())

        // Then only the changed file.
        val before = peer.messages(MessageType.BYTES_COMMAND).size
        edit(dir.resolve("lib/a.js"), "module.exports = 3")
        waitUntil("one more project save", LONG) { peer.messages(MessageType.BYTES_COMMAND).size == before + 1 }
        assertEquals(false to listOf("lib/a.js"), archives(peer)[before])
    }

    fun testDebounceStartsAgainWithEachSave() = withDevices({ autoSyncOnSave = true }) { devices, port ->
        val dir = demo()
        val peer = connect(fake("as-2", "Sync Phone"), port, devices)
        val delay = 4_000L
        autoSync.delayMillis = delay
        // A save happens within edit(): after the time taken before it, before the time taken after it.
        val beforeFirst = System.currentTimeMillis()
        edit(dir.resolve("main.js"), "toast(1)")
        val afterFirst = System.currentTimeMillis()
        pause(1_000)
        if (System.currentTimeMillis() < beforeFirst + delay) assertEquals(0, autoSync.flushes.get())
        val beforeSecond = System.currentTimeMillis()
        edit(dir.resolve("main.js"), "toast(2)")
        val afterSecond = System.currentTimeMillis()
        if (afterSecond >= beforeFirst + delay) {
            // Too busy to save twice within the delay: the restart cannot be seen.
            waitUntil("the project save", LONG) { peer.messages(MessageType.BYTES_COMMAND).isNotEmpty() }
            return@withDevices
        }
        // Past the delay of the first save, within the delay of the second: still waiting.
        pause(afterFirst + delay + 500 - System.currentTimeMillis())
        if (System.currentTimeMillis() < beforeSecond + delay) assertEquals(0, autoSync.flushes.get())
        waitUntil("the project save", LONG) { peer.messages(MessageType.BYTES_COMMAND).isNotEmpty() }
        assertTrue("not before the delay of the second save", System.currentTimeMillis() >= beforeSecond + delay)
        assertEquals(1, autoSync.flushes.get())
    }

    fun testScriptsOutsideProjectsAreSavedToTheDevice() = withDevices({ autoSyncOnSave = true }) { devices, port ->
        val dir = tempDir()
        val tool = write(dir, "tool.js", "toast('a')")
        val peer = connect(fake("as-3", "Sync Phone"), port, devices)
        edit(tool, "toast('b')")
        waitUntil("the script save", LONG) { commands(peer, "save").isNotEmpty() }
        val save = commands(peer, "save").single().dataObject
        assertEquals("tool.js", save.get("name").asString)
        assertEquals("toast('b')", save.get("script").asString)
        waitUntil("the status text", LONG) { statuses.isNotEmpty() }
        assertEquals(AutoJs6Bundle.message("project.autosync.status.scripts", "tool.js", "Sync Phone"), statuses.last())

        val second = write(dir, "other.lua", "print(1)")
        autoSync.delayMillis = 5_000
        val start = System.currentTimeMillis()
        edit(tool, "toast('c')")
        edit(second, "print(2)")
        val inTime = System.currentTimeMillis() - start < autoSync.delayMillis
        waitUntil("the saves", LONG) { autoSync.idle() }
        waitUntil("two more saves", LONG) { commands(peer, "save").size == 3 }
        waitUntil("the status texts", LONG) { statuses.size == autoSync.syncs.get() }
        if (inTime || statuses.size == 2) {
            assertEquals(2, statuses.size)
            val two = AutoJs6Bundle.message("project.autosync.files", 2)
            assertEquals(AutoJs6Bundle.message("project.autosync.status.scripts", two, "Sync Phone"), statuses.last())
        } else {
            // Too busy to save twice within the delay: one status text per file.
            assertEquals(AutoJs6Bundle.message("project.autosync.status.scripts", "other.lua", "Sync Phone"), statuses.last())
        }
        assertTrue(peer.messages(MessageType.BYTES_COMMAND).isEmpty())
    }

    fun testFilesThatAreNotSent() = withDevices({ autoSyncOnSave = true }) { devices, port ->
        val dir = demo()
        val outside = tempDir()
        val notes = write(outside, "notes.txt", "text")
        val broken = tempDir().resolve("broken")
        write(broken, "project.json", "{ not json")
        val brokenScript = write(broken, "main.js", "toast(1)")
        val peer = connect(fake("as-4", "Sync Phone"), port, devices)

        // An ignored file of a project, a file that is no script, a script below a broken project.json.
        edit(dir.resolve("build/out.js"), "still ignored")
        edit(notes, "more text")
        edit(brokenScript, "toast(2)")
        // On a busy machine the three saves may take more than one flush; none of them may send anything.
        waitUntil("the flushes", LONG) { autoSync.idle() }
        assertEquals(0, autoSync.syncs.get())
        assertTrue(peer.messages(MessageType.BYTES_COMMAND).isEmpty())
        assertTrue(commands(peer, "save").isEmpty())
        assertTrue(statuses.isEmpty())

        // The plan behind it; a project.json of another tool does not make a project.
        val nx = tempDir().resolve("nx")
        write(nx, "project.json", """{"targets": {}}""")
        val nxScript = write(nx, "index.ts", "export {}")
        val plan = autoSync.plan(listOf(file(dir.resolve("main.js")), file(dir.resolve("lib/a.js")), file(nxScript), file(notes), file(brokenScript)))
        assertEquals(listOf("Sync Demo"), plan.projects.map { it.name })
        assertEquals(listOf(file(nxScript)), plan.scripts)
    }

    fun testNothingWithoutTheSettingOrADevice() {
        withDevices { devices, port ->
            // Off by default.
            val dir = demo()
            val peer = connect(fake("as-5", "Sync Phone"), port, devices)
            edit(dir.resolve("main.js"), "toast(1)")
            pause(autoSync.delayMillis + 300)
            assertEquals(0, autoSync.flushes.get())
            assertTrue(peer.messages(MessageType.BYTES_COMMAND).isEmpty())
        }
        withDevices({ autoSyncOnSave = true }) { _, _ ->
            // On, but nothing connected.
            val dir = demo()
            edit(dir.resolve("main.js"), "toast(2)")
            waitUntil("the flush", LONG) { autoSync.idle() }
            assertEquals(1, autoSync.flushes.get())
            assertEquals(0, autoSync.syncs.get())
            assertTrue(statuses.isEmpty())
            assertEquals(emptyList<String>(), notifications.map { it.content }.filter { "Sync Demo" in it })
        }
    }

    fun testOnlyTheTargetDevice() = withDevices({ autoSyncOnSave = true }) { devices, port ->
        val dir = demo()
        val one = connect(fake("as-6", "Phone One"), port, devices)
        val two = connect(fake("as-7", "Phone Two"), port, devices)
        AutoJs6TargetDeviceService.getInstance(project).select(devices.connection("as-7"))
        edit(dir.resolve("main.js"), "toast(1)")
        waitUntil("the project save", LONG) { two.messages(MessageType.BYTES_COMMAND).isNotEmpty() }
        // The status text follows on the EDT once the save is done, later on a busy machine.
        waitUntil("the status text", LONG) { statuses.isNotEmpty() }
        pause(300)
        assertTrue(one.messages(MessageType.BYTES_COMMAND).isEmpty())
        assertEquals(AutoJs6Bundle.message("project.autosync.status.project", "Sync Demo", "Phone Two"), statuses.last())

        // No target selected: every connected device.
        AutoJs6TargetDeviceService.getInstance(project).select(null)
        edit(dir.resolve("main.js"), "toast(2)")
        waitUntil("both devices", LONG) { one.messages(MessageType.BYTES_COMMAND).size == 1 && two.messages(MessageType.BYTES_COMMAND).size == 2 }
        waitUntil("the status text for two devices", LONG) { statuses.size == 2 }
        assertEquals(
            AutoJs6Bundle.message("project.autosync.status.project", "Sync Demo", AutoJs6Bundle.message("project.notify.devices", 2)),
            statuses.last(),
        )
    }

    fun testFailuresAreNotifiedOnceUntilASyncWorks() = withDevices({ autoSyncOnSave = true }) { devices, port ->
        val dir = demo()
        val peer = connect(fake("as-8", "Sync Phone"), port, devices)
        val tooLarge = object : ProjectPacker {
            override fun pack(command: ProjectCommand, target: DeviceConnection, project: AutoJs6Project, full: Boolean): ProjectArchive =
                throw ProjectTooLargeException(200L * 1024 * 1024)
        }
        val reason = AutoJs6Bundle.message("run.project.failed", "Sync Demo", runService.projectFailure(ProjectTooLargeException(200L * 1024 * 1024)))
        val failed = AutoJs6Bundle.message("project.autosync.failed", reason)
        fun failures() = notifications.count { it.content == failed }

        runService.projectPacker = tooLarge
        edit(dir.resolve("main.js"), "toast(1)")
        waitUntil("the notification", LONG) { failures() == 1 }
        assertEquals(NotificationType.ERROR, notifications.first { it.content == failed }.type)
        waitUntil("the status text", LONG) { statuses.isNotEmpty() }
        assertEquals(AutoJs6Bundle.message("project.autosync.status.failed", reason), statuses.last())

        // Failing again: the status bar only.
        edit(dir.resolve("main.js"), "toast(2)")
        waitUntil("the second status text", LONG) { statuses.size == 2 }
        assertEquals(1, failures())

        // Working again, then failing again: notified again.
        runService.projectPacker = null
        edit(dir.resolve("main.js"), "toast(3)")
        waitUntil("the project save", LONG) { peer.messages(MessageType.BYTES_COMMAND).isNotEmpty() }
        waitUntil("the third status text", LONG) { statuses.size == 3 }
        assertEquals(AutoJs6Bundle.message("project.autosync.status.project", "Sync Demo", "Sync Phone"), statuses.last())
        runService.projectPacker = tooLarge
        edit(dir.resolve("main.js"), "toast(4)")
        waitUntil("a second notification", LONG) { failures() == 2 }
    }
}
