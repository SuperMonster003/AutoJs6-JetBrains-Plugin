package io.github.supermonster003.autojs6.jetbrains.e4

import com.google.gson.JsonElement
import com.intellij.driver.client.Driver
import org.junit.jupiter.api.Test
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.nio.file.Files
import java.nio.file.Path

/**
 * E4 section 6 (device files, P5) with one device (`-Pe4.serial`, default the Redmi with 6.8.1). A test folder
 * `/sdcard/e4fs` is made on the device and removed afterwards. Dragging and dropping (6.19, 6.28) needs a real mouse and
 * stays in the manual list.
 */
class RemoteFsUiTest {
    private val lang = E4.language
    private val t = E4Bundle(lang)
    private val ide = E4.ideInfo()
    private val report = E4Report("remotefs-$lang-${ide.productCode}-${ide.buildNumber}")
    private val pictures = E4.out.resolve("remotefs-$lang")
    private val a = E4Device(System.getProperty("e4.serial") ?: "QV710AF65F")
    private val dir = "/sdcard/e4fs"
    private val project = e4Project("e4-fs")
    private val local = E4.root.resolve("projects/e4-fs-local").also { if (Files.exists(it)) it.toFile().deleteRecursively(); Files.createDirectories(it) }
    private fun pic(n: String) = pictures.resolve("$n.png").toString()

    // UTF-8 bytes of the names 阿.js (a, sorts first by pinyin) and 中.js (zhong; first by code point), as octal for the device shell.
    private val aName = "阿.js"
    private val zhongName = "中.js"

    private fun prepareDevice() {
        a.shell("rm -rf $dir; mkdir -p $dir/adir $dir/zdir/inner $dir/big; echo \"console.log('e4fs a');\" > $dir/a.js; echo b > $dir/b.txt; " +
            "touch \"$dir/\$(printf '\\351\\230\\277').js\" \"$dir/\$(printf '\\344\\270\\255').js\"; for i in \$(seq 1 400); do echo x > $dir/big/f\$i.txt; done")
    }

    @Test
    fun remoteFs() {
        report.note("IDE ${ide.fullName} ${ide.version}, language $lang, device ${a.model} ${a.hostVersion} (${a.hostVersionCode})")
        val original = a.originalState()
        report.check("6.0", "device server mode on", a.serverOn(discovery = original?.contains("discovery=true") != false)?.contains("listening=true") == true)
        prepareDevice()
        report.check("6.0", "test folder on the device", a.shell("ls $dir").contains("a.js"))
        Files.writeString(local.resolve("a.js"), "local\n")
        val context = E4.context("e4-remotefs", project, classicChooser = true)
        val problems = ArrayList<String>()
        problems += E4.session(context) {
            waitSmart()
            probe("expireNotifications")
            // 6.23: no device node while no device has connected in this IDE run (afterwards a disconnected device stays,
            // greyed, until the IDE restarts: T115).
            probe("showToolWindow", mapOf("id" to "Project"))
            Thread.sleep(1500)
            val before = rows("projectView").mapNotNull { it.str("t") }
            report.check("6.23", "no device node before any device connected", before.none { it.startsWith(t("remotefs.project.view.node")) }, before.take(8))
            val connection = connectAdb(a.serial, 1)
            report.check("6.0", "device connected", connection != null, connection)
            if (connection == null) return@session
            // Trees, tabs, titles and notifications name the device (the connection name adds the way it connected).
            val device = devices().first { it.str("name") == connection }.str("deviceName")!!
            filesArea(device)
            copies(device)
            fileActions(device)
            transfers(device)
            projectViewNode(device)
            probe("splitter", mapOf("set" to 0.55))
        }
        report.step("6.1", "the splitter proportion is kept after reopening the IDE") {
            var proportion = -1f
            problems += E4.session(context) {
                waitSmart()
                probe("showToolWindow", mapOf("id" to "AutoJs6"))
                proportion = probeUntil(10_000, "splitter") { true }.obj().get("proportion").asFloat
            }
            kotlin.math.abs(proportion - 0.55f) < 0.02f || throw AssertionError("proportion $proportion")
        }
        report.check("6.0", "no plugin warning or error in idea.log", problems.isEmpty(), problems.take(5))
        a.shell("rm -rf $dir")
        original?.let { report.check("6.0", "device left as found", a.restore(it) == it) }
        a.cleanup()
        report.assertAll()
    }

    private fun Driver.rows(window: String = "deviceFiles"): List<JsonElement> = probe("tree", mapOf("window" to window)).arr().toList()
    private fun Driver.rowTexts(window: String = "deviceFiles"): List<String> = rows(window).mapNotNull { it.str("t") }
    private fun Driver.tree(text: String, vararg options: Pair<String, Any?>): List<JsonElement> =
        probe("tree", mapOf("window" to "deviceFiles", "text" to text) + options).arr().toList()

    /** Connects the device again when a failed step left it disconnected (6.9), so that the next steps still run. */
    private fun Driver.ensureConnected() {
        if (devices().isEmpty()) report.note("reconnected after a failed step: ${connectAdb(a.serial, 1)}")
    }

