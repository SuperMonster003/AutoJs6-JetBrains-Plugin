package io.github.supermonster003.autojs6.jetbrains.connection.ui

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.DoubleClickListener
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.Alarm
import com.intellij.util.text.DateFormatUtil
import com.intellij.util.ui.AsyncProcessIcon
import io.github.supermonster003.autojs6.devprotocol.connection.Endpoint
import io.github.supermonster003.autojs6.devprotocol.discovery.DiscoveredDevice
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6ConnectionStore
import io.github.supermonster003.autojs6.jetbrains.connection.LanDiscovery
import io.github.supermonster003.autojs6.jetbrains.settings.AutoJs6Settings
import io.github.supermonster003.autojs6.jetbrains.settings.AutoJs6SettingsConfigurable
import java.awt.event.MouseEvent
import javax.swing.DefaultListModel
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.ListSelectionModel

/**
 * "IDE connects to the device (AutoJs6 server mode, LAN)" (P2.3, P2.5): an address field (IP, host name, optional port,
 * IPv6 in brackets), the devices found on the LAN (mDNS, while the dialog is open) and the address history. Picking an
 * entry fills the field, a double click connects.
 */
class LanConnectDialog(private val project: Project?) : DialogWrapper(project, true) {

    private val settings = AutoJs6Settings.getInstance()
    private val store = AutoJs6ConnectionStore.getInstance()
    private val address = JBTextField(28).apply {
        emptyText.text = AutoJs6Bundle.message("connection.server.lan.placeholder", settings.clientPort)
    }
    private val foundModel = DefaultListModel<DiscoveredDevice>()
    private val found = JBList(foundModel)
    private val historyModel = DefaultListModel<Pair<String, Long>>()
    private val history = JBList(historyModel)
    private val searching = AsyncProcessIcon("AutoJs6.Discovery")
    private val discovery = if (settings.state.discoveryEnabled) LanDiscovery { devices -> updateFound(devices) } else null
    private val busyAlarm = Alarm(Alarm.ThreadToUse.SWING_THREAD, disposable)

    /** The endpoint that "Connect" uses, set after validation. */
    var endpoint: Endpoint? = null
        private set

    init {
        title = AutoJs6Bundle.message("connection.server.lan.title")
        setOKButtonText(AutoJs6Bundle.message("connection.connect"))
        found.selectionMode = ListSelectionModel.SINGLE_SELECTION
        found.emptyText.text = AutoJs6Bundle.message(if (discovery == null) "connection.discovery.disabled" else "connection.discovery.searching")
        found.cellRenderer = object : ColoredListCellRenderer<DiscoveredDevice>() {
            override fun customizeCellRenderer(list: JList<out DiscoveredDevice>, value: DiscoveredDevice, index: Int, selected: Boolean, hasFocus: Boolean) {
                append(value.name, SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES)
                append("   ${value.endpoint}", SimpleTextAttributes.REGULAR_ATTRIBUTES)
                value.version?.let { append("   AutoJs6 $it", SimpleTextAttributes.GRAYED_ATTRIBUTES) }
            }
        }
        history.selectionMode = ListSelectionModel.SINGLE_SELECTION
        history.emptyText.text = AutoJs6Bundle.message("connection.history.empty")
        history.cellRenderer = object : ColoredListCellRenderer<Pair<String, Long>>() {
            override fun customizeCellRenderer(list: JList<out Pair<String, Long>>, value: Pair<String, Long>, index: Int, selected: Boolean, hasFocus: Boolean) {
                append(value.first, SimpleTextAttributes.REGULAR_ATTRIBUTES)
                if (value.second > 0) append("   " + AutoJs6Bundle.message("connection.history.last", DateFormatUtil.formatPrettyDateTime(value.second)), SimpleTextAttributes.GRAYED_ATTRIBUTES)
            }
        }
        store.history().forEach { historyModel.addElement(it) }
        found.addListSelectionListener { found.selectedValue?.let { address.text = it.endpoint.toString(); history.clearSelection() } }
        history.addListSelectionListener { history.selectedValue?.let { address.text = it.first; found.clearSelection() } }
        for (list in listOf(found, history)) {
            object : DoubleClickListener() {
                override fun onDoubleClick(event: MouseEvent): Boolean {
                    if (list.selectedIndex < 0) return false
                    doOKAction()
                    return true
                }
            }.installOn(list)
        }
        init()
        startDiscovery()
    }

