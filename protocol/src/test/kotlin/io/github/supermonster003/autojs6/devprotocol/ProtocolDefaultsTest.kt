package io.github.supermonster003.autojs6.devprotocol

import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ProtocolDefaultsTest {

    @Test
    fun portsMatchTheVsCodeExtension() {
        assertEquals(6347, ProtocolDefaults.SERVER_PORT)
        assertEquals(7347, ProtocolDefaults.DEVICE_PORT)
        assertEquals(10347, ProtocolDefaults.HTTP_BRIDGE_PORT)
        assertEquals(3, setOf(ProtocolDefaults.SERVER_PORT, ProtocolDefaults.DEVICE_PORT, ProtocolDefaults.HTTP_BRIDGE_PORT).size)
    }

    @Test
    fun handshakeCompatibilityValues() {
        assertEquals(2, ProtocolDefaults.PROTOCOL_VERSION)
        // Released hosts accept extensionVersion >= 1.0.13 (VSCODE_EXT_REQUIRED_VERSION).
        assertTrue(compareVersions(ProtocolDefaults.COMPAT_EXTENSION_VERSION, "1.0.13") >= 0)
        assertEquals("jetbrains", ProtocolDefaults.CLIENT_TYPE)
    }

    @Test
    fun gsonIsAvailableOnTheTestClasspath() {
        val hello = JsonParser.parseString("""{"type":"hello","data":{"protocolVersion":2}}""").asJsonObject
        assertEquals(ProtocolDefaults.PROTOCOL_VERSION, hello.getAsJsonObject("data")["protocolVersion"].asInt)
    }

    private fun compareVersions(a: String, b: String): Int {
        val left = a.split('.').map(String::toInt)
        val right = b.split('.').map(String::toInt)
        for (index in 0 until maxOf(left.size, right.size)) {
            val difference = left.getOrElse(index) { 0 } - right.getOrElse(index) { 0 }
            if (difference != 0) return difference
        }
        return 0
    }
}
