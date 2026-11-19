package io.github.supermonster003.autojs6.jetbrains.remotefs.actions

import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.InputValidatorEx
import com.intellij.openapi.ui.MessageDialogBuilder
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VirtualFile
import io.github.supermonster003.autojs6.devprotocol.request.RemotePaths
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionNotifications
import io.github.supermonster003.autojs6.jetbrains.log.AutoJs6LogService
import io.github.supermonster003.autojs6.jetbrains.remotefs.DeviceFilesService
import io.github.supermonster003.autojs6.jetbrains.remotefs.RemoteFileRef
import io.github.supermonster003.autojs6.jetbrains.remotefs.RemoteFsErrors
import io.github.supermonster003.autojs6.jetbrains.remotefs.copies.RemoteCopyOpener
import io.github.supermonster003.autojs6.jetbrains.remotefs.ops.RemoteFileOps
import java.awt.datatransfer.StringSelection
import java.nio.file.Files
import java.nio.file.Path

/*
 * Actions on device files (P5.3 - P5.5), in the context menu of the "Device files" area and of the Project view device
 * nodes (P5.8). They read the selection from RemoteFsDataKeys.FILES; what they may do (T122):
 * - new file / new folder / upload: one selected folder, or the folder of one selected file; the device connected;
 * - rename: one entry that is not a root; delete: entries that are not roots, all of one device; both connected;
 * - run: files only, of one device, connected (script.run runs the file as it is on the device);
 * - download: entries of one device, connected; download as project: one folder;
 * - copy path: any entries, also of a disconnected device.
 */

/** Base of the actions that work on the device folder of the selection (a selected folder, or the folder of a file). */
abstract class RemoteFolderAction : RemoteFsAction() {

    /** The folder to work in: the selected folder or root, or the folder of the selected file (one entry only). */
    protected fun targetFolder(e: AnActionEvent): RemoteFileRef? {
        val ref = refs(e).singleOrNull() ?: return null
        if (cache.connection(ref.deviceId) == null) return null
        return if (ref.isDirectory) ref else RemoteFileRef(ref.deviceId, RemotePaths.dirname(ref.path), isDirectory = true)
    }

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabled = e.project != null && targetFolder(e) != null
    }
}

/** Validates a device file name in the input dialogs (empty, path separators, `.` and `..`). */
private object NameValidator : InputValidatorEx {
    override fun getErrorText(inputString: String): String? = RemoteFileOps.nameProblem(inputString)

    override fun checkInput(inputString: String): Boolean = getErrorText(inputString) == null

    override fun canClose(inputString: String): Boolean = checkInput(inputString)
}

private val service: DeviceFilesService get() = DeviceFilesService.getInstance()

private fun nameRange(name: String): TextRange = TextRange(0, name.lastIndexOf('.').takeIf { it > 0 } ?: name.length)

/** Creates an empty file in the folder and opens it (as a local copy, P5.2). The name defaults to `untitled.js`. */
class NewDeviceFileAction : RemoteFolderAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val folder = targetFolder(e) ?: return
        val initial = "untitled.js"
        val name = Messages.showInputDialog(
            project, AutoJs6Bundle.message("remotefs.new.file.prompt", folder.path), AutoJs6Bundle.message("remotefs.new.file.title"),
            null, initial, NameValidator, nameRange(initial),
        ) ?: return
        RemoteFsTasks.run(project, AutoJs6Bundle.message("remotefs.task.create", name), false, { indicator ->
            service.ops.createFile(folder.deviceId, folder.path, name, indicator)
        }, failed = { error ->
            ConnectionNotifications.error(project, AutoJs6Bundle.message("remotefs.new.failed", name, RemoteFsErrors.describe(error)))
        }) { path -> RemoteCopyOpener.open(project, folder.deviceId, path) }
    }
}

/** Creates a folder in the folder (a name in use fails, T120). */
class NewDeviceFolderAction : RemoteFolderAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val folder = targetFolder(e) ?: return
        val name = Messages.showInputDialog(
            project, AutoJs6Bundle.message("remotefs.new.folder.prompt", folder.path), AutoJs6Bundle.message("remotefs.new.folder.title"),
            null, "", NameValidator,
        ) ?: return
        RemoteFsTasks.run(project, AutoJs6Bundle.message("remotefs.task.create", name), false, { indicator ->
            service.ops.createDirectory(folder.deviceId, folder.path, name, indicator)
        }, failed = { error ->
            ConnectionNotifications.error(project, AutoJs6Bundle.message("remotefs.new.failed", name, RemoteFsErrors.describe(error)))
        })
    }
}

