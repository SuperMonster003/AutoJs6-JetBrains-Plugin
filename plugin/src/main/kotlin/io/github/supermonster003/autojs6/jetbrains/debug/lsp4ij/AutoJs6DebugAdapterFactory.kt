package io.github.supermonster003.autojs6.jetbrains.debug.lsp4ij

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.execution.configurations.RunConfigurationOptions
import com.intellij.execution.executors.DefaultDebugExecutor
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.xdebugger.breakpoints.XBreakpointType
import com.redhat.devtools.lsp4ij.dap.breakpoints.DAPBreakpointType
import com.redhat.devtools.lsp4ij.dap.descriptors.DebugAdapterDescriptor
import com.redhat.devtools.lsp4ij.dap.descriptors.DebugAdapterDescriptorFactory
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.debug.AutoJs6DebugBridge
import io.github.supermonster003.autojs6.jetbrains.debug.AutoJs6DebugService
import io.github.supermonster003.autojs6.jetbrains.debug.Lsp4ijSupport

/**
 * The `autojs6` debug adapter server of LSP4IJ (3-Probe P9.2 item 1, `autojs6-lsp4ij.xml`).
 *
 * Sessions come from this plugin only (the Debug button, "Debug AutoJs6 Script", `AutoJs6 Debug` configurations), which
 * put the resolved [io.github.supermonster003.autojs6.jetbrains.debug.DebugSpec] into the environment; LSP4IJ's generic
 * "Debug Adapter Protocol" configuration with this server has none and is refused with a hint (T301 k), and LSP4IJ does
 * not create configurations for files by itself (T301 h).
 *
 * Breakpoints (T222, T301 a): in IDEs with the JavaScript Debugger the JavaScript line breakpoints are used, which
 * LSP4IJ forwards to 3-Probe Debugger (#1752), so the factory does not offer its own type there; elsewhere LSP4IJ's DAP
 * line breakpoint. Either way the descriptor decides which files' breakpoints are sent ([AutoJs6DebugService.isDebuggableFile]).
 */
class AutoJs6DebugAdapterFactory : DebugAdapterDescriptorFactory() {

    override fun createDebugAdapterDescriptor(options: RunConfigurationOptions, environment: ExecutionEnvironment): DebugAdapterDescriptor {
        val spec = environment.getUserData(AutoJs6DebugBridge.SPEC_KEY)
            ?: throw ExecutionException(AutoJs6Bundle.message("debug.config.lsp4ij.generic"))
        return AutoJs6DebugAdapterDescriptor(options, environment, serverDefinition, spec)
    }

    override fun isDebuggableFile(file: VirtualFile, project: Project): Boolean = AutoJs6DebugService.isDebuggableFile(project, file)

    override fun prepareConfiguration(configuration: RunConfiguration, file: VirtualFile, project: Project): Boolean = false

    override fun canRun(executorId: String): Boolean = executorId == DefaultDebugExecutor.EXECUTOR_ID

    override fun supportsBreakpointType(breakpointType: XBreakpointType<*, *>): Boolean =
        breakpointType.javaClass == DAPBreakpointType::class.java && !Lsp4ijSupport.hasJavaScriptDebugger()
}
