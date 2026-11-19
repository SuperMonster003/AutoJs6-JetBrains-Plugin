package io.github.supermonster003.autojs6.jetbrains.remotefs.copies

import com.intellij.codeInsight.daemon.impl.analysis.DefaultHighlightingSettingProvider
import com.intellij.codeInsight.daemon.impl.analysis.FileHighlightingSetting
import com.intellij.ide.AppLifecycleListener
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.fileEditor.impl.EditorTabTitleProvider
import com.intellij.openapi.fileEditor.impl.NonProjectFileWritingAccessExtension
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectCloseListener
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileContentChangeEvent
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.ui.EditorNotificationPanel
import com.intellij.ui.EditorNotificationProvider
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import java.util.function.Function
import javax.swing.JComponent

/*
 * Platform extensions of the local copies (P5.2, registered in autojs6-remotefs.xml): the banner, the tab title with the
 * device name, writing without the "non-project file" question, highlighting like a project file (T71), and the
 * listeners for saves, editors and closing projects.
 */

/** What the banner of a copy says and offers; `null` = no banner (a synced copy of a connected device). */
class RemoteCopyBannerState(val text: String, val warning: Boolean, val actions: List<RemoteCopyBannerState.Action>) {
    enum class Action(val key: String) {
        RETRY("remotefs.copy.action.retry"),
        COMPARE("remotefs.copy.action.compare"),
        OVERWRITE("remotefs.copy.action.overwrite"),
        USE_DEVICE("remotefs.copy.action.use.device"),
        RECREATE("remotefs.copy.action.recreate"),
        DISCARD("remotefs.copy.action.discard"),
    }

    companion object {
        fun of(engine: RemoteFiles, copy: RemoteCopy): RemoteCopyBannerState? {
            val device = copy.deviceName
            val failure = copy.error?.let { " ($it)" }.orEmpty()
            return when (copy.state) {
                RemoteCopy.State.UPLOADING -> RemoteCopyBannerState(AutoJs6Bundle.message("remotefs.copy.banner.uploading", device), false, emptyList())
                RemoteCopy.State.PENDING -> RemoteCopyBannerState(
                    AutoJs6Bundle.message("remotefs.copy.banner.pending", device, copy.error ?: AutoJs6Bundle.message("remotefs.error.not.connected", device)),
                    true,
                    listOf(Action.RETRY),
                )
                RemoteCopy.State.CONFLICT -> if (copy.deviceDeleted) {
                    RemoteCopyBannerState(AutoJs6Bundle.message("remotefs.copy.banner.deleted", device) + failure, true, listOf(Action.RECREATE, Action.DISCARD))
                } else {
                    RemoteCopyBannerState(AutoJs6Bundle.message("remotefs.copy.banner.conflict", device) + failure, true, listOf(Action.COMPARE, Action.OVERWRITE, Action.USE_DEVICE))
                }
                RemoteCopy.State.SYNCED -> if (engine.cache.connection(copy.deviceId) == null) {
                    RemoteCopyBannerState(AutoJs6Bundle.message("remotefs.copy.banner.offline", device), false, emptyList())
                } else {
                    null
                }
            }
        }
    }
}

/** The banner above a copy: unsent, uploading, conflict, deleted on the device, device disconnected. */
class RemoteCopyBanner : EditorNotificationProvider, DumbAware {

    override fun collectNotificationData(project: Project, file: VirtualFile): Function<in FileEditor, out JComponent?>? {
        val (engine, copy) = RemoteFiles.copyOf(file) ?: return null
        val state = RemoteCopyBannerState.of(engine, copy) ?: return null
        return Function { editor ->
            val status = if (state.warning) EditorNotificationPanel.Status.Warning else EditorNotificationPanel.Status.Info
            EditorNotificationPanel(editor, status).apply {
                setText(state.text)
                for (action in state.actions) createActionLabel(AutoJs6Bundle.message(action.key)) { run(project, engine, copy, action) }
            }
        }
    }

