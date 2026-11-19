package io.github.supermonster003.autojs6.jetbrains.project

import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import io.github.supermonster003.autojs6.devprotocol.sync.ProjectConfig
import io.github.supermonster003.autojs6.devprotocol.sync.ProjectIgnore
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.run.ScriptSources
import java.io.IOException
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/**
 * An AutoJs6 project (P4.1, T130): a local directory with an AutoJs6 `project.json`, as of the moment it was resolved
 * (resolve again after `project.json` changed).
 */
class AutoJs6Project(val dir: VirtualFile, val config: ProjectConfig) {

    /** `name` of `project.json`, otherwise the directory name: what the user sees. */
    val name: String get() = config.name.ifBlank { dir.name }

    /**
     * The directory name: `name` of `bytes_command`, so `save_project` stores the project in `<workingDir>/<folderName>`
     * on the device (like the VSCode extension, which sends the folder name too).
     */
    val folderName: String get() = dir.name

    /** `id` of `run_project` and `stop` (T101): the directory with system separators, lower-case drive letter. */
    val id: String get() = ScriptSources.scriptId(dir)

    /** The directory on disk; projects are always local. */
    val path: Path get() = dir.toNioPath()

    val configFile: VirtualFile? get() = dir.findChild(AutoJs6Projects.CONFIG)

    /** The `ignore` rule (same matching as the VSCode extension); real paths are resolved once. */
    val filter: ProjectIgnore by lazy { ProjectIgnore(path, config.ignore) }

    /** `main` of `project.json`, when it exists. */
    fun mainFile(): VirtualFile? = dir.findFileByRelativePath(config.main)

    /** POSIX path of [file] relative to the project directory; `""` for the directory, `null` outside. */
    fun relativePath(file: VirtualFile): String? = if (file == dir) "" else VfsUtilCore.getRelativePath(file, dir, '/')

    /** [file] lies in the project and no `ignore` entry covers it (ignored files take no part in syncing). */
    fun includes(file: VirtualFile): Boolean {
        val relative = relativePath(file) ?: return false
        if (relative.isEmpty()) return true
        return filter.accept(relative, file.toNioPath(), file.isDirectory)
    }

    override fun equals(other: Any?): Boolean = other is AutoJs6Project && other.dir == dir && other.config == config

    override fun hashCode(): Int = dir.hashCode()

    override fun toString(): String = "AutoJs6Project(${dir.path})"
}

/** No AutoJs6 project could be resolved; [message] is meant for the user. */
class InvalidProjectException(message: String, val kind: Kind, cause: Throwable? = null) : Exception(message, cause) {

    enum class Kind {
        /** The path does not exist. */
        MISSING,

        /** No `project.json` in the folder or any folder above it. */
        NO_CONFIG,

        /** The nearest `project.json` cannot be read or is not a JSON object. */
        INVALID_CONFIG,

        /** Only `project.json` files of other tools (Nx and the like) were found. */
        NOT_AUTOJS6,
    }
}

/**
 * The project model (P4.1, T130): which AutoJs6 project a file belongs to, and `project.json` parsed.
 *
 * A `project.json` counts when it is a JSON object with at least one top-level key of AutoJs6 ([KEYS]), so the files of
 * other tools (Nx) are skipped (Q66). The nearest one wins: going up from a file, a well-formed `project.json` of
 * another tool is passed over, while a broken one stops the search, so that a typo in a nested project never runs the
 * project around it. Parsed files are cached by URL and modification stamp.
 */
object AutoJs6Projects {

    const val CONFIG: String = ProjectConfig.FILE_NAME

    /** Keys of an AutoJs6 `project.json`; other tools' `project.json` files (Nx) have none of them at the top level. */
    val KEYS: Set<String> = linkedSetOf("main", "packageName", "versionName", "versionCode", "launchConfig", "useFeatures", "encryptLevel")

    private sealed class Parsed(val stamp: Long)

    private class Valid(stamp: Long, val config: ProjectConfig) : Parsed(stamp)

    private class Broken(stamp: Long, val reason: String) : Parsed(stamp)

    private class Foreign(stamp: Long) : Parsed(stamp)

    private val cache = ConcurrentHashMap<String, Parsed>()

    private const val MAX_CACHED = 256

    /** `true` for a `project.json` of an AutoJs6 project. */
    fun isProjectConfig(file: VirtualFile?): Boolean = file != null && file.name == CONFIG && parsed(file) is Valid

    /** `project.json` of [dir] when [dir] is an AutoJs6 project. */
    fun configOf(dir: VirtualFile): VirtualFile? = dir.findChild(CONFIG)?.takeIf { isProjectConfig(it) }

