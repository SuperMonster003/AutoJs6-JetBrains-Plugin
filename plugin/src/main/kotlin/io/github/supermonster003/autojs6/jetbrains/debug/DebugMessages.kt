package io.github.supermonster003.autojs6.jetbrains.debug

import com.intellij.ide.BrowserUtil
import com.intellij.notification.Notification
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import com.intellij.xml.util.XmlStringUtil
import io.github.supermonster003.autojs6.devprotocol.debug.DapTunnel
import io.github.supermonster003.autojs6.devprotocol.debug.DebugProblem
import io.github.supermonster003.autojs6.devprotocol.debug.DebugTexts
import io.github.supermonster003.autojs6.devprotocol.debug.GuidanceAction
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionNotifications
import java.awt.datatransfer.StringSelection

/** Texts and notifications of debugging (3-Probe P9.2), worded like the VSCode extension (`debug.ts`). */
object DebugMessages {

    const val DEBUG_DOCS_URL: String = "https://docs.autojs6.com/#/debugScripts"
    const val AUTOJS6_RELEASES_URL: String = "https://github.com/SuperMonster003/AutoJs6/releases/"

    /** The relay texts in the plugin language. */
    val relayTexts: DebugTexts = object : DebugTexts {
        override fun tunnelClosed(errorCode: String?, errorMessage: String?): String = when (errorCode) {
            null -> errorMessage ?: AutoJs6Bundle.message("debug.relay.tunnel.closed")
            DapTunnel.Close.NOT_RUNNING -> AutoJs6Bundle.message("debug.relay.tunnel.not.running")
            DapTunnel.Close.NOT_SUPPORTED -> AutoJs6Bundle.message("debug.relay.tunnel.not.supported")
            DapTunnel.Close.MESSAGE_TOO_LARGE -> AutoJs6Bundle.message("debug.relay.tunnel.too.large")
            DapTunnel.Close.TOO_MANY_SESSIONS -> AutoJs6Bundle.message("debug.relay.tunnel.too.many")
            DapTunnel.Close.HOST_DIED, DapTunnel.Close.HOST_SHUTDOWN -> AutoJs6Bundle.message("debug.relay.tunnel.host.gone", errorCode)
            else -> if (errorMessage != null) AutoJs6Bundle.message("debug.relay.tunnel.error", errorMessage, errorCode) else errorCode
        }

        override fun developmentConnectionClosed(reason: String): String = AutoJs6Bundle.message("debug.relay.dev.connection.closed", reason)

        override fun connectionEnded(reason: String): String = AutoJs6Bundle.message("debug.relay.ended", reason) + "\n"

        override fun connectionClosed(): String = AutoJs6Bundle.message("debug.relay.closed")

        override fun peerClosed(): String = AutoJs6Bundle.message("debug.relay.peer.closed")
    }

    /** [problem] in the plugin language ([DebugProblem.englishText] has the same wording in English). */
    fun problem(problem: DebugProblem, deviceName: String): String = when (problem) {
        DebugProblem.NoRemoteDebugging -> AutoJs6Bundle.message("debug.problem.no.remote", deviceName)
        is DebugProblem.PluginUnavailable -> when (problem.reason) {
            "not_installed" -> AutoJs6Bundle.message("debug.problem.not.installed", deviceName)
            "plugin_disabled" -> AutoJs6Bundle.message("debug.problem.plugin.disabled", deviceName)
            "application_disabled" -> AutoJs6Bundle.message("debug.problem.app.disabled", deviceName)
            "activation_required" -> AutoJs6Bundle.message("debug.problem.activation.required", deviceName) + " " + firstOpen()
            "authorization_required" -> AutoJs6Bundle.message("debug.problem.authorization.required", deviceName)
            "incompatible" -> AutoJs6Bundle.message("debug.problem.incompatible", deviceName, problem.pluginVersion.orEmpty())
                .replace(Regex(" {2,}"), " ")
            else -> AutoJs6Bundle.message("debug.problem.unavailable", deviceName, problem.reason ?: "unavailable")
        }
        is DebugProblem.HostTooOld -> AutoJs6Bundle.message("debug.problem.host.too.old", deviceName, problem.versionName.ifEmpty { "?" })
        is DebugProblem.StartFailed -> AutoJs6Bundle.message("debug.problem.start.failed", deviceName, problem.detail)
        is DebugProblem.NoChannel -> when (problem.kind) {
            DebugProblem.NoChannel.Kind.NO_TUNNEL -> AutoJs6Bundle.message("debug.problem.no.tunnel", deviceName)
            DebugProblem.NoChannel.Kind.NO_DIRECT_ROUTE -> AutoJs6Bundle.message("debug.problem.no.direct.route", deviceName)
            DebugProblem.NoChannel.Kind.NO_WAY -> AutoJs6Bundle.message("debug.problem.no.way", deviceName)
        }
        is DebugProblem.Unreachable -> AutoJs6Bundle.message("debug.problem.unreachable", deviceName, problem.failures.joinToString("; ")) + " " + firstOpen()
    }

