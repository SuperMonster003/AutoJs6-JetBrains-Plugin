package io.github.supermonster003.autojs6.jetbrains.remotefs

import com.google.gson.JsonObject
import com.intellij.openapi.progress.util.ProgressIndicatorBase
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.util.io.FileUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.supermonster003.autojs6.devprotocol.testing.FakeAutoJs6
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import io.github.supermonster003.autojs6.jetbrains.remotefs.actions.RemoteFsTasks
import io.github.supermonster003.autojs6.jetbrains.remotefs.copies.RemoteCopies
import io.github.supermonster003.autojs6.jetbrains.remotefs.ops.RemoteTransfers
import io.github.supermonster003.autojs6.jetbrains.remotefs.ops.UploadPlan
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/**
 * P5.4 - P5.6 against a fake AutoJs6 device: what an upload walks (links skipped, empty folders kept), merging into
 * existing folders, a file where a folder should go, 3 MiB in 1 MiB pieces both ways with the same md5, cancelling
 * uploads and downloads (what stays, no request left running), download names and folders.
 */
class RemoteTransfersTest : BasePlatformTestCase() {

    private lateinit var devices: RemoteFsTestDevices
    private lateinit var cache: DeviceFileCache
    private lateinit var transfers: RemoteTransfers
    private lateinit var local: Path
    private lateinit var fake: FakeAutoJs6
    private lateinit var dir: String

    /** Called by the fake for every request before it answers (on the fake's thread). */
    @Volatile
    private var onRequest: (String, JsonObject) -> Unit = { _, _ -> }

    override fun setUp() {
        super.setUp()
        devices = RemoteFsTestDevices(testRootDisposable)
        cache = DeviceFileCache(devices.service, testRootDisposable)
        transfers = RemoteTransfers(cache)
        local = FileUtil.createTempDirectory("autojs6-transfers", null).toPath()
        fake = devices.fake(DEVICE, "Transfer Phone") {
            requestHook = { method, params ->
                onRequest(method, params)
                null
            }
        }
        dir = fake.fs.workingDir
        devices.connect(fake)
        waitUntil("the cache to know $DEVICE") { cache.connection(DEVICE) != null }
    }

    override fun tearDown() {
        try {
            FileUtil.delete(local)
        } catch (e: Throwable) {
            addSuppressedException(e)
        } finally {
            super.tearDown()
        }
    }

    private fun write(relative: String, text: String): Path = local.resolve(relative).also {
        Files.createDirectories(it.parent)
        Files.writeString(it, text)
    }

    private fun count(request: String): Int = synchronized(devices.requests) { devices.requests.count { it == request } }

    private fun randomBytes(size: Int): ByteArray = Random(size).nextBytes(size)

    fun testUploadPlanWalksFoldersWithoutLinks() {
        write("src/a/x.txt", "x")
        write("src/a/sub/y.js", "y")
        Files.createDirectories(local.resolve("src/a/empty"))
        val top = write("top.txt", "t")
        // Creating links needs a privilege on Windows; without it the rest of the walk is still checked.
        try {
            Files.createSymbolicLink(local.resolve("src/a/link-dir"), local.resolve("src/a/sub"))
            Files.createSymbolicLink(local.resolve("src/a/link.txt"), top)
        } catch (e: Exception) {
            println("Symbolic links not checked: $e")
        }
        val links = listOf("link-dir", "link.txt").filter { Files.isSymbolicLink(local.resolve("src/a/$it")) }.map { "src/a/$it" }
        val plan = UploadPlan.of(listOf(local.resolve("src/a"), top, local.resolve("src/missing")), dir)
        assertEquals(listOf("$dir/a", "$dir/a/empty", "$dir/a/sub"), plan.directories)
        assertEquals(listOf("$dir/a/sub/y.js", "$dir/a/x.txt", "$dir/top.txt"), plan.files.map { it.remote })
        assertEquals(3L, plan.totalBytes)
        val skipped = plan.skipped.map { local.relativize(it).toString().replace('\\', '/') }.sorted()
        assertEquals(links + "src/missing", skipped)
        // The root of a drive has no name: skipped (the actions refuse it with a message).
        assertEquals(local.root, UploadPlan.of(listOf(local.root), dir).skipped.single())
    }

