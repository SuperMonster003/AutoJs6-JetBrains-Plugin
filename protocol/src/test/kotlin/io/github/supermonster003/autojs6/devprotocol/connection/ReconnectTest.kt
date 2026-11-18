package io.github.supermonster003.autojs6.devprotocol.connection

import io.github.supermonster003.autojs6.devprotocol.Harness
import io.github.supermonster003.autojs6.devprotocol.await
import io.github.supermonster003.autojs6.devprotocol.message.ByeReason
import io.github.supermonster003.autojs6.devprotocol.testing.FakeAutoJs6
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.ServerSocket

/** P1.6: backoff, window and attempt limits, retry now, cancel, no reconnect after an explicit close, last connections. */
class ReconnectTest {

    private val harness = Harness()

    @AfterEach
    fun tearDown() = harness.close()

    @Test
    fun backoffDoublesFromOneSecondUpToTheCap() {
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 10_000L, 10_000L), (0..5).map { ReconnectBackoff.delayMillis(it, 10_000) })
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 5_000L), (0..3).map { ReconnectBackoff.delayMillis(it, 5_000) })
        assertEquals(100L, ReconnectBackoff.delayMillis(0, 0), "the cap is at least 100 ms")
        assertEquals(30_000L, ReconnectBackoff.delayMillis(1_000, 30_000), "no overflow for long sessions")
    }

    @Test
    fun reconnectGivesUpOnceAfterTheWindowAndCanBeRestarted() {
        harness.options = harness.options.copy(reconnectTimeoutMillis = 700, reconnectMaxDelayMillis = 150)
        val (fake, target) = harness.serverFake()
        harness.connect(target)
        fake.close()
        await("reconnect failed", 5_000) { harness.events.reconnectFailed.isNotEmpty() }
        val (failedTarget, lastError, attempts) = harness.events.reconnectFailed[0]
        assertEquals(target, failedTarget)
        assertTrue(attempts >= 2, "several attempts ($attempts)")
        assertTrue(lastError.isNotEmpty())
        Thread.sleep(400)
        assertEquals(1, harness.events.reconnectFailed.size, "reported exactly once")
        assertFalse(harness.manager.isReconnecting)

        // The device comes back and the person retries (or the IDE restarts): an immediate session succeeds.
        val again = harness.fake()
        again.listen(target.endpoint.port)
        harness.manager.startReconnect(target, "manual", immediate = true)
        await("reconnected") { harness.events.reconnected.isNotEmpty() }
        assertTrue(harness.manager.connections.single().isAttached)
    }

    @Test
    fun attemptLimitEndsTheSession() {
        harness.options = harness.options.copy(maxReconnectAttempts = 2, reconnectTimeoutMillis = 0, reconnectMaxDelayMillis = 100)
        val port = ServerSocket(0).use { it.localPort }
        harness.manager.startReconnect(ConnectionTarget.lan("127.0.0.1", port), "test", immediate = true)
        await("reconnect failed") { harness.events.reconnectFailed.isNotEmpty() }
        assertEquals(2, harness.events.reconnectFailed[0].third)
        assertEquals(listOf(1, 2), harness.events.reconnecting)
    }

    @Test
    fun cancelStopsFurtherAttempts() {
        harness.options = harness.options.copy(reconnectTimeoutMillis = 0, reconnectMaxDelayMillis = 200)
        val target = ConnectionTarget.lan("127.0.0.1", ServerSocket(0).use { it.localPort })
        harness.manager.startReconnect(target, "test", immediate = true)
        await("first attempt") { harness.events.reconnecting.isNotEmpty() }
        assertEquals(1, harness.manager.reconnectSessions.size)
        harness.manager.cancelReconnect(target.key)
        val attempts = harness.events.reconnecting.size
        Thread.sleep(700)
        assertEquals(attempts, harness.events.reconnecting.size, "no attempt after cancel")
        assertEquals(listOf(target), harness.events.reconnectCancelled)
        assertFalse(harness.manager.isReconnecting)
        assertTrue(harness.events.reconnectFailed.isEmpty())
    }

    @Test
    fun retryNowSkipsTheDelay() {
        harness.options = harness.options.copy(reconnectTimeoutMillis = 0, reconnectMaxDelayMillis = 10_000)
        val port = ServerSocket(0).use { it.localPort }
        val target = ConnectionTarget.lan("127.0.0.1", port)
        harness.manager.startReconnect(target, "test")
        assertEquals(0, harness.manager.reconnectSessions[0].attempts)
        assertTrue(harness.manager.reconnectSessions[0].nextAttemptAt > System.currentTimeMillis() + 500, "first delay is 1 s")
        val fake = harness.fake()
        fake.listen(port)
        assertTrue(harness.manager.retryNow(target.key))
        await("reconnected", 2_000) { harness.events.reconnected.isNotEmpty() }
        assertFalse(harness.manager.retryNow(target.key), "no session left")
    }

    @Test
    fun manualConnectCancelsTheReconnectLoopOfTheSameTarget() {
        harness.options = harness.options.copy(reconnectTimeoutMillis = 0, reconnectMaxDelayMillis = 10_000)
        val port = ServerSocket(0).use { it.localPort }
        val target = ConnectionTarget.lan("127.0.0.1", port)
        harness.manager.startReconnect(target, "test")
        harness.fake().listen(port)
        harness.connect(target)
        assertFalse(harness.manager.isReconnecting)
        assertEquals(listOf(target), harness.events.reconnectCancelled)
    }

    @Test
    fun explicitDisconnectNeverReconnects() {
        val (fake, target) = harness.serverFake()
        val connection = harness.connect(target)
        harness.manager.disconnectAll(ByeReason.USER)
        connection.closeFuture.await()
        Thread.sleep(600)
        assertFalse(harness.manager.isReconnecting)
        assertTrue(harness.events.reconnecting.isEmpty())
        assertEquals(1, fake.peers.size)
        assertTrue(connection.isClosedByUs)
        assertFalse(harness.manager.shouldReconnect(connection, DisconnectReason.PeerClosed), "closed by us")
    }

    @Test
    fun autoReconnectSettingIsHonoured() {
        harness.options = harness.options.copy(autoReconnect = false)
        val (fake, target) = harness.serverFake()
        val connection = harness.connect(target)
        fake.crash()
        connection.closeFuture.await()
        Thread.sleep(400)
        assertFalse(harness.manager.isReconnecting)
    }

    @Test
    fun lastConnectionsAreRecordedAndRestored() {
        val (fake, target) = harness.serverFake()
        harness.connect(target).disconnect(ByeReason.SHUTDOWN)
        await("detached") { harness.manager.connections.isEmpty() }
        assertEquals(listOf(target), harness.store.targets, "shutdown keeps the record")

        val sessions = harness.manager.restoreLastConnections()
        assertEquals(1, sessions.size)
        await("restored") { harness.events.reconnected.isNotEmpty() }
        assertEquals(2, fake.peers.size)

        harness.manager.connections.single().disconnect(ByeReason.USER)
        await("forgotten") { harness.store.targets.isEmpty() }
        assertEquals(listOf(target), harness.store.forgotten)
    }

    @Test
    fun versionRejectionEndsTheReconnectSession() {
        val fake = FakeAutoJs6().apply { behavior.appVersionCode = 3591 }
        try {
            val target = ConnectionTarget.lan("127.0.0.1", fake.listen())
            harness.manager.startReconnect(target, "restore", immediate = true)
            await("given up") { harness.events.reconnectFailed.isNotEmpty() }
            assertEquals(1, harness.events.reconnectFailed[0].third, "no retry after a version rejection")
        } finally {
            fake.close()
        }
    }
}
