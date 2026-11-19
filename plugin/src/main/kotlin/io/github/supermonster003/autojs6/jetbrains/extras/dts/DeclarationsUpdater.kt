package io.github.supermonster003.autojs6.jetbrains.extras.dts

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.MessageDialogBuilder
import com.intellij.util.io.HttpRequests
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionNotifications
import org.jetbrains.annotations.TestOnly
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * "Check and download update" of the declarations settings (P6.4, D17): asks registry.npmjs.org for the newest
 * `@sm003/autojs6-dts`, and downloads it only after the user confirmed. Nothing here runs on its own (T29): the
 * registry is contacted when the user clicks the button, never at start-up or in the background.
 */
object DeclarationsUpdater {

    private val LOG = logger<DeclarationsUpdater>()

    /** Network access; tests replace it. */
    interface Http {
        fun readString(url: String, indicator: ProgressIndicator?): String
        fun download(url: String, target: Path, indicator: ProgressIndicator?)
    }

    private object PlatformHttp : Http {
        override fun readString(url: String, indicator: ProgressIndicator?): String =
            HttpRequests.request(url).productNameAsUserAgent().accept("application/json").readString(indicator)

        override fun download(url: String, target: Path, indicator: ProgressIndicator?) {
            HttpRequests.request(url).productNameAsUserAgent().saveToFile(target, indicator)
        }
    }

    @Volatile
    private var http: Http = PlatformHttp

    @TestOnly
    fun setHttpForTests(replacement: Http?) {
        http = replacement ?: PlatformHttp
    }

    /** The newest release from `LATEST_URL`; throws when the registry answers something this plugin does not accept. */
    fun fetchLatest(indicator: ProgressIndicator?): DeclarationsRelease = parseLatest(http.readString(DeclarationsPackage.LATEST_URL, indicator))

    /**
     * Reads `version`, `dist.tarball`, `dist.integrity` and `dist.unpackedSize` of the registry's metadata. The tarball
     * must come from the registry itself and the integrity must be a SHA-512 value; the version names a folder, so it
     * must be a plain version number.
     */
    fun parseLatest(json: String): DeclarationsRelease {
        val root = try {
            JsonParser.parseString(json).asJsonObject
        } catch (e: Exception) {
            throw IOException("${DeclarationsPackage.LATEST_URL}: not a JSON object", e)
        }
        val version = root.string("version")
        if (!DeclarationsPackage.isValidVersion(version)) throw IOException("${DeclarationsPackage.NAME}: unexpected version $version")
        val dist = root.getAsJsonObject("dist") ?: throw IOException("${DeclarationsPackage.NAME} $version: no dist")
        val tarball = dist.string("tarball")
        if (!tarball.startsWith(DeclarationsPackage.TARBALL_PREFIX) || !tarball.endsWith(".tgz")) {
            throw IOException("${DeclarationsPackage.NAME} $version: unexpected tarball $tarball")
        }
        val integrity = dist.string("integrity")
        if (!integrity.startsWith("sha512-")) throw IOException("${DeclarationsPackage.NAME} $version: unexpected integrity $integrity")
        val unpackedSize = dist.get("unpackedSize")?.takeIf { it.isJsonPrimitive }?.asLong
        return DeclarationsRelease(version, integrity, tarball, unpackedSize)
    }

    private fun JsonObject.string(name: String): String =
        get(name)?.takeIf { it.isJsonPrimitive }?.asString?.trim() ?: throw IOException("${DeclarationsPackage.NAME}: no $name")

    /** Downloads [release] next to the store, checks and unpacks it; the temporary file is always removed. */
    fun downloadAndInstall(release: DeclarationsRelease, store: DeclarationsStore, indicator: ProgressIndicator?): DeclarationsStore.Copy {
        val tarball = Files.createTempFile(Files.createDirectories(store.baseDir), ".download-", ".tgz")
        try {
            http.download(release.tarball, tarball, indicator)
            indicator?.checkCanceled()
            return store.install(tarball, release, DeclarationsStore.Origin.DOWNLOADED)
        } finally {
            Files.deleteIfExists(tarball)
        }
    }

    /** The version in use, or the bundled one when nothing is unpacked yet. */
    fun installedVersion(store: DeclarationsStore = DeclarationsStore.getInstance()): String? = store.current()?.version ?: store.bundled?.version

    /**
     * Checks for a newer release in the background, asks before downloading it, then mounts it in every open project
     * that uses the plugin's copy. [onDone] runs on the EDT at the end, whatever happened.
     */
    fun checkForUpdate(project: Project?, onDone: () -> Unit = {}) {
        ProgressManager.getInstance().run(object : Task.Backgroundable(project, AutoJs6Bundle.message("extras.dts.update.checking"), true) {
            private var latest: DeclarationsRelease? = null
            private var installed: String? = null

            override fun run(indicator: ProgressIndicator) {
                latest = fetchLatest(indicator)
                installed = installedVersion()
            }

            override fun onSuccess() {
                val release = latest ?: return onDone()
                val current = installed
                if (current != null && DeclarationsPackage.compareVersions(release.version, current) <= 0) {
                    ConnectionNotifications.info(project, AutoJs6Bundle.message("extras.dts.update.latest", current))
                    return onDone()
                }
                val confirmed = MessageDialogBuilder.yesNo(
                    AutoJs6Bundle.message("extras.dts.update.title"),
                    AutoJs6Bundle.message("extras.dts.update.confirm", release.version, current ?: "-"),
                ).yesText(AutoJs6Bundle.message("extras.dts.update.download")).ask(project)
                if (confirmed) download(project, release, onDone) else onDone()
            }

            override fun onThrowable(error: Throwable) {
                LOG.warn("Cannot check ${DeclarationsPackage.LATEST_URL}", error)
                ConnectionNotifications.error(project, AutoJs6Bundle.message("extras.dts.update.failed", error.message ?: error.javaClass.simpleName))
                onDone()
            }

            override fun onCancel() = onDone()
        })
    }

    private fun download(project: Project?, release: DeclarationsRelease, onDone: () -> Unit) {
        ProgressManager.getInstance().run(object : Task.Backgroundable(project, AutoJs6Bundle.message("extras.dts.update.downloading", release.version), true) {
            override fun run(indicator: ProgressIndicator) {
                downloadAndInstall(release, DeclarationsStore.getInstance(), indicator)
            }

            override fun onSuccess() {
                ConnectionNotifications.info(project, AutoJs6Bundle.message("extras.dts.update.installed", release.version))
                ProjectDeclarations.recheckAllProjects()
                onDone()
            }

            override fun onThrowable(error: Throwable) {
                LOG.warn("Cannot download ${release.tarball}", error)
                ConnectionNotifications.error(project, AutoJs6Bundle.message("extras.dts.update.failed", error.message ?: error.javaClass.simpleName))
                onDone()
            }

            override fun onCancel() = onDone()
        })
    }
}
