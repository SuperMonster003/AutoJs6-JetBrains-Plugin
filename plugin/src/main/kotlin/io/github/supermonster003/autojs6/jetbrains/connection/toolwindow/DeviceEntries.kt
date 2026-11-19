package io.github.supermonster003.autojs6.jetbrains.connection.toolwindow

import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionType
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.connection.ReconnectSession
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6DeviceService
import java.text.DateFormat
import java.util.Date

/**
 * Rows of the device list (P2.8) and of the status bar popup: connected devices (oldest first), incoming devices waiting
 * for an answer (P2.7), reconnect loops of targets that are not connected. Pure data, so the platform tests can check it.
 */
sealed class DeviceEntry {
    abstract val key: String

    data class Connected(val connection: DeviceConnection) : DeviceEntry() {
        override val key: String get() = "device:${connection.deviceId}"
    }

    data class AwaitingApproval(val connection: DeviceConnection) : DeviceEntry() {
        override val key: String get() = "pending:${connection.id}"
    }

    data class Reconnecting(val session: ReconnectSession) : DeviceEntry() {
        override val key: String get() = "reconnect:${session.target.key}"
    }

    companion object {
        fun build(connections: List<DeviceConnection>, pending: List<DeviceConnection>, sessions: List<ReconnectSession>): List<DeviceEntry> {
            val connectedTargets = connections.mapNotNull { it.target?.key }.toSet()
            return connections.map { Connected(it) } +
                pending.map { AwaitingApproval(it) } +
                sessions.filterNot { it.target.key in connectedTargets }.map { Reconnecting(it) }
        }

        fun current(service: AutoJs6DeviceService): List<DeviceEntry> =
            build(service.connections, service.awaitingApproval, service.manager.reconnectSessions)

        /** "LAN, device connected", "LAN", "ADB" (how the connection was made, D6). */
        fun connectionKind(connection: DeviceConnection): String = when (connection.type) {
            ConnectionType.CLIENT_LAN -> AutoJs6Bundle.message("connection.kind.client.lan")
            ConnectionType.SERVER_LAN -> AutoJs6Bundle.message("connection.kind.server.lan")
            ConnectionType.SERVER_ADB -> AutoJs6Bundle.message("connection.kind.adb")
        }

        /** Second part of a row: "192.168.1.5 | LAN | AutoJs6 6.8.0 | protocol v2". */
        fun details(connection: DeviceConnection): String {
            val device = connection.device
            val address = if (connection.type == ConnectionType.SERVER_ADB) connection.target?.adbSerial ?: connection.remoteAddress else connection.remoteAddress
            return listOfNotNull(
                address,
                connectionKind(connection),
                device?.appVersion?.takeIf { it.isNotEmpty() }?.let { "AutoJs6 $it" },
                device?.let { AutoJs6Bundle.message("connection.protocol.version", it.protocolVersion) },
            ).joinToString("  |  ")
        }

        /** Multi-line tooltip with the device id, versions and the connection time. */
        fun tooltip(connection: DeviceConnection): String {
            val device = connection.device
            val lines = listOfNotNull(
                AutoJs6Bundle.message("connection.tooltip.device", connection.deviceName),
                AutoJs6Bundle.message("connection.tooltip.id", connection.deviceId),
                device?.let { AutoJs6Bundle.message("connection.tooltip.version", it.appVersion.ifEmpty { "?" }, it.appVersionCode) },
                device?.let { AutoJs6Bundle.message("connection.tooltip.protocol", it.protocolVersion) },
                AutoJs6Bundle.message("connection.tooltip.kind", connectionKind(connection)),
                AutoJs6Bundle.message("connection.tooltip.since", DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date(connection.connectedAt))),
            )
            return "<html>" + lines.joinToString("<br>") { com.intellij.openapi.util.text.StringUtil.escapeXmlEntities(it) } + "</html>"
        }

        /** "attempt 3, next in 4 s, last error ..." */
        fun reconnectDetails(session: ReconnectSession): String {
            val parts = ArrayList<String>()
            parts.add(AutoJs6Bundle.message("connection.reconnect.attempt", session.attempts + 1))
            if (session.lastError.isNotEmpty()) parts.add(session.lastError)
            return parts.joinToString("  |  ")
        }
    }
}
