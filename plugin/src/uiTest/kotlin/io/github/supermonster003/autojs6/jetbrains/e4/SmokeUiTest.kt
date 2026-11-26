package io.github.supermonster003.autojs6.jetbrains.e4

import com.intellij.driver.client.Driver
import org.junit.jupiter.api.Test

/**
 * E4 section 2 (P8.1): the smoke run of one IDE (`-Pe4.ide`): the built zip is installed, a device (`-Pe4.serial`) is
 * connected through Connect device > Connect to Device (ADB), a script runs, its lines reach `AutoJs6 Log`, Stop All
 * stops it, Disconnect All disconnects. Also: no IDE error report and no plugin warning in idea.log.
 */
class SmokeUiTest {
    @Test
    fun smoke() {
        val info = E4.ideInfo()
        val ideId = "${info.productCode}-${info.buildNumber}"
        val report = E4Report("smoke-$ideId")
        val t = E4Bundle("en")
        val device = E4Device(System.getProperty("e4.serial") ?: "QV710AF65F")
        val marker = "E4SMOKE" + System.currentTimeMillis().toString(36).takeLast(6)
        val project = e4Project("e4-smoke", mapOf(
            // Q97: a "text: number" line (the platform's predefined filters made it a "path:line" link) and a web address.
            "main.js" to "console.log('$marker start');\nconsole.log('$marker Screen: 1800 x 2880, docs https://example.com/autojs6');\nfor (let i = 0; i < 600; i++) {\n    console.log('$marker ' + i);\n    sleep(250);\n}\n",
        ))
        report.note("IDE ${info.fullName} ${info.version} (${info.buildNumber}), device ${device.model} (${device.serial}), AutoJs6 ${device.hostVersion} (${device.hostVersionCode})")

        val before = device.originalState()
        report.check("2.0", "device helper runs", device.state() != null, before)
        report.check("2.0", "device server mode on", device.serverOn(discovery = before?.contains("discovery=true") != false)?.contains("listening=true") == true)

        val context = E4.context("e4-smoke", project)
        val logProblems = E4.session(context) {
            waitSmart()
            report.step("2.1", "plugin installed from the zip: AutoJs6 Official 1.0.0 by SuperMonster003, enabled") {
                val plugin = probe("ping").obj().get("plugin").obj()
                plugin.str("name") == "AutoJs6 Official" && plugin.str("version") == "1.0.0" && plugin.str("vendor") == "SuperMonster003" && plugin.get("enabled").asBoolean
            }
            probe("expireNotifications")
            probe("clearNotifications")
            connectAdb(this, device, report, t)
            report.step("2.3", "script runs and its lines reach AutoJs6 Log") {
                probe("openFile", mapOf("path" to project.resolve("main.js")))
                probe("action", mapOf("id" to "AutoJs6.RunScript", "target" to "editor"))
                probe("showToolWindow", mapOf("id" to "AutoJs6 Log"))
                val consoles = probeUntil(30_000, "consoles", mapOf("window" to "tw:AutoJs6 Log")) { r ->
                    r.arr().any { (it.str("text") ?: "").contains("$marker 3") }
                }
                consoles.arr().any { (it.str("text") ?: "").contains("$marker start") }
            }
            report.step("Q97", "the log console uses only the plugin's filters: 'Screen: 1800' stays text, the web address is one link") {
                fun links() = probe("consoles", mapOf("window" to "tw:AutoJs6 Log")).arr().flatMap { c -> c.obj().getAsJsonArray("links").toList() }
                val found = waitFor(10_000) { links().takeIf { l -> l.any { (it.str("text") ?: "").contains("example.com") } } } ?: links()
                val texts = found.map { it.str("text") ?: "" }
                report.note("Q97 links: ${found.map { "${it.str("text")} (${it.str("info")?.substringAfterLast('.')})" }.distinct().take(8)}")
                texts.none { it.contains("Screen") || it.contains("1800") } && texts.count { it == "https://example.com/autojs6" } == 1
            }
            report.step("2.4", "Stop All Scripts stops it (no new lines for 3 s)") {
                probe("action", mapOf("id" to "AutoJs6.StopAllScripts", "target" to "editor"))
                Thread.sleep(2500)
                val a = lastIndex(this, marker)
                Thread.sleep(3000)
                val b = lastIndex(this, marker)
                if (a == b && a >= 0) true else throw AssertionError("still logging: $a -> $b")
            }
            probe("paint", mapOf("window" to "frame", "path" to E4.out.resolve("smoke/$ideId-log.png")))
            report.step("2.5", "Disconnect All: no device left") {
                probe("action", mapOf("id" to "AutoJs6.DisconnectAll"))
                probeUntil(15_000, "texts", mapOf("window" to "statusBar")) { it.texts().any { s -> s == t("connection.statusbar.none") } }
                    .texts().any { it == t("connection.statusbar.none") }
            }
            report.step("2.6", "no IDE error report mentions the plugin") {
                val errors = probe("ideErrors", mapOf("filter" to "autojs6")).arr()
                if (errors.size() == 0) true else throw AssertionError(errors.toString().take(800))
            }
        }
        report.check("2.6", "no plugin warning or error in idea.log", logProblems.isEmpty(), logProblems.take(5))
        E4.lastExit?.let { report.note("the IDE process failed on exit, after IDE SHUTDOWN: $it (compare: `-Pe4.bare=true` runs `bareExit`)") }

        val after = before?.let { device.restore(it) }
        report.check("2.7", "device left as found", after == before, after)
        device.cleanup()
        report.assertAll()
    }