/** Renames one entry within its folder, never replacing another one; open local copies follow (T120). */
class RenameDeviceFileAction : RemoteFsAction() {
    private fun target(e: AnActionEvent): RemoteFileRef? =
        refs(e).singleOrNull()?.takeIf { !it.isRoot && cache.connection(it.deviceId) != null }

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabled = e.project != null && target(e) != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val ref = target(e) ?: return
        val current = RemotePaths.basename(ref.path)
        val name = Messages.showInputDialog(
            project, AutoJs6Bundle.message("remotefs.rename.prompt", ref.path), AutoJs6Bundle.message("remotefs.rename.title"),
            null, current, NameValidator, if (ref.isDirectory) TextRange(0, current.length) else nameRange(current),
        ) ?: return
        if (name == current) return
        RemoteFsTasks.run(project, AutoJs6Bundle.message("remotefs.task.rename", current), false, { indicator ->
            service.ops.rename(ref, name, indicator)
        }, failed = { error ->
            ConnectionNotifications.error(project, AutoJs6Bundle.message("remotefs.rename.failed", current, RemoteFsErrors.describe(error)))
        })
    }
}

/** Deletes entries after a confirmation, folders with everything in them (like the VSCode extension). */
class DeleteDeviceFileAction : RemoteFsAction() {
    private fun targets(e: AnActionEvent): List<RemoteFileRef>? {
        val refs = refs(e)
        if (refs.isEmpty() || refs.any { it.isRoot } || refs.map { it.deviceId }.distinct().size != 1) return null
        return refs.takeIf { cache.connection(refs.first().deviceId) != null }
    }

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabled = e.project != null && targets(e) != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val refs = targets(e) ?: return
        val deviceName = cache.device(refs.first().deviceId)?.name ?: refs.first().deviceId
        val single = refs.singleOrNull()
        val message = when {
            single == null -> AutoJs6Bundle.message("remotefs.delete.confirm.many", refs.size, deviceName)
            single.isDirectory -> AutoJs6Bundle.message("remotefs.delete.confirm.folder", single.path, deviceName)
            else -> AutoJs6Bundle.message("remotefs.delete.confirm.file", single.path, deviceName)
        }
        val confirmed = MessageDialogBuilder.okCancel(AutoJs6Bundle.message("remotefs.delete.title"), message)
            .yesText(AutoJs6Bundle.message("remotefs.delete.button")).asWarning().ask(project)
        if (!confirmed) return
        RemoteFsTasks.run(project, AutoJs6Bundle.message("remotefs.task.delete", deviceName), true, { indicator ->
            service.ops.delete(refs, indicator)
        }) { failures ->
            val (ref, error) = failures.entries.firstOrNull()?.toPair() ?: return@run
            val text = if (failures.size == 1) {
                AutoJs6Bundle.message("remotefs.delete.failed", ref.path, RemoteFsErrors.describe(error))
            } else {
                AutoJs6Bundle.message("remotefs.delete.failed.many", failures.size, ref.path, RemoteFsErrors.describe(error))
            }
            ConnectionNotifications.error(project, text)
        }
    }
}

/** Copies the device paths of the selection (one per line). */
class CopyDevicePathAction : RemoteFsAction() {
    override fun update(e: AnActionEvent) {
        e.presentation.isEnabled = refs(e).isNotEmpty()
    }

    override fun actionPerformed(e: AnActionEvent) {
        val refs = refs(e).ifEmpty { return }
        CopyPasteManager.getInstance().setContents(StringSelection(refs.joinToString("\n") { it.path }))
    }
}

/**
 * Runs the selected scripts on the device as they are there (`script.run`, T122) and shows the device log tab of the
 * project (`AutoJs6 Log`, P3); without a log tab a notification says what was started.
 */
class RunDeviceFileAction : RemoteFsAction() {
    private fun targets(e: AnActionEvent): List<RemoteFileRef>? {
        val refs = refs(e)
        if (refs.isEmpty() || refs.any { it.isDirectory } || refs.map { it.deviceId }.distinct().size != 1) return null
        return refs.takeIf { cache.connection(refs.first().deviceId) != null }
    }

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabled = e.project != null && targets(e) != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val refs = targets(e) ?: return
        val deviceId = refs.first().deviceId
        val deviceName = cache.device(deviceId)?.name ?: deviceId
        RemoteFsTasks.run(project, AutoJs6Bundle.message("remotefs.task.run", deviceName), false, { indicator ->
            for (ref in refs) service.ops.run(deviceId, ref.path, indicator)
        }, failed = { error ->
            ConnectionNotifications.error(project, AutoJs6Bundle.message("remotefs.run.failed", refs.first().path, RemoteFsErrors.describe(error)))
        }) {
            if (!AutoJs6LogService.getInstance(project).showDeviceLog(deviceId)) {
                ConnectionNotifications.info(project, AutoJs6Bundle.message("remotefs.run.started", refs.joinToString(", ") { RemotePaths.basename(it.path) }, deviceName))
            }
        }
    }
}

