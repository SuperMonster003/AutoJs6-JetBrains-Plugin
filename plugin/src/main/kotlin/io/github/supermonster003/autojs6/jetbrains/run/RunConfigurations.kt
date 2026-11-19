package io.github.supermonster003.autojs6.jetbrains.run

import com.intellij.execution.ExecutionException
import com.intellij.execution.Executor
import com.intellij.execution.RunManager
import com.intellij.execution.RunnerAndConfigurationSettings
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.ConfigurationType
import com.intellij.execution.configurations.ConfigurationTypeBase
import com.intellij.execution.configurations.ConfigurationTypeUtil
import com.intellij.execution.configurations.LocatableConfigurationBase
import com.intellij.execution.configurations.LocatableRunConfigurationOptions
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.execution.configurations.RunConfigurationWithSuppressedDefaultDebugAction
import com.intellij.execution.configurations.RunProfileState
import com.intellij.execution.configurations.RuntimeConfigurationError
import com.intellij.execution.configurations.RuntimeConfigurationWarning
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.BaseState
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Icons
import io.github.supermonster003.autojs6.jetbrains.project.AutoJs6Projects

/* Configuration types (P3.2, D7). */

class AutoJs6ScriptConfigurationType : ConfigurationTypeBase(
    ID, AutoJs6Bundle.message("run.configuration.script.name"), AutoJs6Bundle.message("run.configuration.script.description"), AutoJs6Icons.AutoJs6,
) {
    init {
        addFactory(AutoJs6RunConfigurationFactory(this, isProject = false))
    }

    val factory: ConfigurationFactory get() = configurationFactories[0]

    companion object {
        const val ID: String = "AutoJs6Script"

        @JvmStatic
        fun getInstance(): AutoJs6ScriptConfigurationType = ConfigurationTypeUtil.findConfigurationType(AutoJs6ScriptConfigurationType::class.java)
    }
}

class AutoJs6ProjectConfigurationType : ConfigurationTypeBase(
    ID, AutoJs6Bundle.message("run.configuration.project.name"), AutoJs6Bundle.message("run.configuration.project.description"), AutoJs6Icons.AutoJs6,
) {
    init {
        addFactory(AutoJs6RunConfigurationFactory(this, isProject = true))
    }

    val factory: ConfigurationFactory get() = configurationFactories[0]

    companion object {
        const val ID: String = "AutoJs6Project"

        @JvmStatic
        fun getInstance(): AutoJs6ProjectConfigurationType = ConfigurationTypeUtil.findConfigurationType(AutoJs6ProjectConfigurationType::class.java)
    }
}

class AutoJs6RunConfigurationFactory(type: ConfigurationType, val isProject: Boolean) : ConfigurationFactory(type) {

    override fun getId(): String = type.id

    override fun createTemplateConfiguration(project: Project): RunConfiguration =
        AutoJs6RunConfiguration(project, this, AutoJs6Bundle.message(if (isProject) "run.configuration.project.name" else "run.configuration.script.name"))

    override fun getOptionsClass(): Class<out BaseState> = AutoJs6RunOptions::class.java

    /** The Run tool window is not activated (T72): the AutoJs6 Log tab of the device is shown instead. */
    override fun configureDefaultSettings(settings: RunnerAndConfigurationSettings) {
        settings.isActivateToolWindowBeforeRun = false
        settings.isFocusToolWindowBeforeRun = false
    }

    override fun isEditableInDumbMode(): Boolean = true
}

/** Which devices a configuration runs on. */
enum class TargetMode(val id: String) {
    /** The devices of the target selector (D15). */
    FOLLOW("follow"),

    /** One device by id; when it is not connected the run is guided to connect it (P3.6). */
    DEVICE("device"),

    /** A dialog every time (skipped when one device is connected, T110). */
    ASK("ask");

    companion object {
        fun of(id: String?): TargetMode = entries.firstOrNull { it.id == id } ?: FOLLOW
    }
}

class AutoJs6RunOptions : LocatableRunConfigurationOptions() {
    /** File (AutoJs6 Script) or project directory (AutoJs6 Project), system-independent. */
    var path: String? by string()
    var targetMode: String? by string(TargetMode.FOLLOW.id)
    var deviceId: String? by string()

    /** Name of [deviceId] when it was chosen, shown while it is not connected. */
    var deviceName: String? by string()
}

/** What a run sends: a file (`run`) or a project directory (`run_project`); [id] is the `id` of `stop` and of `script` events (T10). */
sealed class RunRequest(val file: VirtualFile) {
    val id: String get() = ScriptSources.scriptId(file)
    abstract val name: String

    class Script(file: VirtualFile) : RunRequest(file) {
        override val name: String get() = file.name
    }

    class Project(dir: VirtualFile) : RunRequest(dir) {
        override val name: String get() = AutoJs6Projects.projectName(file)
    }
}

