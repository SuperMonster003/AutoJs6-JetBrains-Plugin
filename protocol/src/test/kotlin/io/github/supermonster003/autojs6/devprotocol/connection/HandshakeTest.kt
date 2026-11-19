package io.github.supermonster003.autojs6.devprotocol.connection

import io.github.supermonster003.autojs6.devprotocol.ConnectionClosedException
import io.github.supermonster003.autojs6.devprotocol.HandshakeRejectedException
import io.github.supermonster003.autojs6.devprotocol.Harness
import io.github.supermonster003.autojs6.devprotocol.await
import io.github.supermonster003.autojs6.devprotocol.failure
import io.github.supermonster003.autojs6.devprotocol.frame.FrameEncoder
import io.github.supermonster003.autojs6.devprotocol.frame.FrameType
import io.github.supermonster003.autojs6.devprotocol.message.Features
import io.github.supermonster003.autojs6.devprotocol.message.MessageType
import io.github.supermonster003.autojs6.devprotocol.testing.FakeAutoJs6
import io.github.supermonster003.autojs6.devprotocol.testing.FakePeer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** P1.3: the device speaks first, this side answers; timeout, minimum host version, features, QR token and pairing. */
class HandshakeTest {

    private val harness = Harness()

    @AfterEach
    fun tearDown() = harness.close()

    @Test
    fun normalHandshakeInServerMode() {
        val (fake, target) = harness.serverFake()
        val connection = harness.connect(target)
        assertEquals(ConnectionState.ATTACHED, connection.state)
        assertEquals("Fake Device", connection.deviceName)
        assertEquals("fake-1", connection.deviceId)
        assertEquals(6640, connection.device!!.appVersionCode)
        assertEquals(Features.CLIENT - Features.SCRIPT_LIFECYCLE, connection.sharedFeatures, "6.8.0 shares six of the seven features")
        assertFalse(connection.supportsScriptLifecycle, "6.8.0 does not declare script.lifecycle")
        assertTrue(connection.hasFeature(Features.FS_CHUNKED))
        val hello = fake.awaitPeers(1)[0].awaitHellos(1)[0]
        assertEquals("1.1.0", hello.extensionVersion)
        assertEquals(2, hello.protocolVersion)
        assertEquals("jetbrains", hello.client)
        assertEquals("1.0.0", hello.clientVersion)
        assertEquals("IntelliJ IDEA 2024.2.6", hello.ide)
        assertEquals("TEST-PC", hello.name)
        assertEquals("win32", hello.platform)
        assertNull(hello.errorMessage)
        assertFalse(hello.pending)
        // Manager listeners run after the connect future completes (T63); wait for the event, then check it came once.
        await("attached event") { harness.events.log.contains("attached") }
        assertEquals(listOf("attached"), harness.events.log.filter { it == "attached" })
    }

    @Test
    fun featuresAreNegotiatedFromTheDeviceHello() {
        val (_, target) = harness.serverFake { behavior.features = listOf(Features.HEARTBEAT, Features.REQUEST, Features.FS, Features.BYE, "dap", "future.feature") }
        val connection = harness.connect(target)
        assertFalse(connection.hasFeature(Features.FS_CHUNKED))
        assertTrue(connection.hasFeature("dap"), "features this side does not declare are still visible")
        assertEquals(listOf(Features.HEARTBEAT, Features.REQUEST, Features.FS, Features.BYE), connection.sharedFeatures)
    }

    @Test
    fun handshakeTimesOutWhenTheDeviceStaysSilent() {
        harness.options = harness.options.copy(handshakeTimeoutMillis = 300)
        val (_, target) = harness.serverFake { behavior.sendHello = false }
        val error = harness.manager.connect(target).failure()
        assertTrue(error is ConnectionClosedException, "$error")
        assertEquals(DisconnectReason.HandshakeTimeout, (error as ConnectionClosedException).reason)
        assertTrue(harness.manager.connections.isEmpty())
    }

    @Test
    fun slowHelloWithinTheTimeoutIsFine() {
        harness.options = harness.options.copy(handshakeTimeoutMillis = 1_000)
        val (_, target) = harness.serverFake { behavior.helloDelayMillis = 300 }
        assertTrue(harness.connect(target).isAttached)
    }

