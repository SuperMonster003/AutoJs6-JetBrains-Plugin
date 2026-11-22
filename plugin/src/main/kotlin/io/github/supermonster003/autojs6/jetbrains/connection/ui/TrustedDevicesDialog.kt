package io.github.supermonster003.autojs6.jetbrains.connection.ui

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.ToolbarDecorator
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.AlignY
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.table.TableView
import com.intellij.util.text.DateFormatUtil
import com.intellij.util.ui.ColumnInfo
import com.intellij.util.ui.ListTableModel
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6ConnectionStore
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6ConnectionStore.TrustedDevice
import javax.swing.JComponent

/**
 * Trusted devices (P2.7): devices that scanned the QR code or were allowed with "allow and remember". Removing one
 * means it is asked again next time. Changes apply on OK.
 */
class TrustedDevicesDialog(project: Project?) : DialogWrapper(project, true) {

    private val store = AutoJs6ConnectionStore.getInstance()
    private val model = ListTableModel<TrustedDevice>(
        column("connection.trusted.column.name") { it.name.orEmpty() },
        column("connection.trusted.column.id") { it.id.orEmpty() },
        column("connection.trusted.column.since") { if (it.time > 0) DateFormatUtil.formatPrettyDateTime(it.time) else "" },
    )
    private val table = TableView(model)

    init {
        title = AutoJs6Bundle.message("connection.trusted.title")
        // A mutable copy: Remove deletes rows from this list (a list of one device was a read-only singleton, E4 3.3, T192).
        model.items = ArrayList(store.trustedDevices())
        table.emptyText.text = AutoJs6Bundle.message("connection.trusted.empty")
        init()
    }

    override fun createCenterPanel(): JComponent = panel {
        row {
            cell(ToolbarDecorator.createDecorator(table).disableAddAction().disableUpDownActions().createPanel())
                .align(AlignX.FILL).align(AlignY.FILL).resizableColumn()
        }.resizableRow()
        row { comment(AutoJs6Bundle.message("connection.trusted.hint")) }
    }.apply { preferredSize = java.awt.Dimension(560, 300) }

    override fun doOKAction() {
        val kept = model.items.mapNotNull { it.id }.toSet()
        val removed = store.trustedDevices().mapNotNull { it.id }.filterNot { it in kept }
        if (removed.isNotEmpty()) store.untrust(removed)
        super.doOKAction()
    }

    private fun column(key: String, value: (TrustedDevice) -> String) = object : ColumnInfo<TrustedDevice, String>(AutoJs6Bundle.message(key)) {
        override fun valueOf(item: TrustedDevice): String = value(item)
    }
}
