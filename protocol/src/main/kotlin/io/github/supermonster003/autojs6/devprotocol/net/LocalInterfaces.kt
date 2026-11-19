package io.github.supermonster003.autojs6.devprotocol.net

import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface

/** What kind of adapter an interface probably is (guessed from its names, like the VSCode extension). */
enum class InterfaceKind { WIRED, WIRELESS, VIRTUAL, UNKNOWN }

/** An IPv4 address of this computer that a phone on the LAN might reach. */
data class LocalAddress(
    /** Interface id (`wlan0`, `eth3`, `en0`). */
    val interfaceName: String,
    /** Friendly name (`Intel(R) Wi-Fi 6 AX201`); equals [interfaceName] when the OS has none. */
    val displayName: String,
    val address: String,
    val kind: InterfaceKind,
    /** Carries the default route (the address used to reach the internet). */
    val isDefault: Boolean,
)

/**
 * The LAN addresses shown for AutoJs6 client mode and in the QR code (VSCode extension `util.ts`): IPv4 only, no
 * loopback, no link-local (169.254), virtual adapters (VMware, Hyper-V, WSL, Docker, VPN tunnels) left out by default,
 * the default-route interface first, then 192.168, 10, 172.16-31.
 */
object LocalInterfaces {

    private val VIRTUAL = Regex(
        """\b(vmware|vmnet\d*|vethernet|virtualbox|vbox|hyper-v|virtual|docker\d*|br-[0-9a-f]{12}|veth\w*|wsl|tailscale|zerotier|wireguard|utun\d*|tun\d*|tap\d*|tap-windows|npcap|loopback|bluetooth)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val WIRELESS = Regex("""\b(wi-?fi|wlan\d*|wireless|wlp\d\S*|wlx\S*|ath\d*|ra\d*|en0|802\.11\w*)\b""", RegexOption.IGNORE_CASE)
    private val WIRED = Regex("""\b(ethernet|eth\d*|enp\d\S*|eno\d*|ens\d*|em\d*|gbe|以太网|本地连接|en[1-9]\d*)\b""", RegexOption.IGNORE_CASE)

    fun isLikelyVirtual(vararg names: String): Boolean = names.any { VIRTUAL.containsMatchIn(it) }

    fun guessKind(name: String, displayName: String): InterfaceKind = when {
        isLikelyVirtual(name, displayName) -> InterfaceKind.VIRTUAL
        WIRELESS.containsMatchIn(name) || WIRELESS.containsMatchIn(displayName) -> InterfaceKind.WIRELESS
        WIRED.containsMatchIn(name) || WIRED.containsMatchIn(displayName) -> InterfaceKind.WIRED
        else -> InterfaceKind.UNKNOWN
    }

    /** 0 for 192.168/16, 1 for 10/8, 2 for 172.16/12, 3 for the rest (typical LAN ranges first). */
    fun rank(address: String): Int = when {
        address.startsWith("192.168.") -> 0
        address.startsWith("10.") -> 1
        Regex("""^172\.(1[6-9]|2\d|3[01])\.""").containsMatchIn(address) -> 2
        else -> 3
    }

    /** Raw entries before filtering, so that the filter and the order can be tested without real adapters. */
    data class Entry(val name: String, val displayName: String, val address: String, val up: Boolean = true, val loopback: Boolean = false)

    /** Filters and sorts [entries] (see the class comment). [defaultAddress] marks the default-route interface. */
    fun select(entries: List<Entry>, defaultAddress: String?, includeVirtual: Boolean = false): List<LocalAddress> = entries
        .asSequence()
        .filter { it.up && !it.loopback }
        .filter { it.address != "127.0.0.1" && it.address != "0.0.0.0" && !it.address.startsWith("169.254.") }
        .filter { includeVirtual || !isLikelyVirtual(it.name, it.displayName) }
        .map { LocalAddress(it.name, it.displayName.ifBlank { it.name }, it.address, guessKind(it.name, it.displayName), it.address == defaultAddress) }
        .distinctBy { it.address }
        .sortedWith(compareBy<LocalAddress>({ !it.isDefault }, { rank(it.address) }, { it.address }))
        .toList()

    /** The current machine's addresses. Never throws; an empty list means "no usable LAN address". */
    fun list(includeVirtual: Boolean = false): List<LocalAddress> = select(readEntries(), defaultRouteAddress(), includeVirtual)

    private fun readEntries(): List<Entry> = try {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().flatMap { ni ->
            val up = runCatching { ni.isUp }.getOrDefault(false)
            val loopback = runCatching { ni.isLoopback }.getOrDefault(false)
            ni.inetAddresses.toList().filterIsInstance<Inet4Address>().map { Entry(ni.name, ni.displayName.orEmpty(), it.hostAddress, up, loopback) }
        }
    } catch (e: Exception) {
        emptyList()
    }

    /**
     * The local IPv4 address the OS would use for the default route. A connected UDP socket only consults the routing
     * table; no packet is sent (192.0.2.1 is the TEST-NET-1 documentation address). `null` without a default route.
     */
    fun defaultRouteAddress(): String? = try {
        DatagramSocket().use { socket ->
            socket.connect(InetSocketAddress(InetAddress.getByName("192.0.2.1"), 9))
            (socket.localAddress as? Inet4Address)?.hostAddress?.takeIf { it != "0.0.0.0" }
        }
    } catch (e: Exception) {
        null
    }
}
