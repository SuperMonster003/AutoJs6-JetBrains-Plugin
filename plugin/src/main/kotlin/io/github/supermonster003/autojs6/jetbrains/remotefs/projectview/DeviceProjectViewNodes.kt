package io.github.supermonster003.autojs6.jetbrains.remotefs.projectview

import com.intellij.icons.AllIcons
import com.intellij.ide.projectView.PresentationData
import com.intellij.ide.projectView.ProjectViewNode
import com.intellij.ide.projectView.ViewSettings
import com.intellij.ide.projectView.impl.nodes.DropTargetNode
import com.intellij.ide.util.treeView.AbstractTreeNode
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.IconLoader
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFileSystemItem
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.tree.LeafState
import io.github.supermonster003.autojs6.devprotocol.request.RemotePaths
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Icons
import io.github.supermonster003.autojs6.jetbrains.remotefs.DeviceFileCache
import io.github.supermonster003.autojs6.jetbrains.remotefs.DeviceFilesService
import io.github.supermonster003.autojs6.jetbrains.remotefs.DeviceRoot
import io.github.supermonster003.autojs6.jetbrains.remotefs.DirState
import io.github.supermonster003.autojs6.jetbrains.remotefs.FileTreeItem
import io.github.supermonster003.autojs6.jetbrains.remotefs.actions.RemoteFsTasks
import io.github.supermonster003.autojs6.jetbrains.remotefs.copies.RemoteCopyOpener
import java.nio.file.Path
import javax.swing.Icon
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.TreeNode

/*
 * The "AutoJs6 devices" node of the Project view (P5.7, D14) and the nodes below it: devices, their two roots, then
 * device directories and files. Node values are stable keys (never a RemoteEntry, whose size and time change), so that
 * expanded rows stay expanded when a listing changes. Children come from the directory cache of P5.1 only: a directory
 * that was never listed shows "Loading..." and starts an asynchronous listing (DeviceProjectViewRefresher updates the
 * view when it arrives); a failed listing is not asked again by the Project view (the tool window and Refresh do).
 */

/** Value of the group node. */
object DevicesGroup {
    override fun toString(): String = "AutoJs6 devices"
}

/** Value of a device file or directory node. */
data class DeviceEntryKey(val deviceId: String, val path: String, val isDirectory: Boolean) {
    val name: String get() = RemotePaths.basename(path)
}

/** Value of a "Loading..." or message row below [parent] (the value of the parent node). */
data class DevicePlaceholderKey(val parent: Any, val item: FileTreeItem)

/** Base of the device nodes: no virtual file, children and presentation from the cache. */
abstract class DeviceTreeNode<T : Any>(project: Project, value: T, settings: ViewSettings?) : ProjectViewNode<T>(project, value, settings) {

    protected val service: DeviceFilesService get() = DeviceFilesService.getInstance()

    protected val cache: DeviceFileCache get() = service.cache

    /** Device of the node (`null` for the group). */
    abstract val deviceId: String?

    /** Whether the device of the node is connected (always for the group). */
    protected val connected: Boolean get() = deviceId?.let { cache.connection(it) != null } ?: true

    override fun getVirtualFile(): VirtualFile? = null

    /** Whether a local copy of a device file (P5.2) lies below this node, for selecting it in the Project view. */
    override fun contains(file: VirtualFile): Boolean {
        val copy = service.copies.find(file) ?: return false
        return containsRemote(copy.deviceId, copy.remotePath)
    }

    protected open fun containsRemote(deviceId: String, path: String): Boolean = false

    /** The local copy [element] (a file or its PSI) stands for the device file [deviceId] / [path]. */
    protected fun isCopyOf(element: Any?, deviceId: String, path: String): Boolean {
        val file = when (element) {
            is VirtualFile -> element
            is PsiFileSystemItem -> element.virtualFile
            else -> return false
        }
        val copy = service.copies.find(file) ?: return false
        return copy.deviceId == deviceId && copy.remotePath == path
    }

    /** Children of a device directory, listing it when it was never listed and the device is connected. */
    protected fun directoryChildren(deviceId: String, path: String): List<AbstractTreeNode<*>> {
        if (cache.state(deviceId, path) == DirState.NotLoaded && cache.connection(deviceId) != null) cache.load(deviceId, path)
        return nodesOf(FileTreeItem.directoryChildren(cache, deviceId, path))
    }

    protected fun nodesOf(items: List<FileTreeItem>): List<AbstractTreeNode<*>> = items.map { item ->
        when (item) {
            is FileTreeItem.Root -> DeviceRootNode(myProject, item.root, settings)
            is FileTreeItem.Entry -> DeviceEntryNode(myProject, DeviceEntryKey(item.deviceId, item.entry.path, item.entry.isDirectory), settings)
            else -> DevicePlaceholderNode(myProject, DevicePlaceholderKey(value, item), settings, deviceId)
        }
    }

