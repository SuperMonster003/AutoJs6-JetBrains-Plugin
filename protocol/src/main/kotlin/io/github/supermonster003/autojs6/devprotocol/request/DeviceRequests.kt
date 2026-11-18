package io.github.supermonster003.autojs6.devprotocol.request

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import io.github.supermonster003.autojs6.devprotocol.DevProtocolException
import io.github.supermonster003.autojs6.devprotocol.ProtocolDefaults
import io.github.supermonster003.autojs6.devprotocol.TransferCancelledException
import io.github.supermonster003.autojs6.devprotocol.UnsupportedFeatureException
import io.github.supermonster003.autojs6.devprotocol.connection.RequestChannel
import io.github.supermonster003.autojs6.devprotocol.message.Features
import io.github.supermonster003.autojs6.devprotocol.message.booleanOrNull
import io.github.supermonster003.autojs6.devprotocol.message.intOrNull
import io.github.supermonster003.autojs6.devprotocol.message.longOrNull
import io.github.supermonster003.autojs6.devprotocol.message.stringOrNull
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean

/** Request methods understood by AutoJs6 6.8.0+ (protocol.md section 6). */
object RequestMethod {
    const val SYS_INFO: String = "sys.info"
    const val FS_ROOTS: String = "fs.roots"
    const val FS_LIST: String = "fs.list"
    const val FS_STAT: String = "fs.stat"
    const val FS_READ: String = "fs.read"
    const val FS_WRITE: String = "fs.write"
    const val FS_MKDIR: String = "fs.mkdir"
    const val FS_DELETE: String = "fs.delete"
    const val FS_RENAME: String = "fs.rename"
    const val SCRIPT_RUN: String = "script.run"

    /** 3-Probe Debugger (protocol.md 11.1); only forwarded by this module. */
    const val DEBUG_INFO: String = "debug.info"
    const val DEBUG_START: String = "debug.start"
}

data class SysInfo(
    val appVersion: String,
    val appVersionCode: Int,
    val protocolVersion: Int,
    val features: List<String>,
    val deviceName: String,
    val sdk: Int,
    val workingDir: String,
    val externalStorage: String,
)

data class RemoteRoot(val name: String, val path: String)

data class RemoteRoots(val workingDir: String, val externalStorage: String, val roots: List<RemoteRoot>)

enum class RemoteFileType { FILE, DIRECTORY }

data class RemoteEntry(
    val name: String,
    val path: String,
    val type: RemoteFileType,
    val size: Long,
    val mtime: Long,
    /** Only in answers to `fs.list` with `hash` (files up to 16 MB). */
    val md5: String?,
) {
    val isDirectory: Boolean get() = type == RemoteFileType.DIRECTORY
}

data class RemoteListing(val path: String, val entries: List<RemoteEntry>)

data class RemoteStat(val path: String, val exists: Boolean, val type: RemoteFileType?, val size: Long, val mtime: Long) {
    val isDirectory: Boolean get() = type == RemoteFileType.DIRECTORY
}

/** One `fs.read` answer, with the content already decoded. [size] is the total file size. */
class ReadResult(val path: String, val size: Long, val offset: Long, val eof: Boolean, val content: ByteArray) {
    val length: Int get() = content.size
}

data class WriteResult(val path: String, val size: Long, val written: Long, val mtime: Long)

/** Progress of a file transfer: [done] of [total] bytes. Called on the runtime's workers. */
fun interface TransferProgress {
    fun onProgress(done: Long, total: Long)
}

/** Cancels a chunked transfer between two pieces. */
class CancellationFlag {
    private val cancelled = AtomicBoolean()

    val isCancelled: Boolean get() = cancelled.get()

    fun cancel() {
        cancelled.set(true)
    }
}

/**
 * Typed `request` / `response` calls (protocol.md section 6). Errors map to the typed exceptions of
 * `RemoteErrors`; ordinary requests time out after 30 s, `fs.read` / `fs.write` after 120 s (connection options).
 */
class DeviceRequests(private val channel: RequestChannel) {

    private val fileTimeout: Long get() = channel.options.fileRequestTimeoutMillis

