package io.github.supermonster003.autojs6.jetbrains.remotefs

import com.google.gson.JsonObject
import com.intellij.openapi.Disposable
import com.intellij.openapi.util.Disposer
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionTarget
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionType
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.connection.Endpoint
import io.github.supermonster003.autojs6.devprotocol.testing.FakeAutoJs6
import io.github.supermonster003.autojs6.devprotocol.testing.FakeBehavior
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6ConnectionStore
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6DeviceService
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport
import java.util.Collections
import java.util.concurrent.TimeUnit

/**
 * Fake AutoJs6 devices for the device file tests (P5): a device service of the test's own, connections in server mode
 * over 127.0.0.1, and the requests each device received.
 */
class RemoteFsTestDevices(parent: Disposable) : Disposable {

    val service: AutoJs6DeviceService = ConnectionTestSupport.newService()
    private val fakes = ArrayList<FakeAutoJs6>()

    /** Requests received by every fake, as `method path`. */
    val requests: MutableList<String> = Collections.synchronizedList(ArrayList())

    init {
        Disposer.register(parent, this)
    }

    fun fake(id: String, name: String, configure: FakeBehavior.() -> Unit = {}): FakeAutoJs6 {
        val fake = FakeAutoJs6(FakeBehavior().apply { deviceId = id; deviceName = name; configure() })
        val previous = fake.behavior.requestHook
        fake.behavior.requestHook = { method: String, params: JsonObject ->
            requests.add(method + " " + (params.get("path")?.asString ?: ""))
            previous?.invoke(method, params)
        }
        fakes.add(fake)
        return fake
    }

    /** Connects to [fake] (listening on a free port the first time) and waits until it is attached. */
    fun connect(fake: FakeAutoJs6): DeviceConnection {
        val port = if (fake.port != 0) fake.port else fake.listen()
        val connection = service.connect(ConnectionTarget(ConnectionType.SERVER_LAN, Endpoint("127.0.0.1", port))).get(10, TimeUnit.SECONDS)
        ConnectionTestSupport.waitUntil("${fake.behavior.deviceId} to attach") { connection.isAttached }
        return connection
    }

    fun listRequests(path: String): Int = synchronized(requests) { requests.count { it == "fs.list $path" } }

    override fun dispose() {
        fakes.forEach { it.close() }
        Disposer.dispose(service)
        // Connections to the fakes are remembered for restoring; later tests must not try them.
        val store = AutoJs6ConnectionStore.getInstance()
        store.load().forEach { store.forget(it) }
    }
}