/** Uploads the file of the selected editor (saved first) into the folder; a file of the same name is replaced. */
class UploadCurrentFileAction : RemoteFolderAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val folder = targetFolder(e) ?: return
        val file = currentFile(project)
        if (file == null) {
            ConnectionNotifications.warning(project, AutoJs6Bundle.message("remotefs.upload.none"))
            return
        }
        FileDocumentManager.getInstance().getDocument(file)?.let { FileDocumentManager.getInstance().saveDocument(it) }
        RemoteFsTasks.upload(project, folder.deviceId, folder.path, listOf(file.toNioPath()))
    }

    private fun currentFile(project: Project): VirtualFile? =
        FileEditorManager.getInstance(project).selectedEditor?.file?.takeIf { it.isInLocalFileSystem && !it.isDirectory }
}

/** Uploads files chosen in a dialog into the folder (several at once); files of the same name are replaced. */
class UploadFilesAction : RemoteFolderAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val folder = targetFolder(e) ?: return
        val descriptor = FileChooserDescriptorFactory.createMultipleFilesNoJarsDescriptor()
            .withTitle(AutoJs6Bundle.message("remotefs.upload.choose.files"))
            .withDescription(AutoJs6Bundle.message("remotefs.upload.choose.description", folder.path))
        val files = FileChooser.chooseFiles(descriptor, project, null).filter { it.isInLocalFileSystem && !it.isDirectory }
        if (files.isNotEmpty()) RemoteFsTasks.upload(project, folder.deviceId, folder.path, files.map { it.toNioPath() })
    }
}

/**
 * Uploads folders chosen in a dialog into the folder, with everything in them: empty folders too, folders of the same
 * name merged, files of the same name replaced, symbolic links skipped (P5.4).
 */
class UploadFoldersAction : RemoteFolderAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val folder = targetFolder(e) ?: return
        val descriptor = FileChooserDescriptorFactory.createMultipleFoldersDescriptor()
            .withTitle(AutoJs6Bundle.message("remotefs.upload.choose.folders"))
            .withDescription(AutoJs6Bundle.message("remotefs.upload.choose.description", folder.path))
        val folders = FileChooser.chooseFiles(descriptor, project, null).filter { it.isInLocalFileSystem && it.isDirectory }
        if (folders.isNotEmpty()) RemoteFsTasks.upload(project, folder.deviceId, folder.path, folders.map { it.toNioPath() })
    }
}

/** Downloads the selection into a local folder chosen in a dialog (asks before replacing or merging, P5.5). */
class DownloadDeviceFilesAction : RemoteFsAction() {
    private fun targets(e: AnActionEvent): List<RemoteFileRef>? {
        val refs = refs(e)
        if (refs.isEmpty() || refs.map { it.deviceId }.distinct().size != 1) return null
        return refs.takeIf { cache.connection(refs.first().deviceId) != null }
    }

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabled = e.project != null && targets(e) != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val refs = targets(e) ?: return
        val descriptor = FileChooserDescriptorFactory.createSingleFolderDescriptor()
            .withTitle(AutoJs6Bundle.message("remotefs.download.choose"))
            .withDescription(AutoJs6Bundle.message("remotefs.download.choose.description"))
        val target = FileChooser.chooseFiles(descriptor, project, null).firstOrNull()?.takeIf { it.isInLocalFileSystem }?.toNioPath() ?: return
        val existing = refs.map { RemoteFsTasks.projectDirFor(it, target) }.filter { Files.exists(it) }
        if (existing.isNotEmpty() && !confirmReplace(project, target, existing)) return
        RemoteFsTasks.download(project, refs, target)
    }
}

/** Downloads one device folder into a local folder of the same name and opens it as a project (P5.5). */
class DownloadAsProjectAction : RemoteFsAction() {
    private fun target(e: AnActionEvent): RemoteFileRef? =
        refs(e).singleOrNull()?.takeIf { it.isDirectory && cache.connection(it.deviceId) != null }

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabled = e.project != null && target(e) != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val ref = target(e) ?: return
        val name = RemotePaths.basename(ref.path)
        val descriptor = FileChooserDescriptorFactory.createSingleFolderDescriptor()
            .withTitle(AutoJs6Bundle.message("remotefs.project.choose"))
            .withDescription(AutoJs6Bundle.message("remotefs.project.choose.description", name))
        val parent = FileChooser.chooseFiles(descriptor, project, null).firstOrNull()?.takeIf { it.isInLocalFileSystem }?.toNioPath() ?: return
        val projectDir = RemoteFsTasks.projectDirFor(ref, parent)
        if (Files.exists(projectDir) && !confirmReplace(project, parent, listOf(projectDir))) return
        RemoteFsTasks.downloadAsProject(project, ref, parent)
    }
}

/** Asks before a download replaces files or merges into folders that already exist in [target]. */
private fun confirmReplace(project: Project, target: Path, existing: List<Path>): Boolean {
    val names = existing.take(5).joinToString(", ") { it.fileName.toString() } + if (existing.size > 5) ", ..." else ""
    return MessageDialogBuilder.okCancel(AutoJs6Bundle.message("remotefs.download.exists.title"), AutoJs6Bundle.message("remotefs.download.exists", target.toString(), names))
        .yesText(AutoJs6Bundle.message("remotefs.download.exists.button")).asWarning().ask(project)
}
