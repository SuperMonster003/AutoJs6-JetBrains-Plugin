package io.github.supermonster003.autojs6.jetbrains.e4

import com.google.gson.JsonElement
import com.intellij.driver.client.Driver
import org.junit.jupiter.api.Test
import java.awt.event.InputEvent
import java.awt.event.KeyEvent

/**
 * E4 section 4 (run, stop, log; P3) and the interface items of section 3 (P2): two devices, `-Pe4.serial` (6.8.1, a
 * debuggable host with script.lifecycle (P7.4), by default the XQ-AT72) and `-Pe4.serial2` (6.8.0, BH900DK9EL). Pictures go to out/run-<lang>/ for review.
 */
class RunUiTest {
    private val lang = E4.language
    private val t = E4Bundle(lang)
    private val report = E4Report("run-$lang-${E4.ideInfo().let { "${it.productCode}-${it.buildNumber}" }}")
    private val pictures = E4.out.resolve("run-$lang")
    private val a = E4Device(System.getProperty("e4.serial") ?: "QV710AF65F")
    private val b = E4Device(System.getProperty("e4.serial2") ?: "BH900DK9EL")
    private val marker = "E4RUN" + System.currentTimeMillis().toString(36).takeLast(5)

    private val project = e4Project("e4-run", mapOf(
        "main.js" to "console.log('$marker main start');\nfor (let i = 0; i < 600; i++) {\n    console.log('$marker main ' + i);\n    sleep(250);\n}\n",
        "short.js" to "console.verbose('$marker lv verbose');\nconsole.log('$marker lv debug');\nconsole.info('$marker lv info');\nconsole.warn('$marker lv warn');\nconsole.error('$marker lv error');\nsleep(1500);\n",
        "err.js" to "console.log('$marker err start');\nlet n = 1;\nundefinedFunctionE4(n);\n",
        "lib/util.js" to "module.exports = 1;\n",
        "target.js" to "console.log('$marker target');\n",
    ))
    private val nodeProject = e4Project("e4-node", mapOf("package.json" to "{\"name\": \"e4-node\", \"version\": \"1.0.0\"}\n", "index.js" to "console.log('node');\n")).also {
        it.resolve("project.json").toFile().delete()
        it.resolve("main.js").toFile().delete()
    }

    private fun pic(name: String) = pictures.resolve("$name.png").toString()

    /** The device names as tabs, the device list and the target selector show them (the connection name adds the way). */
    private var shortA = ""
    private var shortB = ""

    @Test
    fun run() {
        java.nio.file.Files.write(project.resolve("data.bin"), ByteArray(64) { (it * 7).toByte() })
        report.note("IDE ${E4.ideInfo().fullName} ${E4.ideInfo().version}, language $lang, devices ${a.model} ${a.hostVersion} (${a.hostVersionCode}) / ${b.model} ${b.hostVersion} (${b.hostVersionCode})")
        val originalA = a.originalState()
        val originalB = b.originalState()
        report.check("4.0", "device A server mode on", a.serverOn(discovery = true)?.contains("listening=true") == true)
        report.check("4.0", "device B server mode on", b.serverOn(discovery = originalB?.contains("discovery=true") != false)?.contains("listening=true") == true)

        val context = E4.context("e4-run", project)
        val problems = E4.session(context) {
            waitSmart()
            probe("expireNotifications")
            probe("clearNotifications")
            probe("scriptEvents")
            plainNodeFile()
            noDevice()
            val nameA = connectAdb(a.serial, 1)
            report.check("3.7", "device A connected over ADB", nameA != null, nameA)
            offlineConfiguration()
            singleDevicePicker()
            val nameB = connectAdb(b.serial, 2)
            report.check("3.7", "device B connected over ADB", nameB != null, nameB)
            if (nameA == null || nameB == null) return@session
            shortA = devices().first { it.str("name") == nameA }.str("deviceName")!!
            shortB = devices().first { it.str("name") == nameB }.str("deviceName")!!
            for (d in devices()) report.note("features of ${d.str("deviceName")}: shared ${d.obj().get("features")}, device ${d.obj().get("deviceFeatures")}")
            devicesView(shortA, shortB)
            entries()
            targetSelector(shortA, shortB)
            unsavedRun()
            picker(shortA, shortB)
            configurations()
            gutter()
            sessions(shortA, shortB)
            log(shortA, shortB)
            disconnect(shortA, shortB)
            qrCode()
            clientMode(shortA)
            serverLan()
        }
        report.check("4.0", "no plugin warning or error in idea.log", problems.isEmpty(), problems.take(5))
        a.clientStop(normally = originalA?.contains("clientNormally=true") != false)
        a.removeReverse(PORT)
        originalA?.let { report.check("4.0", "device A left as found", a.restore(it) == it) }
        originalB?.let { report.check("4.0", "device B left as found", b.restore(it) == it) }
        a.cleanup()
        b.cleanup()
        report.assertAll()
    }

    /**
     * 4.7 (Q66 = A): the AutoJs6 run icon also shows for scripts outside AutoJs6 projects once a device is connected or the
     * project has AutoJs6 configurations, so a plain Node.js file is checked first, before either exists.
     */
    private fun Driver.plainNodeFile() {
        report.step("4.7", "a plain Node.js file (no project.json): no AutoJs6 icon, the editor menu runs it with Node.js") {
            probe("openFile", mapOf("path" to nodeProject.resolve("index.js")))
            Thread.sleep(3000)
            val m = probe("lineMarkers").arr().map { "${it.str("tooltip")} ${it.obj().get("actions")}" }
            val menu = probe("menu", mapOf("group" to "EditorPopupMenu", "place" to "EditorPopup", "target" to "editor")).arr()[0].arr().mapNotNull { it.str("text") }
            val runs = menu.filter { it.contains("'index.js'") }
            report.note("4.7 Node.js file: markers $m, editor menu runs $runs")
            probe("closeEditors")
            if (runs.isEmpty()) report.note("4.7 no Node.js run item in this IDE (Node.js support not active), checked in WebStorm")
            m.none { it.contains("AutoJs6") } && menu.none { it.contains("AutoJs6") && it.startsWith("Run") } || throw AssertionError("markers $m / menu $menu")
        }
    }

