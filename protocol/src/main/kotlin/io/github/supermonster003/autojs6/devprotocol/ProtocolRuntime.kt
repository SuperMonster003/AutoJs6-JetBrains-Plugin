package io.github.supermonster003.autojs6.devprotocol

import java.util.ArrayDeque
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Debug log of the protocol module; the plugin routes it to the IDE log. Messages never contain script text or file content. */
interface ProtocolLogger {
    fun debug(message: String) {}
    fun warn(message: String, error: Throwable? = null) {}

    companion object {
        val NONE: ProtocolLogger = object : ProtocolLogger {}
    }
}

/**
 * Threads used by the protocol module (T1: no coroutines). One instance per application (the plugin keeps one in an
 * application service, tests create their own); [close] stops every thread it created.
 *
 * - [scheduler]: a single daemon thread for timers (handshake, heartbeat, request timeouts, reconnect delays).
 *   Timer tasks only change state or enqueue writes; they never block.
 * - [workers]: daemon threads for blocking work (connecting sockets, accepting, delivering listener callbacks,
 *   completing request futures). Continuations of the futures returned by this module run here, never on a
 *   socket reader thread, so a slow continuation cannot stall the heartbeat.
 * - Every connection additionally owns one reader and one writer thread (see `DeviceConnection`).
 */
class ProtocolRuntime(val logger: ProtocolLogger = ProtocolLogger.NONE) : AutoCloseable {

    private val threadIndex = AtomicInteger()

    internal fun threadFactory(prefix: String): ThreadFactory = ThreadFactory { runnable ->
        Thread(runnable, "$prefix-${threadIndex.incrementAndGet()}").apply { isDaemon = true }
    }

    val scheduler: ScheduledExecutorService = ScheduledThreadPoolExecutor(1, threadFactory("AutoJs6-devprotocol-timer")).apply {
        removeOnCancelPolicy = true
        executeExistingDelayedTasksAfterShutdownPolicy = false
    }

    val workers: ExecutorService = Executors.newCachedThreadPool(threadFactory("AutoJs6-devprotocol-worker"))

    @Volatile
    var isClosed: Boolean = false
        private set

    /** Schedules [task] after [delayMillis]; returns `null` once the runtime is closed. */
    fun schedule(delayMillis: Long, task: () -> Unit): ScheduledFuture<*>? = try {
        scheduler.schedule({ runGuarded("timer", task) }, maxOf(0L, delayMillis), TimeUnit.MILLISECONDS)
    } catch (e: RejectedExecutionException) {
        null
    }

    /** Runs [task] on a worker thread; silently drops it once the runtime is closed. */
    fun execute(task: () -> Unit) {
        try {
            workers.execute { runGuarded("worker", task) }
        } catch (e: RejectedExecutionException) {
            logger.debug("runtime closed, task dropped")
        }
    }

    /** A queue whose tasks run one after another on the worker threads, in submission order. */
    fun newSerialExecutor(): Executor = SerialExecutor(this)

    internal fun newThread(prefix: String, body: () -> Unit): Thread = threadFactory(prefix).newThread { runGuarded(prefix, body) }

    internal fun runGuarded(where: String, task: () -> Unit) {
        try {
            task()
        } catch (t: Throwable) {
            logger.warn("uncaught error in $where", t)
        }
    }

    override fun close() {
        isClosed = true
        scheduler.shutdownNow()
        workers.shutdown()
        workers.awaitTermination(2, TimeUnit.SECONDS)
        workers.shutdownNow()
    }
}

/** Serial queue on top of the runtime's workers: tasks never overlap and run in submission order. */
private class SerialExecutor(private val runtime: ProtocolRuntime) : Executor {

    private val tasks = ArrayDeque<Runnable>()
    private var active = false

    override fun execute(command: Runnable) {
        synchronized(this) {
            tasks.add(command)
            if (active) return
            active = true
        }
        try {
            runtime.workers.execute(::drain)
        } catch (e: RejectedExecutionException) {
            synchronized(this) {
                tasks.clear()
                active = false
            }
        }
    }

    private fun drain() {
        while (true) {
            val next = synchronized(this) {
                tasks.pollFirst() ?: run {
                    active = false
                    null
                }
            } ?: return
            runtime.runGuarded("listener") { next.run() }
        }
    }
}
