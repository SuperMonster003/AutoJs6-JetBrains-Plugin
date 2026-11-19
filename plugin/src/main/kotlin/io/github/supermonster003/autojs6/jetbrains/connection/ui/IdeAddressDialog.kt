package io.github.supermonster003.autojs6.jetbrains.connection.ui

import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.dsl.builder.panel
import io.github.supermonster003.autojs6.devprotocol.net.InterfaceKind
import io.github.supermonster003.autojs6.devprotocol.net.LocalAddress
import io.github.supermonster003.autojs6.devprotocol.net.LocalInterfaces
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6DeviceService
import io.github.supermonster003.autojs6.jetbrains.settings.AutoJs6Settings
import io.github.supermonster003.autojs6.jetbrains.settings.AutoJs6SettingsConfigurable
import java.awt.datatransfer.StringSelection
import java.awt.event.ActionEvent
import javax.swing.Action
import javax.swing.JComponent

/**
 * "Device connects to the IDE (AutoJs6 client mode, LAN)" (P2.3): the addresses of this computer that the phone can
 * enter, the default-route interface first, each with a copy link; virtual adapters are left out (issue #12 of the
 * extension). The QR code button opens [QrCodeDialog] for the same addresses.
 */
class IdeAddressDialog(private val project: Project?) : DialogWrapper(project, true) {

    private val service = AutoJs6DeviceService.getInstance()
    private val addresses: List<LocalAddress> = LocalInterfaces.list()

    init {
        title = AutoJs6Bundle.message("connection.client.lan.title")
        setOKButtonText(AutoJs6Bundle.message("common.close"))
        init()
    }

    override fun createActions(): Array<Action> = arrayOf(object : DialogWrapperAction(AutoJs6Bundle.message("connection.qr.show")) {
        override fun doAction(e: ActionEvent) {
            close(OK_EXIT_CODE)
            QrCodeDialog.show(project)
        }
    }, okAction)

    override fun createCenterPanel(): JComponent = panel {
        val port = service.manager.listeningPort.takeIf { service.manager.isListening }
        if (port == null) {
            row { text(AutoJs6Bundle.message("connection.listen.not.listening", AutoJs6Settings.getInstance().serverPort)) }
            row {
                link(AutoJs6Bundle.message("connection.action.open.settings")) {
                    close(CANCEL_EXIT_CODE)
                    ShowSettingsUtil.getInstance().showSettingsDialog(project, AutoJs6SettingsConfigurable::class.java)
                }
            }
            return@panel
        }
        row { text(AutoJs6Bundle.message("connection.client.lan.intro")) }
        if (addresses.isEmpty()) {
            row { text(AutoJs6Bundle.message("connection.no.lan.address")) }
            return@panel
        }
        group(AutoJs6Bundle.message("connection.client.lan.addresses"), indent = false) {
            for (address in addresses) {
                val text = "${address.address}:$port"
                row {
                    label(text).bold()
                    comment(describe(address))
                    link(AutoJs6Bundle.message("common.copy")) { CopyPasteManager.getInstance().setContents(StringSelection(text)) }
                }
            }
        }
        row { comment(AutoJs6Bundle.message("connection.client.lan.hint", port)) }
    }

    companion object {
        /** "Wi-Fi - Intel(R) Wi-Fi 6 AX201 (default route)". */
        fun describe(address: LocalAddress): String {
            val kind = when (address.kind) {
                InterfaceKind.WIRELESS -> AutoJs6Bundle.message("connection.interface.wireless")
                InterfaceKind.WIRED -> AutoJs6Bundle.message("connection.interface.wired")
                InterfaceKind.VIRTUAL -> AutoJs6Bundle.message("connection.interface.virtual")
                InterfaceKind.UNKNOWN -> null
            }
            val name = listOfNotNull(kind, address.displayName).joinToString(" - ")
            return if (address.isDefault) AutoJs6Bundle.message("connection.interface.default", name) else name
        }
    }
}
