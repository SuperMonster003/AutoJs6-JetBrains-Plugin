package io.github.supermonster003.autojs6.devprotocol.sync

import io.github.supermonster003.autojs6.devprotocol.DevProtocolException
import io.github.supermonster003.autojs6.devprotocol.request.DeviceRequests
import io.github.supermonster003.autojs6.devprotocol.request.RemotePaths
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.ConcurrentSkipListMap

enum class ChangeKind { ADDED, MODIFIED }

/** A device file that differs from the local project. [relativePath] is POSIX, relative to the project root. */
data class RemoteChange(val relativePath: String, val kind: ChangeKind, val remotePath: String, val size: Long, val mtime: Long)

data class RemoteFileInfo(val path: String, val size: Long, val mtime: Long, val md5: String? = null)

data class LocalFileInfo(val path: Path, val size: Long)

/**
 * Result of comparing the device copy of a project with the local one. [missingOnDevice] are local files the device
 * does not have; they are only reported, never deleted (protocol.md 6.2).
 */
data class PullPlan(val remoteDir: String, val changes: List<RemoteChange>, val missingOnDevice: List<String>, val scanned: Int)

/** The project folder (`save_project` target) is not on the device. */
class RemoteProjectMissingException(val remoteDir: String, val deviceName: String) :
    DevProtocolException("Project folder $remoteDir does not exist on $deviceName; save the project to the device first")

/**
 * "Pull project changes from the device" (VSCode extension `pullCore.ts`, protocol.md 6.2): lists the device copy with
 * `fs.list { hash: true }`, honouring the project's ignore rule, and classifies files as added or modified.
 */
object ProjectPull {

    /** Same-size files without an md5 (older AutoJs6) are downloaded and compared up to this size. */
    const val MAX_CONTENT_COMPARE_SIZE: Long = 8L * 1024 * 1024

    /** `save_project` stores a project under `<workingDir>/<local directory name>`. */
    fun locateRemoteProject(requests: DeviceRequests, localDir: Path, deviceName: String): CompletableFuture<String> =
        requests.roots().thenCompose { roots ->
            val remoteDir = RemotePaths.join(roots.workingDir, localDir.fileName.toString())
            requests.stat(remoteDir).thenApply { stat ->
                if (!stat.exists || !stat.isDirectory) throw RemoteProjectMissingException(remoteDir, deviceName)
                remoteDir
            }
        }

    /**
     * Lists the device project recursively, keyed by relative POSIX path. Entries rejected by [filter] (applied to the
     * corresponding local path, like on the local side) are skipped; rejected directories are not descended.
     */
    fun listRemoteFiles(
        requests: DeviceRequests,
        remoteDir: String,
        localDir: Path,
        filter: ProjectFileFilter,
        hash: Boolean = true,
    ): CompletableFuture<Map<String, RemoteFileInfo>> {
        // Answers complete on the runtime's workers: a subdirectory's listing may be stored while its parent's
        // callback is still running, so the map must be thread-safe.
        val result = ConcurrentSkipListMap<String, RemoteFileInfo>()
        return visit(requests, remoteDir, remoteDir, localDir, filter, hash, result).thenApply { result.toSortedMap() }
    }

    private fun visit(
        requests: DeviceRequests,
        remoteDir: String,
        dir: String,
        localDir: Path,
        filter: ProjectFileFilter,
        hash: Boolean,
        result: MutableMap<String, RemoteFileInfo>,
    ): CompletableFuture<Void?> = requests.list(dir, hash = hash).thenCompose { listing ->
        val directories = ArrayList<String>()
        for (entry in listing.entries) {
            val relative = RemotePaths.relativize(remoteDir, entry.path)
            if (relative.isNullOrEmpty() || relative.startsWith("..")) continue
            val localPath = localDir.resolve(relative)
            if (!filter.accept(relative, localPath, entry.isDirectory)) continue
            if (entry.isDirectory) {
                directories.add(entry.path)
            } else {
                result[relative] = RemoteFileInfo(entry.path, entry.size, entry.mtime, entry.md5)
            }
        }
        // Subdirectories one after another, after this directory's files.
        directories.fold(CompletableFuture.completedFuture<Void?>(null)) { chain, path ->
            chain.thenCompose { visit(requests, remoteDir, path, localDir, filter, hash, result) }
        }
    }

