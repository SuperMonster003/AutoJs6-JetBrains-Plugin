package io.github.supermonster003.autojs6.jetbrains.log

import com.intellij.execution.filters.Filter
import com.intellij.execution.filters.OpenFileHyperlinkInfo
import com.intellij.execution.ui.ConsoleView
import com.intellij.execution.ui.ConsoleViewContentType
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project

/**
 * The log of one device in one project (P3.4): the entries since the device first connected (bounded), and the console
 * of its tab while the tab exists. Entries are kept so that the level filter can be changed afterwards (the console is
 * cleared and filled again) and so that lines that arrive before the tab exists are not lost. Thread-safe: frames
 * arrive on protocol threads; [ConsoleView.print] may be called from any thread.
 */
class DeviceLogChannel internal constructor(val deviceId: String, deviceName: String, private val threshold: () -> DeviceLogLevel) {

    @Volatile
    var deviceName: String = deviceName
        internal set

    /** `false` after the device disconnected; the tab is kept and marked (setting "Remove the log tab ..." off). */
    @Volatile
    var connected: Boolean = true
        internal set

    private val lock = Any()
    private val entries = ArrayDeque<LogEntry>()
    private var chars = 0L
    private var lastLevel: DeviceLogLevel? = null
    private var console: ConsoleView? = null

    /** Number of frames received (also those trimmed from the buffer), for tests and the E3 check. */
    @Volatile
    var received: Long = 0
        private set

    fun append(frame: String) {
        synchronized(lock) {
            val entry = LogLines.parse(frame, lastLevel)
            lastLevel = entry.level
            received++
            add(entry)
        }
    }

    /** A line of the plugin itself (connected, disconnected), shown whatever the level filter. */
    fun appendSystem(text: String) {
        synchronized(lock) { add(LogEntry(DeviceLogLevel.INFO, text, system = true)) }
    }

    fun snapshot(): List<LogEntry> = synchronized(lock) { entries.toList() }

    /** Entries the current level filter shows. */
    fun visibleEntries(): List<LogEntry> = synchronized(lock) { entries.filter { isVisible(it) } }

    fun clear() {
        synchronized(lock) {
            entries.clear()
            chars = 0
            console?.clear()
        }
    }

    internal fun attach(view: ConsoleView) {
        synchronized(lock) {
            console = view
            replay(view)
        }
    }

    internal fun detach(view: ConsoleView) {
        synchronized(lock) {
            if (console === view) console = null
        }
    }

    /** The level filter changed: print again what it shows now. */
    internal fun refilter() {
        synchronized(lock) {
            val view = console ?: return
            view.clear()
            replay(view)
        }
    }

    private fun add(entry: LogEntry) {
        entries.addLast(entry)
        chars += entry.text.length
        while (entries.size > MAX_ENTRIES || (chars > MAX_CHARS && entries.size > 1)) chars -= entries.removeFirst().text.length
        console?.let { print(it, entry) }
    }

    private fun replay(view: ConsoleView) {
        entries.forEach { print(view, it) }
    }

    private fun isVisible(entry: LogEntry): Boolean = entry.system || entry.level.passes(threshold())

    private fun print(view: ConsoleView, entry: LogEntry) {
        if (isVisible(entry)) view.print(entry.text + "\n", contentType(entry))
    }

    companion object {
        /** Bounds of the buffer kept for filtering (the console trims its own text by the IDE cycle buffer setting). */
        const val MAX_ENTRIES: Int = 20_000
        const val MAX_CHARS: Long = 4_000_000

        fun contentType(entry: LogEntry): ConsoleViewContentType = if (entry.system) ConsoleViewContentType.SYSTEM_OUTPUT else when (entry.level) {
            DeviceLogLevel.VERBOSE -> ConsoleViewContentType.LOG_VERBOSE_OUTPUT
            DeviceLogLevel.DEBUG -> ConsoleViewContentType.LOG_DEBUG_OUTPUT
            DeviceLogLevel.INFO -> ConsoleViewContentType.LOG_INFO_OUTPUT
            DeviceLogLevel.WARN -> ConsoleViewContentType.LOG_WARNING_OUTPUT
            DeviceLogLevel.ERROR, DeviceLogLevel.ASSERT -> ConsoleViewContentType.LOG_ERROR_OUTPUT
        }
    }
}

/** `file:line` hyperlinks in device logs (P3.5), resolved through [AutoJs6LogSources]; unmapped paths stay plain text. */
class AutoJs6LogFilter(private val project: Project) : Filter, DumbAware {

    override fun applyFilter(line: String, entireLength: Int): Filter.Result? {
        val locations = LogLocations.find(line)
        if (locations.isEmpty()) return null
        val sources = AutoJs6LogSources.getInstance(project)
        val offset = entireLength - line.length
        val items = locations.mapNotNull { location ->
            val file = sources.resolve(location.path) ?: return@mapNotNull null
            val info = OpenFileHyperlinkInfo(project, file, location.line - 1, (location.column ?: 1) - 1)
            Filter.ResultItem(offset + location.start, offset + location.end, info)
        }
        return if (items.isEmpty()) null else Filter.Result(items)
    }
}
