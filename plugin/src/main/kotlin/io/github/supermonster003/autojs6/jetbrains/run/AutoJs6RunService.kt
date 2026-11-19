package io.github.supermonster003.autojs6.jetbrains.run

import com.intellij.notification.Notification
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFile
import io.github.supermonster003.autojs6.devprotocol.command.ProjectCommand
import io.github.supermonster003.autojs6.devprotocol.command.ScriptCommand
import io.github.supermonster003.autojs6.devprotocol.command.ScriptPayload
import io.github.supermonster003.autojs6.devprotocol.command.rerun
import io.github.supermonster003.autojs6.devprotocol.command.run
import io.github.supermonster003.autojs6.devprotocol.command.save
import io.github.supermonster003.autojs6.devprotocol.command.sendProject
import io.github.supermonster003.autojs6.devprotocol.command.stop
import io.github.supermonster003.autojs6.devprotocol.command.stopAll
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.sync.ProjectArchive
import io.github.supermonster003.autojs6.devprotocol.sync.ProjectSync
import io.github.supermonster003.autojs6.devprotocol.sync.ProjectTooLargeException
import io.github.supermonster003.autojs6.devprotocol.sync.SyncManifest
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6DeviceService
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6TargetDeviceService
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionNotifications
import io.github.supermonster003.autojs6.jetbrains.connection.actions.ConnectDeviceAction
import io.github.supermonster003.autojs6.jetbrains.log.AutoJs6LogService
import io.github.supermonster003.autojs6.jetbrains.log.AutoJs6LogSources
import io.github.supermonster003.autojs6.jetbrains.project.AutoJs6Project
import io.github.supermonster003.autojs6.jetbrains.project.AutoJs6ProjectSync
import io.github.supermonster003.autojs6.jetbrains.project.AutoJs6Projects
import io.github.supermonster003.autojs6.jetbrains.project.InvalidProjectException
import java.awt.Component

/**
 * Run, stop and save of a project (P3.1 - P3.3): resolves the target devices (D15), builds the payloads (T10, T100,
 * T101) and sends v1 commands. Actions call it directly (no run session, T102); run configurations go through
 * [AutoJs6RunProcessHandler], which uses [send] per device.
 *
 * Seams for tests and later stages: [useDevices] (a device service of a test), [picker] (device choice), [connectGuide]
 * (the connect popup), [projectPacker] (the archive of a project command; by default the incremental sync of P4.3).
 */
@Service(Service.Level.PROJECT)
class AutoJs6RunService(val project: Project) : Disposable {

    @Volatile
    private var deviceOverride: AutoJs6DeviceService? = null

    /** Chooses devices for "Run on Device...", "Save to Device..." and run configurations that ask every time. */
    @Volatile
    var picker: DevicePicker = DevicePicker.DIALOG

    /** Opens the connect popup when an action finds no device (P3.6). */
    @Volatile
    var connectGuide: (Component?) -> Unit = { ConnectDeviceAction.perform(it) }

    /** Packs a project for `run_project` / `save_project`; `null` is the incremental sync with its manifests (P4.3, T12). */
    @Volatile
    var projectPacker: ProjectPacker? = null

    private val packer: ProjectPacker get() = projectPacker ?: AutoJs6ProjectSync.getInstance(project)

    /** One project command at a time, so that two syncs of a project never build on the same manifest. */
    private val projectLock = Any()

    /** Uses the devices of [service] instead of the application's until [parent] is disposed (tests). */
    fun useDevices(service: AutoJs6DeviceService, parent: Disposable) {
        deviceOverride = service
        Disposer.register(parent) { if (deviceOverride === service) deviceOverride = null }
    }

    val devices: AutoJs6DeviceService get() = deviceOverride ?: AutoJs6DeviceService.getInstance()

    /** Attached devices. */
    fun connections(): List<DeviceConnection> = devices.connections.filter { it.isAttached }

    /** `true` when a device is attached; does not start the device service (producers, line markers). */
    fun hasConnections(): Boolean = (deviceOverride ?: AutoJs6DeviceService.instanceIfCreated())?.connections?.any { it.isAttached } == true

    /** Devices of the target selector (D15): the selected one, or all. */
    fun targets(connections: List<DeviceConnection> = connections()): List<DeviceConnection> =
        AutoJs6TargetDeviceService.getInstance(project).targets(connections)

