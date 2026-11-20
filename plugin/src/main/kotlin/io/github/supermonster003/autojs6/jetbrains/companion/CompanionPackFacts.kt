package io.github.supermonster003.autojs6.jetbrains.companion

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/**
 * What the deploy and make dialogs show of a pack (T160): its name, the counts of its parts and the ids of the setting
 * categories and plugin settings of its settings archive, read from `pack.json` and `settings/archive.zip!/manifest.json`
 * like `readPackFacts` of the VSCode extension. `inspect` of the command line has no names or ids, and the plugin does
 * not check packs itself: these facts only fill the lists, and a pack they cannot be read from still deploys with the
 * defaults of the command line.
 */
data class CompanionPackFacts(
    val name: String,
    val createdAt: String,
    val hostVersionName: String,
    val hostEmbedded: Boolean,
    val plugins: List<String>,
    val embeddedPlugins: Int,
    val settings: Settings?,
    val permissions: Int,
    val files: Int,
    /** `skip` or `overwrite`, or `null` without files. */
    val policyHint: String?,
) {
    data class Settings(val categories: List<String>, val pluginIds: List<String>, val sealed: Boolean, val passwordSlot: Boolean)

    companion object {
        const val MANIFEST: String = "pack.json"
        const val SETTINGS: String = "settings/archive.zip"
        private const val SETTINGS_MANIFEST = "manifest.json"
        private const val MAX_MANIFEST_BYTES = 1024 * 1024
        private const val MAX_SETTINGS_BYTES = 16 * 1024 * 1024

        /** The facts of [file], or `null` when it is not a pack that can be read (the command line then tells why). */
        fun read(file: Path): CompanionPackFacts? = try {
            ZipFile(file.toFile()).use { zip ->
                val manifestEntry = zip.getEntry(MANIFEST) ?: return null
                val manifest = parse(zip.getInputStream(manifestEntry).use { readAtMost(it, MAX_MANIFEST_BYTES) }) ?: return null
                val settings = (manifest.get("settings") as? JsonObject)?.let { s ->
                    val ids = zip.getEntry(SETTINGS)?.let { entry -> zip.getInputStream(entry).use { settingsIds(readAtMost(it, MAX_SETTINGS_BYTES)) } }
                    Settings(ids?.first.orEmpty(), ids?.second.orEmpty(), bool(s, "sealed"), bool(s, "passwordSlot"))
                }
                val plugins = (manifest.get("plugins") as? JsonArray).orEmpty()
                val permissions = manifest.get("permissions") as? JsonObject
                val files = manifest.get("files") as? JsonObject
                val host = manifest.get("host") as? JsonObject
                CompanionPackFacts(
                    name = str(manifest, "name"),
                    createdAt = str(manifest, "createdAt"),
                    hostVersionName = host?.let { str(it, "versionName") }.orEmpty(),
                    hostEmbedded = host?.get("apk") is JsonObject,
                    plugins = plugins.mapNotNull { (it as? JsonObject)?.let { p -> str(p, "packageName") }?.takeIf(String::isNotEmpty) },
                    embeddedPlugins = plugins.count { (it as? JsonObject)?.get("apk") is JsonObject },
                    settings = settings,
                    permissions = permissions?.let { (it.get("entries") as? JsonArray).orEmpty().size + if (bool(it, "accessibilityService")) 1 else 0 } ?: 0,
                    files = files?.let { (it.get("entries") as? JsonArray).orEmpty().size } ?: 0,
                    policyHint = files?.let { if (str(it, "policyHint") == "overwrite") "overwrite" else "skip" },
                )
            }
        } catch (e: Exception) {
            null
        }

        private fun settingsIds(archive: ByteArray?): Pair<List<String>, List<String>>? {
            archive ?: return null
            ZipInputStream(ByteArrayInputStream(archive)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: return null
                    if (entry.name != SETTINGS_MANIFEST) continue
                    val manifest = parse(readAtMost(zip, MAX_MANIFEST_BYTES)) ?: return null
                    return ids(manifest, "categories") to ids(manifest, "plugins")
                }
            }
        }

        private fun ids(manifest: JsonObject, key: String): List<String> =
            (manifest.get(key) as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let { o -> str(o, "id") }?.takeIf(String::isNotEmpty) }.distinct()

        private fun readAtMost(input: InputStream, limit: Int): ByteArray? {
            val bytes = input.readNBytes(limit + 1)
            return bytes.takeIf { it.size <= limit }
        }

        private fun parse(bytes: ByteArray?): JsonObject? = bytes?.let {
            try {
                JsonParser.parseString(String(it, StandardCharsets.UTF_8).trimStart(0xFEFF.toChar())) as? JsonObject
            } catch (e: Exception) {
                null
            }
        }

        private fun JsonArray?.orEmpty(): List<com.google.gson.JsonElement> = this?.toList() ?: emptyList()

        private fun str(o: JsonObject, key: String): String = o.get(key)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()

        private fun bool(o: JsonObject, key: String): Boolean = o.get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean ?: false
    }
}
