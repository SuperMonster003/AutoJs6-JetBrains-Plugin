package io.github.supermonster003.autojs6.devprotocol.debug

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URI
import java.net.URISyntaxException

/**
 * The custom event `autojs6.nodeInspector` of 3-Probe Debugger (T115): after the response to the `launch` of a Node.js
 * script, the Node Inspector relay on the phone ([port], device side) waits for a CDP debugger; [entryUrl] is the URL
 * of the entry script as the Inspector reports it (`pathToFileURL`, or a bare name for a TypeScript text), [remoteRoot]
 * the folder the script runs in.
 */
data class NodeInspectorEvent(
    val port: Int,
    val targetId: String?,
    val name: String?,
    val entryUrl: String?,
    val remoteRoot: String?,
    val waitForFrontendTimeoutMs: Long?,
)

/** Where the local files of a Node.js launch are: [localRoot] on this computer is [remotePath] on the phone. */
data class NodeAttachRoots(val localRoot: String, val remotePath: String)

/**
 * Helpers of the Node.js attach (3-Probe P9.3), the same rules as the VSCode extension (T157): parsing the event, lining
 * the local entry up with the remote one, and the Chrome DevTools address for IDEs without a JavaScript debugger.
 */
object NodeAttach {
    const val EVENT: String = "autojs6.nodeInspector"

    /** The event of [message], or `null` when [message] is no `autojs6.nodeInspector` event. */
    fun event(message: JsonObject): NodeInspectorEvent? {
        if (!Dap.isEvent(message, EVENT)) return null
        val body = Dap.body(message) ?: JsonObject()
        val port = (body["port"] as? JsonPrimitive)?.takeIf { it.isNumber }?.asBigDecimal
            ?.takeIf { it.signum() > 0 && it.stripTrailingZeros().scale() <= 0 && it.toDouble() <= 65_535.0 }?.toInt() ?: 0
        val timeout = (body["waitForFrontendTimeoutMs"] as? JsonPrimitive)?.takeIf { it.isNumber }?.asLong
        return NodeInspectorEvent(
            port = port,
            targetId = Dap.string(body["targetId"])?.takeIf { it.isNotEmpty() },
            name = Dap.string(body["name"])?.takeIf { it.isNotEmpty() },
            entryUrl = Dap.string(body["entryUrl"])?.takeIf { it.isNotEmpty() },
            remoteRoot = Dap.string(body["remoteRoot"])?.takeIf { it.isNotEmpty() },
            waitForFrontendTimeoutMs = timeout,
        )
    }

    /** `file:///a/b%20c.js` -> `/a/b c.js`; other values come back unchanged (VSCode `fileUrlToPath`). */
    fun fileUrlToPath(value: String): String {
        if (!value.regionMatches(0, "file://", 0, FILE_PREFIX_LENGTH, ignoreCase = true)) return value
        return try {
            URI(value).path?.takeIf { it.isNotEmpty() } ?: value
        } catch (e: URISyntaxException) {
            value
        }
    }

    /**
     * The local and remote roots of a Node.js launch (VSCode `nodeAttachRoots`): the remote entry [entryPath] lies below
     * [remoteRoot]; the local entry [localEntry] is the same file on this computer, so the local root is the local entry
     * with the relative part cut off. Falls back to the two parent folders when the names do not line up.
     */
    fun roots(localEntry: String, entryPath: String, remoteRoot: String?): NodeAttachRoots {
        val localPosix = localEntry.replace('\\', '/')
        val backslash = localEntry.contains('\\') && !localEntry.contains('/')
        val relative = remoteRoot?.takeIf { it.isNotEmpty() }?.let { DebugConfigs.posixRelativeInside(it, entryPath) }
        if (!relative.isNullOrEmpty() && remoteRoot != null && localPosix.endsWith("/$relative")) {
            val localRoot = localPosix.substring(0, localPosix.length - relative.length - 1)
            return NodeAttachRoots(if (backslash) localRoot.replace('/', '\\') else localRoot, remoteRoot.trimEnd('/').ifEmpty { "/" })
        }
        return NodeAttachRoots(localParent(localEntry), posixParent(entryPath))
    }

