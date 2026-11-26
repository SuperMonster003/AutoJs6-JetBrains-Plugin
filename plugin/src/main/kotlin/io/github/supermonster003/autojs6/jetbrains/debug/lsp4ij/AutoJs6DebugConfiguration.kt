package io.github.supermonster003.autojs6.jetbrains.debug.lsp4ij

import com.intellij.execution.Executor
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.ConfigurationTypeBase
import com.intellij.execution.configurations.ConfigurationTypeUtil
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.execution.configurations.RunProfileState
import com.intellij.execution.configurations.RuntimeConfigurationError
import com.intellij.execution.executors.DefaultDebugExecutor
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.BaseState
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.io.FileUtil
import com.redhat.devtools.lsp4ij.dap.DebugAdapterManager
import com.redhat.devtools.lsp4ij.dap.configurations.DAPRunConfigurationBase
import com.redhat.devtools.lsp4ij.dap.configurations.DAPRunConfigurationOptionsBase
import com.redhat.devtools.lsp4ij.dap.definitions.DebugAdapterServerDefinition
import io.github.supermonster003.autojs6.devprotocol.debug.DebugConfigs
import io.github.supermonster003.autojs6.devprotocol.debug.DebugTransport
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Icons
import io.github.supermonster003.autojs6.jetbrains.debug.AutoJs6DebugBridge
import io.github.supermonster003.autojs6.jetbrains.debug.AutoJs6DebugService
import io.github.supermonster003.autojs6.jetbrains.debug.DebugRequest
import io.github.supermonster003.autojs6.jetbrains.debug.DebugSettings
import io.github.supermonster003.autojs6.jetbrains.debug.DebugSpec
import io.github.supermonster003.autojs6.jetbrains.debug.Lsp4ijSupport
import io.github.supermonster003.autojs6.jetbrains.run.TargetMode
import java.util.concurrent.atomic.AtomicReference

/** `AutoJs6 Debug` (3-Probe P9.2 item 1): registered by `autojs6-lsp4ij.xml`, so it exists only with LSP4IJ. */
class AutoJs6DebugConfigurationType : ConfigurationTypeBase(
    ID, AutoJs6Bundle.message("debug.config.type.name"), AutoJs6Bundle.message("debug.config.type.description"), AutoJs6Icons.AutoJs6,
) {
    init {
        addFactory(AutoJs6DebugConfigurationFactory(this))
    }

    val factory: ConfigurationFactory get() = configurationFactories[0]

    companion object {
        const val ID: String = "AutoJs6Debug"

        @JvmStatic
        fun getInstance(): AutoJs6DebugConfigurationType = ConfigurationTypeUtil.findConfigurationType(AutoJs6DebugConfigurationType::class.java)
    }
}

class AutoJs6DebugConfigurationFactory(type: AutoJs6DebugConfigurationType) : ConfigurationFactory(type) {

    override fun getId(): String = AutoJs6DebugConfigurationType.ID

    override fun createTemplateConfiguration(project: Project): RunConfiguration =
        AutoJs6DebugConfiguration(project, this, AutoJs6Bundle.message("debug.config.type.name"))

    override fun getOptionsClass(): Class<out BaseState> = AutoJs6DebugOptions::class.java

    override fun isEditableInDumbMode(): Boolean = true
}

/** The appendix D parameters of an `AutoJs6 Debug` configuration and its target device (as `AutoJs6 Script`). */
class AutoJs6DebugOptions : DAPRunConfigurationOptionsBase() {
    var request: String? by string(DebugRequest.LAUNCH.wire)

    /** Script, project directory or local copy of a device file, system independent; empty: the current file (launch). */
    var path: String? by string()
    var isProject: Boolean by property(false)
    var targetMode: String? by string(TargetMode.FOLLOW.id)
    var deviceId: String? by string()
    var deviceName: String? by string()
    var targetId: String? by string()
    var targetName: String? by string()
    var waitForTarget: Boolean by property(DebugConfigs.DEFAULT_WAIT_FOR_TARGET)
    var stopOnEntry: Boolean by property(DebugConfigs.DEFAULT_STOP_ON_ENTRY)
    var justMyCode: Boolean by property(DebugConfigs.DEFAULT_JUST_MY_CODE)
    var stopAllThreads: Boolean by property(DebugConfigs.DEFAULT_STOP_ALL_THREADS)
    var uiThreadPauseTimeoutMs: Int by property(DebugConfigs.DEFAULT_UI_THREAD_PAUSE_TIMEOUT_MS)
    var debugChildScripts: Boolean by property(DebugConfigs.DEFAULT_DEBUG_CHILD_SCRIPTS)
    var childSessions: Boolean by property(DebugConfigs.DEFAULT_CHILD_SESSIONS)
    var transport: String? by string(DebugTransport.AUTO.wire)

    /** `true` / `false`, or empty for the appendix D default. */
    var terminateOnDisconnect: String? by string()
}