    @Test
    fun devicesBelowTheReleasedHostAreRejected() {
        for (configure in listOf<FakeAutoJs6.() -> Unit>(
            { behavior.appVersion = "6.7.0"; behavior.appVersionCode = 3591; behavior.protocolVersion = null; behavior.features = null },
            { behavior.appVersion = "6.8.0-alpha5"; behavior.appVersionCode = 6639 },
            { behavior.protocolVersion = 1 },
        )) {
            val (fake, target) = harness.serverFake(configure)
            val error = harness.manager.connect(target).failure()
            assertTrue(error is HandshakeRejectedException, "$error")
            assertEquals(RejectKind.VERSION, (error as HandshakeRejectedException).kind)
            assertTrue(error.message!!.contains("6.8.0 or later"), error.message)
            val peer = fake.awaitPeers(1)[0]
            val hello = peer.awaitHellos(1)[0]
            assertEquals(error.message, hello.errorMessage, "the device is told why")
            peer.awaitClosed()
        }
        assertTrue(harness.manager.connections.isEmpty())
        Thread.sleep(300)
        assertTrue(harness.events.reconnecting.isEmpty(), "a version rejection is never retried")
        assertEquals(3, harness.events.rejected.count { it.first == RejectKind.VERSION })
    }

    /* Incoming devices (AutoJs6 client mode) and pairing (protocol.md 3.1). */

    private class ScriptedPairing : PairingHandler {
        val tokens: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
        val trusted: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
        val remembered: MutableList<String> = CopyOnWriteArrayList()
        val confirmed = AtomicInteger()
        @Volatile var verdict: CompletableFuture<PairingVerdict> = CompletableFuture.completedFuture(PairingVerdict.ALLOW)

        override fun consumeToken(token: String, connection: DeviceConnection): Boolean = tokens.remove(token)
        override fun isTrusted(connection: DeviceConnection): Boolean = connection.deviceId in trusted
        override fun confirm(connection: DeviceConnection): CompletableFuture<PairingVerdict> {
            confirmed.incrementAndGet()
            return verdict
        }

        override fun remember(connection: DeviceConnection) {
            remembered.add(connection.deviceId)
            trusted.add(connection.deviceId)
        }
    }

    private fun incoming(pairing: ScriptedPairing?, configure: FakeAutoJs6.() -> Unit = {}): FakePeer {
        harness.manager.pairing = pairing
        val port = harness.manager.startServer(0, "127.0.0.1")
        return harness.fake(configure).connect("127.0.0.1", port)
    }

    @Test
    fun validQrTokenAttachesAtOnceAndRemembersTheDevice() {
        val pairing = ScriptedPairing().apply { tokens.add("tok-1") }
        val peer = incoming(pairing) { behavior.qrToken = "tok-1"; behavior.deviceId = "dev-a" }
        await("attach") { harness.manager.connections.size == 1 }
        await("final hello") { peer.isAttached }
        assertEquals(0, pairing.confirmed.get())
        assertEquals(listOf("dev-a"), pairing.remembered)
        assertTrue(pairing.tokens.isEmpty(), "the token is burnt")
        assertFalse(peer.sawPending)
        assertEquals(ConnectionType.CLIENT_LAN, harness.manager.connections[0].type)
    }

    @Test
    fun trustedDeviceWithAStaleTokenAttachesWithoutAQuestion() {
        val pairing = ScriptedPairing().apply { trusted.add("dev-c") }
        incoming(pairing) { behavior.qrToken = "stale"; behavior.deviceId = "dev-c" }
        await("attach") { harness.manager.connections.size == 1 }
        assertEquals(0, pairing.confirmed.get())
        assertTrue(pairing.remembered.isEmpty(), "a stale token does not re-remember")
    }

    @Test
    fun unknownDeviceGetsAPendingHelloThenAttachesWhenAllowed() {
        val answer = CompletableFuture<PairingVerdict>()
        val pairing = ScriptedPairing().apply { verdict = answer }
        harness.options = harness.options.copy(handshakeTimeoutMillis = 300)
        val peer = incoming(pairing) { behavior.deviceId = "dev-b" }
        await("pending hello") { peer.sawPending }
        val pendingHello = peer.clientHellos[0]
        assertTrue(pendingHello.pending)
        assertEquals("jetbrains", pendingHello.client, "the pending hello names the client too")
        assertEquals("IntelliJ IDEA 2024.2.6", pendingHello.ide)
        Thread.sleep(500)
        assertTrue(harness.manager.connections.isEmpty(), "not attached while pending")
        assertFalse(peer.isClosed, "the handshake timeout does not apply while the person is asked")
        assertEquals(1, harness.events.awaitingApproval.size)
        assertTrue(peer.messages(MessageType.PING).isEmpty(), "no heartbeat before approval")

        answer.complete(PairingVerdict.TRUST)
        await("attach after approval") { harness.manager.connections.size == 1 }
        await("final hello") { peer.isAttached }
        assertEquals(2, peer.clientHellos.size)
        assertFalse(peer.clientHellos[1].pending)
        assertEquals(listOf("dev-b"), pairing.remembered)
        peer.awaitMessage(MessageType.PING, 2_000)
    }

