package io.github.supermonster003.autojs6.jetbrains.companion

import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.wm.StatusBar
import io.github.supermonster003.autojs6.devprotocol.adb.AdbDevice
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle.message
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6AdbService
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionNotifications
import org.jetbrains.annotations.TestOnly
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The companion pack commands of a project (P9.2 - P9.6): "Inspect", "Deploy to Devices" and "Make" run the command line
 * `autojs6-companion` (T45) with `--json`, print what it writes to the tab "Companion Pack" of `AutoJs6 Log` and sum up
 * its report there and in a notification.
 *
 * One companion pack task runs at a time in the IDE (T47): a second one is refused with a notification. The task holds
 * its slot until the command line ends.
 *
 * With the command line 1.2.0, deploy and build run with `--events` (P10.2): the progress shows the devices that have
 * ended and the stage of the latest one, or the stages of build. Cancelling them is the safe cancel (P10.5, T216): the
 * line `cancel` goes to the standard input of the command line, the progress shows that it is stopping, and the task
 * waits for its last line; the steps under way finish (an install, a task AutoJs6 has started), the others are left out
 * and reported as cancelled, so deploying again completes them. Before 1.2.0, for inspect, and when the project closes,
 * cancelling only stops waiting (P9.6): the command line runs to its end and its result is still printed when it ends.
 * The IDE never ends the command line at once (T217: a second cancel of the platform does nothing).
 *
 * The password of sealed settings (T46) is asked only for a real deploy, passed only in the environment variable of the
 * child process and zeroed right after the start; it is never printed, logged, kept or put into the arguments.
 */
@Service(Service.Level.PROJECT)
class CompanionService(private val project: Project) {

    enum class Status { DONE, FAILED, BUSY, CANCELLED, UNAVAILABLE, NO_ADB, NO_DEVICE }

    /**
     * What a command did. [detached]: the person stopped waiting (P9.6); the command line still ran to its end and its
     * report is here and in the output. [cancelRequested]: the safe cancel was sent (P10.5); the command line stopped
     * after the steps under way, and [status] is [Status.CANCELLED] when it left items out because of it.
     */
    data class Result(
        val status: Status,
        val exitCode: Int? = null,
        val inspect: InspectReport? = null,
        val deploy: DeployReport? = null,
        val build: BuildReport? = null,
        val detached: Boolean = false,
        val cancelRequested: Boolean = false,
    )

    /** The questions of the flows, asked on the EDT; `null` cancels. Tests replace them. */
    interface Ui {
        fun choosePack(): Path?

        fun chooseDevices(devices: List<AdbDevice>): List<String>?

        fun chooseDeploy(file: Path, facts: CompanionPackFacts?, report: InspectReport, serials: List<String>): DeployChoices?

        /** The password of the sealed settings in [file]; the caller zeroes the array. */
        fun askPassword(file: Path, facts: CompanionPackFacts?): CharArray?

        /**
         * [catalog]: the plugins of the official index to check (P10.1), or why they could not be read, or
         * [MakeCatalog.OLD_CLI] before the command line 1.2.0; without a list the names are typed by hand.
         */
        fun chooseMake(catalog: MakeCatalog): BuildChoices?

        /** The file to write; the platform's save dialog has asked before replacing an existing one. */
        fun chooseOutput(choices: BuildChoices): Path?
    }

    @Volatile
    var ui: Ui = CompanionDialogs(project)

    /** `false`: the flows run on the calling thread (tests). */
    @Volatile
    var background: Boolean = true

    /** The progress of a flow that runs on the calling thread (tests of cancelling, P9.6). */
    @Volatile
    @set:TestOnly
    var testIndicator: ProgressIndicator? = null

    @Volatile
    var resolver: () -> CompanionCli.Resolved = { CompanionCli.getInstance().resolve() }

    @Volatile
    var adbPath: () -> String? = { CompanionCli.getInstance().adbPath() }

    @Volatile
    var listDevices: () -> List<AdbDevice> = { AutoJs6AdbService.getInstance().adb.listDevices() }

    private val output: CompanionOutput get() = CompanionOutput.getInstance(project)

