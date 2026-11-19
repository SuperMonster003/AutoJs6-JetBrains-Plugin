package io.github.supermonster003.autojs6.devprotocol.adb

import io.github.supermonster003.autojs6.devprotocol.DevProtocolException
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipException
import java.util.zip.ZipFile

/** The downloaded archive is not a complete platform-tools zip. */
class PlatformToolsArchiveException(message: String, cause: Throwable? = null) : DevProtocolException(message, cause)

/**
 * Google's Android SDK Platform-Tools package (D11, T13): download address per platform and installation of the zip
 * into `<root>/platform-tools`. Downloading itself is done by the plugin (IDE proxy settings, progress, cancel).
 */
object PlatformTools {

    /** `windows`, `darwin` or `linux`, the suffixes of Google's `platform-tools-latest-<platform>.zip`. */
    fun platform(osName: String = System.getProperty("os.name").orEmpty()): String = when {
        osName.startsWith("Windows", ignoreCase = true) -> "windows"
        osName.startsWith("Mac", ignoreCase = true) || osName.contains("Darwin", ignoreCase = true) -> "darwin"
        else -> "linux"
    }

    fun downloadUrl(platform: String = platform()): String = "https://dl.google.com/android/repository/platform-tools-latest-$platform.zip"

    /** Android SDK terms the person accepts before the download (shown in the confirmation dialog). */
    const val LICENSE_URL: String = "https://developer.android.com/studio/terms"

    /**
     * Verifies [zip] (every entry is read, so a truncated download or a CRC mismatch fails) and installs it as
     * `<root>/platform-tools`, replacing an older copy only after the new one is complete. Returns the adb file.
     * Throws [PlatformToolsArchiveException] for broken or unexpected archives and [IOException] for disk errors.
     */
    fun install(zip: File, root: File, executableName: String): File {
        root.mkdirs()
        val staging = Files.createTempDirectory(root.toPath(), "platform-tools-staging-").toFile()
        try {
            extract(zip, staging)
            val extracted = File(staging, "platform-tools")
            val adb = File(extracted, executableName)
            if (!adb.isFile) throw PlatformToolsArchiveException("The archive has no platform-tools/$executableName")
            if (File.separatorChar == '/') {
                extracted.walkTopDown().filter { it.isFile }.forEach { it.setExecutable(true, false) }
            }
            val target = File(root, "platform-tools")
            if (target.exists() && !target.deleteRecursively()) throw IOException("Cannot delete the old copy at $target (is adb still running?)")
            Files.move(extracted.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            return File(target, executableName)
        } finally {
            staging.deleteRecursively()
        }
    }

    /** Removes the downloaded copy; returns `false` when files stayed (for example adb.exe still running). */
    fun uninstall(root: File): Boolean {
        val target = File(root, "platform-tools")
        return !target.exists() || target.deleteRecursively()
    }

    private fun extract(zip: File, destination: File) {
        val base = destination.canonicalFile
        try {
            ZipFile(zip).use { file ->
                val entries = file.entries().toList()
                if (entries.isEmpty()) throw PlatformToolsArchiveException("The archive is empty")
                for (entry in entries) {
                    val out = File(base, entry.name).canonicalFile
                    if (!out.path.startsWith(base.path + File.separator)) throw PlatformToolsArchiveException("Unsafe entry in the archive: ${entry.name}")
                    if (entry.isDirectory) {
                        out.mkdirs()
                        continue
                    }
                    out.parentFile.mkdirs()
                    // Reading every entry to the end makes ZipFile check its CRC (truncated or corrupt downloads fail here).
                    file.getInputStream(entry).use { input -> out.outputStream().use { input.copyTo(it) } }
                }
            }
        } catch (e: ZipException) {
            throw PlatformToolsArchiveException("The archive is damaged: ${e.message}", e)
        }
    }
}