    /**
     * `-Pe4.bare=true`: the same IDE without the plugin (the probe alone), opened and closed, to see whether a failed
     * exit of the smoke run (above) is the IDE's own.
     */
    @Test
    fun bareExit() {
        org.junit.jupiter.api.Assumptions.assumeTrue(System.getProperty("e4.bare") == "true", "-Pe4.bare=true")
        val info = E4.ideInfo()
        val report = E4Report("bare-${info.productCode}-${info.buildNumber}")
        val context = E4.context("e4-bare", e4Project("e4-bare", mapOf("main.js" to "console.log('bare');\n")), withPlugin = false)
        E4.session(context) {
            waitSmart()
            report.check("2.8", "IDE without the plugin started", probe("ping").obj().get("plugin")?.isJsonNull != false)
        }
        report.note("IDE ${info.fullName} ${info.version} (${info.buildNumber}) without the plugin: exit ${E4.lastExit ?: "normal"}")
        report.assertAll()
    }

    companion object {
        /** Connect device > Connect to Device (ADB), then the device in the chooser (several adb devices are attached). */
        fun connectAdb(driver: Driver, device: E4Device, report: E4Report, t: E4Bundle) = with(driver) {
            report.step("2.2", "connected through Connect to Device (ADB) and the device chooser") {
                probe("action", mapOf("id" to "AutoJs6.ConnectAdb"))
                val chooser = probeUntil(30_000, "windows") { w -> w.arr().any { it.str("class")?.contains("HeavyWeightWindow") == true || it.str("class")?.contains("JWindow") == true } }
                val texts = probeUntil(10_000, "texts", mapOf("window" to "popup")) { it.texts().any { s -> s.contains(device.serial) } }.texts()
                if (texts.none { it.contains(device.serial) }) throw AssertionError("chooser: $texts / $chooser")
                probe("selectItem", mapOf("window" to "popup", "text" to device.serial, "enter" to true))
                val bar = probeUntil(30_000, "texts", mapOf("window" to "statusBar")) { r -> r.texts().any { s -> s.startsWith("AutoJs6: ") && s != t("connection.statusbar.none") } }
                bar.texts().firstOrNull { it.startsWith("AutoJs6: ") } == t("connection.statusbar.count", 1)
            }
        }

        fun lastIndex(driver: Driver, marker: String): Int {
            val text = driver.probe("consoles", mapOf("window" to "tw:AutoJs6 Log")).arr().joinToString("\n") { it.str("text") ?: "" }
            return Regex("$marker (\\d+)").findAll(text).map { it.groupValues[1].toInt() }.maxOrNull() ?: -1
        }
    }
}
