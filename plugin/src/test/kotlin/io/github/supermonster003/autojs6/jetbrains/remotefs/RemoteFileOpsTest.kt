package io.github.supermonster003.autojs6.jetbrains.remotefs

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.util.io.FileUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.supermonster003.autojs6.devprotocol.RemoteAccessDeniedException
import io.github.supermonster003.autojs6.devprotocol.RemoteAlreadyExistsException
import io.github.supermonster003.autojs6.devprotocol.RemoteIsADirectoryException
import io.github.supermonster003.autojs6.devprotocol.RemoteNotFoundException
import io.github.supermonster003.autojs6.devprotocol.RemoteRequestException
import io.github.supermonster003.autojs6.devprotocol.testing.FakeAutoJs6
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import io.github.supermonster003.autojs6.jetbrains.remotefs.copies.RemoteCopies
import io.github.supermonster003.autojs6.jetbrains.remotefs.copies.RemoteCopy
import io.github.supermonster003.autojs6.jetbrains.remotefs.copies.RemoteFiles
import io.github.supermonster003.autojs6.jetbrains.remotefs.ops.RemoteFileOps
import java.nio.file.Files
import java.nio.file.Path

/**
 * P5.3 against a fake AutoJs6 device: new file, new folder, rename, delete (folders recursively), run, the T68 error
 * texts of each failure, the listings that follow, local copies of renamed and deleted files (T120), name checks.
 */
class RemoteFileOpsTest : BasePlatformTestCase() {

    private lateinit var devices: RemoteFsTestDevices
    private lateinit var cache: DeviceFileCache
    private lateinit var root: Path
    private lateinit var engine: RemoteFiles
    private lateinit var ops: RemoteFileOps
    private lateinit var fake: FakeAutoJs6
    private lateinit var dir: String