    /* Scripts. */

    /** Sends [command] (`run`, `rerun` or `save`) with [files] to [targets]; returns the devices that got every file. */
    fun sendScripts(command: ScriptCommand, files: List<VirtualFile>, targets: List<DeviceConnection>): List<DeviceConnection> {
        require(command == ScriptCommand.RUN || command == ScriptCommand.RERUN || command == ScriptCommand.SAVE) { "Not a script command: $command" }
        if (files.isEmpty() || targets.isEmpty()) return emptyList()
        val payloads = files.map { ScriptSources.payload(project, it) }
        val sent = targets.filter { target -> payloads.all { send(command, it, target) } }
        val sources = AutoJs6LogSources.getInstance(project)
        files.forEach { sources.rememberFile(it) }
        notMeet(targets - sent.toSet())
        if (command == ScriptCommand.SAVE) {
            if (sent.isNotEmpty()) {
                val text = if (files.size == 1) AutoJs6Bundle.message("run.notify.saved", files[0].name, sent.size)
                else AutoJs6Bundle.message("run.notify.saved.files", files.size, sent.size)
                ConnectionNotifications.info(project, text)
            }
        } else {
            sent.firstOrNull()?.let { showLog(it) }
        }
        return sent
    }

    /** `stop` with the ids of [files] (T10). */
    fun stopScripts(files: List<VirtualFile>, targets: List<DeviceConnection>): List<DeviceConnection> {
        val ids = files.map { ScriptSources.scriptId(it) }
        val sent = targets.filter { target -> ids.all { target.stop(it) } }
        notMeet(targets - sent.toSet())
        return sent
    }

    fun stopAll(targets: List<DeviceConnection>): List<DeviceConnection> {
        val sent = targets.filter { it.stopAll() }
        notMeet(targets - sent.toSet())
        return sent
    }

    /** One script command to one device. */
    fun send(command: ScriptCommand, payload: ScriptPayload, target: DeviceConnection): Boolean = when (command) {
        ScriptCommand.RUN -> target.run(payload)
        ScriptCommand.RERUN -> target.rerun(payload)
        ScriptCommand.SAVE -> target.save(payload)
        else -> throw IllegalArgumentException("Not a script command: $command")
    }

    /* Projects. */

    /**
     * Sends the project in [dir] with [command] to [target] ([syncProject]). Throws [InvalidProjectException] when
     * [dir] is not in an AutoJs6 project, [ProjectTooLargeException] and I/O errors of packing.
     */
    fun sendProject(command: ProjectCommand, dir: VirtualFile, target: DeviceConnection): Boolean =
        syncProject(command, AutoJs6Projects.resolve(dir), target) != null

    /**
     * Sends [autoJs6] with [command] to [target]: the zip from [projectPacker] (changed files only, everything when
     * [full]), then `bytes_command` (id = the project directory, name = its folder name, T10). Returns the archive, or
     * `null` when [target] is no longer connected. Throws [ProjectTooLargeException] and I/O errors of packing.
     */
    fun syncProject(command: ProjectCommand, autoJs6: AutoJs6Project, target: DeviceConnection, full: Boolean = false): ProjectArchive? {
        val sent = synchronized(projectLock) {
            val packer = packer
            val archive = packer.pack(command, target, autoJs6, full)
            val ok = target.sendProject(command, archive, autoJs6.id, autoJs6.folderName)
            if (ok) packer.sent(command, target, autoJs6, archive)
            archive.takeIf { ok }
        }
        if (command == ProjectCommand.RUN_PROJECT && !project.isDisposed) AutoJs6LogSources.getInstance(project).rememberProject(autoJs6.dir)
        return sent
    }

    /* Afterwards. */

    /** Lets `file:line` links of the log find [file] (P3.5). */
    fun rememberSource(file: VirtualFile) {
        if (!project.isDisposed) AutoJs6LogSources.getInstance(project).rememberFile(file)
    }

    /** Shows the log tab of [device] in `AutoJs6 Log` without taking the focus (P3.3). */
    fun showLog(device: DeviceConnection) {
        if (!project.isDisposed) AutoJs6LogService.getInstance(project).showDeviceLog(device, focus = false)
    }

