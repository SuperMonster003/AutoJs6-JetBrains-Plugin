package io.github.supermonster003.autojs6.jetbrains.companion

import java.util.Locale

/** What a stage of the progress is; [CompanionMessages.stage] makes its text from the bundle key [key]. */
enum class StageKind {
    PREPARING,
    DONE,
    INCOMPLETE,
    FAILED,
    PLANNED,
    CANCELLED,
    INSTALLING,
    DOWNLOADING,
    SENDING,
    APPLYING,
    FOUND,
    WRITING,
    CHECKING,
    ;

    val key: String get() = "companion.progress." + name.lowercase(Locale.ROOT)
}

/**
 * One stage: [subject] is a short plugin name (or the phase of a task), [detail] a version name, [number] a percent, a
 * size or a count of entries, as [kind] needs them.
 */
data class ProgressStage(val kind: StageKind, val subject: String? = null, val detail: String? = null, val number: Long? = null)

/**
 * What the progress shows now (P10.2, like the progress notification of the VSCode extension 1.3.0): [ended] of [total]
 * devices have ended, and the [stage] of the device of the latest event ([serial] `null` for work shared by the devices,
 * and for build).
 */
data class ProgressView(val total: Int, val ended: Int, val serial: String?, val stage: ProgressStage?) {
    /** `ended / total`, or `null` for an indeterminate progress bar (build, and deploy before its devices are chosen). */
    val fraction: Double? get() = if (total > 0) ended.toDouble() / total else null
}

/**
 * The progress of one deploy or build with `--events` (command line 1.2.0, P10.2, T47): takes the events of the lines
 * one by one (on the reader thread of stdout) and keeps the devices of the start line, the devices that have ended, the
 * latest stage, whether the cancel event came, and the last line (`result` or `error`). Events of a type or a status it
 * does not know are counted in [ignored] and change nothing.
 */
class CompanionProgress {

    private val serials = ArrayList<String>()
    private val ended = LinkedHashSet<String>()
    private var latestSerial: String? = null
    private var latestStage: ProgressStage? = null

    /** The last line (`result` or `error`), once it has come. */
    @Volatile
    var terminal: CompanionProgressEvent? = null
        private set

    /** The command line has sent its cancel event (it is stopping after the steps under way). */
    @Volatile
    var cancelSeen: Boolean = false
        private set

    @Volatile
    var ignored: Int = 0
        private set

    /** Takes [event]; `true` when the view has changed. */
    @Synchronized
    fun accept(event: CompanionProgressEvent): Boolean {
        when (event.type) {
            CompanionProgressEvent.TYPE_START -> {
                serials.clear()
                event.serials?.let { serials += it.distinct() }
                return true
            }
            CompanionProgressEvent.TYPE_RESULT, CompanionProgressEvent.TYPE_ERROR -> {
                terminal = event
                return false
            }
            TYPE_CANCEL -> {
                cancelSeen = true
                return false
            }
        }
        val stage = stageOf(event)
        if (stage == null) {
            ignored++
            return false
        }
        val serial = event.serial
        if (event.type == TYPE_DEVICE && stage.kind != StageKind.PREPARING && serial != null) ended += serial
        latestSerial = serial
        latestStage = stage
        return true
    }

    @Synchronized
    fun view(): ProgressView =
        ProgressView(serials.size, if (serials.isEmpty()) ended.size else ended.count { it in serials }, latestSerial, latestStage)

    /**
     * The run as the reports read it: the report of the `result` line as stdout (the JSON `--json` prints), or empty
     * stdout when the stream ended with `error` or without a last line. The exit status is the one of the process.
     */
    fun toRun(run: CompanionRun): CompanionRun = CompanionRun(run.exitCode, terminal?.report.orEmpty(), run.stderr)

    companion object {
        const val TYPE_DEVICE: String = "device"
        const val TYPE_CANCEL: String = "cancel"

        /** The package name of AutoJs6, shown as `AutoJs6`. */
        const val HOST_PACKAGE: String = "org.autojs.autojs6"

        private const val PLUGIN_PREFIX = "io.github.supermonster003.autojs6.plugin."

        /** `io.github.supermonster003.autojs6.plugin.mcp.server` -> `mcp.server`, `org.autojs.autojs6` -> `AutoJs6`. */
        fun shortName(packageName: String): String = when {
            packageName == HOST_PACKAGE -> "AutoJs6"
            packageName.startsWith(PLUGIN_PREFIX) -> packageName.removePrefix(PLUGIN_PREFIX)
            else -> packageName
        }

        /** The stage [event] shows, or `null` for an event that shows none (an unknown type or status). */
        fun stageOf(event: CompanionProgressEvent): ProgressStage? = when (event.type) {
            TYPE_DEVICE -> when (event.status) {
                "started" -> StageKind.PREPARING
                "done" -> StageKind.DONE
                "incomplete" -> StageKind.INCOMPLETE
                "failed" -> StageKind.FAILED
                "planned" -> StageKind.PLANNED
                "cancelled" -> StageKind.CANCELLED
                else -> null
            }?.let { ProgressStage(it) }
            "install" -> event.packageName?.let { ProgressStage(StageKind.INSTALLING, shortName(it)) }
            "download" -> event.packageName?.let { ProgressStage(StageKind.DOWNLOADING, shortName(it), number = (event.percent ?: 0).coerceIn(0, 100).toLong()) }
            "inbox" -> ProgressStage(StageKind.SENDING, number = event.bytes ?: 0L)
            "task" -> ProgressStage(StageKind.APPLYING, subject = event.phase?.takeIf { it.isNotEmpty() } ?: event.state.orEmpty())
            "resolve" -> event.packageName?.let { ProgressStage(StageKind.FOUND, shortName(it), event.versionName.orEmpty()) }
            "write" -> ProgressStage(StageKind.WRITING, number = (event.entries ?: 0).toLong())
            "check" -> ProgressStage(StageKind.CHECKING)
            else -> null
        }
    }
}
