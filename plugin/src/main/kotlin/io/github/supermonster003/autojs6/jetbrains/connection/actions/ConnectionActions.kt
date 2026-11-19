package io.github.supermonster003.autojs6.jetbrains.connection.actions

import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.ui.popup.JBPopupFactory
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.connection.PairingVerdict
import io.github.supermonster003.autojs6.devprotocol.message.ByeReason
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6DataKeys
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6DeviceService
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6PairingService
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionNotifications
import io.github.supermonster003.autojs6.jetbrains.connection.ui.ConnectFlows
import io.github.supermonster003.autojs6.jetbrains.connection.ui.IdeAddressDialog
import io.github.supermonster003.autojs6.jetbrains.connection.ui.LanConnectDialog
import io.github.supermonster003.autojs6.jetbrains.connection.ui.QrCodeDialog
import io.github.supermonster003.autojs6.jetbrains.connection.ui.TrustedDevicesDialog

/** Base of the connection actions: cheap updates on a background thread, usable during indexing. */
abstract class AutoJs6ConnectionAction : DumbAwareAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    protected val service: AutoJs6DeviceService get() = AutoJs6DeviceService.getInstance()
}

/** "Connect device..." (P2.3): a popup with the four connection methods and the connection management actions. */
class ConnectDeviceAction : AutoJs6ConnectionAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val group = ActionManager.getInstance().getAction(POPUP_GROUP) as ActionGroup
        val popup = JBPopupFactory.getInstance().createActionGroupPopup(
            AutoJs6Bundle.message("connection.popup.title"), group, e.dataContext, JBPopupFactory.ActionSelectionAid.SPEEDSEARCH, true,
        )
        val project = e.project
        if (project != null) popup.showCenteredInCurrentWindow(project) else popup.showInBestPositionFor(e.dataContext)
    }

    companion object {
        const val ID: String = "AutoJs6.ConnectDevice"
        const val POPUP_GROUP: String = "AutoJs6.ConnectPopup"

        /** Opens the popup from places without an action event (empty device list, status bar, target selector). */
        fun perform(component: java.awt.Component?) {
            val action = ActionManager.getInstance().getAction(ID) ?: return
            ActionManager.getInstance().tryToExecute(action, null, component, "AutoJs6", true)
        }
    }
}

class ConnectClientLanAction : AutoJs6ConnectionAction() {
    override fun actionPerformed(e: AnActionEvent) {
        IdeAddressDialog(e.project).show()
    }
}

class ShowQrCodeAction : AutoJs6ConnectionAction() {
    override fun actionPerformed(e: AnActionEvent) = QrCodeDialog.show(e.project)
}

class ConnectServerLanAction : AutoJs6ConnectionAction() {
    override fun actionPerformed(e: AnActionEvent) {
        LanConnectDialog(e.project).show()
    }
}

class ConnectAdbAction : AutoJs6ConnectionAction() {
    override fun actionPerformed(e: AnActionEvent) = ConnectFlows.startAdb(e.project)
}

/** Retries the running reconnect loops now, or restores the recorded connections (the extension's "reconnect"). */
class ReconnectAction : AutoJs6ConnectionAction() {
    override fun update(e: AnActionEvent) {
        val service = AutoJs6DeviceService.instanceIfCreated()
        e.presentation.isEnabled = service != null && (service.manager.isReconnecting || service.restorableTargets().isNotEmpty())
    }

    override fun actionPerformed(e: AnActionEvent) {
        val targets = service.reconnect()
        val text = if (targets.isEmpty()) AutoJs6Bundle.message("connection.reconnect.nothing") else AutoJs6Bundle.message("connection.reconnect.started", targets.joinToString(", ") { it.describe() })
        ConnectionNotifications.info(e.project, text)
    }
}

class CancelReconnectAction : AutoJs6ConnectionAction() {
    override fun update(e: AnActionEvent) {
        e.presentation.isEnabled = AutoJs6DeviceService.instanceIfCreated()?.manager?.isReconnecting == true
    }

    override fun actionPerformed(e: AnActionEvent) {
        val sessions = service.manager.reconnectSessions
        service.manager.cancelReconnect()
        if (sessions.isNotEmpty()) {
            ConnectionNotifications.info(e.project, AutoJs6Bundle.message("connection.reconnect.stopped", sessions.joinToString(", ") { it.target.describe() }))
        }
    }
}

class DisconnectAllAction : AutoJs6ConnectionAction() {
    override fun update(e: AnActionEvent) {
        val manager = AutoJs6DeviceService.instanceIfCreated()?.manager
        e.presentation.isEnabled = manager != null && (manager.connections.isNotEmpty() || manager.isReconnecting)
    }

    override fun actionPerformed(e: AnActionEvent) {
        val (devices, sessions) = service.disconnectAll()
        val text = when {
            devices == 0 && sessions == 0 -> AutoJs6Bundle.message("connection.disconnect.all.none")
            sessions == 0 -> AutoJs6Bundle.message("connection.disconnect.all.done", devices)
            else -> AutoJs6Bundle.message("connection.disconnect.all.done.reconnect", devices, sessions)
        }
        ConnectionNotifications.info(e.project, text)
    }
}

/** Disconnects the device in the data context (device list, status bar popup), or every selected one. */
class DisconnectDeviceAction : AutoJs6ConnectionAction() {
    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.getData(AutoJs6DataKeys.DEVICE)?.isAttached == true
    }

    override fun actionPerformed(e: AnActionEvent) {
        // bye(user): the device does not reconnect and the protocol forgets the target for the next start.
        val device: DeviceConnection = e.getData(AutoJs6DataKeys.DEVICE) ?: return
        device.disconnect(ByeReason.USER)
    }
}

class ManageTrustedDevicesAction : AutoJs6ConnectionAction() {
    override fun actionPerformed(e: AnActionEvent) {
        TrustedDevicesDialog(e.project).show()
    }
}

/** Answers a pairing question from the device list (P2.7), next to the notification's buttons. */
abstract class PairingAnswerAction(private val verdict: PairingVerdict) : AutoJs6ConnectionAction() {
    override fun update(e: AnActionEvent) {
        val device = e.getData(AutoJs6DataKeys.DEVICE)
        e.presentation.isEnabledAndVisible = device != null && device in AutoJs6PairingService.getInstance().pending()
    }

    override fun actionPerformed(e: AnActionEvent) {
        e.getData(AutoJs6DataKeys.DEVICE)?.let { AutoJs6PairingService.getInstance().answer(it, verdict) }
    }
}

class AllowAndRememberAction : PairingAnswerAction(PairingVerdict.TRUST)
class AllowOnceAction : PairingAnswerAction(PairingVerdict.ALLOW)
class DenyDeviceAction : PairingAnswerAction(PairingVerdict.DENY)
