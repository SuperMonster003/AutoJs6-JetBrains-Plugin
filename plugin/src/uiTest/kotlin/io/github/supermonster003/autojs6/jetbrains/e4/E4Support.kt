package io.github.supermonster003.autojs6.jetbrains.e4

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.intellij.driver.client.Driver
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.text.MessageFormat
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Properties
import java.util.concurrent.TimeUnit

/**
 * The plugin's own texts (the bundle files of the sources), so that checks work in English and in Chinese. The texts the
 * platform reads from plugin.xml (actions and groups, tool window titles, settings page names, notification groups)
 * follow the IDE's language, not the plugin's language setting (T91): English in these runs, whatever `-Pe4.lang` is.
 */
class E4Bundle(val language: String) {
    private val english = Properties().apply { load(bundleFile("AutoJs6Bundle.properties").reader(Charsets.UTF_8)) }
    private val props = Properties().apply {
        putAll(english)
        if (language == "zh") {
            val zh = Properties().apply { load(bundleFile("AutoJs6Bundle_zh_CN.properties").reader(Charsets.UTF_8)) }
            putAll(zh)
        }
    }

    private fun followsIde(key: String) =
        key.startsWith("action.") || key.startsWith("group.") || key.startsWith("toolwindow.") || key in PLUGIN_XML_KEYS

    operator fun invoke(key: String, vararg args: Any?): String = format(if (followsIde(key)) english else props, key, args)

    /** A text the plugin's code shows itself (in the plugin's language), even with a key of an action, e.g. a notification's action link. */
    fun plugin(key: String, vararg args: Any?): String = format(props, key, args)

    private fun format(props: Properties, key: String, args: Array<out Any?>): String {
        val pattern = props.getProperty(key) ?: throw IllegalArgumentException("No bundle key $key")
        return if (args.isEmpty() && !pattern.contains("{0")) pattern.replace("''", "'") else MessageFormat(pattern).format(args)
    }

    /** The fixed start of a text, before its first argument ("Uploading to" in English): for matching in either language. */
    fun prefix(key: String): String = (if (followsIde(key)) english else props).getProperty(key)!!.substringBefore('{').trim()

    /** The text as menus show it: without the mnemonic marker `_` / `&`. */
    fun menu(key: String, vararg args: Any?): String = invoke(key, *args).replace("_", "").replace("&", "")

    companion object {
        /** The `key="..."` attributes of the descriptor files (configurables and notification groups). */
        private val PLUGIN_XML_KEYS = setOf("settings.title", "extras.dts.settings.title", "connection.notification.group", "connection.notification.group.pairing")

        private fun bundleFile(name: String): File {
            val dir = System.getProperty("e4.resourcesDir") ?: error("e4.resourcesDir is not set")
            return File(dir, "messages/$name")
        }
    }
}

/** PASS / FAIL lines like the E3 reports; the test fails at the end if any check failed. */
class E4Report(private val name: String) {
    val lines = ArrayList<String>()
    private val time = DateTimeFormatter.ofPattern("HH:mm:ss")

    fun check(id: String, description: String, ok: Boolean, detail: Any? = null): Boolean {
        val line = "${if (ok) "PASS" else "FAIL"} [$id] $description" + (detail?.let { " | ${it.toString().take(600)}" } ?: "")
        lines.add(line)
        println("E4 ${LocalTime.now().format(time)} $line")
        flush()
        return ok
    }

    fun skip(id: String, description: String, reason: String) {
        val line = "SKIP [$id] $description | $reason"
        lines.add(line)
        println("E4 $line")
        flush()
    }

    fun note(text: String) {
        lines.add("NOTE $text")
        println("E4 NOTE $text")
        flush()
    }

    /** Runs [block]; an exception becomes a FAIL line instead of ending the whole scenario. */
    fun step(id: String, description: String, block: () -> Any?) {
        try {
            val result = block()
            if (result is Boolean) check(id, description, result) else check(id, description, true, result)
        } catch (e: Throwable) {
            check(id, description, false, "${e.javaClass.simpleName}: ${e.message?.lines()?.take(6)?.joinToString(" / ")}")
        }
    }

    fun flush() {
        val file = E4.out.resolve("reports/$name.txt")
        Files.createDirectories(file.parent)
        Files.writeString(file, lines.joinToString("\n", postfix = "\n"))
    }

    fun assertAll() {
        val failed = lines.filter { it.startsWith("FAIL") }
        if (failed.isNotEmpty()) throw AssertionError("E4 failures (${failed.size}):\n" + failed.joinToString("\n"))
    }
}

