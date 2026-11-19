package io.github.supermonster003.autojs6.jetbrains.remotefs

import com.intellij.ide.CommonActionsManager
import com.intellij.ide.DefaultTreeExpander
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.DataSink
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.UiDataProvider
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.SimpleToolWindowPanel
import com.intellij.openapi.util.Disposer
import com.intellij.ui.PopupHandler
import com.intellij.ui.ScrollPaneFactory
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.components.BorderLayoutPanel
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6DataKeys

/**
 * The "Device files" area of the side tool window `AutoJs6` (P5.1, D6), below the devices: every device with its
 * working directory and external storage, listed on demand. Right click shows `AutoJs6.DeviceFilesPopup` (P5.3 - P5.5);
 * a double click or Enter on a file opens it (P5.2); files dropped from the Project view or the system are uploaded to
 * the directory under the pointer (P5.4).
 */
class DeviceFilesPanel(private val project: Project, parent: Disposable) : SimpleToolWindowPanel(true, true), UiDataProvider, Disposable {

    val cache: DeviceFileCache = DeviceFilesService.getInstance().cache
    val files: DeviceFilesTree = DeviceFilesTree(cache, this)

    init {
        Disposer.register(parent, this)
        val manager = ActionManager.getInstance()
        val expander = DefaultTreeExpander(files.tree)
        val group = DefaultActionGroup().apply {
            manager.getAction(TOOLBAR_GROUP)?.let { add(it) }
            addSeparator()
            add(CommonActionsManager.getInstance().createCollapseAllAction(expander, files.tree))
        }
        val toolbar = manager.createActionToolbar(ActionPlaces.TOOLWINDOW_CONTENT, group, true)
        toolbar.targetComponent = this
        val title = JBLabel(AutoJs6Bundle.message("remotefs.files.title")).apply { border = JBUI.Borders.empty(0, 8, 0, 4) }
        setToolbar(BorderLayoutPanel().addToLeft(title).addToCenter(toolbar.component))
        setContent(ScrollPaneFactory.createScrollPane(files.tree, true))
        (manager.getAction(POPUP_GROUP) as? ActionGroup)?.let { PopupHandler.installPopupMenu(files.tree, it, ActionPlaces.TOOLWINDOW_POPUP) }
    }

    override fun uiDataSnapshot(sink: DataSink) {
        sink[RemoteFsDataKeys.FILES] = files.selectedRefs
        val deviceId = files.selectedDeviceId
        sink[RemoteFsDataKeys.DEVICE_ID] = deviceId
        deviceId?.let { cache.connection(it) }?.let { sink[AutoJs6DataKeys.DEVICE] = it }
    }

    override fun dispose() = Unit

    companion object {
        const val TOOLBAR_GROUP: String = "AutoJs6.DeviceFilesToolbar"
        const val POPUP_GROUP: String = "AutoJs6.DeviceFilesPopup"
    }
}
