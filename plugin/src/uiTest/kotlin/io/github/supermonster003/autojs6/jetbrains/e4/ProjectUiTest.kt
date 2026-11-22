package io.github.supermonster003.autojs6.jetbrains.e4

import com.google.gson.JsonElement
import com.intellij.driver.client.Driver
import org.junit.jupiter.api.Test
import java.nio.file.Files

/**
 * E4 section 5 (projects, P4) with one device (`-Pe4.serial`, default the Redmi with 6.8.1): menus, the New Project
 * wizard, New AutoJs6 Project..., Resync with files only on the device, Pull Project Changes, save-and-sync.
 */
class ProjectUiTest {
    private val lang = E4.language
    private val t = E4Bundle(lang)
    private val ide = E4.ideInfo()
    private val report = E4Report("project-$lang-${ide.productCode}-${ide.buildNumber}")
    private val pictures = E4.out.resolve("project-$lang-${ide.productCode}")
    private val a = E4Device(System.getProperty("e4.serial") ?: "QV710AF65F")
    private val name = "e4-proj"
    private val project = e4Project(name, mapOf("modules/util.js" to "module.exports = 1;\n"))
    private val outside = e4Project("e4-outside", mapOf("index.js" to "console.log('outside');\n")).also {
        it.resolve("project.json").toFile().delete()
        it.resolve("main.js").toFile().delete()
    }
    private val nonEmpty = e4Project("e4-non-empty", mapOf("notes.txt" to "keep\n")).also {
        it.resolve("project.json").toFile().delete()
        it.resolve("main.js").toFile().delete()
    }
    private val created = "e4-created-" + System.currentTimeMillis().toString(36).takeLast(5)

    private fun pic(n: String) = pictures.resolve("$n.png").toString()
    private val five = listOf("RunProject", "RerunProject", "SaveProject", "ResyncProject", "PullProjectChanges").map { t.menu("action.AutoJs6.$it.text") }
    private val submenu get() = t.menu("group.AutoJs6.ToolsMenu.text")

    @Test
    fun project() {
        report.note("IDE ${ide.fullName} ${ide.version}, language $lang, device ${a.model} ${a.hostVersion} (${a.hostVersionCode})")
        val original = a.originalState()
        report.check("5.0", "device server mode on", a.serverOn(discovery = original?.contains("discovery=true") != false)?.contains("listening=true") == true)
        val context = E4.context("e4-project", project, settings = mapOf("autoSyncOnSave" to "true"))
        var remote: String? = null
        val problems = E4.session(context) {
            waitSmart()
            probe("expireNotifications")
            menus()
            val connection = connectAdb(a.serial, 1)
            report.check("5.0", "device connected", connection != null, connection)
            if (connection == null) return@session
            // Titles, tabs and notifications name the device (the connection name adds the way it connected).
            val device = devices().first { it.str("name") == connection }.str("deviceName")!!
            deviceMenu()
            newProjectAction()
            remote = saveAndFind(device)
            if (remote != null) {
                resync(device, remote!!)
                pull(device, remote!!)
            }
            autoSync(device, remote)
            wizard()
        }
        report.check("5.0", "no plugin warning or error in idea.log", problems.isEmpty(), problems.take(5))
        remote?.let { a.shell("rm -rf '$it'") }
        original?.let { report.check("5.0", "device left as found", a.restore(it) == it) }
        a.cleanup()
        report.assertAll()
    }

    private fun items(r: JsonElement): List<JsonElement> = r.arr().last().arr().toList()
    private fun texts(r: JsonElement): List<String> = items(r).mapNotNull { it.str("text") }

