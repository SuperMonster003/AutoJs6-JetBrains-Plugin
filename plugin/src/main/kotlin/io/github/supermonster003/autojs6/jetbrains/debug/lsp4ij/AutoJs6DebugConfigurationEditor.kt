package io.github.supermonster003.autojs6.jetbrains.debug.lsp4ij

import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.util.io.FileUtil
import com.intellij.ui.JBIntSpinner
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBRadioButton
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.FormBuilder
import com.intellij.util.ui.JBUI
import io.github.supermonster003.autojs6.devprotocol.debug.DebugConfigs
import io.github.supermonster003.autojs6.devprotocol.debug.DebugTransport
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6TargetDeviceService
import io.github.supermonster003.autojs6.jetbrains.connection.actions.TargetDeviceComboAction
import io.github.supermonster003.autojs6.jetbrains.connection.ui.TextListRenderer
import io.github.supermonster003.autojs6.jetbrains.debug.DebugRequest
import io.github.supermonster003.autojs6.jetbrains.run.AutoJs6RunConfigurationEditor
import io.github.supermonster003.autojs6.jetbrains.run.AutoJs6RunService
import io.github.supermonster003.autojs6.jetbrains.run.ScriptSources
import io.github.supermonster003.autojs6.jetbrains.run.TargetMode
import java.awt.BorderLayout
import java.awt.GridLayout
import javax.swing.ButtonGroup
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel

/**
 * Editor of `AutoJs6 Debug` (3-Probe P9.2 item 1): the appendix D parameters (launch: a script, a project directory or
 * the current file; attach: `targetId` / `targetName` / `waitForTarget`) and the target device as in `AutoJs6 Script`.
 *
 * The fields of the other request and the device list of the other target modes are hidden with their labels, not
 * greyed out, and keep their values for a switch back (T314, E4 2026-11-27 item 6); "child sessions" depends on "child
 * scripts" of the same mode and stays in place, enabled with it.
 */
class AutoJs6DebugConfigurationEditor(private val project: Project) : SettingsEditor<AutoJs6DebugConfiguration>() {

    private enum class Terminate(val value: Boolean?, val key: String) {
        DEFAULT(null, "debug.editor.terminate.default"),
        YES(true, "debug.editor.terminate.yes"),
        NO(false, "debug.editor.terminate.no");

        companion object {
            fun of(value: Boolean?): Terminate = entries.first { it.value == value }
        }
    }

    private val request = ComboBox(DebugRequest.entries.toTypedArray()).apply {
        renderer = TextListRenderer<DebugRequest>({ AutoJs6Bundle.message(if (it == DebugRequest.ATTACH) "debug.editor.request.attach" else "debug.editor.request.launch") })
    }
    private val pathField = TextFieldWithBrowseButton()
    private val isProject = JBCheckBox(AutoJs6Bundle.message("debug.editor.project"))
    private val stopOnEntry = JBCheckBox(AutoJs6Bundle.message("debug.editor.stop.on.entry"))
    private val targetId = JBTextField()
    private val targetName = JBTextField()
    private val waitForTarget = JBCheckBox(AutoJs6Bundle.message("debug.editor.wait.for.target"))
    private val justMyCode = JBCheckBox(AutoJs6Bundle.message("debug.editor.just.my.code"))
    private val stopAllThreads = JBCheckBox(AutoJs6Bundle.message("debug.editor.stop.all.threads"))
    private val uiThreadPauseTimeout = JBIntSpinner(DebugConfigs.DEFAULT_UI_THREAD_PAUSE_TIMEOUT_MS, 0, MAX_UI_THREAD_PAUSE_TIMEOUT_MS, 1000)
    private val debugChildScripts = JBCheckBox(AutoJs6Bundle.message("debug.editor.child.scripts"))
    private val childSessions = JBCheckBox(AutoJs6Bundle.message("debug.editor.child.sessions"))
    private val transport = ComboBox(DebugTransport.entries.toTypedArray()).apply {
        renderer = TextListRenderer<DebugTransport>({ AutoJs6Bundle.message("debug.editor.transport.${it.wire}") })
    }
    private val terminate = ComboBox(Terminate.entries.toTypedArray()).apply {
        renderer = TextListRenderer<Terminate>({ AutoJs6Bundle.message(it.key) })
    }
    private val follow = JBRadioButton()
    private val device = JBRadioButton(AutoJs6Bundle.message("run.editor.target.device"))
    private val ask = JBRadioButton(AutoJs6Bundle.message("run.editor.target.ask"))
    private val devices = ComboBox<AutoJs6RunConfigurationEditor.DeviceChoice>()

