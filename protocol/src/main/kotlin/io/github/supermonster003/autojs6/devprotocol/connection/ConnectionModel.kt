package io.github.supermonster003.autojs6.devprotocol.connection

import io.github.supermonster003.autojs6.devprotocol.ProtocolDefaults
import io.github.supermonster003.autojs6.devprotocol.message.ByeReason
import io.github.supermonster003.autojs6.devprotocol.message.ClientHello
import io.github.supermonster003.autojs6.devprotocol.message.DeviceHello
import io.github.supermonster003.autojs6.devprotocol.message.Features
import java.net.InetAddress
import java.util.concurrent.CompletableFuture

/**
 * Tunables of a connection, read again for every new timer so that setting changes apply without a restart.
 * Defaults and meaning match the VSCode extension's `autojs6.connection.*` settings (roadmap appendix D).
 */
data class ConnectionOptions(
    val connectTimeoutMillis: Long = 8_000,
    /** Time to wait for the device's hello. */
    val handshakeTimeoutMillis: Long = 6_000,
    /** Idle time before a ping is sent; 0 disables the heartbeat. */
    val heartbeatIntervalMillis: Long = 15_000,
    /** Time to wait for any inbound data after a ping; behind a large frame, counted from when the device last took bytes of it. */
    val heartbeatTimeoutMillis: Long = 10_000,
    /** Reconnect after an unexpected disconnect of a connection this side opened. */
    val autoReconnect: Boolean = true,
    /** Attempts per reconnect session; 0 = only limited by [reconnectTimeoutMillis]. */
    val maxReconnectAttempts: Int = 0,
    /** Total duration of a reconnect session; 0 = unlimited. */
    val reconnectTimeoutMillis: Long = 300_000,
    /** Upper bound of the exponential backoff (1 s, 2 s, 4 s, ...). */
    val reconnectMaxDelayMillis: Long = 10_000,
    /** Timeout of ordinary requests. */
    val requestTimeoutMillis: Long = 30_000,
    /** Timeout of `fs.read` and `fs.write` (one piece of a chunked transfer each). */
    val fileRequestTimeoutMillis: Long = 120_000,
    /** An unanswered pairing question counts as "deny" after this time (protocol.md 3.1). */
    val pairingTimeoutMillis: Long = 90_000,
) {
    companion object {
        val DEFAULT: ConnectionOptions = ConnectionOptions()
    }
}

/**
 * How this client introduces itself in its hello (T5, protocol.md 3.2). [clientVersion] is the plugin version;
 * [ide] is the IDE product name and version (T60), trimmed and cut to [MAX_IDE_LENGTH] characters like the host does.
 */
data class ClientIdentity(
    val clientVersion: String,
    val ide: String? = null,
    val name: String? = defaultComputerName(),
    val platform: String = currentPlatform(),
    val extensionVersion: String = ProtocolDefaults.COMPAT_EXTENSION_VERSION,
    val client: String = ProtocolDefaults.CLIENT_TYPE,
    val features: List<String> = Features.CLIENT,
) {
    fun hello(errorMessage: String? = null, pending: Boolean = false): ClientHello = ClientHello(
        extensionVersion = extensionVersion,
        protocolVersion = ProtocolDefaults.PROTOCOL_VERSION,
        features = features,
        name = name,
        platform = platform,
        client = client,
        clientVersion = clientVersion,
        ide = ide?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_IDE_LENGTH),
        errorMessage = errorMessage,
        pending = pending,
    )

    companion object {
        const val MAX_IDE_LENGTH: Int = 64

        /** `win32`, `darwin` or `linux`, the values the VSCode extension sends (Node.js `process.platform`). */
        fun currentPlatform(osName: String = System.getProperty("os.name").orEmpty()): String = when {
            osName.startsWith("Windows", ignoreCase = true) -> "win32"
            osName.startsWith("Mac", ignoreCase = true) || osName.contains("Darwin", ignoreCase = true) -> "darwin"
            else -> "linux"
        }

        /** Computer name without a DNS lookup when the environment has it. */
        fun defaultComputerName(): String? {
            val fromEnv = System.getenv("COMPUTERNAME") ?: System.getenv("HOSTNAME")
            if (!fromEnv.isNullOrBlank()) return fromEnv.trim()
            return try {
                InetAddress.getLocalHost().hostName
            } catch (e: Exception) {
                null
            }
        }
    }
}

/** Who opened the socket, named after the AutoJs6 mode like in the VSCode extension. */
enum class ConnectionType {
    /** AutoJs6 client mode: the device connected to the IDE's listener (6347). */
    CLIENT_LAN,

    /** AutoJs6 server mode over the LAN: the IDE connected to the device (7347). */
    SERVER_LAN,

    /** AutoJs6 server mode over an ADB port forward to 127.0.0.1. */
    SERVER_ADB;

    val isIncoming: Boolean get() = this == CLIENT_LAN
}

/** Host and port. IPv6 literals are kept without brackets. */
data class Endpoint(val host: String, val port: Int) {

