package io.github.supermonster003.autojs6.jetbrains.debug.lsp4ij

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import com.intellij.xdebugger.impl.XDebugSessionImpl
import com.intellij.xml.util.XmlStringUtil
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import io.github.supermonster003.autojs6.jetbrains.debug.DebugSettings
import io.github.supermonster003.autojs6.jetbrains.debug.Lsp4ijSupport
import java.net.ProxySelector
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.WebSocket
import java.util.concurrent.CompletionStage
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The spike scenarios on a real device without the JavaScript debugger (3-Probe P9.2 item 3, E3, task
 * `testWithoutJavaScript`): LSP4IJ's DAP line breakpoints (T222) with variables and evaluate, a hit condition (LSP4IJ
 * 0.30.0), a false condition and a log point, and Pause Program and Resume (T312: the Community case of E4 2026-11-27
 * P9.2 item 12). A Node.js launch waits 120 s for Chrome DevTools, which the person attaches by hand (Q235): a CDP client
 * attaches 45 s after Debug, past the default of 30 s. With an AutoJs6 or a 3-Probe Debugger from before that, set
 * `AUTOJS6_E3_NODE_WAIT` to 30: the texts name 30 s then, and the client attaches at once. See [DebugRealDeviceE3Base] for
 * the device setup.
 *
 *     AUTOJS6_E3_SERIAL=<serial> AUTOJS6_E3_REPORT=<file> ./gradlew :plugin:testWithoutJavaScript --tests "*DebugRealDeviceE3WithoutJavaScriptTest*" --rerun --no-configuration-cache
 */
class DebugRealDeviceE3WithoutJavaScriptTest : DebugRealDeviceE3Base() {

    fun testDapBreakpointsOnRealDevice() = onDevice {
        check("no JavaScript debugger: DAP line breakpoints", !Lsp4ijSupport.hasJavaScriptDebugger())
        stage("DAP breakpoint and hit condition") { breakpoints() }
        stage("DAP condition false and log point") { logPoint() }
        stage("Pause and Resume without the JavaScript debugger") { pauseAndResume() }
        stage("Node.js through Chrome DevTools") { nodeThroughDevTools() }
    }