    /** Inspects [file] with the official index (P9.3). */
    fun inspect(file: Path): CompletableFuture<Result> =
        launch(message("companion.task.inspect", file.fileName.toString())) { inspectFlow(it, file) }

    /** Deploys [file] (P9.4), or a pack chosen first. */
    fun deploy(file: Path?): CompletableFuture<Result> {
        val pack = file ?: onEdt { ui.choosePack() } ?: return CompletableFuture.completedFuture(Result(Status.CANCELLED))
        return launch(message("companion.task.deploy", pack.fileName.toString())) { deployFlow(it, pack) }
    }

    /** Makes a pack (P9.5). */
    fun make(): CompletableFuture<Result> = launch(message("companion.task.make")) { makeFlow(it) }

    /** The pack of the Tools menu: chosen in a file chooser (EDT). */
    fun choosePack(): Path? = ui.choosePack()

    /* Flows. */

    private fun inspectFlow(s: Session, file: Path): Result? {
        val cli = resolve() ?: return Result(Status.UNAVAILABLE)
        output.show()
        val facts = CompanionPackFacts.read(file)
        val future = start(s, cli, CompanionOptions.inspectArgs(file.toString(), index = true), null)
        return waitOrDetach(s, future) { run ->
            val report = showInspect(file, facts, run, notify = true)
            Result(if (report != null) Status.DONE else Status.FAILED, run?.exitCode, inspect = report, detached = s.detached)
        }
    }

    private fun deployFlow(s: Session, file: Path): Result? {
        val cli = resolve() ?: return Result(Status.UNAVAILABLE)
        val adb = adbPath()
        if (adb == null) {
            notify(NotificationType.ERROR, message("companion.notify.adb.missing"), settings = true)
            return Result(Status.NO_ADB)
        }
        output.show()
        val facts = CompanionPackFacts.read(file)
        // P9.4: the pack is checked first; a pack that does not pass stops at its summary.
        val inspected = start(s, cli, CompanionOptions.inspectArgs(file.toString(), index = false), null)
        return waitOrDetach(s, inspected) { run ->
            val report = showInspect(file, facts, run, notify = false)
            when {
                report == null -> Result(Status.FAILED, run?.exitCode)
                s.detached -> Result(Status.CANCELLED, run?.exitCode, inspect = report, detached = true)
                report.problems.isNotEmpty() || !report.structurePassed -> {
                    notify(NotificationType.ERROR, message("companion.notify.deploy.check.failed", file.fileName.toString(), report.problems.size), showOutput = true)
                    Result(Status.FAILED, run?.exitCode, inspect = report)
                }
                else -> deployChosen(s, cli, adb, file, facts, report)
            }
        }
    }

    private fun deployChosen(s: Session, cli: CompanionCli.Resolved, adb: String, file: Path, facts: CompanionPackFacts?, report: InspectReport): Result? {
        val online = try {
            listDevices().filter { it.isOnline }
        } catch (e: Exception) {
            LOG.info("adb devices failed", e)
            emptyList()
        }
        if (online.isEmpty()) {
            notify(NotificationType.WARNING, message("companion.notify.no.device"))
            return Result(Status.NO_DEVICE, inspect = report)
        }
        val serials = onEdt { ui.chooseDevices(online) }?.takeIf { it.isNotEmpty() } ?: return Result(Status.CANCELLED, inspect = report)
        val choices = onEdt { ui.chooseDeploy(file, facts, report, serials) } ?: return Result(Status.CANCELLED, inspect = report)
        var password: CharArray? = null
        if (CompanionOptions.needsPassword(choices, facts)) {
            password = onEdt { ui.askPassword(file, facts) } ?: return Result(Status.CANCELLED, inspect = report)
        }
        // P10.2 / P10.5: with the command line 1.2.0 the progress follows the devices and cancelling is the safe cancel.
        val tracking = CompanionCapabilities.progressFormat(cli.version)?.let { Tracking(it, deploy = true, cancellingText = message("companion.progress.cancelling.deploy")) }
        val running = start(s, cli, CompanionOptions.deployArgs(choices, adb, tracking?.format?.arguments ?: CompanionOptions.JSON_OUTPUT), password, tracking)
        return waitOrDetach(s, running) { run ->
            val deployed = showDeploy(run, s.cancelRequested)
            val status = when {
                deployed == null -> Status.FAILED
                run?.exit == CompanionExit.CANCELLED -> Status.CANCELLED
                else -> Status.DONE
            }
            Result(status, run?.exitCode, inspect = report, deploy = deployed, detached = s.detached, cancelRequested = s.cancelRequested)
        }
    }

