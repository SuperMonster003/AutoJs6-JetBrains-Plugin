package io.github.supermonster003.autojs6.jetbrains.connection

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.util.io.HttpRequests
import io.github.supermonster003.autojs6.devprotocol.adb.Adb
import io.github.supermonster003.autojs6.devprotocol.adb.AdbExecutable
import io.github.supermonster003.autojs6.devprotocol.adb.AdbLocator
import io.github.supermonster003.autojs6.devprotocol.adb.AdbNotFoundException
import io.github.supermonster003.autojs6.devprotocol.adb.AdbSource
import io.github.supermonster003.autojs6.devprotocol.adb.PlatformTools
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.settings.AutoJs6Settings
import java.io.File
import java.nio.file.Files

/**
 * adb for the ADB connection (P2.4, D11, T13): detection in the order of T13 and the optional download of Google's
 * platform-tools into `<IDE system directory>/autojs6/platform-tools` after the person confirmed source and license.
 * Nothing is downloaded automatically and nothing is updated in the background.
 */
@Service(Service.Level.APP)
class AutoJs6AdbService : com.intellij.openapi.Disposable {

    /** Parent of the downloaded `platform-tools` directory. */
    val downloadRoot: File get() = File(PathManager.getSystemPath(), "autojs6")

    val adb: Adb = Adb(
        AdbLocator(
            configuredPath = { AutoJs6Settings.instanceOrNull()?.adbPath.orEmpty() },
            ideSdkRoots = ::ideSdkRoots,
            downloadRoot = { downloadRoot },
        ),
    )

    init {
        ApplicationManager.getApplication().messageBus.connect(this).subscribe(AutoJs6Settings.TOPIC, AutoJs6Settings.Listener { old, new ->
            if (old.adbPath != new.adbPath) adb.invalidate()
        })
    }

    /** The downloaded adb, or `null`. */
    val downloadedAdb: File? get() = File(downloadRoot, "platform-tools/${adb.locator.executableName}").takeIf { it.isFile }

    /** Resolves adb (blocking, off the EDT); `null` when none works. */
    fun detect(): AdbExecutable? = try {
        adb.executable()
    } catch (e: AdbNotFoundException) {
        null
    }

    /**
     * Downloads and installs platform-tools in the background after [LicenseDialog][AdbDownloadDialog] was confirmed;
     * [onDone] runs on the EDT with the installed adb (or `null` after a failure or cancel).
     */
    fun download(project: Project?, onDone: (AdbExecutable?) -> Unit = {}) {
        val url = PlatformTools.downloadUrl()
        ProgressManager.getInstance().run(object : Task.Backgroundable(project, AutoJs6Bundle.message("connection.adb.download.progress"), true) {
            private var installed: AdbExecutable? = null

            override fun run(indicator: ProgressIndicator) {
                indicator.isIndeterminate = false
                val zip = Files.createTempFile("autojs6-platform-tools-", ".zip").toFile()
                try {
                    HttpRequests.request(url).productNameAsUserAgent().saveToFile(zip, indicator)
                    indicator.checkCanceled()
                    indicator.text = AutoJs6Bundle.message("connection.adb.download.installing")
                    indicator.isIndeterminate = true
                    val file = PlatformTools.install(zip, downloadRoot, adb.locator.executableName)
                    val version = adb.probe(file) ?: error(AutoJs6Bundle.message("connection.adb.download.not.working", file.path))
                    adb.invalidate()
                    installed = AdbExecutable(file, AdbSource.DOWNLOADED, version)
                } finally {
                    zip.delete()
                }
            }

            override fun onSuccess() {
                val result = installed
                if (result != null) ConnectionNotifications.info(project, AutoJs6Bundle.message("connection.adb.download.done", result.file.path, result.version))
                onDone(result)
            }

            override fun onThrowable(error: Throwable) {
                LOG.warn("platform-tools download failed", error)
                ConnectionNotifications.error(project, AutoJs6Bundle.message("connection.adb.download.failed", error.message ?: error.javaClass.simpleName))
                onDone(null)
            }

            override fun onCancel() = onDone(null)
        })
    }

    /** Deletes the downloaded copy; `false` when files stayed (adb still running). */
    fun deleteDownloaded(): Boolean {
        val removed = PlatformTools.uninstall(downloadRoot)
        adb.invalidate()
        return removed
    }

    override fun dispose() = Unit

    companion object {
        private val LOG = Logger.getInstance(AutoJs6AdbService::class.java)

        /**
         * The Android SDK configured in the IDE: Android Studio and the Android plugin keep it as the application
         * property `android.sdk.path`. Without the Android plugin the property is absent.
         */
        fun ideSdkRoots(): List<File> = try {
            listOfNotNull(PropertiesComponent.getInstance().getValue("android.sdk.path")?.takeIf { it.isNotBlank() }?.let(::File))
        } catch (e: Throwable) {
            emptyList()
        }

        @JvmStatic
        fun getInstance(): AutoJs6AdbService = ApplicationManager.getApplication().getService(AutoJs6AdbService::class.java)
    }
}
