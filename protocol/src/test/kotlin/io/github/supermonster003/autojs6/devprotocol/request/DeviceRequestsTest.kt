package io.github.supermonster003.autojs6.devprotocol.request

import com.google.gson.JsonObject
import io.github.supermonster003.autojs6.devprotocol.ConnectionClosedException
import io.github.supermonster003.autojs6.devprotocol.FAST_WITHOUT_HEARTBEAT
import io.github.supermonster003.autojs6.devprotocol.Harness
import io.github.supermonster003.autojs6.devprotocol.NotConnectedException
import io.github.supermonster003.autojs6.devprotocol.RemoteAccessDeniedException
import io.github.supermonster003.autojs6.devprotocol.RemoteAlreadyExistsException
import io.github.supermonster003.autojs6.devprotocol.RemoteErrors
import io.github.supermonster003.autojs6.devprotocol.RemoteIsADirectoryException
import io.github.supermonster003.autojs6.devprotocol.RemoteNotADirectoryException
import io.github.supermonster003.autojs6.devprotocol.RemoteNotFoundException
import io.github.supermonster003.autojs6.devprotocol.RemoteRequestException
import io.github.supermonster003.autojs6.devprotocol.RequestTimeoutException
import io.github.supermonster003.autojs6.devprotocol.TransferCancelledException
import io.github.supermonster003.autojs6.devprotocol.UnsupportedFeatureException
import io.github.supermonster003.autojs6.devprotocol.await
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionOptions
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.failure
import io.github.supermonster003.autojs6.devprotocol.message.Features
import io.github.supermonster003.autojs6.devprotocol.message.MessageType
import io.github.supermonster003.autojs6.devprotocol.message.Messages
import io.github.supermonster003.autojs6.devprotocol.requestParams
import io.github.supermonster003.autojs6.devprotocol.sync.Md5
import io.github.supermonster003.autojs6.devprotocol.testing.FakeAutoJs6
import io.github.supermonster003.autojs6.devprotocol.testing.FakePeer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Base64
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.random.Random

/** P1.7: typed `sys.info` / `fs.*` / `script.run`, error mapping, timeouts, ids, chunked transfers with progress and cancel. */
class DeviceRequestsTest {

    private val harness = Harness(FAST_WITHOUT_HEARTBEAT)

    private lateinit var fake: FakeAutoJs6
    private lateinit var connection: DeviceConnection
    private lateinit var requests: DeviceRequests

    private val peer: FakePeer get() = fake.peers[0]

    @AfterEach
    fun tearDown() = harness.close()

    private fun attach(configure: FakeAutoJs6.() -> Unit = {}) {
        val (device, target) = harness.serverFake(configure)
        fake = device
        connection = harness.connect(target)
        requests = DeviceRequests(connection)
    }

