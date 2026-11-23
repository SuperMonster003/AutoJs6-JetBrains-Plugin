package io.github.supermonster003.autojs6.jetbrains.companion

import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptor
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.fileChooser.FileChooserFactory
import com.intellij.openapi.fileChooser.FileSaverDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.CheckBoxList
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBPasswordField
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import io.github.supermonster003.autojs6.devprotocol.adb.AdbDevice
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle.message
import io.github.supermonster003.autojs6.jetbrains.connection.ui.TextListRenderer
import java.awt.event.ActionEvent
import java.io.File
import java.nio.file.Path
import javax.swing.AbstractAction
import javax.swing.Action
import javax.swing.DefaultComboBoxModel
import javax.swing.JComboBox
import javax.swing.JComponent

/** The dialogs of the companion pack commands (P9.2 - P9.5). */
class CompanionDialogs(private val project: Project) : CompanionService.Ui {

    override fun choosePack(): Path? {
        val descriptor = packDescriptor().withTitle(message("companion.choose.pack"))
        return FileChooser.chooseFile(descriptor, project, project.guessProjectDir())?.toNioPath()
    }

    override fun chooseDevices(devices: List<AdbDevice>): List<String>? = DeviceChecklistDialog(project, devices).choose()

    override fun chooseDeploy(file: Path, facts: CompanionPackFacts?, report: InspectReport, serials: List<String>): DeployChoices? =
        DeployDialog(project, file, facts, report, serials).choose()

    override fun askPassword(file: Path, facts: CompanionPackFacts?): CharArray? = PasswordDialog(project, facts?.name?.ifEmpty { null } ?: file.fileName.toString()).ask()

    override fun chooseMake(catalog: List<CatalogPlugin>?): BuildChoices? = MakeDialog(project).choose()

    override fun chooseOutput(choices: BuildChoices): Path? {
        val descriptor = FileSaverDescriptor(message("companion.make.save.title"), message("companion.make.save.description"), CompanionPackFileType.EXTENSION)
        val dir = project.guessProjectDir()
        val name = defaultFileName(choices.name)
        return FileChooserFactory.getInstance().createSaveFileDialog(descriptor, project).save(dir, name)?.file?.toPath()
    }

    companion object {
        /** Single `.aj6pack` files. */
        fun packDescriptor(): FileChooserDescriptor =
            FileChooserDescriptorFactory.createSingleFileNoJarsDescriptor().withFileFilter { it.extension.equals(CompanionPackFileType.EXTENSION, ignoreCase = true) }

        /** The suggested file name: the pack name without characters file systems refuse, or `companion`. */
        fun defaultFileName(name: String): String {
            val base = name.trim().replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_").trim('.', ' ').take(80).ifEmpty { "companion" }
            return "$base.${CompanionPackFileType.EXTENSION}"
        }

        internal fun browse(field: TextFieldWithBrowseButton, project: Project, descriptor: FileChooserDescriptor) {
            field.addActionListener {
                val current = field.text.trim().takeIf { it.isNotEmpty() }?.let { LocalFileSystem.getInstance().findFileByIoFile(File(it)) }
                FileChooser.chooseFile(descriptor, project, field, current) { file: VirtualFile -> field.text = file.path }
            }
        }
    }
}

/** The devices to deploy to (P9.4): the online adb devices; a single device starts checked. */
class DeviceChecklistDialog(project: Project, private val devices: List<AdbDevice>) : DialogWrapper(project) {

    private val list = CheckBoxList<AdbDevice>()

    init {
        title = message("companion.devices.title")
        devices.forEach { list.addItem(it, it.displayName, devices.size == 1) }
        init()
    }

    override fun createCenterPanel(): JComponent = panel {
        row { label(message("companion.devices.label")) }
        row { cell(JBScrollPane(list).apply { preferredSize = JBUI.size(420, 160) }).align(AlignX.FILL).resizableColumn() }
    }

    override fun getPreferredFocusedComponent(): JComponent = list

    override fun doValidate(): ValidationInfo? = if (checked().isEmpty()) ValidationInfo(message("companion.devices.none"), list) else null

    fun checked(): List<String> = devices.filter { list.isItemSelected(it) }.map { it.serial }