    fun sysInfo(): CompletableFuture<SysInfo> = call(RequestMethod.SYS_INFO) { result ->
        val obj = result.asObject()
        SysInfo(
            appVersion = obj.stringOrNull("appVersion").orEmpty(),
            appVersionCode = obj.intOrNull("appVersionCode") ?: 0,
            protocolVersion = obj.intOrNull("protocolVersion") ?: 1,
            features = obj.strings("features"),
            deviceName = obj.stringOrNull("deviceName").orEmpty(),
            sdk = obj.intOrNull("sdk") ?: 0,
            workingDir = obj.stringOrNull("workingDir").orEmpty(),
            externalStorage = obj.stringOrNull("externalStorage").orEmpty(),
        )
    }

    fun roots(): CompletableFuture<RemoteRoots> = call(RequestMethod.FS_ROOTS) { result ->
        val obj = result.asObject()
        RemoteRoots(
            workingDir = obj.stringOrNull("workingDir").orEmpty(),
            externalStorage = obj.stringOrNull("externalStorage").orEmpty(),
            roots = (obj["roots"] as? JsonArray).orEmpty().mapNotNull { item ->
                val root = item as? JsonObject ?: return@mapNotNull null
                val path = root.stringOrNull("path") ?: return@mapNotNull null
                RemoteRoot(root.stringOrNull("name") ?: path, path)
            },
        )
    }

    fun list(path: String, hash: Boolean = false): CompletableFuture<RemoteListing> =
        call(RequestMethod.FS_LIST, params { addProperty("path", path); if (hash) addProperty("hash", true) }) { result ->
            val obj = result.asObject()
            val dir = obj.stringOrNull("path") ?: path
            RemoteListing(dir, (obj["entries"] as? JsonArray).orEmpty().mapNotNull { item ->
                val entry = item as? JsonObject ?: return@mapNotNull null
                val name = entry.stringOrNull("name") ?: return@mapNotNull null
                RemoteEntry(
                    name = name,
                    path = entry.stringOrNull("path") ?: RemotePaths.join(dir, name),
                    type = if (entry.stringOrNull("type") == "directory") RemoteFileType.DIRECTORY else RemoteFileType.FILE,
                    size = entry.longOrNull("size") ?: 0,
                    mtime = entry.longOrNull("mtime") ?: 0,
                    md5 = entry.stringOrNull("md5")?.lowercase(),
                )
            })
        }

    fun stat(path: String): CompletableFuture<RemoteStat> = call(RequestMethod.FS_STAT, params { addProperty("path", path) }) { result ->
        val obj = result.asObject()
        RemoteStat(
            path = obj.stringOrNull("path") ?: path,
            exists = obj.booleanOrNull("exists") ?: false,
            type = when (obj.stringOrNull("type")) {
                "directory" -> RemoteFileType.DIRECTORY
                "file" -> RemoteFileType.FILE
                else -> null
            },
            size = obj.longOrNull("size") ?: 0,
            mtime = obj.longOrNull("mtime") ?: 0,
        )
    }

    /**
     * One `fs.read`; with [offset] or [length] it reads a piece, which needs `fs.chunked` (a device without it would
     * ignore both and return the whole file, so the call fails with [UnsupportedFeatureException]). Content is base64.
     */
    fun read(path: String, offset: Long? = null, length: Long? = null): CompletableFuture<ReadResult> =
        if ((offset != null || length != null) && !channel.hasFeature(Features.FS_CHUNKED)) unsupported(Features.FS_CHUNKED)
        else call(RequestMethod.FS_READ, params {
            addProperty("path", path)
            addProperty("encoding", "base64")
            offset?.let { addProperty("offset", it) }
            length?.let { addProperty("length", it) }
        }, fileTimeout) { result ->
            val obj = result.asObject()
            val content = decodeContent(obj.stringOrNull("content").orEmpty(), obj.stringOrNull("encoding"))
            ReadResult(
                path = obj.stringOrNull("path") ?: path,
                size = obj.longOrNull("size") ?: content.size.toLong(),
                offset = obj.longOrNull("offset") ?: (offset ?: 0),
                eof = obj.booleanOrNull("eof") ?: true,
                content = content,
            )
        }

