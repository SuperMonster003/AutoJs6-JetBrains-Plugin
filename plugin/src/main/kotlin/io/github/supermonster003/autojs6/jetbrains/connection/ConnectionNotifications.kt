package io.github.supermonster003.autojs6.jetbrains.connection

import com.intellij.ide.BrowserUtil
import com.intellij.notification.Notification
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import io.github.supermonster003.autojs6.devprotocol.PortInUseException
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionTarget
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionType
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.connection.DisconnectReason
import io.github.supermonster003.autojs6.devprotocol.connection.RejectKind
import io.github.supermonster003.autojs6.devprotocol.message.ByeReason
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.settings.AutoJs6SettingsConfigurable
import io.github.supermonster003.autojs6.jetbrains.settings.AutoJs6Settings

/**
 * Notifications of the connection feature, all in the group "AutoJs6" (adjustable in Settings > Appearance >
 * Notifications) except the pairing question, which uses the sticky group "AutoJs6 pairing" so that it does not fade
 * before the person answers.
 */
object ConnectionNotifications {

    const val GROUP: String = "AutoJs6"
    const val PAIRING_GROUP: String = "AutoJs6 Pairing"
    private const val RELEASES_URL = "https://github.com/SuperMonster003/AutoJs6/releases/"

    private fun notification(type: NotificationType, content: String, group: String = GROUP): Notification =
        NotificationGroupManager.getInstance().getNotificationGroup(group).createNotification(content, type)

    private fun show(notification: Notification, project: Project? = null) {
        ApplicationManager.getApplication().invokeLater { notification.notify(project) }
    }

    fun info(project: Project?, text: String) = show(notification(NotificationType.INFORMATION, text), project)

    fun warning(project: Project?, text: String) = show(notification(NotificationType.WARNING, text), project)

    fun error(project: Project?, text: String) = show(notification(NotificationType.ERROR, text), project)

    fun openSettingsAction(): NotificationAction = NotificationAction.createSimpleExpiring(AutoJs6Bundle.message("connection.action.open.settings")) {
        ShowSettingsUtil.getInstance().showSettingsDialog(null, AutoJs6SettingsConfigurable::class.java)
    }

    fun listenFailed(error: Throwable) {
        val port = AutoJs6Settings.getInstance().serverPort
        val text = if (error is PortInUseException) {
            AutoJs6Bundle.message("connection.listen.port.in.use", port)
        } else {
            AutoJs6Bundle.message("connection.listen.failed", port, error.message ?: error.javaClass.simpleName)
        }
        show(notification(NotificationType.WARNING, text).addAction(openSettingsAction()))
    }

    fun attached(connection: DeviceConnection) {
        val device = connection.device
        info(null, AutoJs6Bundle.message("connection.notify.attached", describe(connection), device?.appVersion.orEmpty().ifEmpty { "?" }))
    }

    fun detached(connection: DeviceConnection, reason: DisconnectReason, reconnecting: Boolean) {
        val silent = (reason is DisconnectReason.Local && reason.reason in setOf(ByeReason.SHUTDOWN, ByeReason.REPLACED)) ||
            (reason is DisconnectReason.PeerBye && reason.byeReason == ByeReason.REPLACED)
        if (silent) return
        val detail = if (reason is DisconnectReason.Local) "" else " (${reason.description})"
        val text = AutoJs6Bundle.message("connection.notify.detached", describe(connection), detail) +
            if (reconnecting) AutoJs6Bundle.message("connection.notify.detached.reconnecting") else ""
        info(null, text)
    }

    fun rejected(connection: DeviceConnection, kind: RejectKind, message: String) {
        val notification = notification(if (kind == RejectKind.VERSION) NotificationType.ERROR else NotificationType.WARNING, message)
        if (kind == RejectKind.VERSION) {
            notification.addAction(NotificationAction.createSimpleExpiring(AutoJs6Bundle.message("connection.action.view.releases")) { BrowserUtil.browse(RELEASES_URL) })
        }
        show(notification)
    }

    fun reconnectFailed(target: ConnectionTarget, lastError: String, attempts: Int) {
        val service = AutoJs6DeviceService.getInstance()
        val notification = notification(
            NotificationType.WARNING,
            AutoJs6Bundle.message("connection.notify.reconnect.failed", target.describe(), attempts, lastError.ifEmpty { AutoJs6Bundle.message("common.unknown") }),
        )
        notification.addAction(NotificationAction.createSimpleExpiring(AutoJs6Bundle.message("connection.action.retry")) { service.manager.startReconnect(target, "retry", immediate = true) })
        notification.addAction(NotificationAction.createSimpleExpiring(AutoJs6Bundle.message("connection.action.stop.restoring")) { AutoJs6ConnectionStore.getInstance().forget(target) })
        show(notification)
    }

    /** A failed manual connection; "troubleshoot" lists what to check (VSCode extension `connectToServerLan`). */
    fun connectFailed(project: Project?, what: String, error: Throwable, type: ConnectionType) {
        val notification = notification(NotificationType.ERROR, AutoJs6Bundle.message("connection.notify.connect.failed", what, error.message ?: error.javaClass.simpleName))
        notification.addAction(NotificationAction.createSimple(AutoJs6Bundle.message("connection.action.troubleshoot")) {
            val keys = if (type == ConnectionType.SERVER_ADB) {
                listOf("connection.troubleshoot.server.mode", "connection.troubleshoot.adb.authorized", "connection.troubleshoot.other.method")
            } else {
                listOf("connection.troubleshoot.server.mode", "connection.troubleshoot.same.lan", "connection.troubleshoot.firewall", "connection.troubleshoot.other.method")
            }
            Messages.showInfoMessage(project, keys.joinToString("\n") { "- " + AutoJs6Bundle.message(it) }, AutoJs6Bundle.message("connection.troubleshoot.title"))
        })
        show(notification, project)
    }

    /** The pairing question (P2.7); expired by [AutoJs6PairingService] once answered, timed out or the device left. */
    fun pairingQuestion(connection: DeviceConnection, actions: List<NotificationAction>): Notification {
        val device = connection.device
        val text = AutoJs6Bundle.message(
            "connection.pairing.question",
            connection.deviceName, connection.remoteAddress, device?.appVersion?.ifEmpty { null } ?: AutoJs6Bundle.message("common.unknown"),
            connection.deviceId.take(8).ifEmpty { "?" },
        )
        val notification = notification(NotificationType.INFORMATION, text, PAIRING_GROUP).setTitle(AutoJs6Bundle.message("connection.pairing.title"))
        actions.forEach { notification.addAction(it) }
        notification.notify(null)
        return notification
    }

    /** "Pixel 7 (192.168.1.5)", "Pixel 7 (ADB QV710AF65F)". */
    fun describe(connection: DeviceConnection): String = connection.toString()
}
