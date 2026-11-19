package io.github.supermonster003.autojs6.jetbrains.run

import com.intellij.notification.NotificationType
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import io.github.supermonster003.autojs6.devprotocol.command.ProjectCommand
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.message.MessageType
import io.github.supermonster003.autojs6.devprotocol.sync.ProjectArchive
import io.github.supermonster003.autojs6.devprotocol.sync.ProjectTooLargeException
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import io.github.supermonster003.autojs6.jetbrains.project.AutoJs6Project
import io.github.supermonster003.autojs6.jetbrains.run.AutoJs6RunProcessHandler.Status
import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections
import java.util.Locale

/**
 * P3.3 against fake devices: a run session ends with the script (`script.lifecycle`), right after the send without it,
 * on stop (v1 `stop`), on a failed start or a script error, and when the device disconnects; project runs send the
 * archive of the packer.
 */
class RunSessionTest : RunTestCase() {

    private fun session(request: RunRequest, vararg targets: DeviceConnection): AutoJs6RunProcessHandler =
        AutoJs6RunProcessHandler(request, targets.toList(), runService)

    private fun script(name: String = "main.js", text: String = "toast(1)"): VirtualFile = myFixture.addFileToProject(name, text).virtualFile

    /** Status changes of [handler] as they happen. */
    private fun record(handler: AutoJs6RunProcessHandler): List<List<Status>> {
        val seen = Collections.synchronizedList(ArrayList<List<Status>>())
        handler.addStatusListener { seen += handler.targets.map { it.status } }
        return seen
    }

    private fun AutoJs6RunProcessHandler.awaitEnd(): Int {
        waitUntil("the run of $name to end") { isProcessTerminated }
        return exitCode!!
    }

    fun testLifecycleRunEndsWithTheScript() = withDevices { devices, port ->
        val peer = connect(fake("ses-1", "Lifecycle Phone", lifecycle = true) { scriptRunMillis = 300L }, port, devices)
        val connection = devices.connection("ses-1")
        assertTrue(connection.supportsScriptLifecycle)
        val file = script()
        val handler = session(RunRequest.Script(file), connection)
        val seen = record(handler)
        handler.startNotify()
        assertFalse(handler.isProcessTerminated)

        assertEquals(0, handler.awaitEnd())
        val target = handler.targets.single()
        assertEquals(Status.FINISHED, target.status)
        assertTrue(target.started)
        assertNotNull(target.executionId)
        assertTrue((target.durationMs ?: -1) >= 0)
        assertTrue(seen.toString(), seen.map { it.single() }.containsAll(listOf(Status.STARTING, Status.RUNNING, Status.FINISHED)))
        assertEquals(ScriptSources.scriptId(file), awaitCommand(peer, "run").dataObject.get("id").asString)
        assertEquals(
            AutoJs6Bundle.message("run.status.finished.in", String.format(Locale.ROOT, "%.1f", target.durationMs!! / 1000.0)),
            AutoJs6RunStatusView.statusText(target),
        )
    }

    fun testWithoutLifecycleTheRunEndsOnceSent() = withDevices { devices, port ->
        val peer = connect(fake("ses-2", "Old Phone"), port, devices)
        val connection = devices.connection("ses-2")
        assertFalse(connection.supportsScriptLifecycle)
        val handler = session(RunRequest.Script(script()), connection)
        handler.startNotify()
        assertEquals(0, handler.awaitEnd())
        assertEquals(Status.SENT, handler.targets.single().status)
        assertEquals(AutoJs6Bundle.message("run.status.sent"), AutoJs6RunStatusView.statusText(handler.targets.single()))
        awaitCommand(peer, "run")
    }

    fun testStopSendsStopAndEndsTheRun() = withDevices { devices, port ->
        val peer = connect(fake("ses-3", "Busy Phone", lifecycle = true), port, devices)
        val file = script("loop.js", "setInterval(() => {}, 1000)")
        val handler = session(RunRequest.Script(file), devices.connection("ses-3"))
        handler.startNotify()
        waitUntil("the script to run") { handler.targets.single().status == Status.RUNNING }
        assertEquals(1, peer.runningScripts.size)

        handler.destroyProcess()
        assertEquals(0, handler.awaitEnd())
        assertEquals(Status.STOPPED, handler.targets.single().status)
        assertEquals(ScriptSources.scriptId(file), awaitCommand(peer, "stop").dataObject.get("id").asString)
        waitUntil("the device to stop the script") { peer.runningScripts.isEmpty() }
        assertEquals(AutoJs6Bundle.message("run.status.stopped"), AutoJs6RunStatusView.statusText(handler.targets.single()))
    }