    @Test
    fun typedRequestsFollowTheHostSemantics() {
        attach()
        val info = requests.sysInfo().await()
        assertEquals(SysInfo("6.8.0", 6640, 2, fake.behavior.features!!, "Fake Device", 35, WORKING_DIR, STORAGE), info)

        val roots = requests.roots().await()
        assertEquals(WORKING_DIR, roots.workingDir)
        assertEquals(STORAGE, roots.externalStorage)
        assertEquals(listOf(WORKING_DIR, STORAGE), roots.roots.map { it.path })

        assertEquals("$PROJECT/lib", requests.mkdir("$PROJECT/lib").await())
        val written = requests.write("$PROJECT/main.js", "log(1)".toByteArray()).await()
        assertEquals(WriteResult("$PROJECT/main.js", 6, 6, written.mtime), written)
        assertTrue(written.mtime > 0)
        requests.write("$PROJECT/lib/util.js", "x".toByteArray()).await()
        val writeParams = peer.requestParams(RequestMethod.FS_WRITE)[0]
        assertEquals("base64", writeParams["encoding"].asString)
        assertEquals("log(1)", String(Base64.getDecoder().decode(writeParams["content"].asString)))
        assertTrue(writeParams["create"].asBoolean && writeParams["overwrite"].asBoolean && writeParams["mkdirs"].asBoolean)
        assertNull(writeParams["append"], "append is only sent for later pieces")

        val stat = requests.stat("$PROJECT/main.js").await()
        assertTrue(stat.exists)
        assertEquals(RemoteFileType.FILE, stat.type)
        assertEquals(6L, stat.size)
        val missing = requests.stat("$WORKING_DIR/none").await()
        assertFalse(missing.exists)
        assertNull(missing.type)
        assertTrue(requests.stat("/sdcard/Scripts/demo").await().isDirectory, "the /sdcard alias")

        val listing = requests.list(PROJECT).await()
        assertEquals(PROJECT, listing.path)
        assertEquals(listOf("lib", "main.js"), listing.entries.map { it.name }, "directories first")
        assertTrue(listing.entries[0].isDirectory)
        assertNull(listing.entries[1].md5, "no md5 without hash")
        val hashed = requests.list(PROJECT, hash = true).await()
        assertEquals(Md5.of("log(1)".toByteArray()), hashed.entries[1].md5)
        assertEquals("$PROJECT/main.js", hashed.entries[1].path)
        assertEquals(listOf(false, true), peer.requestParams(RequestMethod.FS_LIST).map { it["hash"]?.asBoolean ?: false })

        val read = requests.read("$PROJECT/main.js").await()
        assertEquals("log(1)", String(read.content))
        assertTrue(read.eof)
        assertEquals(6L, read.size)
        assertEquals("base64", peer.requestParams(RequestMethod.FS_READ)[0]["encoding"].asString)
        val piece = requests.read("$PROJECT/main.js", offset = 4, length = 10).await()
        assertEquals("1)", String(piece.content))
        assertEquals(4L, piece.offset)
        assertTrue(piece.eof)

        requests.write("$PROJECT/main.js", ";log(2)".toByteArray(), append = true).await()
        assertEquals("log(1);log(2)", fake.fs.readText("$PROJECT/main.js"))

        assertEquals("$PROJECT/app.js", requests.rename("$PROJECT/main.js", "$PROJECT/app.js").await())
        assertEquals("$PROJECT/app.js", requests.runScript("$PROJECT/app.js").await())
        assertEquals(listOf("$PROJECT/app.js"), fake.fs.scriptRuns)
        assertEquals(PROJECT, requests.delete(PROJECT, recursive = true).await())
        assertFalse(fake.fs.exists(PROJECT))
        assertTrue(peer.requestParams(RequestMethod.FS_DELETE)[0]["recursive"].asBoolean)
        assertFalse(peer.requestParams(RequestMethod.FS_RENAME)[0]["overwrite"].asBoolean)
    }

    @Test
    fun errorPhrasesMapToTypedExceptions() {
        attach()
        fake.fs.writeText("$WORKING_DIR/a.js", "a")
        fake.fs.writeText("$WORKING_DIR/Not found.js", "phrase in a name")
        fake.fs.writeText("$WORKING_DIR/Access denied/inner.js", "phrase in a directory name")

        val notFound = requests.read("$WORKING_DIR/none.js").failure()
        assertEquals(RemoteNotFoundException::class.java, notFound.javaClass)
        assertEquals(RequestMethod.FS_READ, (notFound as RemoteRequestException).method)
        assertEquals("Not found: $WORKING_DIR/none.js", notFound.error)
        assertEquals(RemoteAlreadyExistsException::class.java, requests.write("$WORKING_DIR/a.js", byteArrayOf(1), overwrite = false).failure().javaClass)
        assertEquals(RemoteIsADirectoryException::class.java, requests.read(WORKING_DIR).failure().javaClass)
        assertEquals(RemoteNotADirectoryException::class.java, requests.list("$WORKING_DIR/a.js").failure().javaClass)
        assertEquals(RemoteAccessDeniedException::class.java, requests.stat("/data/data/org.autojs.autojs6").failure().javaClass)
        assertEquals(RemoteNotFoundException::class.java, requests.write("$WORKING_DIR/none.js", byteArrayOf(1), append = true).failure().javaClass, "Not found (cannot append)")

        // Only the start of the message counts: a path that contains a phrase does not change the type.
        assertEquals(RemoteAlreadyExistsException::class.java, requests.write("$WORKING_DIR/Not found.js", byteArrayOf(1), overwrite = false).failure().javaClass)
        assertEquals(RemoteNotFoundException::class.java, requests.read("$WORKING_DIR/Already exists/Access denied/Is a directory/Not a directory").failure().javaClass)
        val generic = requests.delete("$WORKING_DIR/Access denied", recursive = false).failure()
        assertEquals(RemoteRequestException::class.java, generic.javaClass, "Directory not empty: .../Access denied")
        assertTrue(fake.fs.exists("$WORKING_DIR/Access denied/inner.js"))

        fake.behavior.requestFailures[RequestMethod.SYS_INFO] = "Access denied: sys.info is disabled"
        val injected = requests.sysInfo().failure()
        assertEquals(RemoteAccessDeniedException::class.java, injected.javaClass)
        assertEquals(RequestMethod.SYS_INFO, (injected as RemoteRequestException).method)

        assertEquals(RemoteNotFoundException::class.java, RemoteErrors.map("fs.stat", "  not FOUND: x").javaClass, "case-insensitive, trimmed")
        assertEquals(RemoteRequestException::class.java, RemoteErrors.map("fs.stat", "Failed: /x/Not found").javaClass)
        assertEquals("request \"fs.stat\" failed", RemoteErrors.map("fs.stat", null).message)
        assertEquals("request \"fs.stat\" failed", RemoteErrors.map("fs.stat", " ").message)
        assertTrue(connection.isAttached, "request errors leave the connection alone")
    }

