package io.github.supermonster003.autojs6.jetbrains.remotefs.projectview

import com.intellij.ide.SelectInContext
import com.intellij.ide.SelectInTarget
import com.intellij.ide.projectView.ProjectView
import com.intellij.ide.projectView.TreeStructureProvider
import com.intellij.ide.projectView.ViewSettings
import com.intellij.ide.projectView.impl.ProjectViewPane
import com.intellij.ide.util.treeView.AbstractTreeNode
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditorManagerEvent
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.IdeFocusManager
import com.intellij.openapi.wm.ToolWindowId
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.ui.tree.TreeVisitor
import com.intellij.util.ui.tree.TreeUtil
import io.github.supermonster003.autojs6.devprotocol.request.RemotePaths
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.remotefs.DeviceFilesService
import io.github.supermonster003.autojs6.jetbrains.remotefs.DeviceRoot
import io.github.supermonster003.autojs6.jetbrains.remotefs.FileTreeItem
import io.github.supermonster003.autojs6.jetbrains.remotefs.RemoteFileRef
import io.github.supermonster003.autojs6.jetbrains.settings.AutoJs6Settings
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.JTree
import javax.swing.tree.TreePath

/** The device node of the Project view (P5.7, D14): when it shows, what a selection of its rows stands for (P5.8). */
object DeviceProjectView {

    private val service: DeviceFilesService get() = DeviceFilesService.getInstance()

    /** The setting "Show AutoJs6 devices in the Project view" (on by default). */
    fun isEnabled(): Boolean = AutoJs6Settings.instanceOrNull()?.state?.showDevicesInProjectView ?: true

    /** Shown when enabled and a device is connected or was connected in this IDE session (T115). */
    fun isShown(): Boolean = isEnabled() && service.cache.devices.isNotEmpty()

    /** Node values of a Project view selection (`PlatformCoreDataKeys.SELECTED_ITEMS`: tree nodes or their values). */
    private fun valuesOf(items: Array<out Any?>?): List<Any?> = items.orEmpty().map { (it as? AbstractTreeNode<*>)?.value ?: it }

    private fun isDeviceValue(value: Any?): Boolean =
        value === DevicesGroup || value is FileTreeItem.Device || value is DeviceRoot || value is DeviceEntryKey || value is DevicePlaceholderKey

    /** Whether [items] are device rows only (the device file actions show in the Project view context menu, P5.8). */
    fun isDeviceSelection(items: Array<out Any?>?): Boolean {
        val values = valuesOf(items)
        return values.isNotEmpty() && values.all(::isDeviceValue)
    }

    /** Device files and folders of [items]; empty unless every selected row is a root, folder or file of a device. */
    fun selectedRefs(items: Array<out Any?>?): List<RemoteFileRef> {
        val values = valuesOf(items)
        val refs = values.mapNotNull { value ->
            when (value) {
                is DeviceRoot -> RemoteFileRef(value.deviceId, value.path, isDirectory = true, isRoot = true)
                is DeviceEntryKey -> RemoteFileRef(
                    value.deviceId, value.path, value.isDirectory, isRoot = false,
                    size = service.cache.cachedEntry(value.deviceId, value.path)?.size ?: 0,
                )
                else -> null
            }
        }
        return if (refs.size == values.size) refs else emptyList()
    }

    /** Device of the first selected device row (a device, a root or an entry). */
    fun selectedDeviceId(items: Array<out Any?>?): String? = valuesOf(items).firstNotNullOfOrNull { value ->
        when (value) {
            is FileTreeItem.Device -> value.deviceId
            is DeviceRoot -> value.deviceId
            is DeviceEntryKey -> value.deviceId
            else -> null
        }
    }

    /**
     * Lists the device folders from the root that the Project view shows [path] under (the deepest root holding it: the
     * working directory before the external storage) down to its folder, so that selecting it finds every row.
     */
    fun loadAncestors(deviceId: String, path: String): CompletableFuture<Void> {
        val cache = service.cache
        if (cache.connection(deviceId) == null) return CompletableFuture.completedFuture(null)
        return cache.loadRoots(deviceId).exceptionally { null }.thenCompose<Void> {
            val root = cache.device(deviceId)?.rootPaths.orEmpty()
                .filter { RemotePaths.relativize(it.path, path)?.isNotEmpty() == true }
                .maxByOrNull { it.path.length }
            if (root == null) {
                CompletableFuture.completedFuture<Void>(null)
            } else {
                val folders = ArrayList<String>()
                var folder = RemotePaths.dirname(path)
                while (RemotePaths.relativize(root.path, folder) != null) {
                    folders.add(folder)
                    if (folder == root.path) break
                    folder = RemotePaths.dirname(folder)
                }
                CompletableFuture.allOf(*folders.map { cache.load(deviceId, it).exceptionally { null } }.toTypedArray())
            }
        }
    }

    /** Selects the device row of the local copy [file] in the current Project view pane. */
    fun select(project: Project, file: VirtualFile, requestFocus: Boolean) {
        val copy = service.copies.find(file) ?: return
        loadAncestors(copy.deviceId, copy.remotePath).whenComplete { _, _ ->
            ApplicationManager.getApplication().invokeLater({ selectRow(project, file, requestFocus) }, project.disposed)
        }
    }