    fun testUploadMergesFoldersAndReplacesFiles() {
        write("src/a/x.txt", "new x")
        write("src/a/sub/y.js", "y")
        Files.createDirectories(local.resolve("src/a/empty"))
        write("src/b/c.txt", "c")
        write("src/new/inner/z.txt", "z")
        val top = write("src/top.txt", "top")
        fake.fs.writeText("$dir/a/x.txt", "old x")
        fake.fs.writeText("$dir/a/keep.txt", "keep")
        fake.fs.writeText("$dir/b", "I am a file")
        cache.load(DEVICE, dir)
        waitUntil("$dir to be listed") { cache.entries(DEVICE, dir) != null }

        val sources = listOf("a", "b", "new").map { local.resolve("src/$it") } + listOf(top)
        val outcome = transfers.upload(DEVICE, UploadPlan.of(sources, dir), ProgressIndicatorBase())
        // a: merged (x replaced, keep kept, empty and sub created); b: a file, so b and what is in it failed.
        assertEquals("new x", fake.fs.readText("$dir/a/x.txt"))
        assertEquals("keep", fake.fs.readText("$dir/a/keep.txt"))
        assertTrue(fake.fs.isDirectory("$dir/a/empty"))
        assertEquals("y", fake.fs.readText("$dir/a/sub/y.js"))
        assertEquals("I am a file", fake.fs.readText("$dir/b"))
        assertEquals("z", fake.fs.readText("$dir/new/inner/z.txt"))
        assertEquals("top", fake.fs.readText("$dir/top.txt"))
        assertEquals(4, outcome.files)
        assertEquals(4, outcome.directories)
        assertFalse(outcome.cancelled)
        val (path, text) = outcome.failures.single()
        assertEquals("$dir/b", path)
        assertEquals(AutoJs6Bundle.message("remotefs.error.not.directory", "Not a directory: $dir/b"), text)
        assertEquals(0, count("fs.write $dir/b/c.txt"))
        // A folder just created needs no check.
        assertEquals(1, count("fs.stat $dir/new"))
        assertEquals(0, count("fs.stat $dir/new/inner"))
        // The listing shown follows.
        waitUntil("the listing to follow") { cache.entries(DEVICE, dir).orEmpty().map { it.name } == listOf("a", "new", "b", "top.txt") }
    }

    fun testThreeMebibytesInPiecesBothWays() {
        val content = randomBytes(3 * 1024 * 1024)
        Files.createDirectories(local.resolve("up"))
        Files.write(local.resolve("up/big.bin"), content)
        val fractions = ArrayList<Double>()
        val indicator = object : ProgressIndicatorBase() {
            override fun setFraction(fraction: Double) {
                super.setFraction(fraction)
                synchronized(fractions) { fractions.add(fraction) }
            }
        }
        val up = transfers.upload(DEVICE, UploadPlan.of(listOf(local.resolve("up/big.bin")), dir), indicator)
        assertEquals(1, up.files)
        assertEquals(content.size.toLong(), up.bytes)
        assertEquals(3, count("fs.write $dir/big.bin"))
        assertEquals(RemoteCopies.md5(content), RemoteCopies.md5(fake.fs.read("$dir/big.bin")!!))
        synchronized(fractions) { assertTrue(fractions.toString(), fractions.count { it > 0.0 && it < 1.0 } >= 2 && fractions.last() == 1.0) }

        val target = local.resolve("down")
        Files.createDirectories(target)
        val ref = RemoteFileRef(DEVICE, "$dir/big.bin", isDirectory = false, size = content.size.toLong())
        val plan = transfers.planDownload(DEVICE, listOf(ref), target, null)
        val down = transfers.download(DEVICE, plan, ProgressIndicatorBase())
        assertEquals(1, down.files)
        assertEquals(3, count("fs.read $dir/big.bin"))
        assertEquals(RemoteCopies.md5(content), RemoteCopies.md5(Files.readAllBytes(target.resolve("big.bin"))))
    }

