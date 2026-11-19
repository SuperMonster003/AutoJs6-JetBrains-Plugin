package io.github.supermonster003.autojs6.jetbrains.project

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.StoragePathMacros
import com.intellij.openapi.project.Project
import io.github.supermonster003.autojs6.devprotocol.command.ProjectCommand
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.sync.ProjectArchive
import io.github.supermonster003.autojs6.devprotocol.sync.ProjectSync
import io.github.supermonster003.autojs6.devprotocol.sync.SyncManifest
import io.github.supermonster003.autojs6.jetbrains.run.ProjectPacker
import java.util.WeakHashMap

/**
 * Incremental project sync (P4.3, T12, T67, T132): what AutoJs6 already holds of a project, so that run and save send
 * only the files changed since, plus the deleted paths.
 *
 * AutoJs6 keeps two copies of a project, and so does this class:
 * - The project cache (`run_project` runs from it, `save_project` copies all of it into the device folder). AutoJs6
 *   empties it whenever its process starts, which the protocol does not report, so its manifest belongs to one
 *   connection (in memory): the first project command of every connection is complete (`override`), like the VSCode
 *   extension, whose sync state belongs to the device object of a connection.
 * - The device folder `<workingDir>/<folder name>` (`save_project`), which survives restarts. Its manifest is kept in
 *   the workspace file per device and project: the paths it lists that are gone locally go into `deletedFiles` of the
 *   next save, also on a later connection or after the IDE restarted, so files deleted while offline are deleted on
 *   the device too.
 */
@Service(Service.Level.PROJECT)
@State(name = "AutoJs6ProjectSync", storages = [Storage(StoragePathMacros.WORKSPACE_FILE)])
class AutoJs6ProjectSync : PersistentStateComponent<AutoJs6ProjectSync.SyncState>, ProjectPacker {

    /** One device folder: [manifest] is [SyncManifest.toJson] of the last save. */
    class FolderEntry {
        var device: String = ""
        var project: String = ""
        var saved: Long = 0
        var manifest: String = ""
    }

    class SyncState {
        var folders: MutableList<FolderEntry> = ArrayList()
    }

    private val lock = Any()

    private var folders: MutableList<FolderEntry> = ArrayList()

    /** Manifests of AutoJs6's project cache per connection and project id; a closed connection is collected. */
    private val caches = WeakHashMap<DeviceConnection, MutableMap<String, SyncManifest>>()

    override fun getState(): SyncState = synchronized(lock) {
        SyncState().also { state ->
            state.folders = folders.mapTo(ArrayList()) { entry ->
                FolderEntry().apply {
                    device = entry.device
                    project = entry.project
                    saved = entry.saved
                    manifest = entry.manifest
                }
            }
        }
    }

    override fun loadState(state: SyncState) {
        synchronized(lock) {
            folders = state.folders.filter { it.device.isNotEmpty() && it.project.isNotEmpty() }.toMutableList()
        }
    }

    /** What the project cache of [connection] holds of the project [projectId]; empty before the first command. */
    fun cacheManifest(connection: DeviceConnection, projectId: String): SyncManifest =
        synchronized(lock) { caches[connection]?.get(projectId) } ?: SyncManifest.EMPTY

    /** What the device folder of [projectId] on [deviceId] held after the last save. */
    fun folderManifest(deviceId: String, projectId: String): SyncManifest =
        SyncManifest.fromJson(synchronized(lock) { folders.firstOrNull { it.device == deviceId && it.project == projectId }?.manifest })

    /**
     * The archive for [command]: the files changed since the cache manifest (all of them when [full] or on the first
     * command of the connection), `deletedFiles` from the cache manifest and, for `save_project`, from the folder
     * manifest. Deleting a path that is not there is harmless for AutoJs6.
     */
    override fun pack(command: ProjectCommand, target: DeviceConnection, project: AutoJs6Project, full: Boolean): ProjectArchive {
        val cache = if (full) SyncManifest.EMPTY else cacheManifest(target, project.id)
        val archive = ProjectSync.diff(project.path, project.filter, cache)
        if (command != ProjectCommand.SAVE_PROJECT) return archive
        val current = archive.manifest.entries
        val gone = folderManifest(target.deviceId, project.id).entries.keys.filter { it !in current }
        if (gone.all { it in archive.deletedFiles }) return archive
        val deleted = (archive.deletedFiles + gone).distinct().sorted()
        return ProjectArchive(archive.zip, archive.md5, archive.modifiedFiles, deleted, archive.full, archive.manifest)
    }

    override fun sent(command: ProjectCommand, target: DeviceConnection, project: AutoJs6Project, archive: ProjectArchive) {
        synchronized(lock) {
            caches.getOrPut(target) { HashMap() }[project.id] = archive.manifest
            if (command != ProjectCommand.SAVE_PROJECT) return
            folders.removeAll { it.device == target.deviceId && it.project == project.id }
            folders.add(0, FolderEntry().apply {
                device = target.deviceId
                this.project = project.id
                saved = System.currentTimeMillis()
                manifest = archive.manifest.toJson()
            })
            while (folders.size > MAX_FOLDERS) folders.removeAt(folders.lastIndex)
        }
    }

    /** Forgets everything (tests). */
    fun clear() {
        synchronized(lock) {
            folders.clear()
            caches.clear()
        }
    }

    companion object {
        /** Device folders remembered per IDE project; the least recently saved go first. */
        const val MAX_FOLDERS: Int = 200

        @JvmStatic
        fun getInstance(project: Project): AutoJs6ProjectSync = project.getService(AutoJs6ProjectSync::class.java)
    }
}
