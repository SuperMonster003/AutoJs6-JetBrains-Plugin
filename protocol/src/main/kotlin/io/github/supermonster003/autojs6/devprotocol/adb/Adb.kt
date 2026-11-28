package io.github.supermonster003.autojs6.devprotocol.adb

import io.github.supermonster003.autojs6.devprotocol.DevProtocolException
import java.io.File
import java.io.IOException

/** No working adb executable among the candidates (D11: the plugin offers to download platform-tools). */
class AdbNotFoundException(val tried: List<File>) : DevProtocolException("adb not found (tried ${tried.size} locations)")

/** adb ran but failed. */
class AdbCommandException(val result: ProcessResult) :
    DevProtocolException("adb ${result.command.drop(1).joinToString(" ")} failed: ${result.message}")

/** The ADB device of a target is not attached, or not in the `device` state (unauthorized, offline). */
class AdbDeviceUnavailableException(val serial: String, val state: String?) :
    DevProtocolException(if (state == null) "ADB device $serial is not connected" else "ADB device $serial is $state")

/** One line of `adb devices -l`. */
data class AdbDevice(
    val serial: String,
    /** `device`, `unauthorized`, `offline`, `no permissions`, ... */
    val state: String,
    val model: String? = null,
    val product: String? = null,
    val device: String? = null,
    val transportId: String? = null,
    /** `ro.product.brand`, read separately for online devices. */
    val brand: String? = null,
) {
    val isOnline: Boolean get() = state == "device"

    /** "Xiaomi 2201123C (serial)" like the VSCode extension; underscores of `model:` become spaces. */
    val displayName: String
        get() {
            val parts = listOfNotNull(brand?.takeIf { it.isNotBlank() }, model?.replace('_', ' ')?.takeIf { it.isNotBlank() })
            return if (parts.isEmpty()) serial else "${parts.joinToString(" ")} ($serial)"
        }

    companion object {
        private val STATES = listOf(
            "device", "offline", "unauthorized", "authorizing", "connecting", "recovery", "rescue", "sideload",
            "bootloader", "host", "no permissions", "unknown",
        )
        private val LINE = Regex("""^(\S+)\s+(${STATES.joinToString("|") { Regex.escape(it) }})(?=\s|$)\s*(.*)$""")

        /** Parses one line of `adb devices -l`; returns `null` for the header, daemon messages and blank lines. */
        fun parseLine(line: String): AdbDevice? {
            val match = LINE.find(line.trim()) ?: return null
            val (serial, state, rest) = match.destructured
            if (serial.startsWith("*") || serial == "List") return null
            val values = rest.split(Regex("""\s+""")).mapNotNull { pair ->
                val index = pair.indexOf(':')
                if (index > 0) pair.substring(0, index) to pair.substring(index + 1) else null
            }.toMap()
            return AdbDevice(serial, state, values["model"], values["product"], values["device"], values["transport_id"])
        }

        /** Parses the whole output; `\n`, `\r\n` and `\r` line endings all work. */
        fun parseList(output: String): List<AdbDevice> = output.split(Regex("""\r\n|\r|\n""")).mapNotNull { parseLine(it) }
    }
}

/**
 * Where [Adb] found its executable (T13), so that the settings page can say what "automatic" means.
 */
enum class AdbSource { SETTINGS, PATH, ANDROID_HOME, ANDROID_SDK_ROOT, IDE_SDK, COMMON_DIRECTORY, DOWNLOADED }

data class AdbCandidate(val file: File, val source: AdbSource)

data class AdbExecutable(val file: File, val source: AdbSource, val version: String)

/**
 * Candidate locations of adb in the order of T13: the configured path, PATH, `ANDROID_HOME`, `ANDROID_SDK_ROOT`, the
 * Android SDK configured in the IDE, common installation directories, the copy downloaded by the plugin (D11).
 */
