package io.github.supermonster003.autojs6.jetbrains.companion

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * The JSON of `inspect --json`, `deploy --json` and `build --json` (command line 1.1.0), and of `plugins --json` and
 * the lines of `--events` (1.2.0, P10). Only the fields the plugin shows are read; a missing field takes its empty
 * value, so that later versions of the command line, which only add fields, still read. The messages and hints in the
 * reports are the English texts of the command line and are shown as they are.
 */
class CompanionReportException(message: String) : Exception(message)

data class CompanionCode(val code: String, val message: String)

data class InspectedPackage(val entry: String, val kind: String, val packageName: String, val signature: String?)

data class InspectedPlugin(val packageName: String, val versionCode: Long, val embedded: Boolean)

data class InspectedSettings(val categories: Int, val plugins: Int, val sealed: Boolean, val passwordSlot: Boolean, val sizeBytes: Long)

data class IndexNote(val packageName: String, val latestVersionCode: Long?, val latestVersionName: String?, val replacement: String?)

data class InspectReport(
    val pack: String,
    val bytes: Long,
    val entries: Int,
    val formatVersion: Int?,
    val plugins: List<InspectedPlugin>,
    val settings: InspectedSettings?,
    val permissions: Int,
    val files: Int,
    val warnings: List<CompanionCode>,
    val problems: List<CompanionCode>,
    val structurePassed: Boolean,
    val packages: List<InspectedPackage>,
    /** `null` without `--index`; [indexError] is set when the official index could not be read (exit status 20). */
    val indexNotes: List<IndexNote>?,
    val indexError: String?,
) {
    /** Embedded packages whose signature is not official (deploy refuses them). */
    val unofficial: List<InspectedPackage> get() = packages.filter { it.signature != null && it.signature != "official" }
}

data class StepError(val step: String, val message: String, val hint: String?)

data class Outcome(val name: String, val outcome: String, val message: String?, val hint: String?)

/**
 * What the device reported for the settings of the pack (`result.settings` of `deploy --json`, F15): the categories and
 * plugin settings imported, left out or locked, and whether the password was used (`none`, `used`, `unused`).
 */
data class SettingsResult(
    val state: String,
    val categories: List<String>,
    val plugins: List<String>,
    val leftOut: List<String>,
    val leftOutPlugins: List<String>,
    val locked: List<String>,
    val lockedPlugins: List<String>,
    val ignoredCategories: List<String>,
    val ignoredPlugins: List<String>,
    val password: String,
    val undoAvailable: Boolean,
)

/** One file of the pack on the device (`result.files`, F15). */
data class FileResult(val path: String, val outcome: String, val trashed: Boolean)

data class DeviceReport(
    val serial: String,
    val model: String,
    val sdk: Int,
    val release: String,
    /** `done`, `incomplete`, `failed`, `planned`, or `cancelled` (1.2.0, only after a cancel was asked for). */
    val status: String,
    val error: StepError?,
    val undone: List<String>,
    val durationMs: Long,
    val host: Outcome?,
    val plugins: List<Outcome>,
    val grants: List<Outcome>,
    val notes: List<String>,
    /** Null when the pack has no settings, in a dry run, or when the task did not get that far. */
    val settings: SettingsResult? = null,
    val files: List<FileResult> = emptyList(),
)

/** [cancelled]: devices left with items undone by a cancel (1.2.0; 0 when no cancel was asked for). */
data class DeploySummary(val devices: Int, val done: Int, val incomplete: Int, val failed: Int, val planned: Int, val cancelled: Int = 0)

data class DeployReport(
    val packFile: String,
    val packName: String,
    val dryRun: Boolean,
    val devices: List<DeviceReport>,
    val summary: DeploySummary,
    val durationMs: Long,
    val exitCode: Int?,
)

data class BuiltPlugin(val packageName: String, val title: String, val versionCode: Long, val versionName: String, val embedded: Boolean, val latest: Boolean, val replacement: String?)

data class BuildReport(
    val file: String,
    val path: String,
    val bytes: Long,
    val sha256: String,
    val name: String,
    val hostVersionName: String,
    val hostEmbedded: Boolean,
    val plugins: List<BuiltPlugin>,
    val settingsCategories: Int?,
    val permissions: Int?,
    val files: Int?,
    val notes: List<String>,
    val durationMs: Long,
)

object CompanionReports {

