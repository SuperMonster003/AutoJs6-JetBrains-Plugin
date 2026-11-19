package io.github.supermonster003.autojs6.jetbrains.remotefs.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.DumbAwareAction
import io.github.supermonster003.autojs6.jetbrains.remotefs.DeviceFileCache
import io.github.supermonster003.autojs6.jetbrains.remotefs.DeviceFilesService
import io.github.supermonster003.autojs6.jetbrains.remotefs.RemoteFileRef
import io.github.supermonster003.autojs6.jetbrains.remotefs.RemoteFsDataKeys

/** Base of the device file actions (P5.1, P5.3 - P5.5, P5.8): update on a background thread, read the selection keys. */
abstract class RemoteFsAction : DumbAwareAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    protected val cache: DeviceFileCache get() = DeviceFilesService.getInstance().cache

    protected fun refs(e: AnActionEvent): List<RemoteFileRef> = e.getData(RemoteFsDataKeys.FILES).orEmpty()

    protected fun deviceId(e: AnActionEvent): String? = e.getData(RemoteFsDataKeys.DEVICE_ID) ?: refs(e).firstOrNull()?.deviceId
}

/** Lists the roots and every loaded directory again: of the selected device, or of all devices (P5.1). */
class RefreshDeviceFilesAction : RemoteFsAction() {
    override fun update(e: AnActionEvent) {
        val id = deviceId(e)
        e.presentation.isEnabled = if (id != null) cache.connection(id) != null else cache.devices.any { it.isConnected }
    }

    override fun actionPerformed(e: AnActionEvent) {
        cache.refresh(deviceId(e))
    }
}
