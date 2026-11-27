package io.github.supermonster003.autojs6.jetbrains.companion

import com.intellij.notification.NotificationType
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle.message
import java.util.Locale

/**
 * The texts of the companion pack commands: the frame is localized (English / Simplified Chinese), the messages, hints
 * and codes the command line writes are its English texts and are shown as they are (P9.3, like the VSCode extension).
 */
object CompanionMessages {

    private const val INDENT = "  "

    fun problem(e: CompanionUnavailable): String = when (e.problem) {
        CompanionProblem.NOT_FOUND -> message("companion.cli.not.found")
        CompanionProblem.CONFIGURED_MISSING -> message("companion.cli.configured.missing", e.detail)
        CompanionProblem.NOT_EXECUTABLE -> message("companion.cli.not.executable", e.detail)
        CompanionProblem.NODE_MISSING -> message("companion.cli.node.missing", e.detail.ifEmpty { "node" })
        CompanionProblem.NO_VERSION -> message("companion.cli.no.version", e.detail)
        CompanionProblem.TOO_OLD -> message("companion.cli.too.old", e.detail, CompanionVersion.MINIMUM.toString())
        CompanionProblem.START_FAILED -> message("companion.cli.start.failed", e.detail)
    }

    fun exit(code: Int): String = message("companion.exit.line", code, message(CompanionExit.of(code).messageKey))

    fun permissionLabel(id: String): String =
        if (id in CompanionOptions.PERMISSION_IDS) message("companion.permission.$id") else id

    fun bytes(size: Long): String = when {
        size < 1024 -> "$size B"
        size < 1024 * 1024 -> String.format(Locale.ROOT, "%.1f KB", size / 1024.0)
        else -> String.format(Locale.ROOT, "%.1f MB", size / (1024.0 * 1024.0))
    }

    private fun seconds(ms: Long): String = String.format(Locale.ROOT, "%.1f", ms / 1000.0)

    private fun list(items: List<String>): String = items.joinToString(", ").ifEmpty { message("companion.none") }

    /* Inspect (P9.3). */

    fun inspectLines(report: InspectReport, facts: CompanionPackFacts?): List<String> {
        val lines = ArrayList<String>()
        lines += message("companion.inspect.pack", facts?.name?.ifEmpty { null } ?: "-", report.pack)
        lines += message("companion.inspect.size", bytes(report.bytes), report.entries, report.formatVersion?.toString() ?: "-")
        if (facts != null) lines += message("companion.inspect.created", facts.createdAt.ifEmpty { "-" }, facts.hostVersionName.ifEmpty { "-" })
        val notes = report.indexNotes.orEmpty().associateBy { it.packageName }
        lines += message("companion.inspect.plugins", report.plugins.size)
        for (plugin in report.plugins) {
            val parts = mutableListOf(message(if (plugin.embedded) "companion.inspect.plugin.embedded" else "companion.inspect.plugin.listed"))
            notes[plugin.packageName]?.let { note ->
                if (note.latestVersionCode != null) parts += message("companion.inspect.plugin.latest", note.latestVersionName.orEmpty(), note.latestVersionCode)
                if (note.replacement != null) parts += message("companion.inspect.plugin.replacement", note.replacement)
            }
            lines += INDENT + message("companion.inspect.plugin", plugin.packageName, plugin.versionCode, parts.joinToString(", "))
        }
        val settings = report.settings
        if (settings == null) {
            lines += message("companion.inspect.settings.none")
        } else {
            val sealed = if (settings.sealed) message("companion.inspect.settings.sealed") else ""
            lines += message("companion.inspect.settings", settings.categories, settings.plugins, sealed)
            facts?.settings?.let {
                lines += INDENT + message("companion.inspect.categories", list(it.categories))
                if (it.pluginIds.isNotEmpty()) lines += INDENT + message("companion.inspect.plugin.settings", list(it.pluginIds))
            }
        }
        lines += message("companion.inspect.permissions", report.permissions)
        lines += message("companion.inspect.files", report.files)
        if (report.unofficial.isNotEmpty()) lines += message("companion.inspect.unofficial", report.unofficial.joinToString(", ") { it.packageName })
        if (report.indexError != null) lines += message("companion.inspect.index.error", report.indexError)
        if (report.warnings.isNotEmpty()) {
            lines += message("companion.inspect.warnings", report.warnings.size)
            report.warnings.forEach { lines += INDENT + "${it.code}: ${it.message}" }
        }
        if (report.problems.isNotEmpty()) {
            lines += message("companion.inspect.problems", report.problems.size)
            report.problems.forEach { lines += INDENT + "${it.code}: ${it.message}" }
        }
        lines += message(if (report.problems.isEmpty() && report.structurePassed) "companion.inspect.result.pass" else "companion.inspect.result.fail")
        return lines
    }

