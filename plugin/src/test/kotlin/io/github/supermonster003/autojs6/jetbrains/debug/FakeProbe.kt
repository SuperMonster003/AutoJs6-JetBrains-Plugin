package io.github.supermonster003.autojs6.jetbrains.debug

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import io.github.supermonster003.autojs6.devprotocol.debug.Dap
import io.github.supermonster003.autojs6.devprotocol.debug.DapReader
import io.github.supermonster003.autojs6.devprotocol.debug.DapWire
import io.github.supermonster003.autojs6.devprotocol.debug.DebugPairing
import java.io.BufferedInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * A DAP server standing in for 3-Probe Debugger in the debug platform tests (3-Probe P9.2): it answers what LSP4IJ asks
 * during a session (initialize, launch / attach, breakpoints, threads, frames, scopes, variables, evaluate, continue,
 * pause, disconnect) and records the requests it got, as they arrived through the relay.
 *
 * A session stops at the first line of the first `setBreakpoints` after `configurationDone`, in the file of that
 * request; `continue` ends the script (`terminated`).
 */
class FakeProbe : AutoCloseable {

    private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    private val sockets = CopyOnWriteArrayList<Socket>()
    private val latest = AtomicReference<Connection?>()

    /** Requests in the order they arrived, from every connection. */
    val requests: MutableList<JsonObject> = CopyOnWriteArrayList()

    /** Events sent to the IDE side (names), for checks. */
    val events: MutableList<String> = CopyOnWriteArrayList()

    /** How long the `launch` response waits (the phone asking for pairing, Q160 A). */
    @Volatile
    var launchDelayMillis: Long = 0

    /** A key handed out in `autojs6.pairingKey` right before the `launch` response (Q122 B); `null` = none. */
    @Volatile
    var pairingKey: String? = null

    /**
     * `launch` fails with this error code (DAP `message`) and English text (`body.error.format`), after
     * [launchDelayMillis], and the connection closes, like a refused pairing (T310); `null` answers it.
     */
    @Volatile
    var launchError: Pair<String, String>? = null

    /** The error of `attach`; `null` answers it. */
    @Volatile
    var attachError: String? = "No running script matches"

    @Volatile
    var variables: List<Pair<String, String>> = listOf("a" to "20", "b" to "42")

    @Volatile
    var evaluations: Map<String, String> = mapOf("a + b" to "62")

    val port: Int get() = server.localPort

    init {
        thread(isDaemon = true, name = "fake 3-Probe Debugger") {
            while (true) {
                val socket = try {
                    server.accept()
                } catch (e: IOException) {
                    break
                }
                sockets += socket
                val connection = Connection(socket)
                latest.set(connection)
                thread(isDaemon = true, name = "fake 3-Probe Debugger session") { connection.serve() }
            }
        }
    }

    /** The requests named [command]. */
    fun requests(command: String): List<JsonObject> = requests.filter { Dap.isRequest(it, command) }

    /** Sends an event on the latest connection (for example `continued`, Q143 B). */
    fun event(name: String, body: JsonObject? = null) {
        latest.get()?.event(name, body) ?: throw IllegalStateException("no connection")
    }

    override fun close() {
        try {
            server.close()
        } catch (e: IOException) {
            // Ignored.
        }
        for (socket in sockets) {
            try {
                socket.close()
            } catch (e: IOException) {
                // Ignored.
            }
        }
    }