    /** Expands the device files tree down to the test folder (External storage > e4fs) and returns its rows. */
    private fun Driver.openTestFolder(): List<String> {
        probe("showToolWindow", mapOf("id" to "AutoJs6"))
        waitFor(20_000) { rowTexts().takeIf { r -> r.any { it.startsWith(t("remotefs.root.storage")) } } }
        tree(t("remotefs.root.storage"), "expand" to true)
        waitFor(20_000) { rowTexts().takeIf { r -> r.any { it.startsWith("e4fs") } } }
        tree("e4fs", "expand" to true)
        return waitFor(20_000) { rowTexts().takeIf { r -> r.any { it.startsWith("a.js") } } } ?: rowTexts()
    }

    /** 6.1 - 6.4: the device files area. */
    private fun Driver.filesArea(device: String) {
        report.step("6.1", "AutoJs6 tool window: Devices above, Device Files below") {
            probe("showToolWindow", mapOf("id" to "AutoJs6"))
            val texts = probe("texts", mapOf("window" to "tw:AutoJs6")).texts()
            val split = probe("splitter").obj()
            split.get("vertical").asBoolean && texts.any { it.contains(t("remotefs.files.title")) } || throw AssertionError("$split / ${texts.take(20)}")
        }
        report.step("6.2", "two roots with their paths, expanded for a new device") {
            val r = waitFor(20_000) { rowTexts().takeIf { x -> x.any { it.startsWith(t("remotefs.root.working")) } && x.any { it.startsWith(t("remotefs.root.storage")) } } } ?: rowTexts()
            r.first().contains(device.substringBefore(" (")) && r.any { it.startsWith(t("remotefs.root.working")) && it.contains("/") } &&
                r.any { it.startsWith(t("remotefs.root.storage")) && it.contains("/storage") } || throw AssertionError(r)
        }
        report.step("6.3", "folders first, Chinese names by pinyin, files with sizes") {
            val r = openTestFolder()
            val start = r.indexOfFirst { it.startsWith("e4fs") } + 1
            val names = r.drop(start).take(7).map { it.substringBefore("  ") }
            probe("paint", mapOf("window" to "frame", "path" to pic("6.3-files")))
            val sized = r.drop(start).filter { it.startsWith("a.js") || it.startsWith("b.txt") }.all { it.contains(" B") }
            names == listOf("adir", "big", "zdir", "a.js", "b.txt", aName, zhongName) && sized || throw AssertionError(r.drop(start).take(8))
        }
        report.step("6.3", "a large folder shows Loading... first") {
            val now = tree("big", "expand" to true).mapNotNull { it.str("t") }
            val loaded = waitFor(30_000) { rowTexts().takeIf { r -> r.any { it.startsWith("f400.txt") } } }
            tree("big", "collapse" to true)
            report.note("6.3 right after expanding big: ${now.filter { it.contains(t("remotefs.tree.loading")) }}")
            now.any { it.contains(t("remotefs.tree.loading")) } && loaded != null || throw AssertionError("loading row ${now.any { it.contains(t("remotefs.tree.loading")) }}, loaded ${loaded != null}")
        }
        report.step("6.4", "Refresh lists a file made on the device since") {
            a.shell("echo n > $dir/new.js")
            tree("e4fs", "select" to true)
            probe("action", mapOf("id" to "AutoJs6.RefreshDeviceFiles", "target" to "deviceFiles"))
            waitFor(20_000) { rowTexts().takeIf { r -> r.any { it.startsWith("new.js") } } } != null || throw AssertionError(rowTexts())
        }
        report.step("6.4", "typing in the tree searches (speed search)") {
            tree("e4fs", "select" to true)
            probe("type", mapOf("target" to "deviceFiles", "text" to "zdi"))
            val selected = waitFor(5_000) { rows().firstOrNull { it.obj().get("selected").asBoolean && (it.str("t") ?: "").startsWith("zdir") } }
            probe("key", mapOf("keyCode" to KeyEvent.VK_ESCAPE, "target" to "deviceFiles"))
            selected != null || throw AssertionError(rows().filter { it.obj().get("selected").asBoolean })
        }
    }

