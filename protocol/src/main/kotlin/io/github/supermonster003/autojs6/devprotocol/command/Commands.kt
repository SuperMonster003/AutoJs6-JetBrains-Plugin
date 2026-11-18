package io.github.supermonster003.autojs6.devprotocol.command

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.message.Message
import io.github.supermonster003.autojs6.devprotocol.message.MessageType

/** v1 script commands (protocol.md section 4). */
enum class ScriptCommand(val wire: String) {
    RUN("run"),
    STOP("stop"),

    /** Stop, then run again. AutoJs6 6.8.0+ handles it natively, so it is sent as is (T61). */
    RERUN("rerun"),
    STOP_ALL("stopAll"),

    /** Save to the working directory; with [ScriptPayload.path] AutoJs6 6.8.0+ keeps the directory structure. */
    SAVE("save"),
}

/**
 * Script sent with `run`, `rerun` and `save`. [id] identifies the script for `stop` (T10: the local absolute path, so
 * that the VSCode extension and this plugin can stop each other's runs); [name] is the file name; [path] is the
 * POSIX path relative to the project root (`save` keeps it, setting `autojs6.save.keepRelativePath`).
 */
data class ScriptPayload(val id: String, val name: String, val script: String, val path: String? = null)

/** Project commands sent as a BYTES frame (zip) plus a `bytes_command` frame, linked by the zip's MD5. */
enum class ProjectCommand(val wire: String) {
    RUN_PROJECT("run_project"),
    SAVE_PROJECT("save_project"),
}

object Commands {

    fun script(command: ScriptCommand, payload: ScriptPayload): Message = Message(MessageType.COMMAND, data = JsonObject().apply {
        addProperty("command", command.wire)
        addProperty("id", payload.id)
        addProperty("name", payload.name)
        addProperty("script", payload.script)
        payload.path?.let { addProperty("path", toPosixPath(it)) }
    })

    fun stop(id: String): Message = Message(MessageType.COMMAND, data = JsonObject().apply {
        addProperty("command", ScriptCommand.STOP.wire)
        addProperty("id", id)
    })

    fun stopAll(): Message = Message(MessageType.COMMAND, data = JsonObject().apply { addProperty("command", ScriptCommand.STOP_ALL.wire) })

    /**
     * The `bytes_command` that follows (or precedes) the zip. [projectId] is the local project directory (AutoJs6 names
     * its cache directory after its MD5), [name] the directory name used when saving, [override] means the zip is
     * the whole project (AutoJs6 clears its cache first), [deletedFiles] are POSIX paths removed since the last sync.
     */
    fun projectCommand(command: ProjectCommand, zipMd5: String, projectId: String, name: String, override: Boolean, deletedFiles: List<String>): Message =
        Message(MessageType.BYTES_COMMAND, md5 = zipMd5, data = JsonObject().apply {
            addProperty("id", projectId)
            addProperty("name", name)
            addProperty("command", command.wire)
            addProperty("override", override)
            add("deletedFiles", JsonArray().apply { deletedFiles.forEach { add(toPosixPath(it)) } })
        })

    fun toPosixPath(path: String): String = path.replace('\\', '/')
}

/* Convenience on a connection. Each returns `false` when the connection is already closed. */

fun DeviceConnection.run(payload: ScriptPayload): Boolean = send(Commands.script(ScriptCommand.RUN, payload))

fun DeviceConnection.rerun(payload: ScriptPayload): Boolean = send(Commands.script(ScriptCommand.RERUN, payload))

fun DeviceConnection.save(payload: ScriptPayload): Boolean = send(Commands.script(ScriptCommand.SAVE, payload))

fun DeviceConnection.stop(id: String): Boolean = send(Commands.stop(id))

fun DeviceConnection.stopAll(): Boolean = send(Commands.stopAll())

/** Sends the zip first, then its `bytes_command` (AutoJs6 accepts either order). */
fun DeviceConnection.sendProject(command: ProjectCommand, archive: io.github.supermonster003.autojs6.devprotocol.sync.ProjectArchive, projectId: String, name: String): Boolean {
    if (!sendBytes(archive.zip)) return false
    return send(Commands.projectCommand(command, archive.md5, projectId, name, archive.full, archive.deletedFiles))
}
