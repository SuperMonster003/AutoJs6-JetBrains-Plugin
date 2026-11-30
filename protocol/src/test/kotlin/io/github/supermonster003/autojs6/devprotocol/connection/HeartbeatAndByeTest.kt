package io.github.supermonster003.autojs6.devprotocol.connection

import io.github.supermonster003.autojs6.devprotocol.Harness
import io.github.supermonster003.autojs6.devprotocol.await
import io.github.supermonster003.autojs6.devprotocol.frame.FrameEncoder
import io.github.supermonster003.autojs6.devprotocol.frame.FrameType
import io.github.supermonster003.autojs6.devprotocol.message.ByeReason
import io.github.supermonster003.autojs6.devprotocol.message.MessageCodec
import io.github.supermonster003.autojs6.devprotocol.message.MessageType
import io.github.supermonster003.autojs6.devprotocol.message.Messages
import io.github.supermonster003.autojs6.devprotocol.testing.FakeAutoJs6
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** P1.4: heartbeat, `bye` in both directions, unexpected versus announced closes, one connection per device. */
class HeartbeatAndByeTest {

    private val harness = Harness()

    @AfterEach
    fun tearDown() = harness.close()

    @Test
    fun silentPeerIsDroppedByTheHeartbeatAndReconnected() {
        val (fake, target) = harness.serverFake()
        val connection = harness.connect(target)
        fake.behavior.answerPings = false
        val reason = connection.closeFuture.await()
        assertEquals(DisconnectReason.HeartbeatTimeout, reason)
        assertFalse(reason.isIntentional)
        assertTrue(connection.pingsSent >= 1, "a ping went out before the timeout")
        await("reconnect session") { harness.events.reconnecting.isNotEmpty() || harness.events.reconnected.isNotEmpty() }
        fake.behavior.answerPings = true
        await("reconnected") { harness.events.reconnected.isNotEmpty() }
        assertEquals(1, harness.manager.connections.size)
        assertTrue(fake.peers.size >= 2)
    }

    @Test
    fun answeredPingsKeepTheConnection() {
        val (fake, target) = harness.serverFake()
        val connection = harness.connect(target)
        Thread.sleep(1_000)
        assertTrue(connection.isAttached)
        assertTrue(connection.pingsSent >= 2, "pings are sent while idle (${connection.pingsSent})")
        assertTrue(fake.peers[0].messages(MessageType.PING).size >= 2)
    }

    @Test
    fun idleConnectionSurvivesManyHeartbeats() {
        // Regression: a pong that arrived before the ping's timer was armed used to be missed (about 4 runs in 5).
        val (fake, target) = harness.serverFake()
        val connection = harness.connect(target)
        Thread.sleep(3_000)
        assertTrue(connection.isAttached, "${connection.closeFuture.getNow(null)}")
        assertTrue(connection.pingsSent >= 8, "pings while idle (${connection.pingsSent})")
        assertTrue(fake.peers[0].messages(MessageType.PING).size >= 8, "the device saw the pings")
    }

    @Test
    fun anyInboundMessageCountsAsLiveness() {
        val (fake, target) = harness.serverFake { behavior.answerPings = false }
        val connection = harness.connect(target)
        val peer = fake.peers[0]
        val logger = Thread {
            repeat(20) {
                peer.sendLog("tick $it")
                Thread.sleep(60)
            }
        }
        logger.start()
        logger.join()
        assertTrue(connection.isAttached, "a device that keeps logging is alive even without pongs")
    }

    @Test
    fun aLargeFrameInTransitCountsAsLiveness() {
        // Every inbound byte counts, not only whole frames: this one takes 2 s, the connection would be gone after 1.1 s.
        harness.options = harness.options.copy(heartbeatIntervalMillis = 200, heartbeatTimeoutMillis = 700)
        val (fake, target) = harness.serverFake { behavior.answerPings = false }
        val connection = harness.connect(target)
        val line = "x".repeat(20_000)
        val frame = FrameEncoder.encode(FrameType.JSON, MessageCodec.encode(Messages.log(line)))
        for (piece in frame.toList().chunked(frame.size / 20 + 1)) {
            assertTrue(fake.peers[0].sendRaw(piece.toByteArray()), "closed in the middle of the frame: ${connection.closeFuture.getNow(null)}")
            Thread.sleep(100)
        }
        assertTrue(connection.isAttached, "${connection.closeFuture.getNow(null)}")
        await("the line of the frame") { harness.events.logs == listOf(line) }
    }

