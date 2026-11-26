package io.github.supermonster003.autojs6.jetbrains.debug

import com.google.gson.JsonParser
import com.intellij.execution.ExecutionException
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.debug.DebugConfigs
import io.github.supermonster003.autojs6.devprotocol.debug.ScriptKind
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6TargetDeviceService
import io.github.supermonster003.autojs6.jetbrains.project.AutoJs6Project
import io.github.supermonster003.autojs6.jetbrains.project.AutoJs6Projects
import io.github.supermonster003.autojs6.jetbrains.project.InvalidProjectException
import io.github.supermonster003.autojs6.jetbrains.remotefs.copies.RemoteFiles
import io.github.supermonster003.autojs6.jetbrains.run.AutoJs6RunContext
import io.github.supermonster003.autojs6.jetbrains.run.AutoJs6RunService
import io.github.supermonster003.autojs6.jetbrains.run.ScriptSources
import io.github.supermonster003.autojs6.jetbrains.run.TargetMode

/**
 * Starts debug sessions (3-Probe P9.2 item 1): the Debug button of `AutoJs6 Script` / `AutoJs6 Project`, the action
 * "Debug AutoJs6 Script" and `AutoJs6 Debug` configurations all come here. It checks LSP4IJ (T220), resolves what to
 * debug and on which one device (T301 i), and hands the session to the LSP4IJ side ([AutoJs6DebugBridge]).
 */
@Service(Service.Level.PROJECT)
class AutoJs6DebugService(private val project: Project) {

    /** Test seam: the choice of one device when several could be used (`null` = cancelled). */
    @Volatile
    var devicePicker: DebugDevicePicker = DebugDevicePicker.DIALOG

    private val runService: AutoJs6RunService get() = AutoJs6RunService.getInstance(project)

    /**
     * Checks LSP4IJ, resolves [settings] and starts the session (EDT). [contextDevice]: the device the action was invoked
     * on (device list), which wins over the configured target.
     */
    fun start(settings: DebugSettings, contextDevice: DeviceConnection? = null) {
        if (project.isDisposed) return
        val state = Lsp4ijSupport.state(project)
        if (state != Lsp4ijSupport.State.READY) {
            Lsp4ijSupport.notify(project, state) { ApplicationManager.getApplication().invokeLater({ start(settings, contextDevice) }, project.disposed) }
            return
        }
        val spec = try {
            resolve(settings, contextDevice)
        } catch (e: ExecutionException) {
            DebugMessages.error(project, e.message ?: e.javaClass.simpleName)
            return
        } ?: return
        Lsp4ijSupport.bridge(project)?.start(spec)
    }

    /**
     * What [settings] debugs and the device it runs on (EDT: may save documents and open the device dialog). `null` when
     * the session does not start and the user was already told (no device, guided) or cancelled the device dialog.
     * Throws [ExecutionException] with a message for the user when the configuration cannot be debugged.
     */
    fun resolve(settings: DebugSettings, contextDevice: DeviceConnection? = null): DebugSpec? {
        val source = source(settings)
        val device = device(settings, source, contextDevice) ?: return null
        return DebugSpec(settings, source, device)
    }

    /** What to debug (T156 file name rules: Rhino JavaScript and TypeScript only; Node.js is P9.3). */
    fun source(settings: DebugSettings): DebugSource {
        if (settings.request == DebugRequest.ATTACH) {
            val targetId = settings.targetId?.trim()?.takeIf { it.isNotEmpty() }
            val targetName = settings.targetName?.trim()?.takeIf { it.isNotEmpty() }
            if (targetId == null && targetName == null) throw ExecutionException(AutoJs6Bundle.message("debug.config.no.target"))
            return DebugSource.Attach(targetId, targetName)
        }
        val path = settings.path
        val file = when {
            path != null -> ScriptSources.find(path) ?: throw ExecutionException(AutoJs6Bundle.message("run.error.not.found", path))
            settings.isProject -> throw ExecutionException(AutoJs6Bundle.message("debug.config.no.path"))
            else -> currentScript() ?: throw ExecutionException(AutoJs6Bundle.message("debug.config.no.current.file"))
        }
        if (settings.isProject) {
            val autoJs6 = try {
                AutoJs6Projects.resolve(file)
            } catch (e: InvalidProjectException) {
                throw ExecutionException(e.message ?: e.javaClass.simpleName)
            }
            if (isNodeProject(autoJs6)) throw ExecutionException(AutoJs6Bundle.message("debug.node.unsupported", autoJs6.name))
            AutoJs6Projects.saveDocuments(autoJs6)
            return DebugSource.Project(autoJs6)
        }
        if (file.isDirectory) throw ExecutionException(AutoJs6Bundle.message("run.error.directory", file.presentableUrl))
        val kind = DebugConfigs.scriptKindOf(file.name)
        if (kind == ScriptKind.NODE) throw ExecutionException(AutoJs6Bundle.message("debug.node.unsupported", file.name))
        if (!kind.isRhino) throw ExecutionException(AutoJs6Bundle.message("debug.not.debuggable", file.name))
        saveDocument(file)
        RemoteFiles.copyOf(file, create = false)?.let { (_, copy) -> return DebugSource.DeviceFile(file, copy) }
        return DebugSource.Script(file)
    }

