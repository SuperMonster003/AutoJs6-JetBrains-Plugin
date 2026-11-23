package io.github.supermonster003.autojs6.jetbrains.e4

import com.intellij.driver.client.Driver
import org.junit.jupiter.api.Test
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URI
import java.net.URLEncoder
import java.nio.file.Files

/**
 * E4 section 7 (P6): keymaps and F6, declarations completion, project.json, the two-stroke shortcuts of the Linux keymaps
 * (checked on Windows through the keymap data and the keyboard dispatch), the HTTP command bridge. One device
 * (`-Pe4.serial`). The interface language switch (7.4) is the zh run of every scenario (section 9).
 */
class ExtrasUiTest {
    private val lang = E4.language
    private val t = E4Bundle(lang)
    private val ide = E4.ideInfo()
    private val report = E4Report("extras-$lang-${ide.productCode}-${ide.buildNumber}")
    private val pictures = E4.out.resolve("extras-$lang-${ide.productCode}")
    private val a = E4Device(System.getProperty("e4.serial") ?: "QV710AF65F")
    private val marker = "E4EXT" + System.currentTimeMillis().toString(36).takeLast(5)
    private val project = e4Project("e4-extras", mapOf(
        "main.js" to "console.log('$marker f6 run');\nsleep(20000);\n",
        "plain.js" to "\n",
        // A marker of its own: the log already has the one of main.js (7.1).
        "bridge.js" to "console.log('$marker bridge run');\nsleep(20000);\n",
    ))
    private val outside = e4Project("e4-extras-outside").also {
        it.resolve("main.js").toFile().delete()
        Files.writeString(it.resolve("project.json"), "{\"name\": \"other\", \"versionCode\": \"x\"}\n")
    }
    private fun pic(n: String) = pictures.resolve("$n.png").toString()
    private val httpPort = 18347
    private val busyPort = 18348
    private val linux = listOf("Default for XWin", "Default for GNOME", "Default for KDE")

    @Test
    fun extras() {
        report.note("IDE ${ide.fullName} ${ide.version}, language $lang, device ${a.model} ${a.hostVersion} (${a.hostVersionCode})")
        val original = a.originalState()
        report.check("7.0", "device server mode on", a.serverOn(discovery = original?.contains("discovery=true") != false)?.contains("listening=true") == true)
        // allKeymaps: the Linux keymaps of 7.5, which the IDE offers on Linux only, loaded on Windows as well.
        val context = E4.context("e4-extras", project, settings = mapOf("httpEnabled" to "true", "httpPort" to httpPort.toString()), allKeymaps = true)
        val keymaps = context.paths.configDir.resolve("keymaps")
        val keymapsBefore = if (Files.isDirectory(keymaps)) Files.list(keymaps).use { s -> s.map { it.fileName.toString() }.toList() } else emptyList()
        val problems = ArrayList<String>()
        problems += E4.session(context) {
            waitSmart()
            probe("expireNotifications")
            val device = connectAdb(a.serial, 1)
            report.check("7.0", "device connected", device != null, device)
            if (device == null) return@session
            keymapF6()
            linuxKeymaps(keymaps, keymapsBefore)
            declarations()
            projectJson()
            http()
        }
        report.step("7.6", "a port in use: the notification names the port and where to change it") {
            val context2 = E4.context("e4-extras-busy", project, settings = mapOf("httpEnabled" to "true", "httpPort" to busyPort.toString()))
            ServerSocket(busyPort, 1, java.net.InetAddress.getByName("127.0.0.1")).use {
                var n: String? = null
                problems += E4.session(context2) {
                    n = waitFor(30_000) { probe("notifications").arr().firstOrNull { x -> (x.str("content") ?: "").contains(busyPort.toString()) } }?.str("content")
                }
                n == t("extras.http.port.in.use", "127.0.0.1", busyPort) || throw AssertionError(n)
            }
        }
        report.step("7.5", "without the plugin (as after disabling it) Show Coverage Data has Ctrl+Alt+6 again in the Linux keymaps") {
            val bare = E4.context("e4-extras-bare", project, withPlugin = false, allKeymaps = true)
            var coverage: Map<String, List<String>> = emptyMap()
            E4.session(bare) {
                coverage = linux.associateWith { name ->
                    keymap(set = name)
                    keymap(action = "SwitchCoverage").getAsJsonArray("shortcutsOf").map { it.asString }
                }
            }
            report.note("7.5 without the plugin: $coverage")
            coverage.size == linux.size && coverage.values.all { list -> list.any { it.contains("6") } } || throw AssertionError(coverage)
        }
        report.check("7.0", "no plugin warning or error in idea.log", problems.isEmpty(), problems.take(5))
        original?.let { report.check("7.0", "device left as found", a.restore(it) == it) }
        a.cleanup()
        report.assertAll()
    }

