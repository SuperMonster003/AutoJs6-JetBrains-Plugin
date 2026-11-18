package io.github.supermonster003.autojs6.devprotocol.sync

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import io.github.supermonster003.autojs6.devprotocol.frame.FrameEncoder
import io.github.supermonster003.autojs6.devprotocol.frame.FrameFormat
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** What the device received of one file at the last sync. */
data class FileStamp(val mtimeMillis: Long, val size: Long)

/**
 * The files of a project as of the last sync to one device (T12; the plugin persists it per project and device).
 * Empty means "no baseline": the next archive is the whole project (`override`).
 */
class SyncManifest(entries: Map<String, FileStamp> = emptyMap()) {

    val entries: Map<String, FileStamp> = entries.toSortedMap()

    val isEmpty: Boolean get() = entries.isEmpty()

    fun toJson(): String = JsonObject().apply {
        entries.forEach { (path, stamp) ->
            add(path, JsonArray().apply {
                add(stamp.mtimeMillis)
                add(stamp.size)
            })
        }
    }.toString()

    override fun equals(other: Any?): Boolean = other is SyncManifest && other.entries == entries

    override fun hashCode(): Int = entries.hashCode()

    override fun toString(): String = "SyncManifest(${entries.size} files)"

    companion object {
        val EMPTY: SyncManifest = SyncManifest()

        /** Reads [toJson] output; anything unreadable gives [EMPTY], so the next sync is a full one. */
        fun fromJson(text: String?): SyncManifest {
            if (text.isNullOrBlank()) return EMPTY
            return try {
                val obj = JsonParser.parseString(text) as? JsonObject ?: return EMPTY
                SyncManifest(obj.entrySet().mapNotNull { (path, value) ->
                    val pair = value as? JsonArray ?: return@mapNotNull null
                    if (pair.size() != 2) return@mapNotNull null
                    val mtime = (pair[0] as? JsonPrimitive)?.takeIf { it.isNumber }?.asLong ?: return@mapNotNull null
                    val size = (pair[1] as? JsonPrimitive)?.takeIf { it.isNumber }?.asLong ?: return@mapNotNull null
                    path to FileStamp(mtime, size)
                }.toMap())
            } catch (e: RuntimeException) {
                EMPTY
            }
        }
    }
}

/**
 * The zip of one project sync and what goes into its `bytes_command`. [full] is `override` (the zip holds the whole
 * project), [deletedFiles] are POSIX paths removed since the last sync. Store [manifest] after the archive was sent.
 */
class ProjectArchive(
    val zip: ByteArray,
    val md5: String,
    val modifiedFiles: List<String>,
    val deletedFiles: List<String>,
    val full: Boolean,
    val manifest: SyncManifest,
)

/** Thrown when a project archive would not fit into one frame. */
class ProjectTooLargeException(val size: Long) :
    IllegalStateException("The project archive is $size bytes, more than one frame can carry (${FrameFormat.MAX_FRAME_SIZE} bytes)")

/**
 * Project sync (VSCode extension `sync.ts` + `diff.ts`): the first archive (empty manifest) holds every file, later
 * ones only the files whose modification time or size changed since [SyncManifest], plus the deleted paths. Touching
 * a file without changing it sends it again, like the extension. Runs on the caller's thread (local I/O).
 */
object ProjectSync {

    fun diff(projectDir: Path, filter: ProjectFileFilter, manifest: SyncManifest): ProjectArchive {
        val full = manifest.isEmpty
        val files = ProjectWalker.walk(projectDir, filter)
        val current = LinkedHashMap<String, FileStamp>()
        val modified = ArrayList<LocalFile>()
        for (file in files) {
            val stamp = FileStamp(file.mtimeMillis, file.size)
            current[file.relativePath] = stamp
            if (manifest.entries[file.relativePath] != stamp) modified.add(file)
        }
        val deleted = manifest.entries.keys.filter { it !in current }.sorted()
        val zip = zip(modified)
        return ProjectArchive(zip, Md5.of(zip), modified.map { it.relativePath }, deleted, full, SyncManifest(current))
    }

    /** "Resync project": forget the baseline so that the next archive is complete. */
    fun reset(): SyncManifest = SyncManifest.EMPTY

    private fun zip(files: List<LocalFile>): ByteArray {
        val buffer = ByteArrayOutputStream()
        ZipOutputStream(buffer).use { out ->
            for (file in files) {
                val entry = ZipEntry(file.relativePath)
                entry.time = file.mtimeMillis
                out.putNextEntry(entry)
                Files.newInputStream(file.path).use { it.copyTo(out) }
                out.closeEntry()
                if (buffer.size() > FrameFormat.MAX_FRAME_SIZE) throw ProjectTooLargeException(buffer.size().toLong())
            }
        }
        val bytes = buffer.toByteArray()
        try {
            FrameEncoder.checkSize(bytes.size.toLong())
        } catch (e: IllegalArgumentException) {
            throw ProjectTooLargeException(bytes.size.toLong())
        }
        return bytes
    }
}