    override fun setUp() {
        super.setUp()
        devices = RemoteFsTestDevices(testRootDisposable)
        cache = DeviceFileCache(devices.service, testRootDisposable)
        root = FileUtil.createTempDirectory("autojs6-remote-ops", null).toPath()
        engine = RemoteFiles(cache, RemoteCopies(root), testRootDisposable)
        ops = RemoteFileOps(cache, engine)
        fake = devices.fake(DEVICE, NAME)
        dir = fake.fs.workingDir
        fake.fs.writeText("$dir/main.js", "toast(1)")
        fake.fs.writeText("$dir/lib/util.js", "exports.a = 1")
        fake.fs.writeText("$dir/lib/deep/more.js", "1")
        devices.connect(fake)
        waitUntil("the cache to know $DEVICE") { cache.connection(DEVICE) != null }
        listed(dir)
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

    /** Lists [path] into the cache and waits for it. */
    private fun listed(path: String): List<String> {
        cache.load(DEVICE, path)
        waitUntil("$path to be listed") { cache.entries(DEVICE, path) != null }
        return names(path)
    }

    private fun names(path: String): List<String> = cache.entries(DEVICE, path).orEmpty().map { it.name }

    private fun awaitNames(path: String, expected: List<String>) = waitUntil("$path to list $expected (now ${names(path)})") { names(path) == expected }

    private fun ref(path: String, directory: Boolean = false) = RemoteFileRef(DEVICE, path, directory)

    private inline fun <reified T : Throwable> failure(block: () -> Unit): T {
        try {
            block()
        } catch (e: Throwable) {
            if (e is T) return e
            throw AssertionError("Expected ${T::class.java.simpleName}, got $e", e)
        }
        throw AssertionError("Expected ${T::class.java.simpleName}")
    }

    /** The error text shown for [error] is the T68 text of its kind, with the device's message. */
    private fun assertText(key: String, error: RemoteRequestException) = assertEquals(AutoJs6Bundle.message(key, error.error), RemoteFsErrors.describe(error))

    fun testNewFileAndFolder() {
        assertEquals("$dir/a.js", ops.createFile(DEVICE, dir, "a.js"))
        assertEquals("", fake.fs.readText("$dir/a.js"))
        assertEquals("$dir/new", ops.createDirectory(DEVICE, dir, "new"))
        assertTrue(fake.fs.isDirectory("$dir/new"))
        awaitNames(dir, listOf("lib", "new", "a.js", "main.js"))

        // A name in use fails, a file never replaces another file, a folder name in use is no new folder (T120).
        assertText("remotefs.error.already.exists", failure<RemoteAlreadyExistsException> { ops.createFile(DEVICE, dir, "main.js") })
        assertEquals("toast(1)", fake.fs.readText("$dir/main.js"))
        assertText("remotefs.error.already.exists", failure<RemoteAlreadyExistsException> { ops.createDirectory(DEVICE, dir, "lib") })
        assertText("remotefs.error.already.exists", failure<RemoteAlreadyExistsException> { ops.createDirectory(DEVICE, dir, "main.js") })
        assertText("remotefs.error.is.directory", failure<RemoteIsADirectoryException> { ops.createFile(DEVICE, dir, "lib") })
        // In a folder that is gone, or outside the storage.
        assertText("remotefs.error.not.found", failure<RemoteNotFoundException> { ops.createFile(DEVICE, "$dir/gone", "x.js") })
        assertFalse(fake.fs.exists("$dir/gone"))
        assertText("remotefs.error.access.denied", failure<RemoteAccessDeniedException> { ops.createFile(DEVICE, "/system", "x.js") })
    }

    fun testSystemErrorTexts() {
        // AutoJs6 passes Java's own message on for a new file below a file: the end names the kind (T127).
        assertText("remotefs.error.not.directory", RemoteRequestException("fs.write", "$dir/main.js/x.js (Not a directory)"))
        assertText("remotefs.error.not.found", RemoteRequestException("fs.write", "$dir/x.js (No such file or directory)"))
        assertText("remotefs.error.is.directory", RemoteRequestException("fs.write", "$dir/lib (Is a directory)"))
        assertText("remotefs.error.already.exists", RemoteRequestException("fs.mkdir", "$dir/lib (File exists)"))
        assertText("remotefs.error.access.denied", RemoteRequestException("fs.write", "/system/x.js (Permission denied)"))
        assertText("remotefs.error.access.denied", RemoteRequestException("fs.write", "/system/x.js (Read-only file system)"))
        // Anything else, or a phrase only inside the path, stays a plain device error.
        assertText("remotefs.error.device", RemoteRequestException("fs.mkdir", "Cannot create directory: $dir/a"))
        assertText("remotefs.error.device", RemoteRequestException("fs.write", "$dir/a (Not a directory)/b.js"))
        assertText("remotefs.error.device", RemoteRequestException("fs.write", "$dir/a.js (Out of memory)"))
    }

    fun testRename() {
        assertEquals("$dir/start.js", ops.rename(ref("$dir/main.js"), "start.js"))
        assertEquals("toast(1)", fake.fs.readText("$dir/start.js"))
        assertFalse(fake.fs.exists("$dir/main.js"))
        awaitNames(dir, listOf("lib", "start.js"))

        // Never onto an existing entry; a missing entry; the roots.
        assertText("remotefs.error.already.exists", failure<RemoteAlreadyExistsException> { ops.rename(ref("$dir/start.js"), "lib") })
        assertTrue(fake.fs.exists("$dir/start.js"))
        assertText("remotefs.error.not.found", failure<RemoteNotFoundException> { ops.rename(ref("$dir/none.js"), "x.js") })
        failure<IllegalArgumentException> { ops.rename(RemoteFileRef(DEVICE, dir, isDirectory = true, isRoot = true), "x") }
        // The same name does nothing.
        val before = devices.requests.size
        assertEquals("$dir/start.js", ops.rename(ref("$dir/start.js"), "start.js"))
        assertEquals(before, devices.requests.size)
    }

    fun testRenameMovesLocalCopiesAndDropsOldListings() {
        val copy = engine.fetch(DEVICE, "$dir/lib/deep/more.js")
        val local = copy.localPath
        listed("$dir/lib")
        listed("$dir/lib/deep")
        ops.rename(ref("$dir/lib", directory = true), "src")
        // The copy follows the device file and keeps its local file (T120); the old folder is no longer listed.
        assertEquals("$dir/src/deep/more.js", copy.remotePath)
        assertEquals(local, copy.localPath)
        assertSame(copy, engine.copies.find(local))
        assertEquals(DirState.NotLoaded, cache.state(DEVICE, "$dir/lib"))
        assertEquals(DirState.NotLoaded, cache.state(DEVICE, "$dir/lib/deep"))
        awaitNames(dir, listOf("src", "main.js"))
        // Saving the copy now uploads to the new path.
        val file = engine.localFile(copy)!!
        val document = FileDocumentManager.getInstance().getDocument(file)!!
        WriteCommandAction.runWriteCommandAction(project) { document.setText("2") }
        FileDocumentManager.getInstance().saveDocument(document)
        waitUntil("the upload to the new path") { fake.fs.readText("$dir/src/deep/more.js") == "2" && copy.state == RemoteCopy.State.SYNCED }
    }

    fun testDelete() {
        listed("$dir/lib")
        // A folder with everything in it; an entry inside a selected folder is covered by the folder (one request).
        val failures = ops.delete(listOf(ref("$dir/lib", directory = true), ref("$dir/lib/util.js")))
        assertEmpty(failures.entries)
        assertFalse(fake.fs.exists("$dir/lib"))
        // The fake device thread may still be appending (a refresh after the delete): iterate under the list's lock.
        assertEquals(1, synchronized(devices.requests) { devices.requests.count { it.startsWith("fs.delete ") } })
        assertEquals(DirState.NotLoaded, cache.state(DEVICE, "$dir/lib"))
        awaitNames(dir, listOf("main.js"))

        // Failures are collected, the other entries still deleted.
        fake.fs.writeText("$dir/b.js", "")
        val result = ops.delete(listOf(ref("$dir/none.js"), ref("$dir/b.js")))
        assertEquals(listOf(ref("$dir/none.js")), result.keys.toList())
        assertText("remotefs.error.not.found", result.values.single() as RemoteNotFoundException)
        assertFalse(fake.fs.exists("$dir/b.js"))
        fake.behavior.requestFailures["fs.delete"] = "Access denied: $dir/main.js"
        assertText("remotefs.error.access.denied", ops.delete(listOf(ref("$dir/main.js"))).values.single() as RemoteAccessDeniedException)
        failure<IllegalArgumentException> { ops.delete(listOf(RemoteFileRef(DEVICE, dir, isDirectory = true, isRoot = true))) }
    }

    fun testDeleteClosesSyncedCopiesAndKeepsEditedOnes() {
        val synced = engine.fetch(DEVICE, "$dir/lib/util.js")
        val edited = engine.fetch(DEVICE, "$dir/lib/deep/more.js")
        val document = FileDocumentManager.getInstance().getDocument(engine.localFile(edited)!!)!!
        WriteCommandAction.runWriteCommandAction(project) { document.setText("unsaved") }
        val other = engine.fetch(DEVICE, "$dir/main.js")
        ops.delete(listOf(ref("$dir/lib", directory = true)))
        // Synced and unedited: removed; edited: kept, marked deleted on the device (T120); others untouched.
        waitUntil("the synced copy to go") { engine.copies.find(synced.localPath) == null }
        assertFalse(Files.exists(Path.of(synced.localPath)))
        waitUntil("the edited copy to conflict") { edited.state == RemoteCopy.State.CONFLICT }
        assertTrue(edited.deviceDeleted)
        assertSame(edited, engine.copies.find(edited.localPath))
        assertEquals(RemoteCopy.State.SYNCED, other.state)
        assertSame(other, engine.copies.find(other.localPath))
        WriteCommandAction.runWriteCommandAction(project) { document.setText("exports.a = 1") }
        FileDocumentManager.getInstance().saveDocument(document)
    }

    fun testRun() {
        ops.run(DEVICE, "$dir/main.js")
        assertEquals(listOf("$dir/main.js"), fake.fs.scriptRuns.toList())
        fake.behavior.requestFailures["script.run"] = "Is a directory: $dir/lib"
        assertText("remotefs.error.is.directory", failure<RemoteIsADirectoryException> { ops.run(DEVICE, "$dir/lib") })
    }

    fun testNames() {
        assertNull(RemoteFileOps.nameProblem("a.js"))
        assertNull(RemoteFileOps.nameProblem("..a"))
        assertNull(RemoteFileOps.nameProblem("中文 名称.js"))
        assertEquals(AutoJs6Bundle.message("remotefs.name.empty"), RemoteFileOps.nameProblem(" "))
        assertEquals(AutoJs6Bundle.message("remotefs.name.separator"), RemoteFileOps.nameProblem("a/b"))
        assertEquals(AutoJs6Bundle.message("remotefs.name.separator"), RemoteFileOps.nameProblem("a\\b"))
        assertEquals(AutoJs6Bundle.message("remotefs.name.dots"), RemoteFileOps.nameProblem(".."))
    }

    private companion object {
        const val DEVICE = "ops-1"
        const val NAME = "Ops Phone"
    }
}
