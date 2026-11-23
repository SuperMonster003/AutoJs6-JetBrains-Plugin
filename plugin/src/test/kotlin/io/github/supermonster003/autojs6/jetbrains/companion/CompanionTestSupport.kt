package io.github.supermonster003.autojs6.jetbrains.companion

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The fake command line of the tests (T168): [FakeCompanionCli] in a child JVM, its responses written into [dir] and
 * its calls read back from there.
 */
class FakeCli(val dir: Path) {

    data class Call(val key: String, val passwordSha256: String?, val args: List<String>)

    val launcher: CompanionLauncher
        get() {
            val java = Paths.get(System.getProperty("java.home"), "bin", if (System.getProperty("os.name").startsWith("Windows")) "java.exe" else "java")
            return CompanionLauncher(
                listOf(java.toString(), "-Xshare:auto", "-XX:TieredStopAtLevel=1", "-cp", classes.toString(), FakeCompanionCli::class.java.name, dir.toString()),
                CompanionSource.SETTINGS,
            )
        }

    fun resolved(version: String = "1.1.0"): CompanionCli.Resolved = CompanionCli.Resolved(launcher, CompanionVersion.parse(version)!!)

    /** The response of [key] (`version`, `inspect`, `deploy`, `build`). */
    fun respond(key: String, stdout: String? = null, exit: Int = 0, stderr: List<String> = emptyList(), pack: Path? = null) {
        if (stdout != null) Files.writeString(dir.resolve("$key.stdout"), stdout) else Files.deleteIfExists(dir.resolve("$key.stdout"))
        Files.writeString(dir.resolve("$key.exit"), exit.toString())
        if (stderr.isNotEmpty()) Files.writeString(dir.resolve("$key.stderr"), stderr.joinToString("\n", postfix = "\n")) else Files.deleteIfExists(dir.resolve("$key.stderr"))
        if (pack != null) Files.copy(pack, dir.resolve("$key.pack"), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }

    /** [key] waits for [release] before it reports and ends. */
    fun hold(key: String) {
        Files.writeString(dir.resolve("$key.hold"), "")
    }

    fun release(key: String) {
        Files.writeString(dir.resolve("$key.release"), "")
    }

    fun awaitStarted(key: String, timeoutMillis: Long = 60_000) {
        val until = System.currentTimeMillis() + timeoutMillis
        while (!Files.exists(dir.resolve("$key.started"))) {
            if (System.currentTimeMillis() > until) throw AssertionError("$key did not start")
            Thread.sleep(20)
        }
    }

    val calls: List<Call>
        get() {
            val file = dir.resolve("calls.txt")
            if (!Files.exists(file)) return emptyList()
            return Files.readAllLines(file, StandardCharsets.UTF_8).filter { it.isNotEmpty() }.map { line ->
                val parts = line.split('\t')
                Call(parts[0], parts[1].removePrefix("pw:").takeIf { it != "-" }, parts.drop(2))
            }
        }

    companion object {
        /**
         * The directory of the compiled test classes, from the class file of [FakeCompanionCli] (the class loader of the
         * platform tests gives no code source location).
         */
        val classes: Path by lazy {
            val type = FakeCompanionCli::class.java
            val file = Paths.get(type.getResource(type.simpleName + ".class")!!.toURI())
            (0..type.name.count { it == '.' }).fold(file) { path, _ -> path.parent }
        }

        fun sha256(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(StandardCharsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}

/** Packs and reports of the tests, in the shapes of the command line 1.1.0 (`src/deploy/deploy.ts`, `src/build/build.ts`). */
object CompanionSamples {

    /** A pack like `make_samples.py` writes: [sealed] settings with a password slot, two plugins (one embedded). */
    fun pack(
        file: Path,
        name: String = "Phones of the lab",
        sealed: Boolean = false,
        settings: Boolean = true,
        manifest: String? = null,
    ): Path {
        val settingsJson = if (settings) """, "settings": {"file": "settings/archive.zip", "categories": 2, "plugins": 1, "sealed": $sealed, "passwordSlot": $sealed, "sizeBytes": 400}""" else ""
        val packJson = manifest ?: """
            {"format": "autojs6-companion-pack", "formatVersion": 1, "createdAt": "2026-11-15T10:00:00Z", "name": "$name",
             "host": {"packageName": "org.autojs.autojs6", "versionCode": 6641, "versionName": "6.8.1", "apk": null},
             "device": {"model": "Pixel", "sdk": 35, "abis": ["x86_64"]},
             "plugins": [
               {"packageName": "io.github.supermonster003.autojs6.plugin.ace.editor", "versionCode": 393, "apk": {"file": "plugins/ace/base.apk", "sizeBytes": 10}},
               {"packageName": "io.github.supermonster003.autojs6.plugin.pinyin4j", "versionCode": 40, "apk": null}
             ]$settingsJson,
             "permissions": {"entries": ["post_notifications", "usage_stats"], "accessibilityService": true},
             "files": {"policyHint": "overwrite", "entries": [{"path": "a.js", "sizeBytes": 1}]}}
        """.trimIndent()
        ZipOutputStream(Files.newOutputStream(file)).use { zip ->
            zip.putNextEntry(ZipEntry(CompanionPackFacts.MANIFEST))
            zip.write(packJson.toByteArray(StandardCharsets.UTF_8))
            zip.closeEntry()
            if (settings) {
                zip.putNextEntry(ZipEntry(CompanionPackFacts.SETTINGS))
                zip.write(settingsArchive())
                zip.closeEntry()
            }
        }
        return file
    }

    private fun settingsArchive(): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            val manifest = """
                {"categories": [{"id": "editor"}, {"id": "network"}, {"id": "editor"}],
                 "plugins": [{"id": "io.github.supermonster003.autojs6.plugin.ace.editor"}]}
            """.trimIndent()
            zip.write(manifest.toByteArray(StandardCharsets.UTF_8))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("values.json"))
            zip.write("{}".toByteArray(StandardCharsets.UTF_8))
            zip.closeEntry()
        }
        return bytes.toByteArray()
    }

    fun resource(name: String): String =
        CompanionSamples::class.java.getResourceAsStream("/companion/$name")!!.use { String(it.readAllBytes(), StandardCharsets.UTF_8) }

    /** `inspect --json` of `valid-full.aj6pack` (copied from the command line repository, `test/fixtures/inspect/`). */
    val inspectPass: String get() = resource("inspect-valid-full.json")

    /** `inspect --json` of `bad-absolute.aj6pack`: one problem, structure FAIL (exit status 1). */
    val inspectFail: String get() = resource("inspect-bad-absolute.json")

    /** [inspectPass] with `--index` when the official index could not be read (exit status 20, T165). */
    val inspectIndexError: String
        get() = inspectPass.trimEnd().removeSuffix("}") + """, "index": {"notes": [], "error": "fetch failed: ENOTFOUND raw.githubusercontent.com"}}"""

    /** [inspectPass] with `--index` and a note for the manifest-only plugin. */
    val inspectWithIndex: String
        get() = inspectPass.trimEnd().removeSuffix("}") + """,
            "index": {"notes": [
              {"packageName": "io.github.supermonster003.autojs6.plugin.pinyin4j", "latest": {"versionCode": 41, "versionName": "1.4.0"}, "replacement": null},
              {"packageName": "io.github.supermonster003.autojs6.plugin.ace.editor", "latest": null, "replacement": "io.github.supermonster003.autojs6.plugin.ace"}
            ], "error": null}}"""

    fun device(serial: String, status: String, error: String = "null", undone: String = "[]", host: String = "null", grants: String = "null", result: String = "null") = """
        {"serial": "$serial", "model": "sdk_gphone64_x86_64", "sdk": 35, "release": "15", "abis": ["x86_64"], "rom": null,
         "status": "$status", "error": $error, "undone": $undone, "durationMs": 12345, "host": $host,
         "plugins": [{"packageName": "io.github.supermonster003.autojs6.plugin.ace.editor", "versionCode": 393, "outcome": "INSTALLED", "message": null, "hint": null, "onDevice": null}],
         "grants": $grants, "inbox": null, "apply": null, "task": null, "result": $result, "notes": ["note of $serial"]}
    """.trimIndent()

    /**
     * The task result of a pack with sealed settings deployed without the password (shaped like AutoJs6 6.8.1 answers,
     * F15): the sealed category and plugin settings are left out, one file written, one replaced (old one in the trash).
     */
    const val RESULT_SEALED_NO_PASSWORD = """{"clean": true, "retryable": false, "cancelled": false, "plugins": [], "welcomeMarked": false,
        "permissions": {"state": "NOT_IN_PACK", "entries": [], "missing": [], "unsupported": [], "accessibility": "NOT_IN_PACK"},
        "settings": {"state": "DONE", "categories": ["appearance", "general", "connection"],
         "plugins": ["io.github.supermonster003.autojs6.plugin.three.stove.agent"], "locked": [], "lockedPlugins": [],
         "ignoredCategories": ["wizards"], "ignoredPlugins": [], "leftOut": ["developer", "credentials"],
         "leftOutPlugins": ["io.github.supermonster003.autojs6.plugin.mcp.server"], "password": "none",
         "imported": {"categories": 3}, "undoAvailable": true},
        "files": [{"path": "a.js", "outcome": "WRITTEN", "failure": null, "trashed": false},
                  {"path": "b.js", "outcome": "OVERWRITTEN", "failure": null, "trashed": true}]}"""

    /** One device done, with the settings and files the device reported (F15). */
    val deploySealed: String
        get() = deploy(listOf(device("emulator-5554", "done", host = HOST_KEPT, result = RESULT_SEALED_NO_PASSWORD)), done = 1, incomplete = 0, failed = 0)

    fun deploy(devices: List<String>, done: Int, incomplete: Int, failed: Int, planned: Int = 0, dryRun: Boolean = false, exitCode: Int = 0) = """
        {"tool": "autojs6-companion", "version": "1.1.0", "command": "deploy",
         "pack": {"file": "lab.aj6pack", "bytes": 4152, "name": "Phones of the lab", "plugins": 2, "settings": true, "permissions": 2, "files": 1, "slimBytes": null},
         "dryRun": $dryRun, "devices": [${devices.joinToString(",")}],
         "summary": {"devices": ${devices.size}, "done": $done, "incomplete": $incomplete, "failed": $failed, "planned": $planned},
         "durationMs": 23456, "exitCode": $exitCode}
    """.trimIndent()

    /** One device done. */
    val deployDone: String get() = deploy(listOf(device("emulator-5554", "done", host = HOST_KEPT, grants = GRANTS)), done = 1, incomplete = 0, failed = 0)

    /** A dry run: every item planned. */
    val deployDry: String get() = deploy(listOf(device("emulator-5554", "planned")), done = 0, incomplete = 0, failed = 0, planned = 1, dryRun = true)

    /** Exit status 30: the second device stopped at its step "host" (AutoJs6 older than 6.8.1, T166). */
    val deployFailed: String
        get() = deploy(
            listOf(
                device("emulator-5554", "done"),
                device(
                    "QV710AF65F", "failed",
                    error = """{"step": "host", "message": "AutoJs6 6.8.0 cannot import companion packs", "hint": "Update AutoJs6 to 6.8.1 or later"}""",
                ),
            ),
            done = 1, incomplete = 0, failed = 1, exitCode = 30,
        )

    /** Exit status 31: items left undone. */
    val deployIncomplete: String
        get() = deploy(listOf(device("emulator-5554", "incomplete", undone = """["permission usage_stats", "file a.js"]""")), done = 0, incomplete = 1, failed = 0, exitCode = 31)

    private const val HOST_KEPT = """{"packageName": "org.autojs.autojs6", "outcome": "KEPT", "message": null, "hint": null}"""

    private const val GRANTS = """[{"id": "usage_stats", "outcome": "GRANTED", "commands": [], "reason": null, "message": null},
        {"id": "accessibility_service", "outcome": "ON_DEVICE", "commands": [], "reason": null, "message": "Turn it on in the permission wizard"}]"""

    fun build(path: String) = """
        {"tool": "autojs6-companion", "version": "1.1.0", "command": "build",
         "pack": {"file": "${Paths.get(path).fileName}", "path": ${com.google.gson.JsonPrimitive(path)}, "bytes": 2048, "sha256": "ab12", "name": "Phones of the lab", "createdAt": "2026-11-20T00:00:00Z"},
         "host": {"packageName": "org.autojs.autojs6", "versionCode": 6641, "versionName": "6.8.1", "source": "default", "embedded": false, "sizeBytes": null},
         "device": {"model": "", "sdk": 0, "abis": []},
         "plugins": [{"packageName": "io.github.supermonster003.autojs6.plugin.pinyin4j", "title": "Pinyin4j", "versionCode": 41, "versionName": "1.4.0", "embedded": true, "abis": [], "sizeBytes": 100, "latest": true, "replacement": null}],
         "settings": null, "permissions": {"entries": ["usage_stats"], "accessibilityService": true}, "files": null,
         "notes": ["a note"], "durationMs": 3000, "exitCode": 0}
    """.trimIndent()
}