fun JsonElement.obj(): JsonObject = asJsonObject
fun JsonElement.arr(): JsonArray = asJsonArray
fun JsonElement?.str(name: String): String? = this?.asJsonObject?.get(name)?.takeIf { !it.isJsonNull }?.asString

/** Texts of a probe `texts` result, one per entry. */
fun JsonElement.texts(): List<String> = arr().mapNotNull { it.obj().get("t")?.takeIf { t -> !t.isJsonNull }?.asString }

fun <T> waitFor(timeoutMillis: Long, intervalMillis: Long = 300, value: () -> T?): T? {
    val deadline = System.currentTimeMillis() + timeoutMillis
    while (true) {
        val v = try {
            value()
        } catch (e: Throwable) {
            null
        }
        if (v != null && v != false) return v
        if (System.currentTimeMillis() > deadline) return null
        Thread.sleep(intervalMillis)
    }
}

/** Probe call that retries until [predicate] holds (or the timeout passes) and returns the last result. */
fun Driver.probeUntil(timeoutMillis: Long, op: String, args: Map<String, Any?> = emptyMap(), predicate: (JsonElement) -> Boolean): JsonElement {
    val deadline = System.currentTimeMillis() + timeoutMillis
    var last: JsonElement? = null
    var error: Throwable? = null
    while (System.currentTimeMillis() < deadline) {
        try {
            last = probe(op, args)
            if (predicate(last)) return last
        } catch (e: Throwable) {
            error = e
        }
        Thread.sleep(300)
    }
    return last ?: throw (error ?: AssertionError("probe $op never answered"))
}

/** Waits until indexing and the background tasks of the opening project are done (three quiet checks in a row). */
/** Checks exactly the rows of the check box list (CheckBoxList) in [window] whose text contains [part]; returns the rows as they were. */
fun Driver.checkOnly(window: String, part: String): List<JsonElement> {
    val rows = probeUntil(30_000, "checkList", mapOf("window" to window)) { it.arr().size() > 0 }.arr().toList()
    for (row in rows) {
        val text = row.str("t") ?: continue
        if (row.obj().get("checked").asBoolean != text.contains(part)) probe("checkList", mapOf("window" to window, "toggle" to text))
    }
    return rows
}

/** Cancels the modal dialogs a failed step left open, so that the next step starts from the frame; returns their titles. */
fun Driver.closeDialogs(): List<String> {
    val closed = mutableListOf<String>()
    repeat(5) {
        val dialog = probe("windows").arr().lastOrNull { it.obj().get("modal")?.takeIf { m -> !m.isJsonNull }?.asBoolean == true } ?: return closed
        closed += dialog.str("title") ?: "?"
        runCatching { probe("closeDialog", mapOf("window" to "dialog")) }
    }
    return closed
}

/** The title of the window that starts with [prefix] and is not [except] (titles that name a pack by its manifest name). */
fun Driver.dialogTitle(prefix: String, except: String? = null, timeoutMillis: Long = 30_000): String =
    waitFor(timeoutMillis) { probe("windows").arr().mapNotNull { it.str("title") }.firstOrNull { it.startsWith(prefix) && it != except } }
        ?: throw AssertionError("no window '$prefix...' among ${probe("windows").arr().map { it.str("title") }}")

fun Driver.waitSmart(timeoutMillis: Long = 300_000) {
    val deadline = System.currentTimeMillis() + timeoutMillis
    var quiet = 0
    while (System.currentTimeMillis() < deadline && quiet < 3) {
        val s = try { probe("smart").obj() } catch (e: Throwable) { null }
        quiet = if (s != null && s.get("smart").asBoolean && s.getAsJsonArray("tasks").size() == 0) quiet + 1 else 0
        Thread.sleep(500)
    }
}

/** The AutoJs6 status bar text ("AutoJs6: n"). */
fun Driver.statusBarText(): String? = probe("texts", mapOf("window" to "statusBar")).texts().firstOrNull { it.startsWith("AutoJs6: ") }

/** Connected devices of the plugin (name, id, type). */
fun Driver.devices(): List<com.google.gson.JsonObject> = probe("devices").obj().getAsJsonArray("connections").map { it.obj() }

/**
 * Connect device > Connect to Device (ADB) > [serial] in the chooser; waits until [expected] devices are connected and
 * returns the name the plugin shows for the new one (null when it did not connect).
 */
