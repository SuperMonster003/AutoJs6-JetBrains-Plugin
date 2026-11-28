package io.github.supermonster003.autojs6.jetbrains.debug.lsp4ij

import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessOutputTypes
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.util.Key
import com.intellij.util.concurrency.AppExecutorUtil
import com.redhat.devtools.lsp4ij.dap.DAPServerReadyTracker
import com.redhat.devtools.lsp4ij.dap.DebugMode
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.debug.AutoJs6DebugSession
import java.io.OutputStream
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The "debug adapter process" LSP4IJ starts (3-Probe P9.2 item 2): not an OS process, the session of the IDE side.
 *
 * - LAUNCH: on [startNotify] it prepares off the EDT (bootstrap, channel, pairing key, sources; the steps are printed),
 *   starts the loopback relay and prints the ready line LSP4IJ waits for ([READY_PATTERN]). A failure tells the user,
 *   cancels LSP4IJ's ready tracker (so LSP4IJ adds no exception of its own, T310) and terminates.
 * - ATTACH: the relay is already listening ([AutoJs6DebugAdapterDescriptor.getServerReadyConfig]) and prepares when LSP4IJ
 *   connects; the handler only lives as long as the relay (T301 l).
 *
 * Stopping the handler ends the session: the relay, the channel and an ADB forward (T301 g).
 */
class AutoJs6DebugProcessHandler(private val session: AutoJs6DebugSession, private val mode: DebugMode) : ProcessHandler() {

    private val ended = AtomicBoolean()

    override fun startNotify() {
        super.startNotify()
        if (mode == DebugMode.LAUNCH) {
            AppExecutorUtil.getAppExecutorService().execute(::prepare)
        } else {
            print(AutoJs6Bundle.message("debug.console.attaching", session.spec.source.label, session.device.deviceName) + "\n", ProcessOutputTypes.SYSTEM)
        }
    }

    private fun prepare() {
        try {
            // The "preparing" line is the first status of the session (one line, T311).
            session.prepare { print("$it\n", ProcessOutputTypes.SYSTEM) }
            if (ended.get()) return
            val relay = session.startRelay { end(0) }
            print("$READY_PREFIX${relay.host}:${relay.port}\n", ProcessOutputTypes.STDOUT)
        } catch (e: Throwable) {
            val text = session.report(e)
            if (text != null) print("$text\n", ProcessOutputTypes.STDERR)
            LOG.info("preparation failed: ${e.javaClass.simpleName}")
            // A cancellation, not an error: LSP4IJ prints an error with its exception class names (T310); the text is
            // already in the console and in the notification.
            DAPServerReadyTracker.getServerReadyTracker(this)
                ?.completeExceptionally(CancellationException(text ?: AutoJs6Bundle.message("debug.relay.cancelled")))
            session.close()
            end(1)
        }
    }

    /** The relay ended (ATTACH): the session is over. */
    fun relayFinished() {
        end(0)
    }

    private fun print(text: String, type: Key<*>) {
        if (!ended.get()) notifyTextAvailable(text, type)
    }

    private fun end(code: Int) {
        if (ended.compareAndSet(false, true)) notifyProcessTerminated(code)
    }

    override fun destroyProcessImpl() {
        session.close()
        end(0)
    }

    override fun detachProcessImpl() {
        session.close()
        if (ended.compareAndSet(false, true)) notifyProcessDetached()
    }

    override fun detachIsDefault(): Boolean = false

    override fun getProcessInput(): OutputStream? = null

    companion object {
        private val LOG = Logger.getInstance(AutoJs6DebugProcessHandler::class.java)

        private const val READY_PREFIX = "AutoJs6 relay listening at "

        /** What LSP4IJ waits for in LAUNCH mode; the relay is always on loopback. */
        const val READY_PATTERN: String = "${READY_PREFIX}\${address}:\${port}"
    }
}
