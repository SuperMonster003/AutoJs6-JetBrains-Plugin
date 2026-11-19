package io.github.supermonster003.autojs6.jetbrains.remotefs

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.IconLoader
import com.intellij.openapi.util.text.StringUtil
import com.intellij.ui.AnimatedIcon
import com.intellij.ui.ColoredTreeCellRenderer
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.TreeSpeedSearch
import com.intellij.ui.treeStructure.Tree
import com.intellij.util.ui.tree.TreeUtil
import io.github.supermonster003.autojs6.devprotocol.request.RemoteEntry
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Icons
import javax.swing.Icon
import javax.swing.JTree
import javax.swing.event.TreeExpansionEvent
import javax.swing.event.TreeWillExpandListener
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.DefaultTreeModel
import javax.swing.tree.TreePath
import javax.swing.tree.TreeSelectionModel

/** Rows of the device file trees (tool window P5.1; the Project view nodes of P5.7 show the same items). */
sealed class FileTreeItem {
    abstract val key: String

    /** Device of the row (`null` for placeholders). */
    abstract val deviceId: String?

    data class Device(override val deviceId: String) : FileTreeItem() {
        override val key: String get() = "device:$deviceId"
    }

    data class Root(val root: DeviceRoot) : FileTreeItem() {
        override val key: String get() = "root:${root.kind}:${root.path}"
        override val deviceId: String get() = root.deviceId
    }

    data class Entry(override val deviceId: String, val entry: RemoteEntry) : FileTreeItem() {
        override val key: String get() = "entry:${entry.path}"
    }

    /** Placeholder while a directory (or the roots of a device) is being listed. */
    object Loading : FileTreeItem() {
        override val key: String get() = "loading"
        override val deviceId: String? get() = null
    }

    /** A listing failed, or the device is disconnected and the directory was never listed. */
    data class Message(val text: String, val error: Boolean) : FileTreeItem() {
        override val key: String get() = "message:$text"
        override val deviceId: String? get() = null
    }

    /** Device directory shown by this row (`null` for devices, files and placeholders). */
    val directoryPath: String?
        get() = when (this) {
            is Root -> root.path
            is Entry -> entry.path.takeIf { entry.isDirectory }
            else -> null
        }

    /** The file or directory this row stands for, for actions (P5.3 - P5.5). */
    val ref: RemoteFileRef?
        get() = when (this) {
            is Root -> RemoteFileRef(root.deviceId, root.path, isDirectory = true, isRoot = true)
            is Entry -> RemoteFileRef(deviceId, entry.path, entry.isDirectory, isRoot = false, size = entry.size)
            else -> null
        }

    companion object {
        /** Children of [item] from what [cache] knows, without asking the device. */
        fun childrenOf(cache: DeviceFileCache, item: FileTreeItem): List<FileTreeItem> {
            return when (item) {
                is Device -> {
                    val device = cache.device(item.deviceId) ?: return emptyList()
                    val roots = device.rootPaths
                    when {
                        roots.isNotEmpty() -> roots.map { Root(it) }
                        device.rootsError != null -> listOf(Message(RemoteFsErrors.describe(device.rootsError!!), error = true))
                        device.isConnected -> listOf(Loading)
                        else -> listOf(Message(AutoJs6Bundle.message("remotefs.tree.disconnected"), error = false))
                    }
                }
                is Root, is Entry -> directoryChildren(cache, item.deviceId!!, item.directoryPath ?: return emptyList())
                else -> emptyList()
            }
        }

        /** Rows of the device directory [path] from what [cache] knows, without asking the device. */
        fun directoryChildren(cache: DeviceFileCache, deviceId: String, path: String): List<FileTreeItem> =
            when (val state = cache.state(deviceId, path)) {
                is DirState.Loaded -> state.entries.map { Entry(deviceId, it) }
                is DirState.Loading -> state.previous?.map { Entry(deviceId, it) } ?: listOf(Loading)
                is DirState.Failed -> listOf(Message(RemoteFsErrors.describe(state.error), error = true))
                DirState.NotLoaded -> if (cache.connection(deviceId) != null) {
                    listOf(Loading)
                } else {
                    listOf(Message(AutoJs6Bundle.message("remotefs.tree.disconnected"), error = false))
                }
            }

        fun hasChildren(item: FileTreeItem): Boolean = item is Device || item.directoryPath != null

        /** Starts loading what [item] needs to show its children (expanding a row). */
        fun requestChildren(cache: DeviceFileCache, item: FileTreeItem) {
            when (item) {
                is Device -> if (cache.device(item.deviceId)?.roots == null) cache.loadRoots(item.deviceId)
                else -> item.directoryPath?.let { path ->
                    val state = cache.state(item.deviceId!!, path)
                    if (state is DirState.NotLoaded || state is DirState.Failed) cache.load(item.deviceId!!, path)
                }
            }
        }

        fun fileIcon(name: String): Icon = FileTypeManager.getInstance().getFileTypeByFileName(name).icon ?: AllIcons.FileTypes.Any_type

        fun rootText(root: DeviceRoot): String = when (root.kind) {
            DeviceRoot.Kind.WORKING_DIR -> AutoJs6Bundle.message("remotefs.root.working")
            DeviceRoot.Kind.EXTERNAL_STORAGE -> AutoJs6Bundle.message("remotefs.root.storage")
        }
    }
}