    /** 4.15 / 4.16: running without devices, and a run configuration whose device is not connected. */
    private fun Driver.noDevice() {
        probe("openFile", mapOf("path" to project.resolve("main.js")))
        report.step("4.15", "Run without devices: connect popup next to the button and a warning with Connect Device...") {
            probe("clearNotifications")
            // The toolbar button itself (enabled with a script open even without devices), so that the popup shows next to it.
            val run = t("action.AutoJs6.RunScript.text")
            val button = waitFor(10_000) { probe("texts", mapOf("window" to "frame")).arr().firstOrNull { it.str("k") == "actionButton" && it.str("t") == run && it.obj().get("enabled").asBoolean } }
            if (button != null) probe("click", mapOf("window" to "frame", "text" to run)) else probe("action", mapOf("id" to "AutoJs6.RunScript", "target" to "editor"))
            report.note("4.15 toolbar Run button enabled without devices: ${button != null}")
            val popup = probeUntil(10_000, "texts", mapOf("window" to "popup")) { it.texts().any { s -> s.contains(t.menu("action.AutoJs6.ConnectAdb.text")) } }.texts()
            val n = probeUntil(10_000, "notifications") { it.arr().any { x -> x.str("title") == t("run.guide.title") } }.arr()
                .last { it.str("title") == t("run.guide.title") }
            probe("paint", mapOf("window" to "frame", "path" to pic("4.15-no-device")))
            probe("closePopups")
            val actions = n.obj().getAsJsonArray("actions").map { it.asString }
            popup.any { it.contains(t.menu("action.AutoJs6.ConnectAdb.text")) } && n.str("type") == "WARNING" &&
                n.str("content") == t("run.guide.no.device") && actions == listOf(t.plugin("action.AutoJs6.ConnectDevice.text")) ||
                throw AssertionError("popup $popup / notification $n")
        }
    }

    /** 4.16: a configuration whose device is not connected (another one is). */
    private fun Driver.offlineConfiguration() {
        report.step("4.16", "configuration with a device that is not connected: notification names device and configuration, no session") {
            probe("clearNotifications")
            val before = probe("runContents").arr().size()
            probe("runConfig", mapOf("name" to "E4 offline", "path" to project.resolve("main.js"), "target" to "device", "deviceId" to "e4-offline-id", "deviceName" to "E4 Phone", "run" to true))
            val n = probeUntil(10_000, "notifications") { it.arr().any { x -> x.str("content")?.contains("E4 Phone") == true } }.arr()
                .lastOrNull { it.str("content")?.contains("E4 Phone") == true }
            Thread.sleep(1500)
            val after = probe("runContents").arr().size()
            n?.str("content") == t("run.guide.device.missing", "E4 Phone", "E4 offline") && after == before || throw AssertionError("notification $n, run contents $before -> $after")
        }
    }

    /** 4.4 with one device: Run on AutoJs6 Devices... runs at once. */
    private fun Driver.singleDevicePicker() {
        report.step("4.4", "one device: Run on AutoJs6 Devices... runs without a dialog") {
            probe("openFile", mapOf("path" to project.resolve("short.js")))
            val before = probe("runContents").arr().size()
            probe("action", mapOf("id" to "AutoJs6.RunScriptOnDevice", "target" to "editor"))
            val after = waitFor(15_000) { probe("runContents").arr().size().takeIf { it > before } }
            val logged = waitFor(10_000) { probe("consoles", mapOf("window" to "tw:AutoJs6 Log")).arr().any { (it.str("text") ?: "").contains("$marker lv error") }.takeIf { it } }
            val windows = probe("windows").arr().map { "${it.str("class")?.substringAfterLast('.')}(${it.str("title")})" }
            (after != null || logged == true) && windows.none { it.contains(t("run.picker.title.run")) } || throw AssertionError("run contents $before -> $after, logged $logged, windows $windows")
        }
    }

    /** 3.7: status bar, the device list of the AutoJs6 tool window and its context menu. */
    private fun Driver.devicesView(nameA: String, nameB: String) {
        report.step("3.7", "status bar shows two devices") {
            probeUntil(10_000, "texts", mapOf("window" to "statusBar")) { statusBarText() == t("connection.statusbar.count", 2) }
            statusBarText() == t("connection.statusbar.count", 2) || throw AssertionError(statusBarText())
        }
        report.step("3.7", "AutoJs6 tool window lists both devices; their context menu has Disconnect") {
            probe("showToolWindow", mapOf("id" to "AutoJs6"))
            val rows = probeUntil(10_000, "texts", mapOf("window" to "tw:AutoJs6")) { r -> r.texts().any { it.contains(nameA) } && r.texts().any { it.contains(nameB) } }.texts()
            val menu = probe("contextMenu", mapOf("window" to "deviceList", "text" to nameA, "paint" to pic("3.7-devices"))).arr().mapNotNull { it.str("text") }
            report.note("3.7 data context of the device list: ${probe("dataContext", mapOf("window" to "deviceList"))}")
            report.note("3.7 device menu: $menu")
            rows.any { it.contains(nameA) } && rows.any { it.contains(nameB) } && t.menu("action.AutoJs6.DisconnectDevice.text") in menu || throw AssertionError("rows $rows / menu $menu")
        }
    }