class AdbLocator(
    /** A file, or a directory that contains adb (an SDK's `platform-tools`, or the SDK root). Blank = automatic. */
    private val configuredPath: () -> String = { "" },
    /** Android SDK roots known to the IDE (Android plugin), resolved lazily. */
    private val ideSdkRoots: () -> List<File> = { emptyList() },
    /** Directory the plugin downloads platform-tools into (its `platform-tools` subdirectory holds adb). */
    private val downloadRoot: () -> File? = { null },
    private val environment: (String) -> String? = System::getenv,
    private val osName: String = System.getProperty("os.name").orEmpty(),
    private val userHome: String = System.getProperty("user.home").orEmpty(),
) {
    private val isWindows get() = osName.startsWith("Windows", ignoreCase = true)
    private val isMac get() = osName.startsWith("Mac", ignoreCase = true)
    val executableName: String get() = if (isWindows) "adb.exe" else "adb"

    /** The file the configured path points at (a directory is searched like an SDK), or `null` when blank. */
    fun configuredCandidate(): File? {
        val raw = configuredPath().trim().removeSurrounding("\"")
        if (raw.isEmpty()) return null
        val file = File(raw)
        if (!file.isDirectory) return file
        return listOf(File(file, executableName), File(file, "platform-tools/$executableName")).firstOrNull { it.isFile } ?: File(file, executableName)
    }

    fun candidates(): List<AdbCandidate> {
        val list = ArrayList<AdbCandidate>()
        configuredCandidate()?.let { list.add(AdbCandidate(it, AdbSource.SETTINGS)) }
        environment("PATH").orEmpty().split(if (isWindows) ';' else ':').filter { it.isNotBlank() }.forEach { dir ->
            list.add(AdbCandidate(File(dir.trim().removeSurrounding("\""), executableName), AdbSource.PATH))
        }
        environment("ANDROID_HOME")?.takeIf { it.isNotBlank() }?.let { list.add(AdbCandidate(sdkAdb(File(it)), AdbSource.ANDROID_HOME)) }
        environment("ANDROID_SDK_ROOT")?.takeIf { it.isNotBlank() }?.let { list.add(AdbCandidate(sdkAdb(File(it)), AdbSource.ANDROID_SDK_ROOT)) }
        ideSdkRoots().forEach { list.add(AdbCandidate(sdkAdb(it), AdbSource.IDE_SDK)) }
        commonDirectories().forEach { list.add(AdbCandidate(it, AdbSource.COMMON_DIRECTORY)) }
        downloadRoot()?.let { list.add(AdbCandidate(File(it, "platform-tools/$executableName"), AdbSource.DOWNLOADED)) }
        val seen = HashSet<String>()
        return list.filter { seen.add(normalize(it.file)) }
    }

    private fun sdkAdb(root: File) = File(root, "platform-tools/$executableName")

    private fun commonDirectories(): List<File> = when {
        isWindows -> {
            val localAppData = environment("LOCALAPPDATA")?.takeIf { it.isNotBlank() } ?: "$userHome\\AppData\\Local"
            listOf(File(localAppData, "Android/Sdk/platform-tools/adb.exe"))
        }
        isMac -> listOf(File(userHome, "Library/Android/sdk/platform-tools/adb"), File("/opt/homebrew/bin/adb"), File("/usr/local/bin/adb"))
        else -> listOf(
            File(userHome, "Android/Sdk/platform-tools/adb"), File("/usr/bin/adb"), File("/usr/local/bin/adb"),
            File("/opt/android-sdk/platform-tools/adb"),
        )
    }

    private fun normalize(file: File): String = file.absoluteFile.normalize().path.let { if (isWindows) it.lowercase() else it }
}

/**
 * Thin wrapper around the `adb` executable (VSCode extension `src/adb.ts`). The executable is resolved on first use and
 * cached until [invalidate] (settings changed, platform-tools downloaded or deleted). Blocking: call it off the UI thread.
 */
