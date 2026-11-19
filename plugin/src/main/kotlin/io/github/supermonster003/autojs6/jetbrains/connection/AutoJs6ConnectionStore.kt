package io.github.supermonster003.autojs6.jetbrains.connection

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.RoamingType
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.util.xmlb.annotations.Tag
import io.github.supermonster003.autojs6.devprotocol.ProtocolDefaults
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionTarget
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionType
import io.github.supermonster003.autojs6.devprotocol.connection.Endpoint
import io.github.supermonster003.autojs6.devprotocol.connection.LastConnectionStore

/**
 * Connection data kept between IDE sessions (T15, VSCode extension `globalState`): connections this IDE opened (restored
 * on startup, P2.3), the address history of the LAN connect dialog, trusted devices (P2.7) and the QR code size (P2.6).
 * Machine specific, so not roamed. Every accessor is synchronized: the protocol calls [LastConnectionStore] on its
 * worker threads.
 */
@Service(Service.Level.APP)
@State(name = "AutoJs6Connections", storages = [Storage(value = "autojs6.connections.xml", roamingType = RoamingType.DISABLED)])
class AutoJs6ConnectionStore : SimplePersistentStateComponent<AutoJs6ConnectionStore.StoreState>(StoreState()), LastConnectionStore {

    class StoreState : BaseState() {
        var targets by list<SavedTarget>()
        var history by list<HistoryEntry>()
        var trusted by list<TrustedDevice>()
        var qrCodeSize by property(DEFAULT_QR_SIZE)
    }

    @Tag("target")
    class SavedTarget : BaseState() {
        /** [ConnectionType.SERVER_LAN] or [ConnectionType.SERVER_ADB]. */
        var type by string()
        var host by string()
        var port by property(0)
        var adbSerial by string()
        var label by string()
        var time by property(0L)

        fun toTarget(): ConnectionTarget? = when (type) {
            ConnectionType.SERVER_ADB.name -> adbSerial?.takeIf { it.isNotBlank() }?.let { ConnectionTarget.adb(it, label) }
            ConnectionType.SERVER_LAN.name -> host?.takeIf { it.isNotBlank() && port in 1..65535 }?.let { ConnectionTarget(ConnectionType.SERVER_LAN, Endpoint(it, port)) }
            else -> null
        }
    }

    @Tag("address")
    class HistoryEntry : BaseState() {
        /** `host` or `host:port` as typed (IPv6 in brackets). */
        var address by string()
        var time by property(0L)
    }

    @Tag("device")
    class TrustedDevice : BaseState() {
        var id by string()
        var name by string()
        var time by property(0L)
    }

    /* Restorable connections (LastConnectionStore, P1.6 / P2.3). */

    override fun load(): List<ConnectionTarget> = synchronized(this) { state.targets.mapNotNull { it.toTarget() } }

    override fun remember(target: ConnectionTarget) {
        if (target.type == ConnectionType.CLIENT_LAN) return
        synchronized(this) {
            val list = state.targets.filterNot { it.toTarget()?.key == target.key }.toMutableList()
            list.add(0, SavedTarget().apply {
                type = target.type.name
                if (target.type == ConnectionType.SERVER_ADB) {
                    host = "127.0.0.1"
                    port = 0
                    adbSerial = target.adbSerial
                    label = target.label
                } else {
                    host = target.endpoint.host
                    port = target.endpoint.port
                }
                time = System.currentTimeMillis()
            })
            state.targets = copy(list.take(MAX_TARGETS))
        }
    }

    override fun forget(target: ConnectionTarget) {
        synchronized(this) {
            val list = state.targets.filterNot { it.toTarget()?.key == target.key }
            if (list.size != state.targets.size) state.targets = copy(list)
        }
    }

    /* Address history of the LAN connect dialog (VSCode extension `rememberIp`). */

    fun history(): List<Pair<String, Long>> = synchronized(this) {
        state.history.mapNotNull { entry -> entry.address?.takeIf { it.isNotBlank() }?.let { it to entry.time } }
    }

    /** Records [address] (`host` or `host:port`, the default device port left out) at the top. */
    fun rememberAddress(address: String) {
        val value = address.trim()
        if (value.isEmpty() || value in BLOCKED_ADDRESSES) return
        synchronized(this) {
            val list = state.history.filterNot { it.address.equals(value, ignoreCase = true) }.toMutableList()
            list.add(0, HistoryEntry().apply { this.address = value; time = System.currentTimeMillis() })
            state.history = copy(list.take(MAX_HISTORY))
        }
    }

    fun clearHistory(): Int = synchronized(this) {
        val count = state.history.size
        state.history = copy(emptyList())
        count
    }

    /* Trusted devices (P2.7). */

    fun trustedDevices(): List<TrustedDevice> = synchronized(this) { state.trusted.sortedByDescending { it.time } }

    fun isTrusted(deviceId: String): Boolean = deviceId.isNotEmpty() && synchronized(this) { state.trusted.any { it.id == deviceId } }

    fun trust(deviceId: String, name: String) {
        if (deviceId.isEmpty()) return
        synchronized(this) {
            val list = state.trusted.filterNot { it.id == deviceId }.toMutableList()
            list.add(TrustedDevice().apply { id = deviceId; this.name = name; time = System.currentTimeMillis() })
            state.trusted = copy(list)
        }
    }

    fun untrust(deviceIds: Collection<String>): Int = synchronized(this) {
        val list = state.trusted.filterNot { it.id in deviceIds }
        val removed = state.trusted.size - list.size
        if (removed > 0) state.trusted = copy(list)
        removed
    }

    /* QR code size (P2.6). */

    var qrCodeSize: Int
        get() = synchronized(this) { state.qrCodeSize.coerceIn(MIN_QR_SIZE, MAX_QR_SIZE) }
        set(value) = synchronized(this) { state.qrCodeSize = value.coerceIn(MIN_QR_SIZE, MAX_QR_SIZE) }

    /**
     * A new list for a `list()` property: assigning it through the property setter replaces the content and counts the
     * modification, so the store is saved (BaseState's own counter method is internal API).
     */
    private fun <T> copy(items: List<T>): MutableList<T> = items.toMutableList()

    companion object {
        const val DEFAULT_QR_SIZE: Int = 320
        const val MIN_QR_SIZE: Int = 200
        const val MAX_QR_SIZE: Int = 900
        private const val MAX_TARGETS = 20
        private const val MAX_HISTORY = 50
        private val BLOCKED_ADDRESSES = setOf("127.0.0.1", "0.0.0.0", "localhost", "::1")

        /** The history keeps `host` for the default port and `host:port` otherwise. */
        fun historyAddress(endpoint: Endpoint): String =
            if (endpoint.port == ProtocolDefaults.DEVICE_PORT) (if (endpoint.host.contains(':')) "[${endpoint.host}]" else endpoint.host) else endpoint.toString()

        @JvmStatic
        fun getInstance(): AutoJs6ConnectionStore = ApplicationManager.getApplication().getService(AutoJs6ConnectionStore::class.java)
    }
}
