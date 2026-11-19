package io.github.supermonster003.autojs6.jetbrains.connection.actions

import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.actionSystem.ex.ComboBoxAction
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareToggleAction
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Icons
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6DeviceService
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6TargetDeviceService
import javax.swing.JComponent

/**
 * Target device selector on the main toolbar (P2.9, D15): "All devices (N)" or one connected device. Without devices it
 * reads "Connect device..." and its popup offers the connection methods.
 */
class TargetDeviceComboAction : ComboBoxAction(), DumbAware {

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val project = e.project
        val presentation = e.presentation
        if (project == null) {
            presentation.isEnabledAndVisible = false
            return
        }
        val connections = AutoJs6DeviceService.getInstance().connections
        val selected = AutoJs6TargetDeviceService.getInstance(project).selectedConnection(connections)
        presentation.isEnabledAndVisible = true
        presentation.icon = AutoJs6Icons.Device
        presentation.text = label(connections, selected)
        presentation.description = AutoJs6Bundle.message("connection.target.description")
    }

    override fun createPopupActionGroup(button: JComponent, context: DataContext): DefaultActionGroup {
        val group = DefaultActionGroup()
        val project = com.intellij.openapi.actionSystem.CommonDataKeys.PROJECT.getData(context) ?: return group
        val target = AutoJs6TargetDeviceService.getInstance(project)
        val connections = AutoJs6DeviceService.getInstance().connections
        if (connections.isNotEmpty()) {
            group.add(SelectTarget(target, null, AutoJs6Bundle.message("connection.target.all", connections.size)))
            connections.forEach { group.add(SelectTarget(target, it, it.toString())) }
            group.add(Separator.getInstance())
        }
        ActionManager.getInstance().getAction(ConnectDeviceAction.POPUP_GROUP)?.let { group.add(it) }
        return group
    }

    private class SelectTarget(private val target: AutoJs6TargetDeviceService, private val connection: DeviceConnection?, text: String) :
        DumbAwareToggleAction(text, null, if (connection == null) AllIcons.Actions.GroupByModule else AutoJs6Icons.Device) {

        override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

        override fun isSelected(e: AnActionEvent): Boolean {
            val selected = target.selectedConnection()
            return if (connection == null) selected == null else selected?.deviceId == connection.deviceId
        }

        override fun setSelected(e: AnActionEvent, state: Boolean) {
            if (state || connection != null) target.select(connection)
        }
    }

    companion object {
        /** Text of the combo box: the selected device, "All devices (N)" or "Connect device...". */
        fun label(connections: List<DeviceConnection>, selected: DeviceConnection?): String = when {
            connections.isEmpty() -> AutoJs6Bundle.message("connection.target.none")
            selected != null -> selected.deviceName
            else -> AutoJs6Bundle.message("connection.target.all", connections.size)
        }
    }
}