    private fun Driver.keymap(set: String? = null, keystroke: String? = null, action: String? = null) =
        probe("keymap", mapOf("set" to set, "keystroke" to keystroke, "action" to action)).obj()

    private fun Driver.logHas(text: String, timeout: Long = 15_000) =
        waitFor(timeout) { probe("consoles", mapOf("window" to "tw:AutoJs6 Log")).arr().any { (it.str("text") ?: "").contains(text) }.takeIf { it } } == true

    /** 7.1: the AutoJs6 (VSCode) keymap: F6 family runs and stops; the default keymap keeps F6 for Move. */
    private fun Driver.keymapF6() {
        val default = keymap().str("active")!!
        report.step("7.1", "AutoJs6 (VSCode): F6, Ctrl+F6, Ctrl+Shift+F6, Alt+F6 are run, stop, stop all, run project") {
            keymap(set = "AutoJs6 (VSCode)")
            val map = listOf("F6", "control F6", "control shift F6", "alt F6").associateWith { keymap(keystroke = it).getAsJsonArray("actionsOf").map { a -> a.asString } }
            val expected = listOf("AutoJs6.RunScript", "AutoJs6.StopScript", "AutoJs6.StopAllScripts", "AutoJs6.RunProject")
            map.values.map { it.firstOrNull() } == expected || throw AssertionError(map)
        }
        report.step("7.1", "pressing F6 in the editor runs the script and opens no Move dialog; Ctrl+Shift+F6 stops it") {
            probe("openFile", mapOf("path" to project.resolve("main.js")))
            probe("showToolWindow", mapOf("id" to "AutoJs6 Log"))
            probe("key", mapOf("keyCode" to KeyEvent.VK_F6, "target" to "editor"))
            val ran = logHas("$marker f6 run")
            val dialog = probe("windows").arr().any { it.obj().get("modal")?.takeIf { m -> !m.isJsonNull }?.asBoolean == true }
            probe("key", mapOf("keyCode" to KeyEvent.VK_F6, "modifiers" to (InputEvent.CTRL_DOWN_MASK or InputEvent.SHIFT_DOWN_MASK), "target" to "editor"))
            ran && !dialog || throw AssertionError("ran $ran / dialog $dialog")
        }
        report.step("7.1", "the macOS variant maps the same actions (data only: no Mac here)") {
            keymap(set = "AutoJs6 (VSCode, macOS)")
            val f6 = keymap(keystroke = "F6").getAsJsonArray("actionsOf").map { it.asString }
            keymap(set = default)
            f6.firstOrNull() == "AutoJs6.RunScript" || throw AssertionError(f6)
        }
        report.step("7.1", "back on the default keymap F6 is Move again; Ctrl+Alt+6, E runs in both keymaps") {
            keymap(set = default)
            val f6 = keymap(keystroke = "F6").getAsJsonArray("actionsOf").map { it.asString }
            val twoDefault = keymap(keystroke = "control alt 6, E").getAsJsonArray("actionsOf").map { it.asString }
            keymap(set = "AutoJs6 (VSCode)")
            val twoVs = keymap(keystroke = "control alt 6, E").getAsJsonArray("actionsOf").map { it.asString }
            keymap(set = default)
            report.note("7.1 default keymap '$default': F6 -> $f6")
            "Move" in f6 && "AutoJs6.RunScript" in twoDefault && "AutoJs6.RunScript" in twoVs || throw AssertionError("F6 $f6 / default $twoDefault / vscode $twoVs")
        }
    }

