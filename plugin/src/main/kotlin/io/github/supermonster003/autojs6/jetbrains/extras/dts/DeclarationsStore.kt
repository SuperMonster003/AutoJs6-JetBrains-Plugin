package io.github.supermonster003.autojs6.jetbrains.extras.dts

import com.intellij.openapi.application.PathManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.io.NioFiles
import com.intellij.util.io.Decompressor
import org.jetbrains.annotations.TestOnly
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Properties
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText

/**
 * The plugin's copies of `@sm003/autojs6-dts` (P6.4, D17, T18) under the IDE system directory, one folder per version:
 * the bundled package, unpacked on first use, and versions the user downloaded. The newest complete copy is used; a
 * copy counts once its marker file is written, which happens after everything else.
 */
class DeclarationsStore(val baseDir: Path) {

    enum class Origin { BUNDLED, DOWNLOADED }

    /** An unpacked copy; [root] is the library root (`declarations`). */
    class Copy(val version: String, val dir: Path, val origin: Origin) {
        val root: Path get() = dir.resolve(DeclarationsPackage.ROOT)

        override fun equals(other: Any?): Boolean = other is Copy && other.version == version && other.dir == dir && other.origin == origin

        override fun hashCode(): Int = dir.hashCode()

        override fun toString(): String = "Copy($version, $origin, $dir)"
    }

    /** The release bundled with the plugin (built from `gradle.properties`, Q89), `null` in a build without it. */
    val bundled: DeclarationsRelease? by lazy { readBundled() }

    private val lock = Any()

    /** Complete copies, newest first. */
    fun copies(): List<Copy> {
        if (!baseDir.isDirectory()) return emptyList()
        val entries = try {
            baseDir.listDirectoryEntries()
        } catch (e: IOException) {
            LOG.warn(e)
            return emptyList()
        }
        return entries.mapNotNull { dir ->
            if (!DeclarationsPackage.isValidVersion(dir.name) || !dir.isDirectory()) return@mapNotNull null
            val marker = dir.resolve(MARKER)
            if (!Files.isRegularFile(marker) || !Files.isRegularFile(dir.resolve(DeclarationsPackage.ENTRY))) return@mapNotNull null
            val origin = runCatching { Origin.valueOf(marker.readText().trim()) }.getOrDefault(Origin.DOWNLOADED)
            Copy(dir.name, dir, origin)
        }.sortedWith { a, b -> DeclarationsPackage.compareVersions(b.version, a.version) }
    }

    /** The copy in use: the newest complete one. */
    fun current(): Copy? = copies().firstOrNull()

    /**
     * Unpacks the bundled package unless a copy of its version or a newer one exists. Returns the copy in use; blocks,
     * so call it off the EDT.
     */
    fun ensureBundled(): Copy? {
        val release = bundled ?: return current()
        synchronized(lock) {
            val current = current()
            if (current != null && DeclarationsPackage.compareVersions(current.version, release.version) >= 0) return current
            val tarball = Files.createTempFile(createdBaseDir(), ".bundled-", ".tgz")
            try {
                val resource = DeclarationsStore::class.java.getResourceAsStream(BUNDLED_TARBALL)
                    ?: throw IOException("$BUNDLED_TARBALL is missing")
                resource.use { Files.copy(it, tarball, StandardCopyOption.REPLACE_EXISTING) }
                return install(tarball, release, Origin.BUNDLED)
            } finally {
                Files.deleteIfExists(tarball)
            }
        }
    }

    /**
     * Checks [tarball] against [release], unpacks the needed parts and makes the copy the one in use; older copies are
     * removed, except the bundled version (so that it is not unpacked again). Blocks; call it off the EDT.
     */
    fun install(tarball: Path, release: DeclarationsRelease, origin: Origin): Copy {
        if (!DeclarationsPackage.isValidVersion(release.version)) throw IOException("${DeclarationsPackage.NAME}: unexpected version ${release.version}")
        DeclarationsPackage.checkIntegrity(tarball, release)
        synchronized(lock) {
            val base = createdBaseDir()
            val temp = Files.createTempDirectory(base, ".unpack-")
            try {
                Decompressor.Tar(tarball).filter { DeclarationsPackage.isNeeded(it) }.removePrefixPath("package").extract(temp)
                if (!Files.isRegularFile(temp.resolve(DeclarationsPackage.ENTRY))) {
                    throw IOException("${DeclarationsPackage.NAME} ${release.version}: ${DeclarationsPackage.ENTRY} is missing")
                }
                temp.resolve(MARKER).writeText(origin.name)
                val target = base.resolve(release.version)
                NioFiles.deleteRecursively(target)
                try {
                    Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE)
                } catch (e: AtomicMoveNotSupportedException) {
                    Files.move(temp, target)
                }
                prune(release.version)
                return Copy(release.version, target, origin)
            } finally {
                NioFiles.deleteRecursively(temp)
            }
        }
    }

    /**
     * Removes copies older than [keep] (but not the bundled version) and leftovers of interrupted runs; a temporary file
     * of the last minutes may belong to a download still running, so it stays.
     */
    private fun prune(keep: String) {
        val entries = try {
            baseDir.listDirectoryEntries()
        } catch (e: IOException) {
            return
        }
        val leftoverBefore = System.currentTimeMillis() - LEFTOVER_AGE_MILLIS
        for (entry in entries) {
            val stale = when {
                TEMPORARY_PREFIXES.any { entry.name.startsWith(it) } ->
                    runCatching { Files.getLastModifiedTime(entry).toMillis() < leftoverBefore }.getOrDefault(false)
                entry.name == keep || entry.name == bundled?.version -> false
                else -> DeclarationsPackage.compareVersions(entry.name, keep) < 0
            }
            if (stale) {
                try {
                    NioFiles.deleteRecursively(entry)
                } catch (e: IOException) {
                    LOG.warn("Cannot remove $entry", e)
                }
            }
        }
    }

    private fun createdBaseDir(): Path = Files.createDirectories(baseDir)

    companion object {
        private val LOG = logger<DeclarationsStore>()

        /** Built by the `downloadDeclarations` Gradle task (Q89). */
        const val BUNDLED_TARBALL: String = "/declarations/autojs6-dts.tgz"
        const val BUNDLED_PROPERTIES: String = "/declarations/autojs6-dts.properties"

        private const val MARKER = ".autojs6-complete"

        private val TEMPORARY_PREFIXES = listOf(".unpack-", ".bundled-", ".download-")

        private const val LEFTOVER_AGE_MILLIS = 30 * 60 * 1000L

        @Volatile
        private var instance: DeclarationsStore? = null

        fun getInstance(): DeclarationsStore = instance ?: synchronized(this) {
            instance ?: DeclarationsStore(PathManager.getSystemDir().resolve("autojs6").resolve("autojs6-dts")).also { instance = it }
        }

        @TestOnly
        fun setInstanceForTests(store: DeclarationsStore?) {
            instance = store
        }

        private fun readBundled(): DeclarationsRelease? {
            val stream = DeclarationsStore::class.java.getResourceAsStream(BUNDLED_PROPERTIES) ?: return null
            val properties = Properties().apply { stream.use { load(it) } }
            val version = properties.getProperty("version")?.trim().orEmpty()
            val integrity = properties.getProperty("integrity")?.trim().orEmpty()
            if (!DeclarationsPackage.isValidVersion(version) || integrity.isEmpty()) return null
            return DeclarationsRelease(version, integrity, DeclarationsPackage.tarballUrl(version))
        }
    }
}
