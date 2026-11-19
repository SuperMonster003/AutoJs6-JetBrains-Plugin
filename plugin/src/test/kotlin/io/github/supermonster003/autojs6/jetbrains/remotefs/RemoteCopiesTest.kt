package io.github.supermonster003.autojs6.jetbrains.remotefs

import com.intellij.codeInsight.daemon.impl.analysis.DefaultHighlightingSettingProvider
import com.intellij.codeInsight.daemon.impl.analysis.FileHighlightingSetting
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.impl.EditorTabTitleProvider
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.supermonster003.autojs6.devprotocol.NotConnectedException
import io.github.supermonster003.autojs6.devprotocol.RemoteAccessDeniedException
import io.github.supermonster003.autojs6.devprotocol.RemoteIsADirectoryException
import io.github.supermonster003.autojs6.devprotocol.RemoteNotFoundException
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.message.ByeReason
import io.github.supermonster003.autojs6.devprotocol.testing.FakeAutoJs6
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import io.github.supermonster003.autojs6.jetbrains.remotefs.copies.RemoteCopies
import io.github.supermonster003.autojs6.jetbrains.remotefs.copies.RemoteCopy
import io.github.supermonster003.autojs6.jetbrains.remotefs.copies.RemoteCopyBanner
import io.github.supermonster003.autojs6.jetbrains.remotefs.copies.RemoteCopyBannerState
import io.github.supermonster003.autojs6.jetbrains.remotefs.copies.RemoteCopyHighlighting
import io.github.supermonster003.autojs6.jetbrains.remotefs.copies.RemoteCopyTabTitle
import io.github.supermonster003.autojs6.jetbrains.remotefs.copies.RemoteCopyWritingAccess
import io.github.supermonster003.autojs6.jetbrains.remotefs.copies.RemoteFiles
import io.github.supermonster003.autojs6.jetbrains.remotefs.copies.TooLargeException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * P5.2 against fake AutoJs6 devices: local copies under a folder of the test's own, downloaded once and again when the
 * device file changed, uploaded on save, conflicts (changed, deleted) and their choices, unsent saves while
 * disconnected or after a failure (retried on reconnect), the table across restarts, local paths, clean-up, and the
 * platform extensions (tab title, writing access, highlighting, banner).
 */
class RemoteCopiesTest : BasePlatformTestCase() {

    private lateinit var devices: RemoteFsTestDevices
    private lateinit var cache: DeviceFileCache
    private lateinit var root: Path
    private lateinit var engine: RemoteFiles

    private lateinit var fake: FakeAutoJs6
    private lateinit var connection: DeviceConnection
    private lateinit var path: String

    override fun setUp() {
        super.setUp()
        devices = RemoteFsTestDevices(testRootDisposable)
        cache = DeviceFileCache(devices.service, testRootDisposable)
        root = FileUtil.createTempDirectory("autojs6-remote-copies", null).toPath()
        engine = RemoteFiles(cache, RemoteCopies(root), testRootDisposable)
    }

    override fun tearDown() {
        try {
            FileUtil.delete(root)
        } catch (e: Throwable) {
            addSuppressedException(e)
        } finally {
            super.tearDown()
        }
    }

    private fun connect(id: String = DEVICE) {
        fake = devices.fake(id, NAME)
        path = "${fake.fs.workingDir}/main.txt"
        fake.fs.writeText(path, "toast(1)")
        connection = devices.connect(fake)
        waitUntil("the cache to know $id") { cache.connection(id) != null }
    }

    private fun reads(path: String): Int = synchronized(devices.requests) { devices.requests.count { it == "fs.read $path" } }

    private fun document(copy: RemoteCopy): Document = FileDocumentManager.getInstance().getDocument(engine.localFile(copy)!!)!!

    private fun save(copy: RemoteCopy, text: String) {
        val document = document(copy)
        WriteCommandAction.runWriteCommandAction(project) { document.setText(text) }
        FileDocumentManager.getInstance().saveDocument(document)
    }

    private fun awaitSynced(copy: RemoteCopy, deviceText: String) =
        waitUntil("\"$deviceText\" on the device") { fake.fs.exists(path) && fake.fs.readText(path) == deviceText && copy.state == RemoteCopy.State.SYNCED }

    private fun awaitState(copy: RemoteCopy, state: RemoteCopy.State) = waitUntil("state $state") { copy.state == state }

    private inline fun <reified T : Throwable> failure(block: () -> Unit): T {
        try {
            block()
        } catch (e: Throwable) {
            if (e is T) return e
            throw AssertionError("Expected ${T::class.java.simpleName}, got $e", e)
        }
        throw AssertionError("Expected ${T::class.java.simpleName}")
    }