/** `AutoJs6 Script` and `AutoJs6 Project` (D7); the type is fixed by the factory. */
class AutoJs6RunConfiguration(project: Project, factory: ConfigurationFactory, name: String) :
    LocatableConfigurationBase<AutoJs6RunOptions>(project, factory, name), RunConfigurationWithSuppressedDefaultDebugAction {

    override fun getOptions(): AutoJs6RunOptions = super.getOptions() as AutoJs6RunOptions

    val isProject: Boolean get() = (factory as? AutoJs6RunConfigurationFactory)?.isProject == true

    var path: String?
        get() = options.path
        set(value) {
            options.path = value?.trim()?.takeIf { it.isNotEmpty() }?.let { FileUtil.toSystemIndependentName(it) }
        }

    var targetMode: TargetMode
        get() = TargetMode.of(options.targetMode)
        set(value) {
            options.targetMode = value.id
        }

    var deviceId: String?
        get() = options.deviceId
        set(value) {
            options.deviceId = value
        }

    var deviceName: String?
        get() = options.deviceName
        set(value) {
            options.deviceName = value
        }

    override fun suggestedName(): String? {
        val file = ScriptSources.find(path) ?: return path?.substringAfterLast('/')
        return if (isProject) AutoJs6Projects.projectName(file) else file.name
    }

    override fun getConfigurationEditor(): SettingsEditor<out RunConfiguration> = AutoJs6RunConfigurationEditor(project, isProject)

    override fun checkConfiguration() {
        val path = path ?: throw RuntimeConfigurationError(AutoJs6Bundle.message(if (isProject) "run.error.no.project" else "run.error.no.script"))
        val file = ScriptSources.find(path) ?: throw RuntimeConfigurationError(AutoJs6Bundle.message("run.error.not.found", path))
        if (isProject) {
            if (!file.isDirectory) throw RuntimeConfigurationError(AutoJs6Bundle.message("run.error.not.directory", path))
            if (AutoJs6Projects.configOf(file) == null) throw RuntimeConfigurationError(AutoJs6Bundle.message("run.error.no.project.json", path))
        } else if (file.isDirectory) {
            throw RuntimeConfigurationError(AutoJs6Bundle.message("run.error.directory", path))
        }
        if (targetMode == TargetMode.DEVICE) {
            val id = deviceId ?: throw RuntimeConfigurationError(AutoJs6Bundle.message("run.error.no.device"))
            if (AutoJs6RunService.getInstance(project).connections().none { it.deviceId == id }) {
                throw RuntimeConfigurationWarning(AutoJs6Bundle.message("run.warning.device.offline", deviceName ?: id))
            }
        }
    }

    /** The request of this configuration; throws when the file or project is missing. */
    fun request(): RunRequest {
        val path = path ?: throw ExecutionException(AutoJs6Bundle.message(if (isProject) "run.error.no.project" else "run.error.no.script"))
        val file = ScriptSources.find(path) ?: throw ExecutionException(AutoJs6Bundle.message("run.error.not.found", path))
        return if (isProject) {
            if (!file.isDirectory || AutoJs6Projects.configOf(file) == null) throw ExecutionException(AutoJs6Bundle.message("run.error.no.project.json", path))
            RunRequest.Project(file)
        } else {
            if (file.isDirectory) throw ExecutionException(AutoJs6Bundle.message("run.error.directory", path))
            RunRequest.Script(file)
        }
    }

    /**
     * The devices to run on, or `null` when the run does not happen: no device is connected or the chosen one is not
     * (both guided, P3.6), or the device dialog was cancelled.
     */
    fun resolveTargets(service: AutoJs6RunService = AutoJs6RunService.getInstance(project)): List<DeviceConnection>? {
        val connections = service.connections()
        if (connections.isEmpty()) {
            service.guideNoDevice(null)
            return null
        }
        return when (targetMode) {
            TargetMode.FOLLOW -> service.targets(connections)
            TargetMode.DEVICE -> connections.filter { it.deviceId == deviceId }.ifEmpty {
                service.guideDeviceMissing(deviceName ?: deviceId.orEmpty(), name, null)
                return null
            }
            TargetMode.ASK -> when {
                connections.size == 1 -> connections
                ApplicationManager.getApplication().isDispatchThread ->
                    service.picker.pick(project, connections, AutoJs6Bundle.message("run.picker.title.configuration", name), service.targets(connections))
                else -> service.targets(connections)
            }
        }?.takeIf { it.isNotEmpty() }
    }

    override fun getState(executor: Executor, environment: ExecutionEnvironment): RunProfileState? {
        val request = request()
        val targets = resolveTargets() ?: return null
        return AutoJs6RunState(this, environment, request, targets)
    }

    companion object {
        /** `true` when the project has AutoJs6 run configurations (one of the conditions of Q66). */
        fun anyIn(project: Project): Boolean {
            val manager = RunManager.getInstance(project)
            return manager.getConfigurationsList(AutoJs6ScriptConfigurationType.getInstance()).isNotEmpty() ||
                manager.getConfigurationsList(AutoJs6ProjectConfigurationType.getInstance()).isNotEmpty()
        }
    }
}