    private fun makeFlow(s: Session): Result? {
        val cli = resolve() ?: return Result(Status.UNAVAILABLE)
        // P10.1: the plugins of the official index are checked in a list (command line 1.2.0); before, or when the list cannot be read, they are typed (T167).
        val catalog = CompanionCapabilities.pluginCatalog(cli.version)?.let {
            try {
                MakeCatalog(it.list(cli))
            } catch (e: Exception) {
                LOG.info("plugin list failed", e)
                MakeCatalog(null, e.message?.takeIf { text -> text.isNotBlank() } ?: e.javaClass.simpleName)
            }
        } ?: MakeCatalog.OLD_CLI
        catalog.failure?.let { output.print(message("companion.make.plugins.failed", it), CompanionOutput.Kind.SYSTEM) }
        val choices = onEdt { ui.chooseMake(catalog) } ?: return Result(Status.CANCELLED)
        val target = onEdt { ui.chooseOutput(choices) } ?: return Result(Status.CANCELLED)
        // The save dialog has asked before replacing the file (T169), so the command line may overwrite it.
        val force = Files.exists(target)
        output.show()
        val tracking = CompanionCapabilities.progressFormat(cli.version)?.let { Tracking(it, deploy = false, cancellingText = message("companion.progress.cancelling.make", target.fileName.toString())) }
        val built = start(s, cli, CompanionOptions.buildArgs(choices, target.toString(), force, tracking?.format?.arguments ?: CompanionOptions.JSON_OUTPUT), null, tracking)
        return waitOrDetach(s, built) { run ->
            if (run?.exit == CompanionExit.CANCELLED && s.cancelRequested) {
                // P10.5: cancelled before the pack was written (the error line of exit status 32).
                output.print(message("companion.make.cancelled", target.fileName.toString()), CompanionOutput.Kind.SYSTEM)
                notify(NotificationType.INFORMATION, message("companion.make.cancelled", target.fileName.toString()), showOutput = true)
                return@waitOrDetach Result(Status.CANCELLED, run.exitCode, detached = s.detached, cancelRequested = true)
            }
            val report = showBuild(run, target, cancelLate = s.cancelRequested)
            when {
                report == null -> Result(Status.FAILED, run?.exitCode, detached = s.detached, cancelRequested = s.cancelRequested)
                s.cancelRequested -> {
                    // The pack was being written when the cancel came, so it was written; the person cancelled, so it is not inspected.
                    output.print(message("companion.make.cancel.late"), CompanionOutput.Kind.SYSTEM)
                    Result(Status.DONE, run?.exitCode, build = report, detached = s.detached, cancelRequested = true)
                }
                else -> {
                    // P9.5: the new pack is inspected with the official index right away.
                    val facts = CompanionPackFacts.read(target)
                    val inspected = start(s, cli, CompanionOptions.inspectArgs(target.toString(), index = true), null)
                    waitOrDetach(s, inspected) { second ->
                        val inspect = showInspect(target, facts, second, notify = false)
                        Result(Status.DONE, run?.exitCode, inspect = inspect, build = report, detached = s.detached)
                    }
                }
            }
        }
    }

    /* Reports. */

    private fun showInspect(file: Path, facts: CompanionPackFacts?, run: CompanionRun?, notify: Boolean): InspectReport? {
        // inspect writes its report also when the pack does not pass (1) and when the index is not reachable (20, T165).
        val report = run?.takeIf { it.exitCode == 0 || it.exitCode == 1 || it.exitCode == 20 }?.let { parse { CompanionReports.inspect(it.stdout) } }
        if (report == null) {
            failed(message("companion.command.inspect"), run)
            return null
        }
        CompanionMessages.inspectLines(report, facts).forEach { output.print(it) }
        if (notify) {
            val (type, text) = CompanionMessages.inspectNotice(report, file.fileName.toString())
            notify(type, text, showOutput = true)
        }
        return report
    }