    fun inspectNotice(report: InspectReport, file: String): Pair<NotificationType, String> {
        val problems = report.problems.size
        val warnings = report.warnings.size
        val text = when {
            problems > 0 || !report.structurePassed -> message("companion.notify.inspect.failed", file, problems)
            warnings > 0 -> message("companion.notify.inspect.warnings", file, warnings)
            else -> message("companion.notify.inspect.passed", file)
        }
        val index = if (report.indexError != null) "\n" + message("companion.notify.inspect.index") else ""
        val type = when {
            problems > 0 || !report.structurePassed -> NotificationType.ERROR
            warnings > 0 || report.indexError != null -> NotificationType.WARNING
            else -> NotificationType.INFORMATION
        }
        return type to text + index
    }

    /* Deploy (P9.4). */

    fun deployLines(report: DeployReport): List<String> {
        val lines = ArrayList<String>()
        for (device in report.devices) {
            val status = message("companion.device.status.${device.status.lowercase(Locale.ROOT)}".takeIf { device.status in STATUSES } ?: "companion.device.status.other", device.status)
            lines += message("companion.deploy.device", device.serial, device.model.ifEmpty { "-" }, device.release.ifEmpty { "-" }, status, seconds(device.durationMs))
            device.host?.let { lines += INDENT + outcome(it) }
            device.plugins.forEach { lines += INDENT + outcome(it) }
            device.grants.forEach { lines += INDENT + outcome(it.copy(name = permissionLabel(it.name))) }
            device.settings?.let { lines += INDENT + settingsLine(it) }
            if (device.files.isNotEmpty()) lines += INDENT + filesLine(device.files)
            if (device.undone.isNotEmpty()) lines += INDENT + message("companion.deploy.undone", device.undone.joinToString(", "))
            device.error?.let { error ->
                lines += INDENT + message("companion.deploy.error", error.step, error.message)
                if (!error.hint.isNullOrBlank()) lines += INDENT + message("companion.deploy.hint", error.hint)
                // T166: AutoJs6 older than 6.8.1 has no companion pack support; the command line stops at its step "host".
                if (error.step == "host") lines += INDENT + message("companion.deploy.host.upgrade")
            }
            device.notes.forEach { lines += INDENT + it }
        }
        val s = report.summary
        lines += when {
            report.dryRun -> message("companion.deploy.summary.dry", s.devices, s.planned, s.failed)
            s.cancelled > 0 -> message("companion.deploy.summary.cancelled", s.devices, s.done, s.cancelled, s.incomplete, s.failed, seconds(report.durationMs))
            else -> message("companion.deploy.summary", s.devices, s.done, s.incomplete, s.failed, seconds(report.durationMs))
        }
        return lines
    }

    /**
     * What the safe cancel left out (P10.5, like the VSCode extension 1.3.0), device by device: the items of `undone`
     * that end with `: CANCELLED` (AutoJs6, a plugin, a permission, and the steps without an item of their own), or no
     * lines when nothing was left out.
     */
    fun cancelledLines(report: DeployReport): List<String> {
        val devices = report.devices.map { it.serial to cancelledItems(it) }.filter { it.second.isNotEmpty() }
        if (devices.isEmpty()) return emptyList()
        return listOf(message("companion.deploy.cancelled.title")) + devices.map { (serial, items) -> INDENT + serial + ": " + items.joinToString("; ") }
    }

