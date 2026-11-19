package io.github.supermonster003.autojs6.jetbrains.connection.ui

import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import io.github.supermonster003.autojs6.devprotocol.net.LocalAddress
import io.github.supermonster003.autojs6.devprotocol.net.LocalInterfaces
import io.github.supermonster003.autojs6.devprotocol.pairing.QrConnectPayload
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6ConnectionStore
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6DeviceService
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6PairingService
import io.github.supermonster003.autojs6.jetbrains.settings.AutoJs6Settings
import io.github.supermonster003.autojs6.devprotocol.connection.ClientIdentity
import java.awt.Color
import java.awt.Font
import java.awt.datatransfer.StringSelection
import java.awt.event.ActionEvent
import java.lang.ref.WeakReference
import javax.swing.Action
import javax.swing.ImageIcon
import javax.swing.JComponent
import javax.swing.JSlider
import javax.swing.SwingConstants

/**
 * Connection QR code (P2.6, protocol.md 7): AutoJs6 scans it in client mode and connects to this IDE. The code carries a
 * one-time pairing token (10 minutes, renewed by "Refresh"), so the device is trusted without being asked (P2.7).
 * Non-modal and single: opening it again brings the existing dialog to the front.
 */
class QrCodeDialog private constructor(private val project: Project?, preferredAddress: String?) : DialogWrapper(project, null, true, IdeModalityType.MODELESS) {

    private val store = AutoJs6ConnectionStore.getInstance()
    private val service = AutoJs6DeviceService.getInstance()
    private var addresses: List<LocalAddress> = LocalInterfaces.list()
    private val interfaces = ComboBox(addresses.toTypedArray())
    private val image = JBLabel().apply {
        isOpaque = true
        background = Color.WHITE
        horizontalAlignment = SwingConstants.CENTER
    }
    private val endpointLabel = JBLabel().apply { font = font.deriveFont(Font.BOLD, font.size2D * 1.6f) }
    private val payloadField = JBTextField().apply { isEditable = false }
    private val sizeLabel = JBLabel()
    private val slider = JSlider(AutoJs6ConnectionStore.MIN_QR_SIZE, AutoJs6ConnectionStore.MAX_QR_SIZE, store.qrCodeSize).apply {
        minorTickSpacing = 20
        snapToTicks = true
    }
    private var token: String? = null

    init {
        title = AutoJs6Bundle.message("connection.qr.title")
        setOKButtonText(AutoJs6Bundle.message("common.close"))
        interfaces.renderer = TextListRenderer<LocalAddress>({ "${it.address}  |  ${IdeAddressDialog.describe(it)}" })
        addresses.firstOrNull { it.address == preferredAddress }?.let { interfaces.selectedItem = it }
        interfaces.addActionListener { render() }
        slider.addChangeListener {
            sizeLabel.text = "${slider.value} px"
            if (!slider.valueIsAdjusting) {
                store.qrCodeSize = slider.value
                render()
            }
        }
        init()
        render()
    }

    override fun createActions(): Array<Action> = arrayOf(object : DialogWrapperAction(AutoJs6Bundle.message("common.refresh")) {
        override fun doAction(e: ActionEvent) = refresh()
    }, okAction)

    override fun createCenterPanel(): JComponent = panel {
        val port = service.manager.listeningPort.takeIf { service.manager.isListening }
        if (port == null) {
            row { text(AutoJs6Bundle.message("connection.listen.not.listening", AutoJs6Settings.getInstance().serverPort)) }
            return@panel
        }
        row { text(AutoJs6Bundle.message("connection.qr.steps", port)) }
        row(AutoJs6Bundle.message("connection.qr.interface")) { cell(interfaces).align(AlignX.FILL) }
        row { cell(image).align(AlignX.CENTER) }
        row(AutoJs6Bundle.message("connection.qr.size")) {
            cell(slider)
            cell(sizeLabel)
        }
        row(AutoJs6Bundle.message("connection.qr.address")) { cell(endpointLabel) }
        row(AutoJs6Bundle.message("connection.qr.text")) {
            cell(payloadField).align(AlignX.FILL).resizableColumn()
            button(AutoJs6Bundle.message("common.copy")) { CopyPasteManager.getInstance().setContents(StringSelection(payloadField.text)) }
        }
        row { comment(AutoJs6Bundle.message("connection.qr.hint", port)) }
    }.also { it.border = JBUI.Borders.empty(4, 8) }

    /** New token and fresh interface list (the extension's "Refresh"). */
    private fun refresh() {
        AutoJs6PairingService.getInstance().tokens.revoke(token)
        token = null
        val selected = (interfaces.selectedItem as? LocalAddress)?.address
        addresses = LocalInterfaces.list()
        interfaces.removeAllItems()
        addresses.forEach { interfaces.addItem(it) }
        addresses.firstOrNull { it.address == selected }?.let { interfaces.selectedItem = it }
        render()
    }

    private fun render() {
        sizeLabel.text = "${slider.value} px"
        val port = service.manager.listeningPort.takeIf { service.manager.isListening } ?: return
        val selected = interfaces.selectedItem as? LocalAddress
        if (selected == null) {
            image.icon = null
            image.text = AutoJs6Bundle.message("connection.no.lan.address")
            endpointLabel.text = ""
            payloadField.text = ""
            return
        }
        val currentToken = token ?: AutoJs6PairingService.getInstance().tokens.issue().also { token = it }
        val payload = payloadFor(selected.address, port, currentToken)
        image.text = null
        image.icon = ImageIcon(QrImages.render(payload, slider.value))
        endpointLabel.text = "${selected.address}:$port"
        payloadField.text = payload
        if (isShowing) pack()
    }

    override fun dispose() {
        current = null
        super.dispose()
    }

    companion object {
        private var current: WeakReference<QrCodeDialog>? = null

        /** Short payload (no alternative hosts, host name capped) so that the code scans faster from a screen. */
        fun payloadFor(address: String, port: Int, token: String?): String =
            QrConnectPayload(address, port, ClientIdentity.defaultComputerName()?.take(QrConnectPayload.MAX_NAME_LENGTH), token = token).build()

        fun show(project: Project?, preferredAddress: String? = null) {
            current?.get()?.takeIf { !it.isDisposed }?.let { dialog ->
                dialog.window?.toFront()
                return
            }
            val dialog = QrCodeDialog(project, preferredAddress)
            current = WeakReference(dialog)
            dialog.show()
        }
    }
}
