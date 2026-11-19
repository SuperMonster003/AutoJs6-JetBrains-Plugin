package io.github.supermonster003.autojs6.jetbrains.remotefs

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.supermonster003.autojs6.devprotocol.RemoteAccessDeniedException
import io.github.supermonster003.autojs6.devprotocol.RemoteAlreadyExistsException
import io.github.supermonster003.autojs6.devprotocol.RemoteIsADirectoryException
import io.github.supermonster003.autojs6.devprotocol.RemoteNotADirectoryException
import io.github.supermonster003.autojs6.devprotocol.RemoteNotFoundException
import io.github.supermonster003.autojs6.devprotocol.RemoteRequestException
import io.github.supermonster003.autojs6.devprotocol.TransferCancelledException
import io.github.supermonster003.autojs6.devprotocol.message.ByeReason
import io.github.supermonster003.autojs6.devprotocol.request.RemoteEntry
import io.github.supermonster003.autojs6.devprotocol.request.RemoteFileType
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import java.util.concurrent.CompletionException
import javax.swing.tree.TreePath

/**
 * P5.1 against fake AutoJs6 devices: the "Device files" tree (devices, the two roots, directories listed on demand),
 * order of entries (folders first, Chinese names by pinyin), refresh, a disconnected device kept greyed with its
 * listings, reconnecting, failed listings, and the texts of the error phrases (T68).
 */
class DeviceFilesTreeTest : BasePlatformTestCase() {

    private lateinit var devices: RemoteFsTestDevices
    private lateinit var cache: DeviceFileCache
    private lateinit var view: DeviceFilesTree

    override fun setUp() {
        super.setUp()
        devices = RemoteFsTestDevices(testRootDisposable)
        cache = DeviceFileCache(devices.service, testRootDisposable)
        view = DeviceFilesTree(cache, testRootDisposable)
    }

    private val working get() = AutoJs6Bundle.message("remotefs.root.working")
    private val storage get() = AutoJs6Bundle.message("remotefs.root.storage")
    private val loading get() = AutoJs6Bundle.message("remotefs.tree.loading")

    private fun expand(deviceId: String, path: String) {
        val treePath: TreePath = view.findPath(deviceId, path) ?: throw AssertionError("no row for $path in ${view.labels(deviceId)}")
        view.tree.expandPath(treePath)
    }

    private fun awaitLabels(deviceId: String, expected: List<String>) {
        try {
            waitUntil("labels $expected") { view.labels(deviceId) == expected }
        } catch (e: AssertionError) {
            assertEquals(expected, view.labels(deviceId))
        }
    }

    fun testDevicesRootsAndLazyListing() {
        val fake = devices.fake("files-1", "Pixel Files")
        val scripts = fake.fs.workingDir
        fake.fs.writeText("$scripts/main.js", "toast(1)")
        fake.fs.writeText("$scripts/lib/util.js", "module.exports = 1")
        devices.connect(fake)

        waitUntil("the device row") { view.labels().firstOrNull() == "Pixel Files" }
        awaitLabels("files-1", listOf(working, storage))
        // Nothing below the roots is asked before a row is expanded.
        assertEquals(0, devices.listRequests(scripts))

        expand("files-1", scripts)
        awaitLabels("files-1", listOf(working, "  lib", "  main.js", storage))
        assertEquals(1, devices.listRequests(scripts))
        assertEquals(0, devices.listRequests("$scripts/lib"))

        expand("files-1", "$scripts/lib")
        awaitLabels("files-1", listOf(working, "  lib", "    util.js", "  main.js", storage))
        assertEquals(1, devices.listRequests("$scripts/lib"))
        // Collapsing and expanding again uses the cache.
        view.tree.collapsePath(view.findPath("files-1", scripts))
        expand("files-1", scripts)
        assertEquals(1, devices.listRequests(scripts))
    }

    fun testOrderFoldersFirstThenPinyin() {
        val fake = devices.fake("files-sort", "Sort")
        val scripts = fake.fs.workingDir
        for (name in listOf("中.js", "啊.js", "波.js", "b.txt", "A.js")) fake.fs.writeText("$scripts/$name", name)
        fake.fs.mkdirs("$scripts/工具")
        fake.fs.mkdirs("$scripts/zeta")
        devices.connect(fake)
        awaitLabels("files-sort", listOf(working, storage))
        expand("files-sort", scripts)
        // Code point order would put 中 before 啊 and 波; the Chinese collation sorts by pinyin (a, bo, zhong).
        awaitLabels("files-sort", listOf(working, "  zeta", "  工具", "  A.js", "  b.txt", "  啊.js", "  波.js", "  中.js", storage))
    }

    fun testOrderComparator() {
        fun file(name: String) = RemoteEntry(name, "/s/$name", RemoteFileType.FILE, 1, 0, null)
        fun dir(name: String) = RemoteEntry(name, "/s/$name", RemoteFileType.DIRECTORY, 0, 0, null)
        val sorted = listOf(file("中"), file("波"), dir("b"), file("啊"), dir("A"), file("c")).sortedWith(DeviceFileCache.ORDER)
        assertEquals(listOf("A", "b", "c", "啊", "波", "中"), sorted.map { it.name })
        assertTrue(sorted[0].isDirectory && sorted[1].isDirectory)
    }

