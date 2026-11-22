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
import io.github.supermonster003.autojs6.devprotocol.request.DeviceRequests
import io.github.supermonster003.autojs6.devprotocol.sync.ProjectArchive
import io.github.supermonster003.autojs6.devprotocol.sync.ProjectPull
import io.github.supermonster003.autojs6.devprotocol.sync.RemoteChange
import io.github.supermonster003.autojs6.devprotocol.sync.RemoteProjectMissingException
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionNotifications
import io.github.supermonster003.autojs6.jetbrains.remotefs.RemoteFsErrors
import io.github.supermonster003.autojs6.jetbrains.remotefs.RemoteFsFutures
import io.github.supermonster003.autojs6.jetbrains.run.AutoJs6RunService
import java.util.concurrent.TimeUnit

/**
 * Run, save and resync of AutoJs6 projects (P4.3, P4.4), in a cancellable background task with one step per device.
 * The archives come from the run service's packer, by default the incremental sync of [AutoJs6ProjectSync].
 *
 * Seams for tests: [confirmResync], [chooseExtraFiles], [rerunDelayMillis], [background] (`false` runs the sends on the
 * calling thread).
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

    /**
     * Q81 = B: the files only the device folders have, to delete after the resync ([ResyncExtraFilesDialog], EDT);
     * `null` cancels the resync. Asked only when some device has such files.
     */
    @Volatile
    var chooseExtraFiles: (AutoJs6Project, List<DeviceFile>) -> List<DeviceFile>? = { target, files ->
        ResyncExtraFilesDialog(project, target, files).choose()
    }

    /** Pause between `stopAll` and `run_project` of "Rerun" (the VSCode extension waits one second too). */
    @Volatile
    var rerunDelayMillis: Long = 1000

    @Volatile
    var background: Boolean = true

    private val runService: AutoJs6RunService get() = AutoJs6RunService.getInstance(project)

    /** A file of the project folder on [device] that the local project does not have (Q81). */
    data class DeviceFile(val device: DeviceConnection, val change: RemoteChange)

    /**
     * What one project command did; [archives] are the archives that reached their device, [full] a resync.
     * [deletedExtras] and [failedExtras] are the relative paths of the device-only files a resync deleted, or could not
     * delete ([extraError] is the first error), per device (Q81).
     */
    class Outcome(
        val target: AutoJs6Project,
        val command: ProjectCommand,
        val full: Boolean,
        val archives: Map<DeviceConnection, ProjectArchive>,
        val notSent: List<DeviceConnection>,
        val error: Throwable?,
        val cancelled: Boolean,
        val deletedExtras: Map<DeviceConnection, List<String>> = emptyMap(),
        val failedExtras: Map<DeviceConnection, List<String>> = emptyMap(),
        val extraError: Throwable? = null,
    ) {
        val sent: List<DeviceConnection> get() = archives.keys.toList()
    }

    fun runProject(target: AutoJs6Project, devices: List<DeviceConnection>, done: (Outcome) -> Unit = {}) =
        submit(ProjectCommand.RUN_PROJECT, target, devices, full = false, quiet = false, done)

    fun saveProject(target: AutoJs6Project, devices: List<DeviceConnection>, done: (Outcome) -> Unit = {}) =
        submit(ProjectCommand.SAVE_PROJECT, target, devices, full = false, quiet = false, done)

    /**
     * P4.4: every file again (`override`). With [confirm]: asks first, then lists the files that only the project
     * folders on [devices] have and deletes the ones the user checks once the project reached that device (Q81 = B).
     * Without [confirm] there is nobody to ask, so nothing is deleted.
     */
    fun resyncProject(target: AutoJs6Project, devices: List<DeviceConnection>, confirm: Boolean, done: (Outcome) -> Unit = {}) {
        if (devices.isEmpty()) return
        if (!confirm) {
            submit(ProjectCommand.SAVE_PROJECT, target, devices, full = true, quiet = false, done)
            return
        }
        if (!confirmResync(target)) return
        // The comparison sees what the editors show, like the send.
        if (ApplicationManager.getApplication().isDispatchThread) AutoJs6Projects.saveDocuments(target)
        listExtraFiles(target, devices) { files, failed ->
            if (failed.isNotEmpty()) {
                ConnectionNotifications.warning(project, AutoJs6Bundle.message("project.resync.compare.failed", failed.joinToString { it.deviceName }))
            }
            val delete = if (files.isEmpty()) emptyList<DeviceFile>() else chooseExtraFiles(target, files) ?: return@listExtraFiles
            submit(ProjectCommand.SAVE_PROJECT, target, devices, full = true, quiet = false, delete, done)
        }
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
    fun submit(command: ProjectCommand, target: AutoJs6Project, devices: List<DeviceConnection>, full: Boolean, quiet: Boolean, done: (Outcome) -> Unit) =
        submit(command, target, devices, full, quiet, emptyList(), done)

    private fun submit(
        command: ProjectCommand,
        target: AutoJs6Project,
        devices: List<DeviceConnection>,
        full: Boolean,
        quiet: Boolean,
        delete: List<DeviceFile>,
        done: (Outcome) -> Unit,
    ) {
        if (devices.isEmpty()) return
        // The device gets what the editors show (T133).
        if (ApplicationManager.getApplication().isDispatchThread) AutoJs6Projects.saveDocuments(target)
        val title = AutoJs6Bundle.message(if (command == ProjectCommand.RUN_PROJECT) "project.task.run" else "project.task.save", target.name)
        if (!background) {
            finish(send(command, target, devices, full, delete, null), quiet, done)
            return
        }
        ProgressManager.getInstance().run(object : Task.Backgroundable(project, title, true) {
            private var outcome: Outcome? = null

            override fun run(indicator: ProgressIndicator) {
                outcome = send(command, target, devices, full, delete, indicator)
            }

            override fun onFinished() {
                outcome?.let { finish(it, quiet, done) }
            }
        })
    }

    /** Sends [target] to [devices] on the calling thread, a pooled one (save-time sync, P4.6), without notifications. */
    fun sendNow(command: ProjectCommand, target: AutoJs6Project, devices: List<DeviceConnection>, full: Boolean = false): Outcome =
        send(command, target, devices, full, emptyList(), null)

    private fun send(
        command: ProjectCommand,
        target: AutoJs6Project,
        devices: List<DeviceConnection>,
        full: Boolean,
        delete: List<DeviceFile>,
        indicator: ProgressIndicator?,
    ): Outcome {
        val archives = LinkedHashMap<DeviceConnection, ProjectArchive>()
        val notSent = ArrayList<DeviceConnection>()
        val extras = Extras()
        // The local files when the deletions start (exact names: the device is case-sensitive).
        val localFiles by lazy { ProjectPull.listLocalFiles(target.path, target.filter).keys }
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
                if (archive != null) {
                    archives[device] = archive
                    // Only where the project arrived: a failed send leaves the device folder as it was.
                    val files = delete.filter { it.device == device }.map { it.change }
                    if (files.isNotEmpty()) deleteExtras(device, files, localFiles, indicator, extras)
                } else {
                    notSent += device
                }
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
        return Outcome(target, command, full, archives, notSent, error, cancelled, extras.deleted, extras.failed, extras.error)
    }

    private class Extras {
        val deleted = LinkedHashMap<DeviceConnection, MutableList<String>>()
        val failed = LinkedHashMap<DeviceConnection, MutableList<String>>()
        var error: Throwable? = null
    }

    /** Deletes the device-only [files] the user checked (Q81 = B), one after another; a failure skips only that file. */
    private fun deleteExtras(device: DeviceConnection, files: List<RemoteChange>, localFiles: Set<String>, indicator: ProgressIndicator?, extras: Extras) {
        val requests = DeviceRequests(device)
        for (file in files) {
            indicator?.checkCanceled()
            // A local file of that name since the comparison was just sent: it stays.
            if (file.relativePath in localFiles) continue
            indicator?.text2 = AutoJs6Bundle.message("project.resync.task.delete", file.relativePath, device.deviceName)
            try {
                RemoteFsFutures.await(requests.delete(file.remotePath), indicator)
                extras.deleted.getOrPut(device) { ArrayList() } += file.relativePath
            } catch (e: ProcessCanceledException) {
                throw e
            } catch (e: Throwable) {
                LOG.info("${file.remotePath} not deleted on ${device.deviceName}", e)
                extras.failed.getOrPut(device) { ArrayList() } += file.relativePath
                if (extras.error == null) extras.error = e
            }
        }
    }

    /**
     * Lists the files only the project folders on [devices] have (Q81 = B), in a cancellable background task, then calls
     * [then] on the EDT with them and the devices that could not be listed. A device without the folder has none;
     * a cancel ends the resync.
     */
    private fun listExtraFiles(target: AutoJs6Project, devices: List<DeviceConnection>, then: (List<DeviceFile>, List<DeviceConnection>) -> Unit) {
        val work = { indicator: ProgressIndicator? ->
            val files = ArrayList<DeviceFile>()
            val failed = ArrayList<DeviceConnection>()
            for ((index, device) in devices.withIndex()) {
                indicator?.checkCanceled()
                indicator?.fraction = index.toDouble() / devices.size
                indicator?.text2 = AutoJs6Bundle.message("project.task.device", device.deviceName)
                try {
                    val future = ProjectPull.deviceOnlyFiles(DeviceRequests(device), target.path, target.filter, device.deviceName)
                    RemoteFsFutures.await(future, indicator).mapTo(files) { DeviceFile(device, it) }
                } catch (e: ProcessCanceledException) {
                    throw e
                } catch (e: RemoteProjectMissingException) {
                    // Not saved to that device yet: nothing to delete.
                } catch (e: Throwable) {
                    LOG.info("Project ${target.dir.path} not listed on ${device.deviceName}: ${RemoteFsErrors.describe(e)}", e)
                    failed += device
                }
            }
            files to failed
        }
        if (!background) {
            val (files, failed) = try {
                work(null)
            } catch (e: ProcessCanceledException) {
                return
            }
            then(files, failed)
            return
        }
        ProgressManager.getInstance().run(object : Task.Backgroundable(project, AutoJs6Bundle.message("project.resync.task.compare", target.name), true) {
            private var result: Pair<List<DeviceFile>, List<DeviceConnection>>? = null

            override fun run(indicator: ProgressIndicator) {
                indicator.isIndeterminate = false
                result = work(indicator)
            }

            override fun onSuccess() {
                val (files, failed) = result ?: return
                if (!project.isDisposed) then(files, failed)
            }
        })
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
        for ((device, paths) in outcome.failedExtras) {
            val reason = outcome.extraError?.let { RemoteFsErrors.describe(it) }.orEmpty()
            ConnectionNotifications.warning(project, AutoJs6Bundle.message("project.notify.extras.failed", paths.size, device.deviceName, reason))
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
                val extras = outcome.deletedExtras.values.sumOf { it.size }
                // Two sentences: the first one has no full stop of its own (E4 5.7, T199).
                val text = AutoJs6Bundle.message(key, outcome.target.name, devices, files, deleted) +
                    (if (extras > 0) ". " + AutoJs6Bundle.message("project.notify.extras.deleted", extras) else "")
                ConnectionNotifications.info(project, text)
            }
        }
    }

    companion object {
        private val LOG = Logger.getInstance(AutoJs6ProjectService::class.java)

        @JvmStatic
        fun getInstance(project: Project): AutoJs6ProjectService = project.getService(AutoJs6ProjectService::class.java)
    }
}
