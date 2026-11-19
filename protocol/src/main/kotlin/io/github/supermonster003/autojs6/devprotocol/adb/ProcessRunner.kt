package io.github.supermonster003.autojs6.devprotocol.adb

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit

/** Result of a finished (or killed) child process. Output is decoded as UTF-8. */
data class ProcessResult(
    val command: List<String>,
    /** `-1` when the process was killed after the timeout. */
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val timedOut: Boolean,
) {
    val isSuccess: Boolean get() = !timedOut && exitCode == 0

    /** One line for error messages: stderr first, then stdout. */
    val message: String
        get() = when {
            timedOut -> "timed out"
            else -> stderr.trim().ifEmpty { stdout.trim() }.ifEmpty { "exit code $exitCode" }
        }
}

/** Runs short child processes (adb, routing tools) with a timeout, reading both streams so that none can block. */
fun interface ProcessRunner {

    /** Throws [IOException] when the executable cannot be started at all. */
    @Throws(IOException::class)
    fun run(command: List<String>, timeoutMillis: Long): ProcessResult

    companion object {
        val DEFAULT: ProcessRunner = ProcessRunner { command, timeoutMillis -> runProcess(command, timeoutMillis) }

        private fun runProcess(command: List<String>, timeoutMillis: Long): ProcessResult {
            val process = ProcessBuilder(command).redirectInput(ProcessBuilder.Redirect.from(nullDevice())).start()
            val stdout = StreamCollector(process.inputStream).also { it.start() }
            val stderr = StreamCollector(process.errorStream).also { it.start() }
            val finished = try {
                process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS)
            } catch (e: InterruptedException) {
                process.destroyForcibly()
                Thread.currentThread().interrupt()
                throw IOException("Interrupted while running ${command.first()}", e)
            }
            if (!finished) process.destroyForcibly()
            stdout.join(1_000)
            stderr.join(1_000)
            return ProcessResult(command, if (finished) process.exitValue() else -1, stdout.text(), stderr.text(), !finished)
        }

        private fun nullDevice(): File = File(if (System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)) "NUL" else "/dev/null")
    }
}

private class StreamCollector(private val input: InputStream) : Thread("AutoJs6-process-output") {
    private val buffer = java.io.ByteArrayOutputStream()

    init {
        isDaemon = true
    }

    override fun run() {
        try {
            input.use { it.copyTo(buffer) }
        } catch (e: IOException) {
            // The process was killed; keep what was read.
        }
    }

    fun text(): String = synchronized(buffer) { buffer.toString(Charsets.UTF_8) }
}
