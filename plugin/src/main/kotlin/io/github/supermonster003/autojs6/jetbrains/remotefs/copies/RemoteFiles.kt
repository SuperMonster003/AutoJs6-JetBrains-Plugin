package io.github.supermonster003.autojs6.jetbrains.remotefs.copies

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.util.Computable
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.EditorNotifications
import com.intellij.util.concurrency.AppExecutorUtil
import io.github.supermonster003.autojs6.devprotocol.NotConnectedException
import io.github.supermonster003.autojs6.devprotocol.RemoteIsADirectoryException
import io.github.supermonster003.autojs6.devprotocol.RemoteNotFoundException
import io.github.supermonster003.autojs6.devprotocol.request.CancellationFlag
import io.github.supermonster003.autojs6.devprotocol.request.DeviceRequests
import io.github.supermonster003.autojs6.devprotocol.request.RemotePaths
import io.github.supermonster003.autojs6.devprotocol.request.RemoteStat
import io.github.supermonster003.autojs6.devprotocol.request.RequestMethod
import io.github.supermonster003.autojs6.jetbrains.remotefs.DeviceFileCache
import io.github.supermonster003.autojs6.jetbrains.remotefs.DeviceFilesService
import io.github.supermonster003.autojs6.jetbrains.remotefs.RemoteFsErrors
import io.github.supermonster003.autojs6.jetbrains.remotefs.RemoteFsFutures
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/** The device file is larger than files opened in the editor ([RemoteFiles.openLimit]); "Download" saves it instead. */
class TooLargeException(val path: String, val size: Long, val limit: Long) : Exception("$path is $size bytes (limit $limit)")

/**
 * Local copies of device files kept in step with the device (P5.2, Q30 = A, T116 - T118).
 *
 * - [fetch] checks the device file (`fs.stat`) and downloads it, or reuses the copy when it is unchanged or has
 *   unsent changes, before the copy is opened in the editor with the local file system.
 * - A save of a copy ([saved]) is uploaded in the background, one at a time: first the device file is compared with
 *   the one the copy is based on (mtime and size, and when only mtime differs the md5 of `fs.list { hash }`); another
 *   file there, or none, is a conflict the user settles ([overwrite], [useDeviceVersion], [discard]).
 * - Without a connection, or when the upload fails, the copy stays unsent ("Not uploaded yet" banner, [retry]) and is
 *   uploaded when the device connects again; the table survives restarts ([RemoteCopies]).
 * - A synced copy is deleted a little after its last editor closes ([closed], [release]).
 *
 * The application has one instance ([app], held by [DeviceFilesService]); tests make their own with a device service,
 * a cache and a folder of their own. Platform extensions find a file in every live instance ([copyOf]).
 */
class RemoteFiles(val cache: DeviceFileCache, val copies: RemoteCopies, parent: Disposable) : Disposable {

    /** Files larger than this are not opened in the editor (T117). */
    @Volatile var openLimit: Long = OPEN_LIMIT

    @Volatile private var disposed = false
    private val uploads = AppExecutorUtil.createBoundedApplicationPoolExecutor("AutoJs6 device file uploads", AppExecutorUtil.getAppExecutorService(), 1, this)
    private val queued: MutableSet<RemoteCopy> = ConcurrentHashMap.newKeySet()
    private val connected: MutableSet<String> = HashSet()

    init {
        Disposer.register(parent, this)
        ENGINES.add(this)
        cache.addListener({ change -> if (change.path == null) devicesChanged() }, this)
        devicesChanged()
    }

    /** The local file of [copy] (refreshed into the VFS when new). */
    fun localFile(copy: RemoteCopy): VirtualFile? = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(Path.of(copy.localPath))