    /** Text, icon and grey for a disconnected device (like the tool window, P5.1). */
    protected fun present(presentation: PresentationData, text: String, icon: Icon?) {
        presentation.presentableText = text
        presentation.setIcon(if (icon != null && !connected) IconLoader.getDisabledIcon(icon) else icon)
        if (!connected) presentation.forcedTextForeground = SimpleTextAttributes.GRAYED_ATTRIBUTES.fgColor
    }

    override fun getTypeSortWeight(sortByType: Boolean): Int = FOLDER_WEIGHT

    companion object {
        /** Folders before files when "Folders always on top" is on (the platform's directory nodes use 3 as well). */
        const val FOLDER_WEIGHT: Int = 3
        const val FILE_WEIGHT: Int = 20
    }
}

/**
 * Sort key of the device nodes: [rank] first (device order, working directory before external storage, folders before
 * files), then the name in the order of the tool window (Chinese names by pinyin, P5.1).
 */
data class DeviceSortKey(val rank: Int, val name: String) : Comparable<DeviceSortKey> {
    override fun compareTo(other: DeviceSortKey): Int =
        rank.compareTo(other.rank).takeIf { it != 0 } ?: DeviceFileCache.compareNames(name, other.name)
}

/** The "AutoJs6 devices" node at the root of the Project view. */
class DevicesGroupNode(project: Project, settings: ViewSettings?) : DeviceTreeNode<DevicesGroup>(project, DevicesGroup, settings) {

    override val deviceId: String? get() = null

    override fun getChildren(): Collection<AbstractTreeNode<*>> =
        cache.devices.map { DeviceMachineNode(myProject, FileTreeItem.Device(it.id), settings) }

    override fun getLeafState(): LeafState = LeafState.NEVER

    override fun containsRemote(deviceId: String, path: String): Boolean = cache.device(deviceId) != null

    override fun update(presentation: PresentationData) {
        present(presentation, AutoJs6Bundle.message("remotefs.project.view.node"), AutoJs6Icons.AutoJs6)
        presentation.tooltip = AutoJs6Bundle.message("remotefs.project.view.node.tooltip")
    }
}

/** A device: its two roots once known; greyed while disconnected. */
class DeviceMachineNode(project: Project, value: FileTreeItem.Device, settings: ViewSettings?) :
    DeviceTreeNode<FileTreeItem.Device>(project, value, settings) {

    override val deviceId: String get() = value.deviceId

    override fun getChildren(): Collection<AbstractTreeNode<*>> {
        val device = cache.device(deviceId) ?: return emptyList()
        if (device.roots == null && device.rootsError == null && device.isConnected) cache.loadRoots(deviceId)
        return nodesOf(FileTreeItem.childrenOf(cache, value))
    }

    override fun getLeafState(): LeafState = LeafState.NEVER

    override fun containsRemote(deviceId: String, path: String): Boolean = deviceId == this.deviceId

    override fun getSortKey(): Comparable<*> =
        DeviceSortKey(cache.devices.indexOfFirst { it.id == deviceId }.takeIf { it >= 0 } ?: Int.MAX_VALUE, cache.device(deviceId)?.name ?: deviceId)

    override fun update(presentation: PresentationData) {
        val device = cache.device(deviceId)
        present(presentation, device?.name ?: deviceId, if (device?.isConnected == true) AutoJs6Icons.Device else AutoJs6Icons.DeviceDisconnected)
        if (device?.isConnected != true) presentation.locationString = AutoJs6Bundle.message("remotefs.tree.device.disconnected")
        presentation.tooltip = deviceId
    }
}

/**
 * Upload target for files dragged from the Project view (P5.8): dropped on a folder they go into it, dropped on a file
 * into its folder. Only the platform's default (move) gesture reaches drop targets; the device files are never moved.
 */
abstract class DeviceDropNode<T : Any>(project: Project, value: T, settings: ViewSettings?) : DeviceTreeNode<T>(project, value, settings), DropTargetNode {

    /** Device folder that receives dropped files. */
    protected abstract val dropFolder: String

    override fun canDrop(sourceNodes: Array<out TreeNode>): Boolean = connected && localPaths(sourceNodes).isNotEmpty()

    override fun drop(sourceNodes: Array<out TreeNode>, dataContext: DataContext) {
        val paths = localPaths(sourceNodes)
        if (paths.isNotEmpty() && connected) RemoteFsTasks.upload(myProject, deviceId!!, dropFolder, paths)
    }

    override fun dropExternalFiles(sourceFileArray: Array<out PsiFileSystemItem>, dataContext: DataContext) {
        val paths = sourceFileArray.mapNotNull { it.virtualFile?.let(::localPath) }.distinct()
        if (paths.isNotEmpty() && connected) RemoteFsTasks.upload(myProject, deviceId!!, dropFolder, paths)
    }

