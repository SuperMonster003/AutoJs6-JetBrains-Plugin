package io.github.supermonster003.autojs6.jetbrains.settings

import io.github.supermonster003.autojs6.jetbrains.TextConventions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P2.2 acceptance "settings match appendix D (script check)": every `autojs6.*` key of ROADMAP appendix D maps to a
 * property of [AutoJs6Settings.SettingsState] with the default value the appendix lists, and the "(none)" rows are the
 * plugin's own additions.
 */
class SettingsAppendixTest {

    private val roadmap = TextConventions.resourcesDir.resolve("../../../../ROADMAP.md").canonicalFile

    /** Rows of the appendix D table: first column (VSCode keys), second column (defaults). */
    private fun appendixRows(): List<Pair<String, String>> {
        val lines = roadmap.readLines(Charsets.UTF_8)
        val start = lines.indexOfFirst { it.startsWith("## 附录 D") }
        assertTrue("Appendix D not found in $roadmap", start >= 0)
        val end = (start + 1 until lines.size).firstOrNull { lines[it].startsWith("## ") } ?: lines.size
        return lines.subList(start, end)
            .filter { it.startsWith("| ") && !it.startsWith("|---") && !it.startsWith("| VSCode") }
            .map { row -> row.trim('|').split('|').map { it.trim() } }
            .map { it[0] to it[1] }
    }

    /** "`autojs6.http.enabled` / `host` / `port`" -> autojs6.http.enabled, autojs6.http.host, autojs6.http.port. */
    private fun expandKeys(cell: String): List<String> {
        val names = Regex("`([^`]+)`").findAll(cell).map { it.groupValues[1] }.toList()
        if (names.isEmpty()) return emptyList()
        val prefix = names.first().substringBeforeLast('.')
        return names.map { if (it.startsWith("autojs6.")) it else "$prefix.$it" }
    }

    /** Default of a property, read through its Kotlin getter (no kotlin-reflect on the class path). */
    private fun default(name: String): Any? {
        val getter = AutoJs6Settings.SettingsState::class.java.methods.firstOrNull { it.name == "get" + name.replaceFirstChar(Char::uppercaseChar) && it.parameterCount == 0 }
        assertTrue("SettingsState has no property $name", getter != null)
        return getter!!.invoke(AutoJs6Settings.SettingsState())
    }

    private fun normalize(value: Any?): String = when (value) {
        null, "" -> "空"
        else -> value.toString()
    }

    @Test
    fun everyVscodeKeyOfAppendixDHasThePropertyAndDefault() {
        val seen = ArrayList<String>()
        for ((keys, defaults) in appendixRows()) {
            val expanded = expandKeys(keys)
            if (expanded.isEmpty()) continue
            val values = defaults.split(" / ").map { it.trim() }
            assertEquals("Defaults of $keys", expanded.size, values.size)
            expanded.zip(values).forEach { (key, expected) ->
                val property = AutoJs6Settings.VSCODE_KEYS[key]
                assertTrue("$key of appendix D is not in AutoJs6Settings.VSCODE_KEYS", property != null)
                assertEquals("Default of $key ($property)", expected, normalize(default(property!!)))
                seen.add(key)
            }
        }
        assertEquals("The VSCode extension has 22 settings", 22, seen.size)
        assertEquals(AutoJs6Settings.VSCODE_KEYS.keys.toSet(), seen.toSet())
    }

    @Test
    fun pluginOnlyRowsMatchThePluginOnlyKeys() {
        val pluginRows = appendixRows().count { it.first.startsWith("(无") }
        assertEquals(pluginRows, AutoJs6Settings.PLUGIN_ONLY_KEYS.size)
        AutoJs6Settings.PLUGIN_ONLY_KEYS.forEach { default(it) }
    }
}