    private fun showDeploy(run: CompanionRun?, cancelRequested: Boolean): DeployReport? {
        // deploy writes its report when it ran: done (0), a device failed (30), not finished (31), cancelled with items left out (32, P10.5).
        val report = run?.takeIf { it.exitCode in DEPLOY_REPORTED }?.let { parse { CompanionReports.deploy(it.stdout) } }
        if (report == null) {
            failed(message("companion.command.deploy"), run)
            return null
        }
        CompanionMessages.deployLines(report).forEach { output.print(it) }
        CompanionMessages.cancelledLines(report).forEach { output.print(it) }
        if (cancelRequested && report.summary.cancelled == 0 && !report.dryRun) output.print(message("companion.deploy.cancel.late"), CompanionOutput.Kind.SYSTEM)
        val (type, text) = CompanionMessages.deployNotice(report)
        notify(type, text, showOutput = true)
        return report
    }

    /** [cancelLate]: the cancel came while the pack was being written (P10.5), so it was written and is not inspected. */
    private fun showBuild(run: CompanionRun?, target: Path, cancelLate: Boolean = false): BuildReport? {
        val report = run?.takeIf { it.exitCode == 0 }?.let { parse { CompanionReports.build(it.stdout) } }
        if (report == null) {
            failed(message("companion.command.make"), run)
            return null
        }
        CompanionMessages.buildLines(report).forEach { output.print(it) }
        val done = if (cancelLate) "companion.notify.make.written" else "companion.notify.make.done"
        notify(NotificationType.INFORMATION, message(done, target.fileName.toString()), showOutput = true)
        return report
    }

    private fun <T> parse(block: () -> T): T? = try {
        block()
    } catch (e: Exception) {
        LOG.info("companion report not read: ${e.message}")
        null
    }

    private fun failed(command: String, run: CompanionRun?) {
        val reason = if (run == null) message("companion.exit.not.started") else CompanionMessages.exit(run.exitCode)
        output.print(reason, CompanionOutput.Kind.ERROR)
        notify(NotificationType.ERROR, message("companion.notify.failed", command, reason), showOutput = true)
    }

    /* Running. */

    private fun resolve(): CompanionCli.Resolved? = try {
        resolver()
    } catch (e: CompanionUnavailable) {
        notify(NotificationType.ERROR, CompanionMessages.problem(e) + "\n" + message("companion.cli.install.hint"), settings = true)
        null
    }

    /**
     * Prints the command, starts it and zeroes [password] (also when the start fails). With [tracking] (`--events`,
     * command line 1.2.0) the standard input stays open for the safe cancel, the events of stdout drive the progress,
     * and the run handed on has the report of the last line as its stdout (stderr is printed as it is either way).
     */
    private fun start(s: Session, cli: CompanionCli.Resolved, args: List<String>, password: CharArray?, tracking: Tracking? = null): Running {
        output.print("> " + (listOf(CompanionLocator.EXECUTABLE) + args).joinToString(" ") { quote(it) }, CompanionOutput.Kind.SYSTEM)
        s.indicator?.let {
            it.isIndeterminate = true
            it.text2 = message("companion.task.waiting")
        }
        return try {
            val onStdout = tracking?.let { t -> { line: String -> onEvent(s, t, line) } }
            val process = CompanionRunner.start(cli.launcher, args, password, keepInput = tracking != null, onStdout = onStdout) { output.print(it, CompanionOutput.Kind.STDERR) }
            Running(if (tracking == null) process.result else process.result.thenApply { tracking.progress.toRun(it) }, process, tracking)
        } catch (e: CompanionUnavailable) {
            output.print(CompanionMessages.problem(e), CompanionOutput.Kind.ERROR)
            Running(CompletableFuture<CompanionRun>().apply { completeExceptionally(e) })
        } finally {
            password?.fill('\u0000')
        }
    }

    /** The events of one line of stdout: the progress takes them, and the indicator shows what changed (P10.2). */
    private fun onEvent(s: Session, tracking: Tracking, line: String) {
        val event = tracking.format.parse(line) ?: return
        if (tracking.progress.accept(event)) showProgress(s, tracking)
    }