    companion object {
        /** Local files and folders among dragged Project view rows; empty when a device row is among them. */
        fun localPaths(sourceNodes: Array<out TreeNode>): List<Path> {
            val paths = ArrayList<Path>()
            for (source in sourceNodes) {
                val node = (source as? DefaultMutableTreeNode)?.userObject
                if (node is DeviceTreeNode<*>) return emptyList()
                val file = when {
                    node is ProjectViewNode<*> && node.virtualFile != null -> node.virtualFile
                    node is AbstractTreeNode<*> -> when (val value = node.value) {
                        is PsiFileSystemItem -> value.virtualFile
                        is VirtualFile -> value
                        else -> null
                    }
                    else -> null
                }
                localPath(file)?.let(paths::add)
            }
            return paths.distinct()
        }

        private fun localPath(file: VirtualFile?): Path? = file?.takeIf { it.isValid && it.isInLocalFileSystem }?.toNioPath()
    }
}

/** One of the two roots of a device (working directory, external storage). */
class DeviceRootNode(project: Project, value: DeviceRoot, settings: ViewSettings?) : DeviceDropNode<DeviceRoot>(project, value, settings) {

    override val deviceId: String get() = value.deviceId

    override val dropFolder: String get() = value.path

    override fun getChildren(): Collection<AbstractTreeNode<*>> = directoryChildren(deviceId, value.path)

    override fun getLeafState(): LeafState = LeafState.NEVER

    override fun containsRemote(deviceId: String, path: String): Boolean =
        deviceId == this.deviceId && RemotePaths.relativize(value.path, path) != null

    override fun getSortKey(): Comparable<*> = DeviceSortKey(value.kind.ordinal, "")

    override fun update(presentation: PresentationData) {
        present(presentation, FileTreeItem.rootText(value), if (value.kind == DeviceRoot.Kind.WORKING_DIR) AllIcons.Nodes.HomeFolder else AllIcons.Nodes.Folder)
        presentation.locationString = value.path
        presentation.tooltip = value.path
    }
}

/** A device folder or file; double-click opens a file as a local copy (P5.2, Q30 = A). */
class DeviceEntryNode(project: Project, value: DeviceEntryKey, settings: ViewSettings?) : DeviceDropNode<DeviceEntryKey>(project, value, settings) {

    override val deviceId: String get() = value.deviceId

    override val dropFolder: String get() = if (value.isDirectory) value.path else RemotePaths.dirname(value.path)

    override fun getChildren(): Collection<AbstractTreeNode<*>> =
        if (value.isDirectory) directoryChildren(deviceId, value.path) else emptyList()

    override fun getLeafState(): LeafState = if (value.isDirectory) LeafState.NEVER else LeafState.ALWAYS

    override fun containsRemote(deviceId: String, path: String): Boolean =
        value.isDirectory && deviceId == this.deviceId && RemotePaths.relativize(value.path, path).let { it != null && it.isNotEmpty() }

    override fun canRepresent(element: Any?): Boolean =
        super.canRepresent(element) || (!value.isDirectory && isCopyOf(element, deviceId, value.path))

    override fun getTypeSortWeight(sortByType: Boolean): Int = if (value.isDirectory) FOLDER_WEIGHT else FILE_WEIGHT

    override fun getSortKey(): Comparable<*> = DeviceSortKey(if (value.isDirectory) 0 else 1, value.name)

    override fun canNavigate(): Boolean = !value.isDirectory

    /** Not a source: selecting the row (autoscroll to source) never downloads; double-click and Enter do. */
    override fun canNavigateToSource(): Boolean = false

    override fun navigate(requestFocus: Boolean) {
        if (!value.isDirectory) RemoteCopyOpener.open(myProject, deviceId, value.path)
    }

    override fun update(presentation: PresentationData) {
        present(presentation, value.name, if (value.isDirectory) AllIcons.Nodes.Folder else FileTreeItem.fileIcon(value.name))
        presentation.tooltip = value.path
    }
}

/** "Loading..." while a directory or the roots are being listed; a failed listing; "not listed yet" while disconnected. */
class DevicePlaceholderNode(project: Project, value: DevicePlaceholderKey, settings: ViewSettings?, override val deviceId: String?) :
    DeviceTreeNode<DevicePlaceholderKey>(project, value, settings) {

    override fun getChildren(): Collection<AbstractTreeNode<*>> = emptyList()

    override fun getLeafState(): LeafState = LeafState.ALWAYS

    override fun update(presentation: PresentationData) {
        when (val item = value.item) {
            is FileTreeItem.Message -> {
                presentation.presentableText = item.text
                presentation.setIcon(if (item.error) AllIcons.General.Warning else null)
                presentation.forcedTextForeground = (if (item.error) SimpleTextAttributes.ERROR_ATTRIBUTES else SimpleTextAttributes.GRAYED_ATTRIBUTES).fgColor
            }
            else -> {
                presentation.presentableText = AutoJs6Bundle.message("remotefs.tree.loading")
                presentation.forcedTextForeground = SimpleTextAttributes.GRAYED_ATTRIBUTES.fgColor
            }
        }
    }
}