    fun inspect(json: String): InspectReport {
        val o = parse(json)
        val settings = o.obj("settings")
        val index = o.obj("index")
        return InspectReport(
            pack = o.str("pack"),
            bytes = o.long("bytes"),
            entries = o.int("entries"),
            formatVersion = o.intOrNull("formatVersion"),
            plugins = o.objects("plugins").map { InspectedPlugin(it.str("packageName"), it.long("versionCode"), it.bool("embedded")) },
            settings = settings?.let { InspectedSettings(it.int("categories"), it.int("plugins"), it.bool("sealed"), it.bool("passwordSlot"), it.long("sizeBytes")) },
            permissions = o.int("permissions"),
            files = o.int("files"),
            warnings = o.objects("warnings").map(::code),
            problems = o.objects("problems").map(::code),
            structurePassed = o.str("structure") == "PASS",
            packages = o.objects("packages").map {
                InspectedPackage(it.str("entry"), it.str("kind"), it.str("packageName"), it.obj("signature")?.strOrNull("status"))
            },
            indexNotes = index?.objects("notes")?.map {
                val latest = it.obj("latest")
                IndexNote(it.str("packageName"), latest?.long("versionCode"), latest?.strOrNull("versionName"), it.strOrNull("replacement"))
            },
            indexError = index?.strOrNull("error"),
        )
    }

    fun deploy(json: String): DeployReport {
        val o = parse(json)
        val pack = o.obj("pack")
        val summary = o.obj("summary")
        return DeployReport(
            packFile = pack?.str("file").orEmpty(),
            packName = pack?.str("name").orEmpty(),
            dryRun = o.bool("dryRun"),
            devices = o.objects("devices").map(::device),
            summary = DeploySummary(
                summary?.int("devices") ?: 0,
                summary?.int("done") ?: 0,
                summary?.int("incomplete") ?: 0,
                summary?.int("failed") ?: 0,
                summary?.int("planned") ?: 0,
                summary?.int("cancelled") ?: 0,
            ),
            durationMs = o.long("durationMs"),
            exitCode = o.intOrNull("exitCode"),
        )
    }

    fun build(json: String): BuildReport {
        val o = parse(json)
        val pack = o.obj("pack") ?: throw CompanionReportException("no pack")
        val host = o.obj("host")
        return BuildReport(
            file = pack.str("file"),
            path = pack.str("path"),
            bytes = pack.long("bytes"),
            sha256 = pack.str("sha256"),
            name = pack.str("name"),
            hostVersionName = host?.str("versionName").orEmpty(),
            hostEmbedded = host?.bool("embedded") ?: false,
            plugins = o.objects("plugins").map {
                BuiltPlugin(it.str("packageName"), it.str("title"), it.long("versionCode"), it.str("versionName"), it.bool("embedded"), it.bool("latest"), it.strOrNull("replacement"))
            },
            settingsCategories = o.obj("settings")?.int("categories"),
            permissions = o.obj("permissions")?.let { it.array("entries").size() + if (it.bool("accessibilityService")) 1 else 0 },
            files = o.obj("files")?.int("count"),
            notes = o.strings("notes"),
            durationMs = o.long("durationMs"),
        )
    }

    /** `plugins --json` (1.2.0, P10.1); entries without a short name or a package name are left out. */
    fun catalog(json: String): CompanionCatalog {
        val o = parse(json)
        if (o.value("plugins") !is JsonArray) throw CompanionReportException("no plugins")
        val plugins = o.objects("plugins").mapNotNull { p ->
            val name = p.str("name")
            val packageName = p.str("packageName")
            if (name.isEmpty() || packageName.isEmpty()) return@mapNotNull null
            CatalogPlugin(
                name = name,
                packageName = packageName,
                title = p.str("title"),
                description = p.str("description"),
                versionName = p.str("versionName"),
                versionCode = p.long("versionCode"),
                requiresHostVersion = p.intOrNull("requiresHostVersion"),
                supportedAbis = (p.value("supportedAbis") as? JsonArray)?.let { p.strings("supportedAbis") },
                assets = p.objects("assets").map { CatalogAsset(it.strOrNull("abi"), it.str("name"), it.long("sizeBytes")) },
            )
        }
        val retired = o.obj("retired")?.entrySet()?.mapNotNull { (key, value) ->
            value.takeIf { it.isJsonPrimitive }?.asString?.let { key to it }
        }?.toMap().orEmpty()
        return CompanionCatalog(plugins, retired)
    }