/**
 * An `AutoJs6 Debug` configuration: LSP4IJ's DAP configuration with the `autojs6` server (T301 b).
 *
 * Every session is resolved first by [AutoJs6DebugService] (LSP4IJ state, what to debug, the one device, saved
 * documents), which then runs a temporary copy of the settings with the resolved session attached ([prepare]). A start
 * without one, a configuration of the user or Rerun, goes to the service again, so the device and the files are
 * resolved anew (T301 p).
 */
class AutoJs6DebugConfiguration(project: Project, factory: ConfigurationFactory, name: String) :
    DAPRunConfigurationBase<AutoJs6DebugOptions>(project, factory, name) {

    private val pendingSpec = AtomicReference<DebugSpec?>()

    public override fun getOptions(): AutoJs6DebugOptions = super.getOptions() as AutoJs6DebugOptions

    /** The settings of this configuration, named like it. */
    fun settings(): DebugSettings {
        val options = options
        return DebugSettings(
            name = name,
            request = DebugRequest.of(options.request),
            path = options.path?.trim()?.takeIf { it.isNotEmpty() },
            isProject = options.isProject,
            targetMode = TargetMode.of(options.targetMode),
            deviceId = options.deviceId,
            deviceName = options.deviceName,
            targetId = options.targetId?.trim()?.takeIf { it.isNotEmpty() },
            targetName = options.targetName?.trim()?.takeIf { it.isNotEmpty() },
            waitForTarget = options.waitForTarget,
            stopOnEntry = options.stopOnEntry,
            justMyCode = options.justMyCode,
            stopAllThreads = options.stopAllThreads,
            uiThreadPauseTimeoutMs = options.uiThreadPauseTimeoutMs.coerceAtLeast(0),
            debugChildScripts = options.debugChildScripts,
            childSessions = options.childSessions,
            transport = DebugTransport.of(options.transport) ?: DebugTransport.AUTO,
            terminateOnDisconnect = options.terminateOnDisconnect?.toBooleanStrictOrNull(),
        )
    }

    fun apply(settings: DebugSettings) {
        val options = options
        options.request = settings.request.wire
        options.path = settings.path?.let { FileUtil.toSystemIndependentName(it) }
        options.isProject = settings.isProject
        options.targetMode = settings.targetMode.id
        options.deviceId = settings.deviceId
        options.deviceName = settings.deviceName
        options.targetId = settings.targetId
        options.targetName = settings.targetName
        options.waitForTarget = settings.waitForTarget
        options.stopOnEntry = settings.stopOnEntry
        options.justMyCode = settings.justMyCode
        options.stopAllThreads = settings.stopAllThreads
        options.uiThreadPauseTimeoutMs = settings.uiThreadPauseTimeoutMs
        options.debugChildScripts = settings.debugChildScripts
        options.childSessions = settings.childSessions
        options.transport = settings.transport.wire
        options.terminateOnDisconnect = settings.terminateOnDisconnect?.toString()
    }

    /** The resolved session the next [getState] starts (once). */
    fun prepare(spec: DebugSpec) {
        pendingSpec.set(spec)
    }

    override fun getState(executor: Executor, environment: ExecutionEnvironment): RunProfileState? {
        val spec = pendingSpec.getAndSet(null)
        if (spec == null) {
            val settings = settings()
            ApplicationManager.getApplication().invokeLater({ AutoJs6DebugService.getInstance(project).start(settings) }, project.disposed)
            return null
        }
        environment.putUserData(AutoJs6DebugBridge.SPEC_KEY, spec)
        return super.getState(executor, environment)
    }

    override fun getDebugAdapterServer(): DebugAdapterServerDefinition? =
        DebugAdapterManager.getInstance().getDebugAdapterServerById(DebugConfigs.DEBUG_TYPE)

    override fun canRun(executorId: String): Boolean = executorId == DefaultDebugExecutor.EXECUTOR_ID

    override fun getConfigurationEditor(): SettingsEditor<out RunConfiguration> = AutoJs6DebugConfigurationEditor(project)

    override fun checkConfiguration() {
        Lsp4ijSupport.check(project)
        val options = options
        if (DebugRequest.of(options.request) == DebugRequest.ATTACH) {
            if (options.targetId.isNullOrBlank() && options.targetName.isNullOrBlank()) {
                throw RuntimeConfigurationError(AutoJs6Bundle.message("debug.config.no.target"))
            }
        } else if (options.isProject && options.path.isNullOrBlank()) {
            throw RuntimeConfigurationError(AutoJs6Bundle.message("debug.config.no.path"))
        }
        if (TargetMode.of(options.targetMode) == TargetMode.DEVICE && options.deviceId.isNullOrBlank()) {
            throw RuntimeConfigurationError(AutoJs6Bundle.message("run.error.no.device"))
        }
    }
}