    /** The project [file] (a file or a directory) belongs to, or `null`; ignored files still belong to it. */
    fun of(file: VirtualFile?): AutoJs6Project? = try {
        if (file == null || !file.isValid) null else resolve(file)
    } catch (e: InvalidProjectException) {
        null
    }

    /** The directory of the project [file] belongs to, or `null`. */
    fun projectDirOf(file: VirtualFile?): VirtualFile? = of(file)?.dir

    /**
     * Saves the unsaved editors of [target]'s files (EDT), so that run, save and pull work on what the user sees.
     * Other unsaved editors stay as they are.
     */
    fun saveDocuments(target: AutoJs6Project) {
        val manager = FileDocumentManager.getInstance()
        for (document in manager.unsavedDocuments) {
            val file = manager.getFile(document) ?: continue
            if (target.relativePath(file) != null) manager.saveDocument(document)
        }
    }

    /** `name` of the project's `project.json`, or the directory name. */
    fun projectName(dir: VirtualFile): String = (configOf(dir)?.let { parsed(it) } as? Valid)?.config?.name?.takeIf { it.isNotBlank() } ?: dir.name

    /**
     * The project [file] belongs to: [file] may be the project directory, its `project.json`, or anything inside.
     * Throws [InvalidProjectException] with a message for the user when there is none.
     */
    fun resolve(file: VirtualFile): AutoJs6Project {
        if (!file.isValid) throw missing(file.presentableUrl)
        var dir: VirtualFile? = if (file.isDirectory) file else file.parent
        var foreign: VirtualFile? = null
        while (dir != null) {
            val config = dir.findChild(CONFIG)?.takeIf { !it.isDirectory }
            when (val parsed = config?.let { parsed(it) }) {
                is Valid -> return AutoJs6Project(dir, parsed.config)
                is Broken -> throw InvalidProjectException(
                    AutoJs6Bundle.message("project.error.invalid.config", config.presentableUrl, parsed.reason),
                    InvalidProjectException.Kind.INVALID_CONFIG,
                )
                is Foreign -> if (foreign == null) foreign = config
                null -> Unit
            }
            dir = dir.parent
        }
        foreign?.let {
            throw InvalidProjectException(
                AutoJs6Bundle.message("project.error.not.autojs6", it.presentableUrl, KEYS.joinToString(", ")),
                InvalidProjectException.Kind.NOT_AUTOJS6,
            )
        }
        throw InvalidProjectException(AutoJs6Bundle.message("project.error.no.config", file.presentableUrl), InvalidProjectException.Kind.NO_CONFIG)
    }

    /** [resolve] for a local path (the path arguments of P6); refreshes the VFS for it first. */
    fun resolve(path: Path): AutoJs6Project {
        val file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path.toAbsolutePath().normalize())
            ?: throw missing(FileUtil.toSystemDependentName(path.toString()))
        return resolve(file)
    }

    private fun missing(path: String) =
        InvalidProjectException(AutoJs6Bundle.message("project.error.missing", path), InvalidProjectException.Kind.MISSING)

    private fun parsed(file: VirtualFile): Parsed? {
        if (!file.isValid || file.isDirectory) return null
        val stamp = file.modificationStamp
        cache[file.url]?.takeIf { it.stamp == stamp }?.let { return it }
        val parsed = parse(stamp) { VfsUtilCore.loadText(file) }
        if (cache.size > MAX_CACHED) cache.clear()
        cache[file.url] = parsed
        return parsed
    }

    private fun parse(stamp: Long, text: () -> String): Parsed {
        val content = try {
            text()
        } catch (e: IOException) {
            return Broken(stamp, e.message ?: e.javaClass.simpleName)
        }
        val json = try {
            JsonParser.parseString(content)
        } catch (e: JsonParseException) {
            return Broken(stamp, reason(e))
        }
        if (json !is JsonObject) return Broken(stamp, AutoJs6Bundle.message("project.error.not.object"))
        if (json.keySet().none { it in KEYS }) return Foreign(stamp)
        return try {
            Valid(stamp, ProjectConfig.parse(content))
        } catch (e: IOException) {
            Broken(stamp, e.message ?: e.javaClass.simpleName)
        }
    }

    /** Gson's message without the exception class and the troubleshooting link of newer versions. */
    private fun reason(e: Exception): String {
        val message = (e.cause?.message ?: e.message ?: e.javaClass.simpleName).lineSequence().first().trim()
        return message.substringAfter("MalformedJsonException: ").removeSuffix(".")
    }
}
