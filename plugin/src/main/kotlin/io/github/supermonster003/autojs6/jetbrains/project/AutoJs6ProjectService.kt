package io.github.supermonster003.autojs6.jetbrains.project

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.util.concurrency.AppExecutorUtil
import io.github.supermonster003.autojs6.devprotocol.command.ProjectCommand
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.sync.ProjectArchive
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionNotifications
import io.github.supermonster003.autojs6.jetbrains.run.AutoJs6RunService
import java.util.concurrent.TimeUnit

/**
 * Run, save and resync of AutoJs6 projects (P4.3, P4.4), in a cancellable background task with one step per device.
 * The archives come from the run service's packer, by default the incremental sync of [AutoJs6ProjectSync].
 *
 * Seams for tests: [confirmResync], [rerunDelayMillis], [background] (`false` runs the sends on the calling thread).
 */
@Service(Service.Level.PROJECT)
class AutoJs6ProjectService(private val project: Project) {

    /** The confirmation of "Resync" (EDT); `true` goes on. */
    @Volatile
    var confirmResync: (AutoJs6Project) -> Boolean = { target ->
        Messages.showOkCancelDialog(
            project,
            AutoJs6Bundle.message("project.resync.message", target.name),
            AutoJs6Bundle.message("project.resync.title"),
            AutoJs6Bundle.message("project.resync.ok"),
            Messages.getCancelButton(),
            Messages.getQuestionIcon(),
        ) == Messages.OK
    }

    /** Pause between `stopAll` and `run_project` of "Rerun" (the VSCode extension waits one second too). */
    @Volatile
    var rerunDelayMillis: Long = 1000

    @Volatile
    var background: Boolean = true

    private val runService: AutoJs6RunService get() = AutoJs6RunService.getInstance(project)

    /** What one project command did; [archives] are the archives that reached their device, [full] a resync. */
    class Outcome(
        val target: AutoJs6Project,
        val command: ProjectCommand,
        val full: Boolean,
        val archives: Map<DeviceConnection, ProjectArchive>,
        val notSent: List<DeviceConnection>,
        val error: Throwable?,
        val cancelled: Boolean,
    ) {
        val sent: List<DeviceConnection> get() = archives.keys.toList()
    }

    fun runProject(target: AutoJs6Project, devices: List<DeviceConnection>, done: (Outcome) -> Unit = {}) =
        submit(ProjectCommand.RUN_PROJECT, target, devices, full = false, quiet = false, done)

    fun saveProject(target: AutoJs6Project, devices: List<DeviceConnection>, done: (Outcome) -> Unit = {}) =
        submit(ProjectCommand.SAVE_PROJECT, target, devices, full = false, quiet = false, done)

    /** P4.4: every file again (`override`); asks first when [confirm]. */
    fun resyncProject(target: AutoJs6Project, devices: List<DeviceConnection>, confirm: Boolean, done: (Outcome) -> Unit = {}) {
        if (confirm && !confirmResync(target)) return
        submit(ProjectCommand.SAVE_PROJECT, target, devices, full = true, quiet = false, done)
    }

    /** `stopAll`, then [runProject] on the devices still connected after [rerunDelayMillis]. */
    fun rerunProject(target: AutoJs6Project, devices: List<DeviceConnection>, done: (Outcome) -> Unit = {}) {
        val stopped = runService.stopAll(devices)
        if (stopped.isEmpty()) return
        AppExecutorUtil.getAppScheduledExecutorService().schedule({
            ApplicationManager.getApplication().invokeLater({ runProject(target, stopped.filter { it.isAttached }, done) }, project.disposed)
        }, rerunDelayMillis, TimeUnit.MILLISECONDS)
    }