    /** 7.5 (Q88 = B) on Windows: the XWin / GNOME / KDE keymaps get Ctrl+Alt+6, E and Show Coverage Data loses it; no keymap file is written. */
    private fun Driver.linuxKeymaps(keymaps: java.nio.file.Path, before: List<String>) {
        val all = keymap().getAsJsonArray("all").map { it.asString }
        if (linux.none { it in all }) {
            // The IDE offers the Linux keymaps only on Linux; with `keymap.current.os.only=false` (allKeymaps) Windows has them too.
            for (name in linux) report.skip("7.5", "$name: Ctrl+Alt+6, E runs the script; Show Coverage Data has no Ctrl+Alt+6", "not offered on this OS: $all")
            report.skip("7.5", "pressing Ctrl+Alt+6 then E under Default for XWin runs the script, no coverage dialog", "not offered on this OS")
        } else linuxKeymapsPresent(all, linux)
        report.step("7.5", "no keymap file written or changed in the config") {
            val after = if (Files.isDirectory(keymaps)) Files.list(keymaps).use { s -> s.map { it.fileName.toString() }.toList() } else emptyList()
            after == before || throw AssertionError("$before -> $after")
        }
    }

    private fun Driver.linuxKeymapsPresent(all: List<String>, linux: List<String>) {
        val default = keymap().str("active")!!
        for (name in linux) {
            report.step("7.5", "$name: Ctrl+Alt+6, E runs the script; Show Coverage Data has no Ctrl+Alt+6") {
                if (name !in all) throw AssertionError("no keymap $name in $all")
                keymap(set = name)
                val two = keymap(keystroke = "control alt 6, E").getAsJsonArray("actionsOf").map { it.asString }
                val coverage = keymap(action = "SwitchCoverage").getAsJsonArray("shortcutsOf").map { it.asString }
                keymap(set = default)
                report.note("7.5 $name: Show Coverage Data $coverage")
                "AutoJs6.RunScript" in two && coverage.none { it.contains("6") } || throw AssertionError("two-stroke $two / coverage $coverage")
            }
        }
        report.step("7.5", "pressing Ctrl+Alt+6 then E under Default for XWin runs the script, no coverage dialog") {
            keymap(set = "Default for XWin")
            probe("openFile", mapOf("path" to project.resolve("main.js")))
            probe("key", mapOf("keyCode" to KeyEvent.VK_6, "modifiers" to (InputEvent.CTRL_DOWN_MASK or InputEvent.ALT_DOWN_MASK), "target" to "editor"))
            Thread.sleep(300)
            probe("key", mapOf("keyCode" to KeyEvent.VK_E, "target" to "editor"))
            val ran = logHas("$marker f6 run")
            val dialog = probe("windows").arr().any { it.obj().get("modal")?.takeIf { m -> !m.isJsonNull }?.asBoolean == true }
            probe("action", mapOf("id" to "AutoJs6.StopAllScripts", "target" to "editor"))
            keymap(set = default)
            ran && !dialog || throw AssertionError("ran $ran / dialog $dialog")
        }
    }

