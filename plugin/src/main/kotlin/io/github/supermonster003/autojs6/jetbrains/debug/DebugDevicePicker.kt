package io.github.supermonster003.autojs6.jetbrains.debug

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.JComponent
import javax.swing.ListSelectionModel

/** The one device of a debug session when several could be used (T301 i); `null` = cancelled. */
fun interface DebugDevicePicker {
    fun pick(project: Project, connections: List<DeviceConnection>, title: String, preselected: DeviceConnection?): DeviceConnection?

    companion object {
        val DIALOG: DebugDevicePicker = DebugDevicePicker { project, connections, title, preselected ->
            connections.singleOrNull() ?: DebugDevicePickerDialog(project, connections, title, preselected).choose()
        }
    }
}

/** Single choice of connected devices: a debug session runs on one device. */
class DebugDevicePickerDialog(
    project: Project?,
    connections: List<DeviceConnection>,
    title: String,
    preselected: DeviceConnection?,
) : DialogWrapper(project) {

    private val list = JBList(connections).apply {
        selectionMode = ListSelectionModel.SINGLE_SELECTION
        selectedIndex = connections.indexOf(preselected).coerceAtLeast(0)
    }

    init {
        this.title = title
        list.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2 && list.selectedValue != null) doOKAction()
            }
        })
        init()
    }

    override fun createCenterPanel(): JComponent = JBScrollPane(list).apply { preferredSize = JBUI.size(420, 160) }

    override fun getPreferredFocusedComponent(): JComponent = list

    fun choose(): DeviceConnection? = if (showAndGet()) list.selectedValue else null
}
