package io.github.supermonster003.autojs6.jetbrains.remotefs

import com.intellij.ide.CommonActionsManager
import com.intellij.ide.DefaultTreeExpander
import com.intellij.ide.dnd.DnDManager
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.CommonShortcuts
import com.intellij.openapi.actionSystem.DataSink
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.UiDataProvider
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.SimpleToolWindowPanel
import com.intellij.openapi.util.Disposer
import com.intellij.ui.DoubleClickListener
import com.intellij.ui.PopupHandler
import com.intellij.ui.ScrollPaneFactory
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.components.BorderLayoutPanel
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6DataKeys
import io.github.supermonster003.autojs6.jetbrains.remotefs.actions.DeleteDeviceFileAction
import io.github.supermonster003.autojs6.jetbrains.remotefs.actions.RenameDeviceFileAction
import io.github.supermonster003.autojs6.jetbrains.remotefs.copies.RemoteCopyOpener
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent

/**
 * The "Device files" area of the side tool window `AutoJs6` (P5.1, D6), below the devices: every device with its
 * working directory and external storage, listed on demand. Right click shows `AutoJs6.DeviceFilesPopup` (P5.3 - P5.5),
 * Delete and Rename keys work in the tree, local files dropped onto a folder are uploaded (P5.4); a double click or
 * Enter on a file opens its local copy (P5.2, T117).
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
        object : DoubleClickListener() {
            override fun onDoubleClick(event: MouseEvent): Boolean = openSelected()
        }.installOn(files.tree)
        // Keys of the tree only (the keymap keeps Delete and Rename for the IDE's own actions).
        DeleteDeviceFileAction().registerCustomShortcutSet(CommonShortcuts.getDelete(), files.tree, this)
        RenameDeviceFileAction().registerCustomShortcutSet(CommonShortcuts.getRename(), files.tree, this)
        DnDManager.getInstance().registerTarget(DeviceFilesDropTarget(project, files.tree, cache) { DeviceFilesTree.itemOf(it.lastPathComponent)?.ref }, files.tree, this)
        files.tree.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(event: KeyEvent) {
                if (event.keyCode == KeyEvent.VK_ENTER && event.modifiersEx == 0 && openSelected()) event.consume()
            }
        })
    }

    /** Opens the selected files (not folders, which expand) as local copies (P5.2, T117). */
    private fun openSelected(): Boolean {
        val refs = files.selectedRefs.filter { !it.isDirectory }
        if (refs.isEmpty()) return false
        RemoteCopyOpener.open(project, refs)
        return true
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
