package io.github.supermonster003.autojs6.jetbrains.run

import com.intellij.execution.process.ProcessHandler
import com.intellij.openapi.Disposable
import com.intellij.openapi.util.Disposer
import com.intellij.util.concurrency.AppExecutorUtil
import io.github.supermonster003.autojs6.devprotocol.command.ProjectCommand
import io.github.supermonster003.autojs6.devprotocol.command.ScriptCommand
import io.github.supermonster003.autojs6.devprotocol.command.stop
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceManagerListener
import io.github.supermonster003.autojs6.devprotocol.connection.DisconnectReason
import io.github.supermonster003.autojs6.devprotocol.message.ScriptEndReason
import io.github.supermonster003.autojs6.devprotocol.message.ScriptEvent
import java.io.OutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * The run session of a run configuration (P3.3, Q31 = A): it stands for the scripts this run started on its target
 * devices. A device ends with the `script` event `ended` of the run (or when it disconnects); hosts without
 * `script.lifecycle` end once the command is sent. The session ends when every device has ended.
 *
 * Stop (and Ctrl+F2) sends v1 `stop` with the run's id; a device that does not confirm within [STOP_TIMEOUT_MS] counts
 * as stopped. The platform's restart destroys the session first (sending `stop`), then runs again.
 */
class AutoJs6RunProcessHandler(
    private val request: RunRequest,
    targets: List<DeviceConnection>,
    private val service: AutoJs6RunService,
) : ProcessHandler() {

    enum class Status(val terminal: Boolean) {
        SENDING(false), STARTING(false), RUNNING(false), STOPPING(false),
        SENT(true), FINISHED(true), FAILED(true), STOPPED(true), NOT_SENT(true), DISCONNECTED(true),
    }

    /** One target device of the run; fields change under the handler's lock. */
    class Target(val connection: DeviceConnection) {
        @Volatile
        var status: Status = Status.SENDING
            internal set

        @Volatile
        var executionId: Long? = null
            internal set

        /** The error of a failure, or why the command was not sent. */
        @Volatile
        var detail: String? = null
            internal set

        @Volatile
        var durationMs: Long? = null
            internal set

        /** `false` when the script did not start (an `ended` without `executionId`). */
        @Volatile
        var started: Boolean = false
            internal set
    }

    val targets: List<Target> = targets.map { Target(it) }

    val name: String get() = request.name

    private val lock = Any()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val subscription: Disposable = Disposer.newDisposable("AutoJs6 run ${request.name}")

    @Volatile
    private var finished = false

    /** Called after every status change (any thread). */
    fun addStatusListener(listener: () -> Unit) {
        listeners += listener
    }

    override fun startNotify() {
        if (!Disposer.tryRegister(service, subscription)) return
        service.devices.addListener(Events(), subscription)
        super.startNotify()
        AppExecutorUtil.getAppExecutorService().execute { sendAll() }
    }

    private fun sendAll() {
        val project = (request as? RunRequest.Project)
        val payload = (request as? RunRequest.Script)?.let { ScriptSources.payload(service.project, it.file) }
        for (target in targets) {
            if (isProcessTerminating || isProcessTerminated) break
            update(target) { if (target.connection.supportsScriptLifecycle) target.status = Status.STARTING }
            val sent = try {
                if (project != null) service.sendProject(ProjectCommand.RUN_PROJECT, project.file, target.connection)
                else service.send(ScriptCommand.RUN, payload!!, target.connection)
            } catch (e: Exception) {
                target.detail = e.message ?: e.javaClass.simpleName
                if (project != null) service.projectFailed(project.file, e)
                false
            }
            update(target) {
                when {
                    !sent -> if (!target.status.terminal) target.status = Status.NOT_SENT
                    !target.connection.supportsScriptLifecycle -> if (target.status == Status.SENDING) target.status = Status.SENT
                }
            }
        }
        if (request is RunRequest.Script) service.rememberSource(request.file)
        targets.firstOrNull { it.status != Status.NOT_SENT }?.let { service.showLog(it.connection) }
        // Targets skipped by an early stop.
        targets.forEach { target -> update(target) { if (target.status == Status.SENDING) target.status = Status.NOT_SENT } }
    }

    private inner class Events : DeviceManagerListener {
        override fun onScriptEvent(connection: DeviceConnection, event: ScriptEvent) {
            val target = targets.firstOrNull { it.connection === connection } ?: return
            if (event.id != request.id) return
            if (event.isStarted) {
                var stopAgain = false
                update(target) {
                    when (target.status) {
                        Status.SENDING, Status.STARTING -> {
                            target.status = Status.RUNNING
                            target.executionId = event.executionId
                            target.started = true
                        }
                        Status.STOPPING -> {
                            if (target.executionId == null) target.executionId = event.executionId
                            target.started = true
                            stopAgain = true
                        }
                        else -> Unit
                    }
                }
                if (stopAgain) AppExecutorUtil.getAppExecutorService().execute { connection.stop(request.id) }
            } else if (event.isEnded) {
                update(target) {
                    if (target.status.terminal) return@update
                    val own = target.executionId
                    if (own != null && event.executionId != null && own != event.executionId) return@update
                    target.durationMs = event.durationMs
                    target.detail = event.error
                    target.status = when {
                        event.executionId == null && !target.started -> Status.FAILED
                        event.reason == ScriptEndReason.ERROR -> Status.FAILED
                        event.reason == ScriptEndReason.STOPPED || target.status == Status.STOPPING -> Status.STOPPED
                        else -> Status.FINISHED
                    }
                }
            }
        }

        override fun onDetached(connection: DeviceConnection, reason: DisconnectReason) {
            val target = targets.firstOrNull { it.connection === connection } ?: return
            update(target) { if (!target.status.terminal) target.status = Status.DISCONNECTED }
        }
    }

    /** Changes [target] under the lock, then tells the listeners and ends the session when every device has ended. */
    private fun update(target: Target, change: () -> Unit) {
        val before = target.status
        synchronized(lock) { change() }
        if (target.status != before) listeners.forEach { it() }
        checkDone()
    }

    private fun checkDone() {
        val exitCode = synchronized(lock) {
            if (finished || !isStartNotified || targets.any { !it.status.terminal }) return
            finished = true
            if (targets.any { it.status == Status.FAILED || it.status == Status.NOT_SENT || it.status == Status.DISCONNECTED }) 1 else 0
        }
        Disposer.dispose(subscription)
        notifyProcessTerminated(exitCode)
    }

    override fun destroyProcessImpl() {
        val live = synchronized(lock) {
            targets.filter { !it.status.terminal }.onEach { it.status = Status.STOPPING }
        }
        listeners.forEach { it() }
        if (live.isEmpty()) {
            checkDone()
            return
        }
        AppExecutorUtil.getAppExecutorService().execute { live.forEach { it.connection.stop(request.id) } }
        AppExecutorUtil.getAppScheduledExecutorService().schedule({
            live.forEach { target -> update(target) { if (!target.status.terminal) target.status = Status.STOPPED } }
        }, STOP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
    }

    /** Detaching leaves the scripts running and ends the session. */
    override fun detachProcessImpl() {
        synchronized(lock) { finished = true }
        Disposer.dispose(subscription)
        notifyProcessDetached()
    }

    override fun detachIsDefault(): Boolean = false

    override fun getProcessInput(): OutputStream? = null

    companion object {
        const val STOP_TIMEOUT_MS: Long = 3_000
    }
}