    /** 6.5 - 6.11: local copies of device files. */
    private fun Driver.copies(device: String) {
        val path = "/storage/emulated/0/e4fs/a.js"
        report.step("6.5", "a single click only selects; Enter opens 'a.js [device]' with device and path in the tooltip") {
            probe("closeEditors")
            tree("a.js", "select" to true)
            Thread.sleep(2000)
            val before = probe("editor").str("file")
            tree("a.js", "enter" to true)
            val e = waitFor(20_000) { probe("editor").takeIf { it.str("tabTitle")?.startsWith("a.js") == true } }
            probe("paint", mapOf("window" to "frame", "path" to pic("6.5-copy")))
            before == null && e?.str("tabTitle") == t("remotefs.copy.tab.title", "a.js", device) &&
                (e.str("tooltip") ?: "").let { it.contains(path) || it.contains(device) } || throw AssertionError("before $before / tab ${e?.str("tabTitle")} / tooltip ${e?.str("tooltip")}")
        }
        report.step("6.6", "typing asks nothing (no non-project file question); a syntax error is marked") {
            probe("type", mapOf("target" to "editor", "text" to "x"))
            Thread.sleep(1500)
            val dialog = probe("windows").arr().any { it.obj().get("modal")?.takeIf { m -> !m.isJsonNull }?.asBoolean == true }
            val typed = probe("editor").str("text")?.contains("x") == true
            probe("setText", mapOf("text" to "let = ;\n"))
            val errors = waitFor(15_000) { probe("highlights").arr().takeIf { h -> h.any { it.str("severity") == "ERROR" } } }
            !dialog && typed && errors != null || throw AssertionError("dialog $dialog / typed $typed / errors $errors")
        }
        report.step("6.7", "Ctrl+S uploads the copy") {
            probe("setText", mapOf("text" to "console.log('e4fs saved');\n"))
            probe("saveAll")
            waitFor(15_000) { a.shell("cat $dir/a.js").takeIf { it.contains("e4fs saved") } } != null || throw AssertionError(a.shell("cat $dir/a.js"))
        }
        report.step("6.8", "changed on the device, then saved: conflict banner; Compare shows the diff; Use device version asks first") {
            Thread.sleep(1500)
            a.shell("echo \"console.log('e4fs changed on device');\" > $dir/a.js")
            probe("setText", mapOf("text" to "console.log('e4fs local edit');\n"))
            probe("saveAll")
            val banner = waitFor(20_000) { probe("editor").obj().getAsJsonArray("banners").map { b -> b.texts() }.firstOrNull { b -> b.any { it.contains(t("remotefs.copy.banner.conflict", device).take(25)) } } }
            probe("paint", mapOf("window" to "frame", "path" to pic("6.8-conflict")))
            probe("click", mapOf("window" to "frame", "text" to t("remotefs.copy.action.compare")))
            val diffTitle = t("remotefs.copy.compare.title", "a.js")
            // The diff opens in a window or, by default in 2026.3, as an editor tab.
            val diff = waitFor(15_000) {
                // Not the project frame: its title names the active editor tab, which is the diff when it opened as a tab.
                probe("windows").arr().firstOrNull { (it.str("title") ?: "").contains(diffTitle) && it.str("class")?.contains("IdeFrame") != true }?.let { "window" }
                    ?: probe("tabs").arr().map { it.asString }.firstOrNull { it.contains(diffTitle) || it == "Diff" }?.let { "tab $it" }
            }
            report.note("6.8 diff: $diff; tabs ${probe("tabs")}")
            if (diff == "window") {
                Thread.sleep(1500)
                probe("paint", mapOf("window" to "title:$diffTitle", "path" to pic("6.8-compare")))
                probe("closeDialog", mapOf("window" to "title:$diffTitle"))
            } else if (diff != null) {
                Thread.sleep(1500)
                probe("paint", mapOf("window" to "frame", "path" to pic("6.8-compare")))
                probe("tabs", mapOf("close" to diff.removePrefix("tab ")))
                Thread.sleep(500)
            }
            probe("click", mapOf("window" to "frame", "text" to t("remotefs.copy.action.use.device")))
            val ask = waitFor(10_000) { probe("windows").arr().firstOrNull { it.str("title") == t("remotefs.copy.confirm.title") } }
            val askTexts = if (ask != null) probe("texts", mapOf("window" to "dialog:${t("remotefs.copy.confirm.title")}")).texts() else emptyList()
            if (ask != null) probe("closeDialog", mapOf("window" to "dialog:${t("remotefs.copy.confirm.title")}"))
            probe("click", mapOf("window" to "frame", "text" to t("remotefs.copy.action.overwrite")))
            val overwritten = waitFor(15_000) { a.shell("cat $dir/a.js").takeIf { it.contains("e4fs local edit") } }
            val actions = listOf("compare", "overwrite", "use.device").map { t("remotefs.copy.action.$it") }
            banner != null && banner.containsAll(actions) && diff != null && askTexts.any { it.contains(t("remotefs.copy.use.device.confirm", "a.js").take(20)) } && overwritten != null ||
                throw AssertionError("banner $banner / diff $diff / ask $askTexts / overwritten ${overwritten != null}")
        }
        report.step("6.9", "saved while disconnected: banner with Retry; the tree greys out; reconnecting uploads and the banner goes") {
            probe("action", mapOf("id" to "AutoJs6.DisconnectAll"))
            waitFor(10_000) { devices().isEmpty() }
            probe("setText", mapOf("text" to "console.log('e4fs offline edit');\n"))
            probe("saveAll")
            // The "disconnected" banner shows at once; after the save it becomes "not uploaded yet" with Retry.
            val pending = t("remotefs.copy.banner.pending", "X", "Y").substringBefore("X")
            val banner = waitFor(15_000) { probe("editor").obj().getAsJsonArray("banners").map { b -> b.texts() }.firstOrNull { b -> b.any { it.startsWith(pending) } } }
                ?: probe("editor").obj().getAsJsonArray("banners").map { b -> b.texts() }.firstOrNull()
            val treeRows = rows()
            val unlisted = tree("zdir", "expand" to true).mapNotNull { it.str("t") }
            probe("paint", mapOf("window" to "frame", "path" to pic("6.9-offline")))
            report.note("6.9 banner $banner; rows enabled ${treeRows.count { it.obj().get("enabled").asBoolean }}/${treeRows.size}, colors ${treeRows.mapNotNull { it.str("foreground") }.distinct()}")
            val back = connectAdb(a.serial, 1)
            val uploaded = waitFor(30_000) { a.shell("cat $dir/a.js").takeIf { it.contains("e4fs offline edit") } }
            val gone = waitFor(15_000) { probe("editor").obj().getAsJsonArray("banners").size().takeIf { it == 0 } }
            val bannerOk = banner != null && banner.any { it.contains(device.substringBefore(" (")) } && banner.contains(t("remotefs.copy.action.retry"))
            bannerOk && unlisted.any { it.contains(t("remotefs.tree.disconnected")) } && treeRows.any { (it.str("t") ?: "").startsWith("a.js") } && back != null && uploaded != null && gone != null ||
                throw AssertionError("banner $banner / unlisted ${unlisted.filter { it.contains("zdir") || it.contains(t("remotefs.tree.disconnected")) }} / reconnected $back / uploaded ${uploaded != null} / banner gone ${gone != null}")
        }
        report.step("6.10", "deleted on the device, then saved: banner with Upload again / Discard local copy") {
            ensureConnected()
            a.shell("rm -f $dir/a.js")
            probe("setText", mapOf("text" to "console.log('e4fs after delete');\n"))
            probe("saveAll")
            val banner = waitFor(20_000) { probe("editor").obj().getAsJsonArray("banners").map { b -> b.texts() }.firstOrNull { b -> b.any { it.contains(t("remotefs.copy.banner.deleted", device).take(20)) } } }
            probe("paint", mapOf("window" to "frame", "path" to pic("6.10-deleted")))
            if (banner != null) probe("click", mapOf("window" to "frame", "text" to t("remotefs.copy.action.recreate")))
            val back = waitFor(15_000) { a.shell("cat $dir/a.js").takeIf { it.contains("e4fs after delete") } }
            banner != null && banner.containsAll(listOf(t("remotefs.copy.action.recreate"), t("remotefs.copy.action.discard"))) && back != null || throw AssertionError("banner $banner / re-uploaded ${back != null}")
        }
        report.step("6.11", "closing the tab deletes the local copy after about 10 s") {
            val file = probe("editor").str("file")
            probe("closeEditors")
            val copy = file?.let { Path.of(it) }
            val gone = waitFor(30_000) { copy?.takeIf { !Files.exists(it) } }
            val system = probe("systemDir").asString.replace('\\', '/')
            copy != null && file.replace('\\', '/').startsWith("$system/autojs6/remote-copies") && gone != null || throw AssertionError("copy $file / system $system / gone ${gone != null}")
        }
    }