    /**
     * The roots for the entry [entryUrl], or `null` when the entry runs under a bare name (the compiled entry of a
     * TypeScript text, T114): the IDE then finds the local file by its name and the inline source map.
     */
    fun mapping(localEntry: String, entryUrl: String, remoteRoot: String?): NodeAttachRoots? {
        val entryPath = fileUrlToPath(entryUrl)
        return if (entryPath.startsWith("/")) roots(localEntry, entryPath, remoteRoot) else null
    }

    /**
     * The remote URL of a mapping of the JavaScript debugger of JetBrains IDEs for the device folder [remotePath]:
     * `file://` and the decoded path, the form the debugger compares script URLs with (`file:///data/run-1`).
     */
    fun remoteUrl(remotePath: String): String = "file://" + (if (remotePath.startsWith("/")) remotePath else "/$remotePath")

    /**
     * The Chrome DevTools address of the Inspector at `127.0.0.1:[port]` for an IDE without a JavaScript debugger:
     * `devtoolsFrontendUrl` of `/json/list` (the relay passes it through, built from the address asked), else one made
     * from `webSocketDebuggerUrl`, else `null` (then the person adds `127.0.0.1:port` in `chrome://inspect`).
     */
    fun devtoolsUrl(port: Int, timeoutMillis: Int = DEVTOOLS_TIMEOUT_MILLIS): String? {
        val text = try {
            val connection = URI("http://127.0.0.1:$port/json/list").toURL().openConnection(Proxy.NO_PROXY) as HttpURLConnection
            connection.connectTimeout = timeoutMillis
            connection.readTimeout = timeoutMillis
            try {
                if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
                connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            } finally {
                connection.disconnect()
            }
        } catch (e: IOException) {
            return null
        }
        return devtoolsUrlOf(text)
    }

    /** The DevTools address in the `/json/list` answer [text] (see [devtoolsUrl]). */
    fun devtoolsUrlOf(text: String): String? {
        val targets = try {
            JsonParser.parseString(text) as? JsonArray
        } catch (e: RuntimeException) {
            null
        } ?: return null
        val target = targets.firstOrNull() as? JsonObject ?: return null
        Dap.string(target["devtoolsFrontendUrl"])?.takeIf { it.startsWith("devtools://") }?.let { return it }
        val ws = Dap.string(target["webSocketDebuggerUrl"])?.takeIf { it.startsWith("ws://") } ?: return null
        return "devtools://devtools/bundled/js_app.html?experiments=true&v8only=true&ws=" + ws.removePrefix("ws://")
    }

    private fun localParent(path: String): String {
        val index = maxOf(path.lastIndexOf('/'), path.lastIndexOf('\\'))
        return when {
            index < 0 -> "."
            index == 0 -> path.substring(0, 1)
            path[index - 1] == ':' -> path.substring(0, index + 1)
            else -> path.substring(0, index)
        }
    }

    private fun posixParent(path: String): String {
        val trimmed = path.trimEnd('/')
        val index = trimmed.lastIndexOf('/')
        return when {
            index < 0 -> "."
            index == 0 -> "/"
            else -> trimmed.substring(0, index)
        }
    }

    private const val FILE_PREFIX_LENGTH = 7
    const val DEVTOOLS_TIMEOUT_MILLIS: Int = 3_000

    /**
     * The Node.js default Inspector port: `chrome://inspect` looks at `localhost:9229` without configuration, so the relay
     * of an IDE without a JavaScript debugger prefers it (T315).
     */
    const val DEVTOOLS_DEFAULT_PORT: Int = 9229

    /**
     * The `launch` argument of 3-Probe Debugger 1.1.0 and later for how long a Node.js script waits for a debugger (Q235);
     * 1.0.x ignores it. [NodeInspectorEvent.waitForFrontendTimeoutMs] is the wait that applies.
     */
    const val WAIT_ARGUMENT: String = "waitForFrontendTimeoutMs"

    /**
     * The wait an IDE without a JavaScript debugger asks for (Q235): the person attaches Chrome DevTools by hand, and the
     * default of 30 s was too short to find the entry in `chrome://inspect`.
     */
    const val DEVTOOLS_WAIT_MILLIS: Long = 120_000L
}
