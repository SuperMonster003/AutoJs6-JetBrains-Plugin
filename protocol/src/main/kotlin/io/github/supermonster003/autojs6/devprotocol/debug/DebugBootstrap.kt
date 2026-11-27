package io.github.supermonster003.autojs6.devprotocol.debug

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import io.github.supermonster003.autojs6.devprotocol.DevProtocolException
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionType
import io.github.supermonster003.autojs6.devprotocol.connection.RequestChannel
import io.github.supermonster003.autojs6.devprotocol.message.Features
import io.github.supermonster003.autojs6.devprotocol.request.RequestMethod
import io.github.supermonster003.autojs6.devprotocol.unwrapProtocolError
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** The result of `debug.info` / `debug.start` (protocol.md 11.1). */
data class DebugInfo(
    val supported: Boolean,
    val autoStart: Boolean?,
    val available: Boolean,
    val reason: String?,
    val pluginVersion: String?,
    val pluginVersionCode: Long?,
    val state: String,
    val dapPort: Int?,
    val relayPort: Int?,
    val lastErrorCode: String?,
    val lastError: String?,
    val tunnel: Boolean?,
) {
    companion object {
        /** Reads a result; `null` when it is not an object. Missing fields read as "not supported" / "not available". */
        fun parse(element: JsonElement?): DebugInfo? {
            val obj = element as? JsonObject ?: return null
            fun bool(name: String): Boolean? = obj[name]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean
            fun number(name: String): Number? = obj[name]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asNumber
            fun port(name: String): Int? = number(name)?.toDouble()?.takeIf { it % 1.0 == 0.0 && it in 1.0..65535.0 }?.toInt()
            return DebugInfo(
                supported = bool("supported") ?: false,
                autoStart = bool("autoStart"),
                available = bool("available") ?: false,
                reason = Dap.string(obj["reason"]),
                pluginVersion = Dap.string(obj["pluginVersion"]),
                pluginVersionCode = number("pluginVersionCode")?.toLong(),
                state = Dap.string(obj["state"]) ?: "",
                dapPort = port("dapPort"),
                relayPort = port("relayPort"),
                lastErrorCode = Dap.string(obj["lastErrorCode"]),
                lastError = Dap.string(obj["lastError"]),
                tunnel = bool("tunnel"),
            )
        }
    }
}

/** What the person can do about a failure; the plugin turns each into a notification action. */
enum class GuidanceAction { RETRY, LEARN_MORE, AUTOJS6_RELEASES }

/**
 * Why a debug session cannot start (VSCode extension `debugChannel.ts`). The plugin words them (bundle texts);
 * [englishText] is the wording of the VSCode extension, for logs and tests.
 */
sealed class DebugProblem(val actions: List<GuidanceAction>) {
    /** `supported: false`: packaged apps and builds without remote debugging. */
    object NoRemoteDebugging : DebugProblem(listOf(GuidanceAction.LEARN_MORE))

    /** `available: false` with a `reason` (not_installed, plugin_disabled, ...). */
    class PluginUnavailable(val reason: String?, val pluginVersion: String?) :
        DebugProblem(if (reason == "incompatible") listOf(GuidanceAction.RETRY, GuidanceAction.AUTOJS6_RELEASES, GuidanceAction.LEARN_MORE) else listOf(GuidanceAction.RETRY, GuidanceAction.LEARN_MORE))

    /** AutoJs6 that cannot answer `debug.info` (no requests, or no feature `dap`). */
    class HostTooOld(val versionName: String) : DebugProblem(listOf(GuidanceAction.AUTOJS6_RELEASES, GuidanceAction.LEARN_MORE))

    /** `debug.start` failed or the service stayed stopped / failed / starting. */
    class StartFailed(val detail: String) : DebugProblem(listOf(GuidanceAction.RETRY, GuidanceAction.LEARN_MORE))

    /** No channel can work under the configured `transport` (T154). */
    class NoChannel(val kind: Kind) : DebugProblem(listOf(GuidanceAction.LEARN_MORE)) {
        enum class Kind { NO_TUNNEL, NO_DIRECT_ROUTE, NO_WAY }
    }

    /** Every planned channel failed; [failures] lists `<channel>: <error>` parts. */
    class Unreachable(val failures: List<String>) : DebugProblem(listOf(GuidanceAction.RETRY, GuidanceAction.LEARN_MORE))

