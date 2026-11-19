package io.github.supermonster003.autojs6.jetbrains.remotefs.ops

import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.util.SystemInfo
import io.github.supermonster003.autojs6.devprotocol.RemoteNotADirectoryException
import io.github.supermonster003.autojs6.devprotocol.TransferCancelledException
import io.github.supermonster003.autojs6.devprotocol.request.CancellationFlag
import io.github.supermonster003.autojs6.devprotocol.request.RemotePaths
import io.github.supermonster003.autojs6.devprotocol.request.RequestMethod
import io.github.supermonster003.autojs6.devprotocol.unwrapProtocolError
import io.github.supermonster003.autojs6.jetbrains.remotefs.DeviceFileCache
import io.github.supermonster003.autojs6.jetbrains.remotefs.RemoteFileRef
import io.github.supermonster003.autojs6.jetbrains.remotefs.RemoteFsErrors
import io.github.supermonster003.autojs6.jetbrains.remotefs.RemoteFsFutures.await
import io.github.supermonster003.autojs6.jetbrains.remotefs.RemoteFsFutures.awaitTransfer
import io.github.supermonster003.autojs6.jetbrains.remotefs.copies.RemoteCopies
import io.github.supermonster003.autojs6.jetbrains.remotefs.copies.RemoteFiles
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes

/**
 * What uploading local files and folders into the device folder [target] does (P5.4): [directories] in the order they
 * are created (parents first, empty folders included), then [files]. Symbolic links (and junctions) and special files
 * are not followed but [skipped]: a link can point back into the folder or outside it.
 */
class UploadPlan(val target: String, val directories: List<String>, val files: List<UploadFile>, val skipped: List<Path>) {

    data class UploadFile(val local: Path, val remote: String, val size: Long)

    val totalBytes: Long get() = files.sumOf { it.size }

    companion object {
        /** Walks [sources] (files or folders) without following links; entries of a folder by name. */
        fun of(sources: List<Path>, target: String): UploadPlan {
            val directories = ArrayList<String>()
            val files = ArrayList<UploadFile>()
            val skipped = ArrayList<Path>()
            fun visit(path: Path, remote: String) {
                val attributes = try {
                    Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                } catch (e: IOException) {
                    skipped.add(path)
                    return
                }
                when {
                    attributes.isSymbolicLink || attributes.isOther -> skipped.add(path)
                    attributes.isDirectory -> {
                        directories.add(remote)
                        val children = try {
                            Files.list(path).use { stream -> stream.toList() }.sortedBy { it.fileName.toString() }
                        } catch (e: IOException) {
                            skipped.add(path)
                            return
                        }
                        for (child in children) visit(child, RemotePaths.join(remote, child.fileName.toString()))
                    }
                    attributes.isRegularFile -> files.add(UploadFile(path, remote, attributes.size()))
                    else -> skipped.add(path)
                }
            }
            for (source in sources) {
                val name = source.fileName?.toString()
                if (name == null) skipped.add(source) else visit(source, RemotePaths.join(target, name))
            }
            return UploadPlan(target, directories, files, skipped)
        }
    }
}

/** Device files and folders to download into a local folder (P5.5): [directories] to create, then [files]. */
class DownloadPlan(val directories: List<Path>, val files: List<DownloadFile>, val failures: List<Pair<String, String>>) {

    data class DownloadFile(val remote: String, val local: Path, val size: Long)

    val totalBytes: Long get() = files.sumOf { it.size }
}

/** What a transfer did: counts, entries that failed (path and text), whether it was cancelled. */
class TransferOutcome {
    var files: Int = 0
    var directories: Int = 0
    var bytes: Long = 0
    var skipped: Int = 0
    val failures: MutableList<Pair<String, String>> = ArrayList()

    /** The user cancelled; entries done before stay ([incomplete]: a device file cut short by the cancel, P5.6). */
    var cancelled: Boolean = false
    var incomplete: String? = null
}

/**
 * Uploads and downloads of files and folders (P5.4 - P5.6). Files larger than 1 MiB go in 1 MiB pieces when the device
 * declares `fs.chunked`, with progress per piece; a cancel stops between two pieces, waits for the one in flight and
 * keeps what was transferred before (T121). Entries that fail are reported and the others still transferred.
 */
class RemoteTransfers(val cache: DeviceFileCache) {

    /**
     * Uploads [plan] to [deviceId]: an existing folder of the same name is merged into, an existing file of the same
     * name is replaced; a file where a folder should go fails that folder (and what is in it).
     */
    fun upload(deviceId: String, plan: UploadPlan, indicator: ProgressIndicator?): TransferOutcome {
        val requests = cache.requests(deviceId)
        val outcome = TransferOutcome().apply { skipped = plan.skipped.size }
        val failedDirectories = ArrayList<String>()
        val created = HashSet<String>()
        val total = plan.totalBytes
        var done = 0L
        indicator?.isIndeterminate = false
        try {
            for (dir in plan.directories) {
                if (indicator?.isCanceled == true) {
                    outcome.cancelled = true
                    break
                }
                if (failedDirectories.any { RemotePaths.relativize(it, dir) != null }) continue
                indicator?.text2 = dir
                try {
                    // A folder created just now has nothing in it yet; others may exist (merge) or be a file.
                    val stat = if (RemotePaths.dirname(dir) in created) null else awaitTransfer(requests.stat(dir), indicator, null)
                    when {
                        stat?.exists == true && stat.isDirectory -> Unit
                        stat?.exists == true -> throw RemoteNotADirectoryException(RequestMethod.FS_MKDIR, "Not a directory: $dir")
                        else -> {
                            awaitTransfer(requests.mkdir(dir), indicator, null)
                            created.add(dir)
                            outcome.directories++
                        }
                    }
                } catch (e: Exception) {
                    failedDirectories.add(dir)
                    outcome.failures.add(dir to RemoteFsErrors.describe(e))
                }
            }
            for (file in plan.files) {
                if (outcome.cancelled || indicator?.isCanceled == true) {
                    outcome.cancelled = true
                    break
                }
                if (failedDirectories.any { RemotePaths.relativize(it, file.remote) != null }) continue
                indicator?.text2 = file.remote
                val start = done
                val cancel = CancellationFlag()
                try {
                    val content = Files.readAllBytes(file.local)
                    awaitTransfer(requests.writeFile(file.remote, content, create = true, overwrite = true, progress = { sent, _ ->
                        if (total > 0) indicator?.fraction = (start + sent).toDouble() / total
                    }, cancel = cancel), indicator, cancel)
                    outcome.files++
                    outcome.bytes += content.size
                } catch (e: TransferCancelledException) {
                    outcome.cancelled = true
                    if (e.deviceFileMayBeIncomplete) outcome.incomplete = file.remote
                    break
                } catch (e: Exception) {
                    outcome.failures.add(file.remote to RemoteFsErrors.describe(e))
                }
                done = start + file.size
                if (total > 0) indicator?.fraction = done.toDouble() / total
            }
        } finally {
            cache.reloadListed(deviceId, plan.directories + plan.files.map { RemotePaths.dirname(it.remote) })
            cache.invalidate(deviceId, plan.target)
        }
        return outcome
    }