    @Test
    fun aDeviceThatKeepsReadingALargeFrameIsNotDropped() {
        // 3-Probe Q239: the ping waits behind the frame, whose transfer (6 s) takes a multiple of interval + timeout. The send
        // buffer must be small as well: what Linux keeps in there by itself (1 to 2 MiB) takes longer than the timeout here.
        val (fake, connection) = slowLink(readPauseMillis = 100, timeoutMillis = 1_500)
        val frame = ByteArray(4 * 1024 * 1024)
        assertTrue(connection.sendBytes(frame))
        await("the frame at the device", 60_000) { fake.peers[0].receivedBytes.isNotEmpty() || !connection.isOpen }
        assertTrue(connection.isAttached, "${connection.closeFuture.getNow(null)}")
        assertEquals(frame.size, fake.peers[0].receivedBytes.single().size)
        assertTrue(connection.pingsSent >= 1, "a ping waited behind the frame")
        Thread.sleep(2_500)
        assertTrue(connection.isAttached, "the pings after the frame are answered: ${connection.closeFuture.getNow(null)}")
        assertTrue(fake.peers[0].messages(MessageType.PING).isNotEmpty())
    }

    @Test
    fun aDeviceThatStopsReadingALargeFrameIsDropped() {
        val (fake, connection) = slowLink(readPauseMillis = 60_000, timeoutMillis = 700)
        val started = System.nanoTime()
        assertTrue(connection.sendBytes(ByteArray(16 * 1024 * 1024)))
        assertEquals(DisconnectReason.HeartbeatTimeout, connection.closeFuture.await(10_000))
        val millis = (System.nanoTime() - started) / 1_000_000
        assertTrue(millis < 5_000, "dropped after interval + timeout, not later ($millis ms)")
        assertTrue(fake.peers[0].receivedBytes.isEmpty())
    }

    @Test
    fun outgoingTrafficDoesNotHideASilentDevice() {
        harness.options = harness.options.copy(autoReconnect = false)
        val (_, target) = harness.serverFake { behavior.answerPings = false }
        val connection = harness.connect(target)
        // Nothing comes back for these, and all of them fit into the socket's buffers.
        val deadline = System.nanoTime() + 5_000_000_000L
        while (connection.isOpen && System.nanoTime() < deadline) {
            connection.send(Messages.log("from the IDE"))
            Thread.sleep(20)
        }
        assertFalse(connection.isOpen, "dropped while the messages went out")
        assertEquals(DisconnectReason.HeartbeatTimeout, connection.closeFuture.await(1_000))
    }

    /** A connection to a device on a slow link: one read of at most 64 KiB, then a pause. */
    private fun slowLink(readPauseMillis: Long, timeoutMillis: Long): Pair<FakeAutoJs6, DeviceConnection> {
        harness.options = harness.options.copy(heartbeatIntervalMillis = 200, heartbeatTimeoutMillis = timeoutMillis, autoReconnect = false)
        val fake = harness.fake()
        val port = fake.listen(receiveBufferSize = 64 * 1024)
        val connection = harness.connect(ConnectionTarget.lan("127.0.0.1", port))
        fake.behavior.readPauseMillis = readPauseMillis
        return fake to connection
    }

    @Test
    fun userDisconnectSendsByeAndNeverReconnects() {
        val (fake, target) = harness.serverFake()
        val connection = harness.connect(target)
        assertEquals(1, harness.store.targets.size, "outgoing connections are recorded")
        connection.disconnect(ByeReason.USER)
        assertEquals(DisconnectReason.Local(ByeReason.USER), connection.closeFuture.await())
        val bye = fake.peers[0].awaitMessage(MessageType.BYE)
        assertEquals("user", bye.dataObject["reason"].asString)
        Thread.sleep(500)
        assertFalse(harness.manager.isReconnecting)
        assertEquals(1, fake.peers.size, "no reconnect attempt")
        assertTrue(harness.store.targets.isEmpty(), "an explicit disconnect is not restored on startup")
    }

