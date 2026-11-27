package io.github.supermonster003.autojs6.jetbrains.e4

import com.intellij.driver.client.Driver
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfSystemProperty
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/**
 * E4 section 8 (companion packs, P9) with the command line of the sibling repository (`-Pe4.companion`, default its
 * dist/cli.js) and Node.js (`-Pe4.node`). With the command line 1.2.0, 8.6 and 8.7 check the paths of plugin 1.1.0
 * (P10.3: the progress of the device, the safe cancel, the plugin list of Make); with 1.1.0 those of plugin 1.0.0. Packs: the fixtures valid-full (plugins, plain settings, permissions,
 * files; its embedded packages are not official, so it is only dry-run, on the 6.8.0 device of 8.8 too). A pack with
 * sealed settings needs an export from a phone: the password prompt stays manual.
 * Devices: `-Pe4.serial` (6.8.1, dry run only) and `-Pe4.serial2` (6.8.0); every other adb device stays unchecked.
 */
class CompanionUiTest {
    private val lang = E4.language
    private val t = E4Bundle(lang)
    private val ide = E4.ideInfo()
    private val report = E4Report("companion-$lang-${E4.theme}-${ide.productCode}-${ide.buildNumber}")
    private val pictures = E4.out.resolve("companion-$lang-${E4.theme}")
    private val a = E4Device(System.getProperty("e4.serial") ?: "QV710AF65F")
    private val b = E4Device(System.getProperty("e4.serial2") ?: "BH900DK9EL")
    private val cli = System.getProperty("e4.companion") ?: "D:/idea-projects/AutoJs6-Companion-CLI/dist/cli.js"
    private val node = System.getProperty("e4.node") ?: "C:/Program Files/nodejs/node.exe"

    /** The version of the command line under test (`--version`): 8.1 expects it, 8.6 / 8.7 take the 1.2.0 or the 1.1.0 path by it. */
    private val cliVersion: String by lazy {
        val command = if (cli.endsWith(".js")) listOf(node, cli, "--version") else listOf(cli, "--version")
        runCatching {
            val process = ProcessBuilder(command).redirectErrorStream(true).start()
            process.inputStream.bufferedReader().readText().trim().lines().last().trim().also { process.waitFor() }
        }.getOrDefault("")
    }