    private fun notMeet(lost: Collection<DeviceConnection>) {
        if (lost.isEmpty()) return
        ConnectionNotifications.warning(project, AutoJs6Bundle.message("run.notify.not.sent", lost.joinToString { it.deviceName }))
    }

    /** P3.6: nothing is connected. Says so and opens the connect popup next to [component]. */
    fun guideNoDevice(component: Component?) {
        notify(NoDeviceGuide.noDevice())
        ApplicationManager.getApplication().invokeLater({ connectGuide(component) }, project.disposed)
    }

    /** P3.6: the device a run configuration names is not connected. */
    fun guideDeviceMissing(device: String, configuration: String, component: Component?) {
        notify(NoDeviceGuide.deviceMissing(device, configuration))
        ApplicationManager.getApplication().invokeLater({ connectGuide(component) }, project.disposed)
    }

    /** Errors of a project run or save. */
    fun projectFailed(dir: VirtualFile, error: Throwable) {
        LOG.info("Project ${dir.path} not sent", error)
        ConnectionNotifications.error(project, AutoJs6Bundle.message("run.project.failed", AutoJs6Projects.projectName(dir), projectFailure(error)))
    }

    /** Why a project could not be sent, for the user. */
    fun projectFailure(error: Throwable): String = when (error) {
        is ProjectTooLargeException -> AutoJs6Bundle.message("run.project.too.large", error.size / (1024 * 1024)) + ". " +
            AutoJs6Bundle.message("project.error.too.large.hint")
        else -> error.message ?: error.javaClass.simpleName
    }

    private fun notify(notification: Notification) {
        ApplicationManager.getApplication().invokeLater({ notification.notify(project) }, project.disposed)
    }

    override fun dispose() = Unit

    companion object {
        private val LOG = Logger.getInstance(AutoJs6RunService::class.java)

        @JvmStatic
        fun getInstance(project: Project): AutoJs6RunService = project.getService(AutoJs6RunService::class.java)
    }
}

/** How a project is packed for `run_project` / `save_project` (T103); the default is [AutoJs6ProjectSync]. */
interface ProjectPacker {
    /** [full]: the whole project (`override`), as "Resync" asks. */
    fun pack(command: ProjectCommand, target: DeviceConnection, project: AutoJs6Project, full: Boolean): ProjectArchive

    /** [archive] reached [target]: an incremental packer stores its manifest here. */
    fun sent(command: ProjectCommand, target: DeviceConnection, project: AutoJs6Project, archive: ProjectArchive) = Unit

    companion object {
        /** The whole project every time (`override`), as before P4.3 (tests). Ignore rules apply. */
        val FULL: ProjectPacker = object : ProjectPacker {
            override fun pack(command: ProjectCommand, target: DeviceConnection, project: AutoJs6Project, full: Boolean): ProjectArchive =
                ProjectSync.diff(project.path, project.filter, SyncManifest.EMPTY)
        }
    }
}

/** Device choice of "Run on Device..." and of run configurations that ask (`null` = cancelled). */
fun interface DevicePicker {
    fun pick(project: Project, connections: List<DeviceConnection>, title: String, preselected: List<DeviceConnection>): List<DeviceConnection>?

    companion object {
        /** One device is used as it is; more open [DevicePickerDialog]. */
        val DIALOG: DevicePicker = DevicePicker { project, connections, title, preselected ->
            if (connections.size == 1) connections else DevicePickerDialog(project, connections, title, preselected).choose()
        }
    }
}

/** P3.6: the notifications of actions that found no device (group `AutoJs6`). */
object NoDeviceGuide {

    fun noDevice(): Notification = notification(AutoJs6Bundle.message("run.guide.no.device"))

    fun deviceMissing(device: String, configuration: String): Notification =
        notification(AutoJs6Bundle.message("run.guide.device.missing", device, configuration))

    private fun notification(text: String): Notification = NotificationGroupManager.getInstance()
        .getNotificationGroup(ConnectionNotifications.GROUP)
        .createNotification(AutoJs6Bundle.message("run.guide.title"), text, NotificationType.WARNING)
        .addAction(NotificationAction.createSimpleExpiring(AutoJs6Bundle.message("action.AutoJs6.ConnectDevice.text")) { ConnectDeviceAction.perform(null) })
}
