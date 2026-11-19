package io.github.supermonster003.autojs6.jetbrains.run

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileTypes.UnknownFileType
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.util.Computable
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import io.github.supermonster003.autojs6.devprotocol.command.ScriptPayload
import io.github.supermonster003.autojs6.jetbrains.settings.AutoJs6Settings
import java.util.concurrent.ConcurrentHashMap

/** What the run and save actions send for a file (P3.1, T10, T100, T101). */
object ScriptSources {

    /** Extensions of AutoJs6 engines (the host picks the engine by file name: js, ts, lua, node.js, bun.js, quickjs.js, py). */
    val ENGINE_EXTENSIONS: Set<String> = setOf("js", "mjs", "cjs", "jsx", "ts", "mts", "cts", "tsx", "auto", "lua", "py")

    /**
     * Files the run and save actions accept (T100): any file that is not a directory and not binary, without an extension
     * filter. A file of a type the IDE does not know counts when its extension is one of [ENGINE_EXTENSIONS].
     */
    fun isScript(file: VirtualFile?): Boolean {
        if (file == null || !file.isValid || file.isDirectory) return false
        val type = file.fileType
        return if (type is UnknownFileType) file.extension?.lowercase() in ENGINE_EXTENSIONS else !type.isBinary
    }

    /** Files that run configurations are generated from (Q66): [ENGINE_EXTENSIONS] only, `project.json` excluded. */
    fun isRunnableScript(file: VirtualFile?): Boolean =
        file != null && file.isValid && !file.isDirectory && file.extension?.lowercase() in ENGINE_EXTENSIONS

    /**
     * `id` of `run` / `stop` (T10, T101): the absolute path with system separators and, on Windows, a lower-case drive
     * letter like `document.fileName` of the VSCode extension, so that both editors can stop each other's runs.
     */
    fun scriptId(file: VirtualFile): String = scriptId(file.path)

    fun scriptId(path: String): String {
        val local = FileUtil.toSystemDependentName(path)
        return if (SystemInfo.isWindows && local.length >= 2 && local[1] == ':') local[0].lowercaseChar() + local.substring(1) else local
    }

    /** The text to send: the editor's, unsaved changes included, or the file's. */
    fun text(file: VirtualFile): String = ApplicationManager.getApplication().runReadAction(Computable {
        FileDocumentManager.getInstance().getCachedDocument(file)?.text ?: VfsUtilCore.loadText(file)
    })

    /**
     * POSIX path of [file] relative to its content root (or the project directory) while the setting "Keep the relative
     * path when saving" is on (VSCode `autojs6.save.keepRelativePath`); `null` when it is off or the file is outside.
     */
    fun relativePath(project: Project, file: VirtualFile): String? {
        if (AutoJs6Settings.instanceOrNull()?.state?.keepRelativePath == false) return null
        val root = ApplicationManager.getApplication().runReadAction(Computable<VirtualFile?> {
            if (project.isDisposed) null else ProjectFileIndex.getInstance(project).getContentRootForFile(file)
        }) ?: project.guessProjectDir() ?: return null
        return VfsUtilCore.getRelativePath(file, root, '/')?.takeIf { it.isNotEmpty() }
    }

    /** `run`, `rerun` and `save` carry the same payload; `path` is sent with all three, like the VSCode extension. */
    fun payload(project: Project, file: VirtualFile): ScriptPayload = ScriptPayload(scriptId(file), file.name, text(file), relativePath(project, file))

    /** A local file or directory by the path a run configuration stores. */
    fun find(path: String?): VirtualFile? =
        path?.trim()?.takeIf { it.isNotEmpty() }?.let { LocalFileSystem.getInstance().findFileByPath(FileUtil.toSystemIndependentName(it)) }
}

/**
 * AutoJs6 projects as far as running needs them (P3.2): a directory with a `project.json` that looks like AutoJs6's.
 * The project model of P4.1 (name, main, ignore rules) is separate.
 */
object AutoJs6ProjectDetector {

    const val CONFIG: String = "project.json"

    /** Keys of an AutoJs6 `project.json`; other tools' `project.json` files (Nx) have none of them at the top level. */
    private val KEYS = setOf("main", "packageName", "versionName", "versionCode", "launchConfig", "useFeatures", "encryptLevel")

    private class Parsed(val stamp: Long, val name: String?, val valid: Boolean)

    private val cache = ConcurrentHashMap<String, Parsed>()

    /** `true` for a `project.json` of an AutoJs6 project. */
    fun isProjectConfig(file: VirtualFile?): Boolean = file != null && file.name == CONFIG && parsed(file)?.valid == true

    /** The directory of the AutoJs6 project [file] (a file or a directory) belongs to, or `null`. */
    fun projectDirOf(file: VirtualFile?): VirtualFile? {
        var dir = if (file == null || file.isDirectory) file else file.parent
        while (dir != null) {
            if (configOf(dir) != null) return dir
            dir = dir.parent
        }
        return null
    }

    /** `project.json` of [dir] when it is an AutoJs6 project. */
    fun configOf(dir: VirtualFile): VirtualFile? = dir.findChild(CONFIG)?.takeIf { isProjectConfig(it) }

    /** `name` of the project's `project.json`, or the directory name. */
    fun projectName(dir: VirtualFile): String = configOf(dir)?.let { parsed(it)?.name }?.takeIf { it.isNotBlank() } ?: dir.name

    private fun parsed(file: VirtualFile): Parsed? {
        if (!file.isValid || file.isDirectory) return null
        val stamp = file.modificationStamp
        cache[file.url]?.takeIf { it.stamp == stamp }?.let { return it }
        val parsed = try {
            val json = JsonParser.parseString(VfsUtilCore.loadText(file)) as? JsonObject
            Parsed(stamp, json?.get("name")?.takeIf { it.isJsonPrimitive }?.asString, json != null && json.keySet().any { it in KEYS })
        } catch (_: Exception) {
            Parsed(stamp, null, false)
        }
        if (cache.size > MAX_CACHED) cache.clear()
        cache[file.url] = parsed
        return parsed
    }

    private const val MAX_CACHED = 256
}
