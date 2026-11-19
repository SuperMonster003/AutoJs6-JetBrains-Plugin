package io.github.supermonster003.autojs6.jetbrains.remotefs.copies

import com.intellij.diff.DiffContentFactory
import com.intellij.diff.DiffManager
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.VirtualFile
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionNotifications
import io.github.supermonster003.autojs6.jetbrains.remotefs.RemoteFileRef
import io.github.supermonster003.autojs6.jetbrains.remotefs.RemoteFsErrors

/**
 * Opens device files in the editor (P5.2, Q30 = A): a cancellable background task fetches the local copy
 * ([RemoteFiles.fetch]) and the copy opens like any local file, so its type follows its extension. Also the "Compare"
 * of a conflict (device version against the local copy).
 */
object RemoteCopyOpener {

    fun open(project: Project, refs: List<RemoteFileRef>, engine: RemoteFiles = RemoteFiles.app()) {
        for (ref in refs) if (!ref.isDirectory) open(project, ref.deviceId, ref.path, engine)
    }

    fun open(project: Project, deviceId: String, path: String, engine: RemoteFiles = RemoteFiles.app()) {
        val name = path.substringAfterLast('/')
        object : Task.Backgroundable(project, AutoJs6Bundle.message("remotefs.open.progress", name), true) {
            private var file: VirtualFile? = null

            override fun run(indicator: ProgressIndicator) {
                file = engine.localFile(engine.fetch(deviceId, path, indicator))
            }

            override fun onSuccess() {
                val file = file ?: return
                if (!project.isDisposed) FileEditorManager.getInstance(project).openFile(file, true)
            }

            override fun onThrowable(error: Throwable) {
                val text = if (error is TooLargeException) {
                    AutoJs6Bundle.message("remotefs.open.too.large", name, StringUtil.formatFileSize(error.size), StringUtil.formatFileSize(error.limit))
                } else {
                    AutoJs6Bundle.message("remotefs.open.failed", name, RemoteFsErrors.describe(error))
                }
                ConnectionNotifications.warning(project, text)
            }
        }.queue()
    }

    /** Shows the device version of [copy] next to the local copy (editable) in the diff viewer. */
    fun compare(project: Project, engine: RemoteFiles, copy: RemoteCopy) {
        object : Task.Backgroundable(project, AutoJs6Bundle.message("remotefs.copy.compare.progress", copy.name), true) {
            private var device: ByteArray? = null

            override fun run(indicator: ProgressIndicator) {
                device = engine.readDevice(copy, indicator)
            }

            override fun onSuccess() {
                val device = device ?: return
                val file = engine.localFile(copy) ?: return
                if (project.isDisposed) return
                val factory = DiffContentFactory.getInstance()
                val request = SimpleDiffRequest(
                    AutoJs6Bundle.message("remotefs.copy.compare.title", copy.name),
                    factory.createFromBytes(project, device, file),
                    factory.create(project, file),
                    AutoJs6Bundle.message("remotefs.copy.compare.device", copy.deviceName),
                    AutoJs6Bundle.message("remotefs.copy.compare.local"),
                )
                DiffManager.getInstance().showDiff(project, request)
            }

            override fun onThrowable(error: Throwable) {
                ConnectionNotifications.warning(project, AutoJs6Bundle.message("remotefs.copy.compare.failed", copy.name, RemoteFsErrors.describe(error)))
            }
        }.queue()
    }
}