    fun testFailuresAndDisconnectsEndWithExitCodeOne() = withDevices { devices, port ->
        connect(fake("ses-4", "Broken Phone", lifecycle = true) { scriptStartFails = true }, port, devices)
        connect(fake("ses-5", "Error Phone", lifecycle = true) { scriptRunMillis = 100L; scriptError = "Error: boom\n    at main.js:1" }, port, devices)
        val leaving = connect(fake("ses-6", "Leaving Phone", lifecycle = true), port, devices)
        val file = script()

        val notStarted = session(RunRequest.Script(file), devices.connection("ses-4"))
        notStarted.startNotify()
        assertEquals(1, notStarted.awaitEnd())
        notStarted.targets.single().let {
            assertEquals(Status.FAILED, it.status)
            assertFalse(it.started)
            assertEquals(AutoJs6Bundle.message("run.status.not.started", "Failed to start script"), AutoJs6RunStatusView.statusText(it))
        }

        val failed = session(RunRequest.Script(file), devices.connection("ses-5"))
        failed.startNotify()
        assertEquals(1, failed.awaitEnd())
        failed.targets.single().let {
            assertEquals(Status.FAILED, it.status)
            assertTrue(it.started)
            assertEquals(AutoJs6Bundle.message("run.status.failed", "Error: boom"), AutoJs6RunStatusView.statusText(it))
        }

        val disconnected = session(RunRequest.Script(file), devices.connection("ses-6"))
        disconnected.startNotify()
        waitUntil("the script to run") { disconnected.targets.single().status == Status.RUNNING }
        leaving.sendBye("user")
        assertEquals(1, disconnected.awaitEnd())
        assertEquals(Status.DISCONNECTED, disconnected.targets.single().status)
    }

    fun testDevicesEndOneByOne() = withDevices { devices, port ->
        connect(fake("ses-7", "Fast Phone", lifecycle = true) { scriptRunMillis = 50L }, port, devices)
        val slow = connect(fake("ses-8", "Slow Phone", lifecycle = true), port, devices)
        val handler = session(RunRequest.Script(script()), devices.connection("ses-7"), devices.connection("ses-8"))
        handler.startNotify()
        waitUntil("the fast device to finish") { handler.targets[0].status == Status.FINISHED }
        waitUntil("the slow device to run") { handler.targets[1].status == Status.RUNNING }
        assertFalse(handler.isProcessTerminated)
        slow.sendBye("user")
        assertEquals(1, handler.awaitEnd())
        assertEquals(listOf(Status.FINISHED, Status.DISCONNECTED), handler.targets.map { it.status })
    }

    fun testProjectRunSendsTheArchiveOfThePacker() = withDevices { devices, port ->
        val dir: Path = tempDir().resolve("demo").also { Files.createDirectories(it) }
        Files.writeString(dir.resolve("project.json"), "{\"name\": \"Demo App\", \"main\": \"main.js\"}")
        Files.writeString(dir.resolve("main.js"), "toast(1)")
        val projectDir = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(dir)!!
        projectDir.refresh(false, true)
        val peer = connect(fake("ses-9", "Project Phone"), port, devices)
        val connection = devices.connection("ses-9")

        val packed = Collections.synchronizedList(ArrayList<ProjectArchive>())
        runService.projectPacker = object : ProjectPacker {
            override fun pack(command: ProjectCommand, target: DeviceConnection, project: AutoJs6Project, full: Boolean): ProjectArchive =
                ProjectPacker.FULL.pack(command, target, project, full)
            override fun sent(command: ProjectCommand, target: DeviceConnection, project: AutoJs6Project, archive: ProjectArchive) {
                packed += archive
            }
        }
        val handler = session(RunRequest.Project(projectDir), connection)
        assertEquals("Demo App", handler.name)
        handler.startNotify()
        assertEquals(0, handler.awaitEnd())
        assertEquals(Status.SENT, handler.targets.single().status)
        val command = peer.awaitMessage(MessageType.BYTES_COMMAND).dataObject
        assertEquals("run_project", command.get("command").asString)
        assertEquals(ScriptSources.scriptId(projectDir), command.get("id").asString)
        assertEquals("demo", command.get("name").asString)
        assertEquals(1, packed.size)
        waitUntil("the archive to arrive") { peer.receivedBytes.size == 1 }
        assertTrue(packed[0].zip.contentEquals(peer.receivedBytes[0]))

        // A project too large for one frame: not sent, exit code 1, an error naming the size and what to do (T69).
        runService.projectPacker = object : ProjectPacker {
            override fun pack(command: ProjectCommand, target: DeviceConnection, project: AutoJs6Project, full: Boolean): ProjectArchive =
                throw ProjectTooLargeException(300L * 1024 * 1024)
        }
        val tooLarge = session(RunRequest.Project(projectDir), connection)
        tooLarge.startNotify()
        assertEquals(1, tooLarge.awaitEnd())
        assertEquals(Status.NOT_SENT, tooLarge.targets.single().status)
        val reason = AutoJs6Bundle.message("run.project.too.large", 300) + ". " + AutoJs6Bundle.message("project.error.too.large.hint")
        val text = AutoJs6Bundle.message("run.project.failed", "Demo App", reason)
        assertEquals(NotificationType.ERROR, awaitNotification(text).type)
    }
}