    fun testRefreshShowsChangesOfLoadedFolders() {
        val fake = devices.fake("files-refresh", "Refresh")
        val scripts = fake.fs.workingDir
        fake.fs.writeText("$scripts/a.js", "1")
        devices.connect(fake)
        awaitLabels("files-refresh", listOf(working, storage))
        expand("files-refresh", scripts)
        awaitLabels("files-refresh", listOf(working, "  a.js", storage))

        fake.fs.writeText("$scripts/b.js", "2")
        fake.fs.mkdirs("$scripts/new")
        cache.refresh("files-refresh")
        awaitLabels("files-refresh", listOf(working, "  new", "  a.js", "  b.js", storage))
        assertTrue(view.tree.isExpanded(view.findPath("files-refresh", scripts)))

        // A single folder after an operation (P5.3): invalidate reloads it.
        fake.fs.writeText("$scripts/c.js", "3")
        cache.invalidate("files-refresh", scripts)
        awaitLabels("files-refresh", listOf(working, "  new", "  a.js", "  b.js", "  c.js", storage))
    }

    fun testDisconnectedDeviceKeepsListingsAndReconnects() {
        val fake = devices.fake("files-off", "Offline")
        val scripts = fake.fs.workingDir
        fake.fs.writeText("$scripts/a.js", "1")
        fake.fs.mkdirs("$scripts/never")
        val connection = devices.connect(fake)
        awaitLabels("files-off", listOf(working, storage))
        expand("files-off", scripts)
        awaitLabels("files-off", listOf(working, "  never", "  a.js", storage))

        connection.disconnect(ByeReason.USER)
        waitUntil("the device to be shown disconnected") { cache.device("files-off")?.isConnected == false }
        assertNull(cache.connection("files-off"))
        // Listings stay; a folder never listed says the device is disconnected instead of loading forever.
        expand("files-off", "$scripts/never")
        val disconnected = AutoJs6Bundle.message("remotefs.tree.disconnected")
        awaitLabels("files-off", listOf(working, "  never", "    $disconnected", "  a.js", storage))
        assertEquals(0, devices.listRequests("$scripts/never"))

        // Changed while away: reconnecting reloads the folders that were loaded and lists the expanded new one.
        fake.fs.writeText("$scripts/b.js", "2")
        fake.fs.writeText("$scripts/never/x.js", "3")
        devices.connect(fake)
        awaitLabels("files-off", listOf(working, "  never", "    x.js", "  a.js", "  b.js", storage))
        assertEquals(1, cache.devices.size)

        // Forgetting is only for disconnected devices.
        cache.forget("files-off")
        assertEquals(1, cache.devices.size)
    }

    fun testFailedListingShowsError() {
        val fake = devices.fake("files-err", "Errors")
        devices.connect(fake)
        awaitLabels("files-err", listOf(working, storage))
        fake.behavior.requestFailures["fs.list"] = "Access denied: /storage/emulated/0"
        expand("files-err", fake.fs.storageRoot)
        val text = RemoteFsErrors.describe(RemoteAccessDeniedException("fs.list", "Access denied: /storage/emulated/0"))
        awaitLabels("files-err", listOf(working, storage, "  $text"))
        assertTrue(cache.state("files-err", fake.fs.storageRoot) is DirState.Failed)

        // Expanding again after the cause is gone retries.
        fake.behavior.requestFailures.clear()
        fake.fs.writeText("${fake.fs.storageRoot}/x.txt", "1")
        view.tree.collapsePath(view.findPath("files-err", fake.fs.storageRoot))
        expand("files-err", fake.fs.storageRoot)
        awaitLabels("files-err", listOf(working, storage, "  Scripts", "  x.txt"))
    }

    fun testLoadingPlaceholderWhileListing() {
        val fake = devices.fake("files-slow", "Slow")
        devices.connect(fake)
        awaitLabels("files-slow", listOf(working, storage))
        fake.behavior.requestDelayMillis = 600
        expand("files-slow", fake.fs.workingDir)
        assertEquals(listOf(working, "  $loading", storage), view.labels("files-slow"))
        awaitLabels("files-slow", listOf(working, storage))
        assertTrue(cache.state("files-slow", fake.fs.workingDir) is DirState.Loaded)
    }

    /** T68: the five phrases get their own hint (both languages are checked by BundleConventionsTest). */
    fun testErrorTexts() {
        val texts = listOf(
            RemoteNotFoundException("fs.stat", "Not found: /a"),
            RemoteAlreadyExistsException("fs.mkdir", "Already exists: /a"),
            RemoteIsADirectoryException("fs.read", "Is a directory: /a"),
            RemoteNotADirectoryException("fs.list", "Not a directory: /a"),
            RemoteAccessDeniedException("fs.list", "Access denied: /a"),
            RemoteRequestException("fs.delete", "Directory not empty: /a"),
        ).map { RemoteFsErrors.describe(CompletionException(it)) }
        assertEquals(texts.size, texts.toSet().size)
        texts.forEach { assertTrue(it, it.contains(": /a")) }
        val incomplete = RemoteFsErrors.describe(TransferCancelledException("/a", upload = true, deviceFileMayBeIncomplete = true))
        assertEquals(AutoJs6Bundle.message("remotefs.error.cancelled.incomplete", "/a"), incomplete)
    }
}