    /**
     * One `fs.write` (base64). [append] adds to an existing file (later pieces of a chunked upload); it needs
     * `fs.chunked`, since a device without it would replace the file ([UnsupportedFeatureException]).
     */
    fun write(
        path: String,
        content: ByteArray,
        create: Boolean = true,
        overwrite: Boolean = true,
        mkdirs: Boolean = true,
        append: Boolean = false,
    ): CompletableFuture<WriteResult> = if (append && !channel.hasFeature(Features.FS_CHUNKED)) unsupported(Features.FS_CHUNKED) else call(RequestMethod.FS_WRITE, params {
        addProperty("path", path)
        addProperty("content", Base64.getEncoder().encodeToString(content))
        addProperty("encoding", "base64")
        addProperty("create", create)
        addProperty("overwrite", overwrite)
        addProperty("mkdirs", mkdirs)
        if (append) addProperty("append", true)
    }, fileTimeout) { result -> writeResultOf(result, path, content.size.toLong()) }

    fun mkdir(path: String): CompletableFuture<String> = pathCall(RequestMethod.FS_MKDIR, params { addProperty("path", path) }, path)

    fun delete(path: String, recursive: Boolean = false): CompletableFuture<String> =
        pathCall(RequestMethod.FS_DELETE, params { addProperty("path", path); addProperty("recursive", recursive) }, path)

    fun rename(path: String, newPath: String, overwrite: Boolean = false): CompletableFuture<String> =
        pathCall(RequestMethod.FS_RENAME, params { addProperty("path", path); addProperty("newPath", newPath); addProperty("overwrite", overwrite) }, newPath)

    /** Runs a script file that is already on the device. */
    fun runScript(path: String): CompletableFuture<String> = pathCall(RequestMethod.SCRIPT_RUN, params { addProperty("path", path) }, path)

    /* Whole files, chunked when large (protocol.md 6.1). */

    /**
     * Reads a whole file. When the device declares `fs.chunked` and the file is larger than one piece (1 MiB), it is
     * read piece by piece with [progress] and [cancel]; otherwise in one request.
     */
    fun readFile(path: String, progress: TransferProgress? = null, cancel: CancellationFlag? = null): CompletableFuture<ByteArray> {
        if (!channel.hasFeature(Features.FS_CHUNKED)) return read(path).thenApply { it.content.also { bytes -> progress?.onProgress(bytes.size.toLong(), bytes.size.toLong()) } }
        return stat(path).thenCompose { stat ->
            if (stat.size <= CHUNK_SIZE) {
                read(path).thenApply { it.content.also { bytes -> progress?.onProgress(bytes.size.toLong(), bytes.size.toLong()) } }
            } else {
                readPieces(path, stat.size, 0, ByteArrayOutputStream(stat.size.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()), progress, cancel)
            }
        }
    }

    private fun readPieces(path: String, total: Long, offset: Long, sink: ByteArrayOutputStream, progress: TransferProgress?, cancel: CancellationFlag?): CompletableFuture<ByteArray> {
        if (cancel?.isCancelled == true) return CompletableFuture.failedFuture(TransferCancelledException(path, upload = false, deviceFileMayBeIncomplete = false))
        return read(path, offset, CHUNK_SIZE.toLong()).thenCompose { piece ->
            sink.write(piece.content)
            val done = offset + piece.length
            progress?.onProgress(done, maxOf(total, done))
            if (piece.length == 0 || piece.eof) CompletableFuture.completedFuture(sink.toByteArray())
            else readPieces(path, total, done, sink, progress, cancel)
        }
    }

    /**
     * Writes a whole file. When the device declares `fs.chunked` and the content is larger than one piece, the first
     * piece replaces (or creates) the file and the others are appended; after a cancel the device file may be
     * incomplete ([TransferCancelledException.deviceFileMayBeIncomplete]).
     */
    fun writeFile(
        path: String,
        content: ByteArray,
        create: Boolean = true,
        overwrite: Boolean = true,
        progress: TransferProgress? = null,
        cancel: CancellationFlag? = null,
    ): CompletableFuture<WriteResult> {
        if (content.size <= CHUNK_SIZE || !channel.hasFeature(Features.FS_CHUNKED)) {
            if (cancel?.isCancelled == true) return CompletableFuture.failedFuture(TransferCancelledException(path, upload = true, deviceFileMayBeIncomplete = false))
            return write(path, content, create, overwrite).thenApply { result ->
                progress?.onProgress(content.size.toLong(), content.size.toLong())
                result
            }
        }
        return writePieces(path, content, 0, create, overwrite, progress, cancel)
    }

