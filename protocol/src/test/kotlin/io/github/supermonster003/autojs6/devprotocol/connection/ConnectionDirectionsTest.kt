package io.github.supermonster003.autojs6.devprotocol.connection

import com.google.gson.JsonObject
import io.github.supermonster003.autojs6.devprotocol.AlreadyConnectedException
import io.github.supermonster003.autojs6.devprotocol.DeviceConnectException
import io.github.supermonster003.autojs6.devprotocol.Harness
import io.github.supermonster003.autojs6.devprotocol.PortInUseException
import io.github.supermonster003.autojs6.devprotocol.await
import io.github.supermonster003.autojs6.devprotocol.command.ScriptPayload
import io.github.supermonster003.autojs6.devprotocol.command.run
import io.github.supermonster003.autojs6.devprotocol.failure
import io.github.supermonster003.autojs6.devprotocol.message.ByeReason
import io.github.supermonster003.autojs6.devprotocol.message.MessageType
import io.github.supermonster003.autojs6.devprotocol.request.DeviceRequests
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.IOException
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList

/** P1.5: both directions, addresses (IP, host name, custom port, IPv6), timeouts, port in use, lifecycle events. */
class ConnectionDirectionsTest {

    private val harness = Harness()

    @AfterEach
    fun tearDown() = harness.close()

    @Test
    fun completeSessionWhenTheIdeConnectsToTheDevice() {
        val (fake, target) = harness.serverFake()
        val connection = harness.connect(target)
        val peer = fake.peers[0]
        val events = CopyOnWriteArrayList<String>()
        connection.addListener(object : ConnectionListener {
            override fun onLog(connection: DeviceConnection, line: String) { events.add("log:$line") }
            override fun onCommand(connection: DeviceConnection, data: JsonObject) { events.add("command") }
            override fun onDisconnected(connection: DeviceConnection, reason: DisconnectReason) { events.add("disconnected") }
        })
        assertEquals(ConnectionType.SERVER_LAN, connection.type)
        assertEquals(target, connection.target)
        assertEquals("127.0.0.1", connection.remoteAddress)

        assertTrue(connection.run(ScriptPayload("D:\\demo\\main.js", "main.js", "log(1)")))
        assertEquals("run", peer.awaitMessage(MessageType.COMMAND).dataObject["command"].asString)
        peer.sendLog("1")
        peer.sendCommand(JsonObject().apply { addProperty(" cmd ", "run") })
        assertEquals("Fake Device", DeviceRequests(connection).sysInfo().await().deviceName)
        await("log and command") { events.contains("log:1") && events.contains("command") }
        // The manager's listeners get the same events on their own dispatch; wait for them too (T63).
        await("manager log and command") { harness.events.logs.isNotEmpty() && harness.events.commands.isNotEmpty() }
        assertEquals(listOf("1"), harness.events.logs)
        assertEquals(1, harness.events.commands.size)

        connection.disconnect()
        connection.closeFuture.await()
        await("disconnected last") { events.lastOrNull() == "disconnected" }
        assertEquals(1, events.count { it == "disconnected" })
        assertFalse(connection.run(ScriptPayload("x", "x.js", "")), "nothing is sent after close")
        await("manager detached") { harness.events.log.lastOrNull()?.startsWith("detached") == true }
        assertTrue(harness.manager.connections.isEmpty())
    }

    @Test
    fun completeSessionWhenTheDeviceConnectsToTheIde() {
        val port = harness.manager.startServer(0, "127.0.0.1")
        assertTrue(harness.manager.isListening)
        assertEquals(port, harness.manager.listeningPort)
        val peer = harness.fake { behavior.deviceId = "incoming-1" }.connect("127.0.0.1", port)
        await("attached") { harness.manager.connections.size == 1 }
        val connection = harness.manager.connections[0]
        assertEquals(ConnectionType.CLIENT_LAN, connection.type)
        assertNull(connection.target)
        assertEquals("incoming-1", connection.deviceId)
        await("final hello") { peer.isAttached }
        peer.sendLog("from client mode")
        assertEquals("/storage/emulated/0/Scripts", DeviceRequests(connection).roots().await().workingDir)
        await("log") { harness.events.logs.contains("from client mode") }
        peer.sendBye("user")
        assertEquals(DisconnectReason.PeerBye("user"), connection.closeFuture.await())
        Thread.sleep(300)
        assertFalse(harness.manager.isReconnecting, "incoming connections are never reconnected by this side")
        assertTrue(harness.store.targets.isEmpty())
    }