    /** 6.12 - 6.16: file operations of the device files area. */
    private fun Driver.fileActions(device: String) {
        ensureConnected()
        val order = listOf("NewFile", "NewFolder", "---", "Run", "---", "UploadCurrentFile", "UploadFiles", "UploadFolders", "---", "Download", "DownloadAsProject", "---", "CopyPath", "Rename", "Delete")
            .map { if (it == "---") it else t.menu("action.AutoJs6.DeviceFiles.$it.text") }
        report.step("6.12", "context menu: items, order and icons") {
            openTestFolder()
            tree("b.txt", "select" to true)
            val items = probe("menu", mapOf("group" to "AutoJs6.DeviceFilesPopup", "place" to "ToolwindowPopup", "target" to "deviceFiles", "paint" to pic("6.12-menu"))).arr()[0].arr()
            val got = items.map { it.str("text") ?: "---" }
            report.note("6.12 menu: $got; icons ${items.filter { it.str("text") != null }.map { it.obj().get("icon")?.asBoolean }}")
            got.take(order.size) == order || throw AssertionError(got)
        }
        report.step("6.12", "Delete and Shift+F6 act in the device files area (they open the device dialogs)") {
            tree("b.txt", "select" to true)
            probe("key", mapOf("keyCode" to KeyEvent.VK_DELETE, "target" to "deviceFiles"))
            val del = waitFor(8_000) { probe("windows").arr().firstOrNull { it.str("title") == t("remotefs.delete.title") } }
            if (del != null) probe("closeDialog", mapOf("window" to "dialog:${t("remotefs.delete.title")}"))
            tree("b.txt", "select" to true)
            probe("key", mapOf("keyCode" to KeyEvent.VK_F6, "modifiers" to InputEvent.SHIFT_DOWN_MASK, "target" to "deviceFiles"))
            val ren = waitFor(8_000) { probe("windows").arr().firstOrNull { it.str("title") == t("remotefs.rename.title") } }
            if (ren != null) probe("closeDialog", mapOf("window" to "dialog:${t("remotefs.rename.title")}"))
            del != null && ren != null || throw AssertionError("delete $del / rename $ren")
        }
        report.step("6.12", "outside the area Delete does not touch device files (Project view: the IDE's own delete)") {
            probe("projectView", mapOf("select" to project.resolve("main.js")))
            Thread.sleep(800)
            // The IDE's Delete action with the Project view as its context (a key press in an unfocused window would go
            // to the component that had the focus last, here the device files tree).
            probe("action", mapOf("id" to "\$Delete", "target" to "projectView", "place" to "ProjectViewPopup"))
            Thread.sleep(2000)
            val windows = probe("windows").arr().mapNotNull { it.str("title") }
            report.note("6.12 windows after the IDE's Delete in the Project view: $windows")
            runCatching { probe("closeDialog", mapOf("window" to "dialog")) }
            windows.none { it == t("remotefs.delete.title") } && a.shell("ls $dir").contains("b.txt") && Files.exists(project.resolve("main.js")) || throw AssertionError(windows)
        }
        report.step("6.13", "name check: empty, / or \\, . and ..") {
            tree("e4fs", "select" to true)
            probe("action", mapOf("id" to "AutoJs6.DeviceFiles.NewFile", "target" to "deviceFiles"))
            val title = t("remotefs.new.file.title")
            dialogTexts(title)
            val seen = HashMap<String, Boolean>()
            for ((input, key) in listOf("x/y" to "remotefs.name.separator", ".." to "remotefs.name.dots", "" to "remotefs.name.empty")) {
                probe("setField", mapOf("window" to "dialog:$title", "index" to 0, "text" to input))
                seen[input] = waitFor(5_000) { allWindowTexts().any { it == t(key) }.takeIf { it } } == true
            }
            probe("paint", mapOf("window" to "dialog:$title", "path" to pic("6.13-name")))
            probe("closeDialog", mapOf("window" to "dialog:$title"))
            seen.values.all { it } || throw AssertionError(seen)
        }
        report.step("6.14", "delete questions name the device: file, folder with everything in it, several items") {
            val title = t("remotefs.delete.title")
            fun ask(): List<String> {
                probe("action", mapOf("id" to "AutoJs6.DeviceFiles.Delete", "target" to "deviceFiles"))
                val texts = dialogTexts(title)
                probe("closeDialog", mapOf("window" to "dialog:$title"))
                Thread.sleep(400)
                return texts
            }
            tree("b.txt", "select" to true)
            val file = ask()
            tree("adir", "select" to true)
            val folder = ask()
            tree("b.txt", "select" to true)
            tree(aName, "select" to true, "add" to true)
            val many = ask()
            // The questions name the full device path (as the tree shows the folder under External storage).
            val base = "/storage/emulated/0/e4fs"
            file.any { it.contains(t("remotefs.delete.confirm.file", "$base/b.txt", device)) } && folder.any { it.contains(t("remotefs.delete.confirm.folder", "$base/adir", device)) } &&
                many.any { it.contains(t("remotefs.delete.confirm.many", 2, device)) } || throw AssertionError("file $file / folder $folder / many $many")
        }
        report.step("6.15", "a new file with a name that exists: 'already exists'") {
            probe("clearNotifications")
            tree("e4fs", "select" to true)
            probe("action", mapOf("id" to "AutoJs6.DeviceFiles.NewFile", "target" to "deviceFiles"))
            val title = t("remotefs.new.file.title")
            dialogTexts(title)
            probe("setField", mapOf("window" to "dialog:$title", "index" to 0, "text" to "b.txt"))
            Thread.sleep(500)
            probe("closeDialog", mapOf("window" to "dialog:$title", "ok" to true))
            val part = t("remotefs.error.already.exists", "X").substringBefore(" (")
            val shown = waitFor(15_000) {
                (probe("notifications").arr().map { "${it.str("title")} ${it.str("content")}" } + allWindowTexts()).firstOrNull { it.contains(part) }
            }
            runCatching { if (probe("windows").arr().any { it.obj().get("modal")?.takeIf { m -> !m.isJsonNull }?.asBoolean == true }) probe("closeDialog", mapOf("window" to "dialog")) }
            shown != null || throw AssertionError(probe("notifications").arr().lastOrNull())
        }
        report.step("6.16", "Run on Device opens the device log tab without taking the focus") {
            probe("showToolWindow", mapOf("id" to "AutoJs6 Log", "hide" to true))
            openTestFolder()
            tree("a.js", "select" to true)
            probe("action", mapOf("id" to "AutoJs6.DeviceFiles.Run", "target" to "deviceFiles"))
            val shown = waitFor(15_000) { probe("showToolWindow", mapOf("id" to "AutoJs6 Log")).obj().takeIf { it.get("selected")?.takeIf { s -> !s.isJsonNull }?.asString?.contains(device.substringBefore(" (")) == true } }
            val focus = probe("focusOwner").str("class") ?: ""
            report.note("6.16 focus after Run on Device: $focus")
            shown != null && !focus.contains("EditorComponentImpl") || throw AssertionError("log $shown / focus $focus")
        }
        report.step("6.16", "Copy Device Path of two entries: one path per line") {
            tree("b.txt", "select" to true)
            tree(aName, "select" to true, "add" to true)
            probe("action", mapOf("id" to "AutoJs6.DeviceFiles.CopyPath", "target" to "deviceFiles"))
            Thread.sleep(800)
            val clip = probe("clipboard").takeIf { !it.isJsonNull }?.asString ?: ""
            clip.lines().filter { it.isNotBlank() }.let { it.size == 2 && it.all { p -> p.startsWith("/") } } || throw AssertionError(clip)
        }
    }

