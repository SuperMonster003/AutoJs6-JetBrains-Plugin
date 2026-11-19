package io.github.supermonster003.autojs6.jetbrains.connection.toolwindow

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.DataSink
import com.intellij.openapi.actionSystem.UiDataProvider
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.SimpleToolWindowPanel
import com.intellij.ui.AnimatedIcon
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.DoubleClickListener
import com.intellij.ui.PopupHandler
import com.intellij.ui.ScrollPaneFactory
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBList
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Icons
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6DataKeys
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6DeviceService
import io.github.supermonster003.autojs6.jetbrains.connection.actions.ConnectDeviceAction
import io.github.supermonster003.autojs6.jetbrains.connection.ui.QrCodeDialog
import java.awt.event.MouseEvent
import javax.swing.DefaultListModel
import javax.swing.JList
import javax.swing.ListSelectionModel

/**
 * The "Devices" area of the side tool window `AutoJs6` (P2.8, D6): one row per connected device (name, address, how it
 * connected, AutoJs6 and protocol version), devices waiting for an answer (P2.7) and reconnect loops. Right click shows
 * the group `AutoJs6.DevicePopup` (later stages add show log, run, save, browse files); a double click runs the action
 * `AutoJs6.ShowDeviceLog` when it exists (P3.4). Without devices the list explains how to connect.
 */
class DevicesPanel(private val project: Project, parent: Disposable) : SimpleToolWindowPanel(true, true), UiDataProvider, Disposable {

    private val service = AutoJs6DeviceService.getInstance()
    private val model = DefaultListModel<DeviceEntry>()
    val list = JBList(model)

    init {
        list.selectionMode = ListSelectionModel.SINGLE_SELECTION
        list.cellRenderer = Renderer()
        setupEmptyText()
        val toolbar = ActionManager.getInstance().createActionToolbar(ActionPlaces.TOOLWINDOW_CONTENT, ActionManager.getInstance().getAction(TOOLBAR_GROUP) as ActionGroup, true)
        toolbar.targetComponent = this
        setToolbar(toolbar.component)
        setContent(ScrollPaneFactory.createScrollPane(list, true))
        PopupHandler.installPopupMenu(list, PopupGroup(), ActionPlaces.TOOLWINDOW_POPUP)
        object : DoubleClickListener() {
            override fun onDoubleClick(event: MouseEvent): Boolean {
                val entry = list.selectedValue as? DeviceEntry.Connected ?: return false
                val action = ActionManager.getInstance().getAction(DEFAULT_DEVICE_ACTION) ?: return false
                ActionManager.getInstance().tryToExecute(action, event, list, ActionPlaces.TOOLWINDOW_CONTENT, true)
                return entry.connection.isAttached
            }
        }.installOn(list)
        ApplicationManager.getApplication().messageBus.connect(this).subscribe(AutoJs6DeviceService.TOPIC, AutoJs6DeviceService.DevicesListener {
            ApplicationManager.getApplication().invokeLater({ refresh() }, ModalityState.any()) { project.isDisposed }
        })
        com.intellij.openapi.util.Disposer.register(parent, this)
        refresh()
    }

    private fun setupEmptyText() {
        val text = list.emptyText
        text.clear()
        text.appendLine(AutoJs6Bundle.message("connection.devices.empty"))
        text.appendLine(AutoJs6Bundle.message("connection.devices.connect"), SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES) { ConnectDeviceAction.perform(list) }
        text.appendLine(AutoJs6Bundle.message("connection.qr.show"), SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES) { QrCodeDialog.show(project) }
        text.appendLine(AutoJs6Bundle.message("connection.devices.empty.hint"), SimpleTextAttributes.GRAYED_ATTRIBUTES, null)
    }

    /** Rebuilds the rows from the service and keeps the selection by key. */
    fun refresh() {
        val selected = list.selectedValue?.key
        val entries = DeviceEntry.current(service)
        model.clear()
        entries.forEach { model.addElement(it) }
        entries.indexOfFirst { it.key == selected }.takeIf { it >= 0 }?.let { list.selectedIndex = it }
    }