/** A device file or directory picked in a view; [isRoot] for the two roots (cannot be renamed or deleted). */
data class RemoteFileRef(
    val deviceId: String,
    val path: String,
    val isDirectory: Boolean,
    val isRoot: Boolean = false,
    val size: Long = 0,
)

/**
 * The tree of the "Device files" area (P5.1): devices, their two roots, then directories listed on demand. Built from
 * [DeviceFileCache] on the EDT; nodes are updated in place so that expanded directories stay expanded when a listing
 * changes.
 */
class DeviceFilesTree(val cache: DeviceFileCache, parent: Disposable) : Disposable {

    private val root = DefaultMutableTreeNode()
    private val expandedOnce = HashSet<String>()
    @Volatile private var disposed = false
    val model: DefaultTreeModel = DefaultTreeModel(root, true)
    val tree: Tree = Tree(model)

    init {
        Disposer.register(parent, this)
        tree.isRootVisible = false
        tree.showsRootHandles = true
        tree.selectionModel.selectionMode = TreeSelectionModel.DISCONTIGUOUS_TREE_SELECTION
        tree.cellRenderer = Renderer()
        tree.emptyText.text = AutoJs6Bundle.message("remotefs.tree.empty")
        tree.addTreeWillExpandListener(object : TreeWillExpandListener {
            override fun treeWillExpand(event: TreeExpansionEvent) {
                itemOf(event.path.lastPathComponent)?.let { FileTreeItem.requestChildren(cache, it) }
            }

            override fun treeWillCollapse(event: TreeExpansionEvent) = Unit
        })
        TreeSpeedSearch.installOn(tree, true) { path -> itemOf(path.lastPathComponent)?.let(::textOf) ?: "" }
        cache.addListener({ change ->
            ApplicationManager.getApplication().invokeLater({ if (!disposed) update(change) }, ModalityState.any())
        }, this)
        update(DeviceFileCache.Change(null, null))
    }

    /** Selected files and directories. */
    val selectedRefs: List<RemoteFileRef>
        get() = tree.selectionPaths.orEmpty().mapNotNull { itemOf(it.lastPathComponent)?.ref }

    /** The device of the selection (a device row or anything below it). */
    val selectedDeviceId: String?
        get() = tree.selectionPaths.orEmpty().firstNotNullOfOrNull { itemOf(it.lastPathComponent)?.deviceId }

