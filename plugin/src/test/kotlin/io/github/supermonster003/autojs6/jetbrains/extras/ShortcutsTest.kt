package io.github.supermonster003.autojs6.jetbrains.extras

import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.KeyboardShortcut
import com.intellij.openapi.keymap.Keymap
import com.intellij.openapi.keymap.KeymapManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.supermonster003.autojs6.jetbrains.TextConventions
import java.io.File
import javax.swing.KeyStroke

/**
 * P6.2 and P6.3: the shortcuts in the keymaps of the test IDE are the ones of ROADMAP appendix C (read from the file, so
 * that the table and `plugin.xml` / the keymap files cannot drift apart), the first keystroke belongs to this plugin
 * only, and the two VSCode keymaps bind their seven keys to this plugin's actions only.
 */
class ShortcutsTest : BasePlatformTestCase() {

    private class Prefix(val keymaps: List<String>, val keystroke: String)

    private class Row(val actionId: String, val second: String, val vscode: String?, val vscodeMac: String?)

    private val appendix: String by lazy {
        val roadmap = File(TextConventions.resourcesDir, "../../../../ROADMAP.md").canonicalFile
        val text = roadmap.readText(Charsets.UTF_8)
        val start = text.indexOf("## 附录 C ")
        val end = text.indexOf("\n## ", start + 1)
        assertTrue("Appendix C not found in $roadmap", start >= 0 && end > start)
        text.substring(start, end)
    }

    private fun cells(line: String): List<String> = line.trim().removePrefix("|").removeSuffix("|").split('|').map { it.trim() }

    private fun backticked(text: String): List<String> = Regex("`([^`]+)`").findAll(text).map { it.groupValues[1] }.toList()

    /** `Ctrl+Alt+Shift+F6` -> `control alt shift F6`; the part before a parenthesis only. */
    private fun keystroke(text: String): String = text.substringBefore(" (").trim().split('+').joinToString(" ") {
        when (it) {
            "Ctrl" -> "control"
            "Alt" -> "alt"
            "Shift" -> "shift"
            "Cmd" -> "meta"
            else -> it
        }
    }

    private val prefixes: List<Prefix> by lazy {
        appendix.lines().filter { it.startsWith("| Windows ") || it.startsWith("| macOS ") || it.startsWith("| Linux ") }.map {
            val cells = cells(it)
            Prefix(backticked(cells[1]), keystroke(cells[2]))
        }.also { assertEquals("three systems in appendix C", 3, it.size) }
    }

    private val rows: List<Row> by lazy {
        appendix.lines().filter { it.startsWith("| ") && it.contains("| `AutoJs6.") }.map {
            val cells = cells(it)
            Row(backticked(cells[1]).single(), keystroke(cells[2]), cells[3].takeIf { c -> c != "-" }?.let(::keystroke), cells[4].takeIf { c -> c != "-" }?.let(::keystroke))
        }.also { assertEquals("ten actions in appendix C", 10, it.size) }
    }

    private fun stroke(text: String): KeyStroke = KeyStroke.getKeyStroke(text) ?: throw AssertionError("Not a keystroke: $text")

    private fun keymap(name: String): Keymap = KeymapManager.getInstance().getKeymap(name) ?: throw AssertionError("Keymap $name is not loaded")

    private fun keyboardShortcuts(keymap: Keymap, actionId: String): Set<KeyboardShortcut> =
        keymap.getShortcuts(actionId).filterIsInstance<KeyboardShortcut>().toSet()

    fun testEveryActionOfAppendixCIsRegistered() {
        for (row in rows) {
            assertNotNull("${row.actionId} is not registered", ActionManager.getInstance().getAction(row.actionId))
        }
    }

    fun testTwoStrokeShortcutsMatchAppendixC() {
        for (prefix in prefixes) {
            for (name in prefix.keymaps) {
                val keymap = keymap(name)
                for (row in rows) {
                    assertEquals(
                        "${row.actionId} in $name",
                        setOf(KeyboardShortcut(stroke(prefix.keystroke), stroke(row.second))),
                        keyboardShortcuts(keymap, row.actionId),
                    )
                }
            }
        }
    }

    /**
     * No other action uses the first keystroke, neither as a shortcut of its own nor as the start of another chord. In the
     * Linux keymaps this holds once the plugin has taken "Show Coverage Data" over (Q88 = B), as at every IDE start.
     */
    fun testFirstKeystrokeBelongsToThisPluginOnly() {
        val takeover = XWinShortcutTakeover.getInstance()
        takeover.apply()
        try {
            assertFirstKeystrokeBelongsToThisPluginOnly()
        } finally {
            takeover.restore()
        }
    }

