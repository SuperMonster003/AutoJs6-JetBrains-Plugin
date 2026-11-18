package io.github.supermonster003.autojs6.devprotocol.sync

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import io.github.supermonster003.autojs6.devprotocol.message.intOrNull
import io.github.supermonster003.autojs6.devprotocol.message.stringOrNull
import java.io.IOException
import java.io.InputStream
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.HexFormat

/** Decides which files of a project take part in syncing and pulling. */
fun interface ProjectFileFilter {
    /** [relativePath] is POSIX, relative to the project root; a rejected directory is not descended. */
    fun accept(relativePath: String, absolutePath: Path, isDirectory: Boolean): Boolean

    companion object {
        val ALL: ProjectFileFilter = ProjectFileFilter { _, _, _ -> true }
    }
}

/** The parts of `project.json` that syncing uses; other fields are kept by the plugin's project model (P4.1). */
data class ProjectConfig(
    val name: String = "",
    val main: String = "main.js",
    val versionName: String = "1.0.0",
    val versionCode: Int = 1,
    /** Paths relative to the project root, excluded from syncing and pulling. */
    val ignore: List<String> = emptyList(),
) {
    companion object {
        const val FILE_NAME: String = "project.json"

        /** Parses `project.json`; a non-array `ignore` counts as empty (same as the VSCode extension). */
        fun parse(text: String): ProjectConfig {
            val obj = try {
                JsonParser.parseString(text) as? JsonObject
            } catch (e: JsonParseException) {
                throw IOException("Invalid ${FILE_NAME}: ${e.message}", e)
            } ?: throw IOException("Invalid ${FILE_NAME}: not an object")
            return ProjectConfig(
                name = obj.stringOrNull("name").orEmpty(),
                main = obj.stringOrNull("main") ?: "main.js",
                versionName = obj.stringOrNull("versionName") ?: "1.0.0",
                versionCode = obj.intOrNull("versionCode") ?: 1,
                ignore = (obj["ignore"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.asString } ?: emptyList(),
            )
        }

        fun read(projectDir: Path): ProjectConfig = parse(Files.readString(projectDir.resolve(FILE_NAME)))
    }
}

/**
 * The `ignore` rule of `project.json`, as in the VSCode extension: an entry is a path relative to the project root;
 * a file or directory is ignored when its real path equals an entry's real path or lies below it. Real paths resolve
 * symbolic links and, on case-insensitive file systems, the case of existing entries.
 */
class ProjectIgnore(projectDir: Path, entries: List<String>) : ProjectFileFilter {

    private val ignored: List<Path> = entries.map { it.trim() }.filter { it.isNotEmpty() }.map { entry ->
        val full = projectDir.resolve(entry.replace('\\', '/').removePrefix("/")).normalize()
        realOrNormalized(full)
    }

    val isEmpty: Boolean get() = ignored.isEmpty()

    override fun accept(relativePath: String, absolutePath: Path, isDirectory: Boolean): Boolean {
        if (ignored.isEmpty()) return true
        val normalized = absolutePath.toAbsolutePath().normalize()
        val real = realOrNormalized(normalized)
        val candidates = if (real == normalized) listOf(real) else listOf(real, normalized)
        return ignored.none { entry -> candidates.any { it == entry || it.startsWith(entry) } }
    }

    private fun realOrNormalized(path: Path): Path = try {
        path.toRealPath()
    } catch (e: IOException) {
        path.toAbsolutePath().normalize()
    }

    companion object {
        /** Reads `project.json` of [projectDir]; a missing or broken file means "nothing ignored". */
        fun of(projectDir: Path): ProjectIgnore = try {
            ProjectIgnore(projectDir, ProjectConfig.read(projectDir).ignore)
        } catch (e: IOException) {
            ProjectIgnore(projectDir, emptyList())
        }
    }
}

/** A regular file found by [ProjectWalker]. */
data class LocalFile(val relativePath: String, val path: Path, val size: Long, val mtimeMillis: Long)

object ProjectWalker {

    /**
     * Lists the regular files below [root] (POSIX relative paths, sorted). Directories rejected by [filter] are pruned;
     * symbolic links and other special files are skipped, as in the VSCode extension (it walks with `lstat`).
     * Unreadable directories are skipped silently.
     */
    fun walk(root: Path, filter: ProjectFileFilter = ProjectFileFilter.ALL): List<LocalFile> {
        val result = ArrayList<LocalFile>()
        if (!Files.isDirectory(root)) return result
        Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (dir == root) return FileVisitResult.CONTINUE
                if (attrs.isSymbolicLink) return FileVisitResult.SKIP_SUBTREE
                return if (filter.accept(relativeOf(root, dir), dir, true)) FileVisitResult.CONTINUE else FileVisitResult.SKIP_SUBTREE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (!attrs.isRegularFile || attrs.isSymbolicLink) return FileVisitResult.CONTINUE
                val relative = relativeOf(root, file)
                if (filter.accept(relative, file, false)) {
                    result.add(LocalFile(relative, file, attrs.size(), attrs.lastModifiedTime().toMillis()))
                }
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult = FileVisitResult.CONTINUE
        })
        result.sortBy { it.relativePath }
        return result
    }

    fun relativeOf(root: Path, path: Path): String = root.relativize(path).joinToString("/")

    /** Whether [path] is a regular file that is not a symbolic link. */
    fun isPlainFile(path: Path): Boolean = Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
}

object Md5 {
    fun of(bytes: ByteArray): String = HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(bytes))

    fun of(input: InputStream): String {
        val digest = MessageDigest.getInstance("MD5")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
        return HexFormat.of().formatHex(digest.digest())
    }

    fun ofFile(path: Path): String = Files.newInputStream(path).use { of(it) }
}
