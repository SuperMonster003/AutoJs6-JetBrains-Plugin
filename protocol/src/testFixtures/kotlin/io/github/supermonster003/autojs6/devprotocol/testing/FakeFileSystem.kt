package io.github.supermonster003.autojs6.devprotocol.testing

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import java.security.MessageDigest
import java.util.Base64
import java.util.TreeMap

/**
 * In-memory stand-in for the `fs.*` and `script.run` handlers of AutoJs6 6.8.0+ (`DevPluginRequestHandler`): the
 * same error phrases, the storage-root restriction, chunked reads (`offset` / `length`, `eof`), `append` writes,
 * `md5` in `fs.list { hash: true }` up to 16 MB and the 32 MB read limit. Thread-safe.
 */
class FakeFileSystem(
    val storageRoot: String = "/storage/emulated/0",
    val workingDir: String = "$storageRoot/Scripts",
) {
    private sealed class Node {
        abstract var mtime: Long

        class Dir(override var mtime: Long) : Node()
        class File(var content: ByteArray, override var mtime: Long) : Node()
    }

    /** Raised by a handler; the message becomes the response's `error`. */
    class FsError(message: String) : Exception(message)

    private val nodes = TreeMap<String, Node>()
    private var clock = 1_700_000_000_000L

    /** Paths passed to `script.run`, in order. */
    val scriptRuns: MutableList<String> = java.util.Collections.synchronizedList(ArrayList())

    init {
        mkdirs(storageRoot)
        mkdirs(workingDir)
    }

    /* Test setup and inspection. */

    @Synchronized
    fun writeFile(path: String, content: ByteArray, mtime: Long? = null) {
        val normalized = normalize(path)
        mkdirs(parentOf(normalized))
        nodes[normalized] = Node.File(content.copyOf(), mtime ?: tick())
    }

    fun writeText(path: String, text: String) = writeFile(path, text.toByteArray(Charsets.UTF_8))

    @Synchronized
    fun mkdirs(path: String) {
        var current = ""
        for (part in normalize(path).split('/').filter { it.isNotEmpty() }) {
            current += "/$part"
            if (nodes[current] == null) nodes[current] = Node.Dir(tick())
        }
    }

    @Synchronized
    fun read(path: String): ByteArray? = (nodes[normalize(path)] as? Node.File)?.content?.copyOf()

    @Synchronized
    fun readText(path: String): String? = read(path)?.toString(Charsets.UTF_8)

    @Synchronized
    fun exists(path: String): Boolean = nodes.containsKey(normalize(path))

    @Synchronized
    fun isDirectory(path: String): Boolean = nodes[normalize(path)] is Node.Dir

    /** Every path below [prefix] (files and directories), sorted. */
    @Synchronized
    fun paths(prefix: String = storageRoot): List<String> {
        val root = normalize(prefix)
        return nodes.keys.filter { it == root || it.startsWith("$root/") }
    }

    /* Request handling. */

    /** Runs one request; throws [FsError] with the device's error phrase on failure. */
    @Synchronized
    fun handle(method: String, params: JsonObject, sysInfo: () -> JsonObject): JsonElement = when (method) {
        "sys.info" -> sysInfo()
        "fs.roots" -> JsonObject().apply {
            addProperty("workingDir", workingDir)
            addProperty("externalStorage", storageRoot)
            add("roots", JsonArray().apply {
                add(JsonObject().apply { addProperty("name", "Working directory"); addProperty("path", workingDir) })
                add(JsonObject().apply { addProperty("name", "External storage"); addProperty("path", storageRoot) })
            })
        }
        "fs.list" -> list(requirePath(params, "path"), params.bool("hash", false))
        "fs.stat" -> stat(requirePath(params, "path"))
        "fs.read" -> read(requirePath(params, "path"), params.string("encoding") ?: "utf8", params.long("offset"), params.long("length"))
        "fs.write" -> write(
            requirePath(params, "path"),
            params.string("content") ?: "",
            params.string("encoding") ?: "utf8",
            create = params.bool("create", true),
            overwrite = params.bool("overwrite", true),
            mkdirs = params.bool("mkdirs", true),
            append = params.bool("append", false),
        )
        "fs.mkdir" -> mkdir(requirePath(params, "path"))
        "fs.delete" -> delete(requirePath(params, "path"), params.bool("recursive", false))
        "fs.rename" -> rename(requirePath(params, "path"), requirePath(params, "newPath"), params.bool("overwrite", false))
        "script.run" -> runScript(requirePath(params, "path"))
        else -> throw FsError("Unknown method: $method")
    }

    private fun list(path: String, hash: Boolean): JsonElement {
        val node = nodes[path] ?: throw FsError("Not found: $path")
        if (node !is Node.Dir) throw FsError("Not a directory: $path")
        val children = childrenOf(path).sortedWith(compareBy({ nodes[it] !is Node.Dir }, { nameOf(it).lowercase() }))
        return JsonObject().apply {
            addProperty("path", path)
            add("entries", JsonArray().apply { children.forEach { add(entryOf(it, hash)) } })
        }
    }

    private fun stat(path: String): JsonElement = JsonObject().apply {
        val node = nodes[path]
        addProperty("path", path)
        addProperty("exists", node != null)
        if (node != null) {
            addProperty("type", if (node is Node.Dir) "directory" else "file")
            addProperty("size", (node as? Node.File)?.content?.size ?: 0)
            addProperty("mtime", node.mtime)
        }
    }

    private fun read(path: String, encoding: String, offset: Long?, length: Long?): JsonElement {
        val node = nodes[path] ?: throw FsError("Not found: $path")
        if (node !is Node.File) throw FsError("Is a directory: $path")
        val total = node.content.size.toLong()
        val start = (offset ?: 0L).coerceIn(0L, total)
        val count = (length ?: (total - start)).coerceIn(0L, total - start)
        if (count > MAX_READ_SIZE) throw FsError("File too large ($count bytes, max $MAX_READ_SIZE); read it in pieces with offset/length")
        val bytes = node.content.copyOfRange(start.toInt(), (start + count).toInt())
        return JsonObject().apply {
            addProperty("path", path)
            addProperty("size", total)
            addProperty("offset", start)
            addProperty("length", bytes.size)
            addProperty("eof", start + bytes.size >= total)
            if (encoding.equals("base64", ignoreCase = true)) {
                addProperty("encoding", "base64")
                addProperty("content", Base64.getEncoder().encodeToString(bytes))
            } else {
                addProperty("encoding", "utf8")
                addProperty("content", bytes.toString(Charsets.UTF_8))
            }
        }
    }

    private fun write(path: String, content: String, encoding: String, create: Boolean, overwrite: Boolean, mkdirs: Boolean, append: Boolean): JsonElement {
        val existing = nodes[path]
        if (existing is Node.Dir) throw FsError("Is a directory: $path")
        if (append) {
            if (existing == null) throw FsError("Not found (cannot append): $path")
        } else {
            if (existing != null && !overwrite) throw FsError("Already exists: $path")
            if (existing == null && !create) throw FsError("Not found: $path")
        }
        val parent = parentOf(path)
        when (nodes[parent]) {
            null -> if (!mkdirs) throw FsError("Not found: $parent") else mkdirs(parent)
            is Node.File -> throw FsError("Cannot create directory: $parent")
            else -> Unit
        }
        val bytes = if (encoding.equals("base64", ignoreCase = true)) Base64.getMimeDecoder().decode(content) else content.toByteArray(Charsets.UTF_8)
        val file = existing as? Node.File
        val newContent = if (append && file != null) file.content + bytes else bytes
        val node = Node.File(newContent, tick())
        nodes[path] = node
        return JsonObject().apply {
            addProperty("path", path)
            addProperty("size", newContent.size)
            addProperty("written", bytes.size)
            addProperty("mtime", node.mtime)
        }
    }

    private fun mkdir(path: String): JsonElement {
        val node = nodes[path]
        if (node is Node.File) throw FsError("Already exists: $path")
        if (node == null) mkdirs(path)
        return pathResult(path)
    }

    private fun delete(path: String, recursive: Boolean): JsonElement {
        val node = nodes[path] ?: throw FsError("Not found: $path")
        if (path == storageRoot) throw FsError("Access denied: $path")
        if (node is Node.Dir) {
            if (!recursive && childrenOf(path).isNotEmpty()) throw FsError("Directory not empty: $path")
            nodes.keys.filter { it.startsWith("$path/") }.forEach { nodes.remove(it) }
        }
        nodes.remove(path)
        return pathResult(path)
    }

    private fun rename(path: String, newPath: String, overwrite: Boolean): JsonElement {
        if (nodes[path] == null) throw FsError("Not found: $path")
        if (nodes[newPath] != null) {
            if (!overwrite) throw FsError("Already exists: $newPath")
            nodes.keys.filter { it == newPath || it.startsWith("$newPath/") }.forEach { nodes.remove(it) }
        }
        mkdirs(parentOf(newPath))
        val moved = nodes.keys.filter { it == path || it.startsWith("$path/") }
        moved.forEach { old -> nodes.remove(old)?.let { nodes[newPath + old.substring(path.length)] = it } }
        return pathResult(newPath)
    }

    private fun runScript(path: String): JsonElement {
        val node = nodes[path] ?: throw FsError("Not found: $path")
        if (node is Node.Dir) throw FsError("Is a directory: $path")
        scriptRuns.add(path)
        return pathResult(path)
    }

    private fun entryOf(path: String, hash: Boolean): JsonObject = JsonObject().apply {
        val node = nodes.getValue(path)
        addProperty("name", nameOf(path))
        addProperty("path", path)
        addProperty("type", if (node is Node.Dir) "directory" else "file")
        addProperty("size", (node as? Node.File)?.content?.size ?: 0)
        addProperty("mtime", node.mtime)
        if (hash && node is Node.File && node.content.size <= MAX_HASH_SIZE) addProperty("md5", md5(node.content))
    }

    private fun childrenOf(path: String): List<String> {
        val prefix = if (path == "/") "/" else "$path/"
        return nodes.keys.filter { it.startsWith(prefix) && it.length > prefix.length && !it.substring(prefix.length).contains('/') }
    }

    private fun pathResult(path: String) = JsonObject().apply { addProperty("path", path) }

    private fun requirePath(params: JsonObject, key: String): String {
        val raw = params.string(key)?.trim()?.takeIf { it.isNotEmpty() } ?: throw FsError("Missing parameter: $key")
        val absolute = if (raw.startsWith("/")) raw else "$storageRoot/$raw"
        val normalized = normalize(absolute)
        if (normalized != storageRoot && !normalized.startsWith("$storageRoot/")) throw FsError("Access denied: $raw")
        return normalized
    }

    /** Resolves `.`, `..` and repeated slashes; `/sdcard` is the storage root like on the device. */
    fun normalize(path: String): String {
        val parts = ArrayList<String>()
        for (part in path.replace('\\', '/').split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                else -> parts.add(part)
            }
        }
        val joined = "/" + parts.joinToString("/")
        return when {
            joined == "/sdcard" -> storageRoot
            joined.startsWith("/sdcard/") -> storageRoot + joined.removePrefix("/sdcard")
            else -> joined
        }
    }

    private fun parentOf(path: String): String = path.substringBeforeLast('/', "").ifEmpty { "/" }

    private fun nameOf(path: String): String = path.substringAfterLast('/')

    private fun tick(): Long = ++clock

    private fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.asString

    private fun JsonObject.long(key: String): Long? = (get(key) as? JsonPrimitive)?.let { runCatching { it.asLong }.getOrNull() }

    private fun JsonObject.bool(key: String, default: Boolean): Boolean = (get(key) as? JsonPrimitive)?.let { runCatching { it.asBoolean }.getOrNull() } ?: default

    companion object {
        const val MAX_READ_SIZE: Long = 32L * 1024 * 1024
        const val MAX_HASH_SIZE: Long = 16L * 1024 * 1024

        fun md5(bytes: ByteArray): String = MessageDigest.getInstance("MD5").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
