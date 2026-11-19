package io.github.supermonster003.autojs6.jetbrains.run

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.CheckBoxList
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import java.awt.BorderLayout
import javax.swing.JCheckBox
import javax.swing.JComponent
import javax.swing.JPanel

/**
 * Multi-choice of connected devices ("Run on Device...", "Save to Device...", run configurations that ask every time),
 * like the quick pick of the VSCode extension. [preselected] starts checked (the devices of the target selector).
 */
class DevicePickerDialog(
    project: Project?,
    private val connections: List<DeviceConnection>,
    title: String,
    preselected: List<DeviceConnection>,
) : DialogWrapper(project) {

    private val list = CheckBoxList<DeviceConnection>()
    private val all = JCheckBox(AutoJs6Bundle.message("run.picker.all"))

    init {
        this.title = title
        val checked = preselected.toSet()
        connections.forEach { list.addItem(it, it.toString(), it in checked) }
        all.isSelected = connections.isNotEmpty() && connections.all { it in checked }
        all.addActionListener { connections.forEach { list.setItemSelected(it, all.isSelected) }; list.repaint() }
        list.setCheckBoxListListener { _, _ -> all.isSelected = connections.all { list.isItemSelected(it) } }
        init()
    }

    override fun createCenterPanel(): JComponent = JPanel(BorderLayout(0, JBUI.scale(6))).apply {
        add(all, BorderLayout.NORTH)
        add(JBScrollPane(list).apply { preferredSize = JBUI.size(420, 160) }, BorderLayout.CENTER)
    }

    override fun getPreferredFocusedComponent(): JComponent = list

    override fun doValidate(): ValidationInfo? =
        if (checked().isEmpty()) ValidationInfo(AutoJs6Bundle.message("run.picker.none"), list) else null

    private fun checked(): List<DeviceConnection> = connections.filter { list.isItemSelected(it) }

    /** The checked devices, or `null` when cancelled. */
    fun choose(): List<DeviceConnection>? = if (showAndGet()) checked() else null
}
