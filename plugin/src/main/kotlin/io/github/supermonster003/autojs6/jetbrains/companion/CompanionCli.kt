package io.github.supermonster003.autojs6.jetbrains.companion

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.util.SystemInfo
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6AdbService
import io.github.supermonster003.autojs6.jetbrains.settings.AutoJs6Settings
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The command line `autojs6-companion` (P9.1, T45): where it is, which version it is, how to start it and what its exit
 * status means. The plugin never rewrites the checks or the deploy of the command line; it runs it with `--json`, reads
 * the JSON of stdout and the exit status, and shows the English lines of stderr as they are.
 */
data class CompanionVersion(val major: Int, val minor: Int, val patch: Int) : Comparable<CompanionVersion> {

    override fun compareTo(other: CompanionVersion): Int = compareValuesBy(this, other, { it.major }, { it.minor }, { it.patch })

    override fun toString(): String = "$major.$minor.$patch"

    companion object {
        /** `build` and `--plugin-settings` came with 1.1.0 (T45). */
        val MINIMUM: CompanionVersion = CompanionVersion(1, 1, 0)

        /**
         * `plugins --json` (the plugin list of the official index, P10.1), `--events` (the progress events, P10.2, T47) and
         * the line `cancel` on the standard input (the safe cancel, P10.5, T216) came with 1.2.0.
         */
        val CATALOG_AND_PROGRESS: CompanionVersion = CompanionVersion(1, 2, 0)

        private val PATTERN = Regex("""(?<![\d.])(\d{1,6})\.(\d{1,6})\.(\d{1,6})""")

        /** The first `a.b.c` of [text] (`--version` prints `1.1.0`), or `null`. */
        fun parse(text: String): CompanionVersion? {
            val match = PATTERN.find(text) ?: return null
            val (major, minor, patch) = match.destructured
            return CompanionVersion(major.toInt(), minor.toInt(), patch.toInt())
        }
    }
}

/** Where the command line was found: the setting "autojs6-companion" (and Node.js), or PATH. */
enum class CompanionSource { SETTINGS, PATH }

/** How to start the command line: [command] is the program and the arguments before the subcommand. */
data class CompanionLauncher(val command: List<String>, val source: CompanionSource) {
    /** One line for the settings page and the output: the program, and the script after Node.js. */
    val display: String get() = command.joinToString(" ")
}

/** Why the command line cannot be used; [detail] is a path or a version for the message. */
enum class CompanionProblem { NOT_FOUND, CONFIGURED_MISSING, NOT_EXECUTABLE, NODE_MISSING, NO_VERSION, TOO_OLD, START_FAILED }

class CompanionUnavailable(val problem: CompanionProblem, val detail: String = "") : Exception("$problem $detail")

/**
 * Finds the command line (T45): the setting first, then PATH.
 *
 * The setting takes the executable `autojs6-companion` (on Windows the `.cmd` that npm writes), the package directory
 * (its `dist/cli.js` runs with Node.js), or the script `cli.js` itself. Node.js is the setting "Node.js" or `node` in
 * PATH.
 */
object CompanionLocator {
    const val EXECUTABLE: String = "autojs6-companion"

    /** The entry script inside the package directory of the npm package. */
    const val PACKAGE_ENTRY: String = "dist/cli.js"

    fun locate(
        configured: String,
        configuredNode: String,
        pathEnv: String? = System.getenv("PATH"),
        windows: Boolean = SystemInfo.isWindows,
    ): CompanionLauncher {
        val setting = configured.trim()
        if (setting.isEmpty()) {
            val found = findInPath(pathEnv, windows, EXECUTABLE) ?: throw CompanionUnavailable(CompanionProblem.NOT_FOUND)
            return CompanionLauncher(listOf(found.toString()), CompanionSource.PATH)
        }
        val path = toPath(setting) ?: throw CompanionUnavailable(CompanionProblem.CONFIGURED_MISSING, setting)
        val script = when {
            Files.isDirectory(path) -> path.resolve(PACKAGE_ENTRY).takeIf { Files.isRegularFile(it) }
                ?: executableIn(path, windows)?.let { return CompanionLauncher(listOf(it.toString()), CompanionSource.SETTINGS) }
                ?: throw CompanionUnavailable(CompanionProblem.CONFIGURED_MISSING, path.resolve(PACKAGE_ENTRY).toString())
            !Files.isRegularFile(path) -> throw CompanionUnavailable(CompanionProblem.CONFIGURED_MISSING, setting)
            isScript(path) -> path
            isExecutable(path, windows) -> return CompanionLauncher(listOf(path.toString()), CompanionSource.SETTINGS)
            else -> throw CompanionUnavailable(CompanionProblem.NOT_EXECUTABLE, setting)
        }
        return CompanionLauncher(listOf(node(configuredNode, pathEnv, windows).toString(), script.toString()), CompanionSource.SETTINGS)
    }

