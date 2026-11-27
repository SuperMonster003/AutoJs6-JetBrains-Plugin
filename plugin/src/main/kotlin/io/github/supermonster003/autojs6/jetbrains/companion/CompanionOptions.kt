package io.github.supermonster003.autojs6.jetbrains.companion

import java.nio.charset.StandardCharsets

/**
 * The choices of the deploy and make dialogs and the arguments of the command line they stand for (host
 * `docs/companion/ide-integration.md` 3.3, the first and the second table). Pure, so that the unit tests check every row.
 */
enum class PluginSource { PACK, LATEST, OFFLINE }

enum class FileChoice { PACK, SKIP, OVERWRITE }

data class DeployChoices(
    val pack: String,
    val serials: List<String>,
    val dryRun: Boolean = false,
    val plugins: Boolean = true,
    val settings: Boolean = true,
    val permissions: Boolean = true,
    val files: Boolean = true,
    val pluginSource: PluginSource = PluginSource.PACK,
    /** `null`: the categories the import wizard ticks. */
    val categories: List<String>? = null,
    /** `null`: the plugin settings the import wizard ticks; empty: none (Q38 B of the host). */
    val pluginSettings: List<String>? = null,
    val filePolicy: FileChoice = FileChoice.PACK,
    /** `null`: the package in the pack, or the AutoJs6 on the device. */
    val hostApk: String? = null,
)

/** Permissions of a new pack: none, ids of the permission wizard, or a pack or JSON file to take them from. */
sealed class PermissionChoice {
    object None : PermissionChoice()
    data class Ids(val ids: List<String>) : PermissionChoice()
    data class FromFile(val path: String) : PermissionChoice()
}

data class BuildChoices(
    /** Specs `name`, `name@versionCode` (the command line resolves short names of the official index). */
    val plugins: List<String>,
    val manifestOnly: Boolean = false,
    val abis: List<String> = listOf(CompanionOptions.DEFAULT_ABI),
    /** A settings archive exported on a device, or a pack to take it from. */
    val settings: String? = null,
    val permissions: PermissionChoice = PermissionChoice.None,
    val filesDir: String? = null,
    /** What the pack suggests for files that exist with other content: `skip` or `overwrite`. */
    val filePolicy: FileChoice = FileChoice.SKIP,
    val hostApk: String? = null,
    val name: String = "",
)

/** Why the make choices cannot make a pack: the bundle key of the message. */
enum class BuildProblem(val messageKey: String) {
    EMPTY("companion.make.problem.empty"),
    NO_ABI("companion.make.problem.no.abi"),
    NAME("companion.make.problem.name"),
    PLUGIN_SPEC("companion.make.problem.plugin"),
}

object CompanionOptions {
    const val DEFAULT_ABI: String = "arm64-v8a"

    /** ABIs of the official index (`supportedAbis`), the order of the VSCode extension. */
    val KNOWN_ABIS: List<String> = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")

    /** Permission ids of the permission wizard of AutoJs6, the order of the VSCode extension. */
    val PERMISSION_IDS: List<String> = listOf(
        "all_files_access", "post_notifications", "ignore_battery_optimizations", "display_over_other_apps", "usage_stats",
        "write_system_settings", "write_secure_settings", "project_media", "notification_access", "xiaomi_background_popup",
        "vivo_background_popup", "shizuku", "local_network", "accessibility_service",
    )

    /** At most this many bytes (UTF-8) of the pack name, on one line. */
    const val MAX_NAME_BYTES: Int = 256

    /** `name`, `name@versionCode` or `name@latest` (`parsePluginSpec` of the command line). */
    private val PLUGIN_SPEC = Regex("""^[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z][A-Za-z0-9_]*)*(?:@(?:\d{1,10}|latest))?$""")

    fun inspectArgs(pack: String, index: Boolean): List<String> =
        listOf("inspect", pack) + (if (index) listOf("--index") else emptyList()) + "--json"

    /** What deploy and build print on stdout: the report (`--json`), or the progress events of 1.2.0 (`--events`, P10.2). */
    val JSON_OUTPUT: List<String> = listOf("--json")

    /**
     * `deploy`: the options of a part left out are not passed (the command line refuses them together). [output] ends
     * the arguments: [JSON_OUTPUT], or the arguments of the progress events (command line 1.2.0, P10.2).
     */
    fun deployArgs(c: DeployChoices, adb: String?, output: List<String> = JSON_OUTPUT): List<String> {
        val args = mutableListOf("deploy", c.pack)
        c.serials.forEach { args += listOf("-s", it) }
        if (c.dryRun) args += "--dry-run"
        if (c.hostApk != null) args += listOf("--host-apk", c.hostApk)
        when {
            !c.plugins -> args += "--no-plugins"
            c.pluginSource == PluginSource.LATEST -> args += "--latest"
            c.pluginSource == PluginSource.OFFLINE -> args += "--offline"
            else -> Unit
        }
        if (!c.settings) {
            args += "--no-settings"
        } else {
            if (!c.categories.isNullOrEmpty()) args += listOf("--categories", c.categories.joinToString(","))
            when {
                c.pluginSettings == null -> Unit
                c.pluginSettings.isEmpty() -> args += "--no-plugin-settings"
                else -> args += listOf("--plugin-settings", c.pluginSettings.joinToString(","))
            }
        }
        if (!c.permissions) args += "--no-permissions"
        if (!c.files) {
            args += "--no-files"
        } else if (c.filePolicy != FileChoice.PACK) {
            args += listOf("--files", c.filePolicy.name.lowercase())
        }
        if (!adb.isNullOrBlank()) args += listOf("--adb", adb)
        args += output
        return args
    }

