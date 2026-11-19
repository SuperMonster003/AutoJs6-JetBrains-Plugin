package io.github.supermonster003.autojs6.jetbrains.connection.toolwindow

import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.content.ContentFactory
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle

/**
 * Side tool window `AutoJs6` (D6). P2.8 fills the "Devices" area; the "Device files" area below it is added by P5.1
 * (it then wraps [DevicesPanel] and its own panel in a vertical splitter).
 */
class AutoJs6ToolWindowFactory : ToolWindowFactory, DumbAware {

    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val devices = DevicesPanel(project, toolWindow.disposable)
        val content = ContentFactory.getInstance().createContent(devices, AutoJs6Bundle.message("connection.devices.title"), false)
        content.isCloseable = false
        content.preferredFocusableComponent = devices.list
        toolWindow.contentManager.addContent(content)
    }

    companion object {
        const val ID: String = "AutoJs6"
    }
}
