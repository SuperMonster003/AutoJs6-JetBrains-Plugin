package io.github.supermonster003.autojs6.jetbrains.debug.lsp4ij

import com.redhat.devtools.lsp4ij.dap.DAPDebugProcess
import com.redhat.devtools.lsp4ij.dap.DebugMode
import com.redhat.devtools.lsp4ij.dap.client.DAPClient
import com.redhat.devtools.lsp4ij.settings.ServerTrace
import org.eclipse.lsp4j.debug.ContinuedEventArguments
import org.eclipse.lsp4j.jsonrpc.services.JsonNotification

/**
 * LSP4IJ's DAP client with what 3-Probe Debugger needs (3-Probe P9.2 item 1):
 *
 * - `continued` resumes the IDE's view (Q143 B): 3-Probe sends it when a thread runs again without a request from the IDE
 *   (another client, `pause` timeouts, evaluation that resumes); LSP4IJ 0.30 ignores the event and would keep showing
 *   the old frames.
 * - `autojs6.nodeInspector` is accepted and ignored here (LSP4IJ would complain about an unknown notification): the
 *   relay hook of [io.github.supermonster003.autojs6.jetbrains.debug.AutoJs6DebugSession] attaches the JavaScript
 *   debugger (3-Probe P9.3).
 */
class AutoJs6DapClient(
    private val process: DAPDebugProcess,
    dapParameters: Map<String, Any>,
    isDebug: Boolean,
    debugMode: DebugMode,
    serverTrace: ServerTrace,
    parentClient: DAPClient?,
) : DAPClient(process, dapParameters, isDebug, debugMode, serverTrace, parentClient) {

    override fun continued(args: ContinuedEventArguments) {
        val session = process.session ?: return
        if (session.isSuspended) session.sessionResumed()
    }

    @Suppress("unused", "UNUSED_PARAMETER")
    @JsonNotification("autojs6.nodeInspector")
    fun nodeInspector(body: Any?) {
        // Handled by the relay hook (3-Probe P9.3).
    }
}
