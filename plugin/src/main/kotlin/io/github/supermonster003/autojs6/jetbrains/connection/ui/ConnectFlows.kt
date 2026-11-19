package io.github.supermonster003.autojs6.jetbrains.connection.ui

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.popup.JBPopupFactory
import io.github.supermonster003.autojs6.devprotocol.AlreadyConnectedException
import io.github.supermonster003.autojs6.devprotocol.AlreadyConnectingException
import io.github.supermonster003.autojs6.devprotocol.HandshakeRejectedException
import io.github.supermonster003.autojs6.devprotocol.adb.AdbDevice
import io.github.supermonster003.autojs6.devprotocol.adb.AdbNotFoundException
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionTarget
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionType
import io.github.supermonster003.autojs6.devprotocol.connection.Endpoint
import io.github.supermonster003.autojs6.devprotocol.unwrapProtocolError
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6AdbService
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6DeviceService
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionNotifications
import io.github.supermonster003.autojs6.jetbrains.settings.AutoJs6SettingsConfigurable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Connecting with progress and readable errors (P2.3, P2.4); shared by the dialogs, the actions and later the HTTP bridge. */
object ConnectFlows {

    /** IDE connects to AutoJs6 server mode over the LAN. */
    fun connectLan(project: Project?, endpoint: Endpoint) =
        connect(project, ConnectionTarget(ConnectionType.SERVER_LAN, endpoint), AutoJs6Bundle.message("connection.progress.lan", endpoint.toString()))

    /** IDE connects to AutoJs6 server mode through `adb forward`. */
    fun connectAdb(project: Project?, device: AdbDevice) =
        connect(project, ConnectionTarget.adb(device.serial, device.displayName), AutoJs6Bundle.message("connection.progress.adb", device.displayName))

    private fun connect(project: Project?, target: ConnectionTarget, title: String) {
        val future = AutoJs6DeviceService.getInstance().connect(target)
        ProgressManager.getInstance().run(object : Task.Backgroundable(project, title, true) {
            override fun run(indicator: ProgressIndicator) {
                awaitCancellable(future, indicator)
            }

            override fun onThrowable(error: Throwable) = reportConnectError(project, target, error)
        })
    }

    /** Waits for [future]; cancelling the progress only stops waiting (the connection attempt ends on its own timeouts). */
    fun <T> awaitCancellable(future: CompletableFuture<T>, indicator: ProgressIndicator): T {
        while (true) {
            indicator.checkCanceled()
            try {
                return future.get(100, TimeUnit.MILLISECONDS)
            } catch (e: TimeoutException) {
                // Keep waiting.
            } catch (e: java.util.concurrent.ExecutionException) {
                throw unwrapProtocolError(e)
            }
        }
    }

    fun reportConnectError(project: Project?, target: ConnectionTarget, error: Throwable) {
        val cause = unwrapProtocolError(error)
        when (cause) {
            // The rejection itself is reported by the service (version too old, pairing denied).
            is HandshakeRejectedException -> Unit
            is AlreadyConnectedException -> ConnectionNotifications.info(project, AutoJs6Bundle.message("connection.notify.already.connected", cause.existing.toString()))
            is AlreadyConnectingException -> ConnectionNotifications.info(project, AutoJs6Bundle.message("connection.notify.already.connecting", target.describe()))
            else -> ConnectionNotifications.connectFailed(project, target.describe(), cause, target.type)
        }
    }

    /**
     * ADB connection (P2.4): find adb (offer the download when missing, D11), list the devices, pick one, connect.
     * The device list is read in the background; dialogs and the chooser run on the EDT.
     */
    fun startAdb(project: Project?) {
        val service = AutoJs6AdbService.getInstance()
        ProgressManager.getInstance().run(object : Task.Backgroundable(project, AutoJs6Bundle.message("connection.adb.listing"), true) {
            private var devices: List<AdbDevice> = emptyList()
            private var missing = false

            override fun run(indicator: ProgressIndicator) {
                try {
                    devices = service.adb.listDevices()
                } catch (e: AdbNotFoundException) {
                    missing = true
                }
            }

            override fun onSuccess() {
                if (missing) return askForAdb(project)
                val online = devices.filter { it.isOnline }
                if (online.isEmpty()) {
                    val offline = devices.filterNot { it.isOnline }
                    val text = if (offline.isEmpty()) {
                        AutoJs6Bundle.message("connection.adb.no.device")
                    } else {
                        AutoJs6Bundle.message("connection.adb.no.usable.device", offline.joinToString(", ") { "${it.serial}: ${it.state}" })
                    }
                    Messages.showWarningDialog(project, text, AutoJs6Bundle.message("connection.adb.title"))
                    return
                }
                if (online.size == 1) return connectAdb(project, online.single())
                JBPopupFactory.getInstance().createPopupChooserBuilder(online)
                    .setTitle(AutoJs6Bundle.message("connection.adb.pick"))
                    .setRenderer(TextListRenderer<AdbDevice>({ it.displayName }, { AutoJs6Bundle.message("connection.adb.device.detail", it.model ?: "?", it.product ?: "?") }))
                    .setItemChosenCallback { connectAdb(project, it) }
                    .setNamerForFiltering { it.displayName }
                    .createPopup()
                    .let { popup -> if (project != null) popup.showCenteredInCurrentWindow(project) else popup.showInFocusCenter() }
            }

            override fun onThrowable(error: Throwable) {
                ConnectionNotifications.error(project, AutoJs6Bundle.message("connection.adb.failed", error.message ?: error.javaClass.simpleName))
            }
        })
    }

    /** adb was not found: download platform-tools (after the license dialog), open the settings, or cancel. */
    fun askForAdb(project: Project?) {
        val choice = Messages.showDialog(
            project,
            AutoJs6Bundle.message("connection.adb.missing"),
            AutoJs6Bundle.message("connection.adb.title"),
            arrayOf(AutoJs6Bundle.message("connection.adb.download.button"), AutoJs6Bundle.message("connection.action.open.settings"), Messages.getCancelButton()),
            0,
            Messages.getWarningIcon(),
        )
        when (choice) {
            0 -> if (AdbDownloadDialog(project).showAndGet()) {
                AutoJs6AdbService.getInstance().download(project) { installed -> if (installed != null) startAdb(project) }
            }
            1 -> ShowSettingsUtil.getInstance().showSettingsDialog(project, AutoJs6SettingsConfigurable::class.java)
        }
    }

    /** Runs [action] on the EDT. */
    fun edt(action: () -> Unit) = ApplicationManager.getApplication().invokeLater(action)
}