    /** Applies a cache change to the nodes (EDT). */
    fun update(change: DeviceFileCache.Change) {
        if (change.deviceId == null) {
            reconcile(root, cache.devices.map { FileTreeItem.Device(it.id) })
            // A device seen for the first time opens to show its two roots; later the user's choice stays.
            for (node in root.children().toList().map { it as DefaultMutableTreeNode }) {
                val id = (node.userObject as FileTreeItem).deviceId ?: continue
                if (expandedOnce.add(id)) tree.expandPath(TreePath(node.path))
            }
            root.children().toList().forEach { refreshDevice(it as DefaultMutableTreeNode) }
        } else {
            val deviceNode = root.children().asSequence().map { it as DefaultMutableTreeNode }
                .firstOrNull { (it.userObject as? FileTreeItem.Device)?.deviceId == change.deviceId } ?: return
            if (change.path == null) {
                refreshDevice(deviceNode)
            } else {
                directoryNodes(deviceNode, change.path).forEach { reconcile(it, FileTreeItem.childrenOf(cache, it.userObject as FileTreeItem)) }
            }
        }
        tree.repaint()
    }

    private fun refreshDevice(deviceNode: DefaultMutableTreeNode) {
        model.nodeChanged(deviceNode)
        reconcile(deviceNode, FileTreeItem.childrenOf(cache, deviceNode.userObject as FileTreeItem))
        // The device connected or went away: directories never listed switch between "loading" and "disconnected";
        // expanded ones are asked now (loaded ones are reloaded by the cache itself).
        val directories = TreeUtil.treeNodeTraverser(deviceNode).toList().map { it as DefaultMutableTreeNode }
            .filter { (it.userObject as? FileTreeItem)?.directoryPath != null }
        for (node in directories) {
            if (node.root !== root) continue // removed by an earlier reconcile of this loop
            val item = node.userObject as FileTreeItem
            if (cache.state(item.deviceId!!, item.directoryPath!!) is DirState.NotLoaded) reconcile(node, FileTreeItem.childrenOf(cache, item))
            if (tree.isExpanded(TreePath(node.path))) FileTreeItem.requestChildren(cache, item)
        }
    }

    private fun directoryNodes(deviceNode: DefaultMutableTreeNode, path: String): List<DefaultMutableTreeNode> =
        TreeUtil.treeNodeTraverser(deviceNode).filter { (it as DefaultMutableTreeNode).userObject.let { item -> item is FileTreeItem && item.directoryPath == path } }
            .map { it as DefaultMutableTreeNode }.toList()

    /** Updates the children of [node] to [items], keeping the nodes (and their expansion) of rows that stay. */
    private fun reconcile(node: DefaultMutableTreeNode, items: List<FileTreeItem>) {
        val existing = node.children().asSequence().map { it as DefaultMutableTreeNode }.toList()
        val wanted = items.map { it.key }.toSet()
        existing.filter { (it.userObject as FileTreeItem).key !in wanted }.forEach { model.removeNodeFromParent(it) }
        val byKey = node.children().asSequence().map { it as DefaultMutableTreeNode }.associateBy { (it.userObject as FileTreeItem).key }
        items.forEachIndexed { index, item ->
            val current = byKey[item.key]
            if (current == null) {
                model.insertNodeInto(newNode(item), node, index.coerceAtMost(node.childCount))
            } else {
                val at = node.getIndex(current)
                if (at != index) {
                    model.removeNodeFromParent(current)
                    model.insertNodeInto(current, node, index.coerceAtMost(node.childCount))
                }
                if (current.userObject != item) {
                    current.userObject = item
                    model.nodeChanged(current)
                }
            }
        }
    }

    private fun newNode(item: FileTreeItem): DefaultMutableTreeNode {
        val node = DefaultMutableTreeNode(item, FileTreeItem.hasChildren(item))
        if (FileTreeItem.hasChildren(item)) {
            FileTreeItem.childrenOf(cache, item).forEach { node.add(newNode(it)) }
        }
        return node
    }

    /** Row of [path] (device path) under [deviceId], when it is in the tree. */
    fun findPath(deviceId: String, path: String): TreePath? {
        val node = TreeUtil.treeNodeTraverser(root).firstOrNull { node ->
            val item = (node as DefaultMutableTreeNode).userObject as? FileTreeItem
            item?.deviceId == deviceId && item.ref?.path == path
        } as? DefaultMutableTreeNode ?: return null
        return TreePath(node.path)
    }

