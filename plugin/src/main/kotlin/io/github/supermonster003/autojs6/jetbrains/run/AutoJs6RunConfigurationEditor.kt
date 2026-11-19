package io.github.supermonster003.autojs6.jetbrains.run

import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.util.io.FileUtil
import com.intellij.ui.components.JBRadioButton
import com.intellij.util.ui.FormBuilder
import com.intellij.util.ui.JBUI
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6TargetDeviceService
import io.github.supermonster003.autojs6.jetbrains.connection.actions.TargetDeviceComboAction
import java.awt.BorderLayout
import javax.swing.ButtonGroup
import javax.swing.JComponent
import javax.swing.JPanel

/**
 * Editor of `AutoJs6 Script` / `AutoJs6 Project` (P3.2): the file or project directory and the target devices. "Follow
 * the target selector" shows what the selector currently means (the maintainer's rule for automatic choices).
 */
class AutoJs6RunConfigurationEditor(private val project: Project, private val isProject: Boolean) : SettingsEditor<AutoJs6RunConfiguration>() {

    /** A device of the combo box; [connected] is `false` for the remembered device while it is away. */
    internal data class DeviceChoice(val id: String, val name: String, val connected: Boolean) {
        override fun toString(): String = if (connected) name else AutoJs6Bundle.message("run.editor.device.offline", name)
    }

    private val pathField = TextFieldWithBrowseButton()
    private val follow = JBRadioButton()
    private val device = JBRadioButton(AutoJs6Bundle.message("run.editor.target.device"))
    private val ask = JBRadioButton(AutoJs6Bundle.message("run.editor.target.ask"))
    private val devices = ComboBox<DeviceChoice>()

    init {
        ButtonGroup().apply {
            add(follow)
            add(device)
            add(ask)
        }
        listOf(follow, device, ask).forEach { button -> button.addActionListener { devices.isEnabled = device.isSelected } }
        pathField.addActionListener { browse() }
    }

    private fun browse() {
        val descriptor = if (isProject) FileChooserDescriptorFactory.createSingleFolderDescriptor() else FileChooserDescriptorFactory.createSingleFileNoJarsDescriptor()
        descriptor.title = AutoJs6Bundle.message(if (isProject) "run.editor.choose.project" else "run.editor.choose.script")
        val initial = ScriptSources.find(pathField.text)
        FileChooser.chooseFile(descriptor, project, pathField, initial) { pathField.text = FileUtil.toSystemDependentName(it.path) }
    }

    override fun resetEditorFrom(configuration: AutoJs6RunConfiguration) {
        pathField.text = configuration.path?.let { FileUtil.toSystemDependentName(it) }.orEmpty()
        val service = AutoJs6RunService.getInstance(project)
        val connections = if (service.hasConnections()) service.connections() else emptyList()
        val selected = AutoJs6TargetDeviceService.getInstance(project).selectedConnection(connections)
        val current = if (connections.isEmpty()) AutoJs6Bundle.message("run.editor.target.none") else TargetDeviceComboAction.label(connections, selected)
        follow.text = AutoJs6Bundle.message("run.editor.target.follow", current)
        val choices = connections.map { DeviceChoice(it.deviceId, it.deviceName, true) }.toMutableList()
        val id = configuration.deviceId
        if (id != null && choices.none { it.id == id }) choices += DeviceChoice(id, configuration.deviceName ?: id, false)
        devices.removeAllItems()
        choices.forEach { devices.addItem(it) }
        devices.selectedItem = choices.firstOrNull { it.id == id } ?: choices.firstOrNull()
        when (configuration.targetMode) {
            TargetMode.FOLLOW -> follow.isSelected = true
            TargetMode.DEVICE -> device.isSelected = true
            TargetMode.ASK -> ask.isSelected = true
        }
        devices.isEnabled = device.isSelected
    }

    override fun applyEditorTo(configuration: AutoJs6RunConfiguration) {
        configuration.path = pathField.text
        configuration.targetMode = when {
            device.isSelected -> TargetMode.DEVICE
            ask.isSelected -> TargetMode.ASK
            else -> TargetMode.FOLLOW
        }
        val choice = devices.selectedItem as? DeviceChoice
        if (configuration.targetMode == TargetMode.DEVICE || choice != null) {
            configuration.deviceId = choice?.id
            configuration.deviceName = choice?.name
        }
    }

    override fun createEditor(): JComponent {
        val deviceRow = JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
            add(device, BorderLayout.WEST)
            add(devices, BorderLayout.CENTER)
        }
        val targets = JPanel(java.awt.GridLayout(0, 1, 0, JBUI.scale(2))).apply {
            add(follow)
            add(deviceRow)
            add(ask)
        }
        return FormBuilder.createFormBuilder()
            .addLabeledComponent(AutoJs6Bundle.message(if (isProject) "run.editor.project" else "run.editor.script"), pathField)
            .addLabeledComponent(AutoJs6Bundle.message("run.editor.target"), targets, true)
            .addComponentFillVertically(JPanel(), 0)
            .panel
    }
}
