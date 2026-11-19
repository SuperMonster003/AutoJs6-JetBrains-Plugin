package io.github.supermonster003.autojs6.jetbrains.log

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6DataKeys

/** Bottom tool window `AutoJs6 Log` (D6, P3.4): the tabs come from [AutoJs6LogService]. */
class AutoJs6LogToolWindowFactory : ToolWindowFactory, DumbAware {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        AutoJs6LogService.getInstance(project).install(toolWindow)
    }
}

/** Starts collecting device logs when a project opens, before `AutoJs6 Log` is shown (P3.4). Skipped in unit test mode. */
class AutoJs6LogStartupActivity : ProjectActivity {
    override suspend fun execute(project: Project) {
        if (ApplicationManager.getApplication().isUnitTestMode) return
        AutoJs6LogService.getInstance(project)
    }
}

/** "Show Log" of a device (device list: context menu and double click, P3.4). */
class ShowDeviceLogAction : DumbAwareAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val device = e.getData(AutoJs6DataKeys.DEVICE)
        e.presentation.isEnabledAndVisible = e.project != null && device != null
        e.presentation.isEnabled = e.presentation.isEnabled && device?.isAttached == true
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val device = e.getData(AutoJs6DataKeys.DEVICE) ?: return
        AutoJs6LogService.getInstance(project).showDeviceLog(device, focus = true)
    }
}
