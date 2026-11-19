package io.github.supermonster003.autojs6.jetbrains.project

import com.google.gson.GsonBuilder
import java.nio.charset.StandardCharsets
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.Locale

/**
 * The template of a new AutoJs6 project (P4.2, T23): the files of `assets/template` of the VSCode extension, copied
 * into the resources `/projectTemplate/` (source in ROADMAP T134). Files that already exist are never overwritten.
 */
object ProjectTemplate {

    private const val ROOT = "/projectTemplate/"

    /** The files of the template, relative to the project folder. */
    val FILES: List<String> = listOf(
        ".internal/create-dts-link.mjs",
        "main.js",
        "modules/autojs-utils.js",
        "package.json",
        "project.json",
        "tsconfig.json",
    )

    const val NAME_PLACEHOLDER: String = "%PROJECT_NAME_PLACEHOLDER%"

    const val PACKAGE_SUFFIX_PLACEHOLDER: String = "%PACKAGE_SUFFIX_PLACEHOLDER%"

    /** What [create] did: the template files it wrote and the ones that were there already. */
    class Result(val dir: Path, val created: List<String>, val kept: List<String>)

    private val json = GsonBuilder().disableHtmlEscaping().create()

    /**
     * The last part of the package name for a project called [name], as the extension does it (`packageNameSuffix`)
     * except for Chinese names: no pinyin, the characters outside ASCII are dropped like other symbols (Q82 = A).
     */
    fun packageSuffix(name: String): String {
        val suffix = name.replace(NOT_WORD, "_").trim('_')
        val safe = when {
            suffix.isEmpty() -> "app"
            suffix[0].isDigit() -> "app_$suffix"
            else -> suffix
        }
        return safe.lowercase(Locale.ROOT)
    }

    private val NOT_WORD = Regex("""[^A-Za-z0-9_]+""")

    /** Text of the template file [relative] for a project called [name]. */
    fun content(relative: String, name: String): String {
        val stream = ProjectTemplate::class.java.getResourceAsStream(ROOT + relative) ?: error("No template file $relative")
        val text = stream.use { String(it.readAllBytes(), StandardCharsets.UTF_8) }
        // The name goes into a JSON string: quotes and backslashes are possible in folder names on Linux and macOS.
        val quoted = json.toJson(name)
        return text
            .replace(NAME_PLACEHOLDER, quoted.substring(1, quoted.length - 1))
            .replace(PACKAGE_SUFFIX_PLACEHOLDER, packageSuffix(name))
    }

    /** True when [dir] does not exist yet or has nothing in it. */
    fun isEmpty(dir: Path): Boolean {
        if (!Files.exists(dir)) return true
        if (!Files.isDirectory(dir)) return false
        return Files.list(dir).use { !it.findAny().isPresent }
    }

    /**
     * Copies the template into [dir] (created when missing) for a project called [name], the folder name by default
     * like the extension. Existing files stay as they are.
     */
    fun create(dir: Path, name: String = dir.fileName?.toString().orEmpty()): Result {
        Files.createDirectories(dir)
        val created = ArrayList<String>()
        val kept = ArrayList<String>()
        for (relative in FILES) {
            val target = dir.resolve(relative)
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                kept += relative
                continue
            }
            Files.createDirectories(target.parent)
            try {
                Files.write(target, content(relative, name).toByteArray(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW)
                created += relative
            } catch (_: FileAlreadyExistsException) {
                kept += relative
            }
        }
        return Result(dir, created, kept)
    }
}