    /**
     * Deploy: the fraction of the devices that have ended, "N of M devices ended" and `<serial>: <stage>` of the latest
     * event; build: its stage under an indeterminate bar (P10.2). After the safe cancel the text says that it is stopping.
     */
    private fun showProgress(s: Session, tracking: Tracking) {
        val indicator = s.indicator ?: return
        val view = tracking.progress.view()
        val fraction = view.fraction
        if (tracking.deploy && fraction != null) {
            // Set the mode first (T206). The IDE's Processes popup also paints an exact zero as indeterminate.
            // A positive value below the smallest possible device share keeps the bar at its starting edge.
            indicator.isIndeterminate = false
            indicator.fraction = fraction.coerceAtLeast(Math.ulp(1.0))
        }
        when {
            s.cancelRequested -> indicator.text = tracking.cancellingText
            tracking.deploy && view.total > 0 -> indicator.text = message("companion.progress.devices", view.ended, view.total)
        }
        view.stage?.let { stage ->
            val text = CompanionMessages.stage(stage)
            indicator.text2 = if (view.serial.isNullOrEmpty()) text else "${view.serial}: $text"
        }
    }

    /**
     * Waits for [running] and returns what [rest] makes of its run (`null` when it did not start or failed). When the
     * person cancels the progress first, [keepWaitingAfterCancel] decides: the safe cancel keeps waiting for the last line
     * (P10.5); otherwise the session detaches (P9.6): [rest] runs when the command line ends, its result finishes the
     * session, and this returns `null`.
     */
    private fun waitOrDetach(s: Session, running: Running, rest: (CompanionRun?) -> Result?): Result? {
        val future = running.future
        while (true) {
            try {
                return rest(future.get(WAIT_STEP_MILLIS, TimeUnit.MILLISECONDS))
            } catch (e: TimeoutException) {
                if (s.detached) break
                if (s.indicatorCancelled && !keepWaitingAfterCancel(s, running)) break
            } catch (e: ExecutionException) {
                LOG.info("companion command failed", e.cause)
                return rest(null)
            } catch (e: InterruptedException) {
                break
            }
        }
        s.detach()
        future.whenComplete { run, error ->
            if (error != null) LOG.info("companion command failed", error)
            s.finish(rest(run))
        }
        return null
    }

    /**
     * The person has cancelled the progress (P10.5, T216). A deploy or build with `--events` gets the line `cancel` once
     * and the task keeps waiting for its last line (the steps under way finish, the others are reported as cancelled);
     * the slot is held until then. `false` stops waiting instead (P9.6): the command line is older than 1.2.0 or runs
     * inspect (nothing to tell it), or the project is closing (also after the cancel was sent: the command line still
     * stops safely, its result is no longer shown in the project).
     */
    private fun keepWaitingAfterCancel(s: Session, running: Running): Boolean {
        if (project.isDisposed || !project.isOpen) return false
        if (s.cancelRequested) return true
        val tracking = running.tracking ?: return false
        val process = running.process ?: return false
        if (!process.requestCancel()) {
            // Already ended (the write failed after the last line): its result is about to come.
            return !process.process.isAlive
        }
        s.cancelRequested = true
        output.print(message(if (tracking.deploy) "companion.cancel.requested.deploy" else "companion.cancel.requested.make"), CompanionOutput.Kind.SYSTEM)
        // A click on the IDE's Cancel button can freeze the task details at the platform's own "Stopping" title.
        StatusBar.Info.set(tracking.cancellingText, project, CANCEL_STATUS_REQUESTOR)
        showProgress(s, tracking)
        return true
    }

    private fun launch(title: String, flow: (Session) -> Result?): CompletableFuture<Result> {
        val cli = CompanionCli.getInstance()
        if (!cli.tryBegin()) {
            notify(NotificationType.WARNING, message("companion.notify.busy"), showOutput = true)
            return CompletableFuture.completedFuture(Result(Status.BUSY))
        }
        val session = Session(cli)
        val body = { indicator: ProgressIndicator? ->
            session.indicator = indicator
            try {
                session.finish(flow(session))
            } catch (e: Throwable) {
                // Cancelled (Cancel in the progress, the project closing): end the session and let the platform see it (E4 8.0, T197).
                if (e is java.util.concurrent.CancellationException || e is com.intellij.openapi.diagnostic.ControlFlowException) {
                    session.finish(Result(Status.CANCELLED))
                    throw e
                }
                session.finish(Result(Status.FAILED))
                if (e is Error) throw e
                LOG.warn("companion pack task failed", e)
            }
        }
        if (!background) {
            body(testIndicator)
        } else {
            ProgressManager.getInstance().run(object : Task.Backgroundable(project, title, true) {
                override fun run(indicator: ProgressIndicator) = body(indicator)
            })
        }
        return session.done
    }

