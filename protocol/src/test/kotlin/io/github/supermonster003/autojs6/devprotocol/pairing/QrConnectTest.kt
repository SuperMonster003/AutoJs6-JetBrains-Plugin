package io.github.supermonster003.autojs6.devprotocol.pairing

import io.github.supermonster003.autojs6.devprotocol.discovery.DiscoveredDevice
import io.github.supermonster003.autojs6.devprotocol.discovery.DiscoveryRegistry
import io.github.supermonster003.autojs6.devprotocol.net.InterfaceKind
import io.github.supermonster003.autojs6.devprotocol.net.LocalInterfaces
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** P2.5 / P2.6: QR payload and one-time tokens, local addresses, discovery entries. */
class QrConnectTest {

    @Test
    fun payloadMatchesTheExtension() {
        // Same text as the extension's buildQrConnectPayload (URLSearchParams order and encoding).
        assertEquals(
            "autojs6://connect?host=192.168.1.5&port=6347&name=MY+PC%26LAB&token=abc_-DEF&v=2",
            QrConnectPayload("192.168.1.5", 6347, "MY PC&LAB", token = "abc_-DEF").build(),
        )
        assertEquals("autojs6://connect?host=10.0.0.2&port=6000&alt=10.0.0.3%2C10.0.0.4&v=2", QrConnectPayload("10.0.0.2", 6000, alt = listOf("10.0.0.3", "10.0.0.4")).build())
    }

    @Test
    fun payloadParses() {
        val parsed = QrConnectPayload.parse("autojs6://connect?host=192.168.1.5&port=6347&name=MY+PC%26LAB&token=abc&v=2")!!
        assertEquals(QrConnectPayload("192.168.1.5", 6347, "MY PC&LAB", token = "abc"), parsed)
        assertEquals(QrConnectPayload("10.1.1.1", 6347), QrConnectPayload.parse("AutoJs6://connect?host=10.1.1.1"))
        assertEquals(QrConnectPayload("10.1.1.1", 7000), QrConnectPayload.parse(" 10.1.1.1:7000 "))
        assertEquals(QrConnectPayload("fe80::1", 6347), QrConnectPayload.parse("[fe80::1]"))
        assertNull(QrConnectPayload.parse("autojs6://connect"))
        assertNull(QrConnectPayload.parse("autojs6://connect?port=1"))
        assertNull(QrConnectPayload.parse("bad host!"))
        assertNull(QrConnectPayload.parse(""))
    }

    @Test
    fun tokensAreOneTimeAndExpire() {
        var now = 1_000_000L
        val store = QrTokenStore(clock = { now })
        val first = store.issue()
        val second = store.issue()
        assertEquals(12, first.length)
        assertTrue(first.all { it.isLetterOrDigit() || it == '-' || it == '_' })
        assertNotEquals(first, second)
        assertTrue(store.consume(first))
        assertFalse(store.consume(first), "second use")
        assertFalse(store.consume("unknown"))
        assertFalse(store.consume(null))
        now += QrTokenStore.DEFAULT_TTL_MILLIS - 1
        assertEquals(1, store.size)
        now += 1
        assertFalse(store.consume(second), "expired after 10 minutes")
        assertEquals(0, store.size)
        val third = store.issue()
        store.revoke(third)
        assertFalse(store.consume(third), "revoked by refresh")
    }

    @Test
    fun localAddressesAreFilteredAndOrdered() {
        val entries = listOf(
            LocalInterfaces.Entry("eth5", "VMware Virtual Ethernet Adapter for VMnet8", "192.168.56.1"),
            LocalInterfaces.Entry("eth9", "Hyper-V Virtual Ethernet Adapter", "172.29.48.1"),
            LocalInterfaces.Entry("lo", "Software Loopback Interface 1", "127.0.0.1", loopback = true),
            LocalInterfaces.Entry("eth2", "Realtek PCIe GbE Family Controller", "10.0.0.8"),
            LocalInterfaces.Entry("wlan1", "Intel(R) Wi-Fi 6 AX201 160MHz", "192.168.1.5"),
            LocalInterfaces.Entry("eth3", "Some adapter", "169.254.10.2"),
            LocalInterfaces.Entry("eth4", "Down adapter", "192.168.9.9", up = false),
            LocalInterfaces.Entry("docker0", "docker0", "172.17.0.1"),
            LocalInterfaces.Entry("tailscale0", "Tailscale Tunnel", "100.101.1.2"),
        )
        val selected = LocalInterfaces.select(entries, defaultAddress = "10.0.0.8")
        assertEquals(listOf("10.0.0.8", "192.168.1.5"), selected.map { it.address }, "default route first, virtual adapters left out")
        assertTrue(selected[0].isDefault)
        assertEquals(InterfaceKind.WIRED, selected[0].kind)
        assertEquals(InterfaceKind.WIRELESS, selected[1].kind)
        val all = LocalInterfaces.select(entries, defaultAddress = null, includeVirtual = true)
        assertEquals(listOf("192.168.1.5", "192.168.56.1", "10.0.0.8", "172.17.0.1", "172.29.48.1", "100.101.1.2"), all.map { it.address })
        assertEquals(InterfaceKind.VIRTUAL, all[1].kind)
        // The real machine: never throws, never lists loopback.
        assertTrue(LocalInterfaces.list().none { it.address.startsWith("127.") })
    }

    @Test
    fun discoveredDevicesFromServices() {
        val device = DiscoveredDevice.fromService(
            "AutoJs6 (abc)", listOf("192.168.1.20"), 7347, mapOf("v" to "6.8.0", "p" to "2", "n" to "Xiaomi 2201123C", "id" to "abc123"), "AutoJs6 (abc)._autojs6._tcp.local.",
        )!!
        assertEquals(DiscoveredDevice("Xiaomi 2201123C", "192.168.1.20", 7347, "6.8.0", 2, "abc123", "AutoJs6 (abc)._autojs6._tcp.local."), device)
        assertEquals("AutoJs6 (x)", DiscoveredDevice.fromService("AutoJs6 (x)", listOf("10.0.0.2"), 7347, mapOf("p" to "x"), "k")!!.name)
        assertNull(DiscoveredDevice.fromService("a", emptyList(), 7347, emptyMap(), "k"))
        assertNull(DiscoveredDevice.fromService("a", listOf("10.0.0.2"), 0, emptyMap(), "k"))

        val registry = DiscoveryRegistry()
        assertTrue(registry.up(device))
        assertFalse(registry.up(device), "seen again on a second interface")
        assertTrue(registry.up(device.copy(name = "B", key = "b")))
        assertEquals(listOf("B", "Xiaomi 2201123C"), registry.list().map { it.name })
        assertTrue(registry.down("b"))
        assertFalse(registry.down("b"))
        assertEquals(1, registry.list().size)
    }
}
