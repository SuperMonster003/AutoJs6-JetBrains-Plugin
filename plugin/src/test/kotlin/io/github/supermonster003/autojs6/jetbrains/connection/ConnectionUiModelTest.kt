package io.github.supermonster003.autojs6.jetbrains.connection

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.xmlb.XmlSerializer
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionTarget
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionType
import io.github.supermonster003.autojs6.devprotocol.connection.DisconnectReason
import io.github.supermonster003.autojs6.devprotocol.connection.Endpoint
import io.github.supermonster003.autojs6.devprotocol.message.ByeReason
import io.github.supermonster003.autojs6.devprotocol.pairing.QrConnectPayload
import io.github.supermonster003.autojs6.jetbrains.connection.actions.TargetDeviceComboAction
import io.github.supermonster003.autojs6.jetbrains.connection.toolwindow.AutoJs6StatusBarWidget
import io.github.supermonster003.autojs6.jetbrains.connection.ui.QrCodeDialog
import io.github.supermonster003.autojs6.jetbrains.connection.ui.QrImages
import io.github.supermonster003.autojs6.jetbrains.settings.AutoJs6Settings

/**
 * Models behind the connection views (P2.3, P2.6, P2.8, P2.9): the connection store (history, targets, trusted devices,
 * persistence), the QR code, the status bar text and the target selection rules. English texts: the bundle is read with
 * the plugin language set to English.
 */
class ConnectionUiModelTest : BasePlatformTestCase() {

    private fun <T> english(block: () -> T): T = ConnectionTestSupport.withSettings({ language = AutoJs6Settings.LANGUAGE_EN }, block)

    fun testHistoryKeepsTheLatestFirstAndSkipsLoopback() {
        val store = AutoJs6ConnectionStore()
        store.rememberAddress("192.168.1.5")
        store.rememberAddress("192.168.1.6:7400")
        store.rememberAddress("127.0.0.1")
        store.rememberAddress("192.168.1.5")
        assertEquals(listOf("192.168.1.5", "192.168.1.6:7400"), store.history().map { it.first })
        repeat(60) { store.rememberAddress("10.0.0.$it") }
        assertEquals(50, store.history().size)
        assertEquals("10.0.0.59", store.history().first().first)
        assertEquals(50, store.clearHistory())
        assertTrue(store.history().isEmpty())
        assertEquals("192.168.1.5", AutoJs6ConnectionStore.historyAddress(Endpoint("192.168.1.5", 7347)))
        assertEquals("192.168.1.5:7400", AutoJs6ConnectionStore.historyAddress(Endpoint("192.168.1.5", 7400)))
    }

    fun testTargetsAndTrustSurviveSerialization() {
        val store = AutoJs6ConnectionStore()
        val lan = ConnectionTarget(ConnectionType.SERVER_LAN, Endpoint("192.168.1.5", 7347))
        val adb = ConnectionTarget.adb("QV710AF65F", "Sony XQ-AT72")
        store.remember(lan)
        store.remember(adb)
        store.remember(lan)
        store.trust("dev-1", "Pixel 7")
        store.qrCodeSize = 5_000

        val copy = AutoJs6ConnectionStore()
        copy.loadState(XmlSerializer.deserialize(XmlSerializer.serialize(store.state), AutoJs6ConnectionStore.StoreState::class.java))
        assertEquals(setOf(lan.key, adb.key), copy.load().map { it.key }.toSet())
        assertEquals("QV710AF65F", copy.load().first { it.type == ConnectionType.SERVER_ADB }.adbSerial)
        assertTrue(copy.isTrusted("dev-1"))
        assertEquals(AutoJs6ConnectionStore.MAX_QR_SIZE, copy.qrCodeSize)

        copy.forget(lan)
        assertEquals(listOf(adb.key), copy.load().map { it.key })
        assertEquals(1, copy.untrust(listOf("dev-1")))
        assertFalse(copy.isTrusted("dev-1"))
    }

    /** P2.6: the payload decodes back from the rendered image and stays a small code. */
    fun testQrCodeCarriesThePayload() {
        val payload = QrCodeDialog.payloadFor("192.168.1.20", 6347, "abcdEFGH1234")
        val parsed = QrConnectPayload.parse(payload, 6347)!!
        assertEquals("192.168.1.20", parsed.host)
        assertEquals(6347, parsed.port)
        assertEquals("abcdEFGH1234", parsed.token)
        assertTrue("version ${QrImages.modules(payload)} is too dense to scan from a screen", QrImages.modules(payload) <= 41)

        val image = QrImages.render(payload, 320)
        val pixels = IntArray(image.width * image.height)
        image.getRGB(0, 0, image.width, image.height, pixels, 0, image.width)
        val bitmap = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(image.width, image.height, pixels)))
        assertEquals(payload, QRCodeReader().decode(bitmap).text)
    }

    /** P2.8: "AutoJs6: N" with reconnect loops. */
    fun testStatusBarText() = english {
        assertEquals("AutoJs6: 0", AutoJs6StatusBarWidget.text(0, 0))
        assertEquals("AutoJs6: 3", AutoJs6StatusBarWidget.text(3, 0))
        assertEquals("AutoJs6: 1 (+2 reconnecting)", AutoJs6StatusBarWidget.text(1, 2))
        assertEquals("AutoJs6: reconnecting (1)", AutoJs6StatusBarWidget.text(0, 1))
    }

    /** P2.9: label of the target selector and the fallback rules of D15. */
    fun testTargetSelectionRules() = english {
        assertEquals("Connect device...", TargetDeviceComboAction.label(emptyList(), null))
        assertTrue(TargetSelection.resolve(null, emptyList()).isEmpty())
        assertTrue(TargetSelection.resolve("gone", emptyList()).isEmpty())
    }

    fun testSelectionResetsOnlyOnARealDisconnect() {
        val shutdown = DisconnectReason.Local(ByeReason.SHUTDOWN)
        val replaced = DisconnectReason.PeerBye("replaced")
        val user = DisconnectReason.Local(ByeReason.USER)
        val peerUser = DisconnectReason.PeerBye("user")
        // No connection object is needed for the "nothing selected" and "other device" branches.
        assertFalse(TargetSelection.shouldResetFor(null, "dev-1", user))
        assertFalse(TargetSelection.shouldResetFor("dev-2", "dev-1", user))
        assertFalse(TargetSelection.shouldResetFor("dev-1", "dev-1", shutdown))
        assertFalse(TargetSelection.shouldResetFor("dev-1", "dev-1", replaced))
        assertTrue(TargetSelection.shouldResetFor("dev-1", "dev-1", user))
        assertTrue(TargetSelection.shouldResetFor("dev-1", "dev-1", peerUser))
        assertTrue(TargetSelection.shouldResetFor("dev-1", "dev-1", DisconnectReason.HeartbeatTimeout))
    }

    fun testSettingsLanguageSwitchesTheBundle() {
        ConnectionTestSupport.withSettings({ language = AutoJs6Settings.LANGUAGE_ZH_CN }) {
            assertEquals("全部设备 (2)", io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle.message("connection.target.all", 2))
        }
        english {
            assertEquals("All devices (2)", io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle.message("connection.target.all", 2))
            assertEquals("Listening on port 6347", io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle.message("connection.statusbar.tooltip.listening", 6347))
        }
    }
}