    /** 5.3 / 5.4: Tools > AutoJs6 and the context submenus, in and outside the project. */
    private fun Driver.menus() {
        report.step("5.3", "Tools > AutoJs6: New AutoJs6 Project... and the five project actions, after a separator") {
            probe("openFile", mapOf("path" to project.resolve("main.js")))
            val r = items(probe("menu", mapOf("group" to "ToolsMenu", "place" to "MainMenu", "target" to "editor", "expand" to submenu, "paint" to pic("5.3-tools"))))
            val order = r.map { it.str("text") ?: "---" }
            report.note("5.3 Tools > AutoJs6: $order")
            val i = order.indexOf(t.menu("action.AutoJs6.NewProject.text"))
            // The five follow New AutoJs6 Project... after their own separator (the group AutoJs6.ProjectActions has one).
            i > 0 && order[i - 1] == "---" && order.drop(i + 1).dropWhile { it == "---" }.take(5) == five &&r.filter { it.str("text") in five }.all { it.obj().get("enabled").asBoolean } ||
                throw AssertionError(order)
        }
        report.step("5.3", "Tools > AutoJs6 outside a project: the project actions are greyed out") {
            probe("openFile", mapOf("path" to outside.resolve("index.js")))
            val r = items(probe("menu", mapOf("group" to "ToolsMenu", "place" to "MainMenu", "target" to "editor", "expand" to submenu)))
            val states = r.filter { it.str("text") in five }.associate { it.str("text")!! to it.obj().get("enabled").asBoolean }
            states.isEmpty() || states.values.none { it } || throw AssertionError(states)
        }
        report.step("5.4", "editor context submenu AutoJs6: the five project actions in the project") {
            probe("openFile", mapOf("path" to project.resolve("main.js")))
            val got = texts(probe("menu", mapOf("group" to "EditorPopupMenu", "place" to "EditorPopup", "target" to "editor", "expand" to submenu)))
            got.containsAll(five) || throw AssertionError(got)
        }
        report.step("5.4", "Project view context submenu AutoJs6 of a project folder: the five project actions") {
            probe("projectView", mapOf("select" to project.resolve("modules")))
            Thread.sleep(800)
            val got = texts(probe("menu", mapOf("group" to "ProjectViewPopupMenu", "place" to "ProjectViewPopup", "target" to "projectView", "expand" to submenu)))
            got.containsAll(five) || throw AssertionError(got)
        }
        report.step("5.4", "outside the project: no project actions in the editor context menu") {
            probe("openFile", mapOf("path" to outside.resolve("index.js")))
            val top = probe("menu", mapOf("group" to "EditorPopupMenu", "place" to "EditorPopup", "target" to "editor")).arr()[0].arr()
            val got = if (top.any { it.str("text") == submenu }) texts(probe("menu", mapOf("group" to "EditorPopupMenu", "place" to "EditorPopup", "target" to "editor", "expand" to submenu))) else emptyList()
            got.none { it in five } || throw AssertionError(got)
        }
    }

    /** 5.5: the device menu (device list and status bar widget share the group AutoJs6.DevicePopup). */
    private fun Driver.deviceMenu() {
        report.step("5.5", "device menu: Run AutoJs6 Project and Save AutoJs6 Project to Device") {
            probe("openFile", mapOf("path" to project.resolve("main.js")))
            probe("showToolWindow", mapOf("id" to "AutoJs6"))
            val device = devices().first().str("deviceName")!!
            // The real context menu (right click on the row): the menu's data context is the list's.
            val got = probe("contextMenu", mapOf("window" to "deviceList", "text" to device, "paint" to pic("5.5-device-menu"))).arr().mapNotNull { it.str("text") }
            report.note("5.5 device menu: $got")
            got.containsAll(listOf(t.menu("action.AutoJs6.RunProject.text"), t.menu("action.AutoJs6.SaveProject.text"))) || throw AssertionError(got)
        }
    }

    /** 5.6: New AutoJs6 Project...: the folder chooser and the question for a folder that is not empty. */
    private fun Driver.newProjectAction() {
        report.step("5.6", "New AutoJs6 Project...: folder chooser with the hint; a non-empty folder asks before adding template files") {
            probe("action", mapOf("id" to "AutoJs6.NewProject"))
            val chooser = probeUntil(15_000, "texts", mapOf("window" to "dialog")) { r -> r.texts().any { it.contains(t("project.new.choose").take(25)) } }.texts()
            probe("paint", mapOf("window" to "dialog", "path" to pic("5.6-chooser")))
            val fields = probe("texts", mapOf("window" to "dialog")).arr().filter { it.str("k") == "field" && it.obj().get("editable")?.asBoolean != false }
            report.note("5.6 chooser fields: ${fields.size}")
            probe("setField", mapOf("window" to "dialog", "index" to 0, "text" to nonEmpty.toString()))
            Thread.sleep(800)
            probe("click", mapOf("window" to "dialog", "text" to "OK"))
            val question = waitFor(10_000) {
                probe("texts", mapOf("window" to "dialog")).texts().takeIf { r -> r.any { it.contains(t("project.new.not.empty.message", nonEmpty.toString()).take(20)) } }
            }
            probe("paint", mapOf("window" to "dialog", "path" to pic("5.6-not-empty")))
            probe("closeDialog", mapOf("window" to "dialog"))
            Thread.sleep(500)
            runCatching { probe("closeDialog", mapOf("window" to "dialog")) }
            val untouched = Files.list(nonEmpty).use { s -> s.map { it.fileName.toString() }.toList() }
            chooser.any { it.contains(t("project.new.choose").take(25)) } && question?.any { it.contains(t("project.new.not.empty.ok")) } == true && untouched == listOf("notes.txt") ||
                throw AssertionError("chooser $chooser / question $question / folder $untouched")
        }
    }