    /**
     * The hint for the failures where the phone answers but 3-Probe Debugger does not listen (3-Probe N1): a new install
     * stays in the Android stopped state until it is opened once; opening the plugin center of AutoJs6 ends that state,
     * and the switch there has to be on anyway.
     */
    fun firstOpen(): String = AutoJs6Bundle.message("debug.problem.first.open")

    private fun notification(type: NotificationType, text: String, group: String = ConnectionNotifications.GROUP): Notification =
        NotificationGroupManager.getInstance().getNotificationGroup(group).createNotification(text, type)

    private fun show(project: Project?, notification: Notification) {
        ApplicationManager.getApplication().invokeLater { notification.notify(project?.takeUnless { it.isDisposed }) }
    }

    fun info(project: Project?, text: String) = show(project, notification(NotificationType.INFORMATION, text))

    fun warning(project: Project?, text: String) = show(project, notification(NotificationType.WARNING, text))

    /** A failed preparation, with the actions of [actions] (VSCode `reportPreparationError`); RETRY calls [retry]. */
    fun error(project: Project?, text: String, actions: List<GuidanceAction> = emptyList(), retry: (() -> Unit)? = null) {
        val notification = notification(NotificationType.ERROR, text)
        for (action in actions) {
            when (action) {
                GuidanceAction.RETRY -> if (retry != null) {
                    notification.addAction(NotificationAction.createSimpleExpiring(AutoJs6Bundle.message("debug.action.retry")) { retry() })
                }
                GuidanceAction.LEARN_MORE -> notification.addAction(
                    NotificationAction.createSimple(AutoJs6Bundle.message("debug.action.learn.more")) { BrowserUtil.browse(DEBUG_DOCS_URL) },
                )
                GuidanceAction.AUTOJS6_RELEASES -> notification.addAction(
                    NotificationAction.createSimple(AutoJs6Bundle.message("debug.action.releases")) { BrowserUtil.browse(AUTOJS6_RELEASES_URL) },
                )
            }
        }
        show(project, notification)
    }

    /** The pairing hint (Q160 A): a sticky balloon that the caller expires once the phone answered. */
    fun pairingHint(text: String): Notification = notification(NotificationType.INFORMATION, text, ConnectionNotifications.PAIRING_GROUP)

    fun notify(project: Project?, notification: Notification) = show(project, notification)

    /** A warning with a Copy action for [copied] (the Chrome DevTools address of a Node.js launch, 3-Probe P9.3). */
    fun copyable(project: Project?, text: String, copied: String) {
        val notification = notification(NotificationType.WARNING, XmlStringUtil.escapeString(text))
        notification.addAction(
            NotificationAction.createSimple(AutoJs6Bundle.message("debug.node.devtools.copy")) {
                CopyPasteManager.getInstance().setContents(StringSelection(copied))
            },
        )
        show(project, notification)
    }
}
