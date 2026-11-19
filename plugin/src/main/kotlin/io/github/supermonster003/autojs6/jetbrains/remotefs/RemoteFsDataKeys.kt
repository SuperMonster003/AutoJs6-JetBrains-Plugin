package io.github.supermonster003.autojs6.jetbrains.remotefs

import com.intellij.openapi.actionSystem.DataKey

/**
 * Data keys of the device file views: the "Device files" area of the tool window (P5.1) and the device nodes of the
 * Project view (P5.7) both provide them, so that the actions of P5.3 - P5.5 work in either place (P5.8).
 */
object RemoteFsDataKeys {
    /** Selected device files and directories. */
    @JvmField
    val FILES: DataKey<List<RemoteFileRef>> = DataKey.create("AutoJs6.RemoteFiles")

    /** Device of the selection, also when a device row itself is selected. */
    @JvmField
    val DEVICE_ID: DataKey<String> = DataKey.create("AutoJs6.RemoteDeviceId")
}
