package io.github.supermonster003.autojs6.jetbrains.connection

import com.intellij.openapi.actionSystem.DataKey
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection

/**
 * Data keys of the connection views. The device list (P2.8) and the status bar popup put the selected device into the
 * data context; device actions of later stages (show log, run, save, browse files: P3, P5) read [DEVICE] and add
 * themselves to the group `AutoJs6.DevicePopup`.
 */
object AutoJs6DataKeys {
    @JvmField
    val DEVICE: DataKey<DeviceConnection> = DataKey.create("AutoJs6.Device")
}