    /** The script of the selected editor ("the current file" of a configuration without a path, T301 o). */
    fun currentScript(): VirtualFile? = FileEditorManager.getInstance(project).selectedFiles.firstOrNull {
        ScriptSources.isScript(it) && DebugConfigs.scriptKindOf(it.name) != ScriptKind.UNSUPPORTED
    }

    /**
     * The one device of the session (T301 i): the device of a device file, the device of the context, the configured
     * device, the target selector's device, or a choice. Guides like a run when nothing fits (P3.6).
     */
    private fun device(settings: DebugSettings, source: DebugSource, contextDevice: DeviceConnection?): DeviceConnection? {
        val connections = runService.connections()
        if (source is DebugSource.DeviceFile) {
            return connections.firstOrNull { it.deviceId == source.copy.deviceId }
                ?: throw ExecutionException(AutoJs6Bundle.message("debug.device.copy.offline", source.copy.name, source.copy.deviceName))
        }
        contextDevice?.takeIf { it.isAttached }?.let { return it }
        if (connections.isEmpty()) {
            runService.guideNoDevice(null)
            return null
        }
        val title = AutoJs6Bundle.message("debug.picker.title", source.label)
        return when (settings.targetMode) {
            TargetMode.DEVICE -> connections.firstOrNull { it.deviceId == settings.deviceId } ?: run {
                runService.guideDeviceMissing(settings.deviceName ?: settings.deviceId.orEmpty(), settings.name, null)
                null
            }
            TargetMode.FOLLOW -> AutoJs6TargetDeviceService.getInstance(project).selectedConnection(connections)
                ?: connections.singleOrNull()
                ?: devicePicker.pick(project, connections, title, null)
            TargetMode.ASK -> connections.singleOrNull()
                ?: devicePicker.pick(project, connections, title, AutoJs6TargetDeviceService.getInstance(project).selectedConnection(connections))
        }
    }

    private fun saveDocument(file: VirtualFile) {
        val manager = FileDocumentManager.getInstance()
        val document = manager.getCachedDocument(file) ?: return
        if (manager.isDocumentUnsaved(document)) manager.saveDocument(document)
    }

    companion object {
        @JvmStatic
        fun getInstance(project: Project): AutoJs6DebugService = project.getService(AutoJs6DebugService::class.java)

        /**
         * Files whose breakpoints go to 3-Probe Debugger (T301 d): Rhino JavaScript and TypeScript by the T156 file name
         * rules (no Node.js, Bun, QuickJS or declaration files), that are device copies or scripts an AutoJs6 run applies
         * to (Q66: in an AutoJs6 project, or with a device connected, or with AutoJs6 configurations). Cheap: LSP4IJ asks
         * for every breakpoint and gutter line.
         */
        fun isDebuggableFile(project: Project, file: VirtualFile): Boolean {
            if (project.isDisposed || file.isDirectory || !DebugConfigs.scriptKindOf(file.name).isRhino) return false
            return RemoteFiles.copyOf(file, create = false) != null || AutoJs6RunContext.appliesTo(project, file)
        }

        /**
         * A Node.js project (`"type": "node"` in `project.json`, or a Node.js main file) is debugged through the Node.js
         * inspector, which is P9.3; until then it is refused with a message.
         */
        fun isNodeProject(project: AutoJs6Project): Boolean {
            val type = try {
                project.configFile?.let { JsonParser.parseString(VfsUtilCore.loadText(it)).asJsonObject.get("type") }
                    ?.takeIf { it.isJsonPrimitive }?.asString
            } catch (e: Exception) {
                null
            }
            return type == "node" || DebugConfigs.scriptKindOf(project.config.main) == ScriptKind.NODE
        }
    }
}
