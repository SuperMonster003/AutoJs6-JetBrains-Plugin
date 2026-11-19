package io.github.supermonster003.autojs6.jetbrains.remotefs.copies

import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * A local copy of a device file (P5.2, Q30 = A). [baseMtime], [baseSize] and [baseMd5] describe the device file the copy
 * was last downloaded from or uploaded to; a save compares the device file with them before uploading (conflict).
 */
class RemoteCopy(
    val deviceId: String,
    @Volatile var deviceName: String,
    @Volatile var remotePath: String,
    val localPath: String,
    @Volatile var baseMtime: Long,
    @Volatile var baseSize: Long,
    @Volatile var baseMd5: String,
) {
    enum class State {
        /** Same as the device file it came from (or was last uploaded to). */
        SYNCED,

        /** Saved but not uploaded yet: device disconnected, or the upload failed ([error]). */
        PENDING,

        /** An upload is running. */
        UPLOADING,

        /** The device file changed (or was deleted) since [baseMtime]; the user decides. */
        CONFLICT,
    }

    @Volatile var state: State = State.SYNCED
    @Volatile var error: String? = null
    @Volatile var lastUsed: Long = System.currentTimeMillis()

    /** When the device file was last compared with [baseMtime] (not stored). */
    @Volatile var lastChecked: Long = 0

    /** The device file no longer exists (a conflict of its own: re-create or drop). */
    @Volatile var deviceDeleted: Boolean = false

    val name: String get() = remotePath.substringAfterLast('/')

    /** The copy now holds [content], which is also the device file with [mtime]. */
    fun synced(mtime: Long, content: ByteArray) {
        baseMtime = mtime
        baseSize = content.size.toLong()
        baseMd5 = RemoteCopies.md5(content)
        state = State.SYNCED
        error = null
        deviceDeleted = false
    }
}

/**
 * The local copies of device files and where they live (P5.2): `<IDE system directory>/autojs6/remote-copies/<device
 * key>/<device path>` ([defaultRoot]), device key = the cleaned device id + a hash (T116). The table of copies is kept in
 * `index.json` next to them so that unsent saves survive an IDE restart. Synced copies no longer open are removed by
 * [RemoteFiles.release]; unsent ones stay until they are uploaded or the user drops them. Not thread-confined; changes
 * of one copy's fields are followed by [save].
 */
class RemoteCopies(val root: Path) {

    private val index: Path get() = root.resolve("index.json")
    private val records = ConcurrentHashMap<String, RemoteCopy>()
    private val gson = GsonBuilder().setPrettyPrinting().create()

    init {
        load()
    }

    val all: List<RemoteCopy> get() = records.values.toList()

    fun find(file: VirtualFile?): RemoteCopy? = file?.takeIf { it.isInLocalFileSystem }?.let { records[keyOf(it.path)] }

    fun find(localPath: String): RemoteCopy? = records[keyOf(localPath)]

    fun find(deviceId: String, remotePath: String): RemoteCopy? =
        records.values.firstOrNull { it.deviceId == deviceId && it.remotePath == remotePath }

    fun isCopy(file: VirtualFile?): Boolean = find(file) != null

    /**
     * Local path for [remotePath] on [deviceId]: the existing copy's, or a new one. Characters Windows does not allow in
     * names become `_`; a path taken by another device file (only differing in case, or by those characters) gets a
     * `~n` suffix before the extension.
     */
    fun localPathFor(deviceId: String, remotePath: String): Path {
        find(deviceId, remotePath)?.let { return Path.of(it.localPath) }
        val segments = remotePath.trim('/').split('/').filter { it.isNotEmpty() }.map(::cleanSegment)
        var path = segments.fold(root.resolve(deviceKey(deviceId))) { dir, segment -> dir.resolve(segment) }
        var n = 2
        while (records[keyOf(path.toString())] != null) {
            val name = segments.last()
            val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
            path = path.resolveSibling(name.substring(0, dot) + "~" + n++ + name.substring(dot))
        }
        return path
    }

    fun put(copy: RemoteCopy) {
        records[keyOf(copy.localPath)] = copy
        save()
    }

    /** Forgets [copy]; with [deleteFile] also removes the local file (and empty parent folders up to the root). */
    fun remove(copy: RemoteCopy, deleteFile: Boolean) {
        records.remove(keyOf(copy.localPath), copy)
        if (deleteFile) deleteLocal(Path.of(copy.localPath))
        save()
    }

