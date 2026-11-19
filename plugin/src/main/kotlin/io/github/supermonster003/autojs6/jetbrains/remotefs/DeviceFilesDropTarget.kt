package io.github.supermonster003.autojs6.jetbrains.remotefs

import com.intellij.ide.dnd.DnDEvent
import com.intellij.ide.dnd.DnDTarget
import com.intellij.ide.dnd.FileCopyPasteUtil
import com.intellij.openapi.project.Project
import com.intellij.ui.awt.RelativeRectangle
import io.github.supermonster003.autojs6.devprotocol.request.RemotePaths
import io.github.supermonster003.autojs6.jetbrains.remotefs.actions.RemoteFsTasks
import javax.swing.JTree
import javax.swing.tree.TreePath

/**
 * Drop of local files and folders (from the Project view or the system file manager) onto a device folder of [tree]
 * uploads them there (P5.4, P5.8): like "Upload Folders", folders of the same name merged, files replaced (T122). A
 * drop onto a file goes to its folder. [refOf] tells the device entry of a row.
 */
class DeviceFilesDropTarget(
    private val project: Project,
    private val tree: JTree,
    private val cache: DeviceFileCache,
    private val refOf: (TreePath) -> RemoteFileRef?,
) : DnDTarget {

    private fun target(event: DnDEvent): Pair<TreePath, RemoteFileRef>? {
        val point = event.getPointOn(tree)
        val path = tree.getPathForLocation(point.x, point.y) ?: return null
        val ref = refOf(path) ?: return null
        if (cache.connection(ref.deviceId) == null) return null
        val folder = if (ref.isDirectory) ref else RemoteFileRef(ref.deviceId, RemotePaths.dirname(ref.path), isDirectory = true)
        return path to folder
    }

    private fun files(event: DnDEvent) = FileCopyPasteUtil.getFileListFromAttachedObject(event.attachedObject)

    override fun update(event: DnDEvent): Boolean {
        event.setDropPossible(false)
        val (path, _) = target(event) ?: return false
        if (files(event).isEmpty()) return false
        tree.getPathBounds(path)?.let { event.setHighlighting(RelativeRectangle(tree, it), DnDEvent.DropTargetHighlightingType.RECTANGLE) }
        event.setDropPossible(true)
        return false
    }

    override fun drop(event: DnDEvent) {
        val (_, folder) = target(event) ?: return
        val files = files(event).ifEmpty { return }
        RemoteFsTasks.upload(project, folder.deviceId, folder.path, files.map { it.toPath() })
    }
}