    fun englishText(deviceName: String): String = when (this) {
        NoRemoteDebugging -> "AutoJs6 on $deviceName has no remote debugging (packaged apps never have it)"
        is PluginUnavailable -> when (reason) {
            "not_installed" -> "3-Probe Debugger is not installed on $deviceName. Install it from the plugin center of AutoJs6, then try again"
            "plugin_disabled" -> "3-Probe Debugger is turned off in the plugin center of AutoJs6 on $deviceName. Turn it on, then try again"
            "application_disabled" -> "The 3-Probe Debugger app is disabled in the Android settings of $deviceName. Enable it, then try again"
            "activation_required" -> "3-Probe Debugger on $deviceName has to be activated first. $FIRST_OPEN"
            "authorization_required" -> "3-Probe Debugger on $deviceName waits for authorization: allow it in the plugin center of AutoJs6, then try again"
            "incompatible" -> "3-Probe Debugger ${pluginVersion.orEmpty()} on $deviceName does not work with this AutoJs6 version. Update AutoJs6 and the plugin, then try again".replace(Regex(" {2,}"), " ")
            else -> "3-Probe Debugger is not available on $deviceName (${reason ?: "unavailable"})"
        }
        is HostTooOld -> "AutoJs6 ${versionName.ifEmpty { "?" }} on $deviceName cannot debug scripts remotely. Update AutoJs6 to a version with remote debugging, then try again"
        is StartFailed -> "The debug service of 3-Probe Debugger on $deviceName did not start: $detail"
        is NoChannel -> when (kind) {
            NoChannel.Kind.NO_TUNNEL -> "AutoJs6 on $deviceName offers no debug tunnel on this connection"
            NoChannel.Kind.NO_DIRECT_ROUTE -> "$deviceName has no direct route for debugging (connected through adb reverse?); use the tunnel or connect over ADB or the LAN"
            NoChannel.Kind.NO_WAY -> "AutoJs6 on $deviceName offers no way to reach its debugger on this connection"
        }
        is Unreachable -> "Cannot reach 3-Probe Debugger on $deviceName (${failures.joinToString("; ")}). $FIRST_OPEN"
    }

    companion object {
        /**
         * Added to [PluginUnavailable] `activation_required` and [Unreachable], the failures where the phone answers but
         * 3-Probe Debugger does not listen (3-Probe N1): a new install stays in the Android stopped state until it is
         * opened once; opening the plugin center of AutoJs6 ends that state, and the switch there has to be on anyway.
         */
        const val FIRST_OPEN: String = "A newly installed 3-Probe Debugger has to be opened once on the device first: " +
            "open the plugin center of AutoJs6 and turn 3-Probe Debugger on there, then try again"
    }
}

/** A [DebugProblem] on the way to the person. */
class DebugProblemException(val problem: DebugProblem, val deviceName: String) : DevProtocolException(problem.englishText(deviceName))

/** One way to reach the DAP server, tried in order (T154). */
sealed class DebugChannelPlan(val kind: String) {
    class Adb(val serial: String) : DebugChannelPlan("adb")
    class Lan(val host: String) : DebugChannelPlan("lan")
    object Tunnel : DebugChannelPlan("tunnel")
}

/** The running debug service of a device. */
data class DebugReady(val dapPort: Int, val relayPort: Int?)

/** Bootstrap of 3-Probe Debugger over the development connection (protocol.md 11.1; VSCode `debug.ts` / `debugChannel.ts`). */
object DebugBootstrap {
    const val INFO_TIMEOUT_MS: Long = 10_000
    const val START_TIMEOUT_MS: Long = 20_000
    const val STATE_POLL_TIMEOUT_MS: Long = 15_000
    const val STATE_POLL_INTERVAL_MS: Long = 500

    sealed class Verdict {
        class Ready(val ready: DebugReady) : Verdict()
        object Start : Verdict()
        object Wait : Verdict()
        class Unavailable(val problem: DebugProblem) : Verdict()
    }

    /**
     * Running with a port is ready; a stopped (or failed) service is started with `debug.start`; a starting or stopping
     * one is asked again; anything unavailable explains itself.
     */
    fun judge(info: DebugInfo?): Verdict {
        if (info == null || !info.supported) return Verdict.Unavailable(DebugProblem.NoRemoteDebugging)
        if (!info.available) return Verdict.Unavailable(DebugProblem.PluginUnavailable(info.reason, info.pluginVersion))
        val port = info.dapPort
        if (info.state == "running" && port != null && port > 0) return Verdict.Ready(DebugReady(port, info.relayPort?.takeIf { it > 0 }))
        if (info.state == "starting" || info.state == "stopping") return Verdict.Wait
        return Verdict.Start
    }

