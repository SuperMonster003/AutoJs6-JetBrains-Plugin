package io.github.supermonster003.autojs6.jetbrains.debug.lsp4ij

import com.intellij.execution.ui.ConsoleViewContentType
import com.intellij.openapi.progress.ProgressIndicator
import com.redhat.devtools.lsp4ij.dap.DAPDebugProcess
import com.redhat.devtools.lsp4ij.dap.DebugMode
import com.redhat.devtools.lsp4ij.dap.client.DAPClient
import com.redhat.devtools.lsp4ij.settings.ServerTrace
import io.github.supermonster003.autojs6.jetbrains.debug.AutoJs6DebugSession
import org.eclipse.lsp4j.debug.ContinuedEventArguments
import org.eclipse.lsp4j.jsonrpc.ResponseErrorException
import org.eclipse.lsp4j.jsonrpc.services.JsonNotification
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ExecutionException

/**
 * LSP4IJ's DAP client with what 3-Probe Debugger needs (3-Probe P9.2 item 1):
 *
 * - `continued` resumes the IDE's view (Q143 B): 3-Probe sends it when a thread runs again without a request from the IDE
 *   (another client, `pause` timeouts, evaluation that resumes); LSP4IJ 0.30 ignores the event and would keep showing
 *   the old frames.
 * - `autojs6.nodeInspector` is accepted and ignored here (LSP4IJ would complain about an unknown notification): the
 *   relay hook of [AutoJs6DebugSession] attaches the JavaScript debugger (3-Probe P9.3).
 * - Pause Program (T312): LSP4IJ implements `startPausing` but never marks the session as able to pause, so the action
 *   stayed disabled while a script ran (E4 2026-11-27, P9.2 item 12); every DAP adapter answers `pause`.
 * - A session that did not start (T310): when 3-Probe Debugger refused `launch` / `attach` (the phone refused the
 *   pairing or did not answer within 90 s, another error), LSP4IJ would print the exception (`ExecutionException:
 *   ResponseErrorException: pairing_refused`). The main session prints the text of the plugin language that the relay
 *   put into the response ([AutoJs6DebugSession.startFailure]), tells it in a notification and ends quietly.
 */
class AutoJs6DapClient(
    private val process: DAPDebugProcess,
    dapParameters: Map<String, Any>,
    isDebug: Boolean,
    debugMode: DebugMode,
    serverTrace: ServerTrace,
    private val parent: DAPClient?,
) : DAPClient(process, dapParameters, isDebug, debugMode, serverTrace, parent) {

    init {
        process.session.setPauseActionSupported(true)
    }

    override fun continued(args: ContinuedEventArguments) {
        val session = process.session ?: return
        if (session.isSuspended) session.sessionResumed()
    }

    @Suppress("unused", "UNUSED_PARAMETER")
    @JsonNotification("autojs6.nodeInspector")
    fun nodeInspector(body: Any?) {
        // Handled by the relay hook (3-Probe P9.3).
    }

    override fun connectToServer(indicator: ProgressIndicator): CompletableFuture<Void> {
        if (parent != null) return super.connectToServer(indicator)
        val descriptor = process.serverDescriptor as? AutoJs6DebugAdapterDescriptor
        // LSP4IJ calls this on its launch task after the local relay is ready, before opening the DAP connection.
        if (descriptor != null && !descriptor.handler.prepareProject(indicator)) {
            return CompletableFuture.failedFuture(CancellationException())
        }
        val started = super.connectToServer(indicator)
        val result = CompletableFuture<Void>()
        started.whenComplete { value, error ->
            if (error == null) {
                result.complete(value)
                return@whenComplete
            }
            val session = descriptor?.session
            val refused = rootCause(error) as? ResponseErrorException
            when {
                session == null || refused == null -> result.completeExceptionally(error)
                session.cancelled || process.session.isStopped -> result.completeExceptionally(CancellationException())
                else -> {
                    val text = session.startFailureText(refused.message)
                    process.print(text, ConsoleViewContentType.ERROR_OUTPUT)
                    session.reportStartFailure(text)
                    // LSP4IJ stops the session quietly on a cancellation (it prints an error with class names otherwise).
                    result.completeExceptionally(CancellationException(text))
                }
            }
        }
        return result
    }

    private fun rootCause(error: Throwable): Throwable {
        var cause = error
        while ((cause is CompletionException || cause is ExecutionException) && cause.cause != null) cause = cause.cause!!
        return cause
    }
}
