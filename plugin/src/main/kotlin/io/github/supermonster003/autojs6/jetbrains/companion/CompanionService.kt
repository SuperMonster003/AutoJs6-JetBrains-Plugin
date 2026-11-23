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
 * its slot until the command line ends. Cancelling the progress only stops waiting (P9.6): the command line runs to its
 * end (a deploy on a device cannot be stopped halfway safely), and its result is still printed when it ends.
 *
 * The password of sealed settings (T46) is asked only for a real deploy, passed only in the environment variable of the
 * child process and zeroed right after the start; it is never printed, logged, kept or put into the arguments.
 */
@Service(Service.Level.PROJECT)
class CompanionService(private val project: Project) {

    enum class Status { DONE, FAILED, BUSY, CANCELLED, UNAVAILABLE, NO_ADB, NO_DEVICE }

    /**
     * What a command did. [detached]: the person stopped waiting (P9.6); the command line still ran to its end and its
     * report is here and in the output.
     */
    data class Result(
        val status: Status,
        val exitCode: Int? = null,
        val inspect: InspectReport? = null,
        val deploy: DeployReport? = null,
        val build: BuildReport? = null,
        val detached: Boolean = false,
    )

    /** The questions of the flows, asked on the EDT; `null` cancels. Tests replace them. */
    interface Ui {
        fun choosePack(): Path?

        fun chooseDevices(devices: List<AdbDevice>): List<String>?

        fun chooseDeploy(file: Path, facts: CompanionPackFacts?, report: InspectReport, serials: List<String>): DeployChoices?

        /** The password of the sealed settings in [file]; the caller zeroes the array. */
        fun askPassword(file: Path, facts: CompanionPackFacts?): CharArray?

        /** [catalog]: the plugins of the official index, `null` before the command line 1.2.0 (names typed by hand). */
        fun chooseMake(catalog: List<CatalogPlugin>?): BuildChoices?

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
        val future = start(s, cli, CompanionOptions.deployArgs(choices, adb), password)
        return waitOrDetach(s, future) { run ->
            val deployed = showDeploy(run)
            Result(if (deployed != null) Status.DONE else Status.FAILED, run?.exitCode, inspect = report, deploy = deployed, detached = s.detached)
        }
    }

    private fun makeFlow(s: Session): Result? {
        val cli = resolve() ?: return Result(Status.UNAVAILABLE)
        // P9.5: names are typed (T167); the plugin list of the official index is planned for a later version with the command line 1.2.0 (P10.1).
        val catalog = CompanionCapabilities.pluginCatalog(cli.version)?.let {
            try {
                it.list(cli)
            } catch (e: Exception) {
                LOG.info("plugin list failed", e)
                null
            }
        }
        val choices = onEdt { ui.chooseMake(catalog) } ?: return Result(Status.CANCELLED)
        val target = onEdt { ui.chooseOutput(choices) } ?: return Result(Status.CANCELLED)
        // The save dialog has asked before replacing the file (T169), so the command line may overwrite it.
        val force = Files.exists(target)
        output.show()
        val built = start(s, cli, CompanionOptions.buildArgs(choices, target.toString(), force), null)
        return waitOrDetach(s, built) { run ->
            val report = showBuild(run, target)
            if (report == null) {
                Result(Status.FAILED, run?.exitCode, detached = s.detached)
            } else {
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

    private fun showDeploy(run: CompanionRun?): DeployReport? {
        // deploy writes its report when it ran: done (0), a device failed (30), not finished (31).
        val report = run?.takeIf { it.exitCode == 0 || it.exitCode == 30 || it.exitCode == 31 }?.let { parse { CompanionReports.deploy(it.stdout) } }
        if (report == null) {
            failed(message("companion.command.deploy"), run)
            return null
        }
        CompanionMessages.deployLines(report).forEach { output.print(it) }
        val (type, text) = CompanionMessages.deployNotice(report)
        notify(type, text, showOutput = true)
        return report
    }

    private fun showBuild(run: CompanionRun?, target: Path): BuildReport? {
        val report = run?.takeIf { it.exitCode == 0 }?.let { parse { CompanionReports.build(it.stdout) } }
        if (report == null) {
            failed(message("companion.command.make"), run)
            return null
        }
        CompanionMessages.buildLines(report).forEach { output.print(it) }
        notify(NotificationType.INFORMATION, message("companion.notify.make.done", target.fileName.toString()), showOutput = true)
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

    /** Prints the command, starts it and zeroes [password] (also when the start fails). */
    private fun start(s: Session, cli: CompanionCli.Resolved, args: List<String>, password: CharArray?): CompletableFuture<CompanionRun> {
        output.print("> " + (listOf(CompanionLocator.EXECUTABLE) + args).joinToString(" ") { quote(it) }, CompanionOutput.Kind.SYSTEM)
        s.indicator?.let {
            it.isIndeterminate = true
            it.text2 = message("companion.task.waiting")
        }
        return try {
            CompanionRunner.start(cli.launcher, args, password) { output.print(it, CompanionOutput.Kind.STDERR) }.result
        } catch (e: CompanionUnavailable) {
            output.print(CompanionMessages.problem(e), CompanionOutput.Kind.ERROR)
            CompletableFuture<CompanionRun>().apply { completeExceptionally(e) }
        } finally {
            password?.fill('\u0000')
        }
    }

    /**
     * Waits for [future] and returns what [rest] makes of its run (`null` when it did not start or failed). When the
     * person cancels the progress first (P9.6), the session detaches: [rest] runs when the command line ends, its result
     * finishes the session, and this returns `null`.
     */
    private fun waitOrDetach(s: Session, future: CompletableFuture<CompanionRun>, rest: (CompanionRun?) -> Result?): Result? {
        while (true) {
            try {
                return rest(future.get(WAIT_STEP_MILLIS, TimeUnit.MILLISECONDS))
            } catch (e: TimeoutException) {
                if (s.cancelled) break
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

    /** One companion pack task: its progress, whether the person stopped waiting, and its end (releases the slot). */
    private inner class Session(private val cli: CompanionCli) {
        val done = CompletableFuture<Result>()

        @Volatile
        var indicator: ProgressIndicator? = null

        private val detachedFlag = AtomicBoolean(false)

        val detached: Boolean get() = detachedFlag.get()

        val cancelled: Boolean get() = detached || indicator?.isCanceled == true

        fun detach() {
            if (detachedFlag.compareAndSet(false, true)) {
                output.print(message("companion.cancel.note"), CompanionOutput.Kind.SYSTEM)
            }
        }

        /** Ends the task with [result]; `null` leaves it running (a detached command line ends it later). */
        fun finish(result: Result?) {
            result ?: return
            if (done.isDone) return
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

        fun getInstance(project: Project): CompanionService = project.getService(CompanionService::class.java)

        /** An argument as a shell would need it (display only; the process gets the arguments as they are). */
        fun quote(arg: String): String = if (arg.isNotEmpty() && arg.none { it.isWhitespace() || it == '"' }) arg else "\"" + arg.replace("\"", "\\\"") + "\""
    }
}