    /**
     * An up-to-date local copy of [path] on [deviceId] (blocking: a background thread, or the EDT in tests). A copy with
     * unsent changes (or unsaved edits) is used as it is, so is one whose device file did not change; otherwise the file
     * is downloaded, in pieces with progress when large (P5.6). A disconnected device still opens an existing copy.
     */
    fun fetch(deviceId: String, path: String, indicator: ProgressIndicator? = null): RemoteCopy {
        val existing = copies.find(deviceId, path)
        val requests = try {
            cache.requests(deviceId)
        } catch (e: NotConnectedException) {
            if (existing != null && Files.isRegularFile(Path.of(existing.localPath))) return touch(existing)
            throw e
        }
        val stat = await(requests.stat(path), indicator)
        if (!stat.exists) throw RemoteNotFoundException(RequestMethod.FS_STAT, "Not found: $path")
        if (stat.isDirectory) throw RemoteIsADirectoryException(RequestMethod.FS_READ, "Is a directory: $path")
        if (existing != null && Files.isRegularFile(Path.of(existing.localPath))) {
            existing.lastChecked = System.currentTimeMillis()
            val unchanged = stat.mtime == existing.baseMtime && stat.size == existing.baseSize
            if (unchanged || existing.state != RemoteCopy.State.SYNCED || isModified(existing)) return touch(existing)
        }
        if (stat.size > openLimit) throw TooLargeException(path, stat.size, openLimit)
        return download(deviceId, path, requests, stat, existing, indicator)
    }

    private fun download(deviceId: String, path: String, requests: DeviceRequests, stat: RemoteStat, existing: RemoteCopy?, indicator: ProgressIndicator?): RemoteCopy {
        val cancel = CancellationFlag()
        indicator?.isIndeterminate = true
        val content = await(requests.readFile(path, { done, total ->
            if (indicator != null && total > 0) {
                indicator.isIndeterminate = false
                indicator.fraction = done.toDouble() / total
            }
        }, cancel), indicator, cancel)
        val local = existing?.let { Path.of(it.localPath) } ?: copies.localPathFor(deviceId, path)
        writeLocal(local, content)
        val copy = existing ?: RemoteCopy(deviceId, cache.device(deviceId)?.name ?: deviceId, path, local.toString(), 0, 0, "")
        copy.synced(stat.mtime, content)
        copy.lastChecked = System.currentTimeMillis()
        copy.lastUsed = System.currentTimeMillis()
        copies.put(copy)
        localFile(copy)?.let { VfsUtil.markDirtyAndRefresh(false, false, false, it) }
        notifyEditors(copy)
        return copy
    }

    /** The current device content of [copy] (blocking), for "Compare". */
    fun readDevice(copy: RemoteCopy, indicator: ProgressIndicator?): ByteArray {
        val cancel = CancellationFlag()
        return await(cache.requests(copy.deviceId).readFile(copy.remotePath, null, cancel), indicator, cancel)
    }

    /** [file] was saved: upload it if it is a copy. A copy in conflict waits for the user's choice. */
    fun saved(file: VirtualFile): Boolean {
        val copy = copies.find(file) ?: return false
        copy.lastUsed = System.currentTimeMillis()
        if (copy.state == RemoteCopy.State.CONFLICT) copies.save() else queueUpload(copy)
        return true
    }

    /** Uploads an unsent copy again ("Retry"). */
    fun retry(copy: RemoteCopy) = queueUpload(copy)

    /** Uploads [copy] without comparing with the device file ("Overwrite device file", "Upload again"). */
    fun overwrite(copy: RemoteCopy): Future<*> = uploads.submit { upload(copy, overwrite = true) }

    /** Replaces the copy (and unsaved edits) with the device file ("Use device version"). */
    fun useDeviceVersion(copy: RemoteCopy): Future<*> = uploads.submit {
        if (disposed || copies.find(copy.localPath) !== copy) return@submit
        try {
            val requests = cache.requests(copy.deviceId)
            val stat = await(requests.stat(copy.remotePath), null)
            if (!stat.exists) throw RemoteNotFoundException(RequestMethod.FS_STAT, "Not found: ${copy.remotePath}")
            val content = await(requests.readFile(copy.remotePath), null)
            discardUnsavedEdits(copy)
            writeLocal(Path.of(copy.localPath), content)
            localFile(copy)?.let { VfsUtil.markDirtyAndRefresh(false, false, false, it) }
            update(copy) { synced(stat.mtime, content) }
        } catch (e: Throwable) {
            if (e is InterruptedException) throw e
            update(copy) { error = RemoteFsErrors.describe(e) }
        }
    }

