package io.github.supermonster003.autojs6.jetbrains.connection

import com.google.gson.JsonObject
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.supermonster003.autojs6.devprotocol.PortInUseException
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionTarget
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionType
import io.github.supermonster003.autojs6.devprotocol.connection.Endpoint
import io.github.supermonster003.autojs6.devprotocol.connection.PairingVerdict
import io.github.supermonster003.autojs6.devprotocol.message.Message
import io.github.supermonster003.autojs6.devprotocol.message.MessageType
import io.github.supermonster003.autojs6.devprotocol.testing.FakeAutoJs6
import io.github.supermonster003.autojs6.devprotocol.testing.FakeBehavior
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.freePort
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.withSettings
import io.github.supermonster003.autojs6.jetbrains.connection.toolwindow.AutoJs6StatusBarWidget
import io.github.supermonster003.autojs6.jetbrains.connection.toolwindow.DeviceEntry
import io.github.supermonster003.autojs6.jetbrains.settings.AutoJs6Settings
import java.net.InetAddress
import java.net.ServerSocket

/**
 * P2.1, P2.7, P2.8, P2.9 against fake AutoJs6 devices (protocol test fixtures): listening, port in use, bye(shutdown) on
 * dispose, the pairing answers, the device list model and the target selection. Each test uses a service of its own
 * on free ports; the application's service is not started in unit test mode.
 */
class DeviceServiceTest : BasePlatformTestCase() {

    private val devices = ArrayList<FakeAutoJs6>()

    private fun fake(id: String, name: String, configure: FakeBehavior.() -> Unit = {}): FakeAutoJs6 =
        FakeAutoJs6(FakeBehavior().apply { deviceId = id; deviceName = name; configure() }).also { devices.add(it) }

    override fun tearDown() {
        try {
            devices.forEach { it.close() }
            val store = AutoJs6ConnectionStore.getInstance()
            store.untrust(listOf("pair-qr", "pair-once", "pair-remember", "pair-deny"))
            // Connections to the fakes are remembered for restoring; the next tests must not try them.
            store.load().forEach { store.forget(it) }
        } finally {
            super.tearDown()
        }
    }

    /** P2.1: a device in client mode connects to the listener; disposing the service sends bye(shutdown). */
    fun testListenerAcceptsDeviceAndDisposeSendsByeShutdown() {
        val port = freePort()
        withSettings({ serverPort = port; confirmUnknownDevices = false }) {
            val service = ConnectionTestSupport.newService()
            var disposed = false
            try {
                assertTrue(service.startListening(notify = false))
                assertEquals(port, service.manager.listeningPort)
                val peer = fake("life-1", "Lifecycle").connect("127.0.0.1", port)
                waitUntil("the device to attach") { service.connections.size == 1 }
                assertEquals(ConnectionType.CLIENT_LAN, service.connections.single().type)
                Disposer.dispose(service)
                disposed = true
                val bye = peer.awaitMessage(MessageType.BYE)
                assertEquals("shutdown", bye.dataObject.get("reason").asString)
            } finally {
                if (!disposed) Disposer.dispose(service)
            }
        }
    }

    /** P2.1: a taken port is reported, not thrown; the other connection methods keep working. */
    fun testPortInUseIsReported() {
        ServerSocket(0, 50, InetAddress.getByName("0.0.0.0")).use { taken ->
            withSettings({ serverPort = taken.localPort }) {
                val service = ConnectionTestSupport.newService()
                try {
                    assertFalse(service.startListening(notify = false))
                    assertTrue(service.listenError is PortInUseException)
                    assertFalse(service.manager.isListening)
                } finally {
                    Disposer.dispose(service)
                }
            }
        }
    }

    /**
     * P2.2: Apply with a new port restarts the listener there; switching listening off stops it. Uses the application's
     * service, which every Apply reaches (a second service would race it for the new port).
     */
    fun testSettingsChangeRestartsListener() {
        val first = freePort()
        val second = freePort()
        val service = AutoJs6DeviceService.getInstance()
        withSettings({ serverPort = first; listenOnStartup = true }) {
            try {
                assertTrue(service.startListening(notify = false))
                val settings = AutoJs6Settings.getInstance()
                val old = AutoJs6Settings.SettingsState().apply { copyFrom(settings.state) }
                settings.state.serverPort = second
                settings.fireChanged(old)
                assertEquals(second, service.manager.listeningPort)
                val old2 = AutoJs6Settings.SettingsState().apply { copyFrom(settings.state) }
                settings.state.listenOnStartup = false
                settings.fireChanged(old2)
                assertFalse(service.manager.isListening)
            } finally {
                service.stopListening()
            }
        }
    }

    /** P2.6 / P2.7: a scanned QR token attaches without asking, once; a reused token does not skip the question. */
    fun testQrTokenAttachesWithoutQuestionAndIsTrusted() {
        val port = freePort()
        withSettings({ serverPort = port; confirmUnknownDevices = true }) {
            val service = ConnectionTestSupport.newService()
            try {
                service.startListening(notify = false)
                val token = AutoJs6PairingService.getInstance().tokens.issue()
                fake("pair-qr", "QR") { qrToken = token }.connect("127.0.0.1", port)
                waitUntil("the QR device to attach") { service.connections.any { it.deviceId == "pair-qr" } }
                assertTrue("a QR device is trusted afterwards", AutoJs6ConnectionStore.getInstance().isTrusted("pair-qr"))
                assertFalse("the token is single use", AutoJs6PairingService.getInstance().tokens.consume(token))
            } finally {
                Disposer.dispose(service)
            }
        }
    }