    fun setChecked(serial: String, checked: Boolean) {
        devices.firstOrNull { it.serial == serial }?.let { list.setItemSelected(it, checked) }
    }

    fun choose(): List<String>? = if (showAndGet()) checked() else null
}

/**
 * "Deploy to Devices" (P9.4, the first table of host `docs/companion/ide-integration.md` 3.3): what the pack holds, the
 * devices, and collapsed options for the parts, the plugin source, setting categories, plugin settings, the file policy
 * and another AutoJs6 package. "Deploy" deploys, "Dry Run" shows the plan of each device and changes nothing.
 */
class DeployDialog(
    private val project: Project,
    private val file: Path,
    private val facts: CompanionPackFacts?,
    private val report: InspectReport,
    private val serials: List<String>,
) : DialogWrapper(project) {

    enum class PluginSettingsChoice(val key: String) {
        DEFAULT("companion.deploy.plugin.settings.default"),
        NONE("companion.deploy.plugin.settings.none"),
        CHOOSE("companion.deploy.plugin.settings.choose"),
    }

    private val categoryIds = facts?.settings?.categories.orEmpty()
    private val pluginIds = facts?.settings?.pluginIds.orEmpty()

    val plugins = JBCheckBox(message("companion.deploy.part.plugins"), report.plugins.isNotEmpty()).apply { isEnabled = report.plugins.isNotEmpty() }
    val settings = JBCheckBox(message("companion.deploy.part.settings"), report.settings != null).apply { isEnabled = report.settings != null }
    val permissions = JBCheckBox(message("companion.deploy.part.permissions"), report.permissions > 0).apply { isEnabled = report.permissions > 0 }
    val files = JBCheckBox(message("companion.deploy.part.files"), report.files > 0).apply { isEnabled = report.files > 0 }
    val pluginSource = JComboBox(DefaultComboBoxModel(PluginSource.values())).apply { renderer = labels { message("companion.deploy.source.${it.name.lowercase()}") } }
    val chooseCategories = JBCheckBox(message("companion.deploy.categories.choose")).apply { isEnabled = categoryIds.isNotEmpty() }
    private val categories = CheckBoxList<String>()
    val pluginSettings = JComboBox(DefaultComboBoxModel(PluginSettingsChoice.values())).apply { renderer = labels { message(it.key) } }
    private val pluginSettingsList = CheckBoxList<String>()
    val filePolicy = JComboBox(DefaultComboBoxModel(FileChoice.values())).apply {
        renderer = labels { if (it == FileChoice.PACK) message("companion.deploy.files.pack", facts?.policyHint ?: "skip") else message("companion.deploy.files.${it.name.lowercase()}") }
    }
    val hostApk = TextFieldWithBrowseButton()

    private var dryRun = false

    /**
     * "Dry Run": validates like "Deploy" and closes with [dryRun] set. Not through `okAction.actionPerformed`: the click
     * on this button already marks the dialog's action as running, so the OK action returned at once and "Dry Run" did
     * nothing (E4 8.6, T203).
     */
    private val dryRunAction = object : AbstractAction(message("companion.deploy.dry.run")) {
        override fun actionPerformed(e: ActionEvent) {
            val problems = doValidateAll()
            if (problems.isNotEmpty()) {
                updateErrorInfo(problems)
                startTrackingValidation()
                if (problems.any { !it.okEnabled }) return
            }
            dryRun = true
            doOKAction()
            if (!isDisposed && exitCode != OK_EXIT_CODE) dryRun = false
        }
    }

    init {
        title = message("companion.deploy.title", facts?.name?.ifEmpty { null } ?: file.fileName.toString())
        setOKButtonText(message("companion.deploy.ok"))
        categoryIds.forEach { categories.addItem(it, it, true) }
        pluginIds.forEach { pluginSettingsList.addItem(it, it, true) }
        CompanionDialogs.browse(hostApk, project, FileChooserDescriptorFactory.createSingleFileNoJarsDescriptor().withFileFilter { it.extension.equals("apk", true) })
        listOf(plugins, settings, files, chooseCategories).forEach { box -> box.addActionListener { updateEnabled() } }
        pluginSettings.addActionListener { updateEnabled() }
        updateEnabled()
        init()
    }

    private fun updateEnabled() {
        pluginSource.isEnabled = plugins.isSelected
        val withSettings = settings.isSelected && report.settings != null
        chooseCategories.isEnabled = withSettings && categoryIds.isNotEmpty()
        categories.isEnabled = chooseCategories.isEnabled && chooseCategories.isSelected
        pluginSettings.isEnabled = withSettings && pluginIds.isNotEmpty()
        pluginSettingsList.isEnabled = pluginSettings.isEnabled && pluginSettings.selectedItem == PluginSettingsChoice.CHOOSE
        filePolicy.isEnabled = files.isSelected
    }

    override fun createActions(): Array<Action> = arrayOf(okAction, dryRunAction, cancelAction)

    override fun createCenterPanel(): JComponent = panel {
        row { label(summary()) }
        row { label(message("companion.deploy.devices", serials.joinToString(", "))) }
        val sealed = report.settings?.sealed == true
        if (sealed) row { comment(message("companion.deploy.sealed")) }
        collapsibleGroup(message("companion.deploy.options"), indent = false) {
            row {
                cell(plugins)
                cell(settings)
                cell(permissions)
                cell(files)
            }
            row(message("companion.deploy.source")) { cell(pluginSource) }
            if (categoryIds.isNotEmpty()) {
                row { cell(chooseCategories) }
                row { cell(JBScrollPane(categories).apply { preferredSize = JBUI.size(420, 90) }).align(AlignX.FILL).resizableColumn() }
            }
            if (pluginIds.isNotEmpty()) {
                row(message("companion.deploy.plugin.settings")) { cell(pluginSettings) }
                row { cell(JBScrollPane(pluginSettingsList).apply { preferredSize = JBUI.size(420, 70) }).align(AlignX.FILL).resizableColumn() }
            }
            row(message("companion.deploy.files")) { cell(filePolicy) }
            row(message("companion.deploy.host.apk")) { cell(hostApk).align(AlignX.FILL).resizableColumn() }.rowComment(message("companion.deploy.host.apk.comment"))
        }
    }

    private fun summary(): String {
        val s = report.settings
        val settingsText = if (s == null) message("companion.none") else message("companion.deploy.summary.settings", s.categories, s.plugins)
        return message("companion.deploy.summary.pack", report.plugins.size, settingsText, report.permissions, report.files)
    }

    override fun doValidate(): ValidationInfo? {
        if (!plugins.isSelected && !settings.isSelected && !permissions.isSelected && !files.isSelected) return ValidationInfo(message("companion.deploy.problem.nothing"))
        if (categories.isEnabled && checked(categories, categoryIds).isEmpty()) return ValidationInfo(message("companion.deploy.problem.categories"), categories)
        if (pluginSettingsList.isEnabled && checked(pluginSettingsList, pluginIds).isEmpty()) return ValidationInfo(message("companion.deploy.problem.plugin.settings"), pluginSettingsList)
        return null
    }

    private fun checked(list: CheckBoxList<String>, ids: List<String>): List<String> = ids.filter { list.isItemSelected(it) }

    /** Checks or unchecks a setting category or plugin settings entry (tests). */
    fun setChecked(id: String, checked: Boolean) {
        if (id in categoryIds) categories.setItemSelected(id, checked)
        if (id in pluginIds) pluginSettingsList.setItemSelected(id, checked)
    }

    /** What the dialog stands for; [dryRun] for the button "Dry Run". */
    fun choices(dryRun: Boolean = this.dryRun): DeployChoices {
        val withSettings = settings.isSelected || report.settings == null
        return DeployChoices(
            pack = file.toString(),
            serials = serials,
            dryRun = dryRun,
            plugins = plugins.isSelected || report.plugins.isEmpty(),
            settings = withSettings,
            permissions = permissions.isSelected || report.permissions == 0,
            files = files.isSelected || report.files == 0,
            pluginSource = pluginSource.selectedItem as PluginSource,
            categories = if (categories.isEnabled) checked(categories, categoryIds) else null,
            pluginSettings = when {
                !pluginSettings.isEnabled -> null
                pluginSettings.selectedItem == PluginSettingsChoice.NONE -> emptyList()
                pluginSettings.selectedItem == PluginSettingsChoice.CHOOSE -> checked(pluginSettingsList, pluginIds)
                else -> null
            },
            filePolicy = filePolicy.selectedItem as FileChoice,
            hostApk = hostApk.text.trim().ifEmpty { null },
        )
    }

    fun choose(): DeployChoices? = if (showAndGet()) choices() else null
}