    /** The command line has the plugin list, `--events` and the safe cancel (1.2.0 or later, P10). */
    private val cliEvents: Boolean by lazy {
        val (major, minor) = cliVersion.split('.').map { it.toIntOrNull() ?: 0 } + listOf(0, 0)
        major > 1 || major == 1 && minor >= 2
    }
    private val samples = Paths.get(cli).parent.parent.resolve("test/fixtures/samples")
    private val project = e4Project("e4-companion")
    private val full: Path = project.resolve("sample-full.aj6pack").also { Files.copy(samples.resolve("valid-full.aj6pack"), it, java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
    private fun pic(n: String) = pictures.resolve("$n.png").toString()
    private val tab = t("companion.tab")

    @Test
    fun companion() {
        report.note("IDE ${ide.fullName} ${ide.version}, language $lang, theme ${E4.theme}; devices ${a.model} ${a.hostVersion} / ${b.model} ${b.hostVersion}")
        val context = E4.context("e4-companion", project)
        val problems = E4.session(context) {
            waitSmart()
            probe("expireNotifications")
            noCommandLine()
            settingsGroup()
            menus()
            if (E4.theme == "dark" && !cliEvents) return@session
            if (E4.theme != "dark") inspect()
            deployDialog()
            if (E4.theme != "dark") oldHost()
            make()
        }
        report.check("8.0", "no plugin warning or error in idea.log", problems.isEmpty(), problems.take(5))
        report.assertAll()
    }

    private fun Driver.logText(): String {
        probe("showToolWindow", mapOf("id" to "AutoJs6 Log"))
        runCatching { probe("selectContent", mapOf("id" to "AutoJs6 Log", "name" to tab)) }
        return probe("consoles", mapOf("window" to "tw:AutoJs6 Log", "full" to true)).arr().joinToString("\n") { it.str("text") ?: "" }
    }

    /** P10.3 visual check with a real install. The caller supplies a pack and two disposable Android emulators. */
    @Test
    @EnabledIfSystemProperty(named = "e4.deployPack", matches = ".+")
    fun deployOnEmulators() {
        val devices = listOf(a, b)
        require(devices.map { it.serial }.distinct().size == 2 && devices.all { Regex("emulator-[0-9]+").matches(it.serial) }) { "This deploy needs two distinct emulator serials" }
        for (device in devices) {
            check(waitFor(180_000, 1000) { device.shell("getprop sys.boot_completed").trim() == "1" } == true) { "${device.serial} did not finish booting" }
            require(device.shell("getprop ro.boot.qemu").trim() == "1" || device.shell("getprop ro.kernel.qemu").trim() == "1") { "${device.serial} is not an emulator" }
        }
        val pack = project.resolve("p10.aj6pack")
        Files.copy(Paths.get(System.getProperty("e4.deployPack")), pack, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        val context = E4.context("e4-companion-deploy", project, settings = mapOf("companionPath" to cli, "companionNodePath" to node))
        val evidence = E4Report("companion-deploy-$lang-${E4.theme}-${ide.buildNumber}")
        val problems = E4.session(context) {
            waitSmart()
            val title = t("companion.task.deploy", pack.fileName.toString())
            fun task() = probe("tasks").arr().firstOrNull { it.str("title") == title }
            fun paint(window: String, name: String) = probe("paint", mapOf("window" to window, "path" to pic(name)))
            fun cancelButton() = probe("texts", mapOf("window" to "popup")).arr()
                .firstOrNull { it.str("k") == "inplaceButton" && it.str("t")?.contains("cancel", ignoreCase = true) == true }?.str("t")
            fun barAt(percent: Int) = waitFor(8_000, 100) {
                probe("texts", mapOf("window" to "popup")).arr().firstOrNull {
                    it.str("k") == "progressBar" && !it.obj().get("indeterminate").asBoolean &&
                        kotlin.math.abs(it.obj().get("percent").asDouble - percent) <= 1.0
                }
            }

            startDeploy(pack, setOf(a.serial))
            val installing = "${a.serial}: ${t("companion.progress.installing", "AutoJs6")}"
            check(waitFor(120_000) { task()?.takeIf { it.str("text2") == installing } } != null) { "No AutoJs6 install on ${a.serial}" }
            probe("action", mapOf("id" to "ShowProcessWindow"))
            val cancel = waitFor(8_000) { cancelButton() } ?: error("No Cancel button in the Processes popup")
            check(barAt(0) != null) { "The Processes popup still shows indeterminate progress during installation" }
            paint("popup", "8.6-install")
            probe("click", mapOf("window" to "popup", "text" to cancel))
            check(waitFor(10_000) { task()?.takeIf { it.str("text") == t("companion.progress.cancelling.deploy") } } != null) { "No stopping message" }
            val stopping = t("companion.progress.cancelling.deploy")
            check(waitFor(5_000, 100) { probe("statusInfo").takeUnless { it.isJsonNull }?.asString == stopping } == true) { "No status bar explanation after Cancel" }
            val native = probeUntil(5_000, "texts", mapOf("window" to "popup")) { rows ->
                rows.arr().any { it.str("k") == "progressBar" && !it.obj().get("e").asBoolean }
            }.arr()
            check(native.any { it.str("k") == "progressBar" && !it.obj().get("e").asBoolean }) { "The native task did not enter its stopping state" }
            native.firstOrNull { it.str("k") == "progressText" && it.str("t") == stopping }?.let {
                check(it.obj().get("fits").asBoolean) { "Clipped stopping message in the Processes popup" }
            }
            paint("popup", "8.6-cancel-install")
            paint("statusBar", "8.6-cancel-status")
            val undone = t("companion.deploy.cancelled.title")
            val plugin = t("companion.deploy.cancelled.plugin", "pinyin4j")
            val output = waitFor(180_000, 500) {
                logText().lineSequence().dropWhile { undone !in it }.drop(1).firstOrNull { a.serial in it && plugin in it }
            }
            check(output != null) { "No cancelled Pinyin4j install under '$undone'" }
            check(waitFor(5_000) { probe("statusInfo").let { it.isJsonNull || it.asString != stopping } } == true) { "Stopping status left after the deployment ended" }
            paint("tw:AutoJs6 Log", "8.6-cancel-output")
            evidence.check("M4", "Cancel in the Processes popup stops after the install and lists the skipped items", true, output)

            // As in the device E3, wait for the freshly installed host's provider before testing the IDE's progress.
            for (device in devices) {
                check(waitFor(180_000, 2_000) { device.shell("content call --uri content://org.autojs.autojs6.companion --method status").contains("\"contract\"") } == true) {
                    "Companion entry on ${device.serial} did not answer"
                }
            }
            startDeploy(pack, setOf(a.serial, b.serial))
            check(waitFor(60_000) { task()?.takeIf { it.str("text") == t("companion.progress.devices", 0, 2) } } != null) { "No two-device progress" }
            if (runCatching { cancelButton() }.getOrNull() == null) probe("action", mapOf("id" to "ShowProcessWindow"))
            check(barAt(0) != null) { "No determinate bar at 0/2" }
            paint("popup", "8.6-start")
            val halfway = waitFor(240_000, 150) {
                task()?.takeIf { it.str("text") == t("companion.progress.devices", 1, 2) && it.obj().get("fraction").asDouble == 0.5 }
            }
            check(halfway != null) { "Did not observe the step from one to two devices" }
            check(barAt(50) != null) { "The Processes popup did not draw half progress" }
            paint("popup", "8.6-half")
            val done = t("companion.notify.deploy.done", 2)
            val result = waitFor(240_000) {
                probe("notifications").arr().mapNotNull { it.str("content") }.firstOrNull {
                    it == done || it.startsWith(t.prefix("companion.notify.deploy.failed")) || it.startsWith(t.prefix("companion.notify.deploy.incomplete"))
                }
            }
            check(result == done) { "Deployment result: $result / ${logText().takeLast(500)}" }
            evidence.check("M3", "Two emulators finish the deployment, with the progress at 1/2 between them", true, halfway)
        }
        evidence.check("8.0", "no plugin warning or error in idea.log", problems.isEmpty(), problems.take(5))
        evidence.assertAll()
    }

    private fun Driver.startDeploy(pack: Path, serials: Set<String>) {
        probe("projectView", mapOf("select" to pack))
        probe("action", mapOf("id" to "AutoJs6.Companion.Deploy", "target" to "projectView", "place" to "ProjectViewPopup"))
        val title = t("companion.devices.title")
        val window = mapOf("window" to "dialog:$title")
        fun serial(label: String) = label.substringAfterLast('(').removeSuffix(")")
        val rows = probeUntil(30_000, "checkList", window) { it.arr().size() > 0 }.arr()
        for (row in rows) {
            val label = row.str("t") ?: error("Missing device label")
            if (row.obj().get("checked").asBoolean != (serial(label) in serials)) probe("checkList", window + ("toggle" to label))
        }
        val checked = probe("checkList", window).arr().filter { it.obj().get("checked").asBoolean }.map { serial(it.str("t")!!) }
        check(checked.toSet() == serials) { "Expected $serials, checked $checked" }
        probe("closeDialog", window + ("ok" to true))
        val deploy = dialogTitle(t("companion.deploy.title", ""), title)
        probe("click", mapOf("window" to "dialog:$deploy", "text" to t("companion.deploy.ok")))
    }

    /** 8.9 (before the command line is set): any companion action says so, with Open Settings. */
    private fun Driver.noCommandLine() {
        if (E4.theme == "dark") return
        report.step("8.9", "no command line: a notification with Open Settings") {
            probe("clearNotifications")
            probe("projectView", mapOf("select" to full))
            Thread.sleep(800)
            probe("action", mapOf("id" to "AutoJs6.Companion.Inspect", "target" to "projectView", "place" to "ProjectViewPopup"))
            val n = waitFor(20_000) { probe("notifications").arr().lastOrNull { (it.str("content") ?: "").contains(t("companion.cli.not.found").take(20)) } }
            val actions = n?.obj()?.getAsJsonArray("actions")?.map { it.asString } ?: emptyList()
            n != null && actions.contains(t("connection.action.open.settings")) || throw AssertionError("notification $n / last ${probe("notifications").arr().lastOrNull()}")
        }
    }

    /** 8.1: the settings group: paths, Detect with the install hint, then with the command line set. */
    private fun Driver.settingsGroup() {
        fun detect(type: Boolean = false): List<String> {
            probe("settings", mapOf("name" to t("settings.title")))
            probeUntil(20_000, "texts", mapOf("window" to "dialog")) { r -> r.texts().any { it == t("settings.companion.detect") } }
            if (type) {
                // As a user would: the paths typed into the fields, then Detect (it reads the fields, not the saved settings).
                report.note("8.1 fields on open: ${probe("texts", mapOf("window" to "dialog")).arr().filter { it.str("k") == "field" }.map { it.str("t") }.filter { it == cli || it == node }.size} of 2 show the saved paths")
                probe("setField", mapOf("window" to "dialog", "before" to t("settings.companion.path.comment").take(30), "text" to cli))
                probe("setField", mapOf("window" to "dialog", "before" to t("settings.companion.node.comment").take(30), "text" to node))
                Thread.sleep(500)
            }
            probe("click", mapOf("window" to "dialog", "text" to t("settings.companion.detect")))
            // The result line: "Found ..." or the problem with the install hint (not the row label "autojs6-companion:").
            val found = t("settings.companion.status.found", "X", "Y").substringBefore("X")
            val texts = waitFor(30_000) { probe("texts", mapOf("window" to "dialog")).texts().takeIf { r -> r.none { it == t("settings.companion.detecting") } && r.any { it.startsWith(found) || it.contains(t("companion.cli.install.hint").take(15)) } } }
                ?: probe("texts", mapOf("window" to "dialog")).texts()
            report.note("8.1 detect: setting ${probe("pluginSetting", mapOf("name" to "companionPath"))}; fields ${probe("texts", mapOf("window" to "dialog")).arr().filter { it.str("k") == "field" }.map { it.str("t") }}")
            return texts
        }
        if (E4.theme != "dark") report.step("8.1", "Detect without a command line: the install hint") {
            val texts = detect()
            probe("paint", mapOf("window" to "dialog", "path" to pic("8.1-not-found")))
            probe("closeDialog", mapOf("window" to "dialog"))
            texts.any { it.contains(t("companion.cli.install.hint").take(25)) } || throw AssertionError(texts.filter { it.contains("companion") || it.contains("Node") })
        }
        probe("pluginSetting", mapOf("name" to "companionPath", "set" to cli))
        probe("pluginSetting", mapOf("name" to "companionNodePath", "set" to node))
        report.step("8.1", "the Companion Pack Command Line group: paths, Detect shows the location, source and version") {
            val texts = detect(type = true)
            probe("paint", mapOf("window" to "dialog", "path" to pic("8.1-found")))
            Thread.sleep(1000)
            probe("closeDialog", mapOf("window" to "dialog", "ok" to true))
            texts.contains(t("settings.group.companion")) && texts.contains(t("settings.companion.path")) && texts.contains(t("settings.companion.node")) &&
                cliVersion.isNotEmpty() && texts.any { it.contains("($cliVersion)") || it.contains(" $cliVersion") } || throw AssertionError("version $cliVersion: " + texts.filter { it.contains("companion") || it.contains("1.") })
        }
    }

    /** 8.2 / 8.3: context menus of .aj6pack (with icon), Tools > AutoJs6 > Companion Pack, the Find Action titles. */
    private fun Driver.menus() {
        val group = t.menu("group.AutoJs6.CompanionPopup.text")
        report.step("8.2", "Project view menu of a pack: Companion Pack submenu (icon) with Inspect and Deploy only; not for other files") {
            probe("projectView", mapOf("select" to full))
            Thread.sleep(800)
            val r = probe("menu", mapOf("group" to "ProjectViewPopupMenu", "place" to "ProjectViewPopup", "target" to "projectView", "expand" to group, "paint" to pic("8.2-menu-${E4.theme}"))).arr()
            val top = r[0].arr().firstOrNull { it.str("text") == group }
            val sub = r.last().arr().mapNotNull { it.str("text") }
            probe("projectView", mapOf("select" to project.resolve("main.js")))
            Thread.sleep(800)
            val other = probe("menu", mapOf("group" to "ProjectViewPopupMenu", "place" to "ProjectViewPopup", "target" to "projectView", "place" to "ProjectViewPopup")).arr()[0].arr().mapNotNull { it.str("text") }
            top?.obj()?.get("icon")?.asBoolean == true && sub == listOf(t.menu("companion.action.inspect.short"), t.menu("companion.action.deploy.short")) && group !in other ||
                throw AssertionError("top $top / sub $sub / other has it ${group in other}")
        }
        report.step("8.2", "double-clicking a pack does not open it as text") {
            probe("closeEditors")
            probe("tree", mapOf("window" to "projectView", "text" to full.fileName.toString(), "doubleClick" to true))
            Thread.sleep(2500)
            val e = probe("editor")
            runCatching { probe("closeDialog", mapOf("window" to "dialog")) }
            e.str("file")?.endsWith(".aj6pack") != true || throw AssertionError("opened ${e.str("file")} as text")
        }
        report.step("8.3", "Tools > AutoJs6 > Companion Pack: Inspect, Deploy to Devices, Make; Find Action shows the full titles") {
            probe("openFile", mapOf("path" to project.resolve("main.js")))
            val items = probe("menu", mapOf("group" to "ToolsMenu", "place" to "MainMenu", "target" to "editor", "expand" to "${t.menu("group.AutoJs6.ToolsMenu.text")}/${t.menu("group.AutoJs6.CompanionTools.text")}", "paint" to pic("8.3-tools-${E4.theme}"))).arr().last().arr().mapNotNull { it.str("text") }
            val titles = listOf("Inspect", "Deploy", "Make").map { probe("actionText", mapOf("id" to "AutoJs6.Companion.$it")).asString }
            items == listOf("inspect", "deploy", "make").map { t.menu("companion.action.$it.short") } &&
                titles == listOf("Inspect", "Deploy", "Make").map { t("action.AutoJs6.Companion.$it.text") } || throw AssertionError("items $items / titles $titles")
        }
        if (E4.theme == "dark") return
        report.step("8.3", "Inspect from the Tools menu first asks for a pack in a chooser") {
            probe("action", mapOf("id" to "AutoJs6.Companion.Inspect", "target" to "editor"))
            val chooser = waitFor(15_000) { probe("windows").arr().firstOrNull { (it.str("title") ?: "").contains(t("companion.choose.pack")) } }
            if (chooser != null) probe("closeDialog", mapOf("window" to "dialog"))
            chooser != null || throw AssertionError(probe("windows").arr())
        }
    }

    /** 8.4: Inspect: the Companion Pack tab with the command and the summary, a notification with Show Output. */
    private fun Driver.inspect() {
        report.step("8.4", "Inspect: '> autojs6-companion inspect ...' and the summary in the Companion Pack tab; Show Output") {
            probe("clearNotifications")
            probe("projectView", mapOf("select" to full))
            Thread.sleep(800)
            probe("action", mapOf("id" to "AutoJs6.Companion.Inspect", "target" to "projectView", "place" to "ProjectViewPopup"))
            val n = waitFor(90_000) { probe("notifications").arr().lastOrNull { (it.str("content") ?: "").contains(full.fileName.toString()) } }
            // "Companion pack: <manifest name> (<file>)"; the console shows printed text after a short buffering delay.
            val summary = t("companion.inspect.pack", "X", "Y").substringBefore("X")
            val log = waitFor(10_000) { logText().takeIf { it.contains(summary) } } ?: logText()
            probe("paint", mapOf("window" to "frame", "path" to pic("8.4-inspect")))
            val actions = n?.obj()?.getAsJsonArray("actions")?.map { it.asString } ?: emptyList()
            report.note("8.4 notification: ${n?.str("type")} ${n?.str("content")}")
            log.contains("> autojs6-companion inspect") && log.contains(summary) &&
                actions.contains(t("companion.action.show.output")) ||
                throw AssertionError("command ${log.contains("> autojs6-companion inspect")} / summary ${log.contains(summary)} / actions $actions / log head ${log.take(300)}")
        }
    }

    /** 8.5 / 8.6: the device dialog and the deploy dialog (options collapsed, then expanded), a dry run with progress, cancel and busy. */
    private fun Driver.deployDialog() {
        val devTitle = t("companion.devices.title")
        // The deploy dialog names the pack by its manifest name ("Deploy <name>"), known once it is open.
        var deployTitle = t("companion.deploy.title", full.fileName.toString())
        report.step("8.5", "device dialog: adb devices as check boxes; deploy dialog: Deploy, Dry Run, Options collapsed then expanded") {
            probe("projectView", mapOf("select" to full))
            Thread.sleep(800)
            probe("action", mapOf("id" to "AutoJs6.Companion.Deploy", "target" to "projectView", "place" to "ProjectViewPopup"))
            val boxes = checkOnly("dialog:$devTitle", a.serial)
            report.note("8.5 devices: ${boxes.size} listed, checked ${boxes.count { it.obj().get("checked").asBoolean }}")
            probe("paint", mapOf("window" to "dialog:$devTitle", "path" to pic("8.5-devices")))
            probe("closeDialog", mapOf("window" to "dialog:$devTitle", "ok" to true))
            deployTitle = dialogTitle(t("companion.deploy.title", ""), devTitle)
            val collapsed = probeUntil(30_000, "texts", mapOf("window" to "dialog:$deployTitle")) { r -> r.texts().any { it == t("companion.deploy.ok") } }.texts()
            probe("paint", mapOf("window" to "dialog:$deployTitle", "path" to pic("8.5-deploy")))
            probe("expandGroups", mapOf("window" to "dialog:$deployTitle", "text" to t("companion.deploy.options")))
            Thread.sleep(800)
            val expanded = probe("texts", mapOf("window" to "dialog:$deployTitle")).texts()
            probe("paint", mapOf("window" to "dialog:$deployTitle", "path" to pic("8.5-deploy-options")))
            val ok = collapsed.contains(t("companion.deploy.dry.run")) && collapsed.none { it == t("companion.deploy.source") } && expanded.contains(t("companion.deploy.source"))
            if (!ok) probe("closeDialog", mapOf("window" to "dialog:$deployTitle"))
            ok || throw AssertionError("collapsed $collapsed / expanded $expanded")
        }
        report.step("8.6", "Dry Run: progress 'Deploying ...' (command line 1.2.0: devices ended and the stage of the device; 1.1.0: indeterminate); a second action meanwhile is refused; cancel (1.2.0: the safe cancel, 'Stopping ...') and the result still comes") {
            probe("clearNotifications")
            report.note("8.6 dialog before Dry Run: ${probe("dialogState", mapOf("window" to "dialog:$deployTitle"))}")
            probe("click", mapOf("window" to "dialog:$deployTitle", "text" to t("companion.deploy.dry.run")))
            if (waitFor(10_000) { true.takeIf { probe("windows").arr().none { it.str("title") == deployTitle } } } == null) {
                report.note("8.6 dialog after Dry Run: ${probe("dialogState", mapOf("window" to "dialog:$deployTitle"))}")
                report.note("8.6 still open after Dry Run: ${probe("texts", mapOf("window" to "dialog:$deployTitle")).texts().takeLast(12)}")
                val sync = runCatching { probe("click", mapOf("window" to "dialog:$deployTitle", "text" to t("companion.deploy.dry.run"), "sync" to true)) }.getOrElse { "probe failed: ${it.message?.take(300)}" }
                Thread.sleep(1500)
                val open = probe("windows").arr().any { it.str("title") == deployTitle }
                report.note("8.6 synchronous click: $sync; dialog open $open")
                if (open) {
                    probe("paint", mapOf("window" to "dialog:$deployTitle", "path" to pic("8.6-still-open")))
                    probe("closeDialog", mapOf("window" to "dialog:$deployTitle"))
                }
                throw AssertionError("the deploy dialog did not close on Dry Run")
            }
            val deploying = t("companion.task.deploy", full.fileName.toString())
            val task = waitFor(20_000) { probe("tasks").arr().firstOrNull { listOf("text", "text2", "title").any { k -> (it.str(k) ?: "").contains(deploying) } } }
                .also { if (it == null) report.note("8.6 tasks: ${probe("tasks").arr()}") }
            // Command line 1.2.0 (P10.2): once its first line is read, a determinate progress with the devices that ended as its
            // text and the stage of the device as text2 (before that line it is indeterminate, "Waiting for autojs6-companion").
            // 1.1.0: indeterminate throughout. The path follows the version of the command line, not the first sample.
            val events = cliEvents
            val endedTexts = (0..1).map { t("companion.progress.devices", it, 1) }
            val stage = if (events) waitFor(20_000) {
                probe("tasks").arr().firstOrNull { (it.str("title") ?: "").contains(deploying) && !it.obj().get("indeterminate").asBoolean && (it.str("text2") ?: "").startsWith("${a.serial}: ") }
            } else null
            if (stage != null) {
                probe("action", mapOf("id" to "ShowProcessWindow"))
                probe("paint", mapOf("window" to "frame", "path" to pic("8.6-progress")))
            }
            probe("action", mapOf("id" to "AutoJs6.Companion.Inspect", "target" to "projectView", "place" to "ProjectViewPopup"))
            val busy = waitFor(10_000) { probe("notifications").arr().firstOrNull { it.str("content") == t("companion.notify.busy") } }
            // The cancel reaches the task only while the dry run still runs; when it had already ended there is nothing to
            // stop (no cancel line, the result is the plan).
            val hit = probe("tasks", mapOf("cancel" to deploying)).arr().any { listOf("text", "text2", "title").any { k -> (it.str(k) ?: "").contains(deploying) } }
            // 1.2.0 (P10.5): the safe cancel, the task says it is stopping and keeps running to the last line of the command
            // line (not seen when the steps left had all begun and the line came at once). 1.1.0: stopped waiting.
            val stopping = if (events && hit) waitFor(10_000) { probe("tasks").arr().firstOrNull { it.str("title") == deploying && it.str("text") == t("companion.progress.cancelling.deploy") } } else null
            if (stopping != null) probe("paint", mapOf("window" to "frame", "path" to pic("8.6-stopping")))
            val noteText = if (events) t("companion.cancel.requested.deploy") else t("companion.cancel.note")
            val note = if (hit) waitFor(15_000) { logText().takeIf { it.contains(noteText.take(30)) } } else null
            val dry = t("companion.notify.dry", 1).take(10)
            val cancelled = t("companion.notify.deploy.cancelled", "@@", 0, 0, 0, 0).substringBefore("@@")
            val result = waitFor(120_000) { probe("notifications").arr().lastOrNull { n -> (n.str("content") ?: "").let { it.contains(dry) || (events && it.startsWith(cancelled)) } } }
            report.note("8.6 command line $cliVersion; first sample: ${task?.str("text")} indeterminate ${task?.obj()?.get("indeterminate")}; progress: ${stage?.str("text")} / ${stage?.str("text2")} " +
                "fraction ${stage?.obj()?.get("fraction")}; cancel reached the task $hit; stopping ${stopping?.str("text")}; result ${result?.str("content")}")
            val progressOk = if (events) stage != null && (stage.str("text") ?: "") in endedTexts else task?.obj()?.get("indeterminate")?.asBoolean == true
            progressOk && busy != null && (note != null || !hit) && result != null ||
                throw AssertionError("task $task / progress $stage / busy $busy / cancel reached $hit, note ${note != null} / result $result")
        }
    }

    /** 8.8: the 6.8.0 device: a dry run fails there with the upgrade hint (nothing is changed on it). */
    private fun Driver.oldHost() {
        report.step("8.8", "AutoJs6 6.8.0: the device fails with 'upgrade AutoJs6'") {
            closeDialogs().takeIf { it.isNotEmpty() }?.let { report.note("8.8 closed dialogs left open: $it") }
            probe("clearNotifications")
            // The full pack as a dry run: the command line checks the AutoJs6 that stays before anything (read only, so a
            // dry run tells it too); valid-minimal has no part to deploy, and the dialog refuses that.
            probe("projectView", mapOf("select" to full))
            Thread.sleep(800)
            probe("action", mapOf("id" to "AutoJs6.Companion.Deploy", "target" to "projectView", "place" to "ProjectViewPopup"))
            val devTitle = t("companion.devices.title")
            checkOnly("dialog:$devTitle", b.serial)
            probe("closeDialog", mapOf("window" to "dialog:$devTitle", "ok" to true))
            val title = dialogTitle(t("companion.deploy.title", ""), devTitle)
            probeUntil(30_000, "texts", mapOf("window" to "dialog:$title")) { r -> r.texts().any { it == t("companion.deploy.ok") } }
            probe("click", mapOf("window" to "dialog:$title", "text" to t("companion.deploy.dry.run")))
            val n = waitFor(180_000) {
                probe("notifications").arr().lastOrNull { r ->
                    val content = r.str("content") ?: ""
                    content.startsWith(t("companion.notify.dry", 1).take(12)) || content.startsWith(t("companion.notify.deploy.failed", 0, 0, 1).take(16)) ||
                        content.contains(t("companion.notify.failed", "X", "").substringAfter("X").take(8))
                }
            }
            // The console shows the report after a short buffering delay (as in 8.4).
            val hint = t("companion.deploy.host.upgrade").take(30)
            val log = waitFor(10_000) { logText().takeIf { it.contains(hint) } } ?: logText()
            probe("paint", mapOf("window" to "frame", "path" to pic("8.8-old-host")))
            report.note("8.8 notification: ${n?.str("type")} ${n?.str("content")}")
            log.contains(hint) || throw AssertionError("log ${log.takeLast(800)} / notification $n")
        }
    }

    /**
     * Checks two catalog plugins, hides both with the filter, then shows them again. Leave only Pinyin4j checked for
     * the pack made by 8.7. Paint the normal, folded dialog while the two checks and the selected plugin are visible.
     */
    private fun Driver.checkCatalog(window: String) {
        val target = mapOf("window" to window)
        fun rows() = probe("checkList", target).arr().toList()
        fun filter(text: String) = probe("setField", target + mapOf("index" to 0, "text" to text))
        fun toggle(name: String) = probe("checkList", target + ("toggle" to "($name "))
        val total = rows().size
        filter("pinyin")
        val matches = rows()
        check(total > 20 && matches.size in 2 until total) { "Catalog has $total entries, filter returned ${matches.size}" }
        toggle("pinyin")
        toggle("pinyin4j")
        val checked = rows().filter { it.obj().get("checked").asBoolean }.mapNotNull { it.str("t") }.toSet()
        val count = t("companion.make.plugins.count", 2, total)
        val details = probe("texts", target).texts()
        check(checked.size == 2 && count in details && details.any { "io.github.supermonster003.autojs6.plugin.pinyin4j" in it }) { "Checked $checked, expected '$count' and the Pinyin4j facts" }
        probe("paint", target + ("path" to pic("8.7-make-list")))
        filter("")
        check(probe("texts", target).texts().any { "io.github.supermonster003.autojs6.plugin.pinyin4j" in it }) { "Clearing the filter moved the selection away from Pinyin4j" }
        probe("paint", target + ("path" to pic("8.7-make-list-restored")))
        filter("no-such-p10-plugin")
        check(rows().isEmpty() && count in probe("texts", target).texts()) { "Filtering hid the checked count" }
        filter("")
        val restored = rows()
        check(restored.size == total && restored.filter { it.obj().get("checked").asBoolean }.mapNotNull { it.str("t") }.toSet() == checked) { "Clearing the filter lost a check" }
        toggle("pinyin")
        check(t("companion.make.plugins.count", 1, total) in probe("texts", target).texts()) { "Unchecking Pinyin did not update the count" }
        report.note("8.7 list: $total plugins, ${matches.size} after filtering, both checks restored, then one left for the pack")
    }

    /**
     * 8.7: Make: options collapsed, the plugins on top, saving over an existing file asks first, then an inspect runs. With
     * the command line 1.2.0 (P10.1, P10.3) the plugins are a list of the official index: the filter narrows it, Pinyin4j is
     * checked in it (the count and the facts of the selected plugin follow); with 1.1.0 the name is typed with its comment.
     */
    private fun Driver.make() {
        val title = t("companion.make.title")
        val target = project.resolve("e4-made.aj6pack").also { Files.writeString(it, "old") }
        report.step("8.7", "Make dialog: Options collapsed, the plugins (1.2.0: the list of the official index, filter, count, facts; 1.1.0: typed, with the comment); saving over a file asks; the pack is made and inspected") {
            closeDialogs().takeIf { it.isNotEmpty() }?.let { report.note("8.7 closed dialogs left open: $it") }
            probe("clearNotifications")
            probe("action", mapOf("id" to "AutoJs6.Companion.Make", "target" to "editor"))
            val texts = probeUntil(60_000, "texts", mapOf("window" to "dialog:$title")) { r -> r.texts().any { it == t("companion.make.ok") } }.texts()
            probe("paint", mapOf("window" to "dialog:$title", "path" to pic("8.7-make")))
            val listed = texts.any { it == t("companion.make.plugins.more") }
            check(listed == cliEvents) { "Command line $cliVersion, catalog shown: $listed" }
            // Folded: the plugins on top (the list and "Other plugins", or the names and their comment), the other options under "Options".
            val pluginsOnTop = if (listed) texts.any { it.startsWith(t("companion.make.plugins.more.comment").take(20)) } else texts.any { it.startsWith(t("companion.make.plugins.comment").take(20)) }
            val collapsed = texts.contains(t("companion.deploy.options")) && texts.none { it == t("companion.make.abis") } && pluginsOnTop
            if (listed) checkCatalog("dialog:$title")
            probe("expandGroups", mapOf("window" to "dialog:$title", "text" to t("companion.deploy.options")))
            Thread.sleep(800)
            val expanded = probe("texts", mapOf("window" to "dialog:$title")).texts()
            probe("paint", mapOf("window" to "dialog:$title", "path" to pic("8.7-make-options")))
            val items = listOf("abis", "settings.file", "permissions", "files.dir", "host.apk", "name.label").filter { key -> t("companion.make.$key") !in expanded }
            report.note("8.7 collapsed $collapsed; missing after expanding: $items; plugin list $listed")
            if (!listed) {
                probe("setField", mapOf("window" to "dialog:$title", "index" to 0, "text" to "pinyin4j"))
            }
            runCatching { probe("check", mapOf("window" to "dialog:$title", "text" to t("companion.make.manifest.only"), "selected" to true)) }
            probe("click", mapOf("window" to "dialog:$title", "text" to t("companion.make.ok")))
            waitFor(15_000) { probe("windows").arr().firstOrNull { (it.str("title") ?: "").contains(t("companion.make.save.title")) } }
            probe("setField", mapOf("window" to "dialog", "index" to 0, "text" to target.toString()))
            Thread.sleep(600)
            probe("click", mapOf("window" to "dialog", "text" to "OK"))
            val replace = waitFor(10_000) { probe("windows").arr().firstOrNull { it.obj().get("modal")?.takeIf { m -> !m.isJsonNull }?.asBoolean == true }?.let { probe("texts", mapOf("window" to "dialog")).texts() } }
            report.note("8.7 replace question: ${replace?.take(6)}")
            runCatching { probe("closeDialog", mapOf("window" to "dialog", "ok" to true)) }
            val made = waitFor(120_000) { probe("notifications").arr().lastOrNull { (it.str("content") ?: "").contains(t("companion.notify.make.done", "X").substringAfter("X").take(10)) } }
            val inspected = waitFor(90_000) { logText().takeIf { it.contains("> autojs6-companion inspect") && it.contains("e4-made") } }
            collapsed && items.isEmpty() && Files.size(target) > 3 && made != null && inspected != null ||
                throw AssertionError("collapsed $collapsed / missing $items / size ${Files.size(target)} / made $made / inspected ${inspected != null} / dialog ${texts.take(6)}")
        }
    }
}
