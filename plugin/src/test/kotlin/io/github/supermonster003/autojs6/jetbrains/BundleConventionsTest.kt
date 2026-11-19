package io.github.supermonster003.autojs6.jetbrains

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale
import java.util.ResourceBundle

/** The two bundle languages stay in sync (T16, T33) and use ASCII punctuation (COMMON_AGENTS.md). */
class BundleConventionsTest {

    private val messages = File(TextConventions.resourcesDir, "messages")
    private val english = messages.resolve("AutoJs6Bundle.properties")
    private val chinese = messages.resolve("AutoJs6Bundle_zh_CN.properties")

    /** Keys in file order, read line by line (no continuation lines are used in the bundles). */
    private fun entries(file: File): List<Pair<String, String>> = file.readLines(Charsets.UTF_8)
        .filter { it.isNotBlank() && !it.trimStart().startsWith("#") }
        .map { line ->
            val index = line.indexOf('=')
            assertTrue("Line without '=' in ${file.name}: $line", index > 0)
            line.substring(0, index).trim() to line.substring(index + 1)
        }

    private fun placeholders(value: String): Set<String> = Regex("""\{\d+[^}]*}""").findAll(value).map { it.value }.toSet()

    @Test
    fun bothLanguagesHaveTheSameKeysInTheSameOrder() {
        val en = entries(english)
        val zh = entries(chinese)
        assertEquals("Duplicate keys in ${english.name}", en.size, en.map { it.first }.toSet().size)
        assertEquals("Key order of ${chinese.name} differs from ${english.name}", en.map { it.first }, zh.map { it.first })
    }

    @Test
    fun placeholdersMatchAndValuesAreNotEmpty() {
        val zh = entries(chinese).toMap()
        for ((key, value) in entries(english)) {
            assertTrue("Empty value: $key", value.isNotBlank() && zh.getValue(key).isNotBlank())
            assertEquals("Placeholders differ: $key", placeholders(value), placeholders(zh.getValue(key)))
        }
    }

    @Test
    fun onlyAsciiPunctuation() {
        for (file in listOf(english, chinese)) {
            val offenders = TextConventions.nonAsciiPunctuation(file.readText(Charsets.UTF_8))
            assertTrue("Non-ASCII punctuation in ${file.name}: $offenders", offenders.isEmpty())
        }
    }

    @Test
    fun chineseBundleIsSelectedForSimplifiedChinese() {
        val loader = javaClass.classLoader
        val zh = ResourceBundle.getBundle("messages.AutoJs6Bundle", Locale.SIMPLIFIED_CHINESE, loader)
        val en = ResourceBundle.getBundle("messages.AutoJs6Bundle", Locale.ROOT, loader)
        assertTrue(zh.getString("connection.handshake.host.too.old").contains("版本过低"))
        assertTrue(en.getString("connection.handshake.host.too.old").contains("too old"))
    }
}