    /** Closes the copy's editors and deletes it, unsent changes included ("Discard local copy"). Call on the EDT. */
    fun discard(copy: RemoteCopy) {
        val file = LocalFileSystem.getInstance().findFileByNioFile(Path.of(copy.localPath))
        if (file != null) {
            for (project in ProjectManager.getInstance().openProjects) if (!project.isDisposed) FileEditorManager.getInstance(project).closeFile(file)
            FileDocumentManager.getInstance().getCachedDocument(file)?.let { FileDocumentManager.getInstance().reloadFromDisk(it) }
        }
        copies.remove(copy, deleteFile = true)
        refreshRoot()
    }

    /**
     * Deletes [copy] when it is synced and no editor shows it (T118). Returns whether it was deleted. Call on the EDT.
     */
    fun release(copy: RemoteCopy): Boolean {
        if (copy.state != RemoteCopy.State.SYNCED || copy in queued || copies.find(copy.localPath) !== copy) return false
        val file = LocalFileSystem.getInstance().findFileByNioFile(Path.of(copy.localPath))
        if (file != null && (isOpen(file) || FileDocumentManager.getInstance().isFileModified(file))) return false
        copies.remove(copy, deleteFile = true)
        refreshRoot()
        return true
    }

    /** An editor of [file] opened: re-check a synced copy the opener did not check just now (restored tabs). */
    fun opened(file: VirtualFile) {
        val copy = copies.find(file) ?: return
        copy.lastUsed = System.currentTimeMillis()
        val recent = System.currentTimeMillis() - copy.lastChecked < CHECK_INTERVAL_MILLIS
        if (copy.state != RemoteCopy.State.SYNCED || recent || cache.connection(copy.deviceId) == null) return
        AppExecutorUtil.getAppExecutorService().execute {
            try {
                fetch(copy.deviceId, copy.remotePath)
            } catch (e: RemoteNotFoundException) {
                update(copy) { state = RemoteCopy.State.CONFLICT; deviceDeleted = true }
            } catch (e: Throwable) {
                LOG.info("Cannot check ${copy.remotePath} on ${copy.deviceName}: $e")
            }
        }
    }

    /** An editor of [file] closed in [project]: release the copy a little later unless the project is closing. */
    fun closed(project: Project, file: VirtualFile) {
        val copy = copies.find(file) ?: return
        if (isClosing(project)) return
        AppExecutorUtil.getAppScheduledExecutorService().schedule({
            ApplicationManager.getApplication().invokeLater({
                if (!disposed && !isClosing(project)) release(copy)
            }, ModalityState.nonModal())
        }, RELEASE_DELAY_SECONDS, TimeUnit.SECONDS)
    }

    /**
     * Device files under [oldPath] were renamed or moved to [newPath] (P5.3): their copies follow, so that the tab title
     * and later uploads use the new path. The local files stay where they are (T120).
     */
    fun renamed(deviceId: String, oldPath: String, newPath: String) {
        val moved = copies.all.filter { it.deviceId == deviceId }.mapNotNull { copy ->
            RemotePaths.relativize(oldPath, copy.remotePath)?.let { rest -> copy to (if (rest.isEmpty()) newPath else RemotePaths.join(newPath, rest)) }
        }
        if (moved.isEmpty()) return
        for ((copy, path) in moved) copy.remotePath = path
        copies.save()
        for ((copy, _) in moved) notifyEditors(copy, retitle = true)
    }

    /**
     * Device files under [path] were deleted (P5.3, T120). Synced copies without unsaved edits are closed and removed;
     * the others keep the user's changes as "deleted on the device" (banner: upload again or discard, T119).
     */
    fun deleted(deviceId: String, path: String) {
        val affected = copies.all.filter { it.deviceId == deviceId && RemotePaths.relativize(path, it.remotePath) != null }
        if (affected.isEmpty()) return
        ApplicationManager.getApplication().invokeLater({
            for (copy in affected) {
                if (disposed || copies.find(copy.localPath) !== copy) continue
                val file = LocalFileSystem.getInstance().findFileByNioFile(Path.of(copy.localPath))
                val edited = file != null && FileDocumentManager.getInstance().isFileModified(file)
                if (copy.state == RemoteCopy.State.SYNCED && copy !in queued && !edited) {
                    discard(copy)
                } else {
                    update(copy) { state = RemoteCopy.State.CONFLICT; deviceDeleted = true }
                }
            }
        }, ModalityState.nonModal())
    }