fun Driver.connectAdb(serial: String, expected: Int): String? {
    val before = devices().map { it.str("id") }.toSet()
    probe("action", mapOf("id" to "AutoJs6.ConnectAdb"))
    probeUntil(30_000, "texts", mapOf("window" to "popup")) { it.texts().any { s -> s.contains(serial) } }
    probe("selectItem", mapOf("window" to "popup", "text" to serial, "enter" to true))
    val now = waitFor(40_000) { devices().takeIf { it.size >= expected } } ?: return null
    return now.firstOrNull { it.str("id") !in before }?.str("name")
}

/** Texts of every visible window (and of a lightweight popup), for messages whose window is not known. */
fun Driver.allWindowTexts(): List<String> {
    val count = probe("windows").arr().size()
    val out = ArrayList<String>()
    for (i in 0 until count) runCatching { out += probe("texts", mapOf("window" to "index:$i")).texts() }
    runCatching { out += probe("texts", mapOf("window" to "popup")).texts() }
    return out
}

/** Texts of the topmost dialog whose title contains [title], once it shows. */
fun Driver.dialogTexts(title: String, timeoutMillis: Long = 20_000): List<String> =
    probeUntil(timeoutMillis, "texts", mapOf("window" to "dialog:$title")) { true }.texts()

/** adb, run from the test JVM (the IDE runs its own adb for the plugin). */
object E4Adb {
    /** Runs adb with [args]; a call that hangs (a broken transport) is ended after [timeoutSeconds] and returns its output so far. */
    fun exec(vararg args: String, timeoutSeconds: Long = 60): String {
        val log = File.createTempFile("aj6-jb-e4-adb", ".txt")
        try {
            val process = ProcessBuilder(listOf("adb") + args).redirectErrorStream(true).redirectOutput(log).start()
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                process.waitFor(5, TimeUnit.SECONDS)
                println("E4 adb ${args.joinToString(" ").take(120)} did not end within $timeoutSeconds s")
            }
            return log.readText()
        } finally {
            log.delete()
        }
    }
}

/**
 * The device side, without taps: the host helper script of the E3 tests (src/test/resources/e3) switches server mode,
 * LAN discovery and the client connection through RunIntentActivity. A debuggable host gets it through `run-as`; a
 * release host (6.8.0) reads it from the shared storage (it needs the storage permission, granted by the maintainer).
 */
class E4Device(val serial: String) {
    private val helperSource = File(System.getProperty("e4.resourcesDir") ?: error("e4.resourcesDir"), "../../test/resources/e3/aj6-jb-e3-helper.js").readText()

    fun adb(vararg args: String): String = E4Adb.exec("-s", serial, *args)
    // A Windows command line loses the double quotes inside an argument (ProcessBuilder does not escape them), so such a
    // command reaches the device shell in base64.
    fun shell(command: String): String =
        if ('"' !in command) adb("shell", command)
        else adb("shell", "echo " + java.util.Base64.getEncoder().encodeToString(command.toByteArray()) + " | base64 -d | sh")

    val debuggable: Boolean by lazy { shell("run-as $PKG id").contains("uid=") }
    val model: String by lazy { shell("getprop ro.product.model").trim() }
    val hostVersion: String by lazy { Regex("versionName=(\\S+)").find(shell("dumpsys package $PKG"))?.groupValues?.get(1) ?: "?" }
    val hostVersionCode: String by lazy { Regex("versionCode=(\\d+)").find(shell("dumpsys package $PKG"))?.groupValues?.get(1) ?: "?" }

    fun wlanAddress(): String? = Regex("inet (\\d+\\.\\d+\\.\\d+\\.\\d+)").find(shell("ip -4 addr show wlan0"))?.groupValues?.get(1)

    /** The languages chosen for AutoJs6 alone (`""`: the system's), or `null` before Android 13. */
    fun appLocales(): String? = Regex("are \\[(.*)]").find(shell("cmd locale get-app-locales $PKG --user 0 2>&1"))?.groupValues?.get(1)?.trim()

    fun setAppLocales(locales: String) {
        shell("cmd locale set-app-locales $PKG --user 0 --locales '$locales'")
    }

