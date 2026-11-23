package io.github.supermonster003.autojs6.jetbrains.e4

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.driver.client.Driver
import com.intellij.driver.client.Remote
import com.intellij.ide.starter.di.di
import com.intellij.ide.starter.driver.engine.BackgroundRun
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import com.intellij.ide.starter.ide.IDETestContext
import com.intellij.ide.starter.ide.IdeDistributionFactory
import com.intellij.ide.starter.ide.IdeInstaller
import com.intellij.ide.starter.ide.InstalledIde
import com.intellij.ide.starter.models.IdeInfo
import com.intellij.ide.starter.models.IdeInfoType
import com.intellij.ide.starter.models.TestCase
import com.intellij.ide.starter.path.GlobalPaths
import com.intellij.ide.starter.plugins.PluginConfigurator
import com.intellij.ide.starter.project.LocalProjectInfo
import com.intellij.ide.starter.runner.Starter
import org.kodein.di.DI
import org.kodein.di.bindSingleton
import org.kodein.di.direct
import org.kodein.di.instance
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/** The probe plugin's entry point (src/uiProbe), called inside the IDE through the Driver. */
@Remote("io.github.supermonster003.autojs6.e4probe.E4Probe", plugin = "io.github.supermonster003.autojs6.e4probe")
interface E4ProbeRef {
    fun call(op: String, args: String): String
}

/** Runs an IDE that is already unpacked (outside the repository) instead of letting the Starter download one. */
class LocalIdeInstaller(private val home: Path) : IdeInstaller {
    override fun install(ideInfo: IdeInfo): Pair<String, InstalledIde> {
        val ide = di.direct.instance<IdeDistributionFactory>().installIDE(home, ideInfo.executableFileName)
        return ide.build to ide
    }
}

/** Paths and IDEs of the E4 automation. Everything that is not source lives below `e4.root` (default E:/.cache/jb-e4-guide). */
object E4 {
    val root: Path = Paths.get(System.getProperty("e4.root") ?: "E:/.cache/jb-e4-guide")
    val pluginZip: Path = Paths.get(System.getProperty("e4.pluginZip") ?: error("e4.pluginZip is not set (run through :plugin:uiTest)"))
    val probeDir: Path = Paths.get(System.getProperty("e4.probeDir") ?: error("e4.probeDir is not set (run through :plugin:uiTest)"))
    val out: Path = Paths.get(System.getProperty("e4.out") ?: root.resolve("out").toString())

    /** `-Pe4.ide=<IDE home>`: which unpacked IDE the tests start. */
    val ideHome: Path = Paths.get(System.getProperty("e4.ide") ?: root.resolve("ides/IU-263.7307.200").toString())

    init {
        // Starter keeps its test homes (config, system, plugins, logs of each run) in <checkout>/out by default.
        val base = di
        di = DI {
            extend(base)
            bindSingleton<GlobalPaths>(overrides = true) { object : GlobalPaths(root.resolve("starter")) {} }
        }
    }

    fun ideInfo(home: Path = ideHome): IdeInfo {
        val info = JsonParser.parseString(Files.readString(home.resolve("product-info.json"))).asJsonObject
        val code = info.get("productCode").asString
        val type = IdeInfoType.entries.firstOrNull { it.productCode == code } ?: error("Unknown product code $code in $home")
        // The platform prefix is what the launcher passes (none for IntelliJ IDEA).
        val launch = info.getAsJsonArray("launch").get(0).asJsonObject
        val prefix = launch.getAsJsonArray("additionalJvmArguments")?.map { it.asString }
            ?.firstOrNull { it.startsWith("-Didea.platform.prefix=") }?.substringAfter('=') ?: "idea"
        return IdeInfo(
            productCode = code,
            platformPrefix = prefix,
            executableFileName = type.executableFileName,
            fullName = type.fullName,
            buildNumber = info.get("buildNumber").asString,
            version = info.get("version").asString,
            getInstaller = { LocalIdeInstaller(home) },
        )
    }