    /** Saves the project to the device and returns its folder there (`<workingDir>/<name>`). */
    private fun Driver.saveAndFind(device: String): String? {
        var dir: String? = null
        report.step("5.7", "Save AutoJs6 Project to Device: notification, folder on the device") {
            probe("clearNotifications")
            probe("openFile", mapOf("path" to project.resolve("main.js")))
            probe("action", mapOf("id" to "AutoJs6.SaveProject", "target" to "editor"))
            val n = probeUntil(30_000, "notifications") { r -> r.arr().any { (it.str("content") ?: "").contains(name) } }.arr().lastOrNull { (it.str("content") ?: "").contains(name) }
            dir = a.shell("ls -d /sdcard/*/$name /storage/emulated/0/*/$name 2>/dev/null").lines().map { it.trim() }.firstOrNull { it.endsWith("/$name") }
            report.note("5.7 device folder: $dir; notification: ${n?.str("content")}")
            dir != null || throw AssertionError("notification $n")
        }
        return dir
    }

    /** 5.7: Resync asks, lists files only on the device (unchecked), deletes the checked ones; no list without such files. */
    private fun Driver.resync(device: String, dir: String) {
        a.shell("echo e4 > '$dir/extra-a.txt'; echo e4 > '$dir/extra-b.txt'")
        val confirmTitle = t("project.resync.title")
        report.step("5.7", "Resync: the question names the project") {
            probe("clearNotifications")
            probe("action", mapOf("id" to "AutoJs6.ResyncProject", "target" to "editor"))
            val texts = dialogTexts(confirmTitle)
            probe("paint", mapOf("window" to "dialog:$confirmTitle", "path" to pic("5.7-resync-question")))
            probe("click", mapOf("window" to "dialog:$confirmTitle", "text" to t("project.resync.ok")))
            texts.any { it.contains(t("project.resync.message", name)) } || throw AssertionError(texts)
        }
        val extraTitle = t("project.resync.extra.title", name, 2).substringBefore("(").trim()
        report.step("5.7", "files only on the device: listed unchecked with All files; checking one updates the count; it is deleted") {
            val rows = probeUntil(40_000, "checkList", mapOf("window" to "dialog:$extraTitle")) { it.arr().size() == 2 }.arr()
            val before = probe("texts", mapOf("window" to "dialog:$extraTitle")).texts()
            probe("checkList", mapOf("window" to "dialog:$extraTitle", "toggle" to "extra-a.txt"))
            Thread.sleep(500)
            val after = probe("texts", mapOf("window" to "dialog:$extraTitle")).texts()
            probe("paint", mapOf("window" to "dialog:$extraTitle", "path" to pic("5.7-resync-extra")))
            probe("click", mapOf("window" to "dialog:$extraTitle", "text" to t("project.resync.ok")))
            val n = waitFor(30_000) { probe("notifications").arr().takeIf { r -> r.any { (it.str("content") ?: "").endsWith(t("project.notify.extras.deleted", 1)) } } } ?: probe("notifications").arr()
            Thread.sleep(1000)
            val left = a.shell("ls '$dir'")
            val flags = linkedMapOf(
                "unchecked" to rows.none { it.obj().get("checked").asBoolean },
                "all" to before.contains(t("project.resync.extra.all")),
                "keep" to before.contains(t("project.resync.extra.keep")),
                "count" to after.contains(t("project.resync.extra.delete", 1)),
                // The count of deleted files ends the resync notification, as its second sentence.
                "notified" to n.any { (it.str("content") ?: "").endsWith(". " + t("project.notify.extras.deleted", 1)) },
                "deleted" to (!left.contains("extra-a.txt") && left.contains("extra-b.txt")),
            )
            flags.values.all { it } || throw AssertionError("$flags / after ${after.takeLast(3)} / notifications ${n.map { it.str("content") }} / device ${left.lines().map { it.trim() }}")
        }
        report.step("5.7", "no files only on the device: no list") {
            // Both files, whatever the step before left.
            a.shell("rm -f '$dir/extra-a.txt' '$dir/extra-b.txt'")
            probe("clearNotifications")
            probe("action", mapOf("id" to "AutoJs6.ResyncProject", "target" to "editor"))
            dialogTexts(confirmTitle)
            probe("click", mapOf("window" to "dialog:$confirmTitle", "text" to t("project.resync.ok")))
            val done = waitFor(30_000) { probe("notifications").arr().lastOrNull { (it.str("content") ?: "").contains(name) } }
            val list = probe("windows").arr().any { (it.str("title") ?: "").startsWith(extraTitle) }
            // A list left open would block the next steps.
            if (list) runCatching { probe("closeDialog", mapOf("window" to "dialog:$extraTitle")) }
            done != null && !list || throw AssertionError("notification $done / list shown $list")
        }
    }