    private fun writePieces(
        path: String,
        content: ByteArray,
        offset: Int,
        create: Boolean,
        overwrite: Boolean,
        progress: TransferProgress?,
        cancel: CancellationFlag?,
    ): CompletableFuture<WriteResult> {
        if (cancel?.isCancelled == true) return CompletableFuture.failedFuture(TransferCancelledException(path, upload = true, deviceFileMayBeIncomplete = offset > 0))
        val end = minOf(content.size, offset + CHUNK_SIZE)
        val piece = content.copyOfRange(offset, end)
        return write(path, piece, create, overwrite, mkdirs = true, append = offset > 0).thenCompose { result ->
            progress?.onProgress(end.toLong(), content.size.toLong())
            if (end >= content.size) CompletableFuture.completedFuture(result.copy(written = content.size.toLong()))
            else writePieces(path, content, end, create, overwrite, progress, cancel)
        }
    }

    /* Helpers. */

    private fun <T> call(method: String, params: JsonObject = JsonObject(), timeout: Long? = null, parse: (JsonElement?) -> T): CompletableFuture<T> =
        channel.request(method, params, timeout).thenApply { result ->
            try {
                parse(result)
            } catch (e: DevProtocolException) {
                throw e
            } catch (e: RuntimeException) {
                throw DevProtocolException("Malformed answer to \"$method\": ${e.message}", e)
            }
        }

    private fun <T> unsupported(feature: String): CompletableFuture<T> = CompletableFuture.failedFuture(UnsupportedFeatureException(feature))

    private fun pathCall(method: String, params: JsonObject, fallback: String): CompletableFuture<String> =
        call(method, params) { result -> (result as? JsonObject)?.stringOrNull("path") ?: fallback }

    private fun writeResultOf(result: JsonElement?, path: String, written: Long): WriteResult {
        val obj = result as? JsonObject ?: JsonObject()
        return WriteResult(
            path = obj.stringOrNull("path") ?: path,
            size = obj.longOrNull("size") ?: written,
            written = obj.longOrNull("written") ?: written,
            mtime = obj.longOrNull("mtime") ?: 0,
        )
    }

    private fun decodeContent(content: String, encoding: String?): ByteArray =
        if (encoding.equals("base64", ignoreCase = true)) Base64.getMimeDecoder().decode(content) else content.toByteArray(Charsets.UTF_8)

    private fun JsonElement?.asObject(): JsonObject = this as? JsonObject ?: JsonObject()

    private fun JsonObject.strings(name: String): List<String> = (this[name] as? JsonArray).orEmpty().mapNotNull { (it as? com.google.gson.JsonPrimitive)?.asString }

    private fun JsonArray?.orEmpty(): List<JsonElement> = this?.toList() ?: emptyList()

    private inline fun params(block: JsonObject.() -> Unit): JsonObject = JsonObject().apply(block)

    companion object {
        val CHUNK_SIZE: Int = ProtocolDefaults.FS_CHUNK_SIZE
    }
}

/** POSIX path helpers for device paths. */
object RemotePaths {
    fun join(vararg parts: String): String {
        val joined = parts.filter { it.isNotEmpty() }.joinToString("/").replace(Regex("/{2,}"), "/")
        return if (joined.length > 1) joined.removeSuffix("/") else joined
    }

    fun basename(path: String): String {
        val trimmed = path.trimEnd('/')
        return trimmed.substringAfterLast('/')
    }

    fun dirname(path: String): String {
        val trimmed = path.trimEnd('/')
        val index = trimmed.lastIndexOf('/')
        return if (index <= 0) "/" else trimmed.substring(0, index)
    }

    /** [path] relative to [base], or `null` when it is not inside it. */
    fun relativize(base: String, path: String): String? {
        val root = base.trimEnd('/')
        if (path == root) return ""
        return if (path.startsWith("$root/")) path.substring(root.length + 1) else null
    }
}