    override fun toString(): String = if (host.contains(':')) "[$host]:$port" else "$host:$port"

    companion object {
        private val IPV4 = Regex("""^(\d{1,3}\.){3}\d{1,3}$""")
        private val HOSTNAME = Regex("""^[a-zA-Z0-9]([a-zA-Z0-9-]{0,62}[a-zA-Z0-9])?(\.[a-zA-Z0-9]([a-zA-Z0-9-]{0,62}[a-zA-Z0-9])?)*\.?$""")

        /**
         * Parses `host`, `host:port`, `[ipv6]`, `[ipv6]:port` and a bare IPv6 literal; host names are allowed.
         * Returns `null` for anything else (same rules as the VSCode extension's `parseEndpoint`).
         */
        fun parse(input: String?, defaultPort: Int): Endpoint? {
            val text = input?.trim().orEmpty()
            if (text.isEmpty()) return null
            if (text.startsWith("[")) {
                val end = text.indexOf(']')
                if (end < 0) return null
                val host = text.substring(1, end)
                val rest = text.substring(end + 1)
                if (host.isEmpty()) return null
                return when {
                    rest.isEmpty() -> Endpoint(host, defaultPort)
                    rest.startsWith(":") -> parsePort(rest.substring(1))?.let { Endpoint(host, it) }
                    else -> null
                }
            }
            val colons = text.count { it == ':' }
            if (colons == 1) {
                val index = text.lastIndexOf(':')
                val host = text.substring(0, index)
                val port = parsePort(text.substring(index + 1)) ?: return null
                return if (host.isNotEmpty() && isValidHostname(host)) Endpoint(host, port) else null
            }
            if (colons > 1) return Endpoint(text, defaultPort)
            return if (isValidHostname(text)) Endpoint(text, defaultPort) else null
        }

        fun isValidHostname(host: String): Boolean {
            if (IPV4.matches(host)) return host.split('.').all { it.toInt() <= 255 }
            return HOSTNAME.matches(host)
        }

        private fun parsePort(text: String): Int? = text.toIntOrNull()?.takeIf { it in 1..65535 }
    }
}

/**
 * A device this side connects to (AutoJs6 server mode). For [ConnectionType.SERVER_ADB] the [endpoint] is resolved
 * again before each attempt by [TargetHooks.prepare] (a new `adb forward`), so the key uses the serial.
 */
data class ConnectionTarget(
    val type: ConnectionType,
    val endpoint: Endpoint,
    val adbSerial: String? = null,
    /** Display name, for example the ADB model. */
    val label: String? = null,
) {
    init {
        require(type != ConnectionType.CLIENT_LAN) { "Incoming connections have no target" }
        require(type != ConnectionType.SERVER_ADB || !adbSerial.isNullOrEmpty()) { "ADB targets need a serial" }
    }

    /** Identity of the target for "already connected", reconnect sessions and the last-connection record. */
    val key: String get() = if (type == ConnectionType.SERVER_ADB) "adb:$adbSerial" else "lan:$endpoint"

    fun describe(): String = when (type) {
        ConnectionType.SERVER_ADB -> if (label != null) "$label (ADB $adbSerial)" else "ADB $adbSerial"
        else -> endpoint.toString()
    }

    companion object {
        fun lan(host: String, port: Int = ProtocolDefaults.DEVICE_PORT): ConnectionTarget = ConnectionTarget(ConnectionType.SERVER_LAN, Endpoint(host, port))

        fun adb(serial: String, label: String? = null, localPort: Int = 0): ConnectionTarget =
            ConnectionTarget(ConnectionType.SERVER_ADB, Endpoint("127.0.0.1", localPort), serial, label)
    }
}

/** Resolves a target right before connecting (ADB forward) and cleans up after its connection ended. */
interface TargetHooks {
    /** Runs on a worker thread and may block (for example `adb forward tcp:0 tcp:7347`). */
    fun prepare(target: ConnectionTarget): Endpoint = target.endpoint

    /** Runs after a connection to [target] ended (for example `adb forward --remove`). */
    fun cleanup(target: ConnectionTarget, endpoint: Endpoint) {}

    companion object {
        val NONE: TargetHooks = object : TargetHooks {}
    }
}

enum class ConnectionState {
    /** Socket open, waiting for the device's hello. */
    HANDSHAKING,

    /** Incoming device that is neither trusted nor carries a valid QR token; the person is being asked. */
    AWAITING_APPROVAL,

    /** Hello exchanged; commands, requests and heartbeats work. */
    ATTACHED,

    CLOSED,
}

/** Why a hello was rejected. Only [VERSION] is permanent (no automatic reconnect). */
enum class RejectKind { VERSION, PAIRING, ERROR }

enum class PairingVerdict {
    /** Allow this time only. */
    ALLOW,

    /** Allow and remember the device. */
    TRUST,
    DENY,
}