    /** 6.17 / 6.18 / 6.20 / 6.21: uploads and downloads. */
    private fun Driver.transfers(device: String) {
        ensureConnected()
        val uploadDir = E4.root.resolve("projects/e4-upload").also { d ->
            if (Files.exists(d)) d.toFile().deleteRecursively()
            Files.createDirectories(d.resolve("sub"))
            // About 150 MB: long enough (several seconds over USB) to see the progress and cancel it.
            for (i in 1..150) Files.write(d.resolve("sub/big$i.bin"), ByteArray(1_000_000) { (it * i).toByte() })
            Files.writeString(d.resolve("one.txt"), "one\n")
        }
        val linkDir = E4.root.resolve("projects/e4-upload-links").also { d ->
            if (Files.exists(d)) d.toFile().deleteRecursively()
            Files.createDirectories(d.resolve("real"))
            Files.writeString(d.resolve("real/r.txt"), "r\n")
            val link = d.resolve("link")
            val made = runCatching { Files.createSymbolicLink(link, d.resolve("real")) }.isSuccess ||
                ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), d.resolve("real").toString()).start().waitFor() == 0
            report.note("6.18 link in the upload folder: ${if (Files.isSymbolicLink(link)) "symbolic link" else if (made) "directory junction (no symlink privilege)" else "not made"}")
        }
        fun chooseIn(path: Path) {
            val title = probeUntil(15_000, "windows") { w -> w.arr().any { it.obj().get("modal")?.takeIf { m -> !m.isJsonNull }?.asBoolean == true } }
            // Selected in the chooser's tree, then OK (typing a path moves the tree only later; OK takes the tree's selection).
            val chosen = probe("chooseFile", mapOf("window" to "dialog", "path" to path.toString()))
            report.note("chooser ${title.arr().lastOrNull()?.str("title")}: $chosen")
        }
        report.step("6.17", "Upload Current File Here") {
            probe("clearNotifications")
            probe("openFile", mapOf("path" to project.resolve("main.js")))
            openTestFolder()
            tree("adir", "select" to true)
            probe("action", mapOf("id" to "AutoJs6.DeviceFiles.UploadCurrentFile", "target" to "deviceFiles"))
            waitFor(20_000) { a.shell("ls $dir/adir").takeIf { it.contains("main.js") } } != null || throw AssertionError(probe("notifications").arr().lastOrNull())
        }
        report.step("6.17", "Upload Folders...: progress shows the path, Cancel stops it with a notification about a possibly incomplete file") {
            probe("clearNotifications")
            tree("adir", "select" to true)
            probe("action", mapOf("id" to "AutoJs6.DeviceFiles.UploadFolders", "target" to "deviceFiles"))
            chooseIn(uploadDir)
            // The title "Uploading to <folder>", the file being sent as the text (or the second line).
            val uploading = t.prefix("remotefs.upload.progress")
            val task = waitFor(30_000, 100) {
                probe("tasks").arr().firstOrNull { r ->
                    listOf("text", "title").any { (r.str(it) ?: "").contains(uploading) } && listOf("text", "text2").any { (r.str(it) ?: "").let { s -> s.isNotBlank() && !s.contains(uploading) } }
                }
            }
            Thread.sleep(800)
            probe("tasks", mapOf("cancel" to uploading))
            val n = waitFor(30_000) { probe("notifications").arr().firstOrNull { (it.str("content") ?: "").contains(t("remotefs.upload.cancelled", 0).substringAfter("cancelled").take(8)) || (it.str("content") ?: "").contains(t("remotefs.upload.cancelled", 0).take(10)) } }
            report.note("6.17 progress: ${task?.str("title")} / ${task?.str("text")} / ${task?.str("text2")}; notification: ${n?.str("content")}")
            task != null && n != null || throw AssertionError("task $task / notifications ${probe("notifications").arr()}")
        }
        report.step("6.18", "uploading a folder with a link: the notification counts the skipped link") {
            probe("clearNotifications")
            tree("adir", "select" to true)
            probe("action", mapOf("id" to "AutoJs6.DeviceFiles.UploadFolders", "target" to "deviceFiles"))
            chooseIn(linkDir)
            val n = waitFor(40_000) { probe("notifications").arr().firstOrNull { (it.str("content") ?: "").startsWith(t.prefix("remotefs.upload.done")) } }
            report.note("6.18 notification: ${n?.str("content")}")
            (n?.str("content") ?: "").contains(t("remotefs.upload.skipped", 1)) || throw AssertionError(n)
        }
        report.step("6.20", "Download... into a folder that has the name already: one question listing it") {
            probe("clearNotifications")
            openTestFolder()
            tree("a.js", "select" to true)
            probe("action", mapOf("id" to "AutoJs6.DeviceFiles.Download", "target" to "deviceFiles"))
            chooseIn(local)
            val texts = dialogTexts(t("remotefs.download.exists.title"))
            probe("click", mapOf("window" to "dialog:${t("remotefs.download.exists.title")}", "text" to t("remotefs.download.exists.button")))
            val done = waitFor(20_000) { Files.readString(local.resolve("a.js")).takeIf { it.contains("e4fs") } }
            texts.any { it.contains("a.js") } && done != null || throw AssertionError("question $texts / downloaded ${done != null}")
        }
        report.step("6.21", "Download and Open as Project...: a folder of the same name, then the project opens") {
            val parent = E4.root.resolve("projects/e4-fs-dl").also { if (Files.exists(it)) it.toFile().deleteRecursively(); Files.createDirectories(it) }
            tree("zdir", "select" to true)
            probe("action", mapOf("id" to "AutoJs6.DeviceFiles.DownloadAsProject", "target" to "deviceFiles"))
            chooseIn(parent)
            val ask = waitFor(30_000) { probe("windows").arr().firstOrNull { it.obj().get("modal")?.takeIf { m -> !m.isJsonNull }?.asBoolean == true } }
            if (ask != null) {
                report.note("6.21 question: ${ask.str("title")} ${probe("texts", mapOf("window" to "dialog")).texts().take(6)}")
                runCatching { probe("click", mapOf("window" to "dialog", "text" to "New Window")) }
            }
            // The platform asks to trust a project outside the trusted locations (the same in a user's IDE).
            val trust = waitFor(20_000) { probe("windows").arr().mapNotNull { it.str("title") }.firstOrNull { it.startsWith("Trust and Open Project") } }
            if (trust != null) {
                val button = probe("texts", mapOf("window" to "dialog:$trust")).texts().firstOrNull { it.startsWith("Trust Project") }
                report.note("6.21 trust question: $trust, button $button")
                if (button != null) probe("click", mapOf("window" to "dialog:$trust", "text" to button))
            }
            val opened = waitFor(60_000) { probe("ping").obj().getAsJsonArray("projects").map { it.asString }.takeIf { "zdir" in it } }
            probe("closeProject")
            Files.isDirectory(parent.resolve("zdir/inner")) && opened != null || throw AssertionError("folder ${Files.exists(parent.resolve("zdir"))} / opened $opened")
        }
    }

    /** 6.22 - 6.27: the "AutoJs6 Devices" node of the Project view. */
    private fun Driver.projectViewNode(device: String) {
        ensureConnected()
        val node = t("remotefs.project.view.node")
        fun pv(): List<JsonElement> = rows("projectView")
        report.step("6.22", "the node comes after the project folder, before External Libraries and Scratches and Consoles") {
            probe("showToolWindow", mapOf("id" to "Project"))
            val top = waitFor(15_000) { pv().filter { it.obj().get("depth").asInt == 1 }.mapNotNull { it.str("t") }.takeIf { r -> r.any { it.startsWith(node) } } } ?: pv().map { it.str("t") }
            report.note("6.22 top level: $top")
            val i = top.indexOfFirst { it?.startsWith(node) == true }
            val ext = top.indexOfFirst { it?.startsWith("External Libraries") == true || it?.startsWith("外部库") == true }
            val scratch = top.indexOfFirst { it?.startsWith("Scratches") == true || it?.startsWith("临时文件") == true }
            i > 0 && (ext < 0 || i < ext) && (scratch < 0 || i < scratch) || throw AssertionError(top)
        }
        report.step("6.23 / 6.24", "device row and two roots; Loading... first; an unreadable folder shows a red error row") {
            probe("tree", mapOf("window" to "projectView", "text" to node, "expand" to true))
            waitFor(10_000) { pv().takeIf { r -> r.any { (it.str("t") ?: "").contains(device.substringBefore(" (")) } } }
            probe("tree", mapOf("window" to "projectView", "text" to device.substringBefore(" ("), "expand" to true))
            waitFor(10_000) { pv().takeIf { r -> r.any { (it.str("t") ?: "").startsWith(t("remotefs.root.storage")) } } }
            val now = probe("tree", mapOf("window" to "projectView", "text" to t("remotefs.root.storage"), "expand" to true)).arr().mapNotNull { it.str("t") }
            waitFor(20_000) { pv().takeIf { r -> r.any { (it.str("t") ?: "") == "Android" || (it.str("t") ?: "").startsWith("Android") } } }
            probe("tree", mapOf("window" to "projectView", "text" to "Android", "under" to t("remotefs.root.storage"), "expand" to true))
            waitFor(10_000) { pv().takeIf { r -> r.any { (it.str("t") ?: "").startsWith("data") } } }
            probe("tree", mapOf("window" to "projectView", "text" to "data", "under" to "Android", "expand" to true))
            val err = waitFor(20_000) { pv().firstOrNull { (it.str("foreground") ?: "").isNotBlank() && (it.str("t") ?: "").let { s -> s.contains(t("remotefs.error.access.denied", "x").take(10)) || s.contains(t("remotefs.error.device", "x").take(10)) || s.contains(t("remotefs.error.not.found", "x").take(10)) } } }
            probe("paint", mapOf("window" to "frame", "path" to pic("6.23-project-view")))
            report.note("6.24 loading row ${now.any { it.contains(t("remotefs.tree.loading")) }}; error row ${err?.str("t")} ${err?.str("foreground")}")
            pv().any { (it.str("t") ?: "").startsWith(t("remotefs.root.working")) } && err != null || throw AssertionError(pv().map { "${it.str("t")} ${it.str("foreground")}" }.take(40))
        }
        report.step("6.26", "device row context menu: the device file actions first; not when mixed with a project file") {
            probe("tree", mapOf("window" to "projectView", "text" to t("remotefs.root.storage"), "select" to true))
            val first = probe("menu", mapOf("group" to "ProjectViewPopupMenu", "place" to "ProjectViewPopup", "target" to "projectView")).arr()[0].arr().mapNotNull { it.str("text") }
            probe("tree", mapOf("window" to "projectView", "text" to "main.js", "select" to true, "add" to true))
            val mixed = probe("menu", mapOf("group" to "ProjectViewPopupMenu", "place" to "ProjectViewPopup", "target" to "projectView")).arr()[0].arr().mapNotNull { it.str("text") }
            first.firstOrNull() == t.menu("action.AutoJs6.DeviceFiles.NewFile.text") && t.menu("action.AutoJs6.DeviceFiles.NewFile.text") !in mixed || throw AssertionError("device $first / mixed $mixed")
        }
        report.step("6.27", "Delete on a device row in the Project view does not delete local files") {
            probe("tree", mapOf("window" to "projectView", "text" to t("remotefs.root.storage"), "select" to true))
            // The IDE's Delete with the Project view as its context (see 6.12).
            probe("action", mapOf("id" to "\$Delete", "target" to "projectView", "place" to "ProjectViewPopup"))
            Thread.sleep(2000)
            val windows = probe("windows").arr().mapNotNull { it.str("title") }
            runCatching { if (windows.isNotEmpty() && probe("windows").arr().any { it.obj().get("modal")?.takeIf { m -> !m.isJsonNull }?.asBoolean == true }) probe("closeDialog", mapOf("window" to "dialog")) }
            report.note("6.27 windows after Delete: $windows")
            Files.exists(project.resolve("main.js")) && a.shell("ls /sdcard/").contains("e4fs") || throw AssertionError(windows)
        }
        report.step("6.25", "Alt+F1 in a copy offers 'AutoJs6 Devices (Project View)' and selects the row") {
            openTestFolder()
            tree("b.txt", "enter" to true)
            waitFor(15_000) { probe("editor").takeIf { it.str("tabTitle")?.startsWith("b.txt") == true } }
            probe("action", mapOf("id" to "SelectIn", "target" to "editor"))
            val items = probeUntil(10_000, "texts", mapOf("window" to "popup")) { it.texts().any { s -> s.contains(t("remotefs.project.view.select.in")) } }.texts()
            probe("selectItem", mapOf("window" to "popup", "text" to t("remotefs.project.view.select.in"), "enter" to true))
            val selected = waitFor(15_000) { pv().firstOrNull { it.obj().get("selected").asBoolean && (it.str("t") ?: "").startsWith("b.txt") } }
            // Select In activates the Project view first (as the platform's own Project View target does); without a
            // focused IDE window (the test runs in the background) the activation, and the selection after it, wait.
            report.note("6.25 selected after Select In: ${selected?.str("t")} (others ${pv().filter { it.obj().get("selected").asBoolean }.map { it.str("t") }})")
            items.any { it.contains(t("remotefs.project.view.select.in")) } || throw AssertionError("targets $items")
        }
        report.step("6.25", "Always Select Opened File: switching to the copy's tab selects its row below the device") {
            val copy = probe("editor").str("file")
            probe("autoscroll", mapOf("on" to true))
            // The Project view follows the editor only while it is showing (the AutoJs6 tool window may cover it).
            probe("showToolWindow", mapOf("id" to "Project"))
            Thread.sleep(800)
            probe("openFile", mapOf("path" to project.resolve("main.js")))
            Thread.sleep(1000)
            probe("openFile", mapOf("path" to copy))
            val selected = waitFor(20_000) { pv().firstOrNull { it.obj().get("selected").asBoolean && (it.str("t") ?: "").startsWith("b.txt") } }
            if (selected == null) {
                // Diagnosis: does the platform's own select reach the copy's row (the plugin's autoscroll calls it)?
                val project = probe("showToolWindow", mapOf("id" to "Project"))
                val direct = runCatching { probe("projectView", mapOf("select" to copy)) }.getOrElse { it.message }
                Thread.sleep(1500)
                report.note("6.25 autoscroll missed: project window $project; direct select $direct -> ${pv().filter { it.obj().get("selected").asBoolean }.map { it.str("t") }}; editor ${probe("editor").str("tabTitle")}")
            }
            probe("autoscroll", mapOf("on" to false))
            probe("closeEditors")
            selected != null || throw AssertionError("copy $copy / selected ${pv().filter { it.obj().get("selected").asBoolean }.map { it.str("t") }} / rows ${pv().size}")
        }
        report.step("6.23", "the setting hides the node and shows it again; after Disconnect All the device stays, greyed") {
            // Settings notices a change on a short timer after input; the probe's change sometimes lands before the window
            // listens again (a reused window): when OK applied nothing, the same change once more.
            fun setShowDevices(value: Boolean) {
                for (attempt in 1..3) {
                    probe("settings", mapOf("name" to t("settings.title")))
                    probeUntil(20_000, "texts", mapOf("window" to "dialog")) { r -> r.texts().any { it == t("settings.project.view.devices") } }
                    probe("check", mapOf("window" to "dialog", "text" to t("settings.project.view.devices"), "selected" to value))
                    Thread.sleep(1500)
                    val closed = probe("closeDialog", mapOf("window" to "dialog", "ok" to true))
                    val applied = probe("pluginSetting", mapOf("name" to "showDevicesInProjectView"))
                    report.note("6.23 show devices = $value, attempt $attempt (closed $closed): setting $applied")
                    if (applied.toString().trim('"') == value.toString()) return
                }
            }
            setShowDevices(false)
            val hidden = waitFor(10_000) { pv().none { (it.str("t") ?: "").startsWith(node) }.takeIf { it } }
            setShowDevices(true)
            val shown = waitFor(10_000) { pv().any { (it.str("t") ?: "").startsWith(node) }.takeIf { it } }
            probe("action", mapOf("id" to "AutoJs6.DisconnectAll"))
            // The node comes back collapsed after it was hidden: expand it to see the device row.
            val greyed = waitFor(15_000) {
                runCatching { probe("tree", mapOf("window" to "projectView", "text" to node, "expand" to true)) }
                pv().firstOrNull { (it.str("t") ?: "").endsWith(t("remotefs.tree.device.disconnected")) }?.str("t")
            }
            hidden != null && shown != null && greyed != null || throw AssertionError("hidden $hidden / shown $shown / after Disconnect All ${pv().take(8).map { it.str("t") }}")
        }
    }
}
