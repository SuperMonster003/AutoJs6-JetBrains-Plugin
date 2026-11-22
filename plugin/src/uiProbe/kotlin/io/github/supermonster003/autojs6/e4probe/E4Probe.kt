package io.github.supermonster003.autojs6.e4probe

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.extensions.PluginId
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.wm.WindowManager
import java.awt.Window
import java.io.PrintWriter
import java.io.StringWriter
import java.util.concurrent.atomic.AtomicReference

/**
 * Entry point that the E4 UI tests call through the Driver framework: `E4Probe.call(op, argsJson)` returns a JSON object
 * (`{"ok": true, ...}` or `{"ok": false, "error": ...}`). Everything happens inside the IDE with the IDE's own components,
 * so no robot moves the mouse or types (the maintainer can keep using the computer while the tests run).
 */
object E4Probe {
    private val log = Logger.getInstance(E4Probe::class.java)
    internal val gson: Gson = GsonBuilder().disableHtmlEscaping().serializeNulls().create()
    private val ops = HashMap<String, (JsonObject) -> Any?>()

    internal fun register(name: String, op: (JsonObject) -> Any?) {
        ops[name] = op
    }

    init {
        register("ping") { ping() }
        E4Windows.registerOps()
        E4Ops.register()
        E4RunOps.register()
        E4FsOps.register()
    }

    @JvmStatic
    fun call(op: String, args: String): String {
        val json = try {
            val parsed = if (args.isBlank()) JsonObject() else JsonParser.parseString(args).asJsonObject
            val handler = ops[op] ?: throw IllegalArgumentException("Unknown op $op")
            val result = handler(parsed)
            val out = JsonObject()
            out.addProperty("ok", true)
            out.add("result", gson.toJsonTree(result))
            out
        } catch (e: Throwable) {
            log.warn("E4Probe.$op failed", e)
            val out = JsonObject()
            out.addProperty("ok", false)
            out.addProperty("error", "${e.javaClass.simpleName}: ${e.message}")
            out.addProperty("trace", StringWriter().also { e.printStackTrace(PrintWriter(it)) }.toString().take(4000))
            out
        }
        return gson.toJson(json)
    }

    private fun ping(): Map<String, Any?> {
        val app = ApplicationInfo.getInstance()
        val plugin = PluginManagerCore.getPlugin(PluginId.getId(AUTOJS6_ID))
        return linkedMapOf(
            "build" to app.build.asString(),
            "fullName" to app.fullApplicationName,
            "plugin" to plugin?.let {
                linkedMapOf(
                    "name" to it.name,
                    "version" to it.version,
                    "vendor" to it.vendor,
                    "enabled" to (PluginManagerCore.isPluginInstalled(it.pluginId) && !PluginManagerCore.isDisabled(it.pluginId)),
                    "path" to it.pluginPath?.toString(),
                )
            },
            "projects" to ProjectManager.getInstance().openProjects.map { it.name },
        )
    }

    /** Runs [block] on the EDT, also while a modal dialog is open, and returns its value. */
    internal fun <T> edt(block: () -> T): T {
        val app = ApplicationManager.getApplication()
        if (app.isDispatchThread) return block()
        val result = AtomicReference<Result<T>>()
        app.invokeAndWait({ result.set(runCatching(block)) }, ModalityState.any())
        return result.get().getOrThrow()
    }

    /** Like [edt] in a write-safe context (document changes refuse the "any" modality), so not while a modal dialog is open. */
    internal fun <T> edtWrite(block: () -> T): T {
        val app = ApplicationManager.getApplication()
        if (app.isDispatchThread) return block()
        // Not invokeAndWait: a modal dialog left open by a failed step would block the call (and the scenario) for good.
        val result = AtomicReference<Result<T>>()
        val done = java.util.concurrent.CountDownLatch(1)
        val dropped = java.util.concurrent.atomic.AtomicBoolean(false)
        app.invokeLater({ if (!dropped.get()) result.set(runCatching(block)); done.countDown() }, ModalityState.nonModal())
        if (!done.await(60, java.util.concurrent.TimeUnit.SECONDS)) {
            dropped.set(true)
            throw IllegalStateException("No write-safe EDT within 60 s (modal windows: ${E4Windows.modalTitles()})")
        }
        return (result.get() ?: throw IllegalStateException("Dropped")).getOrThrow()
    }

    /** Schedules [block] on the EDT without waiting (for actions that open modal dialogs). */
    internal fun later(block: () -> Unit) {
        // A write-safe modality, as a real click has (a dialog it opens may change the model, the diff window refreshes
        // files): the one of the topmost modal dialog, else non-modal. "any" is not write-safe (TransactionGuard SEVERE).
        val top = java.awt.Window.getWindows().lastOrNull { it.isShowing && (it as? java.awt.Dialog)?.isModal == true }
        ApplicationManager.getApplication().invokeLater(block, top?.let { ModalityState.stateForComponent(it) } ?: ModalityState.nonModal())
    }

    /**
     * Posts a mouse move over the frame through the IDE's event queue and waits until it is dispatched: data contexts
     * (and toolbar states) are cached until the next input event, and the ops change selections without one.
     */
    internal fun touchInput() {
        val frame = frameWindow() ?: return
        val root = (frame as? javax.swing.RootPaneContainer)?.rootPane ?: return
        com.intellij.ide.IdeEventQueue.getInstance().postEvent(java.awt.event.MouseEvent(root, java.awt.event.MouseEvent.MOUSE_MOVED, System.currentTimeMillis(), 0, 1, 1, 0, false))
        com.intellij.ide.ActivityTracker.getInstance().inc()
        edt { }
        Thread.sleep(150)
    }

    /** The project the ops work on: the one opened last (a project created by the New Project wizard), else the test's. */
    internal fun currentProject(): com.intellij.openapi.project.Project? = ProjectManager.getInstance().openProjects.lastOrNull()

    internal fun frameWindow(): Window? {
        val project = currentProject()
        return if (project != null) WindowManager.getInstance().getFrame(project) else null
    }

    const val AUTOJS6_ID = "io.github.supermonster003.autojs6.jetbrains"
}
