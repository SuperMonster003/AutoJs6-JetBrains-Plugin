package io.github.supermonster003.autojs6.jetbrains.extras.http

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectLocator
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.IdeFocusManager
import com.intellij.util.concurrency.AppExecutorUtil
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionNotifications
import io.github.supermonster003.autojs6.jetbrains.extras.ActionInvoker
import io.github.supermonster003.autojs6.jetbrains.extras.ExtrasActionIds
import io.github.supermonster003.autojs6.jetbrains.run.ScriptSources
import io.github.supermonster003.autojs6.jetbrains.settings.AutoJs6Settings
import java.net.BindException
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.util.concurrent.ExecutorService

/**
 * Local HTTP command bridge (P6.1, T17): `GET http://127.0.0.1:10347/exec?cmd=<command>&path=<path>`, compatible with the
 * VSCode extension. Listens with the JDK's `com.sun.net.httpserver`; settings: on / off, bind address, port (appendix D).
 *
 * Like the extension, `/exec` answers `200 command: <cmd> --> <path>` before the command runs, other paths answer 404.
 * Commands run their registered actions ([HttpCommand]) on the EDT; `path` is handled as a local path and does not have
 * to belong to an open project. A port in use (for example taken by the VSCode extension) is reported once per start.
 *
 * Seams for tests: [requestHandler] (instead of running actions), [failureReporter] (instead of a notification).
 */
@Service(Service.Level.APP)
class AutoJs6HttpBridge : Disposable {

    private val lock = Any()
    private var server: HttpServer? = null
    private var executor: ExecutorService? = null

    @Volatile
    private var started = false

    /** Address the bridge listens on, `null` when it is off or failed to start. */
    @Volatile
    var address: InetSocketAddress? = null
        private set

    @Volatile
    var requestHandler: (HttpRequest) -> Unit = { dispatch(it) }

    @Volatile
    var failureReporter: (String, Int, Throwable) -> Unit = { host, port, error -> reportFailure(host, port, error) }

    init {
        ApplicationManager.getApplication().messageBus.connect(this).subscribe(AutoJs6Settings.TOPIC, AutoJs6Settings.Listener { old, new ->
            val changed = old.httpEnabled != new.httpEnabled || old.httpHost != new.httpHost || old.httpPort != new.httpPort
            if (started && changed) ApplicationManager.getApplication().executeOnPooledThread { applySettings() }
        })
    }

    /** Starts the bridge with the settings the first time it is called (project startup); later calls do nothing. */
    fun ensureStarted() {
        if (started) return
        started = true
        ApplicationManager.getApplication().executeOnPooledThread { applySettings() }
    }

    /** Stops the bridge and starts it again when it is enabled in the settings. */
    fun applySettings(): InetSocketAddress? {
        val settings = AutoJs6Settings.getInstance()
        synchronized(lock) {
            stop()
            if (!settings.state.httpEnabled) return null
            return start(settings.httpHost, settings.httpPort)
        }
    }

    /** Listens on [host]:[port] (0 picks a free port, tests); on failure calls [failureReporter] and returns `null`. */
    fun start(host: String, port: Int): InetSocketAddress? = synchronized(lock) {
        stop()
        val created = try {
            HttpServer.create(InetSocketAddress(host, port), 0)
        } catch (e: Exception) {
            LOG.info("HTTP bridge cannot listen on $host:$port", e)
            failureReporter(host, port, e)
            return null
        }
        val pool = AppExecutorUtil.createBoundedApplicationPoolExecutor("AutoJs6 HTTP bridge", 1)
        created.executor = pool
        created.createContext("/") { exchange -> handle(exchange) }
        created.start()
        server = created
        executor = pool
        address = created.address
        LOG.info("HTTP bridge listening on ${created.address}")
        created.address
    }

    fun stop() = synchronized(lock) {
        server?.stop(0)
        executor?.shutdown()
        server = null
        executor = null
        address = null
    }

    private fun handle(exchange: HttpExchange) {
        val request = try {
            val uri = exchange.requestURI
            if (uri.path != EXEC_PATH) {
                exchange.sendResponseHeaders(404, -1)
                return
            }
            val request = HttpRequest.parse(uri.rawQuery)
            val body = request.responseText().toByteArray(StandardCharsets.UTF_8)
            exchange.responseHeaders.set("Content-Type", "text/plain; charset=utf-8")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.write(body)
            request
        } finally {
            exchange.close()
        }
        try {
            requestHandler(request)
        } catch (e: Exception) {
            LOG.warn("HTTP command ${request.cmd} failed", e)
        }
    }