    inner class Connection(private val socket: Socket) {
        private var seq = 1L

        @Volatile
        private var stopLine: Int? = null

        @Volatile
        private var stopPath: String? = null

        @Volatile
        private var program: String? = null

        fun serve() {
            val reader = DapReader(BufferedInputStream(socket.getInputStream()))
            try {
                while (true) {
                    val message = reader.read() ?: break
                    if (!Dap.isRequest(message)) continue
                    requests += message
                    answer(message)
                }
            } catch (e: IOException) {
                // Closed.
            }
        }

        @Synchronized
        fun send(message: JsonObject) {
            if (socket.isClosed) return
            message.addProperty("seq", seq++)
            try {
                val out = socket.getOutputStream()
                out.write(DapWire.encode(message))
                out.flush()
            } catch (e: IOException) {
                // Closed.
            }
        }

        fun respond(request: JsonObject, body: JsonObject? = null, error: String? = null) = send(Dap.response(0, request, error, body))

        fun event(name: String, body: JsonObject? = null) {
            events += name
            send(Dap.event(0, name, body))
        }

        /** A failed response as 3-Probe Debugger sends it (dap-server.md: the code in `message`), then the end. */
        private fun refuse(request: JsonObject, code: String, text: String) {
            val response = Dap.response(0, request, code)
            Dap.body(response)?.getAsJsonObject("error")?.apply {
                addProperty("id", 1008)
                addProperty("format", text)
            }
            send(response)
            try {
                socket.close()
            } catch (e: IOException) {
                // Ignored.
            }
        }

        private fun answer(request: JsonObject) {
            val args = Dap.arguments(request) ?: JsonObject()
            when (Dap.command(request)) {
                "initialize" -> {
                    respond(
                        request,
                        obj(
                            "supportsConfigurationDoneRequest" to true,
                            "supportsConditionalBreakpoints" to true,
                            "supportsHitConditionalBreakpoints" to true,
                            "supportsLogPoints" to true,
                            "supportsEvaluateForHovers" to true,
                        ),
                    )
                    // Like 3-Probe Debugger (DapSession): `initialized` follows a successful `launch` / `attach`.
                }
                "launch" -> {
                    program = str(args["program"])
                    val delay = launchDelayMillis
                    val key = pairingKey
                    val error = launchError
                    thread(isDaemon = true) {
                        if (delay > 0) Thread.sleep(delay)
                        if (error != null) {
                            refuse(request, error.first, error.second)
                            return@thread
                        }
                        if (key != null) event(DebugPairing.KEY_EVENT, obj("action" to "store", "key" to key, "deviceName" to "Fake Phone"))
                        respond(request)
                        event("initialized")
                    }
                }
                "attach" -> attachError?.let { respond(request, error = it) } ?: run {
                    respond(request)
                    event("initialized")
                }
                "setBreakpoints" -> {
                    val lines = (args["breakpoints"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.get("line")?.asInt }.orEmpty()
                    if (lines.isNotEmpty() && stopLine == null) {
                        stopLine = lines.first()
                        stopPath = str((args["source"] as? JsonObject)?.get("path"))
                    }
                    respond(request, obj("breakpoints" to JsonArray().apply { lines.forEach { add(obj("verified" to true, "line" to it)) } }))
                }
                "setExceptionBreakpoints", "setFunctionBreakpoints" -> respond(request, obj("breakpoints" to JsonArray()))
                "configurationDone" -> {
                    respond(request)
                    if (stopLine != null) event("stopped", obj("reason" to "breakpoint", "threadId" to 1, "allThreadsStopped" to true))
                }
                "threads" -> respond(request, obj("threads" to JsonArray().apply { add(obj("id" to 1, "name" to "main")) }))
                "stackTrace" -> {
                    val path = stopPath ?: program
                    val source = obj("name" to (path?.substringAfterLast('/')?.substringAfterLast('\\') ?: "main.js"), "path" to path)
                    val frame = obj("id" to 1000, "name" to "<main>", "line" to (stopLine ?: 1), "column" to 1, "source" to source)
                    respond(request, obj("stackFrames" to JsonArray().apply { add(frame) }, "totalFrames" to 1))
                }
                "scopes" -> respond(request, obj("scopes" to JsonArray().apply { add(obj("name" to "Local", "variablesReference" to 2000, "expensive" to false)) }))
                "variables" -> respond(
                    request,
                    obj("variables" to JsonArray().apply { variables.forEach { (name, value) -> add(obj("name" to name, "value" to value, "variablesReference" to 0)) } }),
                )
                "evaluate" -> {
                    val result = evaluations[str(args["expression"])]
                    if (result == null) respond(request, error = "not defined") else respond(request, obj("result" to result, "variablesReference" to 0))
                }
                "continue" -> {
                    respond(request, obj("allThreadsContinued" to true))
                    event("terminated")
                }
                "pause" -> {
                    respond(request)
                    event("stopped", obj("reason" to "pause", "threadId" to 1, "allThreadsStopped" to true))
                }
                "disconnect", "terminate" -> {
                    respond(request)
                    try {
                        socket.close()
                    } catch (e: IOException) {
                        // Ignored.
                    }
                }
                else -> respond(request)
            }
        }
    }

    companion object {
        fun str(element: JsonElement?): String? = (element as? JsonPrimitive)?.takeIf { it.isString }?.asString

        fun obj(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject().apply {
            for ((key, value) in pairs) {
                add(
                    key,
                    when (value) {
                        null -> JsonNull.INSTANCE
                        is JsonElement -> value
                        is Boolean -> JsonPrimitive(value)
                        is Number -> JsonPrimitive(value)
                        else -> JsonPrimitive(value.toString())
                    },
                )
            }
        }
    }
}
