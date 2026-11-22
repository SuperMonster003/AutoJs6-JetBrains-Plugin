package io.github.supermonster003.autojs6.jetbrains.remotefs.actions

import com.intellij.ide.impl.ProjectUtil
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import io.github.supermonster003.autojs6.devprotocol.request.RemotePaths
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionNotifications
import io.github.supermonster003.autojs6.jetbrains.remotefs.DeviceFilesService
import io.github.supermonster003.autojs6.jetbrains.remotefs.RemoteFileRef
import io.github.supermonster003.autojs6.jetbrains.remotefs.RemoteFsErrors
import io.github.supermonster003.autojs6.jetbrains.remotefs.copies.RemoteCopies
import io.github.supermonster003.autojs6.jetbrains.remotefs.ops.TransferOutcome
import io.github.supermonster003.autojs6.jetbrains.remotefs.ops.UploadPlan
import java.nio.file.Path

/**
 * Background tasks of the device file actions (P5.3 - P5.5, P5.8) and what they tell the user afterwards. The tool
 * window tree, the Project view device nodes and the drop targets all start uploads and downloads here.
 */
object RemoteFsTasks {

    private val service: DeviceFilesService get() = DeviceFilesService.getInstance()

    /** Runs [work] in a background task; [done] gets its result on the EDT, [failed] its error (default: a notification). */
    fun <T> run(
        project: Project?,
        title: String,
        cancellable: Boolean,
        work: (ProgressIndicator) -> T,
        failed: (Throwable) -> Unit = { ConnectionNotifications.error(project, RemoteFsErrors.describe(it)) },
        done: (T) -> Unit = {},
    ) {
        ProgressManager.getInstance().run(object : Task.Backgroundable(project, title, cancellable) {
            private var finished = false
            private var result: Any? = null

            override fun run(indicator: ProgressIndicator) {
                result = work(indicator)
                finished = true
            }

            @Suppress("UNCHECKED_CAST")
            override fun onSuccess() {
                if (finished) done(result as T)
            }

            // A cancelled indicator gets onCancel instead of onSuccess, also when [work] stopped and returned its partial
            // result (a transfer's "cancelled, N files kept" outcome): report that result as well (E4 6.17, T201).
            @Suppress("UNCHECKED_CAST")
            override fun onCancel() {
                if (finished) done(result as T)
            }

            override fun onThrowable(error: Throwable) = failed(error)
        })
    }

    /**
     * Uploads local files and folders [sources] into the device folder [target] (P5.4), reporting the outcome. Open
     * documents with unsaved changes among them are saved first (called on the EDT).
     */
    fun upload(project: Project?, deviceId: String, target: String, sources: List<Path>) {
        val roots = sources.filter { it.fileName == null }
        if (roots.isNotEmpty()) {
            ConnectionNotifications.warning(project, AutoJs6Bundle.message("remotefs.upload.root"))
            return
        }
        saveDocumentsUnder(sources)
        run(project, AutoJs6Bundle.message("remotefs.upload.progress", target), true, { indicator ->
            service.transfers.upload(deviceId, UploadPlan.of(sources, target), indicator)
        }) { outcome -> reportUpload(project, target, outcome) }
    }

    private fun saveDocumentsUnder(sources: List<Path>) {
        if (!ApplicationManager.getApplication().isDispatchThread) return
        val roots = sources.map { it.toAbsolutePath().normalize() }
        val documents = FileDocumentManager.getInstance()
        for (document in documents.unsavedDocuments) {
            val file = documents.getFile(document)?.takeIf { it.isInLocalFileSystem } ?: continue
            val path = file.toNioPath().toAbsolutePath().normalize()
            if (roots.any { path.startsWith(it) }) documents.saveDocument(document)
        }
    }

    /** Downloads [refs] into the local folder [target] (P5.5); [then] runs on the EDT after a complete download. */
    fun download(project: Project?, refs: List<RemoteFileRef>, target: Path, then: (() -> Unit)? = null) {
        val deviceId = refs.first().deviceId
        val from = RemotePaths.dirname(refs.first().path)
        run(project, AutoJs6Bundle.message("remotefs.download.progress", from), true, { indicator ->
            val transfers = service.transfers
            val plan = transfers.planDownload(deviceId, refs, target, indicator)
            try {
                transfers.download(deviceId, plan, indicator)
            } finally {
                VfsUtil.markDirtyAndRefresh(true, true, true, target.toFile())
            }
        }, failed = { error ->
            ConnectionNotifications.error(project, AutoJs6Bundle.message("remotefs.download.failed.all", RemoteFsErrors.describe(error)))
        }) { outcome ->
            reportDownload(project, target, outcome)
            if (then != null) {
                if (!outcome.cancelled && outcome.failures.isEmpty()) then() else ConnectionNotifications.warning(project, AutoJs6Bundle.message("remotefs.project.not.opened"))
            }
        }
    }

    /**
     * Downloads the device folder [ref] into a folder of the same name in [parent] and opens that as a project, like
     * File | Open (P5.5). Not opened when the download was cancelled or something failed.
     */
    fun downloadAsProject(project: Project?, ref: RemoteFileRef, parent: Path) {
        val projectDir = projectDirFor(ref, parent)
        download(project, listOf(ref), parent) {
            LocalFileSystem.getInstance().refreshAndFindFileByNioFile(projectDir)
            ProjectUtil.openOrImport(projectDir, project, false)
        }
    }

    /** Local folder that [downloadAsProject] creates for [ref] in [parent]. */
    fun projectDirFor(ref: RemoteFileRef, parent: Path): Path = parent.resolve(RemoteCopies.cleanSegment(RemotePaths.basename(ref.path).ifEmpty { "device" }))

    private fun reportUpload(project: Project?, target: String, outcome: TransferOutcome) {
        val lines = ArrayList<String>()
        when {
            outcome.cancelled -> {
                lines.add(AutoJs6Bundle.message("remotefs.upload.cancelled", outcome.files))
                outcome.incomplete?.let { lines.add(AutoJs6Bundle.message("remotefs.upload.incomplete", it)) }
            }
            else -> lines.add(AutoJs6Bundle.message("remotefs.upload.done", outcome.files, StringUtil.formatFileSize(outcome.bytes), target))
        }
        if (outcome.skipped > 0) lines.add(AutoJs6Bundle.message("remotefs.upload.skipped", outcome.skipped))
        outcome.failures.firstOrNull()?.let { (path, text) -> lines.add(AutoJs6Bundle.message("remotefs.upload.failed", outcome.failures.size, path, text)) }
        notify(project, lines.joinToString("<br>") { StringUtil.escapeXmlEntities(it) }, outcome)
    }

    private fun reportDownload(project: Project?, target: Path, outcome: TransferOutcome) {
        val lines = ArrayList<String>()
        if (outcome.cancelled) {
            lines.add(AutoJs6Bundle.message("remotefs.download.cancelled", outcome.files))
        } else {
            lines.add(AutoJs6Bundle.message("remotefs.download.done", outcome.files, StringUtil.formatFileSize(outcome.bytes), target.toString()))
        }
        outcome.failures.firstOrNull()?.let { (path, text) -> lines.add(AutoJs6Bundle.message("remotefs.download.failed", outcome.failures.size, path, text)) }
        notify(project, lines.joinToString("<br>") { StringUtil.escapeXmlEntities(it) }, outcome)
    }

    private fun notify(project: Project?, text: String, outcome: TransferOutcome) = when {
        outcome.failures.isNotEmpty() || outcome.incomplete != null -> ConnectionNotifications.warning(project, text)
        else -> ConnectionNotifications.info(project, text)
    }
}
