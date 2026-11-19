package io.github.supermonster003.autojs6.devprotocol.pairing

import io.github.supermonster003.autojs6.devprotocol.ProtocolDefaults
import io.github.supermonster003.autojs6.devprotocol.connection.Endpoint
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.Base64

/**
 * Text of the connection QR code (protocol.md 7): `autojs6://connect?host=..&port=..&name=..&alt=..&token=..&v=2`.
 * AutoJs6 scans it in client mode and connects to this IDE; a valid [token] makes the device trusted (P2.6, P2.7).
 */
data class QrConnectPayload(
    val host: String,
    val port: Int,
    val name: String? = null,
    /** Alternative hosts. The plugin leaves them out so that the code stays small (like the extension). */
    val alt: List<String> = emptyList(),
    val token: String? = null,
) {
    /** Same parameter order and encoding as the extension's `buildQrConnectPayload` (URLSearchParams). */
    fun build(): String {
        val params = ArrayList<Pair<String, String>>()
        params.add("host" to host)
        params.add("port" to port.toString())
        name?.takeIf { it.isNotEmpty() }?.let { params.add("name" to it) }
        if (alt.isNotEmpty()) params.add("alt" to alt.joinToString(","))
        token?.takeIf { it.isNotEmpty() }?.let { params.add("token" to it) }
        params.add("v" to ProtocolDefaults.PROTOCOL_VERSION.toString())
        return "$SCHEME://connect?" + params.joinToString("&") { (key, value) -> "$key=${URLEncoder.encode(value, Charsets.UTF_8)}" }
    }

    companion object {
        const val SCHEME: String = "autojs6"

        /** Host names longer than this are cut so that the code has fewer modules and scans faster from a screen. */
        const val MAX_NAME_LENGTH: Int = 24

        /** Parses the `autojs6://connect?...` form and plain `host[:port]` (extension `parseQrConnectPayload`). */
        fun parse(text: String?, defaultPort: Int = ProtocolDefaults.SERVER_PORT): QrConnectPayload? {
            val value = text?.trim().orEmpty()
            if (value.isEmpty()) return null
            if (value.lowercase().startsWith("$SCHEME://")) {
                val query = value.substringAfter('?', "").takeIf { it.isNotEmpty() } ?: return null
                val params = query.split('&').filter { it.isNotEmpty() }.associate { pair ->
                    val key = pair.substringBefore('=')
                    URLDecoder.decode(key, Charsets.UTF_8) to URLDecoder.decode(pair.substringAfter('=', ""), Charsets.UTF_8)
                }
                val host = params["host"]?.takeIf { it.isNotEmpty() } ?: return null
                val port = params["port"]?.toIntOrNull()?.takeIf { it > 0 } ?: defaultPort
                val alt = params["alt"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
                return QrConnectPayload(host, port, params["name"]?.takeIf { it.isNotEmpty() }, alt, params["token"]?.takeIf { it.isNotEmpty() })
            }
            val endpoint = Endpoint.parse(value, defaultPort) ?: return null
            return QrConnectPayload(endpoint.host, endpoint.port)
        }
    }
}

/**
 * One-time pairing tokens of the connection QR code (protocol.md 3.1, T15): kept in memory only, valid for [ttlMillis]
 * (10 minutes), burnt by the first device that presents them. Thread-safe.
 */
class QrTokenStore(
    val ttlMillis: Long = DEFAULT_TTL_MILLIS,
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
) {
    private val tokens = LinkedHashMap<String, Long>()

    /** A new token, 12 URL-safe characters (9 random bytes, like the extension). */
    fun issue(): String {
        val bytes = ByteArray(9).also { random.nextBytes(it) }
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        synchronized(tokens) {
            prune()
            tokens[token] = clock() + ttlMillis
        }
        return token
    }

    /** `true` once for a token that was issued and has not expired; the token is gone afterwards. */
    fun consume(token: String?): Boolean {
        if (token.isNullOrEmpty()) return false
        synchronized(tokens) {
            prune()
            return tokens.remove(token) != null
        }
    }

    /** Drops a token that the QR dialog replaced (refresh) or closed. */
    fun revoke(token: String?) {
        if (token == null) return
        synchronized(tokens) { tokens.remove(token) }
    }

    val size: Int get() = synchronized(tokens) { prune(); tokens.size }

    private fun prune() {
        val now = clock()
        tokens.entries.removeIf { it.value <= now }
    }

    companion object {
        const val DEFAULT_TTL_MILLIS: Long = 10 * 60_000L
    }
}
