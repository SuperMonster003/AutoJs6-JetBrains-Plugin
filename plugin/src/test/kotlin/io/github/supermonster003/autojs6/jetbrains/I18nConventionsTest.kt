package io.github.supermonster003.autojs6.jetbrains

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P6.7 (D8, T16, T91): every user-visible text of the plugin goes through `AutoJs6Bundle`, over all packages of
 * `plugin/src/main`. Complements [BundleConventionsTest] (both languages have the same keys, ASCII punctuation).
 *
 * - Kotlin: no string literal with Chinese characters, and no text literal handed to a UI sink (labels, buttons, the
 *   Kotlin UI DSL, titles, descriptions, notifications, progress titles). Log lines and exception details are not UI
 *   texts; exception details that reach the user are wrapped by a bundle text such as `... failed: {0}`.
 * - XML: no `text`, `description` or `displayName` attributes; every action has `action.<id>.text`, and every key
 *   used by the descriptors or by literal `message("...")` calls exists.
 * - No bundle key is left unused.
 */
class I18nConventionsTest {

    private val main: File = TextConventions.resourcesDir.resolve("..").canonicalFile
    private val kotlinFiles: List<File> = main.resolve("kotlin").walkTopDown().filter { it.isFile && it.extension == "kt" }.sortedBy { it.path }.toList()
    private val descriptors: List<File> = TextConventions.resourcesDir.resolve("META-INF").listFiles { file -> file.extension == "xml" }!!.sortedBy { it.name }

    private val bundleKeys: Set<String> = TextConventions.resourcesDir.resolve("messages/AutoJs6Bundle.properties").readLines(Charsets.UTF_8)
        .filter { it.isNotBlank() && !it.trimStart().startsWith("#") && '=' in it }
        .map { it.substringBefore('=').trim() }
        .toSet()