    /**
     * Q235, T317: the notification and the console say how to attach Chrome DevTools and name the wait 3-Probe Debugger
     * reported; the entry looks like the texts say; the script still waits after 45 s, stops at its first line when a CDP
     * client attaches, and runs to its end.
     */
    private fun nodeThroughDevTools() {
        val wait = System.getenv("AUTOJS6_E3_NODE_WAIT")?.trim()?.toIntOrNull() ?: 120
        val name = "e3-devtools.node.js"
        val file = script(name, NODE)
        val started = System.currentTimeMillis()
        val tracked = startDebug(DebugSettings(name = name, path = file.path), 90_000)
        waitUntil("the Chrome DevTools notification", 90_000) { notifications.any { it.content.contains("chrome://inspect") } }
        val notification = notifications.first { it.content.contains("chrome://inspect") }
        val port = notification.actions.firstNotNullOfOrNull { Regex("127\\.0\\.0\\.1:(\\d+)").find(it.templateText.orEmpty())?.groupValues?.get(1)?.toInt() }
        check("Node.js through DevTools: notification", port != null, "local port $port, ${System.currentTimeMillis() - started} ms after Debug")
        if (port == null) {
            stopAndAwait(tracked)
            return
        }
        val steps = listOf(
            AutoJs6Bundle.message("debug.node.devtools", port.toString()),
            AutoJs6Bundle.message("debug.node.devtools.entry", name),
            AutoJs6Bundle.message("debug.node.devtools.configure", "127.0.0.1:$port"),
            AutoJs6Bundle.message("debug.node.devtools.wait", wait),
        )
        val missing = steps.filter { XmlStringUtil.escapeString(it) !in notification.content }
        check("Node.js through DevTools: the notification names the entry, the port and $wait s", missing.isEmpty(), "${missing.size} sentence(s) missing")
        val console = consoleText(tracked.session)
        check("Node.js through DevTools: the same steps on the console", console.lines().containsAll(steps), "${steps.count { it !in console.lines() }} line(s) missing")
        val reported = console.lines().firstNotNullOfOrNull { WAIT.find(it)?.groupValues?.get(1) }
        check("Node.js through DevTools: the script waits $wait s (event)", reported == wait.toString(), "within $reported s")

        val http = httpClient()
        val target = http.send(HttpRequest.newBuilder(URI("http://127.0.0.1:$port/json/list")).build(), HttpResponse.BodyHandlers.ofString())
            .let { (JsonParser.parseString(it.body()) as JsonArray).single() as JsonObject }
        val title = string(target["title"]).orEmpty()
        val url = string(target["url"]).orEmpty()
        // The waiting script has no path yet: Node.js says "file://", and Chrome shows it as "file:///".
        check("Node.js through DevTools: the waiting entry is Node.js[<process ID>] and file:///", Regex("Node\\.js\\[\\d+]").matches(title) && url in setOf("file://", "file:///"),
            "title=${title.replace(Regex("\\d+"), "<pid>")} url=${if (url.length <= 8) url else url.take(8) + "..."}")

        if (wait > ATTACH_AFTER_SECONDS) {
            val left = started + ATTACH_AFTER_SECONDS * 1_000L - System.currentTimeMillis()
            if (left > 0) pause(left)
            val waiting = !tracked.session.isStopped && http.send(
                HttpRequest.newBuilder(URI("http://127.0.0.1:$port/json/list")).build(), HttpResponse.BodyHandlers.ofString(),
            ).statusCode() == 200
            check("Node.js through DevTools: still waiting ${(System.currentTimeMillis() - started) / 1000} s after Debug", waiting)
        }
        val cdp = Cdp()
        // Like Chrome, on a connection of its own: the relay takes a pooled one for a plain HTTP connection.
        val socket = httpClient().newWebSocketBuilder().buildAsync(URI(string(target["webSocketDebuggerUrl"])!!), cdp).get(20, TimeUnit.SECONDS)
        for (method in listOf("Runtime.enable", "Debugger.enable", "Runtime.runIfWaitingForDebugger")) cdp.call(socket, method)
        val paused = cdp.await("Debugger.paused", 30_000)
        val line = paused?.getAsJsonObject("params")?.getAsJsonArray("callFrames")?.firstOrNull()?.asJsonObject?.getAsJsonObject("location")?.get("lineNumber")?.asInt
        check("Node.js through DevTools: attached, stops at line 1", line == 0, "line ${line?.plus(1)}, ${(System.currentTimeMillis() - started) / 1000} s after Debug")
        val listed = cdp.messages.any { string(it["method"]) == "Debugger.scriptParsed" && string(it.getAsJsonObject("params")["url"]).orEmpty().endsWith("/$name") }
        check("Node.js through DevTools: Sources lists the script by its name", listed)
        cdp.call(socket, "Debugger.resume")
        val ended = awaitEnd(tracked, 60_000)
        check("Node.js through DevTools: the session ends with the script", ended && consoleText(tracked.session).contains("a CDP debugger attached"), "ended=$ended")
        if (!ended) stopAndAwait(tracked)
        socket.abort()
        check("ADB: Node Inspector relay forward removed after the session", forwards(NODE_RELAY_PORT) == 0, "${forwards(NODE_RELAY_PORT)} forward(s)")
    }