    @Test
    fun requestsTimeOutWithTheConfiguredLimits() {
        assertEquals(30_000L, ConnectionOptions.DEFAULT.requestTimeoutMillis)
        assertEquals(120_000L, ConnectionOptions.DEFAULT.fileRequestTimeoutMillis)
        harness.options = harness.options.copy(requestTimeoutMillis = 300, fileRequestTimeoutMillis = 700)
        attach { behavior.answerRequests = false }

        val started = System.nanoTime()
        val error = timeoutOf(requests.sysInfo())
        assertEquals(RequestMethod.SYS_INFO, error.method)
        assertEquals(300L, error.timeoutMillis)
        assertTrue((System.nanoTime() - started) / 1_000_000 in 250L..2_500L)
        assertEquals(700L, timeoutOf(requests.read("$WORKING_DIR/a.js")).timeoutMillis)
        assertEquals(700L, timeoutOf(requests.write("$WORKING_DIR/a.js", byteArrayOf(1))).timeoutMillis)
        assertEquals(300L, timeoutOf(requests.list(WORKING_DIR)).timeoutMillis)
        assertTrue(connection.isAttached, "a timeout does not close the connection")

        // A late answer to a request that already timed out is ignored.
        val late = peer.messages(MessageType.REQUEST).first().id!!
        peer.send(Messages.response(late, true, JsonObject(), null))
        fake.behavior.answerRequests = true
        assertEquals("Fake Device", requests.sysInfo().await().deviceName)
    }

    private fun timeoutOf(future: CompletableFuture<*>): RequestTimeoutException {
        val error = future.failure()
        assertTrue(error is RequestTimeoutException, "$error (connection ${connection.state}, closed by ${connection.closeFuture.getNow(null)})")
        return error as RequestTimeoutException
    }

    @Test
    fun requestsFailWhenTheConnectionIsGone() {
        harness.options = harness.options.copy(autoReconnect = false)
        attach { behavior.answerRequests = false }
        val pending = requests.stat("$WORKING_DIR/a.js")
        fake.awaitPeers(1)
        FakeAutoJs6.waitUntil(5_000, "request sent") { peer.messages(MessageType.REQUEST).isNotEmpty() }
        fake.crash()
        val error = pending.failure()
        assertTrue(error is ConnectionClosedException, "$error")
        connection.closeFuture.await()
        assertTrue(requests.sysInfo().failure() is NotConnectedException)
        assertTrue(requests.writeFile("$WORKING_DIR/b.js", byteArrayOf(1)).failure() is NotConnectedException)
    }

    @Test
    fun responsesAreMatchedByIdInAnyOrder() {
        attach { behavior.answerRequests = false }
        val first = requests.stat("$WORKING_DIR/one")
        val second = requests.stat("$WORKING_DIR/two")
        val third = requests.sysInfo()
        FakeAutoJs6.waitUntil(5_000, "three requests") { peer.messages(MessageType.REQUEST).size == 3 }
        val ids = peer.messages(MessageType.REQUEST).map { it.id!! }
        assertEquals(3, ids.distinct().size)
        assertEquals(ids.sorted(), ids, "ids increase")

        peer.send(Messages.response(ids.last() + 100, true, JsonObject(), null))
        peer.send(Messages.response(ids[2], true, JsonObject().apply { addProperty("deviceName", "third") }, null))
        peer.send(Messages.response(ids[1], true, JsonObject().apply { addProperty("exists", true); addProperty("type", "file"); addProperty("size", 2) }, null))
        peer.send(Messages.response(ids[0], false, null, "Not found: /one"))
        assertEquals("third", third.await().deviceName)
        assertEquals(RemoteStat("$WORKING_DIR/two", true, RemoteFileType.FILE, 2, 0), second.await())
        assertTrue(first.failure() is RemoteNotFoundException)
        assertTrue(connection.isAttached, "an unknown id is ignored")
    }

