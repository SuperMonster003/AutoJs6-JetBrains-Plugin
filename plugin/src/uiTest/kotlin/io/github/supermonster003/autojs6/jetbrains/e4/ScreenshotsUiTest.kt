package io.github.supermonster003.autojs6.jetbrains.e4

import com.google.gson.JsonElement
import com.intellij.driver.client.Driver
import org.junit.jupiter.api.Test
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.nio.file.Files
import java.nio.file.Paths

/**
 * E4 section 10: the eight Marketplace screenshots, painted by the probe (no screen capture) at the frame's 1200 x 760,
 * in the theme of `-Pe4.theme` (run once light, once dark) and the language of `-Pe4.lang` (English for the Marketplace).
 * Two devices, both connected over the LAN so that names show the address instead of a serial number (labels with a
 * serial are covered as well): `-Pe4.serial` runs the scripts (6.8.1 with script.lifecycle, for the finished run of
 * scene 3), `-Pe4.serial2` shows its files (scenes 4 - 6: a device with a tidy working directory). `-Pe4.scenes=4,5`
 * paints only those scenes. The pictures go to out/shots-<lang>-<theme>/ for review; the token of the QR code dialog is
 * covered.
 */
class ScreenshotsUiTest {
    private val lang = E4.language
    private val t = E4Bundle(lang)
    private val ide = E4.ideInfo()
    private val report = E4Report("shots-$lang-${E4.theme}-${ide.productCode}-${ide.buildNumber}")
    private val pictures = E4.out.resolve("shots-$lang-${E4.theme}")
    private val a = E4Device(System.getProperty("e4.serial") ?: error("-Pe4.serial is not set"))
    private val f = System.getProperty("e4.serial2")?.let { E4Device(it) } ?: a
    private val devicesUsed = listOf(a, f).distinctBy { it.serial }
    private val cli = System.getProperty("e4.companion") ?: "D:/idea-projects/AutoJs6-Companion-CLI/dist/cli.js"
    private val node = System.getProperty("e4.node") ?: "C:/Program Files/nodejs/node.exe"
    private val name = "demo"
    private val project = e4Project(name, mapOf(
        "main.js" to "// Logs at every level, then calls a function that does not exist.\n" +
            "console.verbose('Starting on ' + device.model);\n" +
            // No "text: number" in a log line: the platform's preset console filters underlined it as a path until Q97 = B.
            "console.log('Screen size ' + device.width + ' x ' + device.height);\n" +
            "console.info('Android ' + device.release + ', SDK ' + device.sdkInt);\n" +
            "console.warn('Battery at ' + device.getBattery() + '%');\n" +
            "console.error('About to call greet()...');\n" +
            "greet('AutoJs6');\n",
        // Self-contained: a run of one file sends only its text, so a relative require would not resolve on the device.
        "hello.js" to "// A short script: a toast, a log line, a pause.\n" +
            "const greeting = (name) => 'Hello, ' + name + '!';\n" +
            "toast(greeting('IDE'));\n" +
            "console.log(greeting(device.brand));\n" +
            "sleep(1200);\n",
        "modules/greeting.js" to "module.exports = (name) => 'Hello, ' + name + '!';\n",
        "README.md" to "# demo\n\nAn AutoJs6 project.\n",
    )).also {
        val samples = Paths.get(cli).parent.parent.resolve("test/fixtures/samples")
        Files.copy(samples.resolve("valid-full.aj6pack"), it.resolve("setup.aj6pack"), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }

    private fun pic(n: String) = pictures.resolve("$n.png").toString()
    private val scenes: Set<Int> = System.getProperty("e4.scenes")?.split(',')?.mapNotNull { it.trim().toIntOrNull() }?.toSet() ?: (1..8).toSet()

    /** Device names as tabs, trees and titles show them. */
    private var runner = ""
    private var files = ""

    @Test
    fun screenshots() {
        for (d in devicesUsed) report.note("device ${d.model} ${d.hostVersion} (${d.hostVersionCode})")
        report.note("IDE ${ide.fullName} ${ide.version}, language $lang, theme ${E4.theme}")
        val originals = devicesUsed.associateWith { it.originalState() }
        // The host's messages in the log (errors, "finished in") in the language of the pictures, set back afterwards.
        val locales = devicesUsed.associateWith { it.appLocales() }
        val wanted = if (lang == "zh") "zh-CN" else "en-US"
        for ((d, l) in locales) if (l != null && l != wanted) d.setAppLocales(wanted)
        if (locales.values.any { it != null && it != wanted }) Thread.sleep(2000)
        for ((d, original) in originals) {
            report.check("10.0", "server mode with discovery on ${d.model}", d.serverOn(discovery = true)?.contains("listening=true") == true, original)
        }
        val context = E4.context("e4-shots", project, settings = mapOf("companionPath" to cli, "companionNodePath" to node))
        val remotes = ArrayList<Pair<E4Device, String>>()
        val problems = E4.session(context) {
            waitSmart()
            probe("expireNotifications")
            probe("clearNotifications")
            probe("openFile", mapOf("path" to project.resolve("hello.js")))
            for (d in devicesUsed) {
                val connection = connectLan(d)
                report.check("10.0", "${d.model} connected over the LAN", connection != null, connection)
                if (connection == null) return@session
            }
            runner = deviceName(a)
            files = deviceName(f)
            probe("expireNotifications")
            for (d in devicesUsed) saveProject(d)?.let { remotes += d to it }
            if (1 in scenes) connectPopup()
            if (2 in scenes) log()
            if (3 in scenes) session()
            if (4 in scenes || 5 in scenes) deviceFiles()
            if (5 in scenes) projectNode()
            val filesDir = remotes.firstOrNull { it.first === f }?.second
            if (6 in scenes && filesDir != null) pull(filesDir)
            if (7 in scenes) qrCode()
            if (8 in scenes) deploy()
        }
        report.check("10.0", "no plugin warning or error in idea.log", problems.isEmpty(), problems.take(5))
        for ((d, dir) in remotes) d.shell("rm -rf '$dir'")
        for ((d, l) in locales) if (l != null && l != wanted) d.setAppLocales(l)
        for ((d, original) in originals) original?.let { report.check("10.0", "${d.model} left as found", d.restore(it) == it && d.appLocales() == locales[d]) }
        devicesUsed.forEach { it.cleanup() }
        report.assertAll()
    }

    /** The plugin's device name of [d] (connected over the LAN: the connection names its address). */
    private fun Driver.deviceName(d: E4Device): String {
        val address = d.wlanAddress()
        return devices().first { c -> (address != null && (c.str("name") ?: "").contains(address)) || (c.str("deviceName") ?: "").contains(d.model) }.str("deviceName")!!
    }

    /** Paints the frame (with the popup or dialog above it) and checks the size Marketplace takes (1280 - 1600 wide). */
    private fun Driver.shot(scene: String, mask: List<String> = emptyList()): Boolean {
        Thread.sleep(700)
        val r = probe("paint", mapOf("window" to "frame", "path" to pic(scene), "mask" to (mask + devicesUsed.map { it.serial }).joinToString("|"))).obj()
        val width = r.get("width").asInt
        report.note("$scene: ${width} x ${r.get("height").asInt}, masked ${r.get("masked")}")
        return width in 1280..1600
    }

    private fun Driver.hideToolWindows() = runCatching { probe("action", mapOf("id" to "HideAllWindows", "target" to "editor")) }

    /** 1: the target selector with two devices, its popup open (All devices, each device, the ways to connect). */
    private fun Driver.connectPopup() {
        report.step("10.1", "target selector popup with the devices and the ways to connect") {
            hideToolWindows()
            probe("openFile", mapOf("path" to project.resolve("hello.js")))
            val label = t("connection.target.all", devicesUsed.size)
            waitFor(10_000) { probe("texts", mapOf("window" to "frame")).arr().firstOrNull { it.str("k") == "button" && it.str("t") == label } }
            probe("click", mapOf("window" to "frame", "text" to label))
            probeUntil(10_000, "texts", mapOf("window" to "popup")) { it.texts().any { s -> s.contains(t.menu("action.AutoJs6.ConnectAdb.text")) } }
            val ok = shot("1-connect")
            probe("closePopups")
            ok
        }
    }

    /** Connect to Device (LAN): the device from the discovery list (by its Wi-Fi address, else its model), double-clicked. */
    private fun Driver.connectLan(d: E4Device): String? {
        val wlan = d.wlanAddress()
        val title = t("connection.server.lan.title")
        val before = devices().map { it.str("id") }.toSet()
        probe("action", mapOf("id" to "AutoJs6.ConnectServerLan"))
        val rows = probeUntil(45_000, "texts", mapOf("window" to "dialog:$title")) { r -> r.texts().any { (wlan != null && it.contains(wlan)) || it.contains(d.model) } }.texts()
        val row = rows.firstOrNull { wlan != null && it.contains(wlan) } ?: rows.firstOrNull { it.contains(d.model) }
        if (row == null) {
            runCatching { probe("closeDialog", mapOf("window" to "dialog:$title")) }
            return null
        }
        probe("selectItem", mapOf("window" to "dialog:$title", "text" to (wlan?.takeIf { row.contains(it) } ?: d.model), "doubleClick" to true))
        val connected = waitFor(20_000) { devices().firstOrNull { it.str("type") == "SERVER_LAN" && it.str("id") !in before } }
        if (connected == null) runCatching { probe("closeDialog", mapOf("window" to "dialog:$title")) }
        return connected?.str("name")
    }

    /** Saves the project to [d] only (for the working directory of 4 and the pull of 6); returns its folder there. */
    private fun Driver.saveProject(d: E4Device): String? {
        probe("target", mapOf("deviceName" to deviceName(d)))
        probe("openFile", mapOf("path" to project.resolve("main.js")))
        probe("action", mapOf("id" to "AutoJs6.SaveProject", "target" to "editor"))
        waitFor(30_000) { probe("notifications").arr().lastOrNull { (it.str("content") ?: "").contains(name) } }
        probe("target")
        probe("clearNotifications")
        probe("expireNotifications")
        val dir = d.shell("ls -d /sdcard/*/$name 2>/dev/null").lines().map { it.trim() }.firstOrNull { it.endsWith("/$name") }
        report.check("10.0", "project saved to ${d.model}", dir != null, dir)
        return dir
    }

    /** 2: AutoJs6 Log with the five levels, the error and its link to main.js, the level filter in the toolbar. */
    private fun Driver.log() {
        report.step("10.2", "log with levels and a link") {
            hideToolWindows()
            probe("openFile", mapOf("path" to project.resolve("main.js")))
            probe("showToolWindow", mapOf("id" to "AutoJs6 Log"))
            probe("selectContent", mapOf("id" to "AutoJs6 Log", "name" to runner))
            probe("click", mapOf("window" to "tw:AutoJs6 Log", "text" to t("log.action.clear")))
            probe("target", mapOf("deviceName" to runner))
            probe("action", mapOf("id" to "AutoJs6.RunScript", "target" to "editor"))
            val c = waitFor(20_000) { probe("consoles", mapOf("window" to "tw:AutoJs6 Log")).arr().firstOrNull { c -> c.obj().getAsJsonArray("links").any { (it.str("text") ?: "").contains("main.js") } } }
            probe("target")
            probe("expireNotifications")
            shot("2-log") && c != null || throw AssertionError("link to main.js ${c != null}")
        }
    }

    private fun Driver.lastSession(file: String): JsonElement? {
        val header = t("run.status.header", file, 0).substringBefore("0")
        return probe("runContents").arr().lastOrNull { it.str("name") == file || it.obj().getAsJsonArray("texts")?.texts()?.any { s -> s.startsWith(header) } == true }
    }

    /** 3: the editor with the run icons, and a finished run session (Ctrl+Shift+F10, the 6.8.1 device as the target). */
    private fun Driver.session() {
        report.step("10.3", "editor, gutter and a finished run session") {
            hideToolWindows()
            probe("closePopups")
            probe("target", mapOf("deviceName" to runner))
            probe("openFile", mapOf("path" to project.resolve("hello.js")))
            probe("key", mapOf("keyCode" to KeyEvent.VK_F10, "modifiers" to (InputEvent.CTRL_DOWN_MASK or InputEvent.SHIFT_DOWN_MASK), "target" to "editor"))
            val finished = Regex(Regex.escape(t("run.status.finished.in", "X")).replace("X", "\\E[\\d.]+\\Q"))
            val s = waitFor(40_000) { lastSession("hello.js")?.takeIf { x -> x.obj().getAsJsonArray("texts").texts().any { finished.matches(it) } } }
            probe("showToolWindow", mapOf("id" to "Run"))
            probe("expireNotifications")
            val ok = shot("3-run")
            probe("target")
            ok && s != null || throw AssertionError("session ${lastSession("hello.js")}")
        }
    }

    /** 4: the AutoJs6 tool window: the devices, and the files of the second device with its working directory expanded. */
    private fun Driver.deviceFiles() {
        report.step("10.4", "AutoJs6 tool window with the working directory") {
            hideToolWindows()
            probe("openFile", mapOf("path" to project.resolve("main.js")))
            probe("showToolWindow", mapOf("id" to "AutoJs6"))
            val working = t("remotefs.root.working")
            fun rows() = probe("tree", mapOf("window" to "deviceFiles")).arr().map { it.str("t") ?: "" }
            waitFor(20_000) { rows().takeIf { r -> r.any { it.startsWith(files) } } }
            // Only the second device open: the first one's roots folded away.
            if (runner != files) runCatching { probe("tree", mapOf("window" to "deviceFiles", "text" to runner, "collapse" to true)) }
            waitFor(20_000) { rows().takeIf { r -> r.any { it.startsWith(working) } } }
            probe("tree", mapOf("window" to "deviceFiles", "text" to working, "under" to files, "expand" to true))
            waitFor(20_000) { rows().takeIf { r -> r.any { it.startsWith(name) } } }
            probe("tree", mapOf("window" to "deviceFiles", "text" to name, "under" to working, "expand" to true))
            val r = waitFor(20_000) { rows().takeIf { x -> x.any { it.startsWith("hello.js") } } }
            probe("tree", mapOf("window" to "deviceFiles", "text" to "hello.js", "select" to true))
            shot("4-device-files") && r != null || throw AssertionError(rows())
        }
    }

    /** 5: the AutoJs6 Devices node of the Project view, and a device file open as 'main.js [device]'. */
    private fun Driver.projectNode() {
        report.step("10.5", "AutoJs6 Devices node and a device copy") {
            probe("showToolWindow", mapOf("id" to "AutoJs6"))
            probe("tree", mapOf("window" to "deviceFiles", "text" to "main.js", "under" to name, "enter" to true))
            val e = waitFor(20_000) { probe("editor").takeIf { it.str("tabTitle") == t("remotefs.copy.tab.title", "main.js", files) } }
            hideToolWindows()
            probe("showToolWindow", mapOf("id" to "Project"))
            val node = t("remotefs.project.view.node")
            fun rows() = probe("tree", mapOf("window" to "projectView")).arr().map { it.str("t") ?: "" }
            waitFor(20_000) { rows().takeIf { r -> r.any { it.startsWith(node) } } }
            probe("tree", mapOf("window" to "projectView", "text" to node, "expand" to true))
            waitFor(10_000) { rows().takeIf { r -> r.any { it.contains(files) } } }
            probe("tree", mapOf("window" to "projectView", "text" to files, "under" to node, "expand" to true))
            val working = t("remotefs.root.working")
            waitFor(10_000) { rows().takeIf { r -> r.any { it.startsWith(working) } } }
            probe("tree", mapOf("window" to "projectView", "text" to working, "under" to files, "expand" to true))
            waitFor(10_000) { rows().count { it.startsWith(name) }.takeIf { it >= 2 } }
            probe("tree", mapOf("window" to "projectView", "text" to name, "under" to working, "expand" to true))
            Thread.sleep(1500)
            shot("5-project-node") && e != null || throw AssertionError("copy tab ${probe("editor").str("tabTitle")}")
        }
    }

    /** 6: Pull Project Changes from the second device: the dialog with an added and a modified file, then its diff. */
    private fun Driver.pull(dir: String) {
        f.shell("echo \"console.log('Changed on the phone');\" >> '$dir/hello.js'; echo \"console.log('Made on the phone');\" > '$dir/notes.js'")
        val title = t("project.pull.dialog.title", name, files, 2).substringBefore(" (")
        report.step("10.6", "Pull dialog and diff") {
            probe("closeEditors")
            hideToolWindows()
            probe("showToolWindow", mapOf("id" to "Project"))
            probe("target", mapOf("deviceName" to files))
            probe("openFile", mapOf("path" to project.resolve("hello.js")))
            probe("action", mapOf("id" to "AutoJs6.PullProjectChanges", "target" to "editor"))
            probeUntil(40_000, "checkList", mapOf("window" to "dialog:$title")) { it.arr().size() >= 2 }
            probe("selectItem", mapOf("window" to "dialog:$title", "text" to "hello.js"))
            val pullOk = shot("6-pull")
            probe("click", mapOf("window" to "dialog:$title", "text" to t("project.pull.dialog.diff")))
            val diffTitle = t("project.pull.diff.title", "hello.js", files).substringBefore(" (")
            val diff = waitFor(20_000) { probe("windows").arr().firstOrNull { (it.str("title") ?: "").contains(diffTitle) && (it.str("title") ?: "").contains("(") } }
            var diffOk = false
            if (diff != null) {
                val w = "title:${diff.str("title")}"
                probe("frameBounds", mapOf("window" to w, "x" to 60, "y" to 60, "w" to 1200, "h" to 760))
                Thread.sleep(1500)
                val r = probe("paint", mapOf("window" to w, "path" to pic("6-diff"))).obj()
                report.note("6-diff: ${r.get("width")} x ${r.get("height")}")
                diffOk = r.get("width").asInt in 1280..1600
                probe("closeDialog", mapOf("window" to w))
            }
            probe("closeDialog", mapOf("window" to "dialog:$title"))
            probe("target")
            pullOk && diffOk || throw AssertionError("pull $pullOk / diff ${diff?.str("title")} $diffOk")
        }
    }

    /** 7: the QR code dialog; the one-time token in its text field is covered. */
    private fun Driver.qrCode() {
        report.step("10.7", "QR code dialog") {
            probe("closeEditors")
            probe("openFile", mapOf("path" to project.resolve("main.js")))
            hideToolWindows()
            probe("action", mapOf("id" to "AutoJs6.ShowQrCode"))
            val title = t("connection.qr.title")
            dialogTexts(title)
            // The Wi-Fi / Ethernet address the phones are on, not a VPN adapter that holds the default route (a new code
            // comes with the choice, so the fields are read afterwards).
            val lan = devicesUsed.firstNotNullOfOrNull { it.wlanAddress() }?.substringBeforeLast('.')?.plus('.')
            if (lan != null) {
                val r = probe("combo", mapOf("window" to "dialog:$title", "text" to lan)).obj()
                report.note("7-qr: network ${r.get("selected")} of ${r.getAsJsonArray("items").size()}")
                Thread.sleep(800)
            }
            val fields = probe("texts", mapOf("window" to "dialog:$title")).arr().filter { it.str("k") == "field" }.mapNotNull { it.str("t") }
            // The text field carries the token; the address field is only host:port.
            val secret = fields.filter { !Regex("""^[\d.]+:\d+$""").matches(it) && it.length > 12 }
            val ok = shot("7-qr", secret)
            probe("closeDialog", mapOf("window" to "dialog:$title"))
            report.note("7-qr: ${fields.size} fields, ${secret.size} covered")
            ok && secret.isNotEmpty() || throw AssertionError("fields $fields")
        }
    }

    /** 8: the deploy dialog of a companion pack, options expanded (device: the first one only). */
    private fun Driver.deploy() {
        val devTitle = t("companion.devices.title")
        // "Deploy <manifest name>", known once the dialog is open.
        var deployTitle = t("companion.deploy.title", "setup.aj6pack")
        report.step("10.8", "companion deploy dialog with options") {
            probe("closeEditors")
            probe("openFile", mapOf("path" to project.resolve("main.js")))
            hideToolWindows()
            probe("showToolWindow", mapOf("id" to "Project"))
            probe("projectView", mapOf("select" to project.resolve("setup.aj6pack")))
            Thread.sleep(800)
            probe("action", mapOf("id" to "AutoJs6.Companion.Deploy", "target" to "projectView", "place" to "ProjectViewPopup"))
            checkOnly("dialog:$devTitle", a.serial)
            probe("closeDialog", mapOf("window" to "dialog:$devTitle", "ok" to true))
            deployTitle = dialogTitle(t("companion.deploy.title", ""), devTitle)
            probeUntil(30_000, "texts", mapOf("window" to "dialog:$deployTitle")) { r -> r.texts().any { it == t("companion.deploy.ok") } }
            probe("expandGroups", mapOf("window" to "dialog:$deployTitle", "text" to t("companion.deploy.options")))
            // Expanded, the dialog is taller than the space below where the IDE placed it: over the middle of the frame.
            report.note("8-deploy: dialog at ${probe("center", mapOf("window" to "dialog:$deployTitle"))}")
            val ok = shot("8-deploy")
            probe("closeDialog", mapOf("window" to "dialog:$deployTitle"))
            ok
        }
    }
}
