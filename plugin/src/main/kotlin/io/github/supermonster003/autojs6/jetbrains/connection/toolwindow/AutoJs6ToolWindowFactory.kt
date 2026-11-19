package io.github.supermonster003.autojs6.jetbrains.connection.toolwindow

import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.OnePixelSplitter
import com.intellij.ui.content.ContentFactory
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.remotefs.DeviceFilesPanel

/**
 * Side tool window `AutoJs6` (D6): the "Devices" area (P2.8) above the "Device files" area (P5.1, [DeviceFilesPanel]),
 * in a vertical splitter that remembers its position.
 */
class AutoJs6ToolWindowFactory : ToolWindowFactory, DumbAware {

    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val devices = DevicesPanel(project, toolWindow.disposable)
        val files = DeviceFilesPanel(project, toolWindow.disposable)
        val splitter = OnePixelSplitter(true, SPLITTER_KEY, 0.3f).apply {
            firstComponent = devices
            secondComponent = files
        }
        val content = ContentFactory.getInstance().createContent(splitter, AutoJs6Bundle.message("connection.devices.title"), false)
        content.isCloseable = false
        content.preferredFocusableComponent = devices.list
        toolWindow.contentManager.addContent(content)
    }

    companion object {
        const val ID: String = "AutoJs6"
        private const val SPLITTER_KEY: String = "AutoJs6.DevicesFilesSplitter"
    }
}