    /** Visible rows below [deviceId] (all rows when `null`) in tree order, indented by depth, for tests. */
    fun labels(deviceId: String? = null): List<String> {
        val start = if (deviceId == null) root else root.children().asSequence().map { it as DefaultMutableTreeNode }
            .firstOrNull { (it.userObject as? FileTreeItem.Device)?.deviceId == deviceId } ?: return emptyList()
        val rows = ArrayList<String>()
        fun walk(node: DefaultMutableTreeNode, depth: Int) {
            for (child in node.children().toList().map { it as DefaultMutableTreeNode }) {
                rows.add("  ".repeat(depth) + (itemOf(child)?.let(::textOf) ?: ""))
                if (tree.isExpanded(TreePath(child.path))) walk(child, depth + 1)
            }
        }
        if (start === root || tree.isExpanded(TreePath(start.path))) walk(start, 0)
        return rows
    }

    fun textOf(item: FileTreeItem): String = when (item) {
        is FileTreeItem.Device -> cache.device(item.deviceId)?.name ?: item.deviceId
        is FileTreeItem.Root -> FileTreeItem.rootText(item.root)
        is FileTreeItem.Entry -> item.entry.name
        FileTreeItem.Loading -> AutoJs6Bundle.message("remotefs.tree.loading")
        is FileTreeItem.Message -> item.text
    }

    override fun dispose() {
        disposed = true
    }

    private inner class Renderer : ColoredTreeCellRenderer() {
        override fun customizeCellRenderer(tree: JTree, value: Any?, selected: Boolean, expanded: Boolean, leaf: Boolean, row: Int, hasFocus: Boolean) {
            val item = itemOf(value) ?: return
            val connected = item.deviceId?.let { cache.connection(it) != null } ?: true
            val main = if (connected) SimpleTextAttributes.REGULAR_ATTRIBUTES else SimpleTextAttributes.GRAYED_ATTRIBUTES
            fun icon(icon: Icon) = if (connected) icon else IconLoader.getDisabledIcon(icon)
            when (item) {
                is FileTreeItem.Device -> {
                    val device = cache.device(item.deviceId)
                    icon = if (device?.isConnected == true) AutoJs6Icons.Device else AutoJs6Icons.DeviceDisconnected
                    append(textOf(item), if (connected) SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES else SimpleTextAttributes.GRAYED_BOLD_ATTRIBUTES)
                    if (!connected) append("  " + AutoJs6Bundle.message("remotefs.tree.device.disconnected"), SimpleTextAttributes.GRAYED_ATTRIBUTES)
                    toolTipText = item.deviceId
                }
                is FileTreeItem.Root -> {
                    icon = icon(if (item.root.kind == DeviceRoot.Kind.WORKING_DIR) AllIcons.Nodes.HomeFolder else AllIcons.Nodes.Folder)
                    append(textOf(item), main)
                    append("  " + item.root.path, SimpleTextAttributes.GRAYED_ATTRIBUTES)
                    toolTipText = item.root.path
                }
                is FileTreeItem.Entry -> {
                    val entry = item.entry
                    icon = icon(if (entry.isDirectory) AllIcons.Nodes.Folder else FileTreeItem.fileIcon(entry.name))
                    append(entry.name, main)
                    if (!entry.isDirectory) append("  " + StringUtil.formatFileSize(entry.size), SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES)
                    toolTipText = entry.path
                }
                FileTreeItem.Loading -> {
                    icon = AnimatedIcon.Default.INSTANCE
                    append(textOf(item), SimpleTextAttributes.GRAYED_ATTRIBUTES)
                }
                is FileTreeItem.Message -> {
                    icon = if (item.error) AllIcons.General.Warning else null
                    append(item.text, if (item.error) SimpleTextAttributes.ERROR_ATTRIBUTES else SimpleTextAttributes.GRAYED_ATTRIBUTES)
                }
            }
        }
    }

    companion object {
        fun itemOf(node: Any?): FileTreeItem? = (node as? DefaultMutableTreeNode)?.userObject as? FileTreeItem
    }
}
