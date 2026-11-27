package io.github.supermonster003.autojs6.devprotocol.debug

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import java.math.BigDecimal

/**
 * What a script file runs on, by its name (VSCode extension `debugConfig.ts`, AutoJs6 `JavaScriptSource.isNodeJsFileName`):
 * Node.js for `.mjs`, `.cjs`, `.mts`, `.cts` and `.node.js`, TypeScript (compiled for Rhino) for `.ts` / `.tsx`, Rhino for
 * other `.js` files; Bun, QuickJS, declaration files and the other languages have no debugger.
 */
enum class ScriptKind {
    JAVASCRIPT, TYPESCRIPT, NODE, UNSUPPORTED;

    /** Rhino scripts (JavaScript and TypeScript), debugged through 3-Probe Debugger's DAP server (3-Probe P9.2). */
    val isRhino: Boolean get() = this == JAVASCRIPT || this == TYPESCRIPT

    /** Scripts a debug session launches: Rhino ones, and Node.js ones through the Node.js inspector (3-Probe P9.3). */
    val isDebuggable: Boolean get() = this != UNSUPPORTED
}

/** `transport` of appendix D (3-Probe D11). */
enum class DebugTransport(val wire: String) {
    AUTO("auto"), TCP("tcp"), TUNNEL("tunnel");

    companion object {
        fun of(wire: String?): DebugTransport? = entries.firstOrNull { it.wire == wire }
    }
}

object DebugConfigs {
    /** The `debugAdapterServer` id and the DAP `adapterID`. */
    const val DEBUG_TYPE: String = "autojs6"

    /** `initialize.clientID` of this plugin (3-Probe P9.2 item 1). */
    const val CLIENT_ID: String = "autojs6-jetbrains"

    /** Appendix D defaults, sent explicitly so that the device sees the same values as from the VSCode extension. */
    const val DEFAULT_STOP_ON_ENTRY: Boolean = false
    const val DEFAULT_WAIT_FOR_TARGET: Boolean = false
    const val DEFAULT_JUST_MY_CODE: Boolean = true
    const val DEFAULT_STOP_ALL_THREADS: Boolean = true
    const val DEFAULT_UI_THREAD_PAUSE_TIMEOUT_MS: Int = 60_000
    const val DEFAULT_DEBUG_CHILD_SCRIPTS: Boolean = true
    const val DEFAULT_CHILD_SESSIONS: Boolean = false

    fun scriptKindOf(fileName: String): ScriptKind {
        val name = fileName.replace('\\', '/').substringAfterLast('/').lowercase()
        return when {
            name.endsWith(".d.ts") || name.endsWith(".d.mts") || name.endsWith(".d.cts") -> ScriptKind.UNSUPPORTED
            Regex("\\.(bun|quickjs)\\.(js|ts|tsx)$").containsMatchIn(name) -> ScriptKind.UNSUPPORTED
            Regex("\\.(mjs|cjs|mts|cts)$").containsMatchIn(name) || name.endsWith(".node.js") -> ScriptKind.NODE
            Regex("\\.(ts|tsx)$").containsMatchIn(name) -> ScriptKind.TYPESCRIPT
            name.endsWith(".js") -> ScriptKind.JAVASCRIPT
            else -> ScriptKind.UNSUPPORTED
        }
    }

    /**
     * Whether [message] is the `launch` LSP4IJ sends for a child session of 3-Probe Debugger: LSP4IJ starts child clients
     * in the mode of their parent (LAUNCH), while 3-Probe Debugger's `startDebugging` configuration names a target to
     * attach to (`targetId`, no `program`); 3-Probe answers such a `launch` with `invalid_request` (P9.1, T221).
     */
    fun isChildLaunch(message: JsonObject): Boolean {
        if (!Dap.isRequest(message, "launch")) return false
        val args = Dap.arguments(message) ?: return false
        return !Dap.string(args["targetId"]).isNullOrEmpty() &&
            args["program"] == null && args["content"] == null && args["project"] == null
    }

    /**
     * [element] with whole numbers written as integers. LSP4IJ reads a `startDebugging` configuration into Java maps
     * (LSP4J, Gson), so the `launch` / `attach` of a child session carries `60000` as `60000.0`, and 3-Probe Debugger
     * refuses such a number where it reads an integer (`uiThreadPauseTimeoutMs`, `invalid_request`).
     */
    fun wholeNumbers(element: JsonElement): JsonElement = when {
        element is JsonObject -> JsonObject().also { out -> for ((key, value) in element.entrySet()) out.add(key, wholeNumbers(value)) }
        element is JsonArray -> JsonArray().also { out -> for (value in element) out.add(wholeNumbers(value)) }
        element is JsonPrimitive && element.isNumber -> {
            val number = element.asBigDecimal
            val whole = number.signum() == 0 || number.stripTrailingZeros().scale() <= 0
            if (whole && number >= LONG_MIN && number <= LONG_MAX) JsonPrimitive(number.toLong()) else element
        }
        else -> element
    }

    private val LONG_MIN = BigDecimal.valueOf(Long.MIN_VALUE)
    private val LONG_MAX = BigDecimal.valueOf(Long.MAX_VALUE)

    /** POSIX path of [child] relative to [root], or `null` when it is not inside (VSCode `posixRelativeInside`). */
    fun posixRelativeInside(root: String, child: String): String? {
        val r = root.trimEnd('/').ifEmpty { "/" }
        if (child == r) return ""
        val prefix = if (r == "/") "/" else "$r/"
        return if (child.startsWith(prefix)) child.substring(prefix.length) else null
    }

    /** Joins a device directory and a name the way AutoJs6 paths look (`/` separated, no doubled separators). */
    fun joinRemotePath(dir: String, name: String): String = if (dir.endsWith("/")) dir + name else "$dir/$name"
}
