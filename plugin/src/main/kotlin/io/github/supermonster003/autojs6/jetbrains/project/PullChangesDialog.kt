package io.github.supermonster003.autojs6.jetbrains.project

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.openapi.util.text.StringUtil
import com.intellij.ui.CheckBoxList
import com.intellij.ui.DoubleClickListener
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.text.DateFormatUtil
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.sync.ChangeKind
import io.github.supermonster003.autojs6.devprotocol.sync.PullPlan
import io.github.supermonster003.autojs6.devprotocol.sync.RemoteChange
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.event.MouseEvent
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComponent
import javax.swing.JPanel

/**
 * The files to pull from a device (P4.5, T137), like the multi-select list of the VSCode extension: every change of
 * [plan] starts checked; "Show Diff" (or a double click) compares the selected one with the local file in the IDE's
 * diff viewer. Files only the local project has are counted below the list; they stay untouched.
 */
class PullChangesDialog(
    private val project: Project,
    private val target: AutoJs6Project,
    private val device: DeviceConnection,
    private val plan: PullPlan,
) : DialogWrapper(project) {

    private val list = CheckBoxList<RemoteChange>()
    private val all = JCheckBox(AutoJs6Bundle.message("project.pull.dialog.all"))
    private val diff = JButton(AutoJs6Bundle.message("project.pull.dialog.diff"))

    init {
        title = AutoJs6Bundle.message("project.pull.dialog.title", target.name, device.deviceName, plan.changes.size)
        setOKButtonText(AutoJs6Bundle.message("project.pull.dialog.ok"))
        plan.changes.forEach { list.addItem(it, text(it), true) }
        all.isSelected = true
        all.addActionListener { plan.changes.forEach { list.setItemSelected(it, all.isSelected) }; list.repaint() }
        list.setCheckBoxListListener { _, _ -> all.isSelected = plan.changes.all { list.isItemSelected(it) } }
        list.selectedIndex = 0
        diff.addActionListener { showDiff() }
        object : DoubleClickListener() {
            override fun onDoubleClick(event: MouseEvent): Boolean {
                showDiff()
                return true
            }
        }.installOn(list)
        init()
    }

    override fun createCenterPanel(): JComponent = JPanel(BorderLayout(0, JBUI.scale(6))).apply {
        add(JPanel(BorderLayout()).apply {
            add(all, BorderLayout.WEST)
            add(JPanel(FlowLayout(FlowLayout.RIGHT, 0, 0)).apply { add(diff) }, BorderLayout.EAST)
        }, BorderLayout.NORTH)
        add(JBScrollPane(list).apply { preferredSize = JBUI.size(560, 260) }, BorderLayout.CENTER)
        if (plan.missingOnDevice.isNotEmpty()) {
            add(JBLabel(AutoJs6Bundle.message("project.pull.dialog.local.only", plan.missingOnDevice.size)).apply {
                foreground = UIUtil.getContextHelpForeground()
            }, BorderLayout.SOUTH)
        }
    }

    override fun getPreferredFocusedComponent(): JComponent = list

    override fun doValidate(): ValidationInfo? =
        if (checked().isEmpty()) ValidationInfo(AutoJs6Bundle.message("project.pull.dialog.none"), list) else null

    /** The checked changes, in the order of the plan. */
    fun checked(): List<RemoteChange> = plan.changes.filter { list.isItemSelected(it) }

    /** Checks or unchecks [change] (tests). */
    fun setChecked(change: RemoteChange, checked: Boolean) {
        list.setItemSelected(change, checked)
    }

    /** The checked changes, or `null` when cancelled. */
    fun choose(): List<RemoteChange>? = if (showAndGet()) checked() else null

    private fun showDiff() {
        val index = list.selectedIndex.takeIf { it >= 0 } ?: return
        val change = list.getItemAt(index) ?: return
        AutoJs6ProjectPull.getInstance(project).showDiff(target, device, change)
    }

    companion object {
        /** One row: the path, what changed on the device, size and time of the device file. */
        fun text(change: RemoteChange): String {
            val kind = AutoJs6Bundle.message(if (change.kind == ChangeKind.ADDED) "project.pull.dialog.added" else "project.pull.dialog.modified")
            val time = if (change.mtime > 0) DateFormatUtil.formatDateTime(change.mtime) else "-"
            return AutoJs6Bundle.message("project.pull.dialog.row", change.relativePath, kind, StringUtil.formatFileSize(change.size), time)
        }
    }
}