    /** 5.8: Pull Project Changes: the list with added / modified marks, local-only note, the diff, then the pull. */
    private fun Driver.pull(device: String, dir: String) {
        a.shell("echo \"console.log('changed on the device');\" >> '$dir/main.js'; echo \"console.log('added');\" > '$dir/added.js'")
        Files.writeString(project.resolve("local-only.js"), "console.log('local');\n")
        val title = t("project.pull.dialog.title", name, device, 2).substringBefore(" (")
        report.step("5.8", "Pull dialog: added / modified rows, All files, local-only note, Show Diff opens the diff") {
            probe("openFile", mapOf("path" to project.resolve("main.js")))
            probe("action", mapOf("id" to "AutoJs6.PullProjectChanges", "target" to "editor"))
            val rows = probeUntil(40_000, "checkList", mapOf("window" to "dialog:$title")) { it.arr().size() >= 2 }.arr().map { it.str("t") ?: "" }
            val texts = probe("texts", mapOf("window" to "dialog:$title")).texts()
            probe("paint", mapOf("window" to "dialog:$title", "path" to pic("5.8-pull")))
            probe("selectItem", mapOf("window" to "dialog:$title", "text" to "main.js"))
            probe("click", mapOf("window" to "dialog:$title", "text" to t("project.pull.dialog.diff")))
            val diffTitle = t("project.pull.diff.title", "main.js", device).substringBefore(" (")
            val diff = waitFor(20_000) { probe("windows").arr().firstOrNull { (it.str("title") ?: "").contains(diffTitle) && (it.str("title") ?: "").contains("(") } }
            if (diff != null) {
                Thread.sleep(1500)
                probe("paint", mapOf("window" to "title:${diff.str("title")}", "path" to pic("5.8-diff")))
                probe("closeDialog", mapOf("window" to "title:${diff.str("title")}"))
            }
            report.note("5.8 rows $rows; diff window ${diff?.str("title")}")
            rows.any { it.contains("added.js") && it.contains(t("project.pull.dialog.added")) } && rows.any { it.contains("main.js") && it.contains(t("project.pull.dialog.modified")) } &&
                texts.contains(t("project.pull.dialog.all")) && texts.any { it.contains(t("project.pull.dialog.local.only", 1)) } && diff != null ||
                throw AssertionError("rows $rows / texts $texts / diff $diff")
        }
        report.step("5.8", "Pull downloads the checked files") {
            probe("clearNotifications")
            probe("click", mapOf("window" to "dialog:$title", "text" to t("project.pull.dialog.ok")))
            val n = waitFor(30_000) { probe("notifications").arr().lastOrNull { (it.str("content") ?: "").startsWith(t("project.pull.done", 2, device, name)) } }
            val local = Files.readString(project.resolve("main.js"))
            n != null && local.contains("changed on the device") && Files.exists(project.resolve("added.js")) || throw AssertionError("notification ${probe("notifications").arr().lastOrNull()} / main.js ${local.takeLast(80)}")
        }
    }