/**
 * Decides whether an incoming device (AutoJs6 client mode) may attach (protocol.md 3.1). Implemented by the plugin
 * (QR tokens, trusted devices, the confirmation dialog of P2.7). [consumeToken], [isTrusted] and [remember] are
 * called on the connection's reader thread and must be quick and thread-safe.
 */
interface PairingHandler {
    /** Validates and burns a one-time QR token. */
    fun consumeToken(token: String, connection: DeviceConnection): Boolean

    fun isTrusted(connection: DeviceConnection): Boolean

    /** Asks the person. The connection treats a missing answer after `pairingTimeoutMillis` as [PairingVerdict.DENY]. */
    fun confirm(connection: DeviceConnection): CompletableFuture<PairingVerdict>

    fun remember(connection: DeviceConnection)
}

/** Texts this side sends in a rejecting hello (`errorMessage`); the plugin supplies localized ones. */
interface HandshakeTexts {
    fun hostTooOld(device: DeviceHello): String =
        "AutoJs6 ${ProtocolDefaults.MIN_HOST_VERSION} or later is required (this device runs ${device.appVersion.ifEmpty { "?" }} (${device.appVersionCode}))"

    fun pairingDenied(device: DeviceHello): String = "Connection request from device ${device.deviceName} was denied"

    fun pairingFailed(device: DeviceHello, error: Throwable): String = "Failed to confirm device ${device.deviceName}: ${error.message ?: error}"

    companion object {
        val ENGLISH: HandshakeTexts = object : HandshakeTexts {}
    }
}

/** Why a connection ended. [allowsReconnect] only matters for connections this side opened. */
sealed class DisconnectReason {
    abstract val description: String
    abstract val allowsReconnect: Boolean

    /** This side closed on purpose (`bye` sent when the hello had been exchanged). */
    data class Local(val reason: ByeReason) : DisconnectReason() {
        override val description: String get() = "closed (${reason.wire})"
        override val allowsReconnect: Boolean get() = false
    }

    /** The device announced the close with `bye`. Unknown reasons are treated like `shutdown`. */
    data class PeerBye(val reason: String) : DisconnectReason() {
        val byeReason: ByeReason? get() = ByeReason.of(reason)
        override val description: String get() = "closed by peer ($reason)"
        override val allowsReconnect: Boolean get() = byeReason?.allowsReconnect ?: true
    }

    data class Rejected(val kind: RejectKind, val message: String) : DisconnectReason() {
        override val description: String get() = message
        override val allowsReconnect: Boolean get() = kind != RejectKind.VERSION
    }

    object HandshakeTimeout : DisconnectReason() {
        override val description: String get() = "handshake timed out"
        override val allowsReconnect: Boolean get() = true
        override fun toString(): String = "HandshakeTimeout"
    }

    object HeartbeatTimeout : DisconnectReason() {
        override val description: String get() = "heartbeat timed out"
        override val allowsReconnect: Boolean get() = true
        override fun toString(): String = "HeartbeatTimeout"
    }

    /** Invalid frame header; the stream could not be trusted any more. */
    data class ProtocolDesync(val detail: String) : DisconnectReason() {
        override val description: String get() = "protocol desync: $detail"
        override val allowsReconnect: Boolean get() = true
    }

    data class SocketError(val message: String) : DisconnectReason() {
        override val description: String get() = "socket error: $message"
        override val allowsReconnect: Boolean get() = true
    }

    /** End of stream without a `bye` (process killed, network gone). */
    object PeerClosed : DisconnectReason() {
        override val description: String get() = "closed by peer"
        override val allowsReconnect: Boolean get() = true
        override fun toString(): String = "PeerClosed"
    }

    /** `true` for closes announced by either side, `false` for unexpected ones. */
    val isIntentional: Boolean get() = this is Local || this is PeerBye
}

/** Connection events. Called on the runtime's workers, one at a time and in order for each connection; must not block. */
interface ConnectionListener {
    fun onAttached(connection: DeviceConnection) {}

    /** The person is being asked whether the incoming device may connect. */
    fun onAwaitingApproval(connection: DeviceConnection) {}

    fun onRejected(connection: DeviceConnection, kind: RejectKind, message: String) {}

    fun onLog(connection: DeviceConnection, line: String) {}

    /** A `command` sent by the device (reserved by the protocol; its key is `cmd` wrapped in no-break spaces). */
    fun onCommand(connection: DeviceConnection, data: com.google.gson.JsonObject) {}

    /** A `script` lifecycle event (protocol.md section 12); only sent when both sides declare `script.lifecycle`. */
    fun onScriptEvent(connection: DeviceConnection, event: io.github.supermonster003.autojs6.devprotocol.message.ScriptEvent) {}

    /** Every well-formed JSON message, after its own handling (DAP tunnel frames included). */
    fun onMessage(connection: DeviceConnection, message: io.github.supermonster003.autojs6.devprotocol.message.Message) {}

    /** Called once, last. */
    fun onDisconnected(connection: DeviceConnection, reason: DisconnectReason) {}
}
