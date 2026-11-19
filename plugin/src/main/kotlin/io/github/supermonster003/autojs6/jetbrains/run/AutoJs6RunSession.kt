package io.github.supermonster003.autojs6.jetbrains.run

import com.intellij.execution.DefaultExecutionResult
import com.intellij.execution.ExecutionResult
import com.intellij.execution.Executor
import com.intellij.execution.configurations.RunProfile
import com.intellij.execution.configurations.RunProfileState
import com.intellij.execution.configurations.RunnerSettings
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.execution.runners.GenericProgramRunner
import com.intellij.execution.runners.ProgramRunner
import com.intellij.execution.runners.RunContentBuilder
import com.intellij.execution.ui.ExecutionConsole
import com.intellij.execution.ui.RunContentDescriptor
import com.intellij.openapi.application.ApplicationManager
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Icons
import io.github.supermonster003.autojs6.jetbrains.log.AutoJs6LogService
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.util.Locale
import javax.swing.JComponent
import javax.swing.JPanel

/** The state of an `AutoJs6 Script` / `AutoJs6 Project` run: a status view and a [AutoJs6RunProcessHandler]. */
class AutoJs6RunState(
    private val configuration: AutoJs6RunConfiguration,
    @Suppress("unused") private val environment: ExecutionEnvironment,
    val request: RunRequest,
    val targets: List<io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection>,
) : RunProfileState {

    override fun execute(executor: Executor, runner: ProgramRunner<*>): ExecutionResult {
        val service = AutoJs6RunService.getInstance(configuration.project)
        val handler = AutoJs6RunProcessHandler(request, targets, service)
        return DefaultExecutionResult(AutoJs6RunStatusView(configuration.project, handler), handler)
    }
}

/**
 * The Run tool window tab of a session (T72): no console, one row per target device with its status and "Open Log"
 * (the device's tab in `AutoJs6 Log`, where the script's output is).
 */
class AutoJs6RunStatusView(private val project: com.intellij.openapi.project.Project, private val handler: AutoJs6RunProcessHandler) : ExecutionConsole {

    private val rows = JPanel(GridBagLayout())
    private val root = JBScrollPane(JPanel(java.awt.BorderLayout()).apply {
        border = JBUI.Borders.empty(8, 12)
        add(rows, java.awt.BorderLayout.NORTH)
    })
    private val statusLabels = handler.targets.associateWith { JBLabel() }

    init {
        val c = GridBagConstraints().apply {
            anchor = GridBagConstraints.WEST
            insets = JBUI.insets(2, 0, 2, 16)
        }
        c.gridy = 0
        c.gridx = 0
        c.gridwidth = 3
        rows.add(JBLabel(AutoJs6Bundle.message("run.status.header", handler.name, handler.targets.size)).apply { font = UIUtil.getLabelFont().deriveFont(java.awt.Font.BOLD) }, c)
        c.gridwidth = 1
        handler.targets.forEachIndexed { index, target ->
            c.gridy = index + 1
            c.gridx = 0
            c.weightx = 0.0
            rows.add(JBLabel(target.connection.toString(), AutoJs6Icons.Device, JBLabel.LEFT), c)
            c.gridx = 1
            rows.add(statusLabels.getValue(target), c)
            c.gridx = 2
            c.weightx = 1.0
            rows.add(ActionLink(AutoJs6Bundle.message("run.status.open.log")) {
                AutoJs6LogService.getInstance(project).showDeviceLog(target.connection.deviceId, focus = true)
            }, c)
        }
        refresh()
        handler.addStatusListener { ApplicationManager.getApplication().invokeLater({ refresh() }, project.disposed) }
    }

    private fun refresh() {
        handler.targets.forEach { statusLabels.getValue(it).text = statusText(it) }
    }

    override fun getComponent(): JComponent = root

    override fun getPreferredFocusableComponent(): JComponent = root

    override fun dispose() = Unit

    companion object {
        /** Text of a device's status. */
        fun statusText(target: AutoJs6RunProcessHandler.Target): String = when (target.status) {
            AutoJs6RunProcessHandler.Status.SENDING -> AutoJs6Bundle.message("run.status.sending")
            AutoJs6RunProcessHandler.Status.STARTING -> AutoJs6Bundle.message("run.status.starting")
            AutoJs6RunProcessHandler.Status.RUNNING -> AutoJs6Bundle.message("run.status.running")
            AutoJs6RunProcessHandler.Status.STOPPING -> AutoJs6Bundle.message("run.status.stopping")
            AutoJs6RunProcessHandler.Status.SENT -> AutoJs6Bundle.message("run.status.sent")
            AutoJs6RunProcessHandler.Status.FINISHED -> target.durationMs?.let {
                AutoJs6Bundle.message("run.status.finished.in", String.format(Locale.ROOT, "%.1f", it / 1000.0))
            } ?: AutoJs6Bundle.message("run.status.finished")
            AutoJs6RunProcessHandler.Status.FAILED -> AutoJs6Bundle.message(
                if (target.started) "run.status.failed" else "run.status.not.started",
                target.detail?.lineSequence()?.firstOrNull()?.take(200).orEmpty(),
            ).trimEnd(' ', ':')
            AutoJs6RunProcessHandler.Status.STOPPED -> AutoJs6Bundle.message("run.status.stopped")
            AutoJs6RunProcessHandler.Status.NOT_SENT -> AutoJs6Bundle.message("run.status.not.sent")
            AutoJs6RunProcessHandler.Status.DISCONNECTED -> AutoJs6Bundle.message("run.status.disconnected")
        }
    }
}

/**
 * Runner of AutoJs6 configurations with the Run executor: shows the status view without activating the Run tool window
 * (T72); the device's `AutoJs6 Log` tab is shown by the session instead.
 */
class AutoJs6ProgramRunner : GenericProgramRunner<RunnerSettings>() {

    override fun getRunnerId(): String = RUNNER_ID

    override fun canRun(executorId: String, profile: RunProfile): Boolean =
        executorId == DefaultRunExecutor.EXECUTOR_ID && profile is AutoJs6RunConfiguration

    override fun doExecute(state: RunProfileState, environment: ExecutionEnvironment): RunContentDescriptor? {
        val result = state.execute(environment.executor, this) ?: return null
        return RunContentBuilder(result, environment).showRunContent(environment.contentToReuse).apply {
            isActivateToolWindowWhenAdded = false
            isAutoFocusContent = false
        }
    }

    companion object {
        const val RUNNER_ID: String = "AutoJs6Runner"
    }
}
