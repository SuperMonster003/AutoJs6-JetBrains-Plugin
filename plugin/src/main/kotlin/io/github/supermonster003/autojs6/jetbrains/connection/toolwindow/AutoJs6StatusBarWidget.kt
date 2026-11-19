package io.github.supermonster003.autojs6.jetbrains.connection.toolwindow

import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.ui.popup.PopupStep
import com.intellij.openapi.ui.popup.util.BaseListPopupStep
import com.intellij.openapi.wm.StatusBar
import com.intellij.openapi.wm.StatusBarWidget
import com.intellij.openapi.wm.StatusBarWidgetFactory
import com.intellij.ui.awt.RelativePoint
import com.intellij.util.Consumer
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.connection.ReconnectSession
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Icons
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6DataKeys
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6DeviceService
import io.github.supermonster003.autojs6.jetbrains.connection.actions.ConnectDeviceAction
import java.awt.Component
import java.awt.Point
import java.awt.event.MouseEvent
import javax.swing.Icon

/** Status bar widget `AutoJs6: N` (P2.8, D6, the extension's status bar item). */
class AutoJs6StatusBarWidgetFactory : StatusBarWidgetFactory {
    override fun getId(): String = AutoJs6StatusBarWidget.ID

    override fun getDisplayName(): String = AutoJs6Bundle.message("connection.statusbar.name")

    override fun createWidget(project: Project): StatusBarWidget = AutoJs6StatusBarWidget(project)
}

/**
 * Text: "AutoJs6: N", "AutoJs6: no device", "AutoJs6: reconnecting (n)". The tooltip lists the devices and reconnect
 * loops; a click lists them in a popup (a device opens its actions, a reconnect loop offers retry / stop, and "new
 * connection" opens the connect popup).
 */
class AutoJs6StatusBarWidget(private val project: Project) : StatusBarWidget, StatusBarWidget.TextPresentation {

    private var statusBar: StatusBar? = null

    override fun ID(): String = ID

    override fun getPresentation(): StatusBarWidget.WidgetPresentation = this

    override fun install(statusBar: StatusBar) {
        this.statusBar = statusBar
        ApplicationManager.getApplication().messageBus.connect(this).subscribe(AutoJs6DeviceService.TOPIC, AutoJs6DeviceService.DevicesListener {
            ApplicationManager.getApplication().invokeLater { this.statusBar?.updateWidget(ID) }
        })
    }

    private val service: AutoJs6DeviceService get() = AutoJs6DeviceService.getInstance()

    override fun getText(): String = text(service.connections.size, service.manager.reconnectSessions.size)

    override fun getAlignment(): Float = Component.CENTER_ALIGNMENT

    override fun getTooltipText(): String = tooltip(service.connections, service.manager.reconnectSessions, service.manager.isListening, service.manager.listeningPort)

    override fun getClickConsumer(): Consumer<MouseEvent> = Consumer { event -> showPopup(event) }

    private fun showPopup(event: MouseEvent) {
        showDevicesPopup(project, event.component) { it.show(RelativePoint(event.component, Point(0, 0))) }
    }

    override fun dispose() {
        statusBar = null
    }