/** The password of sealed settings (T46): typed in a password field, returned as a char array, the field cleared. */
class PasswordDialog(project: Project, packName: String) : DialogWrapper(project) {

    val field = JBPasswordField()

    private val prompt = message("companion.password.label", packName)

    init {
        title = message("companion.password.title")
        setOKButtonText(message("companion.password.ok"))
        init()
    }

    override fun createCenterPanel(): JComponent = panel {
        row { label(prompt) }
        row { cell(field).align(AlignX.FILL).resizableColumn() }
        row { comment(message("companion.password.comment")) }
    }

    override fun getPreferredFocusedComponent(): JComponent = field

    /**
     * The password, or `null` when cancelled; the caller zeroes it. Empty (like the VSCode extension): the sealed part
     * is not imported, and the command line lists it in its summary.
     */
    fun ask(): CharArray? {
        val ok = showAndGet()
        val password = if (ok) field.password else null
        field.text = ""
        return password
    }
}

/**
 * "Make" (P9.5, the second table of host `docs/companion/ide-integration.md` 3.3) for the command line 1.1.0: plugin
 * names typed by hand (the list of the official index is planned for a later version, P10.1, T167), ABIs or "manifest only", a settings
 * archive, permissions (ids of the permission wizard or a file), a files directory with its policy, an AutoJs6 package
 * and the name shown on the device.
 */