    private val stringLiteral = Regex(""""(?:[^"\\\n]|\\.)*"""")

    /** Kotlin source without comments, string contents kept (block comments, KDoc and line comments removed). */
    private fun code(file: File): String {
        val text = file.readText(Charsets.UTF_8)
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                text.startsWith("\"\"\"", i) -> {
                    val end = text.indexOf("\"\"\"", i + 3).let { if (it < 0) text.length else it + 3 }
                    out.append(text, i, end)
                    i = end
                }
                c == '"' -> {
                    var j = i + 1
                    while (j < text.length && text[j] != '"' && text[j] != '\n') j += if (text[j] == '\\') 2 else 1
                    val end = minOf(j + 1, text.length)
                    out.append(text, i, end)
                    i = end
                }
                c == '\'' && i + 2 < text.length && (text[i + 2] == '\'' || text[i + 1] == '\\') -> {
                    val end = text.indexOf('\'', i + 2).let { if (it < 0) text.length else it + 1 }
                    out.append(text, i, end)
                    i = end
                }
                text.startsWith("//", i) -> {
                    val end = text.indexOf('\n', i).let { if (it < 0) text.length else it }
                    i = end
                }
                text.startsWith("/*", i) -> {
                    val end = text.indexOf("*/", i + 2).let { if (it < 0) text.length else it + 2 }
                    text.substring(i, end).count { it == '\n' }.let { lines -> repeat(lines) { out.append('\n') } }
                    i = end
                }
                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        return out.toString()
    }

    private fun lineOf(text: String, offset: Int): Int = text.substring(0, offset).count { it == '\n' } + 1

    private fun relative(file: File): String = file.relativeTo(main).invariantSeparatorsPath

    /** Units shown next to numbers in every language. */
    private val units = setOf("px", "ms", "dp", "KB", "MB", "GB")

    /** Words or Chinese characters outside string templates (`"${slider.value} px"` and `"$host:$port"` are not texts). */
    private fun isText(literal: String): Boolean {
        val plain = literal.replace(Regex("""\$\{[^}]*}"""), " ").replace(Regex("""\$\w+"""), " ")
        return Regex("[A-Za-z]{2,}").findAll(plain).any { it.value !in units } || plain.any { it.code in 0x4E00..0x9FFF }
    }

    /** Language names written in their own language: the language setting lists them so whatever the plugin language. */
    private val autonyms = setOf("\"简体中文\"")

    @Test
    fun noChineseInKotlinCode() {
        val offenders = kotlinFiles.flatMap { file ->
            val code = code(file)
            stringLiteral.findAll(code).filter { match -> match.value !in autonyms && match.value.any { it.code in 0x3400..0x9FFF } }
                .map { "${relative(file)}:${lineOf(code, it.range.first)} ${it.value}" }.toList()
        }
        assertEquals("Chinese text belongs in AutoJs6Bundle_zh_CN.properties", emptyList<String>(), offenders)
    }

    /** Calls and assignments whose string argument is shown to the user. */
    private val sinks: List<Regex> = listOf(
        // Swing and platform components with a text constructor argument.
        Regex("""\b(?:JBLabel|JLabel|JButton|JCheckBox|JBCheckBox|JRadioButton|JBRadioButton|TitledSeparator|ActionLink|HyperlinkLabel|JBTextArea|JMenuItem)\(\s*("(?:[^"\\\n]|\\.)*")"""),
        // Text properties and setters.
        Regex("""\.(?:text|toolTipText|title|description|emptyText\.text|presentableText|locationString)\s*=\s*("(?:[^"\\\n]|\\.)*")"""),
        Regex("""\b(?:setText|setToolTipText|setTitle|setDescription|appendText|setEmptyText|setPresentableText)\(\s*("(?:[^"\\\n]|\\.)*")"""),
        // Kotlin UI DSL.
        Regex("""\b(?:row|label|checkBox|button|comment|rowComment|group|collapsibleGroup|radioButton|link|browserLink|buttonsGroup|contextHelp|text)\(\s*("(?:[^"\\\n]|\\.)*")"""),
        // Notifications.
        Regex("""\bConnectionNotifications\.\w+\([^,()]*,\s*("(?:[^"\\\n]|\\.)*")"""),
        Regex("""\bcreateNotification\(\s*("(?:[^"\\\n]|\\.)*")"""),
        Regex("""\bNotification\([^,()]*,\s*("(?:[^"\\\n]|\\.)*")"""),
        // Progress titles and texts.
        Regex("""\bBackgroundable\([^,()]*,\s*("(?:[^"\\\n]|\\.)*")"""),
        Regex("""\bindicator\??\.(?:text|text2)\s*=\s*("(?:[^"\\\n]|\\.)*")"""),
        Regex("""\bwithBackgroundProgress\([^,()]*,\s*("(?:[^"\\\n]|\\.)*")"""),
        Regex("""\bsetTitle\(\s*("(?:[^"\\\n]|\\.)*")"""),
        Regex("""\b(?:init|super)\s*\(\s*("(?:[^"\\\n]|\\.)*")"""),
    )

    /** Calls whose string arguments are all shown to the user: dialogs (message, title, button texts). */
    private val dialogCalls: List<Regex> = listOf(
        Regex("""\bMessages\.\w+\("""),
        Regex("""\bMessageDialogBuilder\.\w+\("""),
    )

    /** String literals passed directly to the call whose `(` is at [open]; nested calls such as `message("key")` are skipped. */
    private fun directLiterals(code: String, open: Int): List<Pair<Int, String>> {
        val literals = mutableListOf<Pair<Int, String>>()
        var depth = 0
        var i = open
        while (i < code.length) {
            val c = code[i]
            when {
                c == '"' -> {
                    val end = if (code.startsWith("\"\"\"", i)) {
                        code.indexOf("\"\"\"", i + 3).let { if (it < 0) code.length else it + 3 }
                    } else {
                        var j = i + 1
                        while (j < code.length && code[j] != '"' && code[j] != '\n') j += if (code[j] == '\\') 2 else 1
                        minOf(j + 1, code.length)
                    }
                    if (depth == 1) literals += i to code.substring(i, end)
                    i = end
                    continue
                }
                c == '(' || c == '[' || c == '{' -> depth++
                c == ')' || c == ']' || c == '}' -> if (--depth == 0) return literals
            }
            i++
        }
        return literals
    }

    @Test
    fun noHardcodedUiTextInKotlinCode() {
        val offenders = kotlinFiles.flatMap { file ->
            val code = code(file)
            val assigned = sinks.flatMap { sink ->
                sink.findAll(code).mapNotNull { match ->
                    val literal = match.groups[1] ?: return@mapNotNull null
                    if (!isText(literal.value)) return@mapNotNull null
                    "${relative(file)}:${lineOf(code, literal.range.first)} ${match.value.trim()}"
                }.toList()
            }
            val passed = dialogCalls.flatMap { call ->
                call.findAll(code).flatMap { match ->
                    directLiterals(code, match.range.last).filter { isText(it.second) }
                        .map { (offset, literal) -> "${relative(file)}:${lineOf(code, offset)} ${match.value}... $literal" }
                }.toList()
            }
            assigned + passed
        }.distinct()
        assertEquals("User-visible text belongs in AutoJs6Bundle", emptyList<String>(), offenders)
    }

    private val attribute = Regex("""\b(text|description|displayName)\s*=\s*"([^"]*)"""")

    @Test
    fun descriptorsUseBundleKeys() {
        val offenders = descriptors.flatMap { file ->
            val xml = file.readText(Charsets.UTF_8).replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
            attribute.findAll(xml).map { "${file.name}: ${it.value}" }.toList()
        }
        assertEquals("Descriptor texts come from the bundle (key=..., action.<id>.text)", emptyList<String>(), offenders)
    }

    private fun descriptorXml(): String = descriptors.joinToString("\n") { it.readText(Charsets.UTF_8).replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "") }

    private fun actionIds(xml: String): List<String> = Regex("""<action\b[^>]*\bid\s*=\s*"([^"]+)"""").findAll(xml).map { it.groupValues[1] }.toList()

    @Test
    fun everyActionAndUsedKeyHasABundleText() {
        val xml = descriptorXml()
        val missing = mutableListOf<String>()
        for (id in actionIds(xml)) if ("action.$id.text" !in bundleKeys) missing += "action.$id.text"
        for (group in Regex("""<group\b[^>]*>""").findAll(xml)) {
            val id = Regex("""\bid\s*=\s*"([^"]+)"""").find(group.value)?.groupValues?.get(1) ?: continue
            if (Regex("""\bpopup\s*=\s*"true"""").containsMatchIn(group.value) && "group.$id.text" !in bundleKeys) missing += "group.$id.text"
        }
        Regex("""\bkey\s*=\s*"([^"]+)"""").findAll(xml).forEach { if (it.groupValues[1] !in bundleKeys) missing += it.groupValues[1] }
        val call = Regex("""\b(?:message|lazyMessage|ideMessage)\(\s*"([^"$]+)"|\bmessageIn\([^,()]+,\s*"([^"$]+)"""")
        for (file in kotlinFiles) {
            val code = code(file)
            call.findAll(code).forEach { match ->
                val key = match.groupValues[1].ifEmpty { match.groupValues[2] }
                // A prefix completed at run time, for example "settings.adb.source." + name, needs some key.
                val found = if (key.endsWith('.')) bundleKeys.any { it.startsWith(key) } else key in bundleKeys
                if (!found) missing += "${relative(file)}:${lineOf(code, match.range.first)} $key"
            }
        }
        assertEquals("Missing in AutoJs6Bundle.properties", emptyList<String>(), missing.distinct())
    }

    @Test
    fun noUnusedBundleKeys() {
        val xml = descriptorXml()
        val used = HashSet<String>()
        for (id in actionIds(xml)) {
            used += "action.$id.text"
            used += "action.$id.description"
        }
        Regex("""<group\b[^>]*\bid\s*=\s*"([^"]+)"""").findAll(xml).forEach {
            used += "group.${it.groupValues[1]}.text"
            used += "group.${it.groupValues[1]}.description"
        }
        Regex("""\bkey\s*=\s*"([^"]+)"""").findAll(xml).forEach { used += it.groupValues[1] }
        // The platform reads the stripe title of a tool window from toolwindow.stripe.<id, spaces as underscores>.
        Regex("""<toolWindow\b[^>]*\bid\s*=\s*"([^"]+)"""").findAll(xml).forEach { used += "toolwindow.stripe." + it.groupValues[1].replace(' ', '_') }
        // Keys built at run time: a literal prefix followed by a template ("settings.language.$value") or by `+`.
        val prefixes = mutableSetOf<String>()
        val keyPrefix = Regex("""[a-z][\w.]*\.""")
        for (file in kotlinFiles) {
            for (literal in stringLiteral.findAll(code(file))) {
                val value = literal.value.removeSurrounding("\"")
                used += value
                if ('$' in value) prefixes += value.substringBefore('$')
                if (keyPrefix.matches(value)) prefixes += value
            }
        }
        val unused = bundleKeys.filter { key -> key !in used && prefixes.none { it.length > 3 && it.endsWith('.') && key.startsWith(it) } }
        assertEquals("Unused keys in AutoJs6Bundle.properties", emptyList<String>(), unused.sorted())
    }

    @Test
    fun theCheckCoversAllPackages() {
        val packages = kotlinFiles.map { it.parentFile.relativeTo(main.resolve("kotlin")).invariantSeparatorsPath }.toSet()
        assertTrue(packages.toString(), packages.size >= 10)
        assertTrue(packages.any { it.endsWith("/extras") } && packages.any { it.endsWith("/connection") } && packages.any { it.endsWith("/project") })
    }
}