    fun testOpenDownloadsOnceAndAgainWhenChanged() {
        connect()
        val copy = engine.fetch(DEVICE, path)
        val local = Path.of(copy.localPath)
        assertEquals("toast(1)", Files.readString(local))
        assertTrue(local.startsWith(root.resolve(RemoteCopies.deviceKey(DEVICE))))
        assertTrue(copy.localPath, FileUtil.toSystemIndependentName(copy.localPath).endsWith("/storage/emulated/0/Scripts/main.txt"))
        assertEquals(NAME, copy.deviceName)
        assertEquals(RemoteCopy.State.SYNCED, copy.state)
        assertEquals(RemoteCopies.md5("toast(1)".toByteArray()), copy.baseMd5)
        val document = document(copy)

        // Unchanged on the device: the copy is used as it is (one fs.stat, no fs.read).
        assertSame(copy, engine.fetch(DEVICE, path))
        assertEquals(1, reads(path))

        // Changed on the device: downloaded again into the same file, and the open document follows.
        fake.fs.writeText(path, "toast(2)")
        assertSame(copy, engine.fetch(DEVICE, path))
        assertEquals(2, reads(path))
        assertEquals("toast(2)", Files.readString(local))
        waitUntil("the document to reload") { document.text == "toast(2)" }
    }

    fun testOpenErrors() {
        connect()
        failure<RemoteNotFoundException> { engine.fetch(DEVICE, "${fake.fs.workingDir}/none.txt") }
        failure<RemoteIsADirectoryException> { engine.fetch(DEVICE, fake.fs.workingDir) }
        engine.openLimit = 4
        val error = failure<TooLargeException> { engine.fetch(DEVICE, path) }
        assertEquals(8L, error.size)
        assertEquals(4L, error.limit)
        assertEmpty(engine.copies.all)
        failure<NotConnectedException> { engine.fetch("nobody", "/sdcard/a.txt") }
    }

    fun testSaveUploadsAndExtensions() {
        connect()
        val copy = engine.fetch(DEVICE, path)
        save(copy, "toast(3)")
        awaitSynced(copy, "toast(3)")
        assertEquals(8L, copy.baseSize)
        assertEquals(RemoteCopies.md5("toast(3)".toByteArray()), copy.baseMd5)
        assertEquals(cache.requests(DEVICE).stat(path).get(5, TimeUnit.SECONDS).mtime, copy.baseMtime)

        val file = engine.localFile(copy)!!
        assertEquals("main.txt [$NAME]", RemoteCopyTabTitle().getEditorTabTitle(project, file))
        assertEquals(AutoJs6Bundle.message("remotefs.copy.tab.tooltip", NAME, path), RemoteCopyTabTitle().getEditorTabTooltipText(project, file))
        assertTrue(RemoteCopyWritingAccess().isWritable(file))
        assertEquals(FileHighlightingSetting.FORCE_HIGHLIGHTING, RemoteCopyHighlighting().getDefaultSetting(project, file))
        assertNull(RemoteCopyBannerState.of(engine, copy))
        assertNull(RemoteCopyBanner().collectNotificationData(project, file))
        assertTrue(EditorTabTitleProvider.EP_NAME.extensionList.any { it is RemoteCopyTabTitle })
        assertTrue(DefaultHighlightingSettingProvider.EP_NAME.extensionList.any { it is RemoteCopyHighlighting })

        // Other local files are left alone.
        val otherPath = Files.writeString(root.resolve("other.txt"), "x")
        val other = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(otherPath)!!
        assertNull(RemoteCopyTabTitle().getEditorTabTitle(project, other))
        assertFalse(RemoteCopyWritingAccess().isWritable(other))
        assertNull(RemoteCopyHighlighting().getDefaultSetting(project, other))
    }