    /** P2.7: allow once attaches without remembering; allow and remember is remembered; deny rejects; removed trust asks again. */
    fun testPairingAnswers() {
        val port = freePort()
        val pairing = AutoJs6PairingService.getInstance()
        val store = AutoJs6ConnectionStore.getInstance()
        withSettings({ serverPort = port; confirmUnknownDevices = true }) {
            val service = ConnectionTestSupport.newService()
            try {
                service.startListening(notify = false)

                fake("pair-once", "Once").connect("127.0.0.1", port)
                waitUntil("the question for Once") { pairing.pending().any { it.deviceId == "pair-once" } }
                assertTrue(DeviceEntry.current(service).any { it is DeviceEntry.AwaitingApproval })
                assertTrue(pairing.answer(pairing.pending().first { it.deviceId == "pair-once" }, PairingVerdict.ALLOW))
                waitUntil("Once to attach") { service.connections.any { it.deviceId == "pair-once" } }
                assertFalse(store.isTrusted("pair-once"))

                fake("pair-remember", "Remember").connect("127.0.0.1", port)
                waitUntil("the question for Remember") { pairing.pending().any { it.deviceId == "pair-remember" } }
                pairing.answer(pairing.pending().first { it.deviceId == "pair-remember" }, PairingVerdict.TRUST)
                waitUntil("Remember to attach") { service.connections.any { it.deviceId == "pair-remember" } }
                assertTrue(store.isTrusted("pair-remember"))

                val denied = fake("pair-deny", "Deny").connect("127.0.0.1", port)
                waitUntil("the question for Deny") { pairing.pending().any { it.deviceId == "pair-deny" } }
                pairing.answer(pairing.pending().first { it.deviceId == "pair-deny" }, PairingVerdict.DENY)
                waitUntil("Deny to be rejected") { denied.rejection != null || denied.isClosed }
                assertFalse(service.connections.any { it.deviceId == "pair-deny" })

                // Removing the trust makes the device ask again on its next connection.
                service.connections.first { it.deviceId == "pair-remember" }.disconnect()
                store.untrust(listOf("pair-remember"))
                fake("pair-remember", "Remember").connect("127.0.0.1", port)
                waitUntil("Remember to be asked again") { pairing.pending().any { it.deviceId == "pair-remember" } }
                pairing.answer(pairing.pending().first { it.deviceId == "pair-remember" }, PairingVerdict.DENY)
            } finally {
                Disposer.dispose(service)
            }
        }
    }

    /** P2.7: with "ask before unknown devices" off nobody is asked. */
    fun testConfirmationOffSkipsTheQuestion() {
        val port = freePort()
        withSettings({ serverPort = port; confirmUnknownDevices = false }) {
            val service = ConnectionTestSupport.newService()
            try {
                service.startListening(notify = false)
                fake("pair-off", "Off").connect("127.0.0.1", port)
                waitUntil("Off to attach") { service.connections.any { it.deviceId == "pair-off" } }
                assertTrue(AutoJs6PairingService.getInstance().pending().none { it.deviceId == "pair-off" })
            } finally {
                Disposer.dispose(service)
            }
        }
    }

    /** P2.8 + P2.9: two devices in server mode; only the selected target receives the command; the model and texts follow. */
    fun testOnlyTheSelectedTargetReceivesTheCommand() {
        val service = ConnectionTestSupport.newService()
        try {
            val first = fake("target-1", "Phone A")
            val second = fake("target-2", "Phone B")
            val firstPort = first.listen()
            val secondPort = second.listen()
            service.connect(ConnectionTarget(ConnectionType.SERVER_LAN, Endpoint("127.0.0.1", firstPort))).get()
            service.connect(ConnectionTarget(ConnectionType.SERVER_LAN, Endpoint("127.0.0.1", secondPort))).get()
            waitUntil("both devices to attach") { service.connections.size == 2 }

            assertEquals(2, DeviceEntry.current(service).count { it is DeviceEntry.Connected })
            assertEquals("AutoJs6: 2", AutoJs6StatusBarWidget.text(2, 0))

            val target = AutoJs6TargetDeviceService.getInstance(project)
            target.select(service.connections.first { it.deviceId == "target-1" })
            val receivers = target.targets(service.connections)
            assertEquals(listOf("target-1"), receivers.map { it.deviceId })
            receivers.forEach { it.send(Message(MessageType.COMMAND, data = JsonObject().apply { addProperty("command", "run") })) }
            first.peers.single().awaitMessage(MessageType.COMMAND)
            Thread.sleep(300)
            assertTrue("the other device got no command", second.peers.single().messages(MessageType.COMMAND).isEmpty())

            target.select(null)
            assertEquals(2, target.targets(service.connections).size)
        } finally {
            AutoJs6TargetDeviceService.getInstance(project).select(null)
            Disposer.dispose(service)
        }
    }
}