    fun testCancelledUploadKeepsWhatWasSentAndLeavesNothingRunning() {
        write("up/1-small.txt", "small")
        Files.write(local.resolve("up/2-big.bin"), randomBytes(3 * 1024 * 1024))
        write("up/3-later.txt", "later")
        val indicator = ProgressIndicatorBase()
        val writes = AtomicInteger()
        onRequest = { method, params ->
            if (method == "fs.write" && params.get("path").asString.endsWith("2-big.bin") && writes.incrementAndGet() == 1) {
                indicator.cancel()
                Thread.sleep(300) // Lets the transfer see the cancel before this piece is answered.
            }
        }
        val outcome = transfers.upload(DEVICE, UploadPlan.of(listOf(local.resolve("up")), dir), indicator)
        assertTrue(outcome.cancelled)
        assertEquals(1, outcome.files)
        assertEquals("$dir/up/2-big.bin", outcome.incomplete)
        assertEquals("small", fake.fs.readText("$dir/up/1-small.txt"))
        assertEquals(1024 * 1024, fake.fs.read("$dir/up/2-big.bin")!!.size)
        assertFalse(fake.fs.exists("$dir/up/3-later.txt"))
        // Nothing left running: no more pieces go out, and the device answers the next request at once.
        Thread.sleep(500)
        assertEquals(1, count("fs.write $dir/up/2-big.bin"))
        onRequest = { _, _ -> }
        assertTrue(cache.requests(DEVICE).stat("$dir/up").get(5, TimeUnit.SECONDS).exists)
    }

    fun testCancelledDownloadKeepsFinishedFiles() {
        fake.fs.writeText("$dir/d/1-small.txt", "small")
        fake.fs.writeFile("$dir/d/2-big.bin", randomBytes(3 * 1024 * 1024))
        fake.fs.writeText("$dir/d/3-later.txt", "later")
        val indicator = ProgressIndicatorBase()
        val reads = AtomicInteger()
        onRequest = { method, params ->
            if (method == "fs.read" && params.get("path").asString.endsWith("2-big.bin") && reads.incrementAndGet() == 1) {
                indicator.cancel()
                Thread.sleep(300)
            }
        }
        val plan = transfers.planDownload(DEVICE, listOf(RemoteFileRef(DEVICE, "$dir/d", isDirectory = true)), local, indicator)
        val outcome = transfers.download(DEVICE, plan, indicator)
        assertTrue(outcome.cancelled)
        assertEquals(1, outcome.files)
        assertEquals("small", Files.readString(local.resolve("d/1-small.txt")))
        // No half file: a file is written whole or not at all.
        assertFalse(Files.exists(local.resolve("d/2-big.bin")))
        assertFalse(Files.exists(local.resolve("d/3-later.txt")))
        assertEquals(listOf("1-small.txt"), Files.list(local.resolve("d")).use { s -> s.map { it.fileName.toString() }.toList() })
        Thread.sleep(500)
        assertEquals(1, count("fs.read $dir/d/2-big.bin"))
    }

    fun testDownloadFoldersAndNames() {
        fake.fs.writeText("$dir/proj/main.js", "main")
        fake.fs.writeText("$dir/proj/lib/u.js", "u")
        fake.fs.mkdirs("$dir/proj/empty")
        fake.fs.writeText("$dir/proj/a:b.txt", "colon")
        fake.fs.writeText("$dir/proj/Case.txt", "upper")
        fake.fs.writeText("$dir/proj/case.txt", "lower")
        val proj = RemoteFileRef(DEVICE, "$dir/proj", isDirectory = true)
        // An entry inside a selected folder comes with the folder (once).
        val plan = transfers.planDownload(DEVICE, listOf(proj, RemoteFileRef(DEVICE, "$dir/proj/main.js", false)), local, null)
        val outcome = transfers.download(DEVICE, plan, null)
        assertEmpty(outcome.failures)
        val root = RemoteFsTasks.projectDirFor(proj, local)
        assertEquals(local.resolve("proj"), root)
        assertEquals("main", Files.readString(root.resolve("main.js")))
        assertEquals("u", Files.readString(root.resolve("lib/u.js")))
        assertTrue(Files.isDirectory(root.resolve("empty")))
        assertEquals("colon", Files.readString(root.resolve("a_b.txt")))
        assertEquals("upper", Files.readString(root.resolve("Case.txt")))
        assertEquals("lower", Files.readString(root.resolve(if (SystemInfo.isFileSystemCaseSensitive) "case.txt" else "case~2.txt")))
        assertEquals(5, outcome.files)

        // A folder that cannot be listed fails; the rest still comes.
        fake.fs.writeText("$dir/other.txt", "o")
        fake.behavior.requestFailures["fs.list"] = "Access denied: $dir/proj"
        val second = local.resolve("second")
        val partial = transfers.download(DEVICE, transfers.planDownload(DEVICE, listOf(proj, RemoteFileRef(DEVICE, "$dir/other.txt", false, size = 1)), second, null), null)
        assertEquals(listOf("$dir/proj"), partial.failures.map { it.first })
        assertEquals("o", Files.readString(second.resolve("other.txt")))
    }

    private companion object {
        const val DEVICE = "transfer-1"
    }
}