    fun testConflictCompareOverwriteAndUseDeviceVersion() {
        connect()
        val copy = engine.fetch(DEVICE, path)
        fake.fs.writeText(path, "device edit")
        save(copy, "local edit")
        awaitState(copy, RemoteCopy.State.CONFLICT)
        assertFalse(copy.deviceDeleted)
        assertEquals("device edit", fake.fs.readText(path))
        val banner = RemoteCopyBannerState.of(engine, copy)!!
        assertTrue(banner.warning)
        assertEquals(listOf(RemoteCopyBannerState.Action.COMPARE, RemoteCopyBannerState.Action.OVERWRITE, RemoteCopyBannerState.Action.USE_DEVICE), banner.actions)
        assertNotNull(RemoteCopyBanner().collectNotificationData(project, engine.localFile(copy)!!))
        // "Compare" shows this device side.
        assertEquals("device edit", String(engine.readDevice(copy, null)))

        // Saving again keeps the conflict: nothing is uploaded until the user chooses.
        save(copy, "local edit 2")
        val until = System.currentTimeMillis() + 300
        waitUntil("a moment") { System.currentTimeMillis() > until }
        assertEquals(RemoteCopy.State.CONFLICT, copy.state)
        assertEquals("device edit", fake.fs.readText(path))

        engine.overwrite(copy)
        awaitSynced(copy, "local edit 2")

        // Another conflict, settled with the device version (the local file and document follow).
        fake.fs.writeText(path, "device 2")
        save(copy, "local 3")
        awaitState(copy, RemoteCopy.State.CONFLICT)
        engine.useDeviceVersion(copy)
        awaitSynced(copy, "device 2")
        assertEquals("device 2", Files.readString(Path.of(copy.localPath)))
        waitUntil("the document to reload") { document(copy).text == "device 2" }
    }

    fun testSameContentWithNewTimeIsNoConflict() {
        connect()
        val copy = engine.fetch(DEVICE, path)
        // Touched on the device (same bytes, other mtime): md5 decides.
        fake.fs.writeFile(path, "toast(1)".toByteArray(), mtime = 1_900_000_000_000L)
        save(copy, "toast(5)")
        awaitSynced(copy, "toast(5)")
        assertTrue(devices.requests.contains("fs.list ${fake.fs.workingDir}"))
    }

    fun testDeletedOnDeviceUploadAgainOrDiscard() {
        connect()
        val copy = engine.fetch(DEVICE, path)
        cache.requests(DEVICE).delete(path).get(5, TimeUnit.SECONDS)
        save(copy, "again")
        awaitState(copy, RemoteCopy.State.CONFLICT)
        assertTrue(copy.deviceDeleted)
        assertEquals(listOf(RemoteCopyBannerState.Action.RECREATE, RemoteCopyBannerState.Action.DISCARD), RemoteCopyBannerState.of(engine, copy)!!.actions)
        engine.overwrite(copy)
        awaitSynced(copy, "again")
        assertFalse(copy.deviceDeleted)

        cache.requests(DEVICE).delete(path).get(5, TimeUnit.SECONDS)
        save(copy, "gone")
        awaitState(copy, RemoteCopy.State.CONFLICT)
        val local = Path.of(copy.localPath)
        engine.discard(copy)
        assertNull(engine.copies.find(copy.localPath))
        assertFalse(Files.exists(local))
        assertFalse(fake.fs.exists(path))
    }

    fun testDisconnectedSaveIsUploadedOnReconnect() {
        connect()
        val copy = engine.fetch(DEVICE, path)
        connection.disconnect(ByeReason.USER)
        waitUntil("the device to be disconnected") { cache.connection(DEVICE) == null }
        assertEquals(AutoJs6Bundle.message("remotefs.copy.banner.offline", NAME), RemoteCopyBannerState.of(engine, copy)!!.text)
        // Opening again while disconnected uses the copy.
        assertSame(copy, engine.fetch(DEVICE, path))

        save(copy, "offline edit")
        awaitState(copy, RemoteCopy.State.PENDING)
        assertEquals(RemoteFsErrors.describe(NotConnectedException(NAME)), copy.error)
        val banner = RemoteCopyBannerState.of(engine, copy)!!
        assertEquals(listOf(RemoteCopyBannerState.Action.RETRY), banner.actions)
        assertEquals(AutoJs6Bundle.message("remotefs.copy.banner.pending", NAME, copy.error!!), banner.text)

        // The table on disk keeps the unsent copy (an IDE restart can still upload it).
        // (The state is set just before the table is written.)
        waitUntil("the table to be written") { RemoteCopies(root).find(copy.localPath)?.state == RemoteCopy.State.PENDING }
        val reloaded = RemoteCopies(root).find(copy.localPath)!!
        assertEquals(path, reloaded.remotePath)
        assertEquals(copy.baseMd5, reloaded.baseMd5)
        assertEquals(copy.baseMtime, reloaded.baseMtime)

        devices.connect(fake)
        awaitSynced(copy, "offline edit")
        assertNull(copy.error)
    }

