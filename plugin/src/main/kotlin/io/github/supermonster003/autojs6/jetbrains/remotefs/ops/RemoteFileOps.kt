package io.github.supermonster003.autojs6.jetbrains.remotefs.ops

import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressIndicator
import io.github.supermonster003.autojs6.devprotocol.RemoteAlreadyExistsException
import io.github.supermonster003.autojs6.devprotocol.request.RemotePaths
import io.github.supermonster003.autojs6.devprotocol.request.RequestMethod
import io.github.supermonster003.autojs6.devprotocol.unwrapProtocolError
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.remotefs.DeviceFileCache
import io.github.supermonster003.autojs6.jetbrains.remotefs.RemoteFileRef
import io.github.supermonster003.autojs6.jetbrains.remotefs.RemoteFsFutures.await
import io.github.supermonster003.autojs6.jetbrains.remotefs.copies.RemoteFiles

/**
 * File operations on device files (P5.3): new file, new folder, rename, delete, run. Blocking (a background task, or the
 * EDT in tests); errors are the typed protocol errors, shown with [io.github.supermonster003.autojs6.jetbrains.remotefs.RemoteFsErrors]
 * (T68). Afterwards the directory cache lists the changed folder again (both views follow) and the local copies of
 * renamed or deleted files are updated ([RemoteFiles.renamed], [RemoteFiles.deleted], T120).
 */
class RemoteFileOps(val cache: DeviceFileCache, val remoteFiles: RemoteFiles) {

    /** Creates an empty file [name] in [dir] (an existing name fails with "Already exists"). Returns its path. */
    fun createFile(deviceId: String, dir: String, name: String, indicator: ProgressIndicator? = null): String {
        val path = RemotePaths.join(dir, name)
        await(cache.requests(deviceId).write(path, ByteArray(0), create = true, overwrite = false, mkdirs = false), indicator)
        cache.invalidate(deviceId, dir)
        return path
    }

    /**
     * Creates the folder [name] in [dir]. `fs.mkdir` also succeeds for an existing folder, so the name is checked first
     * and a name in use fails with "Already exists" like a new file (T120).
     */
    fun createDirectory(deviceId: String, dir: String, name: String, indicator: ProgressIndicator? = null): String {
        val path = RemotePaths.join(dir, name)
        val requests = cache.requests(deviceId)
        if (await(requests.stat(path), indicator).exists) throw RemoteAlreadyExistsException(RequestMethod.FS_MKDIR, "Already exists: $path")
        await(requests.mkdir(path), indicator)
        cache.invalidate(deviceId, dir)
        return path
    }

    /** Renames [ref] within its folder (never replacing another file). Returns the new path. */
    fun rename(ref: RemoteFileRef, newName: String, indicator: ProgressIndicator? = null): String {
        require(!ref.isRoot) { "The roots cannot be renamed" }
        val parent = RemotePaths.dirname(ref.path)
        val newPath = RemotePaths.join(parent, newName)
        if (newPath == ref.path) return newPath
        await(cache.requests(ref.deviceId).rename(ref.path, newPath, overwrite = false), indicator)
        remoteFiles.renamed(ref.deviceId, ref.path, newPath)
        cache.drop(ref.deviceId, ref.path)
        cache.invalidate(ref.deviceId, parent)
        return newPath
    }

    /**
     * Deletes [refs], folders with everything in them (after the user confirmed). An entry inside a selected folder is
     * covered by the folder. Returns the failures; the other entries are deleted.
     */
    fun delete(refs: List<RemoteFileRef>, indicator: ProgressIndicator? = null): Map<RemoteFileRef, Throwable> {
        require(refs.none { it.isRoot }) { "The roots cannot be deleted" }
        val targets = refs.distinct().filter { ref ->
            refs.none { other -> other != ref && other.deviceId == ref.deviceId && other.isDirectory && RemotePaths.relativize(other.path, ref.path)?.isNotEmpty() == true }
        }
        val failures = LinkedHashMap<RemoteFileRef, Throwable>()
        indicator?.isIndeterminate = targets.size <= 1
        try {
            for ((index, ref) in targets.withIndex()) {
                indicator?.checkCanceled()
                indicator?.text2 = ref.path
                try {
                    await(cache.requests(ref.deviceId).delete(ref.path, recursive = ref.isDirectory), indicator)
                    remoteFiles.deleted(ref.deviceId, ref.path)
                    cache.drop(ref.deviceId, ref.path)
                } catch (e: ProcessCanceledException) {
                    throw e
                } catch (e: Exception) {
                    failures[ref] = unwrapProtocolError(e)
                }
                // One item: the indicator stays indeterminate, and setting a fraction on it is reported (E4 F17).
                if (targets.size > 1) indicator?.fraction = (index + 1).toDouble() / targets.size
            }
        } finally {
            targets.map { it.deviceId to RemotePaths.dirname(it.path) }.distinct().forEach { (deviceId, dir) -> cache.invalidate(deviceId, dir) }
        }
        return failures
    }

    /** Runs the script [path] on [deviceId] (`script.run`, the file on the device as it is). */
    fun run(deviceId: String, path: String, indicator: ProgressIndicator? = null) {
        await(cache.requests(deviceId).runScript(path), indicator)
    }

    companion object {
        /** Why [name] cannot name a device file or folder (`null`: it can), like the VSCode extension plus `.` and `..`. */
        fun nameProblem(name: String): String? = when {
            name.isBlank() -> AutoJs6Bundle.message("remotefs.name.empty")
            name.contains('/') || name.contains('\\') -> AutoJs6Bundle.message("remotefs.name.separator")
            name == "." || name == ".." -> AutoJs6Bundle.message("remotefs.name.dots")
            else -> null
        }
    }
}