    /** Q88 = B (T154): Ctrl+Alt+6 of "Show Coverage Data" leaves the XWin keymap and its children, once, and comes back. */
    fun testXWinTakeoverRemovesTheCoverageShortcutAndPutsItBack() {
        val takeover = XWinShortcutTakeover.getInstance()
        val linux = prefixes.first { XWinShortcutTakeover.KEYMAP in it.keymaps }
        assertEquals(XWinShortcutTakeover.SHORTCUT.firstKeyStroke, stroke(linux.keystroke))
        assertTrue("GNOME and KDE inherit the XWin keymap", linux.keymaps.containsAll(listOf("Default for GNOME", "Default for KDE")))
        fun coverage(name: String) = XWinShortcutTakeover.SHORTCUT in keymap(name).getShortcuts(XWinShortcutTakeover.ACTION)
        assertFalse(takeover.isApplied)
        for (name in linux.keymaps) assertTrue("$name binds Show Coverage Data to Ctrl+Alt+6 before the takeover", coverage(name))
        try {
            takeover.apply()
            takeover.apply()
            assertTrue(takeover.isApplied)
            for (name in linux.keymaps) {
                assertFalse("$name still binds Show Coverage Data to Ctrl+Alt+6", coverage(name))
                @Suppress("DEPRECATION")
                val users = keymap(name).getActionIds(stroke(linux.keystroke)).toList()
                assertFalse("$name: ${XWinShortcutTakeover.ACTION} still uses ${linux.keystroke}", XWinShortcutTakeover.ACTION in users)
            }
            assertTrue("Windows keeps its own coverage shortcut", keymap("\$default").getShortcuts(XWinShortcutTakeover.ACTION).isNotEmpty())
        } finally {
            takeover.restore()
        }
        assertFalse(takeover.isApplied)
        for (name in linux.keymaps) assertTrue("$name binds Show Coverage Data to Ctrl+Alt+6 again", coverage(name))
        takeover.restore()
        assertEquals(1, keymap(XWinShortcutTakeover.KEYMAP).getShortcuts(XWinShortcutTakeover.ACTION).count { it == XWinShortcutTakeover.SHORTCUT })
    }

    private fun assertFirstKeystrokeBelongsToThisPluginOnly() {
        for (prefix in prefixes) {
            for (name in prefix.keymaps) {
                val keymap = keymap(name)
                @Suppress("DEPRECATION")
                val users = keymap.getActionIds(stroke(prefix.keystroke)).toList()
                assertTrue("$name: no AutoJs6 action uses ${prefix.keystroke}", users.isNotEmpty())
                val others = users.filterNot { it.startsWith("AutoJs6.") }
                assertTrue("$name: ${prefix.keystroke} is also used by $others", others.isEmpty())
                for (id in users) {
                    val single = keyboardShortcuts(keymap, id).filter { it.firstKeyStroke == stroke(prefix.keystroke) && it.secondKeyStroke == null }
                    assertTrue("$name: $id uses ${prefix.keystroke} alone", single.isEmpty())
                }
            }
        }
    }

    fun testVscodeKeymapsBindTheSevenKeys() {
        val windows = prefixes.first { "\$default" in it.keymaps }
        val mac = prefixes.first { "Mac OS X 10.5+" in it.keymaps }
        val variants = listOf(
            Triple(VSCODE, "\$default", windows) to Row::vscode,
            Triple(VSCODE_MAC, "Mac OS X 10.5+", mac) to Row::vscodeMac,
        )
        for ((names, key) in variants) {
            val (name, parent, prefix) = names
            val keymap = keymap(name)
            val bound = rows.filter { key(it) != null }
            assertEquals("seven keys in $name", 7, bound.size)
            for (row in bound) {
                val single = KeyboardShortcut(stroke(key(row)!!), null)
                val chord = KeyboardShortcut(stroke(prefix.keystroke), stroke(row.second))
                assertEquals("${row.actionId} in $name", setOf(single, chord), keyboardShortcuts(keymap, row.actionId))
                @Suppress("DEPRECATION")
                assertEquals("${key(row)} in $name", listOf(row.actionId), keymap.getActionIds(stroke(key(row)!!)).toList())
            }
            for (taken in TAKEN_OVER.getValue(name)) {
                assertTrue("$taken keeps a shortcut in $name", keymap.getShortcuts(taken).isEmpty())
            }
            // A bundled keymap reads its file (and its parent) on the first shortcut lookup, so this comes last.
            assertEquals(parent, keymap.parent?.name)
        }
    }

    /** P6.2: every action of the plugin can be found with "Find Action" and bound in the Keymap settings. */
    fun testEveryActionHasATextForFindActionAndKeymap() {
        val manager = ActionManager.getInstance()
        val ids = manager.getActionIdList("AutoJs6.")
        assertTrue(ids.size > 20)
        for (id in ids) {
            val action = manager.getAction(id) ?: continue
            if (action is ActionGroup) continue
            assertFalse("$id has no text", action.templatePresentation.text.isNullOrBlank())
        }
    }

    companion object {
        const val VSCODE: String = "AutoJs6 (VSCode)"
        const val VSCODE_MAC: String = "AutoJs6 (VSCode, macOS)"

        /** Built-in actions whose keys the VSCode keymaps take over (README, appendix C). */
        val TAKEN_OVER: Map<String, List<String>> = mapOf(
            VSCODE to listOf("Move", "ChangeSignature", "ChangeTypeSignature", "EditPropertyValue", "SwitchCoverage"),
            VSCODE_MAC to listOf("Move", "ChangeSignature", "ChangeTypeSignature"),
        )
    }
}