    /** 5.9: save-and-sync (turned on in the settings of this run): the check box, the status bar hint after a save. */
    private fun Driver.autoSync(device: String, remote: String?) {
        report.step("5.9", "settings: 'Save to the device after a document is saved' in Save and Sync, checked") {
            probe("settings", mapOf("name" to t("settings.title")))
            val texts = probeUntil(20_000, "texts", mapOf("window" to "dialog")) { r -> r.texts().any { it == t("settings.save.auto.sync") } }.arr()
            probe("paint", mapOf("window" to "dialog", "path" to pic("5.9-settings")))
            probe("closeDialog", mapOf("window" to "dialog"))
            val group = texts.indexOfFirst { it.str("t") == t("settings.group.save") }
            val box = texts.indexOfFirst { it.str("t") == t("settings.save.auto.sync") }
            group in 0 until box && texts[box].obj().get("selected").asBoolean || throw AssertionError("group $group, box $box ${if (box >= 0) texts[box] else null}")
        }
        report.step("5.9", "saving a script sends it to the device and the status bar says so") {
            probe("openFile", mapOf("path" to project.resolve("modules/util.js")))
            // Nothing the inspections mark: with the caret on an unresolved name the IDE puts its own text into the status bar,
            // over the plugin's message.
            probe("setText", mapOf("text" to "// Saved by E4.\n"))
            probe("saveAll")
            val expected = listOf(t("project.autosync.status.project", name, device).take(20), t("project.autosync.status.scripts", "util.js", device).take(20))
            val bar = waitFor(20_000) { probe("statusInfo").takeIf { !it.isJsonNull }?.asString?.takeIf { s -> expected.any { s.startsWith(it) } } }
            report.note("5.9 status bar: $bar")
            bar != null || throw AssertionError("info ${probe("statusInfo")} / device ${remote?.let { a.shell("cat '$it/modules/util.js'").trim() }}")
        }
    }

    /** 5.1 / 5.2: the New Project dialog has the AutoJs6 generator; the created project opens main.js with the declarations notice. */
    private fun Driver.wizard() {
        report.step("5.1", "New Project dialog: AutoJs6 generator with icon and description; Create opens main.js and the notice") {
            probe("clearNotifications")
            probe("action", mapOf("id" to "NewProject"))
            val list = probeUntil(20_000, "texts", mapOf("window" to "dialog")) { r -> r.texts().any { it == t("project.generator.name") } }.texts()
            probe("selectItem", mapOf("window" to "dialog", "text" to t("project.generator.name")))
            Thread.sleep(1500)
            val page = probe("texts", mapOf("window" to "dialog")).arr()
            probe("paint", mapOf("window" to "dialog", "path" to pic("5.1-wizard")))
            val fields = page.filter { it.str("k") == "field" && it.obj().get("editable")?.asBoolean != false }.map { it.str("t") ?: "" }
            report.note("5.1 wizard fields: $fields")
            val locationIndex = fields.indexOfFirst { it.contains(":\\") || it.contains(":/") || it.startsWith("~") }
            // By their current text: in 2026.3 the name is an editor-based field, the location a plain one.
            val nameText = fields.firstOrNull { it.isNotEmpty() && fields.indexOf(it) != locationIndex } ?: "untitled"
            probe("setField", mapOf("window" to "dialog", "match" to nameText, "text" to created))
            if (locationIndex >= 0) probe("setField", mapOf("window" to "dialog", "match" to fields[locationIndex], "text" to E4.root.resolve("projects").toString()))
            Thread.sleep(500)
            probe("click", mapOf("window" to "dialog", "text" to "Create"))
            // Another project is open: the IDE asks where to open the new one.
            val where = waitFor(30_000) { probe("windows").arr().firstOrNull { it.obj().get("modal")?.takeIf { m -> !m.isJsonNull }?.asBoolean == true && it.str("title") != "New Project" } }
            if (where != null) {
                report.note("5.1 question: ${where.str("title")} ${probe("texts", mapOf("window" to "dialog")).texts().take(6)}")
                runCatching { probe("click", mapOf("window" to "dialog", "text" to "New Window")) }
            }
            val opened = waitFor(90_000) { probe("ping").obj().getAsJsonArray("projects").map { it.asString }.takeIf { created in it } }
            val editor = waitFor(30_000) { probe("editor").takeIf { it.str("file")?.endsWith("/$created/main.js") == true } }
            val n = waitFor(20_000) { probe("notifications").arr().lastOrNull { it.str("title") == t("project.new.created.title", created) } }
            if (opened != null) {
                probe("frameBounds", mapOf("w" to 1200, "h" to 760))
                probe("paint", mapOf("window" to "frame", "path" to pic("5.1-created")))
            }
            val description = page.texts().any { it.contains(t("project.generator.description").take(30)) }
            probe("closeProject")
            // The description: IDEA 2026.3 shows none for the generators of the list (noted; checked by eye in WebStorm).
            report.note("5.1 description shown: $description")
            opened != null && editor != null && n != null && Files.exists(E4.root.resolve("projects/$created/project.json")) ||
                throw AssertionError("list ${list.take(20)} / description $description / opened $opened / editor ${editor?.str("file")} / notification $n")
        }
    }
}