    /** 7.2: AutoJs6 declarations: completion of auto. / images., the Declarations page, Never turns them off. */
    private fun Driver.declarations() {
        if (ide.productCode == "AI") {
            report.step("7.2", "Android Studio (no JavaScript plugin): no Declarations page, no mount action") {
                val menu = probe("menu", mapOf("group" to "ToolsMenu", "place" to "MainMenu", "target" to "editor", "expand" to t.menu("group.AutoJs6.ToolsMenu.text"))).arr().last().arr().mapNotNull { it.str("text") }
                menu.none { it.contains("eclaration") || it.contains("声明") } || throw AssertionError(menu)
            }
            return
        }
        fun completes(prefix: String, expect: String): List<String> {
            probe("openFile", mapOf("path" to project.resolve("plain.js")))
            probe("setText", mapOf("text" to "$prefix\n", "caret" to prefix.length))
            return probe("complete").arr().mapNotNull { it.str("lookup") }.also { report.note("7.2 '$prefix' -> ${it.take(12)}") }.filter { it == expect }
        }
        report.step("7.2", "completion of auto. and images. from the AutoJs6 declarations") {
            waitSmart()
            val a1 = waitFor(60_000) { completes("auto.", "waitFor").takeIf { it.isNotEmpty() } }
            val i1 = completes("images.", "captureScreen")
            a1 != null && i1.isNotEmpty() || throw AssertionError("auto. $a1 / images. $i1")
        }
        val page = t("extras.dts.settings.title")
        report.step("7.2", "Declarations page: the plugin copy and its version; Never removes the completion, Automatically brings it back") {
            probe("settings", mapOf("name" to page))
            val texts = probeUntil(20_000, "texts", mapOf("window" to "dialog")) { r -> r.texts().any { it.startsWith(t("extras.dts.settings.source")) || it.contains(t("extras.dts.source.plugin", "").take(12)) } }.texts()
            probe("paint", mapOf("window" to "dialog", "path" to pic("7.2-declarations")))
            val combo = probe("combo", mapOf("window" to "dialog", "combo" to 0, "text" to t("extras.dts.mode.off")))
            report.note("7.2 mode combo: $combo")
            // Settings notices a change on a short timer: OK right after it would apply nothing.
            Thread.sleep(1000)
            report.note("7.2 settings before OK: ${probe("settingsState")}")
            val applied = probe("closeDialog", mapOf("window" to "dialog", "ok" to true))
            Thread.sleep(3000)
            waitSmart()
            // The library is detached in the background: wait until the completion no longer offers it.
            val off = waitFor(60_000) { completes("auto.", "waitFor").takeIf { it.isEmpty() }?.let { "off" } }?.let { emptyList<String>() } ?: completes("auto.", "waitFor")
            probe("settings", mapOf("name" to page))
            val reopened = probeUntil(20_000, "texts", mapOf("window" to "dialog")) { r -> r.texts().any { it.startsWith(t("extras.dts.settings.source")) } }.texts()
            report.note("7.2 settings reopened: ${probe("settingsState")}")
            report.note("7.2 after Never (closed $applied): ${reopened.dropWhile { !it.startsWith(t("extras.dts.settings.source")) }.take(2)}; external libraries ${probe("libraries")}")
            probe("combo", mapOf("window" to "dialog", "combo" to 0, "text" to t("extras.dts.mode.auto")))
            Thread.sleep(1000)
            probe("closeDialog", mapOf("window" to "dialog", "ok" to true))
            Thread.sleep(3000)
            waitSmart()
            val on = waitFor(60_000) { completes("auto.", "waitFor").takeIf { it.isNotEmpty() } }
            texts.any { it.contains(t("extras.dts.source.plugin", "").take(12)) } && off.isEmpty() && on != null ||
                throw AssertionError("off $off / on $on / page ${texts.filter { it.contains(t("extras.dts.source.plugin", "").take(12)) || it.startsWith(t("extras.dts.settings.source")) }}")
        }
    }