    private fun node(configured: String, pathEnv: String?, windows: Boolean): Path {
        val setting = configured.trim()
        if (setting.isEmpty()) return findInPath(pathEnv, windows, "node") ?: throw CompanionUnavailable(CompanionProblem.NODE_MISSING)
        val path = toPath(setting)?.takeIf { Files.isRegularFile(it) } ?: throw CompanionUnavailable(CompanionProblem.NODE_MISSING, setting)
        if (!isExecutable(path, windows)) throw CompanionUnavailable(CompanionProblem.NOT_EXECUTABLE, setting)
        return path
    }

    private fun toPath(text: String): Path? = try {
        Paths.get(text).takeIf { Files.exists(it) }
    } catch (e: InvalidPathException) {
        null
    }

    private fun isScript(path: Path): Boolean = path.fileName.toString().substringAfterLast('.', "").lowercase() in setOf("js", "mjs", "cjs")

    private fun windowsNames(name: String): List<String> = listOf("$name.cmd", "$name.exe", "$name.bat")

    private fun isExecutable(path: Path, windows: Boolean): Boolean =
        if (windows) windowsNames("").any { path.fileName.toString().lowercase().endsWith(it) } else Files.isExecutable(path)

    private fun executableIn(dir: Path, windows: Boolean): Path? =
        (if (windows) windowsNames(EXECUTABLE) else listOf(EXECUTABLE)).map { dir.resolve(it) }
            .firstOrNull { Files.isRegularFile(it) && isExecutable(it, windows) }

    fun findInPath(pathEnv: String?, windows: Boolean, name: String): Path? {
        val names = if (windows) windowsNames(name) else listOf(name)
        for (entry in pathEnv.orEmpty().split(if (windows) ';' else ':')) {
            val dir = entry.trim().removeSurrounding("\"").takeIf { it.isNotEmpty() } ?: continue
            val base = try {
                Paths.get(dir)
            } catch (e: InvalidPathException) {
                continue
            }
            for (candidate in names) {
                val file = base.resolve(candidate)
                if (Files.isRegularFile(file) && isExecutable(file, windows)) return file
            }
        }
        return null
    }
}

/** Exit status of the command line (`src/cli/exit-codes.ts`, only added to); [UNKNOWN] for any other code. */
enum class CompanionExit(val code: Int) {
    OK(0),
    CHECK_FAILED(1),
    USAGE(2),
    FILE(3),
    ADB_NOT_FOUND(10),
    NO_DEVICE(11),
    UNAUTHORIZED(12),
    NOT_READY(13),
    DEVICE_SELECTION(14),
    ADB_FAILED(15),
    INDEX_UNAVAILABLE(20),
    DOWNLOAD_FAILED(21),
    DEPLOY_FAILED(30),
    DEPLOY_INCOMPLETE(31),

    /** deploy or build was cancelled and items were left out (1.2.0, T216). */
    CANCELLED(32),
    INTERNAL(70),

    /** The second Ctrl+C of a terminal ended the command line at once (1.2.0; the IDE never sends it, T217). */
    INTERRUPTED(130),
    UNKNOWN(-1),
    ;

    /** The bundle key of the explanation, `companion.exit.<name>`. */
    val messageKey: String get() = "companion.exit.${name.lowercase().replace('_', '.')}"

    companion object {
        fun of(code: Int): CompanionExit = values().firstOrNull { it.code == code && it != UNKNOWN } ?: UNKNOWN
    }
}

/** What one run of the command line printed. [stderr] are its lines as they are. */
class CompanionRun(val exitCode: Int, val stdout: String, val stderr: List<String>) {
    val exit: CompanionExit get() = CompanionExit.of(exitCode)
}

/**
 * A started command line; [result] completes when it has ended and both of its streams are read. [input] is its standard
 * input, kept open only for `--events` (T216).
 */
class CompanionProcess internal constructor(val process: Process, val result: CompletableFuture<CompanionRun>, private val input: OutputStream? = null) {