    fun cancelledItems(device: DeviceReport): List<String> = device.undone.mapNotNull { entry ->
        val what = CANCELLED_ITEM.matchEntire(entry)?.groupValues?.get(1) ?: return@mapNotNull null
        when {
            what == "AutoJs6" -> message("companion.deploy.cancelled.host")
            what.startsWith("plugin ") -> message("companion.deploy.cancelled.plugin", what.removePrefix("plugin "))
            what.startsWith("permission ") -> message("companion.deploy.cancelled.permission", permissionLabel(what.removePrefix("permission ")))
            what == "device" -> message("companion.deploy.cancelled.device")
            what == "plugins" -> message("companion.deploy.cancelled.plugins")
            what == "permissions" -> message("companion.deploy.cancelled.permissions")
            what == "apply" -> message("companion.deploy.cancelled.apply")
            else -> what
        }
    }

    /**
     * The settings of the pack on one device (F15), like the summary of the command line: imported, left out, locked,
     * missing from the pack, whether the password was used, and whether the device can undo the import.
     */
    private fun settingsLine(s: SettingsResult): String {
        val parts = ArrayList<String>()
        parts += message("companion.deploy.settings.result", s.state, s.categories.size, s.plugins.size)
        val leftOut = s.leftOut + s.leftOutPlugins.map(::shortName)
        if (leftOut.isNotEmpty()) parts += message("companion.deploy.settings.left.out", leftOut.joinToString(", "))
        val locked = s.locked + s.lockedPlugins.map(::shortName)
        if (locked.isNotEmpty()) parts += message("companion.deploy.settings.locked", locked.joinToString(", "))
        if (s.ignoredCategories.isNotEmpty()) parts += message("companion.deploy.settings.not.in.pack", s.ignoredCategories.joinToString(", "))
        if (s.ignoredPlugins.isNotEmpty()) parts += message("companion.deploy.settings.ignored.plugins", s.ignoredPlugins.joinToString(", ", transform = ::shortName))
        parts += when (s.password) {
            "none" -> message("companion.deploy.settings.password.none")
            "used" -> message("companion.deploy.settings.password.used")
            "unused" -> message("companion.deploy.settings.password.unused")
            else -> message("companion.deploy.settings.password.other", s.password)
        }
        if (s.undoAvailable) parts += message("companion.deploy.settings.undo")
        return parts.joinToString("; ")
    }

    /** The files of the pack on one device (F15): counts per outcome, and how many old files went to the trash. */
    private fun filesLine(files: List<FileResult>): String {
        val counts = files.groupingBy { it.outcome }.eachCount().entries.joinToString(", ") { "${it.key} ${it.value}" }
        val trashed = files.count { it.trashed }
        return message("companion.deploy.files.result", counts) + if (trashed > 0) message("companion.deploy.files.trashed", trashed) else ""
    }

    /** `io.github.supermonster003.autojs6.plugin.mcp.server` -> `mcp.server`, as the command line shows plugin ids. */
    private fun shortName(packageName: String): String = packageName.substringAfter("autojs6.plugin.", packageName)

    private fun outcome(o: Outcome): String {
        val detail = listOfNotNull(o.message?.takeIf { it.isNotBlank() }, o.hint?.takeIf { it.isNotBlank() }).joinToString(" ")
        return if (detail.isEmpty()) "${o.name}: ${o.outcome}" else "${o.name}: ${o.outcome} ($detail)"
    }