    /** Whether the deploy asks for the password of sealed settings (T46): never for a dry run. */
    fun needsPassword(c: DeployChoices, facts: CompanionPackFacts?): Boolean {
        val settings = facts?.settings ?: return false
        return !c.dryRun && c.settings && settings.sealed && settings.passwordSlot
    }

    fun checkBuild(c: BuildChoices): BuildProblem? {
        val noPermissions = c.permissions == PermissionChoice.None || (c.permissions is PermissionChoice.Ids && c.permissions.ids.isEmpty())
        if (c.plugins.isEmpty() && c.settings == null && c.filesDir == null && c.hostApk == null && noPermissions) return BuildProblem.EMPTY
        if (c.plugins.any { !PLUGIN_SPEC.matches(it) }) return BuildProblem.PLUGIN_SPEC
        if (!c.manifestOnly && c.abis.isEmpty()) return BuildProblem.NO_ABI
        if (!isValidName(c.name)) return BuildProblem.NAME
        return null
    }

    fun isValidName(name: String): Boolean =
        name.trim().toByteArray(StandardCharsets.UTF_8).size <= MAX_NAME_BYTES && '\n' !in name && '\r' !in name

    /** Plugin specs typed by hand (P9.5 without the plugin list): separated by commas, spaces or lines. */
    fun parsePluginSpecs(text: String): List<String> = text.split(',', ' ', '\t', '\n', '\r').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    fun isPluginSpec(spec: String): Boolean = PLUGIN_SPEC.matches(spec)

    /** The plugins of the list in the order "Make" shows them (P10.1): by title, like the VSCode extension. */
    fun catalogOrder(plugins: List<CatalogPlugin>): List<CatalogPlugin> =
        plugins.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title.ifEmpty { it.name } })

    /** Whether [plugin] is shown for the filter [text] (title, name, package name or description; blank shows all). */
    fun matchesFilter(plugin: CatalogPlugin, text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return true
        return listOf(plugin.title, plugin.name, plugin.packageName, plugin.description).any { it.contains(t, ignoreCase = true) }
    }

    /** "Make" with the list (P10.1): the `--plugin` values, the [checked] plugins by name in list order, then the [typed] ones. */
    fun pluginsOf(checked: List<CatalogPlugin>, typed: List<String>): List<String> = (checked.map { it.name } + typed).distinct()

    /**
     * The first of [typed] that names a plugin also [checked] in the list (by name, package name or a [retired] name),
     * or `null`: the command line refuses a plugin listed twice (exit code 2), so the dialog asks to keep one.
     */
    fun typedTwice(checked: List<CatalogPlugin>, typed: List<String>, retired: Map<String, String> = emptyMap()): String? {
        val names = checked.flatMap { listOf(it.name, it.packageName) }.toSet()
        return typed.firstOrNull { spec ->
            val base = spec.substringBefore('@')
            base in names || retired[base] in names
        }
    }

    /** `build`: [force] after the person agreed to replace an existing file; [format] as [deployArgs] takes its `output`. */
    fun buildArgs(c: BuildChoices, output: String, force: Boolean, format: List<String> = JSON_OUTPUT): List<String> {
        val args = mutableListOf("build", output)
        if (c.plugins.isNotEmpty()) args += listOf("--plugin", c.plugins.joinToString(","))
        if (c.manifestOnly) args += "--manifest-only" else args += listOf("--abi", c.abis.joinToString(","))
        if (c.settings != null) args += listOf("--settings", c.settings)
        when (val p = c.permissions) {
            is PermissionChoice.Ids -> if (p.ids.isNotEmpty()) args += listOf("--permissions", p.ids.joinToString(","))
            is PermissionChoice.FromFile -> args += listOf("--permissions", p.path)
            PermissionChoice.None -> Unit
        }
        if (c.filesDir != null) {
            args += listOf("--files-dir", c.filesDir)
            args += listOf("--files", if (c.filePolicy == FileChoice.OVERWRITE) "overwrite" else "skip")
        }
        if (c.hostApk != null) args += listOf("--host-apk", c.hostApk)
        if (c.name.isNotBlank()) args += listOf("--name", c.name.trim())
        if (force) args += "--force"
        args += format
        return args
    }
}