    fun testFailedUploadIsRetried() {
        connect()
        val copy = engine.fetch(DEVICE, path)
        fake.behavior.requestFailures["fs.write"] = "Access denied: $path"
        save(copy, "denied")
        awaitState(copy, RemoteCopy.State.PENDING)
        assertEquals(RemoteFsErrors.describe(RemoteAccessDeniedException("fs.write", "Access denied: $path")), copy.error)
        // Not released while unsent.
        assertFalse(engine.release(copy))
        assertTrue(Files.exists(Path.of(copy.localPath)))

        fake.behavior.requestFailures.clear()
        engine.retry(copy)
        awaitSynced(copy, "denied")
        assertNull(copy.error)
    }

    fun testReleaseDeletesSyncedCopy() {
        connect()
        val copy = engine.fetch(DEVICE, path)
        val local = Path.of(copy.localPath)
        assertTrue(engine.release(copy))
        assertFalse(Files.exists(local))
        assertNull(engine.copies.find(copy.localPath))
        // Empty folders up to the root go too.
        assertFalse(Files.exists(root.resolve(RemoteCopies.deviceKey(DEVICE))))
        assertTrue(Files.isDirectory(root))
    }

    fun testOpenedEditorChecksTheDevice() {
        connect()
        val copy = engine.fetch(DEVICE, path)
        val file = engine.localFile(copy)!!
        fake.fs.writeText(path, "changed")
        copy.lastChecked = 0
        engine.opened(file)
        waitUntil("the copy to be updated") { Files.readString(Path.of(copy.localPath)) == "changed" }

        cache.requests(DEVICE).delete(path).get(5, TimeUnit.SECONDS)
        copy.lastChecked = 0
        engine.opened(file)
        waitUntil("the deletion to be noticed") { copy.state == RemoteCopy.State.CONFLICT && copy.deviceDeleted }
    }

    fun testTableAcrossRestarts() {
        val folder = root.resolve("table")
        val copies = RemoteCopies(folder)
        fun copy(name: String, state: RemoteCopy.State, lastUsed: Long, createFile: Boolean = true): RemoteCopy {
            val local = copies.localPathFor("dev", "/sdcard/$name")
            if (createFile) {
                Files.createDirectories(local.parent)
                Files.writeString(local, name)
            }
            return RemoteCopy("dev", "Dev", "/sdcard/$name", local.toString(), 1, 2, "md5").also {
                it.state = state
                it.lastUsed = lastUsed
                copies.put(it)
            }
        }
        val now = System.currentTimeMillis()
        val old = now - TimeUnit.DAYS.toMillis(RemoteCopies.EXPIRE_DAYS + 1)
        val uploading = copy("uploading.txt", RemoteCopy.State.UPLOADING, now)
        val oldSynced = copy("old.txt", RemoteCopy.State.SYNCED, old)
        val oldPending = copy("old-pending.txt", RemoteCopy.State.PENDING, old)
        val missing = copy("missing.txt", RemoteCopy.State.PENDING, now, createFile = false)

        val reloaded = RemoteCopies(folder)
        // An upload cut short counts as unsent.
        assertEquals(RemoteCopy.State.PENDING, reloaded.find(uploading.localPath)!!.state)
        assertEquals("md5", reloaded.find(uploading.localPath)!!.baseMd5)
        // Old synced copies are deleted at start; unsent ones are kept however old.
        assertNull(reloaded.find(oldSynced.localPath))
        assertFalse(Files.exists(Path.of(oldSynced.localPath)))
        assertNotNull(reloaded.find(oldPending.localPath))
        // Entries whose file is gone are dropped.
        assertNull(reloaded.find(missing.localPath))
        assertEquals(2, reloaded.all.size)
    }

    fun testLocalPaths() {
        val copies = RemoteCopies(root.resolve("paths"))
        val key = RemoteCopies.deviceKey("192.168.1.5:7347 Pixel")
        assertTrue(key, key.matches(Regex("[A-Za-z0-9._-]+-[0-9a-f]+")))
        assertTrue(key.startsWith("192.168.1.5_7347_Pixel-"))
        assertFalse(key == RemoteCopies.deviceKey("192.168.1.5_7347 Pixel"))

        assertEquals("a_b_.js", copies.localPathFor("dev", "/sdcard/a:b?.js").fileName.toString())
        val upper = copies.localPathFor("dev", "/sdcard/A.js")
        copies.put(RemoteCopy("dev", "Dev", "/sdcard/A.js", upper.toString(), 0, 0, ""))
        assertEquals(upper, copies.localPathFor("dev", "/sdcard/A.js"))
        val lower = copies.localPathFor("dev", "/sdcard/a.js")
        assertEquals(if (SystemInfo.isFileSystemCaseSensitive) "a.js" else "a~2.js", lower.fileName.toString())
    }

    private companion object {
        const val DEVICE = "copy-1"
        const val NAME = "Pixel Copy"
    }
}