    @Test
    fun byeUserFromTheDeviceSuppressesReconnect() {
        val (fake, target) = harness.serverFake()
        val connection = harness.connect(target)
        fake.peers[0].sendBye("user")
        val reason = connection.closeFuture.await()
        assertEquals(DisconnectReason.PeerBye("user"), reason)
        assertTrue(reason.isIntentional)
        assertEquals("user", connection.peerByeReason)
        assertFalse(harness.manager.shouldReconnect(connection, reason))
        Thread.sleep(400)
        assertFalse(harness.manager.isReconnecting)
        assertTrue(harness.store.targets.isEmpty())
    }

    @Test
    fun byeShutdownOrRestartFromTheDeviceAllowsReconnect() {
        for (wire in listOf("shutdown", "restart")) {
            val (fake, target) = harness.serverFake()
            val connection = harness.connect(target)
            fake.peers[0].sendBye(wire)
            val reason = connection.closeFuture.await()
            assertEquals(DisconnectReason.PeerBye(wire), reason)
            assertTrue(reason.allowsReconnect)
            await("reconnected after bye($wire)") { harness.events.reconnected.any { it.target?.key == target.key } }
            assertEquals(1, harness.store.targets.count { it.key == target.key }, "still restorable")
            harness.manager.findByTarget(target)!!.disconnect()
        }
    }

    @Test
    fun crashWithoutByeIsUnexpected() {
        harness.options = harness.options.copy(autoReconnect = false)
        val (fake, target) = harness.serverFake()
        val connection = harness.connect(target)
        fake.crash()
        val reason = connection.closeFuture.await()
        assertTrue(reason == DisconnectReason.PeerClosed || reason is DisconnectReason.SocketError, "$reason")
        assertFalse(reason.isIntentional)
        assertTrue(reason.allowsReconnect)
        assertFalse(harness.manager.isReconnecting, "autoReconnect off")
    }

    @Test
    fun disconnectAllWithShutdownKeepsThePeerFreeToReconnect() {
        val (fake, target) = harness.serverFake()
        harness.connect(target)
        harness.manager.disconnectAll(ByeReason.SHUTDOWN)
        assertEquals("shutdown", fake.peers[0].awaitMessage(MessageType.BYE).dataObject["reason"].asString)
        await("detached") { harness.manager.connections.isEmpty() }
        assertFalse(harness.manager.isReconnecting)
        assertEquals(1, harness.store.targets.size, "restored on the next start")
    }

    @Test
    fun newConnectionOfTheSameDeviceReplacesTheOldOne() {
        val port = harness.manager.startServer(0, "127.0.0.1")
        val fake = harness.fake { behavior.deviceId = "same-device" }
        val first = fake.connect("127.0.0.1", port)
        await("first attached") { harness.manager.connections.size == 1 }
        val old = harness.manager.connections[0]
        val second = fake.connect("127.0.0.1", port)
        await("second attached") { harness.events.attached.size == 2 }
        await("old detached") { old.state == ConnectionState.CLOSED }
        assertEquals("replaced", first.awaitMessage(MessageType.BYE).dataObject["reason"].asString)
        assertEquals(1, harness.manager.connections.size)
        assertSame(harness.events.attached[1], harness.manager.connections[0])
        assertFalse(second.isClosed)
        assertEquals(DisconnectReason.Local(ByeReason.REPLACED), old.closeFuture.await())
    }

    @Test
    fun heartbeatCanBeDisabled() {
        harness.options = harness.options.copy(heartbeatIntervalMillis = 0)
        val (fake, target) = harness.serverFake { behavior.answerPings = false }
        val connection = harness.connect(target)
        Thread.sleep(600)
        assertTrue(connection.isAttached)
        assertEquals(0, connection.pingsSent)
        assertTrue(fake.peers[0].messages(MessageType.PING).isEmpty())
    }
}
