package io.github.supermonster003.autojs6.jetbrains.debug.lsp4ij

import com.intellij.execution.ExecutionException
import com.intellij.execution.RunManager
import com.intellij.execution.RunnerAndConfigurationSettings
import com.intellij.execution.executors.DefaultDebugExecutor
import com.intellij.execution.runners.ExecutionEnvironmentBuilder
import com.intellij.openapi.project.Project
import io.github.supermonster003.autojs6.jetbrains.debug.AutoJs6DebugBridge
import io.github.supermonster003.autojs6.jetbrains.debug.DebugMessages
import io.github.supermonster003.autojs6.jetbrains.debug.DebugSettings
import io.github.supermonster003.autojs6.jetbrains.debug.DebugSource
import io.github.supermonster003.autojs6.jetbrains.debug.DebugSpec
import io.github.supermonster003.autojs6.jetbrains.run.TargetMode

/**
 * The LSP4IJ side of [io.github.supermonster003.autojs6.jetbrains.debug.AutoJs6DebugService] (`autojs6-lsp4ij.xml`):
 * runs a resolved session with the Debug executor through a temporary `AutoJs6 Debug` configuration (not added to the
 * run configurations), which LSP4IJ's DAP runner starts. The copy names what was resolved (the file, the project, the
 * device), so Rerun debugs the same thing again (T301 p).
 */
class AutoJs6DebugBridgeImpl(private val project: Project) : AutoJs6DebugBridge {

    override fun start(spec: DebugSpec) {
        if (project.isDisposed) return
        val settings = configurationOf(spec)
        try {
            val environment = ExecutionEnvironmentBuilder.create(DefaultDebugExecutor.getDebugExecutorInstance(), settings).build()
            environment.runner.execute(environment)
        } catch (e: ExecutionException) {
            DebugMessages.error(project, e.message ?: e.javaClass.simpleName)
        }
    }

    /** The temporary configuration of [spec], with [spec] attached for its first start. */
    fun configurationOf(spec: DebugSpec): RunnerAndConfigurationSettings {
        val settings = RunManager.getInstance(project).createConfiguration(spec.settings.name, AutoJs6DebugConfigurationType.getInstance().factory)
        val configuration = settings.configuration as AutoJs6DebugConfiguration
        configuration.apply(resolved(spec))
        configuration.prepare(spec)
        return settings
    }

    companion object {
        /** The settings of [spec] with its source and device written in, instead of "the current file" or a choice. */
        fun resolved(spec: DebugSpec): DebugSettings {
            val base = spec.settings.copy(targetMode = TargetMode.DEVICE, deviceId = spec.device.deviceId, deviceName = spec.device.deviceName)
            return when (val source = spec.source) {
                is DebugSource.Script -> base.copy(path = source.file.path, isProject = false)
                is DebugSource.DeviceFile -> base.copy(path = source.file.path, isProject = false)
                is DebugSource.Project -> base.copy(path = source.project.dir.path, isProject = true)
                is DebugSource.Attach -> base
            }
        }
    }
}