    val entries: List<DeviceEntry> get() = (0 until model.size()).map { model.get(it) }

    override fun uiDataSnapshot(sink: DataSink) {
        when (val entry = list.selectedValue) {
            is DeviceEntry.Connected -> sink.set(AutoJs6DataKeys.DEVICE, entry.connection)
            is DeviceEntry.AwaitingApproval -> sink.set(AutoJs6DataKeys.DEVICE, entry.connection)
            else -> Unit
        }
    }

    override fun dispose() = Unit

    /** Device actions for connected devices, the three answers for waiting ones, retry / stop for reconnect loops. */
    private inner class PopupGroup : ActionGroup() {
        override fun getChildren(e: com.intellij.openapi.actionSystem.AnActionEvent?): Array<com.intellij.openapi.actionSystem.AnAction> {
            val manager = ActionManager.getInstance()
            return when (val entry = list.selectedValue) {
                is DeviceEntry.Connected -> listOfNotNull(manager.getAction(DEVICE_POPUP_GROUP)).toTypedArray()
                is DeviceEntry.AwaitingApproval -> listOfNotNull(manager.getAction(PAIRING_POPUP_GROUP)).toTypedArray()
                is DeviceEntry.Reconnecting -> arrayOf(
                    object : com.intellij.openapi.project.DumbAwareAction(AutoJs6Bundle.message("connection.reconnect.retry.now"), null, AllIcons.Actions.Refresh) {
                        override fun actionPerformed(e: com.intellij.openapi.actionSystem.AnActionEvent) {
                            service.manager.retryNow(entry.session.target.key)
                        }
                    },
                    object : com.intellij.openapi.project.DumbAwareAction(AutoJs6Bundle.message("connection.reconnect.stop"), null, AllIcons.Actions.Suspend) {
                        override fun actionPerformed(e: com.intellij.openapi.actionSystem.AnActionEvent) {
                            service.manager.cancelReconnect(entry.session.target.key)
                        }
                    },
                )
                null -> emptyArray()
            }
        }
    }

    private class Renderer : ColoredListCellRenderer<DeviceEntry>() {
        override fun customizeCellRenderer(list: JList<out DeviceEntry>, value: DeviceEntry, index: Int, selected: Boolean, hasFocus: Boolean) {
            when (value) {
                is DeviceEntry.Connected -> {
                    icon = AutoJs6Icons.Device
                    append(value.connection.deviceName, SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES)
                    append("   " + DeviceEntry.details(value.connection), SimpleTextAttributes.GRAYED_ATTRIBUTES)
                    toolTipText = DeviceEntry.tooltip(value.connection)
                }
                is DeviceEntry.AwaitingApproval -> {
                    icon = AllIcons.General.QuestionDialog
                    append(value.connection.deviceName, SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES)
                    append("   ${value.connection.remoteAddress}  |  " + AutoJs6Bundle.message("connection.devices.awaiting"), SimpleTextAttributes.GRAYED_ATTRIBUTES)
                }
                is DeviceEntry.Reconnecting -> {
                    icon = AnimatedIcon.Default.INSTANCE
                    append(value.session.target.describe(), SimpleTextAttributes.REGULAR_ATTRIBUTES)
                    append("   " + AutoJs6Bundle.message("connection.devices.reconnecting") + "  |  " + DeviceEntry.reconnectDetails(value.session), SimpleTextAttributes.GRAYED_ATTRIBUTES)
                }
            }
        }
    }

    companion object {
        const val TOOLBAR_GROUP: String = "AutoJs6.DevicesToolbar"
        const val DEVICE_POPUP_GROUP: String = "AutoJs6.DevicePopup"
        const val PAIRING_POPUP_GROUP: String = "AutoJs6.PairingPopup"

        /** Registered by P3.4 (log tool window); the double click does nothing until then. */
        const val DEFAULT_DEVICE_ACTION: String = "AutoJs6.ShowDeviceLog"
    }
}