    /** 4.1 / 4.2: the AutoJs6 submenus, the Tools menu and the toolbar buttons. */
    private fun Driver.entries() {
        val seven = listOf("RunScript", "RunScriptOnDevice", "RerunScript", "StopScript", "StopAllScripts", "SaveToDevice", "SaveToSpecificDevice")
            .map { t.menu("action.AutoJs6.$it.text") }
        val submenu = t.menu("group.AutoJs6.ToolsMenu.text")
        fun items(result: JsonElement): List<String> = result.arr().last().arr().mapNotNull { it.str("text") }
        report.step("4.1", "editor context menu: AutoJs6 submenu with the seven run items") {
            probe("openFile", mapOf("path" to project.resolve("main.js")))
            val got = items(probe("menu", mapOf("group" to "EditorPopupMenu", "place" to "EditorPopup", "target" to "editor", "expand" to submenu, "paint" to pic("4.1-editor-menu"))))
            got.containsAll(seven) || throw AssertionError(got)
        }
        report.step("4.1", "Project view context menu of a script: the same seven items") {
            probe("tree", mapOf("window" to "projectView", "text" to "main.js", "select" to true))
            val got = items(probe("menu", mapOf("group" to "ProjectViewPopupMenu", "place" to "ProjectViewPopup", "target" to "projectView", "expand" to submenu)))
            got.containsAll(seven) || throw AssertionError(got)
        }
        // Stop All Scripts does not depend on the selection, and the project actions share the submenu (P4).
        val fileItems = seven.filter { it != t.menu("action.AutoJs6.StopAllScripts.text") }
        for ((what, name) in listOf("folder" to "lib", "binary file" to "data.bin")) {
            report.step("4.1", "Project view context menu of a $what: no run items for the selection") {
                probe("tree", mapOf("window" to "projectView", "text" to name, "select" to true))
                val top = probe("menu", mapOf("group" to "ProjectViewPopupMenu", "place" to "ProjectViewPopup", "target" to "projectView")).arr()[0].arr()
                val sub = top.firstOrNull { it.str("text") == submenu }
                val got = if (sub == null) emptyList() else items(probe("menu", mapOf("group" to "ProjectViewPopupMenu", "place" to "ProjectViewPopup", "target" to "projectView", "expand" to submenu)))
                report.note("4.1 $what: AutoJs6 submenu ${if (sub == null) "hidden" else "shown with $got"}")
                got.none { it in fileItems } || throw AssertionError(got)
            }
        }
        report.step("4.2", "Tools > AutoJs6 has the seven run items") {
            probe("openFile", mapOf("path" to project.resolve("main.js")))
            // The AutoJs6 group of the Tools menu (AutoJs6.ToolsMenu, added to ToolsMenu by the descriptor) as the menu shows it.
            val got = probe("menu", mapOf("group" to "AutoJs6.ToolsMenu", "place" to "MainMenu", "target" to "editor", "paint" to pic("4.2-tools-menu"))).arr()[0].arr().mapNotNull { it.str("text") }
            got.containsAll(seven) || throw AssertionError(got)
        }
        val buttons = listOf("RunScript", "StopScript", "SaveToDevice").map { t("action.AutoJs6.$it.text") }
        fun toolbar(): Map<String, Boolean> = probe("texts", mapOf("window" to "frame")).arr()
            .filter { it.str("k") == "actionButton" && it.str("t") in buttons }
            .associate { it.str("t")!! to it.obj().get("enabled").asBoolean }
        report.step("4.2", "main toolbar: Run / Stop / Save enabled with a script open") {
            val got = waitFor(10_000) { toolbar().takeIf { it.size == 3 && it.getValue(buttons[0]) } } ?: toolbar()
            probe("paint", mapOf("window" to "frame", "path" to pic("4.2-toolbar")))
            got.size == 3 && got.getValue(buttons[0]) && got.getValue(buttons[2]) || throw AssertionError(got)
        }
        report.step("4.2", "main toolbar: buttons greyed out without a script") {
            probe("closeEditors")
            probe("tree", mapOf("window" to "projectView", "text" to "lib", "select" to true))
            val got = waitFor(10_000) { toolbar().takeIf { it.size == 3 && it.values.none { v -> v } } } ?: toolbar()
            got.size == 3 && got.values.none { it } || throw AssertionError(got)
        }
    }

    /** 3.8: the target selector with two devices, and that a run then goes to the selected device only. */
    private fun Driver.targetSelector(nameA: String, nameB: String) {
        report.step("3.8", "target selector lists All devices and each device; choosing one runs only there") {
            probe("openFile", mapOf("path" to project.resolve("target.js")))
            val items = selectTarget(nameA)
            val label = selectedTarget()
            val popupOpen = runCatching { probe("texts", mapOf("window" to "popup")).texts().any { it.contains(nameB) } }.getOrDefault(false)
            runFromContext(project.resolve("target.js"))
            val content = waitFor(15_000) { lastSession("target.js")?.takeIf { it.obj().getAsJsonArray("texts").texts().any { s -> s.contains(nameA) } } }
            val texts = content?.obj()?.getAsJsonArray("texts")?.texts() ?: emptyList()
            probe("target")
            report.note("3.8 selector items: ${items.filter { it.isNotBlank() }}")
            !popupOpen && items.any { it.startsWith(t("connection.target.all", 2)) } && items.any { it.contains(nameB) } &&
                label?.startsWith(nameA) == true && texts.contains(t("run.status.header", "target.js", 1)) && texts.none { it.contains(nameB) } ||
                throw AssertionError("selector '$label', popup still open $popupOpen, session $texts")
        }
    }

    /** The text of the target selector's combo button: All devices (n), a device name, or Connect device... */
    private fun Driver.selectedTarget(): String? {
        val all = t("connection.target.all", 0).substringBefore("(").trim()
        val names = devices().flatMap { listOfNotNull(it.str("deviceName"), it.str("name")) }
        return probe("texts", mapOf("window" to "frame")).arr()
            .firstOrNull { it.str("k") == "button" && (it.str("t") ?: "").let { s -> s.startsWith(all) || names.any { n -> s.startsWith(n) } } }?.str("t")
    }