    /** HTTP/1.1: the Inspector takes the h2c upgrade of the default for a WebSocket request. */
    private fun httpClient(): HttpClient = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).proxy(ProxySelector.of(null)).build()

    /** A CDP front end: collects the messages of the Inspector. */
    private class Cdp : WebSocket.Listener {
        val messages: MutableList<JsonObject> = CopyOnWriteArrayList()
        private val text = StringBuilder()
        private val ids = AtomicInteger()

        override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
            text.append(data)
            if (last) {
                messages += JsonParser.parseString(text.toString()) as JsonObject
                text.setLength(0)
            }
            webSocket.request(1)
            return null
        }

        fun call(socket: WebSocket, method: String) {
            socket.sendText("""{"id":${ids.incrementAndGet()},"method":"$method"}""", true).get(20, TimeUnit.SECONDS)
        }

        /** The first message [method], or `null` after [timeoutMillis]. */
        fun await(method: String, timeoutMillis: Long): JsonObject? = try {
            waitUntil(method, timeoutMillis) { messages.any { string(it["method"]) == method } }
            messages.first { string(it["method"]) == method }
        } catch (e: AssertionError) {
            null
        }
    }

    /** T312: Pause Program is enabled while the script runs, pauses it, and Resume runs it to its end. */
    private fun pauseAndResume() {
        val file = script("e3-dap-busy.js", BUSY)
        val tracked = startDebug(DebugSettings(name = "e3-dap-busy.js", path = file.path), 90_000)
        pause(4_000)
        val running = !tracked.session.isSuspended && !tracked.session.isStopped
        check("Pause Program enabled while the script runs", running && (tracked.session as XDebugSessionImpl).isPauseActionSupported, "running=$running")
        tracked.session.pause()
        val paused = try {
            awaitSuspended(tracked, 20_000)
            true
        } catch (e: AssertionError) {
            false
        }
        check("Pause: suspended in the busy loop", paused, position(tracked.session))
        if (!paused) {
            stopAndAwait(tracked)
            return
        }
        tracked.session.resume()
        val resumed = try {
            waitUntil("the session to run again", 10_000) { !tracked.session.isSuspended }
            true
        } catch (e: AssertionError) {
            false
        }
        check("Resume after Pause: running again", resumed)
        val ended = awaitEnd(tracked, 60_000)
        check("Resume after Pause: the loop runs to its end", ended && consoleText(tracked.session).contains("e3:busy done"), "ended=$ended")
        if (!ended) stopAndAwait(tracked)
    }

    private fun breakpoints() {
        val file = script("e3-dap.js", SCRIPT)
        addBreakpoint(DAP_BREAKPOINT, file, LINE_B)
        hitCondition(addBreakpoint(DAP_BREAKPOINT, file, LINE_LOOP), "== 2")
        val tracked = startDebug(DebugSettings(name = "e3-dap.js", path = file.path), 90_000)
        awaitSuspended(tracked, 90_000)
        val session = tracked.session
        check("DAP breakpoint: stops at line ${LINE_B + 1}", session.currentStackFrame?.sourcePosition?.let { it.file == file && it.line == LINE_B } == true, position(session))
        val frame = session.currentStackFrame!!
        val variables = variables(frame)
        check("variables a = 20, b = 42", variables["a"] == "20" && variables["b"] == "42", "a=${variables["a"]} b=${variables["b"]}")
        val sum = evaluate(frame, "a + b")
        check("evaluate a + b = 62", sum == "62", sum)

        session.resume()
        val atLoop = awaitLine(tracked, LINE_LOOP)
        val i = if (atLoop) evaluate(session.currentStackFrame!!, "i") else null
        check("hit condition == 2: stops on the second hit, i = 1", i == "1", if (atLoop) "i=$i" else position(session))

        session.resume()
        check("session ends with the script", awaitEnd(tracked))
        check("ADB: forward removed after the session", dapForwards() == 0, "${dapForwards()} forward(s)")
    }

    private fun logPoint() {
        val file = script("e3-dap-log.js", SCRIPT)
        condition(addBreakpoint(DAP_BREAKPOINT, file, LINE_B), "a > 100")
        logPoint(addBreakpoint(DAP_BREAKPOINT, file, LINE_LOOP), "'e3:c=' + c")
        val tracked = startDebug(DebugSettings(name = "e3-dap-log.js", path = file.path), 90_000)
        val ended = awaitEnd(tracked, 90_000)
        check("DAP condition a > 100 and a log point: no stop, session ends", ended && tracked.paused.get() == 0, "ended=$ended, stops=${tracked.paused.get()}")
        val console = consoleText(tracked.session)
        check("DAP log point: e3:c=0 and e3:c=2 in the console", console.contains("e3:c=0") && console.contains("e3:c=2"),
            console.lines().filter { it.contains("e3:c=") }.joinToString(", ") { it.trim() }.ifEmpty { "no log point line" })
    }

    companion object {
        const val DAP_BREAKPOINT = "dap-breakpoint"

        /** When the CDP client attaches, past the default wait of 30 s. */
        const val ATTACH_AFTER_SECONDS = 45

        /** About 20 s of a busy loop. */
        val BUSY: String = "var end = Date.now() + 20000;\nvar n = 0;\nwhile (Date.now() < end) {\n  n++;\n}\nconsole.log('e3:busy done');\n"

        private fun string(element: JsonElement?): String? = (element as? JsonPrimitive)?.takeIf { it.isString }?.asString
    }
}
