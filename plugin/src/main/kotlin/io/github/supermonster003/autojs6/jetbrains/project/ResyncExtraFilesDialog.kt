package io.github.supermonster003.autojs6.jetbrains.project

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.util.text.StringUtil
import com.intellij.ui.CheckBoxList
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.dsl.builder.Align
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.text.DateFormatUtil
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.project.AutoJs6ProjectService.DeviceFile
import javax.swing.JCheckBox
import javax.swing.JComponent

/**
 * "Resync AutoJs6 Project" with files that only the project folders on the devices have (Q81 = B): lists them, every
 * row unchecked at first (Q95); the checked files are deleted on their device after the resync, the others are kept.
 * Cancel cancels the resync.
 */
class ResyncExtraFilesDialog(
    project: Project,
    target: AutoJs6Project,
    private val files: List<DeviceFile>,
) : DialogWrapper(project) {

    private val list = CheckBoxList<DeviceFile>()
    private val all = JCheckBox(AutoJs6Bundle.message("project.resync.extra.all"))
    private val summary = JBLabel()
    private val severalDevices = files.map { it.device }.distinct().size > 1

    init {
        title = AutoJs6Bundle.message("project.resync.extra.title", target.name, files.size)
        setOKButtonText(AutoJs6Bundle.message("project.resync.ok"))
        files.forEach { list.addItem(it, text(it, severalDevices), false) }
        all.addActionListener {
            files.forEach { list.setItemSelected(it, all.isSelected) }
            list.repaint()
            update()
        }
        list.setCheckBoxListListener { _, _ -> update() }
        if (files.isNotEmpty()) list.selectedIndex = 0
        summary.foreground = UIUtil.getContextHelpForeground()
        update()
        init()
    }

    override fun createCenterPanel(): JComponent = panel {
        row { text(AutoJs6Bundle.message("project.resync.extra.message"), maxLineLength = 90) }
        row { cell(all) }
        row {
            cell(JBScrollPane(list).apply { preferredSize = JBUI.size(560, 240) }).align(Align.FILL)
        }.resizableRow()
        row { cell(summary) }
    }

    override fun getPreferredFocusedComponent(): JComponent = list

    /** The checked files, in the order of the list. */
    fun checked(): List<DeviceFile> = files.filter { list.isItemSelected(it) }

    /** Checks or unchecks [file] (tests). */
    fun setChecked(file: DeviceFile, checked: Boolean) {
        list.setItemSelected(file, checked)
        update()
    }

    /** The text below the list (tests). */
    val summaryText: String get() = summary.text

    /** The checked files (possibly none: everything is kept), or `null` when cancelled. */
    fun choose(): List<DeviceFile>? = if (showAndGet()) checked() else null

    private fun update() {
        val count = checked().size
        all.isSelected = files.isNotEmpty() && count == files.size
        summary.text = if (count == 0) AutoJs6Bundle.message("project.resync.extra.keep")
        else AutoJs6Bundle.message("project.resync.extra.delete", count)
    }

    companion object {
        /** One row: the path, size and time of the device file, and the device when there are several. */
        fun text(file: DeviceFile, withDevice: Boolean): String {
            val change = file.change
            val size = StringUtil.formatFileSize(change.size)
            val time = if (change.mtime > 0) DateFormatUtil.formatDateTime(change.mtime) else "-"
            return if (withDevice) AutoJs6Bundle.message("project.resync.extra.row.device", change.relativePath, file.device.deviceName, size, time)
            else AutoJs6Bundle.message("project.resync.extra.row", change.relativePath, size, time)
        }
    }
}