    /** The label of a labeled field (FormBuilder's `labelFor`), hidden with it. */
    private val labels = HashMap<JComponent, JComponent>()
    private var form: JComponent? = null

    init {
        mapOf(
            request to "request", pathField to "path", isProject to "project", stopOnEntry to "stopOnEntry", targetId to "targetId",
            targetName to "targetName", waitForTarget to "waitForTarget", debugChildScripts to "childScripts",
            childSessions to "childSessions", follow to "follow", device to "device", ask to "ask", devices to "devices",
        ).forEach { (component, name) -> component.name = NAME_PREFIX + name }
        (pathField.textField as? JBTextField)?.emptyText?.text = AutoJs6Bundle.message("debug.editor.path.empty")
        ButtonGroup().apply {
            add(follow)
            add(device)
            add(ask)
        }
        listOf(follow, device, ask).forEach { button -> button.addActionListener { updateFields() } }
        pathField.addActionListener { browse() }
        request.addActionListener { updateFields() }
        debugChildScripts.addActionListener { updateFields() }
    }

    private fun updateFields() {
        val attach = request.selectedItem == DebugRequest.ATTACH
        listOf(pathField, isProject, stopOnEntry).forEach { show(it, !attach) }
        listOf(targetId, targetName, waitForTarget).forEach { show(it, attach) }
        show(devices, device.isSelected)
        childSessions.isEnabled = debugChildScripts.isSelected
        form?.revalidate()
        form?.repaint()
    }

    private fun show(component: JComponent, visible: Boolean) {
        component.isVisible = visible
        labels[component]?.isVisible = visible
    }

    private fun browse() {
        val folder = isProject.isSelected
        val descriptor = if (folder) FileChooserDescriptorFactory.createSingleFolderDescriptor() else FileChooserDescriptorFactory.createSingleFileNoJarsDescriptor()
        descriptor.title = AutoJs6Bundle.message(if (folder) "run.editor.choose.project" else "run.editor.choose.script")
        val initial = ScriptSources.find(FileUtil.toSystemIndependentName(pathField.text.trim()))
        FileChooser.chooseFile(descriptor, project, pathField, initial) { pathField.text = FileUtil.toSystemDependentName(it.path) }
    }

    override fun resetEditorFrom(configuration: AutoJs6DebugConfiguration) {
        val settings = configuration.settings()
        request.selectedItem = settings.request
        pathField.text = settings.path?.let { FileUtil.toSystemDependentName(it) }.orEmpty()
        isProject.isSelected = settings.isProject
        stopOnEntry.isSelected = settings.stopOnEntry
        targetId.text = settings.targetId.orEmpty()
        targetName.text = settings.targetName.orEmpty()
        waitForTarget.isSelected = settings.waitForTarget
        justMyCode.isSelected = settings.justMyCode
        stopAllThreads.isSelected = settings.stopAllThreads
        uiThreadPauseTimeout.number = settings.uiThreadPauseTimeoutMs.coerceIn(0, MAX_UI_THREAD_PAUSE_TIMEOUT_MS)
        debugChildScripts.isSelected = settings.debugChildScripts
        childSessions.isSelected = settings.childSessions
        transport.selectedItem = settings.transport
        terminate.selectedItem = Terminate.of(settings.terminateOnDisconnect)

        val service = AutoJs6RunService.getInstance(project)
        val connections = if (service.hasConnections()) service.connections() else emptyList()
        val selected = AutoJs6TargetDeviceService.getInstance(project).selectedConnection(connections)
        val current = if (connections.isEmpty()) AutoJs6Bundle.message("run.editor.target.none") else TargetDeviceComboAction.label(connections, selected)
        follow.text = AutoJs6Bundle.message("run.editor.target.follow", current)
        val choices = connections.map { AutoJs6RunConfigurationEditor.DeviceChoice(it.deviceId, it.deviceName, true) }.toMutableList()
        val id = settings.deviceId
        if (id != null && choices.none { it.id == id }) choices += AutoJs6RunConfigurationEditor.DeviceChoice(id, settings.deviceName ?: id, false)
        devices.removeAllItems()
        choices.forEach { devices.addItem(it) }
        devices.selectedItem = choices.firstOrNull { it.id == id } ?: choices.firstOrNull()
        when (settings.targetMode) {
            TargetMode.FOLLOW -> follow.isSelected = true
            TargetMode.DEVICE -> device.isSelected = true
            TargetMode.ASK -> ask.isSelected = true
        }
        updateFields()
    }

