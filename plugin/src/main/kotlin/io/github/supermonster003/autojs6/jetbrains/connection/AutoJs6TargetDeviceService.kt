package io.github.supermonster003.autojs6.jetbrains.connection

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.StoragePathMacros
import com.intellij.openapi.project.Project
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceManagerListener
import io.github.supermonster003.autojs6.devprotocol.connection.DisconnectReason
import io.github.supermonster003.autojs6.devprotocol.message.ByeReason

/**
 * Target of run and save in this project (P2.9, D15): "all devices" (default) or one device, remembered per project in
 * the workspace file. When the selected device disconnects the target falls back to "all devices"; a device that is
 * remembered but not connected yet (IDE start) counts as "all devices" until it connects. P3 sends commands to [targets].
 */
@Service(Service.Level.PROJECT)
@State(name = "AutoJs6TargetDevice", storages = [Storage(StoragePathMacros.WORKSPACE_FILE)])
class AutoJs6TargetDeviceService(private val project: Project) :
    SimplePersistentStateComponent<AutoJs6TargetDeviceService.TargetState>(TargetState()), Disposable {

    class TargetState : BaseState() {
        /** `null` = all devices. */
        var deviceId by string()
        var deviceName by string()
    }

    init {
        watch(AutoJs6DeviceService.getInstance(), this)
    }

    /** Falls back to "all devices" when the selected device leaves [service] (tests attach their own service). */
    fun watch(service: AutoJs6DeviceService, parent: Disposable) {
        service.addListener(object : DeviceManagerListener {
            override fun onDetached(connection: DeviceConnection, reason: DisconnectReason) {
                if (TargetSelection.shouldReset(state.deviceId, connection, reason)) select(null)
            }
        }, parent)
    }

    /** The remembered device id, or `null` for all devices. */
    val selectedDeviceId: String? get() = state.deviceId

    /** The selected device when it is connected. */
    fun selectedConnection(connections: List<DeviceConnection> = AutoJs6DeviceService.getInstance().connections): DeviceConnection? =
        state.deviceId?.let { id -> connections.firstOrNull { it.deviceId == id } }

    /** Devices that run and save act on (D15). Empty when nothing is connected. */
    fun targets(connections: List<DeviceConnection> = AutoJs6DeviceService.getInstance().connections): List<DeviceConnection> =
        TargetSelection.resolve(state.deviceId, connections)

    /** `null` selects "all devices". */
    fun select(connection: DeviceConnection?) {
        state.deviceId = connection?.deviceId
        state.deviceName = connection?.deviceName
        AutoJs6DeviceService.instanceIfCreated()?.fireChanged()
    }

    override fun dispose() = Unit

    companion object {
        @JvmStatic
        fun getInstance(project: Project): AutoJs6TargetDeviceService = project.getService(AutoJs6TargetDeviceService::class.java)
    }
}

/** The selection rules of D15, separate so that they can be tested without connections of a real manager. */
object TargetSelection {

    /** All connected devices for "all devices" (or a selected device that is not connected); otherwise just that one. */
    fun resolve(selectedId: String?, connections: List<DeviceConnection>): List<DeviceConnection> {
        if (selectedId == null) return connections
        val selected = connections.filter { it.deviceId == selectedId }
        return selected.ifEmpty { connections }
    }

    /**
     * Back to "all devices" when the selected device disconnects; not while the IDE shuts down (the choice is kept for
     * the next start) and not when a new connection of the same device replaced the old one.
     */
    fun shouldReset(selectedId: String?, detached: DeviceConnection, reason: DisconnectReason): Boolean =
        shouldResetFor(selectedId, detached.deviceId, reason)

    fun shouldResetFor(selectedId: String?, detachedId: String, reason: DisconnectReason): Boolean {
        if (selectedId == null || detachedId != selectedId) return false
        if (reason is DisconnectReason.Local && reason.reason in setOf(ByeReason.SHUTDOWN, ByeReason.REPLACED)) return false
        return !(reason is DisconnectReason.PeerBye && reason.byeReason == ByeReason.REPLACED)
    }
}