    /**
     * Lists what downloading [refs] of [deviceId] into the local folder [target] takes: folders recursively (a folder
     * that cannot be listed is a failure, the rest goes on). Local names: characters Windows does not allow become `_`;
     * names that only differ in case (on a file system that ignores case) or by those characters get `~n` (T121).
     */
    fun planDownload(deviceId: String, refs: List<RemoteFileRef>, target: Path, indicator: ProgressIndicator?): DownloadPlan {
        val requests = cache.requests(deviceId)
        val directories = ArrayList<Path>()
        val files = ArrayList<DownloadPlan.DownloadFile>()
        val failures = ArrayList<Pair<String, String>>()
        val names = LocalNames()
        fun visitDirectory(remote: String, local: Path) {
            indicator?.checkCanceled()
            indicator?.text2 = remote
            directories.add(local)
            val listing = try {
                await(requests.list(remote), indicator)
            } catch (e: Exception) {
                if (e is ProcessCanceledException) throw e
                failures.add(remote to RemoteFsErrors.describe(e))
                return
            }
            for (entry in listing.entries.sortedBy { it.name }) {
                val child = names.child(local, entry.name)
                if (entry.isDirectory) visitDirectory(entry.path, child) else files.add(DownloadPlan.DownloadFile(entry.path, child, entry.size))
            }
        }
        for (ref in refs.distinct().filter { ref -> refs.none { it != ref && it.isDirectory && RemotePaths.relativize(it.path, ref.path)?.isNotEmpty() == true } }) {
            val local = names.child(target, RemotePaths.basename(ref.path).ifEmpty { "device" })
            if (ref.isDirectory) visitDirectory(ref.path, local) else files.add(DownloadPlan.DownloadFile(ref.path, local, ref.size))
        }
        return DownloadPlan(directories, files, failures)
    }

    /** Downloads [plan]: each file is written whole through a temporary file, so a cancel leaves no half file. */
    fun download(deviceId: String, plan: DownloadPlan, indicator: ProgressIndicator?): TransferOutcome {
        val requests = cache.requests(deviceId)
        val outcome = TransferOutcome()
        outcome.failures.addAll(plan.failures)
        val failedDirectories = ArrayList<Path>()
        for (dir in plan.directories) {
            try {
                Files.createDirectories(dir)
                outcome.directories++
            } catch (e: IOException) {
                failedDirectories.add(dir)
                outcome.failures.add(dir.toString() to (e.message ?: e.javaClass.simpleName))
            }
        }
        val total = plan.totalBytes
        var done = 0L
        indicator?.isIndeterminate = false
        for (file in plan.files) {
            if (indicator?.isCanceled == true) {
                outcome.cancelled = true
                break
            }
            if (failedDirectories.any { file.local.startsWith(it) }) continue
            indicator?.text2 = file.remote
            val start = done
            val cancel = CancellationFlag()
            try {
                val content = awaitTransfer(requests.readFile(file.remote, { received, _ ->
                    if (total > 0) indicator?.fraction = (start + received).toDouble() / total
                }, cancel), indicator, cancel)
                RemoteFiles.writeLocal(file.local, content)
                outcome.files++
                outcome.bytes += content.size
            } catch (e: TransferCancelledException) {
                outcome.cancelled = true
                break
            } catch (e: Exception) {
                outcome.failures.add(file.remote to describe(e))
            }
            done = start + file.size
            if (total > 0) indicator?.fraction = done.toDouble() / total
        }
        return outcome
    }

    private fun describe(e: Exception): String = if (e is IOException) (e.message ?: e.javaClass.simpleName) else RemoteFsErrors.describe(unwrapProtocolError(e))

    /** Unique local names within one download (see [planDownload]). */
    private class LocalNames {
        private val used = HashSet<String>()

        fun child(dir: Path, name: String): Path {
            val clean = RemoteCopies.cleanSegment(name)
            var candidate = dir.resolve(clean)
            var n = 2
            while (!used.add(key(candidate))) {
                val dot = clean.lastIndexOf('.').takeIf { it > 0 } ?: clean.length
                candidate = dir.resolve(clean.substring(0, dot) + "~" + n++ + clean.substring(dot))
            }
            return candidate
        }

        private fun key(path: Path): String = path.toString().let { if (SystemInfo.isFileSystemCaseSensitive) it else it.lowercase() }
    }
}
