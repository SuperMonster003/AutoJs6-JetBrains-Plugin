package io.github.supermonster003.autojs6.jetbrains.extras.http

import io.github.supermonster003.autojs6.jetbrains.extras.ExtrasActionIds
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.nio.file.Paths

/**
 * The 16 commands of the HTTP bridge (P6.1, T17), in the order of the VSCode extension (`DEVICE_TRIGGERABLE_COMMANDS`).
 * Each one runs a registered action; [target] says what the `path` parameter names.
 */
enum class HttpCommand(val cmd: String, val actionId: String, val target: Target) {
    VIEW_DOCUMENT("viewDocument", ExtrasActionIds.VIEW_DOCUMENT, Target.NONE),
    CONNECT("connect", "AutoJs6.ConnectDevice", Target.NONE),
    DISCONNECT_ALL("disconnectAll", "AutoJs6.DisconnectAll", Target.NONE),
    RUN("run", "AutoJs6.RunScript", Target.FILE),
    RUN_ON_DEVICE("runOnDevice", "AutoJs6.RunScriptOnDevice", Target.FILE),
    STOP("stop", "AutoJs6.StopScript", Target.FILE),
    STOP_ALL("stopAll", "AutoJs6.StopAllScripts", Target.NONE),
    RERUN("rerun", "AutoJs6.RerunScript", Target.FILE),
    SAVE("save", "AutoJs6.SaveToDevice", Target.FILE),
    SAVE_TO_DEVICE("saveToDevice", "AutoJs6.SaveToSpecificDevice", Target.FILE),
    NEW_UNTITLED_FILE("newUntitledFile", ExtrasActionIds.NEW_SCRIPT_FILE, Target.NONE),
    NEW_PROJECT("newProject", ExtrasActionIds.NEW_PROJECT, Target.DIRECTORY),
    RUN_PROJECT("runProject", ExtrasActionIds.RUN_PROJECT, Target.PROJECT),
    SAVE_PROJECT("saveProject", ExtrasActionIds.SAVE_PROJECT, Target.PROJECT),
    SHOW_QR_CODE("showQrCode", "AutoJs6.ShowQrCode", Target.NONE),
    RERUN_PROJECT("rerunProject", ExtrasActionIds.RERUN_PROJECT, Target.PROJECT),
    ;

    /** What `path` names. Without `path` every command uses its usual context (the selected editor, the open project). */
    enum class Target {
        /** `path` is ignored. */
        NONE,

        /** A script file; it does not have to belong to an open project (T17). A missing file is an error. */
        FILE,

        /** A project directory or a file in it. A missing path is an error. */
        PROJECT,

        /** The directory of a new project: used when it exists, otherwise the action asks for one. */
        DIRECTORY,
    }

    companion object {
        private val BY_CMD: Map<String, HttpCommand> = entries.associateBy { it.cmd }

        /** Case-sensitive, like the extension. */
        fun of(cmd: String): HttpCommand? = BY_CMD[cmd]
    }
}

/** A request to `/exec`: `cmd` and the optional `path`, decoded like `URLSearchParams` (`+` is a space). */
data class HttpRequest(val cmd: String, val path: String?) {

    /** Response body, the same as the extension's: `command: <cmd>` and ` --> <path>` when a path is given. */
    fun responseText(): String = "command: $cmd" + (path?.let { " --> $it" } ?: "")

    /** The local path named by [path]: a `file://` URI or a plain path; `null` when there is none or it is invalid. */
    fun localPath(): Path? = path?.let { refinePath(it) }

    companion object {
        fun parse(rawQuery: String?): HttpRequest {
            val params = HashMap<String, String>()
            rawQuery.orEmpty().split('&').filter { it.isNotEmpty() }.forEach { pair ->
                val index = pair.indexOf('=')
                val name = decode(if (index < 0) pair else pair.substring(0, index))
                val value = if (index < 0) "" else decode(pair.substring(index + 1))
                params.putIfAbsent(name, value)
            }
            return HttpRequest(params["cmd"].orEmpty(), params["path"]?.takeIf { it.isNotEmpty() })
        }

        private fun decode(text: String): String = try {
            URLDecoder.decode(text, StandardCharsets.UTF_8)
        } catch (e: IllegalArgumentException) {
            text
        }

        /** The extension's `refinePath`: a URL with a scheme becomes its file path, anything else is a path as is. */
        fun refinePath(text: String): Path? {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return null
            return try {
                if (SCHEME.matches(trimmed)) {
                    val uri = URI(trimmed)
                    if (!uri.scheme.equals("file", ignoreCase = true)) null else Paths.get(uri)
                } else {
                    Paths.get(trimmed)
                }
            } catch (e: Exception) {
                when (e) {
                    is InvalidPathException, is IllegalArgumentException, is java.net.URISyntaxException, is java.nio.file.FileSystemNotFoundException -> null
                    else -> throw e
                }
            }
        }

        private val SCHEME = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://.*")
    }
}