    /**
     * Saves the project's unsaved editors, then sends [target] to [devices] one after another. [quiet] (save-time sync, P4.6) skips the notifications of success
     * and failure: the caller reports them.
     */
    fun submit(command: ProjectCommand, target: AutoJs6Project, devices: List<DeviceConnection>, full: Boolean, quiet: Boolean, done: (Outcome) -> Unit) {
        if (devices.isEmpty()) return
        // The device gets what the editors show (T133).
        if (ApplicationManager.getApplication().isDispatchThread) AutoJs6Projects.saveDocuments(target)
        val title = AutoJs6Bundle.message(if (command == ProjectCommand.RUN_PROJECT) "project.task.run" else "project.task.save", target.name)
        if (!background) {
            finish(send(command, target, devices, full, null), quiet, done)
            return
        }
        ProgressManager.getInstance().run(object : Task.Backgroundable(project, title, true) {
            private var outcome: Outcome? = null

            override fun run(indicator: ProgressIndicator) {
                outcome = send(command, target, devices, full, indicator)
            }

            override fun onFinished() {
                outcome?.let { finish(it, quiet, done) }
            }
        })
    }

    /** Sends [target] to [devices] on the calling thread, a pooled one (save-time sync, P4.6), without notifications. */
    fun sendNow(command: ProjectCommand, target: AutoJs6Project, devices: List<DeviceConnection>, full: Boolean = false): Outcome =
        send(command, target, devices, full, null)

    private fun send(command: ProjectCommand, target: AutoJs6Project, devices: List<DeviceConnection>, full: Boolean, indicator: ProgressIndicator?): Outcome {
        val archives = LinkedHashMap<DeviceConnection, ProjectArchive>()
        val notSent = ArrayList<DeviceConnection>()
        var error: Throwable? = null
        var cancelled = false
        indicator?.isIndeterminate = false
        for ((index, device) in devices.withIndex()) {
            if (indicator?.isCanceled == true) {
                cancelled = true
                break
            }
            indicator?.fraction = index.toDouble() / devices.size
            indicator?.text2 = AutoJs6Bundle.message("project.task.device", device.deviceName)
            try {
                val archive = runService.syncProject(command, target, device, full)
                if (archive != null) archives[device] = archive else notSent += device
            } catch (e: ProcessCanceledException) {
                cancelled = true
                break
            } catch (e: Exception) {
                LOG.info("Project ${target.dir.path} not sent to ${device.deviceName}", e)
                error = e
                // Packing failed (too large, unreadable files): the other devices would fail the same way.
                break
            }
        }
        indicator?.fraction = 1.0
        return Outcome(target, command, full, archives, notSent, error, cancelled)
    }

    private fun finish(outcome: Outcome, quiet: Boolean, done: (Outcome) -> Unit) {
        if (!quiet && !project.isDisposed) report(outcome)
        done(outcome)
    }

    private fun report(outcome: Outcome) {
        outcome.error?.let { runService.projectFailed(outcome.target.dir, it) }
        if (outcome.notSent.isNotEmpty()) {
            ConnectionNotifications.warning(project, AutoJs6Bundle.message("run.notify.not.sent", outcome.notSent.joinToString { it.deviceName }))
        }
        val sent = outcome.sent
        if (sent.isEmpty()) return
        when (outcome.command) {
            ProjectCommand.RUN_PROJECT -> runService.showLog(sent.first())
            ProjectCommand.SAVE_PROJECT -> {
                val key = if (outcome.full) "project.notify.saved.full" else "project.notify.saved"
                val files = outcome.archives.values.maxOf { it.modifiedFiles.size }
                val deleted = outcome.archives.values.maxOf { it.deletedFiles.size }
                val devices = if (sent.size == 1) sent[0].deviceName else AutoJs6Bundle.message("project.notify.devices", sent.size)
                ConnectionNotifications.info(project, AutoJs6Bundle.message(key, outcome.target.name, devices, files, deleted))
            }
        }
    }

    companion object {
        private val LOG = Logger.getInstance(AutoJs6ProjectService::class.java)

        @JvmStatic
        fun getInstance(project: Project): AutoJs6ProjectService = project.getService(AutoJs6ProjectService::class.java)
    }
}