    /**
     * Walks from the device node of the current pane down to the row of the copy [file], expanding the folders on the
     * way, and selects it. Not ProjectView.select: it does not reach rows of files outside the project's content (the
     * copies live in the IDE's system directory), so neither Select In nor autoscroll selected anything (E4 6.25, T202).
     */
    private fun selectRow(project: Project, file: VirtualFile, requestFocus: Boolean) {
        val tree = ProjectView.getInstance(project).currentProjectViewPane?.tree ?: return
        val visitor = TreeVisitor { path ->
            val node = TreeUtil.getUserObject(path.lastPathComponent)
            when {
                path.pathCount == 1 -> TreeVisitor.Action.CONTINUE
                node !is DeviceTreeNode<*> -> TreeVisitor.Action.SKIP_CHILDREN
                node.canRepresent(file) -> TreeVisitor.Action.INTERRUPT
                node.contains(file) -> TreeVisitor.Action.CONTINUE
                else -> TreeVisitor.Action.SKIP_CHILDREN
            }
        }
        TreeUtil.promiseSelect(tree, visitor).onSuccess { if (requestFocus) IdeFocusManager.getInstance(project).requestFocus(tree, true) }
    }

    /** Path of the device node among the top rows of a Project view pane's [tree]. */
    fun groupPath(tree: JTree): TreePath? {
        val model = tree.model ?: return null
        val root = model.root ?: return null
        for (i in 0 until model.getChildCount(root)) {
            val child = model.getChild(root, i)
            if (TreeUtil.getUserObject(child) is DevicesGroupNode) return TreePath(arrayOf(root, child))
        }
        return null
    }
}

/**
 * Adds the "AutoJs6 devices" node after the top rows of the Project view (P5.7, D14). The project root is recognized by
 * `parent.value is Project` (no internal API); the node keeps the default sort order, so it stays after the project's
 * own folders and before "External Libraries" and "Scratches and Consoles".
 */
class DevicesTreeStructureProvider : TreeStructureProvider, DumbAware {
    override fun modify(parent: AbstractTreeNode<*>, children: Collection<AbstractTreeNode<*>>, settings: ViewSettings?): Collection<AbstractTreeNode<*>> {
        val project = parent.value as? Project ?: return children
        if (project.isDisposed) return children
        project.service<DeviceProjectViewRefresher>()
        if (!DeviceProjectView.isShown()) return children
        return children + DevicesGroupNode(project, settings)
    }
}

/**
 * Updates the device node of every Project view pane of [project] when the directory cache changes (devices connect or
 * go away, listings arrive) and when the setting changes. Changes are coalesced into one update on the EDT; only the
 * device node is rebuilt unless it has to appear or disappear.
 */
@Service(Service.Level.PROJECT)
class DeviceProjectViewRefresher(private val project: Project) : Disposable {

    private val pending = AtomicBoolean()

    @Volatile
    private var shown = DeviceProjectView.isShown()

    init {
        DeviceFilesService.getInstance().cache.addListener({ schedule() }, this)
        ApplicationManager.getApplication().messageBus.connect(this).subscribe(
            AutoJs6Settings.TOPIC,
            AutoJs6Settings.Listener { old, new -> if (old.showDevicesInProjectView != new.showDevicesInProjectView) schedule() },
        )
    }

    private fun schedule() {
        if (!pending.compareAndSet(false, true)) return
        ApplicationManager.getApplication().invokeLater({
            pending.set(false)
            update()
        }, ModalityState.any(), project.disposed)
    }

    private fun update() {
        val nowShown = DeviceProjectView.isShown()
        val toggled = nowShown != shown
        shown = nowShown
        if (!toggled && !nowShown) return
        val view = ProjectView.getInstance(project)
        for (id in view.paneIds) {
            val pane = view.getProjectViewPaneById(id) ?: continue
            val tree = pane.tree ?: continue
            if (toggled) {
                pane.updateFromRoot(false)
            } else {
                DeviceProjectView.groupPath(tree)?.let { pane.updateFrom(it, false, true) }
            }
        }
    }

    override fun dispose() = Unit
}

/**
 * "Select In" target for local copies of device files (P5.7): the platform's Project view target only selects files of
 * the project, so copies get a target of their own that selects their row below the device node.
 */
class DeviceProjectViewSelectInTarget(private val project: Project) : SelectInTarget, DumbAware {

    override fun canSelect(context: SelectInContext): Boolean =
        DeviceProjectView.isShown() && DeviceFilesService.getInstance().copies.find(context.virtualFile) != null

    override fun selectIn(context: SelectInContext, requestFocus: Boolean) {
        val file = context.virtualFile
        val select = Runnable {
            ProjectView.getInstance(project).changeViewCB(ProjectViewPane.ID, null).doWhenProcessed {
                DeviceProjectView.select(project, file, requestFocus)
            }
        }
        val window = ToolWindowManager.getInstance(project).getToolWindow(ToolWindowId.PROJECT_VIEW)
        if (requestFocus && window != null) window.activate(select, true) else select.run()
    }

    override fun getToolWindowId(): String = ToolWindowId.PROJECT_VIEW

    override fun getMinorViewId(): String = ProjectViewPane.ID

    /** Right after the platform's "Project View" target. */
    override fun getWeight(): Float = 1.5f

    override fun toString(): String = AutoJs6Bundle.message("remotefs.project.view.select.in")
}

/**
 * "Always Select Opened File" for local copies of device files (P5.7): the platform's autoscroll from source only
 * follows project files, so a copy selected in the editor is selected below the device node here.
 */
class DeviceProjectViewAutoscroll(private val project: Project) : FileEditorManagerListener {
    override fun selectionChanged(event: FileEditorManagerEvent) {
        val file = event.newFile ?: return
        if (!DeviceProjectView.isShown() || DeviceFilesService.getInstance().copies.find(file) == null) return
        val view = ProjectView.getInstance(project)
        val viewId = view.currentViewId ?: return
        if (view.isAutoscrollFromSource(viewId)) DeviceProjectView.select(project, file, false)
    }
}