class MakeDialog(private val project: Project) : DialogWrapper(project) {

    enum class PermissionMode { NONE, CHOOSE, FILE }

    val plugins = JBTextField()
    val manifestOnly = JBCheckBox(message("companion.make.manifest.only"))
    val abis = CompanionOptions.KNOWN_ABIS.associateWith { JBCheckBox(it, it == CompanionOptions.DEFAULT_ABI) }
    val settingsFile = TextFieldWithBrowseButton()
    val permissionMode = JComboBox(DefaultComboBoxModel(PermissionMode.values())).apply { renderer = labels { message("companion.make.permissions.${it.name.lowercase()}") } }
    private val permissionList = CheckBoxList<String>()
    val permissionFile = TextFieldWithBrowseButton()
    val filesDir = TextFieldWithBrowseButton()
    val filePolicy = JComboBox(DefaultComboBoxModel(arrayOf(FileChoice.SKIP, FileChoice.OVERWRITE))).apply { renderer = labels { message("companion.deploy.files.${it.name.lowercase()}") } }
    val hostApk = TextFieldWithBrowseButton()
    val name = JBTextField()

    init {
        title = message("companion.make.title")
        setOKButtonText(message("companion.make.ok"))
        CompanionOptions.PERMISSION_IDS.forEach { permissionList.addItem(it, CompanionMessages.permissionLabel(it), false) }
        CompanionDialogs.browse(settingsFile, project, FileChooserDescriptorFactory.createSingleFileNoJarsDescriptor().withFileFilter {
            it.extension.equals("zip", true) || it.extension.equals(CompanionPackFileType.EXTENSION, true)
        })
        CompanionDialogs.browse(permissionFile, project, FileChooserDescriptorFactory.createSingleFileNoJarsDescriptor().withFileFilter {
            it.extension.equals("json", true) || it.extension.equals(CompanionPackFileType.EXTENSION, true)
        })
        CompanionDialogs.browse(filesDir, project, FileChooserDescriptorFactory.createSingleFolderDescriptor())
        CompanionDialogs.browse(hostApk, project, FileChooserDescriptorFactory.createSingleFileNoJarsDescriptor().withFileFilter { it.extension.equals("apk", true) })
        manifestOnly.addActionListener { updateEnabled() }
        permissionMode.addActionListener { updateEnabled() }
        filesDir.textField.document.addDocumentListener(object : com.intellij.ui.DocumentAdapter() {
            override fun textChanged(e: javax.swing.event.DocumentEvent) = updateEnabled()
        })
        updateEnabled()
        init()
    }