    private val cancelSent = AtomicBoolean(false)

    /** Whether [requestCancel] has written the line `cancel`. */
    val cancelRequested: Boolean get() = cancelSent.get()

    /**
     * Asks the command line to cancel (T216): writes the line `cancel` to its standard input, once. `false` when the
     * standard input is not kept open, when the line was written before, or when the process has ended (the write fails).
     */
    fun requestCancel(): Boolean {
        val stream = input ?: return false
        if (!cancelSent.compareAndSet(false, true)) return false
        return try {
            synchronized(stream) {
                stream.write(CANCEL_LINE.toByteArray(StandardCharsets.UTF_8))
                stream.flush()
            }
            true
        } catch (e: IOException) {
            false
        }
    }

    companion object {
        /** The line of the standard input that asks the command line 1.2.0 to cancel (`src/cli/cancel.ts`). */
        const val CANCEL_LINE: String = "cancel\n"
    }
}

/**
 * Starts the command line as a child process (T45, T46). [password] goes only into the environment variable
 * [PASSWORD_ENV] of the child; an inherited variable of that name is always removed, so that a dry run never gets one.
 * The caller zeroes the array. [onStderr] gets each line of stderr on a reader thread.
 *
 * [keepInput] (`--events`, T216) keeps the standard input open for [CompanionProcess.requestCancel]; otherwise it is
 * closed at once. [onStdout] gets each line of stdout on a reader thread as it comes (the progress events); stdout is
 * also kept whole for [CompanionRun.stdout] either way.
 */
object CompanionRunner {
    const val PASSWORD_ENV: String = "AUTOJS6_COMPANION_PASSWORD"

    fun commandLine(launcher: CompanionLauncher, args: List<String>, workDir: Path? = null): GeneralCommandLine = companionLine(launcher, args, workDir)

    private fun companionLine(launcher: CompanionLauncher, args: List<String>, workDir: Path? = null): CompanionCommandLine {
        val line = CompanionCommandLine(launcher.command + args)
        line.withCharset(StandardCharsets.UTF_8)
        line.withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.NONE)
        System.getenv().forEach { (key, value) -> if (!key.equals(PASSWORD_ENV, ignoreCase = true)) line.environment[key] = value }
        line.environment["NO_COLOR"] = "1"
        if (workDir != null) line.withWorkDirectory(workDir.toFile())
        return line
    }

    fun start(
        launcher: CompanionLauncher,
        args: List<String>,
        password: CharArray? = null,
        keepInput: Boolean = false,
        onStdout: ((String) -> Unit)? = null,
        onStderr: (String) -> Unit = {},
    ): CompanionProcess {
        val line = companionLine(launcher, args)
        line.password = password?.takeIf { it.isNotEmpty() }
        val process = try {
            line.createProcess()
        } catch (e: Exception) {
            throw CompanionUnavailable(CompanionProblem.START_FAILED, e.message.orEmpty())
        } finally {
            line.password = null
        }
        val input = if (keepInput) process.outputStream else null
        if (input == null) process.outputStream.close()
        val stderr = ArrayList<String>()
        val errReader = Thread({
            BufferedReader(InputStreamReader(process.errorStream, StandardCharsets.UTF_8)).useLines { lines ->
                lines.forEach { text ->
                    synchronized(stderr) { stderr.add(text) }
                    try {
                        onStderr(text)
                    } catch (_: Exception) {
                    }
                }
            }
        }, "AutoJs6 companion stderr").apply { isDaemon = true; start() }
        val result = CompletableFuture<CompanionRun>()
        Thread({
            try {
                val stdout = if (onStdout == null) process.inputStream.readBytes().toString(StandardCharsets.UTF_8) else readLines(process, onStdout)
                val code = process.waitFor()
                errReader.join(TimeUnit.SECONDS.toMillis(10))
                input?.let { closeQuietly(it) }
                result.complete(CompanionRun(code, stdout, synchronized(stderr) { stderr.toList() }))
            } catch (e: Throwable) {
                input?.let { closeQuietly(it) }
                result.completeExceptionally(e)
            }
        }, "AutoJs6 companion stdout").apply { isDaemon = true; start() }
        return CompanionProcess(process, result, input)
    }

    /** Reads stdout line by line, gives each line to [onLine] and returns the whole text, each line ended by a line feed. */
    private fun readLines(process: Process, onLine: (String) -> Unit): String {
        val whole = StringBuilder()
        BufferedReader(InputStreamReader(process.inputStream, StandardCharsets.UTF_8)).useLines { lines ->
            lines.forEach { text ->
                whole.append(text).append('\n')
                try {
                    onLine(text)
                } catch (_: Exception) {
                }
            }
        }
        return whole.toString()
    }

    private fun closeQuietly(stream: OutputStream) {
        try {
            synchronized(stream) { stream.close() }
        } catch (_: IOException) {
        }
    }

    /** `--version` (T45): the launcher with its version, or [CompanionUnavailable] (missing, too old, not starting). */
    fun version(launcher: CompanionLauncher, timeoutSeconds: Long = 60): CompanionVersion {
        val run = try {
            start(launcher, listOf("--version")).result.get(timeoutSeconds, TimeUnit.SECONDS)
        } catch (e: CompanionUnavailable) {
            throw e
        } catch (e: Exception) {
            throw CompanionUnavailable(CompanionProblem.START_FAILED, e.message.orEmpty())
        }
        val version = CompanionVersion.parse(run.stdout).takeIf { run.exitCode == 0 }
            ?: throw CompanionUnavailable(CompanionProblem.NO_VERSION, (run.stdout.trim().lines() + run.stderr).firstOrNull { it.isNotBlank() }.orEmpty().take(200))
        if (version < CompanionVersion.MINIMUM) throw CompanionUnavailable(CompanionProblem.TOO_OLD, version.toString())
        return version
    }
}

