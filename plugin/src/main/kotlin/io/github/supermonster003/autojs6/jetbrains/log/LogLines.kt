package io.github.supermonster003.autojs6.jetbrains.log

/**
 * Levels of AutoJs6 console lines (`HH:mm:ss.SSS/<L>: ...`, AutoJs6 `ConsoleLogFormat`). [setting] is the value of
 * the setting "Default log level" (`verbose` ... `error`); `A` (assert) has none and always passes the error filter.
 */
enum class DeviceLogLevel(val letter: Char, val setting: String?) {
    VERBOSE('V', "verbose"),
    DEBUG('D', "debug"),
    INFO('I', "info"),
    WARN('W', "warn"),
    ERROR('E', "error"),
    ASSERT('A', null);

    /** Shown when the filter is [threshold]. */
    fun passes(threshold: DeviceLogLevel): Boolean = ordinal >= threshold.ordinal

    companion object {
        /** Choices of the level filter, lowest first. */
        val FILTERS: List<DeviceLogLevel> = entries.filter { it.setting != null }

        fun ofLetter(letter: Char): DeviceLogLevel? = entries.firstOrNull { it.letter == letter }

        /** Unknown or missing values show everything. */
        fun ofSetting(value: String?): DeviceLogLevel = FILTERS.firstOrNull { it.setting == value } ?: VERBOSE
    }
}

/**
 * One `log` frame (one console line on the device; stack traces arrive as one frame with several lines), or a line the
 * plugin writes itself ([system]: connected, disconnected), which every level filter shows.
 */
data class LogEntry(val level: DeviceLogLevel, val text: String, val system: Boolean = false)

/** Parses `log` frames (P3.5). Pure, so that unit tests cover it without an IDE. */
object LogLines {

    /** `12:34:56.789/E: `; the time part is lenient (digits and separators) because the pattern can change. */
    private val PREFIX = Regex("""^[0-9][0-9:.\- ]{3,30}/([VDIWEA]): """)

    fun levelOf(frame: String): DeviceLogLevel? = PREFIX.find(frame)?.groupValues?.get(1)?.single()?.let(DeviceLogLevel::ofLetter)

    /**
     * A frame without the level prefix keeps the level of the frame before it (continuation of a multi-part message),
     * or [DeviceLogLevel.INFO] when there is none. Trailing line breaks are dropped; the console adds one.
     */
    fun parse(frame: String, previous: DeviceLogLevel?): LogEntry {
        val text = frame.trimEnd('\r', '\n')
        return LogEntry(levelOf(text) ?: previous ?: DeviceLogLevel.INFO, text)
    }
}

/** A source position found in a log line: characters [start] until [end] of the line, 1-based [line] and [column]. */
data class SourceLocation(val start: Int, val end: Int, val path: String, val line: Int, val column: Int?)

/**
 * Finds `file:line` positions in log lines (P3.5): Rhino messages `(main.js#3)`, stack lines `at $remote/main.js:3`,
 * `main.js:3:7`, Windows and device paths. Only script extensions AutoJs6 runs (and TypeScript sources) count, so that
 * times and ports are not taken for positions.
 */
object LogLocations {

    private const val EXTENSIONS = "js|mjs|cjs|jsx|ts|mts|cts|tsx|lua|py|auto"

    private val PATTERN = Regex(
        """((?:[A-Za-z]:[\\/])?(?:[^\s()\[\]{}'"`<>|*?:#,;]*[\\/])?[^\s()\[\]{}'"`<>|*?:#,;\\/]+\.(?:$EXTENSIONS))(?:#|:)(\d{1,7})(?::(\d{1,5}))?(?![\w.])"""
    )

    fun find(line: String): List<SourceLocation> = PATTERN.findAll(line).mapNotNull { match ->
        val lineNumber = match.groupValues[2].toIntOrNull()?.takeIf { it >= 1 } ?: return@mapNotNull null
        val column = match.groupValues[3].takeIf { it.isNotEmpty() }?.toIntOrNull()?.takeIf { it >= 1 }
        SourceLocation(match.range.first, match.range.last + 1, match.groupValues[1], lineNumber, column)
    }.toList()

    /**
     * Path segments of a device or local path: `$remote/` (AutoJs6 names of scripts sent by IDEs), `file://`, `./`
     * and the separators are dropped. The last segment is the file name.
     */
    fun segments(path: String): List<String> {
        var normalized = path.trim().replace('\\', '/')
        normalized = normalized.removePrefix("file:")
        return normalized.split('/').filter { it.isNotEmpty() && it != "." && it != REMOTE_ROOT }
    }

    /** How many trailing segments [candidate] (a local path) shares with [segments]; 0 when the file names differ. */
    fun matchLength(candidate: List<String>, segments: List<String>, ignoreCase: Boolean): Int {
        var count = 0
        while (count < candidate.size && count < segments.size) {
            if (!candidate[candidate.size - 1 - count].equals(segments[segments.size - 1 - count], ignoreCase)) break
            count++
        }
        return count
    }

    /** First segment of the names AutoJs6 gives scripts sent by IDEs (`$remote/main.js`). */
    const val REMOTE_ROOT: String = "\$remote"
}
