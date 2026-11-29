package io.github.supermonster003.autojs6.jetbrains.debug.lsp4ij

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.RunConfigurationOptions
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.redhat.devtools.lsp4ij.dap.DAPDebugProcess
import com.redhat.devtools.lsp4ij.dap.DebugMode
import com.redhat.devtools.lsp4ij.dap.client.DAPClient
import com.redhat.devtools.lsp4ij.dap.definitions.DebugAdapterServerDefinition
import com.redhat.devtools.lsp4ij.dap.descriptors.DebugAdapterDescriptor
import com.redhat.devtools.lsp4ij.dap.descriptors.ServerReadyConfig
import com.redhat.devtools.lsp4ij.settings.ServerTrace
import io.github.supermonster003.autojs6.devprotocol.debug.DebugConfigs
import io.github.supermonster003.autojs6.jetbrains.debug.AutoJs6DebugService
import io.github.supermonster003.autojs6.jetbrains.debug.AutoJs6DebugSession
import io.github.supermonster003.autojs6.jetbrains.debug.DebugRequest
import io.github.supermonster003.autojs6.jetbrains.debug.DebugSpec
import org.eclipse.lsp4j.debug.InitializeRequestArguments
import java.io.IOException

/**
 * One AutoJs6 debug session for LSP4IJ (3-Probe P9.2 items 1 - 2). The "server" is the IDE side's loopback relay of
 * [AutoJs6DebugSession], one 127.0.0.1 ephemeral port per session:
 *
 * - LAUNCH: [AutoJs6DebugProcessHandler] prints the local relay's ready line. Projects prepare on LSP4IJ's launch task
 *   before the client connects. Scripts and device files prepare before the ready line.
 * - ATTACH (`targetId` / `targetName`): the relay listens before LSP4IJ connects and prepares then; the handler is
 *   ours instead of LSP4IJ's `NopProcessHandler`, so the session ends with the relay (T301 l).
 *
 * The DAP parameters are the appendix D arguments of the configuration; the relay adds `program` / `content` /
 * `localRoot` / `remoteRoot` and the pairing key once prepared (T301 j).
 */
class AutoJs6DebugAdapterDescriptor(
    options: RunConfigurationOptions,
    environment: ExecutionEnvironment,
    definition: DebugAdapterServerDefinition?,
    val spec: DebugSpec,
) : DebugAdapterDescriptor(options, environment, definition) {

    val session: AutoJs6DebugSession = AutoJs6DebugSession(environment.project, spec)

    private val mode: DebugMode = if (spec.request == DebugRequest.ATTACH) DebugMode.ATTACH else DebugMode.LAUNCH

    internal val handler: AutoJs6DebugProcessHandler by lazy { AutoJs6DebugProcessHandler(session, mode) }

    override fun getDebugMode(): DebugMode = mode

    override fun startServer(): ProcessHandler = handler

    override fun startServer(debugMode: DebugMode): ProcessHandler = handler

    override fun getServerReadyConfig(debugMode: DebugMode): ServerReadyConfig {
        if (debugMode != DebugMode.ATTACH) return ServerReadyConfig(AutoJs6DebugProcessHandler.READY_PATTERN)
        val relay = try {
            session.startRelay { handler.relayFinished() }
        } catch (e: IOException) {
            throw ExecutionException(e.message ?: e.javaClass.simpleName, e)
        }
        return ServerReadyConfig(relay.host, relay.port)
    }

    override fun getDapParameters(): Map<String, Any> = DebugSpec.toMap(spec.baseArguments())

    override fun createInitializeRequestArguments(dapParameters: Map<String, Any>): InitializeRequestArguments =
        super.createInitializeRequestArguments(dapParameters).apply {
            clientID = DebugConfigs.CLIENT_ID
            clientName = ApplicationInfo.getInstance().fullApplicationName
            adapterID = DebugConfigs.DEBUG_TYPE
        }

    override fun getFileType(): FileType? = null

    /** LSP4IJ's breakpoint handler asks the descriptor which breakpoints to send (spike results: else "not supported"). */
    override fun isDebuggableFile(file: VirtualFile, project: Project): Boolean = AutoJs6DebugService.isDebuggableFile(project, file)

    override fun createClient(
        debugProcess: DAPDebugProcess,
        dapParameters: Map<String, Any>,
        isDebug: Boolean,
        debugMode: DebugMode,
        serverTrace: ServerTrace,
        parentClient: DAPClient?,
    ): DAPClient = AutoJs6DapClient(debugProcess, dapParameters, isDebug, debugMode, serverTrace, parentClient)
}