    @Test
    fun threeMibFileIsUploadedAndDownloadedInPieces() {
        attach()
        val content = Random(7).nextBytes(3 * CHUNK)
        val path = "$WORKING_DIR/big/data.bin"
        val uploaded = CopyOnWriteArrayList<Pair<Long, Long>>()
        val result = requests.writeFile(path, content, progress = { done, total -> uploaded.add(done to total) }).await(20_000)
        assertEquals(content.size.toLong(), result.written)
        assertEquals(content.size.toLong(), result.size)
        assertEquals(Md5.of(content), Md5.of(fake.fs.read(path)!!), "device copy")
        val writes = peer.requestParams(RequestMethod.FS_WRITE)
        assertEquals(listOf(false, true, true), writes.map { it["append"]?.asBoolean ?: false })
        assertEquals(listOf(CHUNK, CHUNK, CHUNK), writes.map { Base64.getDecoder().decode(it["content"].asString).size })
        assertTrue(writes.all { it["mkdirs"].asBoolean })
        assertEquals((1..3).map { it.toLong() * CHUNK to content.size.toLong() }, uploaded)

        val downloaded = CopyOnWriteArrayList<Pair<Long, Long>>()
        val bytes = requests.readFile(path, progress = { done, total -> downloaded.add(done to total) }).await(20_000)
        assertEquals(Md5.of(content), Md5.of(bytes))
        assertArrayEquals(content, bytes)
        assertEquals(1, peer.requestParams(RequestMethod.FS_STAT).size, "the size comes from fs.stat")
        val reads = peer.requestParams(RequestMethod.FS_READ)
        assertEquals(listOf(0L, CHUNK.toLong(), 2L * CHUNK), reads.map { it["offset"].asLong })
        assertTrue(reads.all { it["length"].asLong == CHUNK.toLong() })
        assertEquals((1..3).map { it.toLong() * CHUNK to content.size.toLong() }, downloaded)
    }

    @Test
    fun raggedTailAndSmallFiles() {
        attach()
        val content = Random(11).nextBytes(CHUNK + 1)
        val path = "$WORKING_DIR/tail.bin"
        requests.writeFile(path, content).await(10_000)
        assertEquals(listOf(CHUNK, 1), peer.requestParams(RequestMethod.FS_WRITE).map { Base64.getDecoder().decode(it["content"].asString).size })
        assertArrayEquals(content, requests.readFile(path).await(10_000))
        assertEquals(2, peer.requestParams(RequestMethod.FS_READ).size)

        // Up to one piece: a single request each way, progress reported once.
        val small = "small".toByteArray()
        val progress = CopyOnWriteArrayList<Pair<Long, Long>>()
        requests.writeFile("$WORKING_DIR/small.txt", small, progress = { done, total -> progress.add(done to total) }).await()
        assertEquals(3, peer.requestParams(RequestMethod.FS_WRITE).size)
        assertArrayEquals(small, requests.readFile("$WORKING_DIR/small.txt", progress = { done, total -> progress.add(done to total) }).await())
        val reads = peer.requestParams(RequestMethod.FS_READ)
        assertEquals(3, reads.size)
        assertNull(reads.last()["offset"], "a small file is read in one request")
        assertEquals(listOf(5L to 5L, 5L to 5L), progress)

        // overwrite = false applies to the first piece of a chunked upload.
        val refused = requests.writeFile(path, content, overwrite = false).failure()
        assertTrue(refused is RemoteAlreadyExistsException, "$refused")
    }

