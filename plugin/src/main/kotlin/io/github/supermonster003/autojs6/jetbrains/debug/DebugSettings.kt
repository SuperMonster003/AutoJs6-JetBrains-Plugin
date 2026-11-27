package io.github.supermonster003.autojs6.jetbrains.debug

import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.intellij.openapi.vfs.VirtualFile
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.debug.DebugConfigs
import io.github.supermonster003.autojs6.devprotocol.debug.DebugTransport
import io.github.supermonster003.autojs6.devprotocol.debug.ScriptKind
import io.github.supermonster003.autojs6.jetbrains.project.AutoJs6Project
import io.github.supermonster003.autojs6.jetbrains.remotefs.copies.RemoteCopy
import io.github.supermonster003.autojs6.jetbrains.run.TargetMode

/** `request` of appendix D. */
enum class DebugRequest(val wire: String) {
    LAUNCH("launch"), ATTACH("attach");

    companion object {
        fun of(wire: String?): DebugRequest = entries.firstOrNull { it.wire == wire } ?: LAUNCH
    }
}

/**
 * A debug session as configured (3-Probe P9.2 item 1, appendix D): from an `AutoJs6 Script` / `AutoJs6 Project` run
 * configuration started with Debug, from the "Debug AutoJs6 Script" action, or from an `AutoJs6 Debug` configuration.
 * [path] is system independent: a local script, a project directory, or the local copy of a device file.
 */
data class DebugSettings(
    val name: String,
    val request: DebugRequest = DebugRequest.LAUNCH,
    val path: String? = null,
    val isProject: Boolean = false,
    val targetMode: TargetMode = TargetMode.FOLLOW,
    val deviceId: String? = null,
    val deviceName: String? = null,
    val targetId: String? = null,
    val targetName: String? = null,
    val waitForTarget: Boolean = DebugConfigs.DEFAULT_WAIT_FOR_TARGET,
    val stopOnEntry: Boolean = DebugConfigs.DEFAULT_STOP_ON_ENTRY,
    val justMyCode: Boolean = DebugConfigs.DEFAULT_JUST_MY_CODE,
    val stopAllThreads: Boolean = DebugConfigs.DEFAULT_STOP_ALL_THREADS,
    val uiThreadPauseTimeoutMs: Int = DebugConfigs.DEFAULT_UI_THREAD_PAUSE_TIMEOUT_MS,
    val debugChildScripts: Boolean = DebugConfigs.DEFAULT_DEBUG_CHILD_SCRIPTS,
    val childSessions: Boolean = DebugConfigs.DEFAULT_CHILD_SESSIONS,
    val transport: DebugTransport = DebugTransport.AUTO,
    /** `null`: the default of appendix D (`true` for launch, `false` for attach). */
    val terminateOnDisconnect: Boolean? = null,
)

/** What a session debugs, resolved from [DebugSettings]. */
sealed class DebugSource {
    abstract val label: String

    /** A local script: its text goes to the device as `content`, its local path is `program` (T221). */
    class Script(val file: VirtualFile) : DebugSource() {
        override val label: String get() = file.name
    }

    /** A local project: saved to the device first, then launched with `localRoot` / `remoteRoot`. */
    class Project(val project: AutoJs6Project) : DebugSource() {
        override val label: String get() = project.name
    }

    /** The local copy of a device file (jetbrains P5.2): `program` is the device path, frames come back to the copy. */
    class DeviceFile(val file: VirtualFile, val copy: RemoteCopy) : DebugSource() {
        override val label: String get() = copy.name
    }

    /** An attach to a running script (appendix D `targetId` / `targetName`). */
    class Attach(val targetId: String?, val targetName: String?) : DebugSource() {
        override val label: String get() = targetName ?: targetId.orEmpty()
    }
}

/** A session ready to be started: the settings, what it debugs and the one device it runs on (T301 i). */
class DebugSpec(val settings: DebugSettings, val source: DebugSource, val device: DeviceConnection) {

    val request: DebugRequest get() = if (source is DebugSource.Attach) DebugRequest.ATTACH else DebugRequest.LAUNCH

    val terminateOnDisconnect: Boolean get() = settings.terminateOnDisconnect ?: (request == DebugRequest.LAUNCH)

    /**
     * A launch of a Node.js script or project (3-Probe P9.3): 3-Probe Debugger runs it under the Node.js inspector and
     * the JavaScript debugger of the IDE attaches ([NodeInspectorAttach]). Such a launch always stops at the first line
     * (T157, T303): the JavaScript debugger places the breakpoints in that pause and goes on unless [settings] asks for
     * `stopOnEntry`.
     */
    val nodeLaunch: Boolean by lazy {
        when (source) {
            is DebugSource.Script -> DebugConfigs.scriptKindOf(source.file.name) == ScriptKind.NODE
            is DebugSource.DeviceFile -> DebugConfigs.scriptKindOf(source.file.name) == ScriptKind.NODE
            is DebugSource.Project -> AutoJs6DebugService.isNodeProject(source.project)
            is DebugSource.Attach -> false
        }
    }

    /**
     * The appendix D arguments known before the session is prepared (LSP4IJ asks for them before the relay exists).
     * The relay completes the `launch` / `attach` with the source (T301 j).
     */
    fun baseArguments(childSessionsAllowed: Boolean = true): JsonObject = JsonObject().apply {
        addProperty("type", DebugConfigs.DEBUG_TYPE)
        addProperty("request", request.wire)
        addProperty("name", settings.name)
        if (request == DebugRequest.LAUNCH) {
            addProperty("stopOnEntry", settings.stopOnEntry || nodeLaunch)
        } else {
            val attach = source as DebugSource.Attach
            attach.targetId?.let { addProperty("targetId", it) }
            attach.targetName?.let { addProperty("targetName", it) }
            addProperty("waitForTarget", settings.waitForTarget)
        }
        addProperty("justMyCode", settings.justMyCode)
        addProperty("stopAllThreads", settings.stopAllThreads)
        addProperty("uiThreadPauseTimeoutMs", settings.uiThreadPauseTimeoutMs)
        addProperty("debugChildScripts", settings.debugChildScripts)
        addProperty("childSessions", settings.childSessions && childSessionsAllowed)
        addProperty("terminateOnDisconnect", terminateOnDisconnect)
    }

    companion object {
        /** [json] as a map of plain values (LSP4IJ's `getDapParameters`); whole numbers stay integers. */
        fun toMap(json: JsonObject): Map<String, Any> {
            val map = LinkedHashMap<String, Any>()
            for ((key, value) in json.entrySet()) {
                val primitive = value as? JsonPrimitive ?: continue
                map[key] = when {
                    primitive.isBoolean -> primitive.asBoolean
                    primitive.isNumber -> primitive.asNumber.let { n -> if (n.toDouble() % 1.0 == 0.0) n.toLong() else n.toDouble() }
                    else -> primitive.asString
                }
            }
            return map
        }
    }
}
