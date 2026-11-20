package io.github.supermonster003.autojs6.devprotocol.sync

import com.google.gson.JsonObject
import io.github.supermonster003.autojs6.devprotocol.Harness
import io.github.supermonster003.autojs6.devprotocol.await
import io.github.supermonster003.autojs6.devprotocol.failure
import io.github.supermonster003.autojs6.devprotocol.request.DeviceRequests
import io.github.supermonster003.autojs6.devprotocol.request.RequestMethod
import io.github.supermonster003.autojs6.devprotocol.requestParams
import io.github.supermonster003.autojs6.devprotocol.testing.FakeAutoJs6
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList

/** P1.7: pull comparison (`fs.list` with hash, added / modified / local only, content fallback without md5). */
class ProjectPullTest {

    private val harness = Harness()

    @TempDir
    lateinit var tempDir: Path

    private lateinit var fake: FakeAutoJs6
    private lateinit var requests: DeviceRequests

    @AfterEach
    fun tearDown() = harness.close()

    private fun attach() {
        val (device, target) = harness.serverFake()
        fake = device
        requests = DeviceRequests(harness.connect(target))
    }

    private fun local(vararg files: Pair<String, String>, name: String = "demo"): Path {
        val dir = tempDir.resolve(name)
        Files.createDirectories(dir)
        files.forEach { (relative, text) ->
            val file = dir.resolve(relative)
            Files.createDirectories(file.parent)
            Files.writeString(file, text)
        }
        return dir
    }

    private fun remote(vararg files: Pair<String, String>, name: String = "demo") {
        files.forEach { (relative, text) -> fake.fs.writeText("$WORKING_DIR/$name/$relative", text) }
    }

    private fun describe(changes: List<RemoteChange>): List<String> = changes.map { "${it.kind.name.lowercase()}:${it.relativePath}" }

    @Test
    fun locateRemoteProjectResolvesTheWorkingDirectoryAndRejectsAMissingProject() {
        attach()
        val dir = local("main.js" to "x")
        remote("main.js" to "x")
        assertEquals("$WORKING_DIR/demo", ProjectPull.locateRemoteProject(requests, dir, "Fake Device").await())

        val missing = ProjectPull.locateRemoteProject(requests, local(name = "other"), "Fake Device").failure()
        missing as RemoteProjectMissingException
        assertEquals("$WORKING_DIR/other", missing.remoteDir)
        assertTrue(missing.message!!.contains("does not exist on Fake Device"), missing.message)

        fake.fs.writeText("$WORKING_DIR/plain-file", "not a directory")
        assertTrue(ProjectPull.locateRemoteProject(requests, local(name = "plain-file"), "Fake Device").failure() is RemoteProjectMissingException)
    }

    @Test
    fun listRemoteFilesRecursesKeysByRelativePathAndHonoursTheIgnoreFilter() {
        attach()
        val dir = local()
        remote("main.js" to "aaa", "lib/util.js" to "bb", "lib/deep/more/z.js" to "zz", "node_modules/x/index.js" to "c")
        val remoteDir = "$WORKING_DIR/demo"
        val files = ProjectPull.listRemoteFiles(requests, remoteDir, dir, ProjectIgnore(dir, listOf("node_modules"))).await()
        assertEquals(listOf("lib/deep/more/z.js", "lib/util.js", "main.js"), files.keys.toList())
        assertEquals(RemoteFileInfo("$remoteDir/lib/util.js", 2, files.getValue("lib/util.js").mtime, Md5.of("bb".toByteArray())), files["lib/util.js"])
        val listed = fake.peers[0].requestParams(RequestMethod.FS_LIST)
        assertTrue(listed.all { it["hash"].asBoolean }, "listed with hash")
        assertFalse(listed.any { it["path"].asString.contains("node_modules") }, "ignored directories are not descended")
        assertEquals(4, listed.size, "demo, lib, lib/deep, lib/deep/more")
    }

    /** The VSCode extension's `computeChanges` test (`pull.test.ts`), with asynchronous reads. */
    @Test
    fun computeChangesClassifiesAndFallsBackToContentWithoutMd5() {
        val dir = local(
            "same.js" to "aaa",
            "changed.js" to "bbb",
            "sizediff.js" to "c",
            "nomd5-same.js" to "ddd",
            "nomd5-changed.js" to "eee",
            "local-only.js" to "x",
        )
        val big = ByteArray((ProjectPull.MAX_CONTENT_COMPARE_SIZE + 1).toInt())
        Files.write(dir.resolve("big.bin"), big)
        val remote = sortedMapOf(
            "same.js" to RemoteFileInfo("/r/same.js", 3, 1, Md5.of("aaa".toByteArray()).uppercase()),
            "changed.js" to RemoteFileInfo("/r/changed.js", 3, 1, Md5.of("BBB".toByteArray())),
            "sizediff.js" to RemoteFileInfo("/r/sizediff.js", 5, 1),
            "nomd5-same.js" to RemoteFileInfo("/r/nomd5-same.js", 3, 1),
            "nomd5-changed.js" to RemoteFileInfo("/r/nomd5-changed.js", 3, 1),
            "new/added.js" to RemoteFileInfo("/r/new/added.js", 2, 1),
            "big.bin" to RemoteFileInfo("/r/big.bin", big.size.toLong(), 1),
        )
        val reads = CopyOnWriteArrayList<String>()
        val readRemote = { path: String ->
            reads.add(path)
            CompletableFuture.supplyAsync {
                Thread.sleep(20)
                (if (path.endsWith("nomd5-same.js")) "ddd" else "EEE").toByteArray()
            }
        }
        val (changes, missingOnDevice) = ProjectPull.computeChanges(remote, ProjectPull.listLocalFiles(dir, ProjectFileFilter.ALL), readRemote).await()
        assertEquals(listOf("modified:changed.js", "added:new/added.js", "modified:nomd5-changed.js", "modified:sizediff.js"), describe(changes))
        assertEquals(RemoteChange("new/added.js", ChangeKind.ADDED, "/r/new/added.js", 2, 1), changes[1])
        assertEquals(listOf("local-only.js"), missingOnDevice)
        assertEquals(listOf("/r/nomd5-changed.js", "/r/nomd5-same.js"), reads.sorted(), "only same-size files without md5 up to 8 MB are downloaded")
    }

