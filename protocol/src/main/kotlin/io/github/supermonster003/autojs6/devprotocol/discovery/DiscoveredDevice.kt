package io.github.supermonster003.autojs6.devprotocol.discovery

import io.github.supermonster003.autojs6.devprotocol.ProtocolDefaults
import io.github.supermonster003.autojs6.devprotocol.connection.Endpoint

/**
 * An AutoJs6 device found on the LAN (protocol.md 10). AutoJs6 6.8.0+ advertises `_autojs6._tcp` while server mode
 * runs with "LAN discovery" enabled; TXT keys: `v` version name, `p` protocol version, `n` display name, `id` device id.
 */
data class DiscoveredDevice(
    val name: String,
    val host: String,
    val port: Int,
    val version: String? = null,
    val protocolVersion: Int? = null,
    val id: String? = null,
    /** Fully qualified service instance name; identifies the entry while it is up. */
    val key: String,
) {
    val endpoint: Endpoint get() = Endpoint(host, port)

    companion object {
        /** Service type as JmDNS and other DNS-SD browsers spell it. */
        const val SERVICE_TYPE: String = "_autojs6._tcp.local."

        /**
         * Builds an entry from a resolved service like the extension's `toDevice`: the first IPv4 address, TXT `n`
         * or else the instance name. Returns `null` without an address or port.
         */
        fun fromService(instanceName: String, ipv4Addresses: List<String>, port: Int, txt: Map<String, String?>, key: String): DiscoveredDevice? {
            val host = ipv4Addresses.firstOrNull { it.isNotBlank() } ?: return null
            if (port <= 0) return null
            return DiscoveredDevice(
                name = txt["n"]?.takeIf { it.isNotBlank() } ?: instanceName,
                host = host,
                port = port.takeIf { it in 1..65535 } ?: ProtocolDefaults.DEVICE_PORT,
                version = txt["v"]?.takeIf { it.isNotBlank() },
                protocolVersion = txt["p"]?.trim()?.toIntOrNull(),
                id = txt["id"]?.takeIf { it.isNotBlank() },
                key = key,
            )
        }
    }
}

/**
 * Devices currently seen by one or more browsers (one per network interface). Thread-safe; [list] is sorted by name,
 * then host. The same device seen on two interfaces appears once (by [DiscoveredDevice.key]).
 */
class DiscoveryRegistry {
    private val found = LinkedHashMap<String, DiscoveredDevice>()

    /** Returns `true` when the list changed. */
    fun up(device: DiscoveredDevice): Boolean = synchronized(found) {
        val previous = found.put(device.key, device)
        previous != device
    }

    fun down(key: String): Boolean = synchronized(found) { found.remove(key) != null }

    fun clear() = synchronized(found) { found.clear() }

    fun list(): List<DiscoveredDevice> = synchronized(found) {
        found.values.sortedWith(compareBy<DiscoveredDevice>({ it.name.lowercase() }, { it.host }))
    }
}