    /** One line of `--events` (1.2.0, P10.2), or `null` for a line that is not a JSON object with a type. */
    fun event(line: String): CompanionProgressEvent? {
        val text = line.trim()
        if (!text.startsWith("{")) return null
        val o = try {
            JsonParser.parseString(text) as? JsonObject
        } catch (e: Exception) {
            null
        } ?: return null
        val type = o.strOrNull("type")?.takeIf { it.isNotEmpty() } ?: return null
        return CompanionProgressEvent(
            type = type,
            serial = o.strOrNull("serial"),
            status = o.strOrNull("status"),
            packageName = o.strOrNull("packageName"),
            versionName = o.strOrNull("versionName"),
            percent = o.intOrNull("percent"),
            bytes = o.longOrNull("bytes"),
            state = o.strOrNull("state"),
            phase = o.strOrNull("phase"),
            entries = o.intOrNull("entries"),
            serials = (o.value("serials") as? JsonArray)?.let { o.strings("serials") },
            exitCode = o.intOrNull("exitCode"),
            report = o.obj("report")?.toString(),
            message = o.strOrNull("message"),
        )
    }

    private fun device(o: JsonObject): DeviceReport {
        val error = o.obj("error")
        val host = o.obj("host")
        val result = o.obj("result")
        return DeviceReport(
            serial = o.str("serial"),
            model = o.str("model"),
            sdk = o.int("sdk"),
            release = o.str("release"),
            status = o.str("status"),
            error = error?.let { StepError(it.str("step"), it.str("message"), it.strOrNull("hint")) },
            undone = o.strings("undone"),
            durationMs = o.long("durationMs"),
            host = host?.let { Outcome("AutoJs6", it.str("outcome"), it.strOrNull("message"), it.strOrNull("hint")) },
            plugins = o.objects("plugins").map { Outcome(it.str("packageName"), it.str("outcome"), it.strOrNull("message"), it.strOrNull("hint")) },
            grants = o.objects("grants").map { Outcome(it.str("id"), it.str("outcome"), it.strOrNull("message"), it.strOrNull("hint")) },
            notes = o.strings("notes"),
            settings = result?.obj("settings")?.takeIf { it.str("state").let { state -> state.isNotEmpty() && state != "NOT_IN_PACK" } }?.let {
                SettingsResult(
                    state = it.str("state"),
                    categories = it.strings("categories"),
                    plugins = it.strings("plugins"),
                    leftOut = it.strings("leftOut"),
                    leftOutPlugins = it.strings("leftOutPlugins"),
                    locked = it.strings("locked"),
                    lockedPlugins = it.strings("lockedPlugins"),
                    ignoredCategories = it.strings("ignoredCategories"),
                    ignoredPlugins = it.strings("ignoredPlugins"),
                    password = it.str("password"),
                    undoAvailable = it.bool("undoAvailable"),
                )
            },
            files = result?.objects("files")?.map { FileResult(it.str("path"), it.str("outcome"), it.bool("trashed")) }.orEmpty(),
        )
    }

    private fun code(o: JsonObject) = CompanionCode(o.str("code"), o.str("message"))

    private fun parse(json: String): JsonObject {
        val element = try {
            JsonParser.parseString(json.trim())
        } catch (e: Exception) {
            throw CompanionReportException("not JSON: ${e.message}")
        }
        return element as? JsonObject ?: throw CompanionReportException("not a JSON object")
    }

    private fun JsonObject.value(key: String): JsonElement? = get(key)?.takeUnless { it.isJsonNull }

    private fun JsonObject.strOrNull(key: String): String? = value(key)?.takeIf { it.isJsonPrimitive }?.asString

    private fun JsonObject.str(key: String): String = strOrNull(key).orEmpty()

    private fun JsonObject.longOrNull(key: String): Long? = value(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asLong

    private fun JsonObject.long(key: String): Long = longOrNull(key) ?: 0L

    private fun JsonObject.intOrNull(key: String): Int? = longOrNull(key)?.toInt()

    private fun JsonObject.int(key: String): Int = intOrNull(key) ?: 0

    private fun JsonObject.bool(key: String): Boolean = value(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean ?: false

    private fun JsonObject.obj(key: String): JsonObject? = value(key) as? JsonObject

    private fun JsonObject.array(key: String): JsonArray = value(key) as? JsonArray ?: JsonArray()

    private fun JsonObject.objects(key: String): List<JsonObject> = array(key).filterIsInstance<JsonObject>()

    private fun JsonObject.strings(key: String): List<String> = array(key).filter { it.isJsonPrimitive }.map { it.asString }
}
