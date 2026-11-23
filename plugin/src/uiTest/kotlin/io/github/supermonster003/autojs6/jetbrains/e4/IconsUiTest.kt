package io.github.supermonster003.autojs6.jetbrains.e4

import org.junit.jupiter.api.Test

/**
 * E4 F18: the tool window buttons of `AutoJs6` and `AutoJs6 Log` on the stripes of the new UI show the plugin's icons.
 * An icon that fails to load paints one black pixel (the platform's empty image), which a screenshot easily hides; the
 * probe paints each button's icon and counts its pixels. No device needed.
 */
class IconsUiTest {
    private val ide = E4.ideInfo()
    private val report = E4Report("icons-${E4.language}-${ide.productCode}-${ide.buildNumber}")

    @Test
    fun stripeIcons() {
        report.note("IDE ${ide.fullName} ${ide.version}, theme ${System.getProperty("e4.theme") ?: "light"}")
        val project = e4Project("e4-icons", mapOf("main.js" to "console.log('icons');\n"))
        val logProblems = E4.session(E4.context("e4-icons", project)) {
            waitSmart()
            val buttons = waitFor(30_000) {
                probe("stripeIcons").arr().map { it.obj() }.takeIf { list -> list.any { it.str("title") == "AutoJs6 Log" } }
            } ?: probe("stripeIcons").arr().map { it.obj() }
            buttons.forEach { report.note("stripe button ${it.str("title")}: ${it.get("width")}x${it.get("height")}, ${it.get("painted")} px, ${it.str("icon")}") }
            // A platform button as the yardstick: the plugin's icons paint at least half as many pixels.
            val yardstick = buttons.firstOrNull { it.str("title") == "Project" }?.get("painted")?.asInt ?: 40
            for (id in listOf("AutoJs6", "AutoJs6 Log")) {
                val button = buttons.firstOrNull { it.str("title") == id }
                report.check("F18", "stripe button $id shows the plugin's icon (at least half the pixels of Project's)",
                    button != null && button.get("painted").asInt * 2 >= yardstick, button)
            }
            probe("paint", mapOf("window" to "frame", "path" to E4.out.resolve("icons-${ide.productCode}/frame.png")))
        }
        report.check("F18", "no plugin warning or error in idea.log", logProblems.isEmpty(), logProblems.take(5))
        report.assertAll()
    }
}