    private fun queueUpload(copy: RemoteCopy) {
        if (!queued.add(copy)) return
        uploads.execute {
            queued.remove(copy)
            upload(copy, overwrite = false)
        }
    }

    private fun upload(copy: RemoteCopy, overwrite: Boolean) {
        if (disposed || copies.find(copy.localPath) !== copy) return
        val requests = try {
            cache.requests(copy.deviceId)
        } catch (e: NotConnectedException) {
            update(copy) { state = RemoteCopy.State.PENDING; error = RemoteFsErrors.describe(e) }
            return
        }
        update(copy) { state = RemoteCopy.State.UPLOADING; error = null }
        try {
            if (!overwrite && changedOnDevice(requests, copy)) {
                update(copy) { state = RemoteCopy.State.CONFLICT }
                return
            }
            val content = Files.readAllBytes(Path.of(copy.localPath))
            val result = await(requests.writeFile(copy.remotePath, content), null)
            val mtime = if (result.mtime > 0) result.mtime else await(requests.stat(copy.remotePath), null).mtime
            update(copy) { synced(mtime, content) }
            cache.invalidate(copy.deviceId, parentOf(copy.remotePath))
        } catch (e: Throwable) {
            if (e is InterruptedException) throw e
            update(copy) { state = RemoteCopy.State.PENDING; error = RemoteFsErrors.describe(e) }
        }
    }

    /** Whether the device file is not the one [copy] is based on: deleted, or other content (mtime and size, then md5). */
    private fun changedOnDevice(requests: DeviceRequests, copy: RemoteCopy): Boolean {
        val stat = await(requests.stat(copy.remotePath), null)
        copy.deviceDeleted = !stat.exists
        if (!stat.exists) return true
        if (stat.isDirectory) throw RemoteIsADirectoryException(RequestMethod.FS_WRITE, "Is a directory: ${copy.remotePath}")
        if (stat.mtime == copy.baseMtime && stat.size == copy.baseSize) return false
        if (stat.size != copy.baseSize || copy.baseMd5.isEmpty() || stat.size > HASH_LIMIT) return true
        val listing = await(requests.list(parentOf(copy.remotePath), hash = true), null)
        val md5 = listing.entries.firstOrNull { it.path == copy.remotePath || it.name == copy.name }?.md5
        return md5 == null || !md5.equals(copy.baseMd5, ignoreCase = true)
    }

    @Synchronized
    private fun devicesChanged() {
        if (disposed) return
        val now = cache.devices.filter { it.isConnected }.map { it.id }.toSet()
        val changed = (now - connected) + (connected - now)
        val added = now - connected
        connected.clear()
        connected.addAll(now)
        var renamed = false
        for (copy in copies.all) {
            cache.device(copy.deviceId)?.name?.takeIf { it != copy.deviceName }?.let { copy.deviceName = it; renamed = true }
            if (copy.deviceId in added && copy.state == RemoteCopy.State.PENDING) queueUpload(copy)
            if (copy.deviceId in changed) notifyEditors(copy)
        }
        if (renamed) copies.save()
    }

    private fun touch(copy: RemoteCopy): RemoteCopy {
        copy.lastUsed = System.currentTimeMillis()
        copies.save()
        return copy
    }

    private fun update(copy: RemoteCopy, change: RemoteCopy.() -> Unit) {
        copy.change()
        if (copies.find(copy.localPath) === copy) copies.save()
        notifyEditors(copy)
    }

    private fun isModified(copy: RemoteCopy): Boolean = ApplicationManager.getApplication().runReadAction(Computable {
        val file = LocalFileSystem.getInstance().findFileByNioFile(Path.of(copy.localPath))
        file != null && FileDocumentManager.getInstance().isFileModified(file)
    })

    private fun isOpen(file: VirtualFile): Boolean =
        ProjectManager.getInstance().openProjects.any { !it.isDisposed && FileEditorManager.getInstance(it).isFileOpen(file) }

