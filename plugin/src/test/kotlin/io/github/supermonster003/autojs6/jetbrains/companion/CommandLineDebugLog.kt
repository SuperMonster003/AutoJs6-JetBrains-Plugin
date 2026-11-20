package io.github.supermonster003.autojs6.jetbrains.companion

import java.util.concurrent.CopyOnWriteArrayList
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger

/**
 * Captures what `GeneralCommandLine.createProcess()` writes to its debug log (the command, the working directory and
 * the environment of each process it starts) until [close]. The test framework treats debug as enabled outside stress
 * tests and writes it through java.util.logging at FINE, so the logger of that category is opened to every level here.
 */
internal class CommandLineDebugLog : AutoCloseable {
    val records: MutableList<String> = CopyOnWriteArrayList()
    private val logger: Logger = Logger.getLogger("#com.intellij.execution.configurations.GeneralCommandLine")
    private val levelBefore: Level? = logger.level
    private val handler = object : Handler() {
        override fun publish(record: LogRecord) {
            records += listOfNotNull(record.message, record.parameters?.joinToString(), record.thrown?.toString()).joinToString(" ")
        }

        override fun flush() {}

        override fun close() {}
    }

    init {
        handler.level = Level.ALL
        logger.level = Level.ALL
        logger.addHandler(handler)
    }

    /** True when at least one process start was logged, so that a search of [records] means something. */
    val capturedAStart: Boolean get() = records.any { "NO_COLOR" in it }

    override fun close() {
        logger.removeHandler(handler)
        logger.level = levelBefore
    }
}