    @Test
    fun hostNameCustomPortAndIpv6() {
        val (_, byName) = harness.serverFake()
        val viaName = harness.connect(ConnectionTarget.lan("localhost", byName.endpoint.port))
        assertTrue(viaName.isAttached)

        val ipv6 = try {
            InetAddress.getByName("::1") as Inet6Address
        } catch (e: Exception) {
            null
        }
        val fake6 = harness.fake()
        val port6 = try {
            fake6.listen(0, "::1")
        } catch (e: Exception) {
            0
        }
        assumeTrue(ipv6 != null && port6 > 0, "IPv6 loopback not available")
        val parsed = Endpoint.parse("[::1]:$port6", 7347)!!
        assertEquals("::1", parsed.host)
        val connection = harness.connect(ConnectionTarget(ConnectionType.SERVER_LAN, parsed))
        assertTrue(connection.isAttached)
        assertEquals("lan:[::1]:$port6", connection.target!!.key)
    }

    @Test
    fun refusedAndUnknownTargetsFailWithTypedErrors() {
        val free = ServerSocket(0).use { it.localPort }
        val refused = harness.manager.connect(ConnectionTarget.lan("127.0.0.1", free)).failure()
        assertTrue(refused is DeviceConnectException, "$refused")

        val unknown = harness.manager.connect(ConnectionTarget.lan("no-such-host.invalid", 7347)).failure()
        assertTrue(unknown is DeviceConnectException, "$unknown")

        assertTrue(harness.manager.connections.isEmpty())
        assertTrue(harness.uncaught.isEmpty(), "${harness.uncaught}")
    }

    @Test
    fun connectTimeoutAppliesWhenTheListenerCannotAcceptAnotherConnection() {
        val loopback = InetAddress.getByName("127.0.0.1")
        harness.options = harness.options.copy(connectTimeoutMillis = 300)
        ServerSocket(0, 1, loopback).use { listener ->
            val address = InetSocketAddress(loopback, listener.localPort)
            val clients = mutableListOf<Socket>()
            try {
                // Keep the accept queue full. Its effective length depends on the OS.
                while (true) {
                    check(clients.size < 32) { "Could not fill the loopback listen backlog" }
                    val socket = Socket()
                    clients += socket
                    try {
                        socket.connect(address, 300)
                    } catch (_: IOException) {
                        break
                    }
                }
                val started = System.nanoTime()
                val failure = harness.manager.connect(ConnectionTarget.lan(loopback.hostAddress, listener.localPort)).failure(5_000)
                assertTrue(failure is DeviceConnectException, "$failure")
                assertTrue((System.nanoTime() - started) / 1_000_000 < 3_000, "the connect timeout applies")
            } finally {
                clients.forEach { it.close() }
            }
        }
        assertTrue(harness.manager.connections.isEmpty())
        assertTrue(harness.uncaught.isEmpty(), "${harness.uncaught}")
    }