    companion object {
        const val ID: String = "AutoJs6.Devices"

        /**
         * The device popup of the status bar widget, also the action "Select Device" (P6.6): connected devices, devices
         * awaiting approval and reconnect loops, each with its actions, and "New connection..."; [show] places a popup.
         * Without devices it opens the connect popup.
         */
        fun showDevicesPopup(project: Project, component: Component?, show: (JBPopup) -> Unit) {
            val service = AutoJs6DeviceService.getInstance()
            val entries = DeviceEntry.current(service)
            if (entries.isEmpty()) {
                ConnectDeviceAction.perform(component)
                return
            }
            val newConnection = AutoJs6Bundle.message("connection.statusbar.new.connection")
            val step = object : BaseListPopupStep<Any>(AutoJs6Bundle.message("connection.statusbar.popup.title"), entries + newConnection) {
                override fun getTextFor(value: Any): String = when (value) {
                    is DeviceEntry.Connected -> "${value.connection.deviceName}   ${value.connection.device?.appVersion.orEmpty()}"
                    is DeviceEntry.AwaitingApproval -> "${value.connection.deviceName}   (${AutoJs6Bundle.message("connection.devices.awaiting")})"
                    is DeviceEntry.Reconnecting -> AutoJs6Bundle.message("connection.statusbar.reconnecting.item", value.session.target.describe(), value.session.attempts + 1)
                    else -> value.toString()
                }

                override fun getIconFor(value: Any): Icon = when (value) {
                    is DeviceEntry.Connected -> AutoJs6Icons.Device
                    is DeviceEntry.AwaitingApproval -> AllIcons.General.QuestionDialog
                    is DeviceEntry.Reconnecting -> AllIcons.Actions.Refresh
                    else -> AllIcons.General.Add
                }

                override fun isSpeedSearchEnabled(): Boolean = true

                override fun onChosen(selectedValue: Any, finalChoice: Boolean): PopupStep<*>? = doFinalStep {
                    when (selectedValue) {
                        is DeviceEntry.Connected -> showDeviceActions(project, selectedValue.connection, DevicesPanel.DEVICE_POPUP_GROUP, show)
                        is DeviceEntry.AwaitingApproval -> showDeviceActions(project, selectedValue.connection, DevicesPanel.PAIRING_POPUP_GROUP, show)
                        is DeviceEntry.Reconnecting -> showReconnectActions(project, service, selectedValue.session, show)
                        else -> ConnectDeviceAction.perform(component)
                    }
                }
            }
            show(JBPopupFactory.getInstance().createListPopup(step))
        }

        private fun showDeviceActions(project: Project, connection: DeviceConnection, groupId: String, show: (JBPopup) -> Unit) {
            val group = ActionManager.getInstance().getAction(groupId) as? ActionGroup ?: return
            val context = SimpleDataContext.builder()
                .add(AutoJs6DataKeys.DEVICE, connection)
                .add(CommonDataKeys.PROJECT, project)
                .build()
            show(JBPopupFactory.getInstance().createActionGroupPopup(connection.toString(), group, context, JBPopupFactory.ActionSelectionAid.SPEEDSEARCH, true))
        }

        private fun showReconnectActions(project: Project, service: AutoJs6DeviceService, session: ReconnectSession, show: (JBPopup) -> Unit) {
            val manager = service.manager
            val group = DefaultActionGroup(
                simple(AutoJs6Bundle.message("connection.reconnect.retry.now"), AllIcons.Actions.Refresh) { manager.retryNow(session.target.key) },
                simple(AutoJs6Bundle.message("connection.reconnect.stop"), AllIcons.Actions.Suspend) { manager.cancelReconnect(session.target.key) },
            )
            val context = SimpleDataContext.getProjectContext(project)
            show(JBPopupFactory.getInstance().createActionGroupPopup(session.target.describe(), group, context, JBPopupFactory.ActionSelectionAid.SPEEDSEARCH, true))
        }

        private fun simple(text: String, icon: Icon, run: () -> Unit): AnAction = object : DumbAwareAction(text, null, icon) {
            override fun actionPerformed(e: AnActionEvent) = run()
        }


        fun text(devices: Int, reconnecting: Int): String = when {
            devices == 0 && reconnecting > 0 -> AutoJs6Bundle.message("connection.statusbar.reconnecting", reconnecting)
            devices == 0 -> AutoJs6Bundle.message("connection.statusbar.none")
            reconnecting > 0 -> AutoJs6Bundle.message("connection.statusbar.count.reconnecting", devices, reconnecting)
            else -> AutoJs6Bundle.message("connection.statusbar.count", devices)
        }

        fun tooltip(devices: List<DeviceConnection>, sessions: List<ReconnectSession>, listening: Boolean, port: Int): String {
            val lines = ArrayList<String>()
            if (devices.isEmpty()) {
                lines.add(
                    if (listening) AutoJs6Bundle.message("connection.statusbar.tooltip.listening", port)
                    else AutoJs6Bundle.message("connection.statusbar.tooltip.not.listening"),
                )
            } else {
                lines.add(AutoJs6Bundle.message("connection.statusbar.tooltip.devices"))
                devices.forEach { lines.add("- $it [${it.device?.appVersion.orEmpty()}]") }
            }
            if (sessions.isNotEmpty()) {
                lines.add(AutoJs6Bundle.message("connection.statusbar.tooltip.reconnecting"))
                sessions.forEach { lines.add("- ${it.target.describe()} (${DeviceEntry.reconnectDetails(it)})") }
            }
            return "<html>" + lines.joinToString("<br>") { com.intellij.openapi.util.text.StringUtil.escapeXmlEntities(it) } + "</html>"
        }
    }
}
