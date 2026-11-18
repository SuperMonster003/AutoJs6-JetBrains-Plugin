package io.github.supermonster003.autojs6.jetbrains

import java.io.File

/** Shared helpers for the convention tests (no IDE needed). */
internal object TextConventions {

    /** `plugin/src/main/resources`, passed by Gradle so that the tests do not depend on the working directory. */
    val resourcesDir: File by lazy {
        val path = System.getProperty("autojs6.resourcesDir") ?: error("System property autojs6.resourcesDir is not set (see plugin/build.gradle.kts)")
        File(path).also { check(it.isDirectory) { "Not a directory: $it" } }
    }

    private val punctuationTypes: Set<Byte> = setOf(
        Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION, Character.START_PUNCTUATION,
        Character.END_PUNCTUATION, Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION,
        Character.OTHER_PUNCTUATION,
    )

    /**
     * Non-ASCII punctuation as defined in COMMON_AGENTS.md: Unicode category P* except U+00B7,
     * arrows U+2190-U+21FF, ideographic space U+3000 and full-width forms U+FF01-U+FF65.
     */
    fun nonAsciiPunctuation(text: String): List<String> = text.codePoints().toArray().filter { code ->
        code > 127 && code != 0x00B7 && (
            Character.getType(code).toByte() in punctuationTypes ||
                code in 0x2190..0x21FF || code == 0x3000 || code in 0xFF01..0xFF65
            )
    }.map { "U+%04X".format(it) }
}