    override fun applyEditorTo(configuration: AutoJs6DebugConfiguration) {
        val old = configuration.settings()
        val targetMode = when {
            device.isSelected -> TargetMode.DEVICE
            ask.isSelected -> TargetMode.ASK
            else -> TargetMode.FOLLOW
        }
        val choice = devices.selectedItem as? AutoJs6RunConfigurationEditor.DeviceChoice
        val keepDevice = targetMode == TargetMode.DEVICE || choice != null
        configuration.apply(
            old.copy(
                request = request.selectedItem as? DebugRequest ?: DebugRequest.LAUNCH,
                path = pathField.text.trim().takeIf { it.isNotEmpty() }?.let { FileUtil.toSystemIndependentName(it) },
                isProject = isProject.isSelected,
                targetMode = targetMode,
                deviceId = if (keepDevice) choice?.id else old.deviceId,
                deviceName = if (keepDevice) choice?.name else old.deviceName,
                targetId = targetId.text.trim().takeIf { it.isNotEmpty() },
                targetName = targetName.text.trim().takeIf { it.isNotEmpty() },
                waitForTarget = waitForTarget.isSelected,
                stopOnEntry = stopOnEntry.isSelected,
                justMyCode = justMyCode.isSelected,
                stopAllThreads = stopAllThreads.isSelected,
                uiThreadPauseTimeoutMs = uiThreadPauseTimeout.number,
                debugChildScripts = debugChildScripts.isSelected,
                childSessions = childSessions.isSelected,
                transport = transport.selectedItem as? DebugTransport ?: DebugTransport.AUTO,
                terminateOnDisconnect = (terminate.selectedItem as? Terminate ?: Terminate.DEFAULT).value,
            ),
        )
    }

    override fun createEditor(): JComponent {
        val deviceRow = JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
            add(device, BorderLayout.WEST)
            add(devices, BorderLayout.CENTER)
        }
        val targets = JPanel(GridLayout(0, 1, 0, JBUI.scale(2))).apply {
            add(follow)
            add(deviceRow)
            add(ask)
        }
        val panel = FormBuilder.createFormBuilder()
            .addLabeledComponent(AutoJs6Bundle.message("debug.editor.request"), request)
            .addLabeledComponent(AutoJs6Bundle.message("debug.editor.path"), pathField)
            .addComponent(isProject)
            .addComponent(stopOnEntry)
            .addLabeledComponent(AutoJs6Bundle.message("debug.editor.target.id"), targetId)
            .addLabeledComponent(AutoJs6Bundle.message("debug.editor.target.name"), targetName)
            .addComponent(waitForTarget)
            .addSeparator()
            .addComponent(justMyCode)
            .addComponent(stopAllThreads)
            .addLabeledComponent(AutoJs6Bundle.message("debug.editor.ui.thread.pause.timeout"), uiThreadPauseTimeout)
            .addComponent(debugChildScripts)
            .addComponent(childSessions)
            .addLabeledComponent(AutoJs6Bundle.message("debug.editor.transport"), transport)
            .addLabeledComponent(AutoJs6Bundle.message("debug.editor.terminate"), terminate)
            .addSeparator()
            .addLabeledComponent(AutoJs6Bundle.message("run.editor.target"), targets, true)
            .addComponentFillVertically(JPanel(), 0)
            .panel
        labels.clear()
        for (label in panel.components.filterIsInstance<JLabel>()) (label.labelFor as? JComponent)?.let { labels[it] = label }
        form = panel
        updateFields()
        return panel
    }

    companion object {
        /** The component names of the editor (`autojs6.debug.editor.path` and so on), for tests. */
        const val NAME_PREFIX: String = "autojs6.debug.editor."

        /** Appendix D has no upper bound (0 = never continue); the spinner needs one, a day is beyond any useful pause. */
        private const val MAX_UI_THREAD_PAUSE_TIMEOUT_MS = 86_400_000
    }
}
