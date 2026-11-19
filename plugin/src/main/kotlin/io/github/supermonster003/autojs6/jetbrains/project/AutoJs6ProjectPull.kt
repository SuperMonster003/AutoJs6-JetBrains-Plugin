package io.github.supermonster003.autojs6.jetbrains.project

import com.intellij.diff.DiffContentFactory
import com.intellij.diff.DiffManager
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.util.ThrowableComputable
import com.intellij.openapi.vfs.LocalFileSystem
import io.github.supermonster003.autojs6.devprotocol.TransferCancelledException
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.request.CancellationFlag
import io.github.supermonster003.autojs6.devprotocol.request.DeviceRequests
import io.github.supermonster003.autojs6.devprotocol.sync.ChangeKind
import io.github.supermonster003.autojs6.devprotocol.sync.ProjectPull
import io.github.supermonster003.autojs6.devprotocol.sync.PullPlan
import io.github.supermonster003.autojs6.devprotocol.sync.RemoteChange
import io.github.supermonster003.autojs6.devprotocol.sync.RemoteProjectMissingException
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionNotifications
import io.github.supermonster003.autojs6.jetbrains.connection.ui.TextListRenderer
import io.github.supermonster003.autojs6.jetbrains.remotefs.RemoteFsErrors
import io.github.supermonster003.autojs6.jetbrains.remotefs.RemoteFsFutures
import java.nio.file.Path

/**
 * "Pull Project Changes from Device..." (P4.5, T137): compares the project folder on one device with the local project
 * ([ProjectPull], `fs.list` with md5), lets the user check the files to pull in [PullChangesDialog] (added and
 * modified on the device; files only the local project has are reported, never deleted), with a diff per file, then
 * downloads them (in pieces when large) and refreshes the local files.
 *
 * Seams for tests: [pickDevice], [chooseChanges], [background] (`false` runs the steps on the calling thread).
 */
@Service(Service.Level.PROJECT)
class AutoJs6ProjectPull(private val project: Project) {

    /** Chooses the one device to pull from among [connections] (more than one); calls back on the EDT, or never. */
    @Volatile
    var pickDevice: (List<DeviceConnection>, String, (DeviceConnection) -> Unit) -> Unit = { connections, title, chosen ->
        JBPopupFactory.getInstance().createPopupChooserBuilder(connections)
            .setTitle(title)
            .setRenderer(TextListRenderer<DeviceConnection>({ it.deviceName }))
            .setItemChosenCallback(chosen)
            .createPopup()
            .showCenteredInCurrentWindow(project)
    }

    /** The files to pull ([PullChangesDialog]); `null` or empty does nothing. */
    @Volatile
    var chooseChanges: (AutoJs6Project, DeviceConnection, PullPlan) -> List<RemoteChange>? = { target, device, plan ->
        PullChangesDialog(project, target, device, plan).choose()
    }

    @Volatile
    var background: Boolean = true

    /**
     * Pulls from the device of the context when there is one, otherwise from the only target device (D15), otherwise
     * asks which connected device to use.
     */
    fun pull(target: AutoJs6Project, connections: List<DeviceConnection>, targets: List<DeviceConnection>, done: (Outcome) -> Unit = {}) {
        when {
            connections.isEmpty() -> return
            targets.size == 1 -> pull(target, targets[0], done)
            connections.size == 1 -> pull(target, connections[0], done)
            else -> pickDevice(connections, AutoJs6Bundle.message("project.pull.choose.device", target.name)) { pull(target, it, done) }
        }
    }

    /** What a pull did: [plan] of the comparison (null when it failed), the relative paths written, the error. */
    class Outcome(val plan: PullPlan?, val pulled: List<String>, val error: Throwable?, val cancelled: Boolean)

    /** Compares [target] with its folder on [device], then pulls the files the user checks. */
    fun pull(target: AutoJs6Project, device: DeviceConnection, done: (Outcome) -> Unit = {}) {
        // Unsaved editors of the project first, so that the comparison sees what the user sees.
        AutoJs6Projects.saveDocuments(target)
        run(AutoJs6Bundle.message("project.pull.task.compare", target.name, device.deviceName), { indicator ->
            val requests = DeviceRequests(device)
            RemoteFsFutures.await(ProjectPull.plan(requests, target.path, target.filter, device.deviceName), indicator)
        }) { plan, error ->
            if (plan == null) {
                if (error !is ProcessCanceledException) compareFailed(target, device, error)
                done(Outcome(null, emptyList(), error, error is ProcessCanceledException))
                return@run
            }
            if (plan.changes.isEmpty()) {
                ConnectionNotifications.info(project, AutoJs6Bundle.message("project.pull.same", target.name, device.deviceName, plan.scanned) + localOnly(plan))
                done(Outcome(plan, emptyList(), null, false))
                return@run
            }
            val chosen = chooseChanges(target, device, plan)
            if (chosen.isNullOrEmpty()) {
                done(Outcome(plan, emptyList(), null, true))
                return@run
            }
            download(target, device, plan, chosen, done)
        }
    }