class Adb(
    val locator: AdbLocator,
    private val runner: ProcessRunner = ProcessRunner.DEFAULT,
) {
    @Volatile
    private var resolved: AdbExecutable? = null

    fun invalidate() {
        resolved = null
    }

    /** The cached executable without probing, or `null`. */
    val cached: AdbExecutable? get() = resolved

    /** Probes the candidates in order and returns the first that runs `adb version`; throws [AdbNotFoundException]. */
    fun executable(): AdbExecutable {
        resolved?.let { return it }
        val tried = ArrayList<File>()
        for (candidate in locator.candidates()) {
            if (!candidate.file.isFile) continue
            tried.add(candidate.file)
            val version = probe(candidate.file) ?: continue
            return AdbExecutable(candidate.file, candidate.source, version).also { resolved = it }
        }
        throw AdbNotFoundException(tried)
    }

    /** `adb version`'s first line when [file] is a working adb, otherwise `null`. */
    fun probe(file: File): String? = try {
        val result = runner.run(listOf(file.path, "version"), 10_000)
        result.stdout.lineSequence().firstOrNull { it.contains("Android Debug Bridge") }?.trim()?.takeIf { result.isSuccess }
    } catch (e: IOException) {
        null
    }

    fun exec(vararg args: String, timeoutMillis: Long = 30_000): ProcessResult = runner.run(listOf(executable().file.path) + args, timeoutMillis)

    private fun execOrThrow(vararg args: String, timeoutMillis: Long = 30_000): ProcessResult =
        exec(*args, timeoutMillis = timeoutMillis).also { if (!it.isSuccess) throw AdbCommandException(it) }

    /** `adb devices -l`, plus `ro.product.brand` for the online devices (like the extension). */
    fun listDevices(withBrand: Boolean = true): List<AdbDevice> {
        val devices = AdbDevice.parseList(execOrThrow("devices", "-l").stdout)
        if (!withBrand) return devices
        return devices.map { device ->
            if (!device.isOnline) return@map device
            val brand = try {
                exec("-s", device.serial, "shell", "getprop", "ro.product.brand", timeoutMillis = 10_000).takeIf { it.isSuccess }?.stdout?.trim()
            } catch (e: IOException) {
                null
            }
            device.copy(brand = brand?.takeIf { it.isNotEmpty() })
        }
    }

    fun forward(serial: String, localPort: Int, remotePort: Int) {
        execOrThrow("-s", serial, "forward", "tcp:$localPort", "tcp:$remotePort")
    }

    /**
     * `adb forward --no-rebind tcp:<localPort> tcp:<remotePort>`: `false` when the local port is taken (another forward,
     * another program) or adb refused, so the caller picks another port (T315: the Node.js default port 9229, which
     * `chrome://inspect` lists without configuration).
     */
    fun forwardIfFree(serial: String, localPort: Int, remotePort: Int): Boolean {
        if (localPort !in 1..65535) return false
        return try {
            exec("-s", serial, "forward", "--no-rebind", "tcp:$localPort", "tcp:$remotePort").isSuccess
        } catch (e: IOException) {
            false
        }
    }

    /**
     * `adb forward tcp:0 tcp:<remotePort>`: adb picks a free local port and prints it (3-Probe P9.2 item 2, the DAP port of
     * a debug session). Returns that port.
     */
    fun forwardAnyPort(serial: String, remotePort: Int): Int {
        val result = execOrThrow("-s", serial, "forward", "tcp:0", "tcp:$remotePort")
        return parseForwardPort(result.stdout) ?: throw AdbCommandException(result)
    }

    companion object {
        /** The port printed by `adb forward tcp:0 ...` (adb prints it alone on a line). */
        fun parseForwardPort(stdout: String): Int? =
            stdout.lineSequence().map { it.trim() }.firstOrNull { it.matches(Regex("\\d{1,5}")) }?.toInt()?.takeIf { it in 1..65535 }
    }

    /** Best effort: the device may be gone already. */
    fun removeForward(serial: String, localPort: Int) {
        try {
            exec("-s", serial, "forward", "--remove", "tcp:$localPort", timeoutMillis = 10_000)
        } catch (e: Exception) {
            // Ignored, like the extension.
        }
    }
}