    @Test
    fun cancellingAnUploadLeavesAPartialFileAndSaysSo() {
        attach()
        val content = Random(1).nextBytes(3 * CHUNK)
        val path = "$WORKING_DIR/partial.bin"
        val cancel = CancellationFlag()
        val error = requests.writeFile(path, content, progress = { done, _ -> if (done >= CHUNK) cancel.cancel() }, cancel = cancel).failure(10_000)
        error as TransferCancelledException
        assertEquals(path, error.path)
        assertTrue(error.upload)
        assertTrue(error.deviceFileMayBeIncomplete)
        assertEquals("Writing $path was cancelled (the file on the device may be incomplete)", error.message)
        assertEquals(1, peer.requestParams(RequestMethod.FS_WRITE).size)
        assertEquals(CHUNK, fake.fs.read(path)!!.size, "the device keeps the first piece")

        // Cancelled before the first piece: nothing is sent and the device has no file.
        val early = CancellationFlag().apply { cancel() }
        val untouched = requests.writeFile("$WORKING_DIR/other.bin", content, cancel = early).failure() as TransferCancelledException
        assertTrue(untouched.upload)
        assertFalse(untouched.deviceFileMayBeIncomplete)
        assertEquals("Writing $WORKING_DIR/other.bin was cancelled", untouched.message)
        assertTrue(requests.writeFile("$WORKING_DIR/small.txt", byteArrayOf(1), cancel = early).failure() is TransferCancelledException)
        assertEquals(1, peer.requestParams(RequestMethod.FS_WRITE).size)
        assertFalse(fake.fs.exists("$WORKING_DIR/other.bin"))
    }

    @Test
    fun cancellingADownloadStopsBetweenPieces() {
        attach()
        val path = "$WORKING_DIR/download.bin"
        fake.fs.writeFile(path, Random(2).nextBytes(3 * CHUNK))
        val cancel = CancellationFlag()
        val error = requests.readFile(path, progress = { done, _ -> if (done >= CHUNK) cancel.cancel() }, cancel = cancel).failure(10_000)
        error as TransferCancelledException
        assertFalse(error.upload)
        assertFalse(error.deviceFileMayBeIncomplete)
        assertEquals("Reading $path was cancelled", error.message)
        assertEquals(1, peer.requestParams(RequestMethod.FS_READ).size)
    }

    @Test
    fun withoutChunkedSupportFilesGoInOneRequest() {
        attach { behavior.features = listOf(Features.HEARTBEAT, Features.REQUEST, Features.FS, Features.BYE) }
        assertFalse(connection.hasFeature(Features.FS_CHUNKED))
        val content = Random(3).nextBytes(3 * CHUNK)
        val path = "$WORKING_DIR/whole.bin"
        requests.writeFile(path, content).await(10_000)
        val writes = peer.requestParams(RequestMethod.FS_WRITE)
        assertEquals(1, writes.size)
        assertNull(writes[0]["append"])
        assertArrayEquals(content, requests.readFile(path).await(10_000))
        assertTrue(peer.requestParams(RequestMethod.FS_STAT).isEmpty())
        val reads = peer.requestParams(RequestMethod.FS_READ)
        assertEquals(1, reads.size)
        assertNull(reads[0]["offset"])

        // Pieces need fs.chunked: an older device would return the whole file or replace it.
        assertEquals(Features.FS_CHUNKED, (requests.read(path, offset = 0, length = 10).failure() as UnsupportedFeatureException).feature)
        assertTrue(requests.read(path, length = 10).failure() is UnsupportedFeatureException)
        assertTrue(requests.write(path, byteArrayOf(1), append = true).failure() is UnsupportedFeatureException)
        assertEquals(1, peer.requestParams(RequestMethod.FS_READ).size, "nothing was sent")
        assertEquals(1, peer.requestParams(RequestMethod.FS_WRITE).size)
        assertEquals(content.size, fake.fs.read(path)!!.size)
    }

    @Test
    fun remotePaths() {
        assertEquals("/a/b/c.js", RemotePaths.join("/a/", "/b", "c.js"))
        assertEquals("/", RemotePaths.join("/"))
        assertEquals("a/b", RemotePaths.join("a", "", "b/"))
        assertEquals("c.js", RemotePaths.basename("/a/b/c.js"))
        assertEquals("b", RemotePaths.basename("/a/b/"))
        assertEquals("/a/b", RemotePaths.dirname("/a/b/c.js"))
        assertEquals("/", RemotePaths.dirname("/a"))
        assertEquals("b/c.js", RemotePaths.relativize("/a", "/a/b/c.js"))
        assertEquals("", RemotePaths.relativize("/a/", "/a"))
        assertNull(RemotePaths.relativize("/a", "/ab/c.js"))
    }

    private companion object {
        const val STORAGE = "/storage/emulated/0"
        const val WORKING_DIR = "$STORAGE/Scripts"
        const val PROJECT = "$WORKING_DIR/demo"
        val CHUNK = DeviceRequests.CHUNK_SIZE
    }
}
