package io.github.supermonster003.autojs6.jetbrains.run

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.PlatformCoreDataKeys
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import io.github.supermonster003.autojs6.devprotocol.command.ScriptCommand
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6DataKeys
import java.awt.Component

/**
 * Base of the run, stop and save actions (P3.1). They send right away, without a run session (T102): the session of
 * P3.3 belongs to run configurations.
 *
 * Files: the selection of the project view or the editor (`VIRTUAL_FILE_ARRAY` / `VIRTUAL_FILE`) when the context has
 * one, otherwise the selected editor (toolbars, Tools menu, device list). Visibility (T100): context menus hide the
 * action when there is no script file, other places show it disabled.
 * Targets: the device of the context (device list, [AutoJs6DataKeys.DEVICE]), otherwise the target selector (D15).
 */
abstract class AutoJs6RunAction : DumbAwareAction() {

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    protected open val needsFiles: Boolean get() = true

    override fun update(e: AnActionEvent) {
        val project = e.project
        if (project == null) {
            e.presentation.isEnabledAndVisible = false
            return
        }
        if (!needsFiles) {
            e.presentation.isEnabledAndVisible = true
            return
        }
        val files = files(e, project)
        e.presentation.isEnabled = files.isNotEmpty()
        e.presentation.isVisible = files.isNotEmpty() || !isContextMenu(e)
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val files = if (needsFiles) files(e, project).ifEmpty { return } else emptyList()
        val service = AutoJs6RunService.getInstance(project)
        val connections = service.connections()
        if (connections.isEmpty()) {
            service.guideNoDevice(component(e))
            return
        }
        val device = e.getData(AutoJs6DataKeys.DEVICE)?.takeIf { it.isAttached }
        val targets = when {
            device != null -> listOf(device)
            picks -> service.picker.pick(project, connections, title(), service.targets(connections)) ?: return
            else -> service.targets(connections)
        }
        if (targets.isEmpty()) return
        ApplicationManager.getApplication().executeOnPooledThread { perform(service, files, targets) }
    }

    /** `true` for the actions that let the user choose devices ("... on Device...", "... to Device..."). */
    protected open val picks: Boolean get() = false

    protected open fun title(): String = templatePresentation.text ?: ""

    protected abstract fun perform(service: AutoJs6RunService, files: List<VirtualFile>, targets: List<DeviceConnection>)

    companion object {

        /**
         * Script files of the context (T100); empty when there are none. Context menus of files and editors use only their
         * selection; toolbars, menus, shortcuts and device views fall back to the selected editor.
         */
        fun files(e: AnActionEvent, project: Project): List<VirtualFile> {
            val selected = (e.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY)?.toList() ?: listOfNotNull(e.getData(CommonDataKeys.VIRTUAL_FILE)))
                .filter { ScriptSources.isScript(it) }.distinct()
            if (selected.isNotEmpty() || (isContextMenu(e) && e.getData(AutoJs6DataKeys.DEVICE) == null)) return selected
            return listOfNotNull(FileEditorManager.getInstance(project).selectedFiles.firstOrNull { ScriptSources.isScript(it) })
        }

        /**
         * Right-click menus of files, editors and tool windows, by the action place. `AnActionEvent.isFromContextMenu` is
         * scheduled for removal in 242 and `ActionPlaces.isPopupPlace` is deprecated in 263, so neither works across the
         * supported range without a warning of the plugin verifier.
         */
        fun isContextMenu(e: AnActionEvent): Boolean = e.place.endsWith("Popup") || e.place.startsWith("popup@")

        private fun component(e: AnActionEvent): Component? = e.getData(PlatformCoreDataKeys.CONTEXT_COMPONENT)
    }
}

/** Run the file on the devices of the target selector (`run`). */
class RunScriptAction : AutoJs6RunAction() {
    override fun perform(service: AutoJs6RunService, files: List<VirtualFile>, targets: List<DeviceConnection>) {
        service.sendScripts(ScriptCommand.RUN, files, targets)
    }
}

/** Run the file on devices chosen in a dialog (skipped when one device is connected). */
class RunScriptOnDeviceAction : AutoJs6RunAction() {
    override val picks: Boolean get() = true
    override fun title(): String = AutoJs6Bundle.message("run.picker.title.run")
    override fun perform(service: AutoJs6RunService, files: List<VirtualFile>, targets: List<DeviceConnection>) {
        service.sendScripts(ScriptCommand.RUN, files, targets)
    }
}

/** `rerun` (T61): the host stops the script with the same id and runs it again. */
class RerunScriptAction : AutoJs6RunAction() {
    override fun perform(service: AutoJs6RunService, files: List<VirtualFile>, targets: List<DeviceConnection>) {
        service.sendScripts(ScriptCommand.RERUN, files, targets)
    }
}

/** `stop` with the file's id (T10). */
class StopScriptAction : AutoJs6RunAction() {
    override fun perform(service: AutoJs6RunService, files: List<VirtualFile>, targets: List<DeviceConnection>) {
        service.stopScripts(files, targets)
    }
}

/** `stopAll` on the target devices; needs no file. */
class StopAllScriptsAction : AutoJs6RunAction() {
    override val needsFiles: Boolean get() = false
    override fun perform(service: AutoJs6RunService, files: List<VirtualFile>, targets: List<DeviceConnection>) {
        service.stopAll(targets)
    }
}

/** `save` to the devices of the target selector, with the relative path (setting `keepRelativePath`). */
class SaveToDeviceAction : AutoJs6RunAction() {
    override fun perform(service: AutoJs6RunService, files: List<VirtualFile>, targets: List<DeviceConnection>) {
        service.sendScripts(ScriptCommand.SAVE, files, targets)
    }
}

/** `save` to devices chosen in a dialog. */
class SaveToSpecificDeviceAction : AutoJs6RunAction() {
    override val picks: Boolean get() = true
    override fun title(): String = AutoJs6Bundle.message("run.picker.title.save")
    override fun perform(service: AutoJs6RunService, files: List<VirtualFile>, targets: List<DeviceConnection>) {
        service.sendScripts(ScriptCommand.SAVE, files, targets)
    }
}