    private fun run(project: Project, engine: RemoteFiles, copy: RemoteCopy, action: RemoteCopyBannerState.Action) {
        when (action) {
            RemoteCopyBannerState.Action.RETRY -> engine.retry(copy)
            RemoteCopyBannerState.Action.COMPARE -> RemoteCopyOpener.compare(project, engine, copy)
            RemoteCopyBannerState.Action.OVERWRITE, RemoteCopyBannerState.Action.RECREATE -> engine.overwrite(copy)
            RemoteCopyBannerState.Action.USE_DEVICE -> if (confirm(project, "remotefs.copy.use.device.confirm", copy, action)) engine.useDeviceVersion(copy)
            RemoteCopyBannerState.Action.DISCARD -> if (confirm(project, "remotefs.copy.discard.confirm", copy, action)) engine.discard(copy)
        }
    }

    private fun confirm(project: Project, key: String, copy: RemoteCopy, action: RemoteCopyBannerState.Action): Boolean =
        Messages.showOkCancelDialog(
            project,
            AutoJs6Bundle.message(key, copy.name),
            AutoJs6Bundle.message("remotefs.copy.confirm.title"),
            AutoJs6Bundle.message(action.key),
            Messages.getCancelButton(),
            Messages.getWarningIcon(),
        ) == Messages.OK
}

/** Copies are written without the "edit a non-project file?" question. */
class RemoteCopyWritingAccess : NonProjectFileWritingAccessExtension {
    override fun isWritable(file: VirtualFile): Boolean = RemoteFiles.copyOf(file) != null
}

/** Tab title `name [device]` (the device file name, which follows a rename on the device), tooltip with the device path. */
class RemoteCopyTabTitle : EditorTabTitleProvider {
    override fun getEditorTabTitle(project: Project, file: VirtualFile): String? =
        RemoteFiles.copyOf(file)?.second?.let { AutoJs6Bundle.message("remotefs.copy.tab.title", it.name, it.deviceName) }

    override fun getEditorTabTooltipText(project: Project, file: VirtualFile): String? =
        RemoteFiles.copyOf(file)?.second?.let { AutoJs6Bundle.message("remotefs.copy.tab.tooltip", it.deviceName, it.remotePath) }
}

/** Copies lie outside the project; they are highlighted (syntax errors, inspections) like project files (T71). */
class RemoteCopyHighlighting : DefaultHighlightingSettingProvider(), DumbAware {
    override fun getDefaultSetting(project: Project, file: VirtualFile): FileHighlightingSetting? =
        if (RemoteFiles.copyOf(file) != null) FileHighlightingSetting.FORCE_HIGHLIGHTING else null
}

/** Uploads saved copies (a save, not a change from outside the IDE). */
class RemoteCopySaveListener : BulkFileListener {
    override fun after(events: List<VFileEvent>) {
        for (event in events) {
            if (event !is VFileContentChangeEvent || !event.isFromSave) continue
            RemoteFiles.copyOf(event.file, create = false)?.first?.saved(event.file)
        }
    }
}

/** Checks a copy when its editor opens (restored tabs) and releases it after its editor closes. */
class RemoteCopyEditorListener : FileEditorManagerListener {
    override fun fileOpened(source: FileEditorManager, file: VirtualFile) {
        RemoteFiles.copyOf(file)?.first?.opened(file)
    }

    override fun fileClosed(source: FileEditorManager, file: VirtualFile) {
        RemoteFiles.copyOf(file)?.first?.closed(source.project, file)
    }
}

/** Tabs closed by closing a project come back with it; their copies are kept. */
class RemoteCopyProjectListener : ProjectCloseListener {
    override fun projectClosing(project: Project) = RemoteFiles.projectClosing(project)

    override fun projectClosed(project: Project) = RemoteFiles.projectClosed(project)
}

/** Tabs closed by exiting the IDE come back on the next start; their copies are kept. */
class RemoteCopyAppListener : AppLifecycleListener {
    override fun appWillBeClosed(isRestart: Boolean) = RemoteFiles.appWillBeClosed()
}
