package io.github.supermonster003.autojs6.jetbrains.companion

/**
 * What the command line 1.2.0 is planned to add (companion theme, `D:/idea-projects/.claude/boards/companion.md`): the
 * plugin list of the official index for "Make" (P9.5, Q34 = A) and the machine-readable progress for the per-device
 * progress bars of "Deploy" (P9.6, Q35 = B, T47). The subcommand, the option and their output are not settled yet, so
 * the plugin does not guess them: [CompanionCapabilities] gives `null` for every version, and the flows take the paths
 * of 1.1.0 (plugin names typed by hand; the English progress lines of stderr as they are, with an indeterminate progress
 * bar). Plugin 1.0.0 ships these paths only; the list and the per-device progress moved to a later plugin version
 * (ROADMAP P10.1 / P10.2, 2026-11-23). When 1.2.0 is out, implement the two interfaces against its documented output,
 * return them for versions `>= CompanionVersion.CATALOG_AND_PROGRESS`, and finish P10.1 / P10.2.
 */
data class CatalogPlugin(
    val packageName: String,
    val title: String,
    val versionName: String,
    val embeddable: Boolean,
    val requiresHostVersion: Int?,
)

/** The plugins of the official index, from the list subcommand of the command line (1.2.0). */
fun interface CompanionPluginCatalog {
    fun list(cli: CompanionCli.Resolved): List<CatalogPlugin>
}

/** One progress event (kinds of host `docs/companion/ide-integration.md` 2.2: device, install, download, inbox, task, resolve, write, check). */
data class CompanionProgressEvent(
    val type: String,
    val serial: String?,
    val status: String? = null,
    val packageName: String? = null,
    val percent: Int? = null,
    val bytes: Long? = null,
    val phase: String? = null,
    val entries: Int? = null,
)

/** The machine-readable progress of the command line (1.2.0): the options that ask for it, and the event of one line. */
interface CompanionProgressFormat {
    val arguments: List<String>

    /** The event of [line], or `null` for a line that is not one (it is shown as it is). */
    fun parse(line: String): CompanionProgressEvent?
}

object CompanionCapabilities {
    /** `null`: no plugin list, "Make" asks for plugin names (the path of 1.1.0). */
    @Suppress("UNUSED_PARAMETER")
    fun pluginCatalog(version: CompanionVersion): CompanionPluginCatalog? = null

    /** `null`: no per-device progress, stderr lines as they are and an indeterminate progress bar (the path of 1.1.0). */
    @Suppress("UNUSED_PARAMETER")
    fun progressFormat(version: CompanionVersion): CompanionProgressFormat? = null
}
