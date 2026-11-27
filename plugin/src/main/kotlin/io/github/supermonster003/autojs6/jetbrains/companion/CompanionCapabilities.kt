package io.github.supermonster003.autojs6.jetbrains.companion

import java.util.concurrent.TimeUnit

/**
 * What the command line 1.2.0 added for the IDEs (P10, Q34 = A, Q35 = B, Q101): the plugin list of the official index
 * for "Make" (`plugins --json`, P10.1), the progress events of deploy and build (`--events`, P10.2, T47) and the safe
 * cancel (the line `cancel` on the standard input, P10.5, T216). [CompanionCapabilities] gives them for versions
 * `>= CompanionVersion.CATALOG_AND_PROGRESS`; for 1.1.0 it gives `null` and the flows keep the paths of plugin 1.0.0
 * (plugin names typed by hand, `--json` with an indeterminate progress bar, cancelling only stops waiting).
 */
data class CatalogAsset(
    /** The ABI of the package, or `null` when its file name has none (a package for every device). */
    val abi: String?,
    val name: String,
    val sizeBytes: Long,
)

/** One plugin of the official index, as `plugins --json` lists it (command line 1.2.0). */
data class CatalogPlugin(
    /** The short name `--plugin` takes. */
    val name: String,
    val packageName: String,
    val title: String,
    val description: String,
    val versionName: String,
    val versionCode: Long,
    val requiresHostVersion: Int?,
    /** The ABIs of its native code, or `null` when it has none. */
    val supportedAbis: List<String>?,
    val assets: List<CatalogAsset>,
)

/** The list of `plugins --json`: the plugins, and the short names that were retired with the names that replace them. */
data class CompanionCatalog(val plugins: List<CatalogPlugin>, val retired: Map<String, String> = emptyMap())

/**
 * What "Make" offers (P10.1): the [catalog] of the official index, or `null` with [failure] when it could not be read
 * (the plugin names are then typed by hand). Both `null`: the command line is older than 1.2.0.
 */
data class MakeCatalog(val catalog: CompanionCatalog?, val failure: String? = null) {
    companion object {
        val OLD_CLI: MakeCatalog = MakeCatalog(null)
    }
}

/** The list could not be read; [message] says why (shown in the dialog and the output). */
class CompanionCatalogException(message: String) : Exception(message)

/** The plugins of the official index, from `plugins --json` (command line 1.2.0). */
fun interface CompanionPluginCatalog {
    /** Blocking (call it off the EDT); [CompanionCatalogException] when the list cannot be read. */
    fun list(cli: CompanionCli.Resolved): CompanionCatalog
}

/**
 * One line of `--events` (command line 1.2.0, `src/cli/events-stream.ts`): `start` (with [serials]), the events
 * `device`, `download`, `install`, `inbox`, `task`, `resolve`, `write`, `check` and `cancel` (host
 * `docs/companion/ide-integration.md` 2.2), and the last line `result` (with [exitCode] and [report]) or `error` (with
 * [exitCode] and [message]). Fields the plugin does not show are not read; a type it does not know is still parsed and
 * then ignored.
 */
data class CompanionProgressEvent(
    val type: String,
    val serial: String? = null,
    /** device: `started`, `done`, `incomplete`, `failed`, `planned` or `cancelled`. */
    val status: String? = null,
    val packageName: String? = null,
    val versionName: String? = null,
    /** download: 0 - 100. */
    val percent: Int? = null,
    /** inbox: the size of the slim pack. */
    val bytes: Long? = null,
    /** task: the state and the phase of the task on the device. */
    val state: String? = null,
    val phase: String? = null,
    /** write / check: the entries of the pack. */
    val entries: Int? = null,
    /** start: the chosen devices (empty for build, and when deploy ends before they are chosen). */
    val serials: List<String>? = null,
    /** result / error: the exit status of the command line. */
    val exitCode: Int? = null,
    /** result: the report, the JSON that `--json` prints. */
    val report: String? = null,
    /** error: the English message; for the events, the line the command line prints on stderr (or `null`). */
    val message: String? = null,
) {
    /** The last line of the stream. */
    val terminal: Boolean get() = type == TYPE_RESULT || type == TYPE_ERROR

    companion object {
        const val TYPE_START: String = "start"
        const val TYPE_RESULT: String = "result"
        const val TYPE_ERROR: String = "error"
    }
}

/** The machine-readable progress of the command line (1.2.0): the options that ask for it, and the event of one line. */
interface CompanionProgressFormat {
    val arguments: List<String>

    /** The event of [line], or `null` for a line that is not one (not JSON, no type). */
    fun parse(line: String): CompanionProgressEvent?
}

object CompanionCapabilities {

    /** How long `plugins --json` may take (it reads the official index, or its cache of one hour). */
    const val CATALOG_TIMEOUT_SECONDS: Long = 60

    /** `plugins --json` from 1.2.0; `null` before (plugin names typed by hand, the path of 1.0.0). */
    fun pluginCatalog(version: CompanionVersion): CompanionPluginCatalog? =
        if (version >= CompanionVersion.CATALOG_AND_PROGRESS) PluginsCommand else null

    /** `--events` from 1.2.0; `null` before (`--json`, an indeterminate progress bar, the path of 1.0.0). */
    fun progressFormat(version: CompanionVersion): CompanionProgressFormat? =
        if (version >= CompanionVersion.CATALOG_AND_PROGRESS) EventLines else null

    private object PluginsCommand : CompanionPluginCatalog {
        override fun list(cli: CompanionCli.Resolved): CompanionCatalog {
            val run = try {
                CompanionRunner.start(cli.launcher, listOf("plugins", "--json")).result.get(CATALOG_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            } catch (e: CompanionUnavailable) {
                throw CompanionCatalogException(e.message.orEmpty())
            } catch (e: Exception) {
                throw CompanionCatalogException(e.message ?: e.javaClass.simpleName)
            }
            if (run.exitCode != 0) {
                throw CompanionCatalogException(run.stderr.lastOrNull { it.isNotBlank() }?.trim() ?: "exit status ${run.exitCode}")
            }
            return try {
                CompanionReports.catalog(run.stdout)
            } catch (e: CompanionReportException) {
                throw CompanionCatalogException(e.message.orEmpty())
            }
        }
    }

    private object EventLines : CompanionProgressFormat {
        override val arguments: List<String> = listOf("--events")

        override fun parse(line: String): CompanionProgressEvent? = CompanionReports.event(line)
    }
}
