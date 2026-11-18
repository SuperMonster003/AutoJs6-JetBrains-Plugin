package io.github.supermonster003.autojs6.devprotocol.sync

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import io.github.supermonster003.autojs6.devprotocol.frame.FrameFormat
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.util.zip.ZipInputStream
import kotlin.math.abs
import kotlin.random.Random

/** P1.7: sync manifest and diff (full, incremental, deleted, reset), `project.json` ignore, walking. */
class ProjectSyncTest {

    @TempDir
    lateinit var tempDir: Path

    private fun project(vararg files: Pair<String, String>, name: String = "demo"): Path {
        val dir = tempDir.resolve(name)
        Files.createDirectories(dir)
        files.forEach { (relative, text) -> write(dir, relative, text) }
        return dir
    }

    private fun write(dir: Path, relative: String, text: String) {
        val file = dir.resolve(relative)
        Files.createDirectories(file.parent)
        Files.writeString(file, text)
    }

    private fun touch(file: Path, deltaMillis: Long = 5_000) {
        Files.setLastModifiedTime(file, FileTime.fromMillis(Files.getLastModifiedTime(file).toMillis() + deltaMillis))
    }

    private fun entries(zip: ByteArray): List<String> = ZipInputStream(ByteArrayInputStream(zip)).use { input ->
        generateSequence { input.nextEntry }.map { it.name }.toList()
    }

