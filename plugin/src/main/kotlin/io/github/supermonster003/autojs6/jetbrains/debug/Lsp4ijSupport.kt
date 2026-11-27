package io.github.supermonster003.autojs6.jetbrains.debug

import com.intellij.execution.configurations.RuntimeConfigurationError
import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.ide.plugins.cl.PluginAwareClassLoader
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.extensions.PluginId
import com.intellij.openapi.options.SearchableConfigurable
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.updateSettings.impl.pluginsAdvertisement.installAndEnable
import com.intellij.xdebugger.XDebuggerUtil
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionNotifications

/**
 * LSP4IJ, the optional dependency that debugging runs on (3-Probe P9.2 item 1, Q33 A, T220). The plugin works without it;
 * debugging asks to install it (`installAndEnable`, a dynamic install), to enable it, or to update it below 0.30.0.
 *
 * Whether it is installed comes from the public `PluginManagerCore.isPluginInstalled` / `isDisabled` (T48: the plugin
 * lookups are internal API since 2026.3); its version from the class loader of one of its classes. The LSP4IJ side of
 * the plugin (`autojs6-lsp4ij.xml`) is reached through [AutoJs6DebugBridge] only, after these checks.
 */
object Lsp4ijSupport {

    const val PLUGIN_ID: String = "com.redhat.devtools.lsp4ij"
    const val MIN_VERSION: String = "0.30.0"

    /** A class of every LSP4IJ release, loaded by its plugin class loader in an IDE. */
    private const val PROBE_CLASS = "com.redhat.devtools.lsp4ij.LanguageServerManager"

    private const val PLUGINS_CONFIGURABLE_ID = "preferences.pluginManager"

    enum class State {
        READY,
        MISSING,
        DISABLED,

        /** Installed and enabled, but its part of this plugin is not loaded yet (installed without a restart). */
        RESTART_NEEDED,
        TOO_OLD,
    }

    val pluginId: PluginId get() = PluginId.getId(PLUGIN_ID)

    /** Test seam: replaces [state] when set. */
    @Volatile
    var stateOverride: ((Project) -> State)? = null

    fun bridge(project: Project): AutoJs6DebugBridge? =
        if (project.isDisposed) null else project.getService(AutoJs6DebugBridge::class.java)

    fun state(project: Project): State {
        stateOverride?.let { return it(project) }
        val id = pluginId
        if (!PluginManagerCore.isPluginInstalled(id)) return State.MISSING
        if (PluginManagerCore.isDisabled(id)) return State.DISABLED
        val version = installedVersion()
        if (version != null && isOlder(version, MIN_VERSION)) return State.TOO_OLD
        return if (bridge(project) != null) State.READY else State.RESTART_NEEDED
    }

    /** The version of the loaded LSP4IJ, `null` when it cannot be told (not loaded, or platform tests' class path). */
    fun installedVersion(): String? = try {
        val type = Class.forName(PROBE_CLASS, false, Lsp4ijSupport::class.java.classLoader)
        (type.classLoader as? PluginAwareClassLoader)?.pluginDescriptor?.version
    } catch (e: ClassNotFoundException) {
        null
    } catch (e: LinkageError) {
        null
    }

    /** `true` when the dotted numbers that [version] starts with are below [minimum] (`0.30.0-SNAPSHOT` counts as 0.30.0). */
    fun isOlder(version: String, minimum: String): Boolean {
        fun numbers(text: String): List<Int> = Regex("""^\d+(?:\.\d+)*""").find(text.trim())?.value?.split('.')?.map { it.toIntOrNull() ?: 0 }.orEmpty()
        val a = numbers(version)
        val b = numbers(minimum)
        if (a.isEmpty()) return false
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x < y
        }
        return false
    }

    /**
     * `true` when the IDE has the JavaScript debugger loaded: line breakpoints are then its JavaScript ones (T222). Loaded,
     * not "installed and not disabled": with the JavaScript plugin disabled the debugger is not loaded either, but it is
     * not in the disabled list itself. Told by its line breakpoint type being registered, the same lookup as
     * [NodeInspectorAttach] (`PluginManagerCore.getLoadedPlugins` is internal API since 2026.3, T48).
     */
    fun hasJavaScriptDebugger(): Boolean =
        XDebuggerUtil.getInstance().lineBreakpointTypes.any { it.id == NodeInspectorAttach.JAVASCRIPT_BREAKPOINT_TYPE }

    fun message(state: State): String = when (state) {
        State.READY -> ""
        State.MISSING -> AutoJs6Bundle.message("debug.lsp4ij.missing", MIN_VERSION)
        State.DISABLED -> AutoJs6Bundle.message("debug.lsp4ij.disabled")
        State.RESTART_NEEDED -> AutoJs6Bundle.message("debug.lsp4ij.restart")
        State.TOO_OLD -> AutoJs6Bundle.message("debug.lsp4ij.too.old", installedVersion() ?: "?", MIN_VERSION)
    }

    /** Says what is missing, with the action that fixes it; [retry] runs after an install or enable that needs no restart. */
    fun notify(project: Project, state: State, retry: () -> Unit = {}) {
        if (state == State.READY) return
        val notification = NotificationGroupManager.getInstance().getNotificationGroup(ConnectionNotifications.GROUP)
            .createNotification(message(state), NotificationType.WARNING)
        when (state) {
            State.MISSING, State.DISABLED -> notification.addAction(
                NotificationAction.createSimpleExpiring(
                    AutoJs6Bundle.message(if (state == State.MISSING) "debug.lsp4ij.action.install" else "debug.lsp4ij.action.enable"),
                ) { install(project, retry) },
            )
            State.RESTART_NEEDED -> notification.addAction(
                NotificationAction.createSimpleExpiring(AutoJs6Bundle.message("debug.lsp4ij.action.restart")) {
                    ApplicationManager.getApplication().restart()
                },
            )
            State.TOO_OLD -> notification.addAction(
                NotificationAction.createSimpleExpiring(AutoJs6Bundle.message("debug.lsp4ij.action.plugins")) { openPlugins(project) },
            )
            State.READY -> Unit
        }
        ApplicationManager.getApplication().invokeLater { if (!project.isDisposed) notification.notify(project) }
    }

    fun install(project: Project, retry: () -> Unit = {}) {
        installAndEnable(project, setOf(pluginId), true) {
            if (!project.isDisposed && state(project) == State.READY) retry()
        }
    }

    /** Opens Settings | Plugins (by its configurable id: `PluginManagerConfigurable` is internal API in 2026.3). */
    fun openPlugins(project: Project) {
        ShowSettingsUtil.getInstance().showSettingsDialog(project, { it is SearchableConfigurable && it.id == PLUGINS_CONFIGURABLE_ID }, null)
    }

    /** For `checkConfiguration` of the run configurations that debug (T220): the same message, with the fix as a quick fix. */
    fun check(project: Project) {
        val state = state(project)
        if (state == State.READY) return
        val error = RuntimeConfigurationError(message(state))
        error.setQuickFix(
            Runnable {
                when (state) {
                    State.MISSING, State.DISABLED -> install(project)
                    State.RESTART_NEEDED -> ApplicationManager.getApplication().restart()
                    State.TOO_OLD -> openPlugins(project)
                    State.READY -> Unit
                }
            },
        )
        throw error
    }
}