    @Test
    fun writeLocalFileCreatesDirectoriesAndStaysInsideTheProject() {
        val dir = local()
        val target = ProjectPull.writeLocalFile(dir, "a/b/c.txt", "hi".toByteArray())
        assertEquals(dir.resolve("a").resolve("b").resolve("c.txt"), target)
        assertEquals("hi", Files.readString(target))
        assertThrows(IllegalArgumentException::class.java) { ProjectPull.writeLocalFile(dir, "../escape.txt", "x".toByteArray()) }
        assertFalse(Files.exists(tempDir.resolve("escape.txt")))
    }

    @Test
    fun pullPlanAgainstTheFakeDeviceThenPullTheChanges() {
        attach()
        val config = """{"name": "demo", "ignore": ["node_modules"]}"""
        val dir = local("project.json" to config, "main.js" to "aaa", "lib/util.js" to "old", "local-only.js" to "x")
        remote("project.json" to config, "main.js" to "aaa", "lib/util.js" to "newer", "lib/added.js" to "added", "node_modules/m.js" to "m")

        val plan = ProjectPull.plan(requests, dir, ProjectIgnore.of(dir), "Fake Device").await()
        assertEquals("$WORKING_DIR/demo", plan.remoteDir)
        assertEquals(listOf("added:lib/added.js", "modified:lib/util.js"), describe(plan.changes))
        assertEquals(listOf("local-only.js"), plan.missingOnDevice)
        assertEquals(4, plan.scanned)
        assertTrue(fake.peers[0].requestParams(RequestMethod.FS_READ).isEmpty(), "md5 answers make downloads unnecessary")

        plan.changes.forEach { change -> ProjectPull.writeLocalFile(dir, change.relativePath, requests.readFile(change.remotePath).await()) }
        assertEquals("newer", Files.readString(dir.resolve("lib").resolve("util.js")))
        val again = ProjectPull.plan(requests, dir, ProjectIgnore.of(dir), "Fake Device").await()
        assertTrue(again.changes.isEmpty(), "${again.changes}")
        assertEquals(listOf("local-only.js"), again.missingOnDevice)
        assertTrue(Files.exists(dir.resolve("local-only.js")), "local-only files are never deleted")
    }

    @Test
    fun deviceOnlyFilesListsWhatTheLocalProjectLacksWithoutHashes() {
        attach()
        val config = """{"name": "demo", "ignore": ["node_modules"]}"""
        val dir = local("project.json" to config, "main.js" to "aaa", "lib/util.js" to "old", "local-only.js" to "x")
        remote(
            "project.json" to config, "main.js" to "changed", "lib/util.js" to "old", "lib/added.js" to "added",
            "logs/run.log" to "l", "Main.js" to "case", "node_modules/m.js" to "m",
        )
        val extra = ProjectPull.deviceOnlyFiles(requests, dir, ProjectIgnore.of(dir), "Fake Device").await()
        // Exact names: the device is case-sensitive, so Main.js is a file of its own; modified files are not listed.
        assertEquals(listOf("Main.js", "lib/added.js", "logs/run.log"), extra.map { it.relativePath })
        assertTrue(extra.all { it.kind == ChangeKind.ADDED })
        assertEquals("$WORKING_DIR/demo/logs/run.log", extra.last().remotePath)
        assertEquals(1L, extra.last().size)
        val listed = fake.peers[0].requestParams(RequestMethod.FS_LIST)
        assertTrue(listed.none { it.has("hash") }, "listed without hash")
        assertFalse(listed.any { it["path"].asString.contains("node_modules") }, "ignored directories are not descended")

        val other = local(name = "other")
        assertTrue(ProjectPull.deviceOnlyFiles(requests, other, ProjectIgnore.of(other), "Fake Device").failure() is RemoteProjectMissingException)
    }

    @Test
    fun pullPlanWithoutMd5ComparesSameSizeFilesByContent() {
        attach()
        // An older device: fs.list answers without md5.
        fake.behavior.requestHook = { method, params ->
            if (method == RequestMethod.FS_LIST) {
                val result = fake.fs.handle(method, params) { JsonObject() }.asJsonObject
                result["entries"].asJsonArray.forEach { it.asJsonObject.remove("md5") }
                result
            } else {
                null
            }
        }
        val dir = local("main.js" to "aaa", "lib/util.js" to "old")
        remote("main.js" to "aaa", "lib/util.js" to "new")
        val plan = ProjectPull.plan(requests, dir, ProjectIgnore.of(dir), "Fake Device").await()
        assertEquals(listOf("modified:lib/util.js"), describe(plan.changes))
        assertEquals(emptyList<String>(), plan.missingOnDevice)
        val read = fake.peers[0].requestParams(RequestMethod.FS_READ).map { it["path"].asString }.sorted()
        assertEquals(listOf("$WORKING_DIR/demo/lib/util.js", "$WORKING_DIR/demo/main.js"), read)
    }

    private companion object {
        const val WORKING_DIR = "/storage/emulated/0/Scripts"
    }
}