    /** Reloads an edited document of [copy] from disk first, so that replacing the file does not ask about a conflict. */
    private fun discardUnsavedEdits(copy: RemoteCopy) {
        ApplicationManager.getApplication().invokeAndWait({
            val file = LocalFileSystem.getInstance().findFileByNioFile(Path.of(copy.localPath)) ?: return@invokeAndWait
            val manager = FileDocumentManager.getInstance()
            manager.getCachedDocument(file)?.takeIf { manager.isDocumentUnsaved(it) }?.let { manager.reloadFromDisk(it) }
        }, ModalityState.defaultModalityState())
    }

    private fun refreshRoot() {
        LocalFileSystem.getInstance().findFileByNioFile(copies.root)?.let { VfsUtil.markDirtyAndRefresh(true, true, false, it) }
    }

    /** Updates the banners of [copy] in every open project, with [retitle] also the tab titles (any thread). */
    private fun notifyEditors(copy: RemoteCopy, retitle: Boolean = false) {
        ApplicationManager.getApplication().invokeLater({
            val file = LocalFileSystem.getInstance().findFileByNioFile(Path.of(copy.localPath)) ?: return@invokeLater
            for (project in ProjectManager.getInstance().openProjects) {
                if (project.isDisposed) continue
                EditorNotifications.getInstance(project).updateNotifications(file)
                if (retitle) FileEditorManager.getInstance(project).updateFilePresentation(file)
            }
        }, ModalityState.any())
    }

    override fun dispose() {
        disposed = true
        ENGINES.remove(this)
    }

    companion object {
        private val LOG = logger<RemoteFiles>()

        /** Same as the IDE's limit for loading file content (20 MB). */
        const val OPEN_LIMIT: Long = 20L * 1024 * 1024

        /** AutoJs6 only computes md5 in `fs.list { hash }` up to 16 MB. */
        const val HASH_LIMIT: Long = 16L * 1024 * 1024

        /** A copy opened by the opener was checked just now; restored tabs are checked when opened. */
        private const val CHECK_INTERVAL_MILLIS = 5_000L

        /** A closed copy is kept this long, for reopening it right away. */
        const val RELEASE_DELAY_SECONDS: Long = 10

        private val ENGINES = CopyOnWriteArrayList<RemoteFiles>()
        private val CLOSING: MutableSet<Project> = ConcurrentHashMap.newKeySet()

        /** Set once the application is exiting; `Application.isExitInProgress` is internal API. */
        @Volatile private var exiting = false

        fun app(): RemoteFiles = DeviceFilesService.getInstance().remoteFiles

        /**
         * The instance holding [file] as a local copy, with the copy. [create] = false does not start the application's
         * instance just for this (a save listener runs for every saved file).
         */
        fun copyOf(file: VirtualFile?, create: Boolean = true): Pair<RemoteFiles, RemoteCopy>? {
            if (file == null || !file.isInLocalFileSystem || file.isDirectory) return null
            if (create) app()
            for (engine in ENGINES) engine.copies.find(file)?.let { return engine to it }
            return null
        }

        fun projectClosing(project: Project) {
            CLOSING.add(project)
        }

        fun projectClosed(project: Project) {
            CLOSING.remove(project)
        }

        fun appWillBeClosed() {
            exiting = true
        }

        private fun isClosing(project: Project): Boolean =
            project.isDisposed || project in CLOSING || exiting

        fun parentOf(path: String): String = path.substringBeforeLast('/', "").ifEmpty { "/" }

        /** Writes [content] to [path] through a temporary file, so that a reader never sees half a file. */
        internal fun writeLocal(path: Path, content: ByteArray) {
            Files.createDirectories(path.parent)
            val temp = path.resolveSibling(path.fileName.toString() + ".autojs6-tmp")
            Files.write(temp, content)
            Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }

        /** Waits for [future], polling [indicator] for a cancel (which also stops a chunked transfer via [cancel]). */
        private fun <T> await(future: CompletableFuture<T>, indicator: ProgressIndicator?, cancel: CancellationFlag? = null): T =
            RemoteFsFutures.await(future, indicator, cancel)
    }
}