    /** Opens the target selector and picks the item containing [choice]; returns the items it listed. */
    private fun Driver.selectTarget(choice: String): List<String> {
        val current = selectedTarget() ?: throw AssertionError("no target selector button")
        probe("click", mapOf("window" to "frame", "text" to current))
        val items = probeUntil(10_000, "texts", mapOf("window" to "popup")) { it.texts().any { s -> s.contains(choice) } }.texts()
        probe("paint", mapOf("window" to "frame", "path" to pic("3.8-target-${choice.replace(Regex("[^A-Za-z0-9]+"), "_")}")))
        probe("selectItem", mapOf("window" to "popup", "text" to choice, "enter" to true))
        Thread.sleep(800)
        return items
    }

    /** 4.3: running a modified, unsaved editor sends the editor text; the file stays unsaved. */
    private fun Driver.unsavedRun() {
        report.step("4.3", "unsaved editor text runs; the file stays modified") {
            probe("openFile", mapOf("path" to project.resolve("short.js")))
            val original = probe("editor").str("text")!!
            probe("setText", mapOf("text" to "console.log('$marker unsaved edit');\n"))
            probe("action", mapOf("id" to "AutoJs6.RunScript", "target" to "editor"))
            probe("showToolWindow", mapOf("id" to "AutoJs6 Log"))
            val seen = waitFor(15_000) { probe("consoles", mapOf("window" to "tw:AutoJs6 Log")).arr().any { (it.str("text") ?: "").contains("$marker unsaved edit") } }
            val modified = probe("editor").obj().get("modified").asBoolean
            probe("setText", mapOf("text" to original))
            probe("saveAll")
            seen == true && modified || throw AssertionError("log line $seen, modified $modified")
        }
    }

    /** 4.4 with two devices: the device dialog, with the target of the selector checked. */
    private fun Driver.picker(nameA: String, nameB: String) {
        fun checks(): Map<String, Boolean> = probe("checkList", mapOf("window" to "dialog:${t("run.picker.title.run")}")).arr()
            .associate { it.str("t")!! to it.obj().get("checked").asBoolean }
        report.step("4.4", "two devices: Run on AutoJs6 Devices... asks, the selector's target (all) is checked") {
            probe("openFile", mapOf("path" to project.resolve("short.js")))
            probe("action", mapOf("id" to "AutoJs6.RunScriptOnDevice", "target" to "editor"))
            dialogTexts(t("run.picker.title.run"))
            val got = checks()
            probe("paint", mapOf("window" to "dialog:${t("run.picker.title.run")}", "path" to pic("4.4-picker-all")))
            probe("closeDialog", mapOf("window" to "dialog:${t("run.picker.title.run")}"))
            got.filterKeys { it.contains(nameA) || it.contains(nameB) }.values.let { v -> v.size == 2 && v.all { it } } || throw AssertionError(got)
        }
        report.step("4.4", "two devices: with device A as the target only A is checked") {
            probe("target", mapOf("deviceName" to nameA))
            probe("action", mapOf("id" to "AutoJs6.RunScriptOnDevice", "target" to "editor"))
            dialogTexts(t("run.picker.title.run"))
            val got = checks()
            probe("closeDialog", mapOf("window" to "dialog:${t("run.picker.title.run")}"))
            probe("target")
            got.entries.firstOrNull { it.key.contains(nameA) }?.value == true && got.entries.firstOrNull { it.key.contains(nameB) }?.value == false || throw AssertionError(got)
        }
    }

