package io.github.supermonster003.autojs6.jetbrains.debug

import com.google.gson.JsonObject
import com.intellij.credentialStore.CredentialAttributes
import com.intellij.credentialStore.Credentials
import com.intellij.credentialStore.generateServiceName
import com.intellij.execution.ExecutionException
import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.notification.Notification
import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.debug.DapPathRewriter
import io.github.supermonster003.autojs6.devprotocol.debug.DapRelayRefusedException
import io.github.supermonster003.autojs6.devprotocol.debug.DapRelayServer
import io.github.supermonster003.autojs6.devprotocol.debug.DapRelaySession
import io.github.supermonster003.autojs6.devprotocol.debug.DapSessionHooks
import io.github.supermonster003.autojs6.devprotocol.debug.DapUpstream
import io.github.supermonster003.autojs6.devprotocol.debug.Dap
import io.github.supermonster003.autojs6.devprotocol.debug.DebugBootstrap
import io.github.supermonster003.autojs6.devprotocol.debug.DebugChannelPlan
import io.github.supermonster003.autojs6.devprotocol.debug.DebugConfigs
import io.github.supermonster003.autojs6.devprotocol.debug.DebugPairing
import io.github.supermonster003.autojs6.devprotocol.debug.DebugPaths
import io.github.supermonster003.autojs6.devprotocol.debug.DebugProblem
import io.github.supermonster003.autojs6.devprotocol.debug.DebugProblemException
import io.github.supermonster003.autojs6.devprotocol.debug.DebugReady
import io.github.supermonster003.autojs6.devprotocol.debug.TcpUpstream
import io.github.supermonster003.autojs6.devprotocol.debug.TunnelUpstream
import io.github.supermonster003.autojs6.devprotocol.message.Features
import io.github.supermonster003.autojs6.devprotocol.request.DeviceRequests
import io.github.supermonster003.autojs6.devprotocol.sync.Md5
import io.github.supermonster003.autojs6.devprotocol.sync.ProjectPull
import io.github.supermonster003.autojs6.devprotocol.command.ProjectCommand
import io.github.supermonster003.autojs6.devprotocol.sync.ProjectTooLargeException
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6AdbService
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6DeviceService
import io.github.supermonster003.autojs6.jetbrains.project.AutoJs6Project
import io.github.supermonster003.autojs6.jetbrains.remotefs.copies.RemoteCopies
import io.github.supermonster003.autojs6.jetbrains.remotefs.copies.RemoteCopy
import io.github.supermonster003.autojs6.jetbrains.remotefs.copies.RemoteFiles
import io.github.supermonster003.autojs6.jetbrains.run.AutoJs6RunService
import io.github.supermonster003.autojs6.jetbrains.run.ScriptSources
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One debug session on the IDE side (3-Probe P9.2 item 2, T221): prepares it in the background (`debug.info` /
 * `debug.start`, the channel to 3-Probe Debugger, the source) and owns the loopback relay that LSP4IJ connects to.
 *
 * - LAUNCH: the process handler calls [prepare], then [startRelay], and prints the ready line.
 * - ATTACH: the relay is started at once and [prepare] runs when LSP4IJ connects (in the relay's connector).
 *
 * Nothing here runs on the EDT. Logs name commands and events only (no arguments, no keys).
 */
class AutoJs6DebugSession(val project: Project, val spec: DebugSpec) {

    /** What [prepare] found: the channel, its first upstream (the main session's), and what the relay adds. */
    class Prepared(
        val channel: DebugChannel,
        val upstream: DapUpstream,
        /** Added to the first `launch` / `attach` of the main session (T301 j). */
        val arguments: JsonObject,
        /** The PasswordSafe identity of a LAN channel (Q122 B); `null` on other channels. */
        val identity: String?,
        val pairingKey: String?,
        val rewriter: DapPathRewriter,
    )

    /**
     * A way to 3-Probe Debugger: every [open] gives a new upstream (the main session takes the first one, child
     * sessions open more). [close] undoes what the channel set up (the ADB forward, T301 f).
     */
    class DebugChannel(
        val kind: String,
        /** The LAN address, for the pairing identity. */
        val host: String?,
        /** A LAN channel: 3-Probe Debugger asks for pairing (Q122 B). */
        val lan: Boolean,
        /** Over a tunnel there are no child sessions (T158). */
        val childSessions: Boolean,
        private val opener: () -> DapUpstream,
        private val cleanup: () -> Unit = {},
    ) {
        private val closed = AtomicBoolean()

        fun open(): DapUpstream = opener()

        fun close() {
            if (!closed.compareAndSet(false, true)) return
            try {
                cleanup()
            } catch (e: Exception) {
                LOG.debug("closing the $kind channel failed", e)
            }
        }
    }

    @Volatile
    var cancelled: Boolean = false

    val device: DeviceConnection get() = spec.device

    private val deviceName: String get() = device.deviceName

    private val lock = Any()
    private val relayLock = Any()

    @Volatile
    private var prepared: Prepared? = null
    private var failure: Throwable? = null
    private val upstreamClaimed = AtomicBoolean()
    private val warnedOtherDevice = AtomicBoolean()
    private val pairingHints = ConcurrentHashMap<Long, PairingHint>()

    @Volatile
    private var relay: DapRelayServer? = null

    private class PairingHint(val timer: ScheduledFuture<*>?) {
        @Volatile
        var notification: Notification? = null
    }

    /* Preparation. */

    /**
     * Prepares the session once (blocking, background thread); later calls return the same result or throw the same
     * error. [status] gets progress texts for the console. Throws [DebugProblemException], [ExecutionException] with a
     * message for the user, or [CancellationException].
     */
    fun prepare(status: (String) -> Unit = {}): Prepared = synchronized(lock) {
        prepared?.let { return it }
        failure?.let { throw it }
        try {
            val result = doPrepare(status)
            // Published before the check, so a concurrent close() either sees it or is seen here (T301 g).
            prepared = result
            if (cancelled) {
                finish()
                throw CancellationException()
            }
            result
        } catch (e: Throwable) {
            failure = e
            throw e
        }
    }

    private fun doPrepare(status: (String) -> Unit): Prepared {
        checkCancelled()
        if (!device.isAttached) throw ExecutionException(AutoJs6Bundle.message("debug.device.gone", deviceName))
        status(AutoJs6Bundle.message("debug.console.preparing", spec.source.label, deviceName))
        val ready = DebugBootstrap.ready(device, device.device?.appVersion.orEmpty(), { cancelled }) { LOG.info("bootstrap: $it") }
        checkCancelled()
        val arguments = JsonObject()
        source(arguments, status)
        checkCancelled()
        val (channel, upstream) = openChannel(ready)
        try {
            arguments.addProperty("childSessions", spec.settings.childSessions && channel.childSessions)
            val identity = if (channel.lan) DebugPairing.identity(device.deviceId, channel.host) else null
            val key = identity?.let { readKey(it) }
            LOG.info("prepared ${spec.request.wire} of ${spec.source.javaClass.simpleName} over ${channel.kind}")
            return Prepared(channel, upstream, arguments, identity, key, rewriter())
        } catch (e: Throwable) {
            upstream.close()
            channel.close()
            throw e
        }
    }

    private fun checkCancelled() {
        if (cancelled || project.isDisposed) throw CancellationException()
    }

    /** Tries the channels in the order of [DebugBootstrap.planChannels] (VSCode `openDapChannel`). */
    private fun openChannel(ready: DebugReady): Pair<DebugChannel, DapUpstream> {
        testChannel?.let { factory ->
            val channel = factory(device, ready)
            return channel to channel.open()
        }
        val plans = DebugBootstrap.planChannels(
            spec.settings.transport,
            device.type,
            device.remoteAddress,
            device.target?.adbSerial,
            device.hasFeature(Features.DAP),
            deviceName,
        )
        val failures = ArrayList<String>()
        for ((index, plan) in plans.withIndex()) {
            checkCancelled()
            var channel: DebugChannel? = null
            try {
                channel = channelOf(plan, ready, last = index == plans.lastIndex)
                return channel to channel.open()
            } catch (e: CancellationException) {
                channel?.close()
                throw e
            } catch (e: Exception) {
                channel?.close()
                LOG.info("the ${plan.kind} channel failed: ${e.javaClass.simpleName}")
                failures += "${plan.kind}: ${e.message ?: e.javaClass.simpleName}"
            }
        }
        throw DebugProblemException(DebugProblem.Unreachable(failures), deviceName)
    }

    private fun channelOf(plan: DebugChannelPlan, ready: DebugReady, last: Boolean): DebugChannel = when (plan) {
        is DebugChannelPlan.Adb -> {
            // T301 f: an ephemeral local port per session, removed when the relay finishes.
            val adb = AutoJs6AdbService.getInstance().adb
            val port = adb.forwardAnyPort(plan.serial, ready.dapPort)
            DebugChannel(
                kind = plan.kind,
                host = null,
                lan = false,
                childSessions = true,
                opener = { TcpUpstream.connect("127.0.0.1", port, DebugMessages.relayTexts, ::relayLog) },
                cleanup = { adb.removeForward(plan.serial, port) },
            )
        }
        is DebugChannelPlan.Lan -> DebugChannel(
            kind = plan.kind,
            host = plan.host,
            lan = true,
            childSessions = true,
            opener = {
                TcpUpstream.connect(
                    plan.host, ready.dapPort, DebugMessages.relayTexts, ::relayLog,
                    timeoutMillis = if (last) TcpUpstream.CONNECT_TIMEOUT_MILLIS else LAN_PROBE_TIMEOUT_MILLIS,
                )
            },
        )
        DebugChannelPlan.Tunnel -> DebugChannel(
            kind = plan.kind,
            host = null,
            lan = false,
            childSessions = DebugBootstrap.childSessionsAllowed(plan),
            opener = { TunnelUpstream(device, ApplicationInfo.getInstance().fullApplicationName, DebugMessages.relayTexts, ::relayLog) },
        )
    }

    /** Completes the arguments with the source (VSCode `applySource`, T221). */
    private fun source(arguments: JsonObject, status: (String) -> Unit) {
        when (val source = spec.source) {
            is DebugSource.Script -> {
                // T301 m: local paths are nio strings, like LSP4IJ's DAPIJUtils.getFilePath.
                arguments.addProperty("program", source.file.toNioPath().toString())
                arguments.addProperty("content", ScriptSources.text(source.file))
            }
            is DebugSource.Project -> {
                val remoteDir = syncProject(source.project, status)
                val localRoot = source.project.path.toString()
                arguments.addProperty("project", localRoot)
                arguments.addProperty("localRoot", localRoot)
                arguments.addProperty("remoteRoot", remoteDir)
            }
            is DebugSource.DeviceFile -> {
                awaitUpload(source)
                // T301 e: the device runs its own file; frames come back to the local copy through the rewriter.
                arguments.addProperty("program", source.copy.remotePath)
            }
            is DebugSource.Attach -> Unit
        }
    }

    /**
     * Saves [autoJs6] to the device and waits until the device copy matches (T301 c, VSCode `syncProjectForDebug`):
     * an incremental `save_project`, then a comparison every 400 ms; after 10 s one full `save_project`; 30 s at most.
     * Returns the device directory.
     */
    private fun syncProject(autoJs6: AutoJs6Project, status: (String) -> Unit): String {
        val requests = DeviceRequests(device)
        val roots = try {
            requests.roots().get(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        } catch (e: Exception) {
            throw ExecutionException(AutoJs6Bundle.message("debug.project.no.roots", deviceName, describe(e)), e)
        }
        val remoteDir = DebugConfigs.joinRemotePath(roots.workingDir, autoJs6.folderName)
        val local = ProjectPull.listLocalFiles(autoJs6.path, autoJs6.filter).mapValues { (_, info) -> info.size to Md5.ofFile(info.path) }
        status(AutoJs6Bundle.message("debug.project.saving", autoJs6.name, deviceName))
        send(autoJs6, full = false)
        val started = System.currentTimeMillis()
        var fullSent = false
        var differ = local.size
        while (true) {
            checkCancelled()
            if (!device.isAttached) throw ExecutionException(AutoJs6Bundle.message("debug.device.gone", deviceName))
            differ = try {
                val remote = ProjectPull.listRemoteFiles(requests, remoteDir, autoJs6.path, autoJs6.filter)
                    .get(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                local.count { (relative, info) ->
                    val other = remote[relative]
                    val md5 = other?.md5
                    other == null || other.size != info.first || (md5 != null && !md5.equals(info.second, ignoreCase = true))
                }
            } catch (e: TimeoutException) {
                differ
            } catch (e: Exception) {
                // Not saved yet (the directory may not exist): compare again.
                local.size
            }
            if (differ == 0) return remoteDir
            val elapsed = System.currentTimeMillis() - started
            if (elapsed >= SYNC_TIMEOUT_MILLIS) {
                throw ExecutionException(
                    AutoJs6Bundle.message("debug.project.timeout", autoJs6.name, deviceName, SYNC_TIMEOUT_MILLIS / 1000, differ, local.size),
                )
            }
            if (!fullSent && elapsed >= SYNC_FULL_AFTER_MILLIS) {
                fullSent = true
                LOG.info("the device copy still differs after ${elapsed / 1000} s; sending the whole project")
                send(autoJs6, full = true)
            }
            Thread.sleep(SYNC_POLL_MILLIS)
        }
    }

    private fun send(autoJs6: AutoJs6Project, full: Boolean) {
        val archive = try {
            AutoJs6RunService.getInstance(project).syncProject(ProjectCommand.SAVE_PROJECT, autoJs6, device, full)
        } catch (e: ProjectTooLargeException) {
            throw ExecutionException(e.message ?: e.javaClass.simpleName, e)
        } catch (e: IOException) {
            throw ExecutionException(AutoJs6Bundle.message("debug.project.pack.failed", autoJs6.name, describe(e)), e)
        }
        if (archive == null) throw ExecutionException(AutoJs6Bundle.message("debug.device.gone", deviceName))
    }

    /**
     * A device file runs from the device (T301 e): the saved local copy is uploaded by the copy engine; wait a moment for
     * it, and warn when the device still has an older version.
     */
    private fun awaitUpload(source: DebugSource.DeviceFile) {
        val copies = copiesOf(source)
        Thread.sleep(UPLOAD_SETTLE_MILLIS)
        val deadline = System.currentTimeMillis() + UPLOAD_WAIT_MILLIS
        while (true) {
            checkCancelled()
            val copy = copies.find(source.file) ?: source.copy
            if (copy.state == RemoteCopy.State.SYNCED && !isUnsaved(source)) return
            if (System.currentTimeMillis() >= deadline) {
                DebugMessages.warning(project, AutoJs6Bundle.message("debug.device.copy.unsent", copy.name))
                return
            }
            Thread.sleep(UPLOAD_POLL_MILLIS)
        }
    }

    private fun isUnsaved(source: DebugSource.DeviceFile): Boolean = ReadAction.compute<Boolean, RuntimeException> {
        val manager = FileDocumentManager.getInstance()
        manager.getCachedDocument(source.file)?.let { manager.isDocumentUnsaved(it) } ?: false
    }

    private fun copiesOf(source: DebugSource.DeviceFile?): RemoteCopies =
        (source?.let { RemoteFiles.copyOf(it.file, create = false)?.first } ?: RemoteFiles.app()).copies

    /**
     * Frames and breakpoints of device files (T301 n): a local copy of a file of this device is the device path for
     * 3-Probe Debugger, and device paths with a local copy come back as the copy. Copies of another device stay local
     * (with one warning).
     */
    private fun rewriter(): DapPathRewriter {
        val copies = copiesOf(spec.source as? DebugSource.DeviceFile)
        return DebugPaths.rewriter(
            toDevice = { localPath ->
                val copy = copies.find(localPath)
                when {
                    copy == null -> null
                    copy.deviceId == device.deviceId -> copy.remotePath
                    else -> {
                        if (warnedOtherDevice.compareAndSet(false, true)) {
                            DebugMessages.warning(project, AutoJs6Bundle.message("debug.device.other", copy.name, copy.deviceName, deviceName))
                        }
                        null
                    }
                }
            },
            toLocal = { remotePath -> copies.find(device.deviceId, remotePath)?.localPath },
        )
    }

    /* Pairing keys (Q122 B): kept in PasswordSafe by device identity. */

    private fun attributes(identity: String): CredentialAttributes = pairingAttributes(identity)

    private fun readKey(identity: String): String? = try {
        PasswordSafe.instance.getPassword(attributes(identity))?.takeIf { it.isNotEmpty() }
    } catch (e: Exception) {
        LOG.warn("reading the pairing key failed: ${e.javaClass.simpleName}")
        null
    }

    private fun storeKey(identity: String, action: DebugPairing.Action) {
        ApplicationManager.getApplication().executeOnPooledThread {
            try {
                when (action) {
                    is DebugPairing.Action.Store -> {
                        PasswordSafe.instance.set(attributes(identity), Credentials(identity, action.key))
                        DebugMessages.info(project, AutoJs6Bundle.message("debug.pairing.stored", action.deviceName ?: deviceName))
                    }
                    DebugPairing.Action.Forget -> {
                        PasswordSafe.instance.set(attributes(identity), null)
                        DebugMessages.info(project, AutoJs6Bundle.message("debug.pairing.forgotten", deviceName))
                    }
                }
                LOG.info("pairing key ${if (action is DebugPairing.Action.Store) "stored" else "forgotten"}")
            } catch (e: Exception) {
                LOG.warn("storing the pairing key failed: ${e.javaClass.simpleName}")
            }
        }
    }

    /* The relay. */

    /**
     * Starts the loopback relay (once). LAUNCH calls it after [prepare]; ATTACH before, and the relay prepares when
     * LSP4IJ connects. [onFinished] runs once when the relay ended (T301 g).
     */
    fun startRelay(onFinished: () -> Unit = {}): DapRelayServer = synchronized(relayLock) {
        relay?.let { return it }
        DapRelayServer(
            AutoJs6DeviceService.getInstance().runtime,
            ::connect,
            DebugMessages.relayTexts,
            ::relayLog,
            onFinished = {
                finish()
                onFinished()
            },
        ).also { relay = it }
    }

    /** Ends the session: the relay, an unclaimed upstream, the channel, pending hints. Safe to call more than once. */
    fun close() {
        cancelled = true
        relay?.close()
        finish()
    }

    private fun finish() {
        val prepared = prepared
        if (prepared != null) {
            if (upstreamClaimed.compareAndSet(false, true)) prepared.upstream.close()
            prepared.channel.close()
        }
        for (seq in pairingHints.keys.toList()) answered(seq)
    }

    private fun connect(index: Int): DapRelaySession {
        if (index == 0) {
            val prepared = try {
                prepare()
            } catch (e: Throwable) {
                val text = report(e)
                throw DapRelayRefusedException(text ?: AutoJs6Bundle.message("debug.relay.cancelled"), e)
            }
            if (!upstreamClaimed.compareAndSet(false, true)) throw DapRelayRefusedException(AutoJs6Bundle.message("debug.relay.closed"))
            return DapRelaySession(prepared.upstream, Hooks(0, prepared))
        }
        val prepared = prepared ?: throw DapRelayRefusedException(AutoJs6Bundle.message("debug.relay.closed"))
        if (!prepared.channel.childSessions) throw DapRelayRefusedException(AutoJs6Bundle.message("debug.child.tunnel"))
        val upstream = try {
            prepared.channel.open()
        } catch (e: Exception) {
            throw DapRelayRefusedException(e.message ?: e.javaClass.simpleName, e)
        }
        return DapRelaySession(upstream, Hooks(index, prepared))
    }

    /** What the relay adds to one session (T221): arguments, pairing, path rewriting. Runs on relay threads. */
    private inner class Hooks(private val index: Int, private val prepared: Prepared) : DapSessionHooks {

        @Volatile
        private var argumentsAdded = false

        override fun toAdapter(message: JsonObject) {
            if (index == 0 && !argumentsAdded && (Dap.isRequest(message, "launch") || Dap.isRequest(message, "attach"))) {
                argumentsAdded = true
                val args = Dap.arguments(message) ?: JsonObject().also { message.add("arguments", it) }
                for ((key, value) in prepared.arguments.entrySet()) args.add(key, value.deepCopy())
            }
            prepared.rewriter.toAdapter(message)
        }

        override fun beforeSend(message: JsonObject) {
            if (!prepared.channel.lan) return
            if (!Dap.isRequest(message, "launch") && !Dap.isRequest(message, "attach")) return
            val added = DebugPairing.addArguments(message, prepared.pairingKey)
            if (!added && Dap.arguments(message)?.has(DebugPairing.KEY_ARGUMENT) != true && Dap.arguments(message)?.has("token") != true) {
                // Q160 A: without a key the phone asks; say where after 1.5 s without an answer.
                val seq = Dap.seq(message) ?: return
                val runtime = AutoJs6DeviceService.getInstance().runtime
                lateinit var hint: PairingHint
                hint = PairingHint(runtime.schedule(PAIRING_HINT_DELAY_MILLIS) { showHint(seq, hint) })
                pairingHints[seq] = hint
            }
        }

        override fun consume(message: JsonObject): Boolean {
            if (!Dap.isEvent(message, DebugPairing.KEY_EVENT)) return false
            // Never forwarded to LSP4IJ or its trace (Q122 B).
            val action = DebugPairing.readKeyEvent(Dap.body(message))
            val identity = prepared.identity
            if (action != null && identity != null) storeKey(identity, action)
            return true
        }

        override fun observe(message: JsonObject) {
            if (Dap.isResponse(message)) Dap.requestSeq(message)?.let { answered(it) }
        }

        override fun toClient(message: JsonObject) {
            prepared.rewriter.toClient(message)
        }

        override fun onEnd() {
            for (seq in pairingHints.keys.toList()) answered(seq)
        }
    }

    private fun showHint(seq: Long, hint: PairingHint) {
        if (pairingHints[seq] !== hint) return
        val notification = DebugMessages.pairingHint(AutoJs6Bundle.message("debug.pairing.waiting", deviceName))
        hint.notification = notification
        DebugMessages.notify(project, notification)
        // Answered while the balloon was being created.
        if (pairingHints[seq] !== hint) ApplicationManager.getApplication().invokeLater { notification.expire() }
    }

    private fun answered(seq: Long) {
        val hint = pairingHints.remove(seq) ?: return
        hint.timer?.cancel(false)
        hint.notification?.let { ApplicationManager.getApplication().invokeLater { it.expire() } }
    }

    /* Errors. */

    /**
     * Tells the user why the session did not start (VSCode `reportPreparationError`), with Retry where it helps.
     * Returns the text, or `null` when the user cancelled (nothing to say).
     */
    fun report(e: Throwable): String? {
        if (e is CancellationException || cancelled) return null
        val text = describe(e)
        val actions = (e as? DebugProblemException)?.problem?.actions.orEmpty()
        LOG.info("the session did not start: ${e.javaClass.simpleName}")
        DebugMessages.error(project, text, actions) {
            ApplicationManager.getApplication().invokeLater(
                { AutoJs6DebugService.getInstance(project).start(spec.settings, device.takeIf { it.isAttached }) },
                project.disposed,
            )
        }
        return text
    }

    private fun relayLog(text: String) {
        LOG.debug(text)
    }

    companion object {
        private val LOG = Logger.getInstance(AutoJs6DebugSession::class.java)

        private const val PAIRING_SUBSYSTEM = "AutoJs6 3-Probe pairing"
        const val PAIRING_HINT_DELAY_MILLIS: Long = 1_500L
        private const val LAN_PROBE_TIMEOUT_MILLIS = 1_500
        private const val REQUEST_TIMEOUT_SECONDS = 15L
        const val SYNC_TIMEOUT_MILLIS: Long = 30_000L
        const val SYNC_FULL_AFTER_MILLIS: Long = 10_000L
        private const val SYNC_POLL_MILLIS = 400L
        private const val UPLOAD_SETTLE_MILLIS = 300L
        private const val UPLOAD_WAIT_MILLIS = 5_000L
        private const val UPLOAD_POLL_MILLIS = 200L

        /** Test seam: the channel to 3-Probe Debugger instead of ADB / LAN / tunnel (platform tests). */
        @Volatile
        @JvmStatic
        var testChannel: ((DeviceConnection, DebugReady) -> DebugChannel)? = null

        /** Where the pairing key of [identity] is kept in PasswordSafe (Q122 B). */
        fun pairingAttributes(identity: String): CredentialAttributes = CredentialAttributes(generateServiceName(PAIRING_SUBSYSTEM, identity))

        /** The user-facing text of a preparation error. */
        fun describe(e: Throwable): String = when (e) {
            is DebugProblemException -> DebugMessages.problem(e.problem, e.deviceName)
            is java.util.concurrent.ExecutionException -> e.cause?.let { describe(it) } ?: (e.message ?: e.javaClass.simpleName)
            else -> e.message ?: e.javaClass.simpleName
        }
    }
}