    private fun startDiscovery() {
        val discovery = discovery ?: run {
            searching.isVisible = false
            return
        }
        searching.resume()
        discovery.start()
        // Like the extension, the busy indicator stops after a while; late answers still appear.
        busyAlarm.addRequest({
            searching.suspend()
            searching.isVisible = false
            if (foundModel.isEmpty) found.emptyText.text = AutoJs6Bundle.message("connection.discovery.none")
        }, DISCOVERY_BUSY_MILLIS)
    }

    private fun updateFound(devices: List<DiscoveredDevice>) {
        ApplicationManager.getApplication().invokeLater({
            val selected = found.selectedValue?.key
            foundModel.clear()
            devices.forEach { foundModel.addElement(it) }
            devices.indexOfFirst { it.key == selected }.takeIf { it >= 0 }?.let { found.selectedIndex = it }
        }, ModalityState.any())
    }

    override fun getPreferredFocusedComponent(): JComponent = address

    override fun createCenterPanel(): JComponent = panel {
        row(AutoJs6Bundle.message("connection.server.lan.address")) { cell(address).align(AlignX.FILL).resizableColumn() }
        row { comment(AutoJs6Bundle.message("connection.server.lan.hint")) }
        group(AutoJs6Bundle.message("connection.discovery.title"), indent = false) {
            row {
                cell(JBScrollPane(found).apply { preferredSize = java.awt.Dimension(460, 110) }).align(AlignX.FILL).resizableColumn()
                cell(searching)
            }
            if (discovery == null) {
                row {
                    link(AutoJs6Bundle.message("connection.action.open.settings")) {
                        close(CANCEL_EXIT_CODE)
                        ShowSettingsUtil.getInstance().showSettingsDialog(project, AutoJs6SettingsConfigurable::class.java)
                    }
                }
            } else {
                row { comment(AutoJs6Bundle.message("connection.discovery.hint")) }
            }
        }
        collapsibleGroup(AutoJs6Bundle.message("connection.history.title"), indent = false) {
            row { cell(JBScrollPane(history).apply { preferredSize = java.awt.Dimension(460, 110) }).align(AlignX.FILL).resizableColumn() }
            row {
                link(AutoJs6Bundle.message("connection.history.clear")) {
                    if (historyModel.isEmpty) return@link
                    if (Messages.showYesNoDialog(project, AutoJs6Bundle.message("connection.history.clear.confirm", historyModel.size()), title, null) == Messages.YES) {
                        store.clearHistory()
                        historyModel.clear()
                    }
                }
            }
        }.apply { expanded = foundModel.isEmpty && !historyModel.isEmpty }
    }

    override fun doValidate(): ValidationInfo? {
        val parsed = Endpoint.parse(address.text, settings.clientPort)
        return if (parsed == null) ValidationInfo(AutoJs6Bundle.message("connection.server.lan.invalid", address.text.trim()), address) else null
    }

    override fun doOKAction() {
        val parsed = Endpoint.parse(address.text, settings.clientPort) ?: return
        endpoint = parsed
        super.doOKAction()
        ConnectFlows.connectLan(project, parsed)
    }

    override fun dispose() {
        discovery?.stop()
        searching.dispose()
        super.dispose()
    }

    companion object {
        /** How long the busy indicator spins while mDNS browses (the extension's DISCOVERY_BUSY_MS). */
        const val DISCOVERY_BUSY_MILLIS: Int = 8_000
    }
}