    /** 4.5 / 4.6: configuration types and the editor of a configuration. */
    private fun Driver.configurations() {
        report.step("4.5", "configuration types AutoJs6 Script and AutoJs6 Project, with icons") {
            val types = probe("configTypes").arr().associate { it.str("name")!! to it.obj().get("icon").asBoolean }
            types[t("run.configuration.script.name")] == true && types[t("run.configuration.project.name")] == true || throw AssertionError(types)
        }
        report.step("4.6", "configuration editor: script field, three targets, the current target of Follow") {
            probe("runConfig", mapOf("name" to "E4 follow", "path" to project.resolve("main.js"), "target" to "follow"))
            probe("editConfigurations", mapOf("select" to "E4 follow"))
            val title = "Run/Debug Configurations"
            val texts = probeUntil(20_000, "texts", mapOf("window" to "dialog")) { r -> r.texts().any { it.contains(t("run.editor.target")) } }.texts()
            probe("paint", mapOf("window" to "dialog", "path" to pic("4.6-config-follow")))
            probe("closeDialog", mapOf("window" to "dialog"))
            val follow = t("run.editor.target.follow", t("connection.target.all", 2))
            report.note("4.6 follow text: ${texts.firstOrNull { it.startsWith(follow.substringBefore("(")) }}")
            listOf(t("run.editor.script"), follow, t("run.editor.target.device"), t("run.editor.target.ask")).all { it in texts } || throw AssertionError("$title: ${texts.filter { it.contains(":") || it.contains("(") }}")
        }
        report.step("4.6", "configuration editor: a device that is not connected shows as '<name> (not connected)'") {
            probe("editConfigurations", mapOf("select" to "E4 offline"))
            val texts = probeUntil(20_000, "texts", mapOf("window" to "dialog")) { r -> r.texts().any { it.contains(t("run.editor.target")) } }.texts()
            probe("paint", mapOf("window" to "dialog", "path" to pic("4.6-config-offline")))
            probe("closeDialog", mapOf("window" to "dialog"))
            texts.any { it.contains(t("run.editor.device.offline", "E4 Phone")) } || throw AssertionError(texts)
        }
    }

    /** 4.7 / 4.8: run icons in the gutter, Ctrl+Shift+F10. */
    private fun Driver.gutter() {
        fun markers(path: java.nio.file.Path): List<String> {
            probe("openFile", mapOf("path" to path))
            return (waitFor(20_000) { probe("lineMarkers").arr().takeIf { m -> m.any { it.obj().get("line").asInt == 1 } } } ?: probe("lineMarkers").arr())
                .filter { it.obj().get("line").asInt == 1 }.map { "${it.str("tooltip")} ${it.obj().get("actions")}" }
        }
        report.step("4.7", "run icon on line 1 of a script of the AutoJs6 project") {
            val m = markers(project.resolve("main.js"))
            probe("paint", mapOf("window" to "editor", "path" to pic("4.7-gutter-main")))
            m.any { it.contains("AutoJs6") } || throw AssertionError(m)
        }
        report.step("4.7", "run icon on line 1 of project.json") {
            val m = markers(project.resolve("project.json"))
            m.any { it.contains("AutoJs6") } || throw AssertionError(m)
        }
        report.step("4.8", "Ctrl+Shift+F10 in a script creates an AutoJs6 Script configuration and runs it") {
            probe("closePopups")
            probe("openFile", mapOf("path" to project.resolve("short.js")))
            val before = probe("runContents").arr().size()
            probe("key", mapOf("keyCode" to KeyEvent.VK_F10, "modifiers" to (InputEvent.CTRL_DOWN_MASK or InputEvent.SHIFT_DOWN_MASK), "target" to "editor"))
            val config = waitFor(15_000) { probe("configs").arr().firstOrNull { it.str("path")?.endsWith("short.js") == true && it.obj().get("selected").asBoolean } }
            val ran = waitFor(15_000) { lastSession("short.js") }
            // Lifecycle of the session (a 6.8.1 device that never reports the end leaves it "Running").
            val ended = waitFor(15_000) { lastSession("short.js")?.takeIf { it.obj().get("terminated").asBoolean } }
            report.note("4.8 session targets ${lastSession("short.js")?.obj()?.get("targets")}, ended ${ended != null}; script events ${probe("scriptEvents").arr().map { it.asString.take(220) }}")
            config?.str("type") == "AutoJs6Script" && ran != null || throw AssertionError("config $config, run contents $before -> $ran")
        }
    }

    /** Ctrl+Shift+F10 in the editor of [file]: the context configuration (Follow) is created or reused and run. */
    private fun Driver.runFromContext(file: java.nio.file.Path) {
        probe("closePopups")
        probe("openFile", mapOf("path" to file))
        probe("key", mapOf("keyCode" to KeyEvent.VK_F10, "modifiers" to (InputEvent.CTRL_DOWN_MASK or InputEvent.SHIFT_DOWN_MASK), "target" to "editor"))
        // The platform asks "Process '<name>' Is Running" when the previous session of the configuration has not ended;
        // the question would block every later step, so it is answered (Stop and Rerun) and noted.
        val question = waitFor(1_500) { runCatching { probe("texts", mapOf("window" to "dialog")).texts().firstOrNull { it.contains("Is Running") } }.getOrNull() }
        if (question != null) {
            report.note("run of ${file.fileName}: the platform asked '$question' (the previous session had not ended); answered Stop and Rerun")
            runCatching { probe("click", mapOf("window" to "dialog", "text" to "Stop and Rerun")) }
        }
    }

    /**
     * The last run session of the script [name]: its tab has the script's name, or the name of a configuration made for
     * it before (the context run reuses "E4 follow" for main.js); the header row names the script either way.
     */
    private fun Driver.lastSession(name: String): JsonElement? {
        val header = t("run.status.header", name, 0).substringBefore("0")
        return probe("runContents").arr().lastOrNull { it.str("name") == name || it.obj().getAsJsonArray("texts")?.texts()?.any { s -> s.startsWith(header) } == true }
    }

    /** The selected AutoJs6 Log tab's text: its beginning (system lines) and its end. */
    private fun Driver.consoleText(): String = probe("consoles", mapOf("window" to "tw:AutoJs6 Log")).arr().joinToString("\n") { "${it.str("head") ?: ""}\n${it.str("text") ?: ""}" }

    /** 4.9 - 4.11: the run session tab, Ctrl+F2 and Rerun, a failing script. */
    private fun Driver.sessions(nameA: String, nameB: String) {
        report.step("4.9", "session tab: a row per device with status and Open Log; 6.8.0 'Sent', 6.8.1 'Finished in N s'; editor keeps the focus") {
            runFromContext(project.resolve("short.js"))
            val finished = Regex(Regex.escape(t("run.status.finished.in", "X")).replace("X", "\\E[\\d.]+\\Q"))
            val s = waitFor(30_000) { lastSession("short.js")?.takeIf { x -> x.obj().getAsJsonArray("texts").texts().any { finished.matches(it) } } } ?: lastSession("short.js")
            val texts = s?.obj()?.getAsJsonArray("texts")?.texts() ?: emptyList()
            val focus = probe("focusOwner").obj().get("editor").asBoolean
            probe("showToolWindow", mapOf("id" to "Run"))
            probe("paint", mapOf("window" to "frame", "path" to pic("4.9-session")))
            val ok = texts.contains(t("run.status.header", "short.js", 2)) && texts.any { it.contains(nameA) } && texts.any { it.contains(nameB) } &&
                texts.count { it == t("run.status.open.log") } == 2 && texts.contains(t("run.status.sent")) && texts.any { finished.matches(it) } && focus
            ok || throw AssertionError("texts $texts, editor focus $focus")
        }
        report.step("4.10", "Ctrl+F2 stops a looping script ('Stopped'); Rerun stops and runs it again") {
            probe("target", mapOf("deviceName" to nameA))
            runFromContext(project.resolve("main.js"))
            waitFor(15_000) { lastSession("main.js")?.obj()?.getAsJsonArray("texts")?.texts()?.contains(t("run.status.running")) }
            probe("key", mapOf("keyCode" to KeyEvent.VK_F2, "modifiers" to InputEvent.CTRL_DOWN_MASK, "target" to "editor"))
            val stopped = waitFor(15_000) { lastSession("main.js")?.takeIf { it.obj().getAsJsonArray("texts").texts().contains(t("run.status.stopped")) } }
            probe("showToolWindow", mapOf("id" to "Run"))
            probe("paint", mapOf("window" to "frame", "path" to pic("4.10-stopped")))
            probe("click", mapOf("window" to "tw:Run", "text" to "Rerun", "contains" to true))
            val rerun = waitFor(15_000) { lastSession("main.js")?.takeIf { it.obj().getAsJsonArray("texts").texts().contains(t("run.status.running")) && it.obj().get("terminated")?.asBoolean == false } }
            probe("key", mapOf("keyCode" to KeyEvent.VK_F2, "modifiers" to InputEvent.CTRL_DOWN_MASK, "target" to "editor"))
            waitFor(15_000) { lastSession("main.js")?.takeIf { it.obj().getAsJsonArray("texts").texts().contains(t("run.status.stopped")) } }
            probe("target")
            stopped != null && rerun != null || throw AssertionError("stopped $stopped / rerun $rerun")
        }
        report.step("4.11", "a failing script: 'Failed: <error>', exit code 1") {
            probe("target", mapOf("deviceName" to nameA))
            runFromContext(project.resolve("err.js"))
            val failed = t("run.status.failed", "")
            val s = waitFor(20_000) { lastSession("err.js")?.takeIf { x -> x.obj().getAsJsonArray("texts").texts().any { it.startsWith(failed) } && x.obj().get("terminated").asBoolean } }
            probe("target")
            val texts = s?.obj()?.getAsJsonArray("texts")?.texts()
            probe("paint", mapOf("window" to "frame", "path" to pic("4.11-failed")))
            s?.obj()?.get("exitCode")?.asInt == 1 || throw AssertionError("session $texts, exit ${s?.obj()?.get("exitCode")}")
        }
    }

    /** 4.12 - 4.14: AutoJs6 Log tabs, colors, the level filter, Clear, links into local files. */
    private fun Driver.log(nameA: String, nameB: String) {
        probe("showToolWindow", mapOf("id" to "AutoJs6 Log"))
        report.step("4.12", "a tab per device, titled with the device name; 'Connected' system lines") {
            val tabs = probe("showToolWindow", mapOf("id" to "AutoJs6 Log")).obj().getAsJsonArray("contents").map { it.asString }
            probe("selectContent", mapOf("id" to "AutoJs6 Log", "name" to nameA))
            val text = consoleText()
            tabs.containsAll(listOf(nameA, nameB)) && text.contains(t("log.system.connected", nameA, a.hostVersion)) || throw AssertionError("tabs $tabs / ${text.lines().take(3)}")
        }
        report.step("4.13", "levels V / D / I / W / E in different colors") {
            probe("openFile", mapOf("path" to project.resolve("short.js")))
            probe("target", mapOf("deviceName" to nameA))
            probe("action", mapOf("id" to "AutoJs6.RunScript", "target" to "editor"))
            probe("selectContent", mapOf("id" to "AutoJs6 Log", "name" to nameA))
            val c = probeUntil(15_000, "consoles", mapOf("window" to "tw:AutoJs6 Log")) { r -> r.arr().any { (it.str("text") ?: "").contains("$marker lv error") } }.arr().first().obj()
            probe("target")
            val lines = c.get("text").asString.lines()
            val offset = c.get("lines").asInt - lines.size
            val colors = listOf("verbose", "debug", "info", "warn", "error").map { level ->
                val i = lines.indexOfLast { it.contains("$marker lv $level") }
                c.getAsJsonObject("colors").get((i + offset + 1).toString())?.toString() ?: "none"
            }
            probe("paint", mapOf("window" to "frame", "path" to pic("4.13-levels")))
            report.note("4.13 colors (V D I W E): $colors")
            colors.toSet().size >= 4 || throw AssertionError(colors)
        }
        report.step("4.13", "level filter Warn hides lower levels in every device tab, keeps system lines; Stop All in the toolbar") {
            val toolbar = probe("texts", mapOf("window" to "tw:AutoJs6 Log")).arr().filter { it.str("k") == "actionButton" }.mapNotNull { it.str("t") }
            probe("click", mapOf("window" to "tw:AutoJs6 Log", "text" to t("log.filter.level.current", t("log.level.verbose"))))
            probeUntil(10_000, "texts", mapOf("window" to "popup")) { it.texts().any { s -> s.contains(t("log.level.warn")) } }
            probe("selectItem", mapOf("window" to "popup", "text" to t("log.level.warn"), "enter" to true))
            // The console clears and prints the kept entries again on its next flush.
            val shown = waitFor(8_000) { consoleText().takeIf { !it.contains("$marker lv info") } } ?: consoleText()
            probe("selectContent", mapOf("id" to "AutoJs6 Log", "name" to nameB))
            val shownB = waitFor(8_000) { consoleText().takeIf { !it.contains("$marker lv info") && !it.contains("$marker lv debug") } } ?: consoleText()
            probe("selectContent", mapOf("id" to "AutoJs6 Log", "name" to nameA))
            probe("paint", mapOf("window" to "frame", "path" to pic("4.13-filter-warn")))
            probe("click", mapOf("window" to "tw:AutoJs6 Log", "text" to t("log.filter.level.current", t("log.level.warn"))))
            probeUntil(10_000, "texts", mapOf("window" to "popup")) { it.texts().any { s -> s.contains(t("log.level.verbose")) } }
            probe("selectItem", mapOf("window" to "popup", "text" to t("log.level.verbose"), "enter" to true))
            report.note("4.13 log toolbar (top to bottom): $toolbar (Q96: the checklist says Stop All first)")
            val ok = t("action.AutoJs6.StopAllScripts.text") in toolbar && shown.contains("$marker lv warn") && !shown.contains("$marker lv info") &&
                shown.contains(t("log.system.connected", nameA, a.hostVersion)) && !shownB.contains("$marker lv info") && !shownB.contains("$marker lv debug")
            ok || throw AssertionError("toolbar $toolbar / A shows info ${shown.contains("$marker lv info")} warn ${shown.contains("$marker lv warn")} / B shows info ${shownB.contains("$marker lv info")}")
        }
        report.step("4.14", "error lines link to the local file; a click opens it at the line") {
            probe("selectContent", mapOf("id" to "AutoJs6 Log", "name" to nameA))
            // After the level filter the console printed everything again; its filters add the links in the background.
            fun allLinks() = probe("consoles", mapOf("window" to "tw:AutoJs6 Log")).arr().flatMap { c -> c.obj().getAsJsonArray("links").toList() }
            val linkObjects = waitFor(10_000) { allLinks().takeIf { l -> l.any { (it.str("text") ?: "").contains("err.js") } } } ?: allLinks()
            val links = linkObjects.map { it.str("text") ?: "" }
            report.note("4.14 links: ${linkObjects.map { "${it.str("text")} (${it.str("info")?.substringAfterLast('.')})" }.distinct().take(12)}")
            if (links.any { it.contains("err.js") }) probe("clickLink", mapOf("contains" to "err.js"))
            val editor = waitFor(10_000) { probe("editor").takeIf { it.str("file")?.endsWith("err.js") == true } }
            links.any { it.contains("err.js") } && editor?.obj()?.get("caretLine")?.asInt == 3 || throw AssertionError("links $links / editor ${editor?.str("file")}:${editor?.obj()?.get("caretLine")} / log ${consoleText().takeLast(400)}")
        }
        report.step("4.13", "Clear empties the device tab") {
            probe("selectContent", mapOf("id" to "AutoJs6 Log", "name" to nameB))
            probe("click", mapOf("window" to "tw:AutoJs6 Log", "text" to t("log.action.clear")))
            Thread.sleep(800)
            val text = probe("consoles", mapOf("window" to "tw:AutoJs6 Log")).arr().joinToString("") { it.str("text") ?: "" }
            text.isBlank() || throw AssertionError(text.take(200))
        }
    }

    /** 3.7 / 3.8 / 4.12: disconnecting one device from its context menu. */
    private fun Driver.disconnect(nameA: String, nameB: String) {
        probe("action", mapOf("id" to "AutoJs6.StopAllScripts", "target" to "frame"))
        report.step("3.8", "with device B as the target, disconnecting B returns the selector to All devices") {
            probe("target", mapOf("deviceName" to nameB))
            waitFor(5_000) { selectedTarget()?.takeIf { it.startsWith(nameB) } }
            probe("showToolWindow", mapOf("id" to "AutoJs6"))
            probe("contextMenu", mapOf("window" to "deviceList", "text" to nameB, "click" to t.menu("action.AutoJs6.DisconnectDevice.text")))
            val bar = waitFor(5_000) { statusBarText()?.takeIf { it == t("connection.statusbar.count", 1) } }
            val label = waitFor(3_000) { selectedTarget()?.takeIf { it == t("connection.target.all", 1) } } ?: selectedTarget()
            report.note("3.8 left connected: ${devices().map { it.str("deviceName") }}")
            report.check("3.7", "Disconnect from the device menu: the status bar shows one device at once", bar != null, statusBarText())
            label == t("connection.target.all", 1) || throw AssertionError("selector '$label'")
        }
        report.step("4.12", "the log tab of B gets '(disconnected)' and a 'Disconnected' line") {
            val tabs = probe("showToolWindow", mapOf("id" to "AutoJs6 Log")).obj().getAsJsonArray("contents").map { it.asString }
            probe("selectContent", mapOf("id" to "AutoJs6 Log", "name" to t("log.tab.disconnected", nameB)))
            val text = consoleText()
            tabs.contains(t("log.tab.disconnected", nameB)) && text.contains(t("log.system.disconnected", nameB, "")) || throw AssertionError("tabs $tabs / ${text.takeLast(300)}")
        }
        report.step("3.7", "a device disconnected explicitly does not reconnect (10 s)") {
            Thread.sleep(10_000)
            devices().size == 1 && statusBarText() == t("connection.statusbar.count", 1) || throw AssertionError("${devices().map { it.str("name") }} / ${statusBarText()}")
        }
    }

    /** 3.2: the QR code dialog (its contents and switching the network); scanning it is the maintainer's. */
    private fun Driver.qrCode() {
        report.step("3.2", "QR code dialog: steps, network, address; switching the network changes the address") {
            probe("action", mapOf("id" to "AutoJs6.ShowQrCode"))
            val texts = dialogTexts(t("connection.qr.title"))
            val combos = probe("combo", mapOf("window" to "dialog:${t("connection.qr.title")}", "combo" to 0)).obj()
            val networks = combos.getAsJsonArray("items").map { it.asString }
            val address1 = probe("texts", mapOf("window" to "dialog:${t("connection.qr.title")}")).arr().filter { it.str("k") == "field" }.mapNotNull { it.str("t") }
            var address2 = address1
            if (networks.size > 1) {
                probe("combo", mapOf("window" to "dialog:${t("connection.qr.title")}", "combo" to 0, "index" to 1))
                Thread.sleep(800)
                address2 = probe("texts", mapOf("window" to "dialog:${t("connection.qr.title")}")).arr().filter { it.str("k") == "field" }.mapNotNull { it.str("t") }
                probe("combo", mapOf("window" to "dialog:${t("connection.qr.title")}", "combo" to 0, "index" to 0))
            }
            probe("paint", mapOf("window" to "dialog:${t("connection.qr.title")}", "path" to pic("3.2-qr")))
            probe("closeDialog", mapOf("window" to "dialog:${t("connection.qr.title")}"))
            report.note("3.2 networks: ${networks.size} (${networks.joinToString { it.substringBefore(' ') }})")
            texts.any { it.replace(Regex(" +"), " ").contains(t("connection.qr.steps", PORT).replace(Regex(" +"), " ")) } && networks.isNotEmpty() && (networks.size == 1 || address1 != address2) ||
                throw AssertionError("texts $texts / networks $networks / $address1 -> $address2")
        }
    }

    /**
     * 3.3: device A in client mode through `adb reverse` (the PC's inbound firewall blocks the LAN way, see 3.5): the IDE
     * asks with the device name and address, Allow and Remember trusts it, Manage Trusted Devices shows and removes it.
     */
    private fun Driver.clientMode(nameA: String) {
        probe("action", mapOf("id" to "AutoJs6.DisconnectAll"))
        waitFor(10_000) { devices().isEmpty() }
        a.serverOff(normally = true, discovery = true)
        a.reverse(PORT)
        report.step("3.3", "unknown device in client mode: the IDE asks with the device name and address") {
            probe("clearNotifications")
            a.clientStart("127.0.0.1:$PORT")
            val n = probeUntil(20_000, "notifications") { it.arr().any { x -> x.str("title") == t("connection.pairing.title") } }.arr()
                .lastOrNull { it.str("title") == t("connection.pairing.title") }
            probe("paint", mapOf("window" to "frame", "path" to pic("3.3-pairing")))
            val actions = n?.obj()?.getAsJsonArray("actions")?.map { it.asString } ?: emptyList()
            val ok = n != null && (n.str("content") ?: "").contains(nameA.substringBefore(" (")) &&
                actions == listOf(t("connection.pairing.allow.remember"), t("connection.pairing.allow.once"), t("connection.pairing.deny"))
            if (n != null) probe("notificationAction", mapOf("contains" to t("connection.pairing.title"), "action" to t("connection.pairing.allow.remember")))
            ok || throw AssertionError("notification $n")
        }
        report.step("3.3", "Allow and Remember: connected, and Manage Trusted Devices lists it; Remove deletes it") {
            val connected = waitFor(20_000) { devices().firstOrNull { it.str("type") == "CLIENT_LAN" && it.obj().get("attached").asBoolean } }
            report.note("3.3 after Allow and Remember: ${devices().map { "${it.str("deviceName")} ${it.str("type")} attached=${it.obj().get("attached")}" }}; pending ${probe("devices").obj().get("pending")}")
            probe("action", mapOf("id" to "AutoJs6.ManageTrustedDevices"))
            val rows = probeUntil(15_000, "texts", mapOf("window" to "dialog:${t("connection.trusted.title")}")) { r -> r.arr().any { it.str("k") == "tableRow" } }.arr()
                .filter { it.str("k") == "tableRow" }.mapNotNull { it.str("t") }
            probe("paint", mapOf("window" to "dialog:${t("connection.trusted.title")}", "path" to pic("3.3-trusted")))
            val id = connected?.str("id") ?: ""
            probe("tableSelect", mapOf("window" to "dialog:${t("connection.trusted.title")}", "text" to id.take(12)))
            probe("click", mapOf("window" to "dialog:${t("connection.trusted.title")}", "text" to "Remove"))
            Thread.sleep(600)
            val after = probe("texts", mapOf("window" to "dialog:${t("connection.trusted.title")}")).arr().filter { it.str("k") == "tableRow" }.size
            probe("closeDialog", mapOf("window" to "dialog:${t("connection.trusted.title")}", "ok" to true))
            connected != null && rows.any { it.contains(id.take(12)) } && after == rows.size - 1 || throw AssertionError("connected $connected / rows $rows / after $after")
        }
        probe("action", mapOf("id" to "AutoJs6.DisconnectAll"))
        waitFor(10_000) { devices().isEmpty() }
        a.clientStop(normally = true)
        a.removeReverse(PORT)
    }

    /**
     * 3.4: Connect to Device (LAN): the LAN discovery list shows the device within seconds; a double click connects; history.
     * The device is A, or B when A is an emulator (not on the LAN).
     */
    private fun Driver.serverLan() {
        val lan = if (a.serial.startsWith("emulator-")) b else a
        val wlan = lan.wlanAddress()
        var ip: String? = wlan
        lan.serverOn(discovery = true)
        val title = t("connection.server.lan.title")
        report.step("3.4", "LAN dialog: discovery lists device A, a double click connects") {
            probe("action", mapOf("id" to "AutoJs6.ConnectServerLan"))
            dialogTexts(title)
            val model = lan.model
            val found = probeUntil(45_000, "texts", mapOf("window" to "dialog:$title")) { r -> r.texts().any { (wlan != null && it.contains(wlan)) || it.contains(model) } }.texts()
            probe("paint", mapOf("window" to "dialog:$title", "path" to pic("3.4-lan")))
            val row = found.firstOrNull { (wlan != null && it.contains(wlan)) || it.contains(model) }
            if (ip == null) ip = row?.let { Regex("""(\d+\.\d+\.\d+\.\d+)""").find(it)?.value }
            report.note("3.4 address of ${lan.model} (${lan.serial.take(4)}...): $ip")
            report.note("3.4 LAN rows: ${found.filter { it.contains("192.168.") || it.contains(model) }.map { it.take(80) }}")
            if (row != null) probe("selectItem", mapOf("window" to "dialog:$title", "text" to (if (wlan != null && row.contains(wlan)) wlan else model), "doubleClick" to true))
            val connected = waitFor(20_000) { devices().firstOrNull { it.str("type") == "SERVER_LAN" } }
            if (connected == null) probe("closeDialog", mapOf("window" to "dialog:$title"))
            connected != null || throw AssertionError("ip $ip / dialog $found")
        }
        report.step("3.4", "the history lists the address") {
            probe("action", mapOf("id" to "AutoJs6.ConnectServerLan"))
            val texts = probeUntil(10_000, "texts", mapOf("window" to "dialog:$title")) { r -> r.texts().any { it.contains(t("connection.history.title")) } }.texts()
            probe("closeDialog", mapOf("window" to "dialog:$title"))
            probe("action", mapOf("id" to "AutoJs6.DisconnectAll"))
            val address = ip
            address != null && texts.count { it.contains(address) } >= 1 || throw AssertionError("$address / $texts")
        }
    }

    companion object {
        /** The IDE's listening port for client mode (settings default, moved by `-Pe4.portOffset`). */
        val PORT = 6347 + (System.getProperty("e4.portOffset")?.toIntOrNull() ?: 0)
    }
}
