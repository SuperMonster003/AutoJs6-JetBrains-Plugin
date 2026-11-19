package io.github.supermonster003.autojs6.jetbrains.connection

import com.intellij.notification.Notification
import com.intellij.notification.NotificationAction
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionState
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.connection.PairingHandler
import io.github.supermonster003.autojs6.devprotocol.connection.PairingVerdict
import io.github.supermonster003.autojs6.devprotocol.pairing.QrTokenStore
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.settings.AutoJs6Settings
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap

/**
 * Pairing of incoming devices (P2.7, protocol.md 3.1): one-time QR tokens (P2.6), trusted devices, and the question
 * "allow and remember / allow once / deny" as a sticky notification. A missing answer counts as "deny" after 90 s; the
 * protocol enforces that (T65), this class only withdraws the notification. With "confirm unknown devices" switched off
 * every device counts as trusted, so nobody is asked (the extension answers "allow").
 */
@Service(Service.Level.APP)
class AutoJs6PairingService : PairingHandler {

    val tokens: QrTokenStore = QrTokenStore()

    private val questions = ConcurrentHashMap<DeviceConnection, Question>()

    private class Question(val future: CompletableFuture<PairingVerdict>, @Volatile var notification: Notification? = null)

    override fun consumeToken(token: String, connection: DeviceConnection): Boolean = tokens.consume(token)

    override fun isTrusted(connection: DeviceConnection): Boolean =
        !AutoJs6Settings.getInstance().state.confirmUnknownDevices || AutoJs6ConnectionStore.getInstance().isTrusted(connection.deviceId)

    override fun remember(connection: DeviceConnection) {
        AutoJs6ConnectionStore.getInstance().trust(connection.deviceId, connection.deviceName)
    }

    override fun confirm(connection: DeviceConnection): CompletableFuture<PairingVerdict> {
        val future = CompletableFuture<PairingVerdict>()
        val question = Question(future)
        questions[connection] = question
        // Withdraw the question once it is answered here, timed out in the protocol, or the device left.
        future.whenComplete { _, _ -> finish(connection) }
        connection.closeFuture.whenComplete { _, _ -> finish(connection) }
        ApplicationManager.getApplication().invokeLater {
            if (!future.isDone) question.notification = ConnectionNotifications.pairingQuestion(connection, answerActions(connection))
        }
        return future
    }

    /** Answers the open question of [connection] (notification buttons, device tree). Returns `false` when there is none. */
    fun answer(connection: DeviceConnection, verdict: PairingVerdict): Boolean = questions[connection]?.future?.complete(verdict) == true

    /** Incoming devices waiting for an answer, oldest first. */
    fun pending(): List<DeviceConnection> =
        questions.keys.filter { it.state == ConnectionState.AWAITING_APPROVAL }.sortedBy { it.connectedAt }

    private fun finish(connection: DeviceConnection) {
        val question = questions.remove(connection) ?: return
        question.future.complete(PairingVerdict.DENY)
        ApplicationManager.getApplication().invokeLater { question.notification?.expire() }
        AutoJs6DeviceService.instanceIfCreated()?.fireChanged()
    }

    /** Notification actions for the three answers (allow and remember, allow once, deny). */
    internal fun answerActions(connection: DeviceConnection): List<NotificationAction> = listOf(
        PairingVerdict.TRUST to "connection.pairing.allow.remember",
        PairingVerdict.ALLOW to "connection.pairing.allow.once",
        PairingVerdict.DENY to "connection.pairing.deny",
    ).map { (verdict, key) ->
        NotificationAction.createSimpleExpiring(AutoJs6Bundle.message(key)) { answer(connection, verdict) }
    }

    companion object {
        @JvmStatic
        fun getInstance(): AutoJs6PairingService = ApplicationManager.getApplication().getService(AutoJs6PairingService::class.java)

    }
}