    /** Runs the command of [request]: resolves the path on this thread (it may refresh the file system), then runs the action on the EDT. */
    private fun dispatch(request: HttpRequest) {
        LOG.info("HTTP command: ${request.cmd} ${request.path.orEmpty()}")
        val command = HttpCommand.of(request.cmd)
        if (command == null) {
            ConnectionNotifications.error(null, AutoJs6Bundle.message("extras.http.unknown", request.cmd))
            return
        }
        val file = resolve(command, request) ?: return
        ApplicationManager.getApplication().invokeLater { run(command, file.orNull) }
    }

    /** The file of the `path` parameter; [Resolved.NONE] when the command has none, `null` (after an error message) when it is invalid. */
    private fun resolve(command: HttpCommand, request: HttpRequest): Resolved? {
        val raw = request.path
        if (command.target == HttpCommand.Target.NONE || raw == null) return Resolved.NONE
        val path = request.localPath()
        val file = path?.let { LocalFileSystem.getInstance().refreshAndFindFileByNioFile(it) }
        return when {
            file != null && command.target == HttpCommand.Target.FILE && !ScriptSources.isScript(file) -> {
                ConnectionNotifications.error(null, AutoJs6Bundle.message("extras.http.not.script", command.cmd, raw))
                null
            }

            file != null -> Resolved(file)
            command.target == HttpCommand.Target.DIRECTORY -> Resolved.NONE
            else -> {
                ConnectionNotifications.error(null, AutoJs6Bundle.message("extras.http.not.found", command.cmd, raw))
                null
            }
        }
    }

    private fun run(command: HttpCommand, file: VirtualFile?) {
        val project = projectFor(file)
        if (project == null && command.target != HttpCommand.Target.NONE && command.target != HttpCommand.Target.DIRECTORY) {
            ConnectionNotifications.error(null, AutoJs6Bundle.message("extras.http.no.project", command.cmd))
            return
        }
        val targetDir = targetDirOf(command, file)
        val result = ActionInvoker.invoke(command.actionId, project, listOfNotNull(file), PLACE) { sink ->
            if (targetDir != null) sink[ExtrasActionIds.NEW_PROJECT_TARGET_DIR] = targetDir
        }
        when (result) {
            ActionInvoker.Result.Done -> Unit
            ActionInvoker.Result.Missing -> ConnectionNotifications.error(project, AutoJs6Bundle.message("extras.http.unavailable", command.cmd))
            ActionInvoker.Result.Rejected -> ConnectionNotifications.warning(project, AutoJs6Bundle.message("extras.http.rejected", command.cmd))
        }
    }

    private class Resolved(val orNull: VirtualFile?) {
        companion object {
            val NONE = Resolved(null)
        }
    }

    private fun reportFailure(host: String, port: Int, error: Throwable) {
        val text = if (error is BindException) {
            AutoJs6Bundle.message("extras.http.port.in.use", host, port)
        } else {
            AutoJs6Bundle.message("extras.http.start.failed", host, port, error.message ?: error.javaClass.simpleName)
        }
        val notification = NotificationGroupManager.getInstance().getNotificationGroup(ConnectionNotifications.GROUP)
            .createNotification(text, NotificationType.WARNING)
            .addAction(ConnectionNotifications.openSettingsAction())
        ApplicationManager.getApplication().invokeLater { notification.notify(null) }
    }

    override fun dispose() = stop()

    companion object {
        const val EXEC_PATH: String = "/exec"
        const val PLACE: String = "AutoJs6.HttpBridge"
        private val LOG = Logger.getInstance(AutoJs6HttpBridge::class.java)

        fun getInstance(): AutoJs6HttpBridge = ApplicationManager.getApplication().getService(AutoJs6HttpBridge::class.java)

        /**
         * The project a command runs in: the one that contains [file], otherwise the last focused project window, otherwise
         * any open project; `null` when only the welcome screen is open.
         */
        fun projectFor(file: VirtualFile?): Project? {
            val open = ProjectManager.getInstance().openProjects.filter { !it.isDisposed && !it.isDefault }
            file?.let { ProjectLocator.getInstance().guessProjectForFile(it) }?.takeIf { it in open }?.let { return it }
            IdeFocusManager.getGlobalInstance().lastFocusedFrame?.project?.takeIf { it in open }?.let { return it }
            return open.firstOrNull()
        }

        /**
         * The folder `newProject` creates the project in without asking: an existing folder given as `path`, like the VSCode
         * extension; otherwise `null` and the action asks for a folder.
         */
        internal fun targetDirOf(command: HttpCommand, file: VirtualFile?): Path? =
            if (command == HttpCommand.NEW_PROJECT && file != null && file.isDirectory) file.toNioPath() else null
    }
}