    /** Runs the helper and returns its first marker line that matches [expect] (`null` after 25 s). */
    fun helper(mode: String, arg: String = "", arg2: String = "", expect: Regex): String? {
        val script = helperSource.replace("%MODE%", mode).replace("%ARG%", arg).replace("%ARG2%", arg2).replace("%MARKER%", MARKER)
        val local = File.createTempFile("aj6-jb-e4", ".js")
        val path: String
        try {
            local.writeText(script)
            if (debuggable) {
                adb("push", local.path, TMP_PATH)
                shell("chmod 644 $TMP_PATH")
                shell("run-as $PKG sh -c 'mkdir -p files && cp $TMP_PATH files/$NAME'")
                shell("rm -f $TMP_PATH")
                path = "/data/user/0/$PKG/files/$NAME"
            } else {
                adb("push", local.path, SHARED_PATH)
                path = SHARED_PATH
            }
        } finally {
            local.delete()
        }
        adb("logcat", "-c")
        shell("am start -n $RUN_INTENT -e path $path")
        val deadline = System.currentTimeMillis() + 25_000
        while (System.currentTimeMillis() < deadline) {
            adb("logcat", "-d", "-v", "brief").lines().filter { "$MARKER " in it }
                .map { it.substringAfter("$MARKER ").trim().removeSuffix("\"}}") }
                .firstOrNull { expect.containsMatchIn(it) }?.let { return it }
            Thread.sleep(400)
        }
        return null
    }

    fun state(): String? = helper("state", expect = Regex("^state "))

    fun serverOn(discovery: Boolean = true): String? = helper("server-start", discovery.toString(), expect = Regex("^(server-start|error)"))

    fun serverOff(normally: Boolean, discovery: Boolean?): String? =
        helper("server-stop", normally.toString(), discovery?.toString() ?: "", expect = Regex("^(server-stop|error)"))

    /**
     * The device's state before the first E4 run (kept in e4.root/device-<serial>-state.txt, so that a run that broke off
     * does not become the new baseline).
     */
    fun originalState(): String? {
        val file = E4.root.resolve("device-$serial-state.txt")
        if (Files.exists(file)) return Files.readString(file).trim()
        val s = state() ?: return null
        Files.writeString(file, s + System.lineSeparator())
        return s
    }

    /** Server mode, discovery and the closed-normally flag back to [original]; returns the state afterwards. */
    fun restore(original: String): String? {
        val server = original.contains("server=true")
        val discovery = original.contains("discovery=true")
        // The closed-normally flag is set by a stop; a running server keeps the flag of its last stop.
        serverOff(normally = original.contains(" normally=true"), discovery = discovery)
        if (server) serverOn(discovery)
        return state()
    }

    /** Client mode to `address` (host:port), as typing the address on the device does (no QR token). */
    fun clientStart(address: String): String? = helper("client", address, expect = Regex("^(client started|error)"))

    /** Client mode off, and the closed-normally flag of client mode back to [normally]. */
    fun clientStop(normally: Boolean) {
        helper("client-stop", expect = Regex("^client-stop"))
        helper("client-normally", normally.toString(), expect = Regex("^client-normally"))
    }

    fun reverse(port: Int) = adb("reverse", "tcp:$port", "tcp:$port")
    fun removeReverse(port: Int) = adb("reverse", "--remove", "tcp:$port")

    fun cleanup() {
        if (debuggable) shell("run-as $PKG rm -f files/$NAME") else shell("rm -f $SHARED_PATH")
        shell("rm -f $TMP_PATH")
    }

    companion object {
        const val PKG = "org.autojs.autojs6"
        const val RUN_INTENT = "$PKG/org.autojs.autojs.external.open.RunIntentActivity"
        const val NAME = "aj6-jb-e4-helper.js"
        const val TMP_PATH = "/data/local/tmp/$NAME"
        const val SHARED_PATH = "/sdcard/Download/$NAME"
        const val MARKER = "AJ6JBE4"
    }
}

/** A fresh AutoJs6 project folder below e4.root/projects. */
fun e4Project(name: String, files: Map<String, String> = emptyMap()): Path {
    val dir = E4.root.resolve("projects/$name")
    if (Files.exists(dir)) dir.toFile().deleteRecursively()
    Files.createDirectories(dir)
    val defaults = mapOf(
        "project.json" to """{"name": "$name", "main": "main.js", "packageName": "org.autojs.autojs6.${name.replace("-", "")}", "versionCode": 1, "versionName": "1.0.0"}""",
        "main.js" to "console.log('E4 main of $name');\n",
    )
    for ((path, text) in defaults + files) {
        val file = dir.resolve(path)
        Files.createDirectories(file.parent)
        Files.writeString(file, text)
    }
    return dir
}