    fun deployNotice(report: DeployReport): Pair<NotificationType, String> {
        val s = report.summary
        return when {
            report.dryRun -> (if (s.failed > 0) NotificationType.WARNING else NotificationType.INFORMATION) to message("companion.notify.dry", s.devices)
            s.cancelled > 0 -> (if (s.failed > 0) NotificationType.ERROR else NotificationType.WARNING) to
                message("companion.notify.deploy.cancelled", s.done, s.cancelled, s.incomplete, s.failed, seconds(report.durationMs))
            s.failed > 0 -> NotificationType.ERROR to message("companion.notify.deploy.failed", s.done, s.incomplete, s.failed)
            s.incomplete > 0 -> NotificationType.WARNING to message("companion.notify.deploy.incomplete", s.done, s.incomplete)
            else -> NotificationType.INFORMATION to message("companion.notify.deploy.done", s.done)
        }
    }

    /* Progress (P10.2). */

    /** The text of a stage of the progress, like the VSCode extension 1.3.0 describes the events. */
    fun stage(stage: ProgressStage): String = when (stage.kind) {
        StageKind.INSTALLING -> message(stage.kind.key, stage.subject.orEmpty())
        StageKind.DOWNLOADING -> message(stage.kind.key, stage.subject.orEmpty(), (stage.number ?: 0L).toString())
        StageKind.SENDING -> message(stage.kind.key, bytes(stage.number ?: 0L))
        StageKind.APPLYING -> message(stage.kind.key, stage.subject.orEmpty())
        StageKind.FOUND -> message(stage.kind.key, stage.subject.orEmpty(), stage.detail.orEmpty())
        StageKind.WRITING -> message(stage.kind.key, (stage.number ?: 0L).toString())
        else -> message(stage.kind.key)
    }

    /* Make (P9.5, the list of P10.1). */

    /** A plugin of the list in "Make": `title (name versionName)`. */
    fun catalogItem(plugin: CatalogPlugin): String =
        message("companion.make.plugin.item", plugin.title.ifEmpty { plugin.name }, plugin.name, plugin.versionName)

    /** The facts of a plugin of the list: package name, ABIs (or no native code), the AutoJs6 build it needs. */
    fun catalogFacts(plugin: CatalogPlugin): String = listOfNotNull(
        plugin.packageName,
        plugin.supportedAbis?.takeIf { it.isNotEmpty() }?.let { message("companion.make.plugin.abis", it.joinToString(", ")) } ?: message("companion.make.plugin.no.abi"),
        plugin.requiresHostVersion?.let { message("companion.make.plugin.needs", it.toString()) },
    ).joinToString("; ")

    fun buildLines(report: BuildReport): List<String> {
        val lines = ArrayList<String>()
        lines += message("companion.make.written", report.path.ifEmpty { report.file }, bytes(report.bytes), seconds(report.durationMs))
        lines += INDENT + "SHA-256 ${report.sha256}"
        if (report.name.isNotEmpty()) lines += INDENT + message("companion.make.name", report.name)
        lines += INDENT + message("companion.make.host", report.hostVersionName.ifEmpty { "-" }, message(if (report.hostEmbedded) "companion.inspect.plugin.embedded" else "companion.make.host.listed"))
        lines += INDENT + message("companion.inspect.plugins", report.plugins.size)
        report.plugins.forEach { p ->
            val parts = mutableListOf(message(if (p.embedded) "companion.inspect.plugin.embedded" else "companion.inspect.plugin.listed"))
            if (p.replacement != null) parts += message("companion.inspect.plugin.replacement", p.replacement)
            lines += INDENT + INDENT + message("companion.make.plugin", p.title.ifEmpty { p.packageName }, p.packageName, p.versionName, parts.joinToString(", "))
        }
        report.settingsCategories?.let { lines += INDENT + message("companion.make.settings", it) }
        report.permissions?.let { lines += INDENT + message("companion.inspect.permissions", it) }
        report.files?.let { lines += INDENT + message("companion.inspect.files", it) }
        report.notes.forEach { lines += INDENT + it }
        return lines
    }

    private val STATUSES = setOf("done", "incomplete", "failed", "planned", "cancelled")

    /** An item of `undone` left out because of a cancel (command line 1.2.0). */
    private val CANCELLED_ITEM = Regex("""^(.+): CANCELLED$""")
}