    @Test
    fun allowOnceDoesNotRemember() {
        val pairing = ScriptedPairing().apply { verdict = CompletableFuture.completedFuture(PairingVerdict.ALLOW) }
        incoming(pairing) { behavior.deviceId = "dev-e" }
        await("attach") { harness.manager.connections.size == 1 }
        assertEquals(1, pairing.confirmed.get())
        assertTrue(pairing.remembered.isEmpty())
    }

    @Test
    fun deniedDeviceGetsAnErrorHelloAndIsClosed() {
        val answer = CompletableFuture<PairingVerdict>()
        val pairing = ScriptedPairing().apply { verdict = answer }
        val peer = incoming(pairing) { behavior.deviceName = "Fake dev-d"; behavior.deviceId = "dev-d" }
        await("pending hello") { peer.sawPending }
        answer.complete(PairingVerdict.DENY)
        peer.awaitClosed()
        assertTrue(peer.rejection!!.contains("denied"), peer.rejection)
        assertTrue(peer.rejection!!.contains("Fake dev-d"))
        assertTrue(harness.manager.connections.isEmpty())
        await("rejected event") { harness.events.rejected.isNotEmpty() }
        assertEquals(RejectKind.PAIRING, harness.events.rejected[0].first)
    }

    @Test
    fun unansweredQuestionCountsAsDeny() {
        harness.options = harness.options.copy(pairingTimeoutMillis = 300)
        val pairing = ScriptedPairing().apply { verdict = CompletableFuture() }
        val peer = incoming(pairing)
        peer.awaitClosed(3_000)
        assertTrue(peer.rejection!!.contains("denied"))
    }

    @Test
    fun deviceWithoutThePairingFeatureIsAskedWithoutAPendingHello() {
        val pairing = ScriptedPairing()
        val peer = incoming(pairing) { behavior.features = listOf(Features.HEARTBEAT, Features.REQUEST, Features.FS, Features.BYE) }
        await("attach") { harness.manager.connections.size == 1 }
        await("hello") { peer.isAttached }
        assertEquals(1, pairing.confirmed.get())
        assertEquals(1, peer.clientHellos.size, "no pending hello for peers that cannot show it")
    }

    @Test
    fun deviceLeavingWhileThePersonIsAskedDoesNotThrow() {
        val answer = CompletableFuture<PairingVerdict>()
        val peer = incoming(ScriptedPairing().apply { verdict = answer })
        await("pending hello") { peer.sawPending }
        peer.crash()
        Thread.sleep(200)
        answer.complete(PairingVerdict.ALLOW)
        Thread.sleep(200)
        assertTrue(harness.manager.connections.isEmpty())
        assertTrue(harness.uncaught.isEmpty(), "${harness.uncaught}")
    }

    @Test
    fun incomingDevicesAreAcceptedWithoutAPairingHandler() {
        val peer = incoming(null) { behavior.qrToken = "ignored" }
        await("attach") { harness.manager.connections.size == 1 }
        await("hello") { peer.isAttached }
    }

    /* Frame errors on a live connection (P1.1). */

    @Test
    fun invalidFrameHeaderClosesTheConnection() {
        harness.options = harness.options.copy(autoReconnect = false)
        val (fake, target) = harness.serverFake()
        val connection = harness.connect(target)
        fake.awaitPeers(1)[0].sendRaw(ByteBuffer.allocate(8).putInt(10).putInt(7).array())
        val reason = connection.closeFuture.await()
        assertTrue(reason is DisconnectReason.ProtocolDesync, "$reason")
        assertTrue(reason.allowsReconnect)
    }

    @Test
    fun nonUtf8JsonFrameIsIgnoredAndTheConnectionStays() {
        val (fake, target) = harness.serverFake()
        val connection = harness.connect(target)
        val peer = fake.awaitPeers(1)[0]
        peer.sendRaw(FrameEncoder.encode(FrameType.JSON, byteArrayOf('{'.code.toByte(), 0xC3.toByte(), '}'.code.toByte())))
        peer.sendRaw(FrameEncoder.encode(FrameType.BYTES, byteArrayOf(1, 2, 3)))
        peer.sendLog("still alive")
        await("log after the bad frame") { harness.events.logs.contains("still alive") }
        assertTrue(connection.isAttached)
    }
}
