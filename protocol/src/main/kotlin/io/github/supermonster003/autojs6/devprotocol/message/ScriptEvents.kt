package io.github.supermonster003.autojs6.devprotocol.message

import com.google.gson.JsonNull
import com.google.gson.JsonObject

/** `event` of a `script` frame (protocol.md 12.2). */
enum class ScriptEventKind(val wire: String) {
    STARTED("started"),
    ENDED("ended");

    companion object {
        fun of(wire: String?): ScriptEventKind? = entries.firstOrNull { it.wire == wire }
    }
}

/** `reason` of an `ended` event (protocol.md 12.2). */
enum class ScriptEndReason(val wire: String) {
    /** The script ran to its end. */
    SUCCESS("success"),

    /** An uncaught error ended the script, or the execution failed before it began. */
    ERROR("error"),

    /** `stop`, `rerun`, `stopAll`, the stop button on the device, or `exit()` in the script. */
    STOPPED("stopped");

    companion object {
        fun of(wire: String?): ScriptEndReason? = entries.firstOrNull { it.wire.equals(wire, ignoreCase = true) }
    }
}

/**
 * A `script` frame (protocol.md section 12, AutoJs6 6.8.1+ with `script.lifecycle` declared by both sides): a script
 * started by a command of this connection began or ended.
 *
 * [id] is echoed from the command (`run` / `rerun` / `run_project` `data.id`, `script.run` `params.path`); clients
 * track executions by [executionId], which is `null` only for an `ended` event of a command that started nothing.
 * [reason], [error] and [durationMs] belong to `ended` events; [error] is a one-line summary (the full error is logged).
 */
data class ScriptEvent(
    val kind: ScriptEventKind,
    val id: String,
    val command: String,
    val executionId: Long?,
    val name: String? = null,
    /** Device clock, milliseconds. */
    val ts: Long? = null,
    val reason: ScriptEndReason? = null,
    val error: String? = null,
    val durationMs: Long? = null,
) {
    val isStarted: Boolean get() = kind == ScriptEventKind.STARTED
    val isEnded: Boolean get() = kind == ScriptEventKind.ENDED

    fun toJson(): JsonObject = JsonObject().apply {
        addProperty("event", kind.wire)
        addProperty("id", id)
        addProperty("command", command)
        if (executionId != null) addProperty("executionId", executionId) else add("executionId", JsonNull.INSTANCE)
        if (name != null) addProperty("name", name)
        if (ts != null) addProperty("ts", ts)
        if (reason != null) addProperty("reason", reason.wire)
        if (error != null) addProperty("error", error)
        if (durationMs != null) addProperty("durationMs", durationMs)
    }

    fun toMessage(): Message = Message(MessageType.SCRIPT, data = toJson())

    companion object {
        /** Commands that report events (protocol.md 12.1). */
        const val COMMAND_RUN: String = "run"
        const val COMMAND_RERUN: String = "rerun"
        const val COMMAND_RUN_PROJECT: String = "run_project"
        const val COMMAND_SCRIPT_RUN: String = "script.run"

        /**
         * Parses `data` of a `script` frame. Returns `null` for an unknown `event` or a missing `id` (the event could
         * not be matched to a command); other fields are lenient like [DeviceHello.parse]: an unknown `reason` is
         * `null`, a missing `command` is empty.
         */
        fun parse(data: JsonObject): ScriptEvent? {
            val kind = ScriptEventKind.of(data.stringOrNull("event")) ?: return null
            val id = data.stringOrNull("id") ?: return null
            return ScriptEvent(
                kind = kind,
                id = id,
                command = data.stringOrNull("command").orEmpty(),
                executionId = data.longOrNull("executionId"),
                name = data.stringOrNull("name")?.takeIf { it.isNotEmpty() },
                ts = data.longOrNull("ts"),
                reason = if (kind == ScriptEventKind.ENDED) ScriptEndReason.of(data.stringOrNull("reason")) else null,
                error = data.stringOrNull("error")?.takeIf { it.isNotBlank() },
                durationMs = data.longOrNull("durationMs"),
            )
        }
    }
}
