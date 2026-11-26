package io.github.supermonster003.autojs6.jetbrains.debug

import com.intellij.execution.configurations.RunProfile
import com.intellij.execution.configurations.RunnerSettings
import com.intellij.execution.executors.DefaultDebugExecutor
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.execution.runners.ProgramRunner
import com.intellij.openapi.application.ApplicationManager
import io.github.supermonster003.autojs6.jetbrains.run.AutoJs6RunConfiguration

/**
 * The Debug button of `AutoJs6 Script` / `AutoJs6 Project` (3-Probe P9.2 item 1, T301 b): the run configuration is
 * turned into [DebugSettings] and started by [AutoJs6DebugService], which checks LSP4IJ and runs an `AutoJs6 Debug`
 * session through it. Without LSP4IJ the button is still there and says how to get it (T220).
 */
class AutoJs6DebugRunner : ProgramRunner<RunnerSettings> {

    override fun getRunnerId(): String = RUNNER_ID

    override fun canRun(executorId: String, profile: RunProfile): Boolean =
        executorId == DefaultDebugExecutor.EXECUTOR_ID && profile is AutoJs6RunConfiguration

    override fun execute(environment: ExecutionEnvironment) {
        val configuration = environment.runProfile as? AutoJs6RunConfiguration ?: return
        val project = environment.project
        val settings = settingsOf(configuration)
        ApplicationManager.getApplication().invokeLater({ AutoJs6DebugService.getInstance(project).start(settings) }, project.disposed)
    }

    companion object {
        const val RUNNER_ID: String = "AutoJs6DebugRunner"

        /** The debug settings of a run configuration: its file or project and its devices, defaults for the rest. */
        fun settingsOf(configuration: AutoJs6RunConfiguration): DebugSettings = DebugSettings(
            name = configuration.name,
            path = configuration.path,
            isProject = configuration.isProject,
            targetMode = configuration.targetMode,
            deviceId = configuration.deviceId,
            deviceName = configuration.deviceName,
        )
    }
}