    private fun updateEnabled() {
        abis.values.forEach { it.isEnabled = !manifestOnly.isSelected }
        permissionList.isEnabled = permissionMode.selectedItem == PermissionMode.CHOOSE
        permissionFile.isEnabled = permissionMode.selectedItem == PermissionMode.FILE
        filePolicy.isEnabled = filesDir.text.isNotBlank()
    }

    override fun createCenterPanel(): JComponent = panel {
        row(message("companion.make.plugins")) { cell(plugins).align(AlignX.FILL).resizableColumn() }.rowComment(message("companion.make.plugins.comment"))
        // The rest folded under "Options", as in the deploy dialog (P9.5: no long flat dialogs; E4 8.7, T200).
        collapsibleGroup(message("companion.deploy.options"), indent = false) {
            row { cell(manifestOnly) }
            row(message("companion.make.abis")) { abis.values.forEach { cell(it) } }
            row(message("companion.make.settings.file")) { cell(settingsFile).align(AlignX.FILL).resizableColumn() }.rowComment(message("companion.make.settings.comment"))
            row(message("companion.make.permissions")) { cell(permissionMode) }
            row { cell(JBScrollPane(permissionList).apply { preferredSize = JBUI.size(420, 110) }).align(AlignX.FILL).resizableColumn() }
            row(message("companion.make.permissions.file.label")) { cell(permissionFile).align(AlignX.FILL).resizableColumn() }
            row(message("companion.make.files.dir")) { cell(filesDir).align(AlignX.FILL).resizableColumn() }
            row(message("companion.make.files.policy")) { cell(filePolicy) }
            row(message("companion.make.host.apk")) { cell(hostApk).align(AlignX.FILL).resizableColumn() }
            row(message("companion.make.name.label")) { cell(name).align(AlignX.FILL).resizableColumn() }.rowComment(message("companion.make.name.comment", CompanionOptions.MAX_NAME_BYTES))
        }
    }

    override fun getPreferredFocusedComponent(): JComponent = plugins

    /** What the dialog stands for. */
    fun choices(): BuildChoices = BuildChoices(
        plugins = CompanionOptions.parsePluginSpecs(plugins.text),
        manifestOnly = manifestOnly.isSelected,
        abis = abis.filterValues { it.isSelected }.keys.toList(),
        settings = settingsFile.text.trim().ifEmpty { null },
        permissions = when (permissionMode.selectedItem) {
            PermissionMode.CHOOSE -> PermissionChoice.Ids(CompanionOptions.PERMISSION_IDS.filter { permissionList.isItemSelected(it) })
            PermissionMode.FILE -> permissionFile.text.trim().takeIf { it.isNotEmpty() }?.let { PermissionChoice.FromFile(it) } ?: PermissionChoice.None
            else -> PermissionChoice.None
        },
        filesDir = filesDir.text.trim().ifEmpty { null },
        filePolicy = filePolicy.selectedItem as FileChoice,
        hostApk = hostApk.text.trim().ifEmpty { null },
        name = name.text,
    )

    /** Checks or unchecks a permission of the list (tests). */
    fun setPermission(id: String, checked: Boolean) = permissionList.setItemSelected(id, checked)

    override fun doValidate(): ValidationInfo? {
        val c = choices()
        val problem = CompanionOptions.checkBuild(c) ?: return null
        val component = when (problem) {
            BuildProblem.NAME -> name
            BuildProblem.NO_ABI -> abis.values.first()
            else -> plugins
        }
        val text = if (problem == BuildProblem.PLUGIN_SPEC) {
            message(problem.messageKey, c.plugins.first { !CompanionOptions.isPluginSpec(it) })
        } else {
            message(problem.messageKey, CompanionOptions.MAX_NAME_BYTES)
        }
        return ValidationInfo(text, component)
    }

    fun choose(): BuildChoices? = if (showAndGet()) choices() else null
}

/** A list cell renderer that shows `text(value)`. */
private fun <T> labels(text: (T) -> String) = TextListRenderer<T>(text)
