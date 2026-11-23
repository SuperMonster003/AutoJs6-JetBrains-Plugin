package io.github.supermonster003.autojs6.jetbrains.log

import com.intellij.execution.actions.ClearConsoleAction
import com.intellij.execution.filters.TextConsoleBuilderFactory
import com.intellij.execution.filters.TextConsoleBuilderImpl
import com.intellij.execution.filters.UrlFilter
import com.intellij.execution.ui.ConsoleView
import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DataSink
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.KeepPopupOnPerform
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.actionSystem.UiDataProvider
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.SimpleToolWindowPanel
import com.intellij.openapi.util.Disposer
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6DataKeys
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6DeviceService

/**
 * Content of one device tab of `AutoJs6 Log` (P3.4): a read-only console with the level filter, clear, soft wraps and
 * "scroll to the end" (auto-scroll) on the left. [AutoJs6DataKeys.DEVICE] is the device while it is connected, so that
 * actions added to the group [TOOLBAR_GROUP] (run actions, P3.1) act on it.
 */
class DeviceLogPanel internal constructor(private val project: Project, val channel: DeviceLogChannel) :
    SimpleToolWindowPanel(false, true), UiDataProvider, Disposable {

    val console: ConsoleView = TextConsoleBuilderFactory.getInstance().createBuilder(project).apply {
        setViewer(true)
        // Q97 = B (T209): only the plugin's own filters. The platform's predefined console filters (ConsoleFilterProvider)
        // read common lines such as "/D: Screen: 1800 x 2880" as "path:line" and underline links that open nothing; the
        // paths in a device log are the device's, which only AutoJs6LogFilter maps to local files. Web links stay.
        (this as? TextConsoleBuilderImpl)?.setUsePredefinedMessageFilter(false)
        addFilter(AutoJs6LogFilter(project))
        addFilter(UrlFilter(project))
    }.console

    init {
        Disposer.register(this, console)
        setContent(console.component)
        val group = DefaultActionGroup()
        group.add(LevelFilterGroup(project))
        group.add(ClearLogAction(channel))
        // The console's own "Clear All" would leave the entries that the level filter prints again.
        console.createConsoleActions().filterNot { it is ClearConsoleAction }.forEach { group.add(it) }
        (ActionManager.getInstance().getAction(TOOLBAR_GROUP) as? ActionGroup)?.let {
            group.add(Separator.getInstance())
            group.add(it)
        }
        val toolbar = ActionManager.getInstance().createActionToolbar(PLACE, group, false)
        toolbar.targetComponent = this
        setToolbar(toolbar.component)
        channel.attach(console)
    }

    override fun uiDataSnapshot(sink: DataSink) {
        val device = AutoJs6DeviceService.instanceIfCreated()?.connections?.firstOrNull { it.deviceId == channel.deviceId && it.isAttached }
        if (device != null) sink[AutoJs6DataKeys.DEVICE] = device
    }

    override fun dispose() {
        channel.detach(console)
    }

    /** Level filter of the project's log tabs (P3.5); starts at the setting "Default log level". */
    private class LevelFilterGroup(private val project: Project) : DefaultActionGroup(), DumbAware {
        init {
            templatePresentation.text = AutoJs6Bundle.message("log.filter.level")
            templatePresentation.icon = AllIcons.General.Filter
            isPopup = true
            DeviceLogLevel.FILTERS.forEach { add(LevelAction(it)) }
        }

        override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

        override fun update(e: AnActionEvent) {
            val level = AutoJs6LogService.getInstance(project).level
            e.presentation.text = AutoJs6Bundle.message("log.filter.level.current", levelText(level))
        }

        private inner class LevelAction(private val level: DeviceLogLevel) : ToggleAction(levelText(level)), DumbAware {
            init {
                // One level at a time: the popup closes after the choice (toggles keep popups open by default, T193).
                templatePresentation.keepPopupOnPerform = KeepPopupOnPerform.Never
            }

            override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT
            override fun isSelected(e: AnActionEvent): Boolean = AutoJs6LogService.getInstance(project).level == level
            override fun setSelected(e: AnActionEvent, state: Boolean) {
                if (state) AutoJs6LogService.getInstance(project).level = level
            }
        }
    }

    private class ClearLogAction(private val channel: DeviceLogChannel) :
        DumbAwareAction(AutoJs6Bundle.message("log.action.clear"), AutoJs6Bundle.message("log.action.clear.description"), AllIcons.Actions.GC) {
        override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT
        override fun actionPerformed(e: AnActionEvent) {
            channel.clear()
        }
    }

    companion object {
        /** Actions of other features shown in every device log toolbar (registered in autojs6-log.xml, empty there). */
        const val TOOLBAR_GROUP: String = "AutoJs6.LogToolbar"
        const val PLACE: String = "AutoJs6.Log"

        fun levelText(level: DeviceLogLevel): String = AutoJs6Bundle.message("log.level.${level.setting ?: "error"}")
    }
}