    private fun deleteTree(path: Path) {
        Files.walk(path).use { stream -> stream.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) } }
    }

    /** The VSCode extension's sync test (`sync.test.ts`), step by step. */
    @Test
    fun fullArchiveFirstThenIncrementalWithDeletionsThenResetToFull() {
        val dir = project(
            "project.json" to """{"name": "demo", "ignore": ["node_modules"]}""",
            "main.js" to "log(1)",
            "lib/nested/util.js" to "module.exports = 1",
            "node_modules/x/index.js" to "ignored",
        )
        val filter = ProjectIgnore.of(dir)

        val first = ProjectSync.diff(dir, filter, SyncManifest.EMPTY)
        assertTrue(first.full)
        assertEquals(emptyList<String>(), first.deletedFiles)
        assertEquals(32, first.md5.length)
        assertEquals(Md5.of(first.zip), first.md5)
        assertEquals(listOf("lib/nested/util.js", "main.js", "project.json"), entries(first.zip).sorted())
        assertEquals(listOf("lib/nested/util.js", "main.js", "project.json"), first.modifiedFiles)
        assertEquals(listOf("lib/nested/util.js", "main.js", "project.json"), first.manifest.entries.keys.toList())

        // Touch one file and delete another (in a subdirectory).
        touch(dir.resolve("main.js"))
        deleteTree(dir.resolve("lib"))
        val second = ProjectSync.diff(dir, filter, first.manifest)
        assertFalse(second.full)
        assertEquals(listOf("main.js"), entries(second.zip))
        assertEquals(listOf("main.js"), second.modifiedFiles)
        assertEquals(listOf("lib/nested/util.js"), second.deletedFiles)

        // Nothing changed: empty archive, no deletions.
        val third = ProjectSync.diff(dir, filter, second.manifest)
        assertFalse(third.full)
        assertEquals(emptyList<String>(), entries(third.zip))
        assertEquals(emptyList<String>(), third.deletedFiles)
        assertEquals(second.manifest, third.manifest)

        // Resync project: a full archive again.
        val fourth = ProjectSync.diff(dir, filter, ProjectSync.reset())
        assertTrue(fourth.full)
        assertEquals(listOf("main.js", "project.json"), entries(fourth.zip).sorted())
    }

    @Test
    fun sizeChangeWithTheSameModificationTimeIsSent() {
        // T67: the manifest keeps mtime and size; the VSCode extension compares mtime only.
        val dir = project("main.js" to "log(1)", "other.js" to "x")
        val first = ProjectSync.diff(dir, ProjectFileFilter.ALL, SyncManifest.EMPTY)
        val main = dir.resolve("main.js")
        val mtime = Files.getLastModifiedTime(main)
        Files.writeString(main, "log(1); log(2)")
        Files.setLastModifiedTime(main, mtime)
        val second = ProjectSync.diff(dir, ProjectFileFilter.ALL, first.manifest)
        assertEquals(listOf("main.js"), second.modifiedFiles)
        assertEquals(listOf("main.js"), entries(second.zip))
    }

    @Test
    fun zipEntriesArePosixPathsWithContentAndTime() {
        val dir = project("a/b/c.js" to "deep", "main.js" to "top")
        val archive = ProjectSync.diff(dir, ProjectFileFilter.ALL, SyncManifest.EMPTY)
        ZipInputStream(ByteArrayInputStream(archive.zip)).use { input ->
            var count = 0
            while (true) {
                val entry = input.nextEntry ?: break
                count++
                assertFalse(entry.name.contains(BACKSLASH), entry.name)
                val file = entry.name.split('/').fold(dir) { parent, part -> parent.resolve(part) }
                assertArrayEquals(Files.readAllBytes(file), input.readBytes())
                assertTrue(abs(entry.time - Files.getLastModifiedTime(file).toMillis()) <= 2_000, "zip time follows mtime (DOS precision)")
            }
            assertEquals(2, count)
        }
    }

    @Test
    fun ignoreRuleOfProjectJson() {
        val ignore = JsonArray().apply {
            add("node_modules")
            add("build" + BACKSLASH + "out")
            add("/secret.txt")
            add(" ")
            add(5)
        }
        val dir = project(
            "project.json" to JsonObject().apply { add("ignore", ignore) }.toString(),
            "main.js" to "",
            "node_modules/a/index.js" to "",
            "node_modules2/b.js" to "",
            "build/out/app.js" to "",
            "build/keep.js" to "",
            "secret.txt" to "",
            "docs/secret.txt" to "",
        )
        val filter = ProjectIgnore.of(dir)
        assertFalse(filter.isEmpty)
        assertEquals(
            listOf("build/keep.js", "docs/secret.txt", "main.js", "node_modules2/b.js", "project.json"),
            ProjectWalker.walk(dir, filter).map { it.relativePath },
            "entries match whole path components, a backslash or leading slash is accepted, blanks and non-strings are skipped",
        )
        assertEquals(listOf("build/keep.js", "docs/secret.txt", "main.js", "node_modules2/b.js", "project.json"), ProjectSync.diff(dir, filter, SyncManifest.EMPTY).modifiedFiles)
    }

    @Test
    fun ignoreFollowsTheRealCaseOnCaseInsensitiveFileSystems() {
        val dir = project("main.js" to "", "node_modules/a.js" to "")
        assumeTrue(Files.exists(dir.resolve("NODE_MODULES")), "case-sensitive file system")
        val filter = ProjectIgnore(dir, listOf("NODE_MODULES"))
        assertEquals(listOf("main.js"), ProjectWalker.walk(dir, filter).map { it.relativePath })
    }

    @Test
    fun projectConfigParsing() {
        assertEquals(ProjectConfig(), ProjectConfig.parse("{}"))
        val config = ProjectConfig.parse("""{"name": "x", "main": "app.js", "versionName": "2.0.0", "versionCode": 3, "ignore": "node_modules", "extra": true}""")
        assertEquals(ProjectConfig("x", "app.js", "2.0.0", 3, emptyList()), config, "a non-array ignore counts as empty")
        assertThrows(IOException::class.java) { ProjectConfig.parse("[1]") }
        assertThrows(IOException::class.java) { ProjectConfig.parse("{") }

        assertTrue(ProjectIgnore.of(project("main.js" to "", name = "plain")).isEmpty, "no project.json")
        assertTrue(ProjectIgnore.of(project("project.json" to "{ broken", name = "broken")).isEmpty, "a broken project.json ignores nothing")
    }

    @Test
    fun symbolicLinksAreSkipped() {
        val dir = project("main.js" to "x", "lib/util.js" to "y")
        val outside = tempDir.resolve("outside")
        write(outside, "o.js", "o")
        try {
            Files.createSymbolicLink(dir.resolve("link.js"), dir.resolve("main.js"))
            Files.createSymbolicLink(dir.resolve("linkdir"), outside)
        } catch (e: Exception) {
            assumeTrue(false, "symbolic links are not available here: $e")
        }
        assertEquals(listOf("lib/util.js", "main.js"), ProjectWalker.walk(dir).map { it.relativePath })
        assertTrue(ProjectWalker.isPlainFile(dir.resolve("main.js")))
        assertFalse(ProjectWalker.isPlainFile(dir.resolve("link.js")))
    }

    @Test
    fun walkerSortsAndSkipsMissingRoots() {
        val dir = project("b.js" to "", "a/z.js" to "", "A.js" to "", "a/b/c.js" to "")
        val files = ProjectWalker.walk(dir)
        assertEquals(files.map { it.relativePath }.sorted(), files.map { it.relativePath })
        assertEquals(4, files.size)
        assertTrue(files.all { it.size == 0L && it.mtimeMillis > 0 })
        assertEquals(emptyList<LocalFile>(), ProjectWalker.walk(tempDir.resolve("missing")))
    }

    @Test
    fun manifestJsonRoundTrip() {
        val manifest = SyncManifest(mapOf("b.js" to FileStamp(2, 20), "a/x.js" to FileStamp(1_700_000_000_123, 0)))
        assertEquals(listOf("a/x.js", "b.js"), manifest.entries.keys.toList())
        assertEquals(manifest, SyncManifest.fromJson(manifest.toJson()))
        assertTrue(SyncManifest.EMPTY.isEmpty)
        for (text in listOf(null, "", "  ", "garbage", "[]", "{", "{\"a\": 5}")) {
            assertEquals(SyncManifest.EMPTY, SyncManifest.fromJson(text), "$text")
        }
        assertEquals(
            SyncManifest(mapOf("a" to FileStamp(1, 2))),
            SyncManifest.fromJson("""{"a": [1, 2], "b": "x", "c": [1, "y"], "d": [1, 2, 3]}"""),
            "unreadable entries are dropped",
        )
    }

    @Test
    fun md5Helpers() {
        val bytes = "hello".toByteArray()
        assertEquals("5d41402abc4b2a76b9719d911017c592", Md5.of(bytes))
        assertEquals(Md5.of(bytes), Md5.of(ByteArrayInputStream(bytes)))
        val file = tempDir.resolve("h.txt")
        Files.write(file, bytes)
        assertEquals(Md5.of(bytes), Md5.ofFile(file))
    }

    @Test
    fun archiveLargerThanOneFrameIsRefused() {
        // T69: an archive must fit into one BYTES frame (64 MB); the plugin tells the person instead of sending it.
        val dir = tempDir.resolve("big")
        Files.createDirectories(dir)
        val random = Random(5)
        val block = ByteArray(1024 * 1024)
        Files.newOutputStream(dir.resolve("blob.bin")).use { out ->
            repeat(FrameFormat.MAX_FRAME_SIZE / block.size + 1) {
                random.nextBytes(block)
                out.write(block)
            }
        }
        val error = assertThrows(ProjectTooLargeException::class.java) { ProjectSync.diff(dir, ProjectFileFilter.ALL, SyncManifest.EMPTY) }
        assertTrue(error.size > FrameFormat.MAX_FRAME_SIZE, "${error.size}")
    }

    private companion object {
        val BACKSLASH: String = 92.toChar().toString()
    }
}
