package io.github.supermonster003.autojs6.jetbrains.extras.dts

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.options.BoundConfigurable
import com.intellij.openapi.project.DumbAwareToggleAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.io.FileUtil
import com.intellij.ui.components.JBLabel
import com.intellij.ui.dsl.builder.bindItem
import com.intellij.ui.dsl.builder.panel
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.ui.TextListRenderer
import io.github.supermonster003.autojs6.jetbrains.extras.dts.ProjectDeclarations.Mode
import io.github.supermonster003.autojs6.jetbrains.extras.dts.ProjectDeclarations.Reason
import io.github.supermonster003.autojs6.jetbrains.extras.dts.ProjectDeclarations.Source
import io.github.supermonster003.autojs6.jetbrains.settings.AutoJs6Settings
import javax.swing.JButton

/**
 * Settings > Tools > AutoJs6 > Declarations (P6.4): this project's choice, where the declarations come from and their
 * version, and "check and download update". The global switch stays on the AutoJs6 page.
 */
class DeclarationsConfigurable(private val project: Project) : BoundConfigurable(AutoJs6Bundle.message("extras.dts.settings.title")) {

    private val declarations = ProjectDeclarations.getInstance(project)
    private val switchLabel = JBLabel()
    private val sourceLabel = JBLabel()
    private val pluginCopyLabel = JBLabel()
    private var checkButton: JButton? = null

    override fun createPanel() = panel {
        row { cell(switchLabel) }
        row(AutoJs6Bundle.message("extras.dts.settings.mode")) {
            comboBox(Mode.entries, TextListRenderer<Mode?>({ modeLabel(it) })).bindItem({ declarations.mode }, { declarations.mode = it ?: Mode.AUTO })
        }
        row(AutoJs6Bundle.message("extras.dts.settings.source")) { cell(sourceLabel) }
        row(AutoJs6Bundle.message("extras.dts.settings.plugin.copy")) { cell(pluginCopyLabel) }
        row {
            checkButton = button(AutoJs6Bundle.message("extras.dts.settings.check")) { checkForUpdate() }.component
        }.rowComment(AutoJs6Bundle.message("extras.dts.settings.check.comment"))
    }

    private fun checkForUpdate() {
        checkButton?.isEnabled = false
        DeclarationsUpdater.checkForUpdate(project) {
            checkButton?.isEnabled = true
            refreshLabels()
        }
    }

    override fun reset() {
        super.reset()
        refreshLabels()
    }

    override fun apply() {
        super.apply()
        refreshLabels()
    }

    private fun refreshLabels() {
        val enabled = AutoJs6Settings.instanceOrNull()?.state?.mountDeclarations != false
        switchLabel.text = AutoJs6Bundle.message(if (enabled) "extras.dts.settings.switch.on" else "extras.dts.settings.switch.off")
        sourceLabel.text = sourceText(declarations.source())
        pluginCopyLabel.text = pluginCopyText(DeclarationsStore.getInstance())
    }

    companion object {
        fun modeLabel(mode: Mode?): String = when (mode) {
            Mode.ON -> AutoJs6Bundle.message("extras.dts.mode.on")
            Mode.OFF -> AutoJs6Bundle.message("extras.dts.mode.off")
            else -> AutoJs6Bundle.message("extras.dts.mode.auto")
        }

        fun sourceText(source: Source): String = when (source) {
            is Source.ProjectCopy -> AutoJs6Bundle.message("extras.dts.source.project", FileUtil.toSystemDependentName(source.dir.path), source.version ?: "-")
            is Source.PluginCopy -> AutoJs6Bundle.message("extras.dts.source.plugin", source.copy.version)
            Source.Pending -> AutoJs6Bundle.message("extras.dts.source.pending")
            is Source.NotMounted -> when (source.reason) {
                Reason.DISABLED -> AutoJs6Bundle.message("extras.dts.source.disabled")
                Reason.OFF -> AutoJs6Bundle.message("extras.dts.source.off")
                Reason.NOT_AUTOJS6 -> AutoJs6Bundle.message("extras.dts.source.not.autojs6")
            }
        }

        fun pluginCopyText(store: DeclarationsStore): String {
            val current = store.current()
            val bundled = store.bundled?.version ?: "-"
            return when (current?.origin) {
                null -> AutoJs6Bundle.message("extras.dts.copy.none", bundled)
                DeclarationsStore.Origin.BUNDLED -> AutoJs6Bundle.message("extras.dts.copy.bundled", current.version)
                DeclarationsStore.Origin.DOWNLOADED -> AutoJs6Bundle.message("extras.dts.copy.downloaded", current.version, bundled)
            }
        }
    }
}

/**
 * Tools > AutoJs6 > "Mount AutoJs6 Declarations in This Project" (P6.4): switches the project between mounted and not
 * mounted. Projects with an AutoJs6 `project.json` switch between "automatic" and "never", other projects between
 * "always" and "automatic", so that the default stays the default.
 */
class ToggleProjectDeclarationsAction : DumbAwareToggleAction() {

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        super.update(e)
        if (e.project == null) {
            e.presentation.isEnabledAndVisible = false
            return
        }
        val enabled = AutoJs6Settings.instanceOrNull()?.state?.mountDeclarations != false
        e.presentation.isEnabled = enabled
        e.presentation.description = if (enabled) templatePresentation.description else AutoJs6Bundle.message("extras.dts.toggle.disabled")
    }

    override fun isSelected(e: AnActionEvent): Boolean {
        val project = e.project ?: return false
        return ProjectDeclarations.getInstance(project).isMounted()
    }

    override fun setSelected(e: AnActionEvent, state: Boolean) {
        val project = e.project ?: return
        val declarations = ProjectDeclarations.getInstance(project)
        declarations.mode = modeFor(state, declarations.isAutoJs6Project())
    }

    companion object {
        fun modeFor(mounted: Boolean, autoJs6Project: Boolean): Mode = when {
            mounted && autoJs6Project -> Mode.AUTO
            mounted -> Mode.ON
            autoJs6Project -> Mode.OFF
            else -> Mode.AUTO
        }
    }
}