    @Synchronized
    fun save() {
        try {
            Files.createDirectories(root)
            val stored = records.values.map {
                // An upload cut short by closing the IDE is still to be done.
                val state = if (it.state == RemoteCopy.State.UPLOADING) RemoteCopy.State.PENDING else it.state
                Stored(it.deviceId, it.deviceName, it.remotePath, it.localPath, it.baseMtime, it.baseSize, it.baseMd5, state.name, it.error, it.lastUsed, it.deviceDeleted)
            }
            val temp = root.resolve("index.json.tmp")
            Files.writeString(temp, gson.toJson(stored), StandardCharsets.UTF_8)
            Files.move(temp, index, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (e: IOException) {
            LOG.warn("Cannot save $index", e)
        }
    }

    private fun load() {
        val stored: List<Stored> = try {
            if (!Files.isRegularFile(index)) return
            gson.fromJson<List<Stored>>(Files.readString(index, StandardCharsets.UTF_8), object : TypeToken<List<Stored>>() {}.type) ?: return
        } catch (e: Exception) {
            LOG.warn("Cannot read $index", e)
            return
        }
        val expired = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(EXPIRE_DAYS)
        for (s in stored) {
            if (s.deviceId.isNullOrEmpty() || s.remotePath.isNullOrEmpty() || s.localPath.isNullOrEmpty()) continue
            val local = Path.of(s.localPath)
            val state = runCatching { RemoteCopy.State.valueOf(s.state ?: "") }.getOrDefault(RemoteCopy.State.SYNCED)
            if (!Files.isRegularFile(local)) continue
            // Synced copies nobody opened for a long time (their project was not reopened) are dropped at start.
            if (state == RemoteCopy.State.SYNCED && s.lastUsed < expired) {
                deleteLocal(local)
                continue
            }
            val copy = RemoteCopy(s.deviceId, s.deviceName ?: s.deviceId, s.remotePath, s.localPath, s.baseMtime, s.baseSize, s.baseMd5 ?: "")
            copy.state = state
            copy.error = s.error
            copy.lastUsed = s.lastUsed
            copy.deviceDeleted = s.deviceDeleted
            records[keyOf(copy.localPath)] = copy
        }
    }

    private fun deleteLocal(path: Path) {
        try {
            Files.deleteIfExists(path)
            var dir = path.parent
            while (dir != null && dir.startsWith(root) && dir != root) {
                Files.newDirectoryStream(dir).use { if (it.iterator().hasNext()) return }
                Files.delete(dir)
                dir = dir.parent
            }
        } catch (e: IOException) {
            LOG.info("Cannot delete $path: $e")
        }
    }

    /** What `index.json` holds per copy (Gson, all fields nullable for old or damaged files). */
    private class Stored(
        val deviceId: String?,
        val deviceName: String?,
        val remotePath: String?,
        val localPath: String?,
        val baseMtime: Long,
        val baseSize: Long,
        val baseMd5: String?,
        val state: String?,
        val error: String?,
        val lastUsed: Long,
        val deviceDeleted: Boolean,
    )

    companion object {
        private val LOG = logger<RemoteCopies>()

        /** Synced copies not used for this long are deleted at start. */
        const val EXPIRE_DAYS: Long = 30

        fun defaultRoot(): Path = Path.of(PathManager.getSystemPath(), "autojs6", "remote-copies")

        /** `<cleaned id, at most 40 characters>-<hash of the id>`: readable, and distinct for ids that clean alike. */
        fun deviceKey(deviceId: String): String =
            deviceId.replace(Regex("[^A-Za-z0-9._-]"), "_").take(40) + "-" + Integer.toHexString(deviceId.hashCode())

        fun md5(bytes: ByteArray): String = MessageDigest.getInstance("MD5").digest(bytes).joinToString("") { "%02x".format(it) }

        /** [segment] as a local name: characters Windows does not allow become `_`, trailing dots and spaces go. */
        internal fun cleanSegment(segment: String): String {
            val cleaned = segment.replace(Regex("[<>:\"\\\\|?*\\x00-\\x1f]"), "_").trimEnd('.', ' ')
            return cleaned.ifEmpty { "_" }
        }

        private fun keyOf(path: String): String {
            val normalized = FileUtil.toSystemIndependentName(path)
            return if (SystemInfo.isFileSystemCaseSensitive) normalized else normalized.lowercase()
        }
    }
}