    /** 7.3: project.json: a type error for a string versionCode, field completion with descriptions; nothing outside AutoJs6 projects. */
    private fun Driver.projectJson() {
        report.step("7.3", "versionCode as a string is marked as a type error") {
            probe("openFile", mapOf("path" to project.resolve("project.json")))
            probe("setText", mapOf("text" to "{\"name\": \"e4-extras\", \"main\": \"main.js\", \"versionCode\": \"1\"}\n"))
            val marks = waitFor(20_000) { probe("highlights").arr().filter { it.str("severity") == "WARNING" || it.str("severity") == "ERROR" }.takeIf { it.isNotEmpty() } }
            probe("paint", mapOf("window" to "editor", "path" to pic("7.3-type")))
            report.note("7.3 marks: ${marks?.map { it.str("description") }}")
            marks != null || throw AssertionError("no marks")
        }
        report.step("7.3", "field completion offers the AutoJs6 fields with descriptions") {
            // An empty key lists every field (a prefix with a single match would be inserted at once, without a list).
            val text = "{\"name\": \"e4-extras\", \"main\": \"main.js\", \"\": 1}\n"
            probe("setText", mapOf("text" to text, "caret" to text.indexOf("\"\":") + 1))
            val items = probe("complete").arr()
            probe("setText", mapOf("text" to "{\"name\": \"e4-extras\", \"main\": \"main.js\", \"versionCode\": 1}\n"))
            probe("saveAll")
            val hit = items.firstOrNull { it.str("lookup") == "launchConfig" }
            report.note("7.3 completion: ${items.take(6).map { "${it.str("lookup")} | ${it.str("type")} | ${it.str("tail")}" }}")
            hit != null || throw AssertionError(items.map { it.str("lookup") })
        }
        report.step("7.3", "a project.json outside an AutoJs6 project gets neither the type error nor the fields") {
            probe("openFile", mapOf("path" to outside.resolve("project.json")))
            Thread.sleep(4000)
            val marks = probe("highlights").arr().filter { (it.str("description") ?: "").contains("versionCode") || (it.str("description") ?: "").lowercase().contains("integer") }
            marks.isEmpty() || throw AssertionError(marks)
        }
    }

    private fun http(cmd: String, path: String? = null): Pair<Int, String> {
        val query = "cmd=" + URLEncoder.encode(cmd, "UTF-8") + (path?.let { "&path=" + URLEncoder.encode(it, "UTF-8") } ?: "")
        val c = URI("http://127.0.0.1:$httpPort/exec?$query").toURL().openConnection() as HttpURLConnection
        c.connectTimeout = 5000
        c.readTimeout = 5000
        return try {
            c.responseCode to (runCatching { c.inputStream.bufferedReader().readText() }.getOrNull() ?: c.errorStream?.bufferedReader()?.readText() ?: "")
        } finally {
            c.disconnect()
        }
    }

    /** 7.6: the HTTP command bridge: settings, run and stopAll, an unknown command and a missing file in the notifications. */
    private fun Driver.http() {
        report.step("7.6", "settings: switch, bind address with the 0.0.0.0 comment, port") {
            probe("settings", mapOf("name" to t("settings.title")))
            probeUntil(20_000, "texts", mapOf("window" to "dialog")) { r -> r.texts().any { it == t("settings.group.advanced") } }
            // The bridge is in the folded "Advanced" group.
            probe("expandGroups", mapOf("window" to "dialog", "text" to t("settings.group.advanced")))
            val texts = probeUntil(20_000, "texts", mapOf("window" to "dialog")) { r -> r.texts().any { it == t("settings.http.enabled") } }.texts()
            probe("paint", mapOf("window" to "dialog", "path" to pic("7.6-settings")))
            probe("closeDialog", mapOf("window" to "dialog"))
            texts.contains(t("settings.http.enabled")) && texts.contains(t("settings.http.host")) && texts.any { it.contains("0.0.0.0") } && texts.contains(t("settings.http.port")) || throw AssertionError(texts)
        }
        report.step("7.6", "run with a script path runs it on the device; stopAll stops it") {
            val (code, body) = http("run", project.resolve("bridge.js").toString())
            val ran = logHas("$marker bridge run", 20_000)
            val (code2, _) = http("stopAll")
            code == 200 && body.contains("run") && ran && code2 == 200 || throw AssertionError("run $code $body / ran $ran / stopAll $code2")
        }
        report.step("7.6", "an unknown command and a missing file: notifications, no dialog") {
            probe("clearNotifications")
            http("noSuchCommand")
            http("run", project.resolve("missing.js").toString())
            val n = waitFor(10_000) { probe("notifications").arr().map { it.str("content") ?: "" }.takeIf { it.size >= 2 } } ?: emptyList()
            val dialog = probe("windows").arr().any { it.obj().get("modal")?.takeIf { m -> !m.isJsonNull }?.asBoolean == true }
            n.contains(t("extras.http.unknown", "noSuchCommand")) && n.contains(t("extras.http.not.found", "run", project.resolve("missing.js").toString())) && !dialog ||
                throw AssertionError("notifications $n / dialog $dialog")
        }
    }
}