    /** Downloads [chosen] into the project, one file after another, and refreshes them in the IDE. */
    private fun download(target: AutoJs6Project, device: DeviceConnection, plan: PullPlan, chosen: List<RemoteChange>, done: (Outcome) -> Unit) {
        val written = ArrayList<String>()
        run(AutoJs6Bundle.message("project.pull.task.pull", chosen.size, device.deviceName), { indicator ->
            val requests = DeviceRequests(device)
            val paths = ArrayList<Path>()
            try {
                for ((index, change) in chosen.withIndex()) {
                    if (indicator?.isCanceled == true) throw ProcessCanceledException()
                    indicator?.fraction = index.toDouble() / chosen.size
                    indicator?.text2 = change.relativePath
                    val cancel = CancellationFlag()
                    val bytes = RemoteFsFutures.awaitTransfer(requests.readFile(change.remotePath, null, cancel), indicator, cancel)
                    paths.add(ProjectPull.writeLocalFile(target.path, change.relativePath, bytes))
                    written.add(change.relativePath)
                }
            } finally {
                // Also after a failure: the files written so far are already in the project.
                if (paths.isNotEmpty()) LocalFileSystem.getInstance().refreshNioFiles(paths)
            }
            written.size
        }) { _, error ->
            val cancelled = error is ProcessCanceledException || error is TransferCancelledException
            when {
                cancelled -> ConnectionNotifications.warning(project, AutoJs6Bundle.message("project.pull.cancelled", written.size, chosen.size))
                error != null -> ConnectionNotifications.error(
                    project,
                    AutoJs6Bundle.message("project.pull.failed", target.name, device.deviceName, RemoteFsErrors.describe(error)) +
                        (if (written.isEmpty()) "" else " " + AutoJs6Bundle.message("project.pull.partly", written.size, chosen.size)),
                )
                else -> ConnectionNotifications.info(project, AutoJs6Bundle.message("project.pull.done", written.size, device.deviceName, target.name) + localOnly(plan))
            }
            done(Outcome(plan, written.toList(), error.takeUnless { cancelled }, cancelled))
        }
    }

    /** The diff of one change, local file against the device file ([bytes]); an added file is shown against nothing. */
    fun diffRequest(target: AutoJs6Project, device: DeviceConnection, change: RemoteChange, bytes: ByteArray): SimpleDiffRequest {
        val factory = DiffContentFactory.getInstance()
        val local = target.dir.findFileByRelativePath(change.relativePath)?.takeIf { change.kind == ChangeKind.MODIFIED && !it.isDirectory }
        val name = change.relativePath.substringAfterLast('/')
        val left = if (local != null) factory.create(project, local) else factory.createEmpty()
        val right = if (local != null) factory.createFromBytes(project, bytes, local)
        else factory.createFromBytes(project, bytes, FileTypeManager.getInstance().getFileTypeByFileName(name), name)
        return SimpleDiffRequest(
            AutoJs6Bundle.message("project.pull.diff.title", change.relativePath, device.deviceName),
            left,
            right,
            AutoJs6Bundle.message("project.pull.diff.local"),
            device.deviceName,
        )
    }

    /** Downloads the device file of [change] under a modal progress and shows its diff (from the dialog, EDT). */
    fun showDiff(target: AutoJs6Project, device: DeviceConnection, change: RemoteChange) {
        val bytes = try {
            ProgressManager.getInstance().runProcessWithProgressSynchronously(ThrowableComputable<ByteArray, Exception> {
                val indicator = ProgressManager.getInstance().progressIndicator
                val cancel = CancellationFlag()
                RemoteFsFutures.awaitTransfer(DeviceRequests(device).readFile(change.remotePath, null, cancel), indicator, cancel)
            }, AutoJs6Bundle.message("project.pull.diff.loading", change.relativePath), true, project)
        } catch (e: ProcessCanceledException) {
            return
        } catch (e: TransferCancelledException) {
            return
        } catch (e: Exception) {
            ConnectionNotifications.error(project, AutoJs6Bundle.message("project.pull.failed", target.name, device.deviceName, RemoteFsErrors.describe(e)))
            return
        }
        DiffManager.getInstance().showDiff(project, diffRequest(target, device, change, bytes))
    }

    private fun compareFailed(target: AutoJs6Project, device: DeviceConnection, error: Throwable?) {
        if (error is RemoteProjectMissingException) {
            ConnectionNotifications.warning(project, AutoJs6Bundle.message("project.pull.missing", target.name, error.remoteDir, device.deviceName))
            return
        }
        LOG.info("Project ${target.dir.path} not compared with ${device.deviceName}", error)
        val reason = error?.let { RemoteFsErrors.describe(it) } ?: ""
        ConnectionNotifications.error(project, AutoJs6Bundle.message("project.pull.failed", target.name, device.deviceName, reason))
    }

    private fun localOnly(plan: PullPlan): String =
        if (plan.missingOnDevice.isEmpty()) "" else " " + AutoJs6Bundle.message("project.pull.local.only", plan.missingOnDevice.size)

    /**
     * Runs [work] in a cancellable background task (or on the calling thread, [background] = false), then [finish] on
     * the EDT with its result or its error.
     */
    private fun <T> run(title: String, work: (ProgressIndicator?) -> T, finish: (T?, Throwable?) -> Unit) {
        if (!background) {
            val result = try {
                work(null)
            } catch (e: Throwable) {
                finish(null, e)
                return
            }
            finish(result, null)
            return
        }
        ProgressManager.getInstance().run(object : Task.Backgroundable(project, title, true) {
            private var result: T? = null

            override fun run(indicator: ProgressIndicator) {
                indicator.isIndeterminate = false
                result = work(indicator)
            }

            override fun onSuccess() {
                if (!project.isDisposed) finish(result, null)
            }

            override fun onCancel() {
                if (!project.isDisposed) finish(null, ProcessCanceledException())
            }

            override fun onThrowable(error: Throwable) {
                if (!project.isDisposed) finish(null, error)
            }
        })
    }

    companion object {
        private val LOG = Logger.getInstance(AutoJs6ProjectPull::class.java)

        @JvmStatic
        fun getInstance(project: Project): AutoJs6ProjectPull = project.getService(AutoJs6ProjectPull::class.java)
    }
}