/**
 * Command line whose [password] reaches the child but never [environment]: `GeneralCommandLine.createProcess()`
 * writes the command and its environment to the debug log (category `#com.intellij.execution.configurations.GeneralCommandLine`)
 * before it calls [createProcess] with the process builder, so the password is added to that builder only.
 */
private class CompanionCommandLine(command: List<String>) : GeneralCommandLine(command) {
    var password: CharArray? = null

    override fun createProcess(processBuilder: ProcessBuilder): Process {
        val secret = password
        // The environment of a process takes strings only; the copy lives until the builder is dropped.
        if (secret != null && secret.isNotEmpty()) processBuilder.environment()[CompanionRunner.PASSWORD_ENV] = String(secret)
        try {
            return super.createProcess(processBuilder)
        } finally {
            processBuilder.environment().remove(CompanionRunner.PASSWORD_ENV)
        }
    }
}

/**
 * Application service of the command line (P9.1): the launcher and its version, cached until the setting
 * "autojs6-companion" or "Node.js" (or PATH) changes, the adb of P2.4 for `--adb`, and the one companion pack task that
 * may run at a time (T47).
 */
@Service(Service.Level.APP)
class CompanionCli : Disposable {

    data class Resolved(val launcher: CompanionLauncher, val version: CompanionVersion)

    @Volatile
    private var cached: Pair<List<String>, Resolved>? = null

    private val busy = AtomicBoolean(false)

    init {
        ApplicationManager.getApplication().messageBus.connect(this).subscribe(AutoJs6Settings.TOPIC, AutoJs6Settings.Listener { old, new ->
            if (old.companionPath != new.companionPath || old.companionNodePath != new.companionNodePath) cached = null
        })
    }

    /** The command line of the settings, checked with `--version` (blocking: call it off the EDT). */
    fun resolve(): Resolved {
        val state = AutoJs6Settings.instanceOrNull()?.state
        val path = state?.companionPath.orEmpty()
        val node = state?.companionNodePath.orEmpty()
        val key = listOf(path, node, System.getenv("PATH").orEmpty())
        cached?.takeIf { it.first == key }?.let { return it.second }
        val launcher = CompanionLocator.locate(path, node)
        return Resolved(launcher, CompanionRunner.version(launcher)).also { cached = key to it }
    }

    /** The adb the plugin uses (setting, IDE SDK, PATH or the downloaded copy, D11), or `null` (blocking). */
    fun adbPath(): String? = AutoJs6AdbService.getInstance().detect()?.file?.path

    /** Takes the one task slot (T47); `false` while another companion pack task runs. */
    fun tryBegin(): Boolean = busy.compareAndSet(false, true)

    fun end() = busy.set(false)

    val isBusy: Boolean get() = busy.get()

    override fun dispose() = Unit

    companion object {
        fun getInstance(): CompanionCli = ApplicationManager.getApplication().getService(CompanionCli::class.java)
    }
}