    @Test
    fun portInUseIsATypedErrorWithoutUncaughtExceptions() {
        val uncaught = CopyOnWriteArrayList<Throwable>()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught.add(e) }
        try {
            ServerSocket().use { taken ->
                taken.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0))
                val error = runCatching { harness.manager.startServer(taken.localPort, "127.0.0.1") }.exceptionOrNull()
                assertTrue(error is PortInUseException, "$error")
                assertEquals(taken.localPort, (error as PortInUseException).port)
                assertFalse(harness.manager.isListening)
            }
            // The manager still works afterwards.
            val port = harness.manager.startServer(0, "127.0.0.1")
            assertEquals(port, harness.manager.startServer(port, "127.0.0.1"), "starting again on the same port is a no-op")
            harness.manager.stopServer()
            assertFalse(harness.manager.isListening)
            Thread.sleep(100)
            assertTrue(uncaught.isEmpty(), "$uncaught")
            assertTrue(harness.uncaught.isEmpty(), "${harness.uncaught}")
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previous)
        }
    }

    @Test
    fun aConnectedTargetCannotBeConnectedTwice() {
        val (_, target) = harness.serverFake()
        val first = harness.connect(target)
        val error = harness.manager.connect(target).failure()
        assertTrue(error is AlreadyConnectedException, "$error")
        assertEquals(first, harness.manager.findByTarget(target))
        assertEquals(first, harness.manager.findByDeviceId("fake-1"))
    }

    @Test
    fun adbTargetsArePreparedAndCleanedUp() {
        val fake = harness.fake()
        val port = fake.listen()
        val prepared = CopyOnWriteArrayList<String>()
        val cleaned = CopyOnWriteArrayList<Endpoint>()
        val adbHarness = Harness(hooks = object : TargetHooks {
            override fun prepare(target: ConnectionTarget): Endpoint {
                prepared.add(target.adbSerial!!)
                return Endpoint("127.0.0.1", port)
            }

            override fun cleanup(target: ConnectionTarget, endpoint: Endpoint) {
                cleaned.add(endpoint)
            }
        })
        adbHarness.use {
            val connection = it.connect(ConnectionTarget.adb("SERIAL1", "Pixel 8"))
            assertEquals(ConnectionType.SERVER_ADB, connection.type)
            assertEquals(port, connection.endpoint!!.port)
            assertEquals("adb:SERIAL1", connection.target!!.key)
            assertEquals("Pixel 8 (ADB SERIAL1)", connection.target!!.describe())
            assertTrue(connection.toString().contains("ADB SERIAL1"))
            connection.disconnect(ByeReason.USER)
            connection.closeFuture.await()
            await("cleanup") { cleaned.isNotEmpty() }
            assertEquals(listOf("SERIAL1"), prepared)
            assertEquals(Endpoint("127.0.0.1", port), cleaned[0])
        }
    }

    @Test
    fun endpointParsing() {
        assertEquals(Endpoint("192.168.1.2", 7347), Endpoint.parse("192.168.1.2", 7347))
        assertEquals(Endpoint("192.168.1.2", 9000), Endpoint.parse(" 192.168.1.2:9000 ", 7347))
        assertEquals(Endpoint("phone.local", 7347), Endpoint.parse("phone.local", 7347))
        assertEquals(Endpoint("my-phone.lan", 1234), Endpoint.parse("my-phone.lan:1234", 7347))
        assertEquals(Endpoint("fe80::1", 8000), Endpoint.parse("[fe80::1]:8000", 7347))
        assertEquals(Endpoint("fe80::1", 7347), Endpoint.parse("fe80::1", 7347))
        assertEquals(Endpoint("fe80::1", 7347), Endpoint.parse("[fe80::1]", 7347))
        assertNull(Endpoint.parse("999.1.1.1", 7347))
        assertNull(Endpoint.parse("bad host", 7347))
        assertNull(Endpoint.parse("1.2.3.4:99999", 7347))
        assertNull(Endpoint.parse("1.2.3.4:0", 7347))
        assertNull(Endpoint.parse("[fe80::1", 7347))
        assertNull(Endpoint.parse("", 7347))
        assertTrue(Endpoint.isValidHostname("a.b-c.d"))
        assertFalse(Endpoint.isValidHostname("-bad"))
        assertEquals("[fe80::1]:8000", Endpoint("fe80::1", 8000).toString())
    }
}