    /**
     * Asks AutoJs6 for 3-Probe Debugger (`debug.info`), starts its debug service when it is off (`debug.start`) and
     * returns the ports of the running service; throws [DebugProblemException] otherwise. Blocking; [cancelled] is
     * checked between requests ([CancellationException]).
     */
    fun ready(channel: RequestChannel, versionName: String, cancelled: () -> Boolean = { false }, log: (String) -> Unit = {}): DebugReady {
        val deviceName = channel.deviceName
        if (!channel.hasFeature(Features.REQUEST)) throw DebugProblemException(DebugProblem.HostTooOld(versionName), deviceName)
        var info = try {
            request(channel, RequestMethod.DEBUG_INFO, INFO_TIMEOUT_MS)
        } catch (e: Exception) {
            log("debug.info failed on $deviceName: ${e.message}")
            if (!channel.hasFeature(Features.DAP)) throw DebugProblemException(DebugProblem.HostTooOld(versionName), deviceName)
            throw e
        }
        val started = System.currentTimeMillis()
        var startRequested = false
        while (true) {
            if (cancelled()) throw CancellationException()
            when (val verdict = judge(info)) {
                is Verdict.Ready -> return verdict.ready
                is Verdict.Unavailable -> throw DebugProblemException(verdict.problem, deviceName)
                Verdict.Start -> {
                    if (startRequested) {
                        val detail = info?.lastError ?: info?.lastErrorCode ?: info?.state.orEmpty()
                        throw DebugProblemException(DebugProblem.StartFailed(detail), deviceName)
                    }
                    startRequested = true
                    log("starting the debug service on $deviceName (state ${info?.state})")
                    info = try {
                        request(channel, RequestMethod.DEBUG_START, START_TIMEOUT_MS)
                    } catch (e: Exception) {
                        throw DebugProblemException(DebugProblem.StartFailed(e.message ?: e.javaClass.simpleName), deviceName)
                    }
                }
                Verdict.Wait -> {
                    if (System.currentTimeMillis() - started > STATE_POLL_TIMEOUT_MS) {
                        throw DebugProblemException(DebugProblem.StartFailed(info?.state.orEmpty()), deviceName)
                    }
                    Thread.sleep(STATE_POLL_INTERVAL_MS)
                    info = request(channel, RequestMethod.DEBUG_INFO, INFO_TIMEOUT_MS)
                }
            }
        }
    }

    private fun request(channel: RequestChannel, method: String, timeoutMillis: Long): DebugInfo? {
        val future = channel.request(method, JsonObject(), timeoutMillis)
        val result = try {
            // The connection times the request out itself; the extra second only guards against a lost completion.
            future.get(timeoutMillis + 1_000, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            future.cancel(false)
            throw DevProtocolException("$method: no answer within $timeoutMillis ms")
        } catch (e: java.util.concurrent.ExecutionException) {
            throw unwrapProtocolError(e)
        }
        return DebugInfo.parse(result)
    }

    fun isLoopback(address: String): Boolean {
        val a = address.replace(Regex("^::ffff:", RegexOption.IGNORE_CASE), "")
        return a == "::1" || a.equals("localhost", ignoreCase = true) || a.startsWith("127.")
    }

    /**
     * The channels to try (T154): an ADB device gets `adb forward` to the DAP port; a device reached over the LAN is
     * connected directly at its address; everything else, and every failed direct attempt under `auto`, uses the tunnel
     * of the development connection when AutoJs6 announces `dap`. `tcp` never falls back, `tunnel` never tries TCP.
     */
    fun planChannels(
        transport: DebugTransport,
        type: ConnectionType,
        remoteAddress: String?,
        adbSerial: String?,
        hasDapFeature: Boolean,
        deviceName: String,
    ): List<DebugChannelPlan> {
        val direct = ArrayList<DebugChannelPlan>()
        if (!adbSerial.isNullOrEmpty()) {
            direct += DebugChannelPlan.Adb(adbSerial)
        } else if (type != ConnectionType.SERVER_ADB && !remoteAddress.isNullOrEmpty() && !isLoopback(remoteAddress)) {
            direct += DebugChannelPlan.Lan(remoteAddress)
        }
        val tunnel = if (hasDapFeature) listOf(DebugChannelPlan.Tunnel) else emptyList()
        val plans = when (transport) {
            DebugTransport.TUNNEL -> tunnel.ifEmpty { throw DebugProblemException(DebugProblem.NoChannel(DebugProblem.NoChannel.Kind.NO_TUNNEL), deviceName) }
            DebugTransport.TCP -> direct.ifEmpty { throw DebugProblemException(DebugProblem.NoChannel(DebugProblem.NoChannel.Kind.NO_DIRECT_ROUTE), deviceName) }
            DebugTransport.AUTO -> direct + tunnel
        }
        if (plans.isEmpty()) throw DebugProblemException(DebugProblem.NoChannel(DebugProblem.NoChannel.Kind.NO_WAY), deviceName)
        return plans
    }

    /** Over a tunnel there are no child sessions (one tunnel per development connection; T158). */
    fun childSessionsAllowed(plan: DebugChannelPlan?): Boolean = plan !is DebugChannelPlan.Tunnel
}
