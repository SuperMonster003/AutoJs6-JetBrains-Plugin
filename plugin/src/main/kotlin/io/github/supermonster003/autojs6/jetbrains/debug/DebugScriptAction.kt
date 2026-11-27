package io.github.supermonster003.autojs6.jetbrains.debug

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import io.github.supermonster003.autojs6.devprotocol.debug.DebugConfigs
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6DataKeys
import io.github.supermonster003.autojs6.jetbrains.run.AutoJs6RunAction

/**
 * "Debug AutoJs6 Script" (3-Probe P9.2 item 1): debugs the one Rhino script of the context (the selection, otherwise the
 * selected editor, like the run actions) on the device of the context, otherwise the target selector's device.
 * Node.js scripts are left to P9.3; context menus hide the action when there is no such script (T100).
 */
class DebugScriptAction : DumbAwareAction() {

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val project = e.project
        if (project == null) {
            e.presentation.isEnabledAndVisible = false
            return
        }
        val file = script(e, project)
        e.presentation.isEnabled = file != null
        e.presentation.isVisible = file != null || !AutoJs6RunAction.isContextMenu(e)
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val file = script(e, project) ?: return
        val device = e.getData(AutoJs6DataKeys.DEVICE)?.takeIf { it.isAttached }
        val settings = DebugSettings(name = file.name, path = FileUtil.toSystemIndependentName(file.path))
        AutoJs6DebugService.getInstance(project).start(settings, device)
    }

    companion object {
        /** The script to debug: exactly one Rhino or Node.js script in the context (3-Probe P9.3), `null` otherwise. */
        fun script(e: AnActionEvent, project: Project): VirtualFile? =
            AutoJs6RunAction.files(e, project).singleOrNull()?.takeIf { DebugConfigs.scriptKindOf(it.name).isDebuggable }
    }
}