    /** How a deploy or build with `--events` shows its progress (P10.2) and stops on cancel (P10.5). */
    private class Tracking(val format: CompanionProgressFormat, val deploy: Boolean, val cancellingText: String) {
        val progress = CompanionProgress()
    }

    /** A started command: its run, its process (for the safe cancel) and its [tracking] (with `--events`). */
    private class Running(val future: CompletableFuture<CompanionRun>, val process: CompanionProcess? = null, val tracking: Tracking? = null)

    /**
     * One companion pack task: its progress, whether the person stopped waiting or sent the safe cancel, and its end
     * (releases the slot).
     */
    private inner class Session(private val cli: CompanionCli) {
        val done = CompletableFuture<Result>()

        @Volatile
        var indicator: ProgressIndicator? = null

        private val detachedFlag = AtomicBoolean(false)

        val detached: Boolean get() = detachedFlag.get()

        /** The person cancelled the progress (the platform's Cancel, or the project closing). */
        val indicatorCancelled: Boolean get() = indicator?.isCanceled == true

        /** The line `cancel` was written (P10.5); the task waits for the last line of the command line. */
        @Volatile
        var cancelRequested: Boolean = false

        fun detach() {
            if (detachedFlag.compareAndSet(false, true)) {
                output.print(message("companion.cancel.note"), CompanionOutput.Kind.SYSTEM)
            }
        }

        /** Ends the task with [result]; `null` leaves it running (a detached command line ends it later). */
        fun finish(result: Result?) {
            result ?: return
            if (done.isDone) return
            if (cancelRequested && !project.isDisposed) StatusBar.Info.set(null, project, CANCEL_STATUS_REQUESTOR)
            cli.end()
            done.complete(result)
        }
    }

    /* Helpers. */

    private fun <T> onEdt(block: () -> T): T? {
        val application = ApplicationManager.getApplication()
        if (application.isDispatchThread) return block()
        var value: T? = null
        application.invokeAndWait({ if (!project.isDisposed) value = block() }, ModalityState.defaultModalityState())
        return value
    }

    private fun notify(type: NotificationType, text: String, settings: Boolean = false, showOutput: Boolean = false) {
        val content = StringUtil.escapeXmlEntities(text).replace("\n", "<br>")
        val notification = NotificationGroupManager.getInstance().getNotificationGroup(ConnectionNotifications.GROUP).createNotification(content, type)
        if (showOutput) {
            notification.addAction(NotificationAction.createSimple(message("companion.action.show.output")) { output.show(focus = true) })
        }
        if (settings) notification.addAction(ConnectionNotifications.openSettingsAction())
        ApplicationManager.getApplication().invokeLater({ notification.notify(project) }, project.disposed)
    }

    companion object {
        private val LOG = logger<CompanionService>()
        private const val WAIT_STEP_MILLIS = 100L
        private const val CANCEL_STATUS_REQUESTOR = "AutoJs6.Companion"

        /** The exit statuses with which deploy writes its report. */
        private val DEPLOY_REPORTED = setOf(CompanionExit.OK, CompanionExit.DEPLOY_FAILED, CompanionExit.DEPLOY_INCOMPLETE, CompanionExit.CANCELLED).map { it.code }.toSet()

        fun getInstance(project: Project): CompanionService = project.getService(CompanionService::class.java)

        /** An argument as a shell would need it (display only; the process gets the arguments as they are). */
        fun quote(arg: String): String = if (arg.isNotEmpty() && arg.none { it.isWhitespace() || it == '"' }) arg else "\"" + arg.replace("\"", "\\\"") + "\""
    }
}