    /** `-Pe4.lang=en|zh`: the plugin's own interface language (Settings > Tools > AutoJs6, applied at startup). */
    val language: String = System.getProperty("e4.lang") ?: "en"

    /** `-Pe4.theme=light|dark`: dark writes the New UI dark theme and the Dark editor scheme into the context's config. */
    val theme: String = System.getProperty("e4.theme") ?: "light"

    /**
     * A test context with the zip and the probe installed and the plugin settings [settings] (plus the language) written
     * into the context's own config directory, as if set on the settings page before a restart.
     */
    fun context(testName: String, project: Path, home: Path = ideHome, settings: Map<String, String> = emptyMap(), classicChooser: Boolean = false, withPlugin: Boolean = true, allKeymaps: Boolean = false): IDETestContext {
        val info = ideInfo(home)
        val context = Starter.newContext("$testName-$language" + if (theme == "dark") "-dark" else "", TestCase(info, LocalProjectInfo(project)))
        // An explicit theme (otherwise the IDE follows the system's, dark on the test machine): the Islands themes where the
        // IDE has them (2025.3 and later, the default look), else the New UI themes.
        val islands = (info.buildNumber.substringBefore('.').toIntOrNull() ?: 0) >= 253
        val (themeId, scheme) = when {
            theme == "dark" && islands -> "Islands Dark" to "Islands Dark"
            theme == "dark" -> "ExperimentalDark" to "Dark"
            islands -> "Islands Light" to "Light"
            else -> "ExperimentalLight" to "Light"
        }
        val lafOptions = context.paths.configDir.resolve("options")
        Files.createDirectories(lafOptions)
        Files.writeString(lafOptions.resolve("laf.xml"), "<application>\n  <component name=\"LafManager\" autodetect=\"false\">\n    <laf themeId=\"$themeId\" />\n  </component>\n</application>\n")
        Files.writeString(lafOptions.resolve("colors.scheme.xml"), "<application>\n  <component name=\"EditorColorsManagerImpl\">\n    <global_color_scheme name=\"$scheme\" />\n  </component>\n</application>\n")
        // The IDE's own file chooser instead of the Windows one (IntelliJ IDEA defaults to native dialogs, which the probe
        // can neither read nor close): Settings > Advanced Settings > "Use native file chooser dialog".
        Files.writeString(lafOptions.resolve("advancedSettings.xml"), "<application>\n  <component name=\"AdvancedSettings\">\n    <option name=\"settings\">\n      <map>\n" +
            "        <entry key=\"ide.ui.native.file.chooser\" value=\"false\" />\n      </map>\n    </option>\n  </component>\n</application>\n")
        // 2026.3 then shows its new "universal" chooser, whose tree the probe cannot select in (no FileSystemTree).
        // `classicChooser`: the classic one through the registry key (a system property overrides a registry value), for
        // scenarios that choose with the probe's chooseFile. Older IDEs ignore the key.
        if (classicChooser) context.applyVMOptionsPatch { addSystemProperty("universal.file.chooser.is.enabled", false) }
        // `allKeymaps`: the bundled keymaps of every OS (`keymap.current.os.only`, read by DefaultKeymap), so the Linux ones
        // (Default for XWin / GNOME / KDE) can be checked on Windows (7.5).
        if (allKeymaps) context.applyVMOptionsPatch { addSystemProperty("keymap.current.os.only", false) }
        // `withPlugin = false`: the probe alone, to tell the IDE's own behaviour from the plugin's.
        val plugins = PluginConfigurator(context)
        if (withPlugin) plugins.installPluginFromPath(pluginZip)
        plugins.installPluginFromDir(probeDir)
        // IntelliJ IDEA 2026.3 bundles "Air" (agent sessions as editor tabs): it fills an empty editor area with its agent
        // panel (in the pictures) and downloads Node.js at startup. Disabled in this config; other IDEs ignore the id.
        val disabled = context.paths.configDir.resolve("disabled_plugins.txt")
        val ids = (if (Files.exists(disabled)) Files.readAllLines(disabled) else emptyList()).filter { it.isNotBlank() }.toSet() + "com.intellij.air"
        Files.write(disabled, ids)
        if (info.productCode == "AI") {
            // Android Studio asks for usage statistics and runs its setup wizard on a fresh config; both properties are its
            // own switches and leave statistics off (nothing is written to the shared ~/.android).
            context.applyVMOptionsPatch {
                addSystemProperty("disable.android.analytics.consent.dialog", true)
                addSystemProperty("disable.android.first.run", true)
            }
            // Its Google sign-in dialog shows once per version (nobody signs in here): mark it as shown in this config. It
            // compares the stored version with "<major>.<minor>"; application properties are the JSON of "PropertyService"
            // (the older "PropertiesComponent" element is not read any more).
            Files.createDirectories(context.paths.configDir.resolve("options"))
            Files.writeString(
                context.paths.configDir.resolve("options/other.xml"),
                "<application>\n  <component name=\"PropertyService\"><![CDATA[{\n  \"keyToString\": {\n" +
                    "    \"com.google.gct.login2.ui.StartupSignInDialog.shownVersion\": \"9999.9\"\n" +
                    "  }\n}]]></component>\n</application>\n",
            )
        }
        // `-Pe4.portOffset=N`: the IDE's listening port and HTTP bridge port moved by N, so that two scenarios (with
        // different devices) can run side by side.
        val offset = System.getProperty("e4.portOffset")?.toIntOrNull() ?: 0
        val ports = if (offset == 0) emptyMap() else mapOf("serverPort" to (6347 + offset).toString(), "httpPort" to (10347 + offset).toString())
        val all = linkedMapOf("language" to if (language == "zh") "zh-cn" else "en") + ports + settings
        val options = context.paths.configDir.resolve("options")
        Files.createDirectories(options)
        Files.writeString(
            options.resolve("autojs6.xml"),
            "<application>\n  <component name=\"AutoJs6Settings\">\n" +
                all.entries.joinToString("") { (k, v) -> "    <option name=\"$k\" value=\"${v.replace("&", "&amp;").replace("\"", "&quot;")}\" />\n" } +
                "  </component>\n</application>\n",
        )
        return context
    }

    /** The Starter ends an IDE run after 10 minutes by default; a scenario with several devices takes longer. */
    fun run(context: IDETestContext): BackgroundRun = context.runIdeWithDriver(runTimeout = kotlin.time.Duration.parse("40m"))

    /**
     * Starts the IDE of [context], runs [block] and closes the IDE without the Starter's screen captures (they show the
     * whole desktop of the maintainer); afterwards removes any capture the Starter took on an error, and returns the
     * plugin's warnings and errors of idea.log.
     */
    fun session(context: IDETestContext, block: Driver.() -> Unit): List<String> {
        lastExit = null
        var finished = false
        try {
            run(context).useDriverAndCloseIde(closeIdeTimeout = kotlin.time.Duration.parse("2m"), takeScreenshot = false) {
                // The project frame first (the splash and the welcome screen come before it), then a fixed size for the pictures.
                probeUntil(240_000, "ping") { it.obj().getAsJsonArray("projects").size() > 0 }
                probeUntil(60_000, "frameBounds", mapOf("w" to 1200, "h" to 760)) { true }
                block()
                finished = true
            }
        } catch (e: Exception) {
            // An IDE process that fails only on its way out, after the scenario and after "IDE SHUTDOWN" in idea.log
            // (Android Studio 2026.2 on Windows exits with 0xC0000409): the scenario's results stand, the exit is kept in
            // lastExit for the report. Any other failure is the scenario's.
            val exit = generateSequence(e as Throwable) { it.cause }.mapNotNull { it.message }.firstOrNull { "failed with code" in it }
            if (!finished || exit == null || !ideLogEndsWithShutdown(context)) throw e
            lastExit = exit.lineSequence().first().trim()
        } finally {
            dropScreenCaptures()
        }
        return pluginLogProblems(context)
    }

    /** How the last [session]'s IDE process failed on exit after a finished scenario, or `null` when it exited normally. */
    var lastExit: String? = null
        private set

    private fun ideLogEndsWithShutdown(context: IDETestContext): Boolean {
        val log = Files.walk(context.paths.testHome).use { p -> p.filter { it.fileName.toString() == "idea.log" }.toList() }
            .maxByOrNull { Files.getLastModifiedTime(it) } ?: return false
        return Files.readAllLines(log).takeLast(5).any { "IDE SHUTDOWN" in it }
    }

    fun dropScreenCaptures() {
        Files.walk(root.resolve("starter")).use { paths ->
            paths.filter { Files.isDirectory(it) && it.fileName.toString() == "screenshots" }.toList()
        }.forEach { it.toFile().deleteRecursively() }
    }

    private val LOG_ENTRY = Regex("""^\S+ \S+ \[[ \d]+]\s+(INFO|WARN|ERROR|SEVERE) """)
    private val TIMESTAMPED = Regex("""^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2},\d{3} """)
    private val PLUGIN_FRAME = Regex("""^\s+at io\.github\.supermonster003\.autojs6\.(jetbrains|devprotocol)\.""", RegexOption.MULTILINE)

    /**
     * Entries of idea.log about the AutoJs6 plugin: WARN / ERROR from its packages or with its plugin id or classes, and
     * INFO entries of the platform whose stack trace runs through the plugin (the platform reports some misuse at INFO,
     * such as a fraction set on an indeterminate progress indicator, E4 F17). The plugin's own INFO entries with a stack
     * (an expected failure it handles, such as a port in use) are not problems.
     */
    fun pluginLogProblems(context: IDETestContext): List<String> {
        val logs = Files.walk(context.paths.testHome).use { p -> p.filter { it.fileName.toString() == "idea.log" }.toList() }
        val problems = ArrayList<String>()
        for (log in logs) {
            val lines = Files.readAllLines(log)
            for ((i, line) in lines.withIndex()) {
                val level = LOG_ENTRY.find(line)?.groupValues?.get(1) ?: continue
                // The entry: its line plus the stack trace below it (up to the next time-stamped line).
                var end = i + 1
                while (end < lines.size && !TIMESTAMPED.containsMatchIn(lines[end])) end++
                val entry = lines.subList(i, end).joinToString(System.lineSeparator())
                val category = line.substringAfter(" - ", "").substringBefore(" - ").trim()
                // The probe's own failures (a selector that found nothing yet) are part of the tests, not of the plugin.
                if (category.contains(".e4probe.") || category.startsWith("#i.g.s.a.e.")) continue
                val ourCategory = category.startsWith("#io.github.supermonster003.autojs6") || category.startsWith("#i.g.s.a.")
                val ours = if (level == "INFO") {
                    !ourCategory && PLUGIN_FRAME.containsMatchIn(entry)
                } else {
                    ourCategory || entry.contains("io.github.supermonster003.autojs6.jetbrains.") || entry.contains("io.github.supermonster003.autojs6.devprotocol.")
                }
                if (ours) problems.add(line.take(300))
            }
        }
        return problems
    }
}

/** Calls the probe and returns `result`, failing with the probe's error. */
fun Driver.probe(op: String, args: Map<String, Any?> = emptyMap()): com.google.gson.JsonElement {
    val json = JsonObject()
    for ((k, v) in args) {
        when (v) {
            null -> json.add(k, com.google.gson.JsonNull.INSTANCE)
            is Number -> json.addProperty(k, v)
            is Boolean -> json.addProperty(k, v)
            else -> json.addProperty(k, v.toString())
        }
    }
    val reply = JsonParser.parseString(utility(E4ProbeRef::class).call(op, json.toString())).asJsonObject
    if (!reply.get("ok").asBoolean) {
        throw AssertionError("probe $op failed: ${reply.get("error")?.asString}\n${reply.get("trace")?.asString}")
    }
    return reply.get("result")
}