    fun listLocalFiles(localDir: Path, filter: ProjectFileFilter): Map<String, LocalFileInfo> =
        ProjectWalker.walk(localDir, filter).associateTo(sortedMapOf()) { it.relativePath to LocalFileInfo(it.path, it.size) }

    /**
     * Missing locally is [ChangeKind.ADDED]; a different size or md5 is [ChangeKind.MODIFIED]. Without an md5, files of
     * the same size up to [MAX_CONTENT_COMPARE_SIZE] are read with [readRemote] and compared by content; larger ones
     * count as unchanged. Changes are sorted by path.
     */
    fun computeChanges(
        remote: Map<String, RemoteFileInfo>,
        local: Map<String, LocalFileInfo>,
        readRemote: (String) -> CompletableFuture<ByteArray>,
    ): CompletableFuture<Pair<List<RemoteChange>, List<String>>> {
        // Content comparisons complete on other threads while this loop is still adding the cheap results.
        val changes = ConcurrentLinkedQueue<RemoteChange>()
        var chain: CompletableFuture<Void?> = CompletableFuture.completedFuture(null)
        for ((relative, info) in remote) {
            fun change(kind: ChangeKind) = RemoteChange(relative, kind, info.path, info.size, info.mtime)
            val localInfo = local[relative]
            when {
                localInfo == null -> changes.add(change(ChangeKind.ADDED))
                localInfo.size != info.size -> changes.add(change(ChangeKind.MODIFIED))
                info.md5 != null -> if (Md5.ofFile(localInfo.path) != info.md5.lowercase()) changes.add(change(ChangeKind.MODIFIED))
                info.size <= MAX_CONTENT_COMPARE_SIZE -> chain = chain.thenCompose {
                    readRemote(info.path).thenAccept { bytes ->
                        if (!bytes.contentEquals(Files.readAllBytes(localInfo.path))) changes.add(change(ChangeKind.MODIFIED))
                    }
                }
            }
        }
        return chain.thenApply { changes.sortedBy { it.relativePath } to local.keys.filter { it !in remote }.sorted() }
    }

    /** Locates, lists both sides and compares. */
    fun plan(requests: DeviceRequests, localDir: Path, filter: ProjectFileFilter, deviceName: String): CompletableFuture<PullPlan> =
        locateRemoteProject(requests, localDir, deviceName).thenCompose { remoteDir ->
            listRemoteFiles(requests, remoteDir, localDir, filter).thenCompose { remote ->
                val local = listLocalFiles(localDir, filter)
                computeChanges(remote, local) { requests.readFile(it) }.thenApply { (changes, missing) ->
                    PullPlan(remoteDir, changes, missing, remote.size)
                }
            }
        }

    /**
     * The files of the device copy that the local project does not have (Q81 = B: "Resync" deletes the ones the user
     * checks), as [ChangeKind.ADDED], sorted by path. Names are compared exactly (the device is case-sensitive); ignored
     * files are left out on both sides; no md5 is needed. Fails with [RemoteProjectMissingException] without the folder.
     */
    fun deviceOnlyFiles(requests: DeviceRequests, localDir: Path, filter: ProjectFileFilter, deviceName: String): CompletableFuture<List<RemoteChange>> =
        locateRemoteProject(requests, localDir, deviceName).thenCompose { remoteDir ->
            listRemoteFiles(requests, remoteDir, localDir, filter, hash = false).thenApply { remote ->
                val local = listLocalFiles(localDir, filter)
                remote.filterKeys { it !in local }.map { (relative, info) -> RemoteChange(relative, ChangeKind.ADDED, info.path, info.size, info.mtime) }
            }
        }

    /** Writes a pulled file below [localDir], creating missing directories. */
    fun writeLocalFile(localDir: Path, relativePath: String, data: ByteArray): Path {
        val target = relativePath.split('/').fold(localDir) { dir, part -> dir.resolve(part) }
        require(target.normalize().startsWith(localDir.normalize())) { "Path $relativePath leaves the project" }
        target.parent?.let { Files.createDirectories(it) }
        Files.write(target, data)
        return target
    }
}
