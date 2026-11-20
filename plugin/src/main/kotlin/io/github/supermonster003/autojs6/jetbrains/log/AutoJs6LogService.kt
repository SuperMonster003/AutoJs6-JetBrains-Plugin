package io.github.supermonster003.autojs6.jetbrains.log

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.LogLevel
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.wm.IdeFocusManager
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBPanelWithEmptyText
import com.intellij.ui.content.Content
import com.intellij.ui.content.ContentFactory
import com.intellij.ui.content.ContentManagerEvent
import com.intellij.ui.content.ContentManagerListener
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceManagerListener
import io.github.supermonster003.autojs6.devprotocol.connection.DisconnectReason
import io.github.supermonster003.autojs6.devprotocol.message.ScriptEvent
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Icons
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6DeviceService
import io.github.supermonster003.autojs6.jetbrains.connection.actions.ConnectDeviceAction
import io.github.supermonster003.autojs6.jetbrains.settings.AutoJs6Settings
import java.util.concurrent.ConcurrentHashMap
import javax.swing.JComponent

/**
 * Device logs of a project (P3.4, D6): one [DeviceLogChannel] per device that connected while the project was open,
 * shown as one tab of the bottom tool window `AutoJs6 Log`. Tabs appear when a device connects (the tool window is shown
 * when the setting "Show the log of a device when it connects" is on, in the focused project only), and are marked or
 * removed when it disconnects (setting "Remove the log tab ..."). Logs of every connection reach every open project.
 *
 * Public entry for other features: [showDeviceLog] (run actions P3.1 - P3.3, device files P5.3, project sync P4), and
 * [showTab] for a tab of another feature that is not a device (P9.2: the companion pack output).
 */
@Service(Service.Level.PROJECT)
class AutoJs6LogService(private val project: Project) : Disposable {

    private val channelMap = ConcurrentHashMap<String, DeviceLogChannel>()

    /** EDT only: tab of each device id. */
    private val contents = HashMap<String, Content>()
    private var placeholder: Content? = null

    /** EDT only: tabs of other features by key ([showTab]); their components belong to those features. */
    private val extraContents = HashMap<String, Content>()

    @Volatile
    private var devices: AutoJs6DeviceService? = null

    /** Level filter of all tabs of this project (P3.5); starts at the setting "Default log level". */
    @Volatile
    var level: DeviceLogLevel = DeviceLogLevel.ofSetting(AutoJs6Settings.instanceOrNull()?.state?.logLevel)
        set(value) {
            if (field == value) return
            field = value
            channelMap.values.forEach { it.refilter() }
        }

    init {
        ApplicationManager.getApplication().messageBus.connect(this).subscribe(AutoJs6Settings.TOPIC, AutoJs6Settings.Listener { old, new ->
            if (old.logLevel != new.logLevel) level = DeviceLogLevel.ofSetting(new.logLevel)
            PluginDebugLog.apply(new.debugLog)
        })
        PluginDebugLog.apply(AutoJs6Settings.instanceOrNull()?.state?.debugLog == true)
        watch(AutoJs6DeviceService.getInstance(), this)
    }

    /** Follows the devices of [service] (the application's; tests attach their own). Existing connections get channels. */
    fun watch(service: AutoJs6DeviceService, parent: Disposable) {
        devices = service
        service.addListener(Events(), parent)
        service.connections.filter { it.isAttached }.forEach { attached(it, show = false) }
    }

    /** Devices with a log in this project, connected or not. */
    val channels: List<DeviceLogChannel> get() = channelMap.values.sortedBy { it.deviceName.lowercase() }

    fun channel(deviceId: String): DeviceLogChannel? = channelMap[deviceId]

    /**
     * Shows the log tab of [deviceId] in `AutoJs6 Log` (creating it for a connected device that has none), selects it and
     * shows the tool window; [focus] also moves the keyboard focus there. Callable from any thread (the UI part runs on
     * the EDT). Returns `false` when the device has no log in this project and is not connected.
     */
    fun showDeviceLog(deviceId: String, focus: Boolean = false): Boolean {
        val channel = channelMap[deviceId]
            ?: devices?.connections?.firstOrNull { it.deviceId == deviceId && it.isAttached }?.let { channelFor(it) }
            ?: return false
        onEdt { show(channel, focus) }
        return true
    }

    fun showDeviceLog(connection: DeviceConnection, focus: Boolean = false): Boolean {
        if (connection.isAttached) channelFor(connection)
        return showDeviceLog(connection.deviceId, focus)
    }

    /**
     * Shows the tab [key] of another feature (P9.2: "Companion Pack"), adding it with [component] when it is not there,
     * selects it and shows the tool window. The component is not disposed with the tab: closing the tab only removes it,
     * and the next call adds the same component again. Callable from any thread.
     */
    fun showTab(key: String, title: String, component: () -> JComponent, focus: Boolean = false) {
        onEdt {
            val toolWindow = toolWindow() ?: return@onEdt
            val manager = toolWindow.contentManager
            val content = extraContents[key]?.takeIf { manager.getIndexOfContent(it) >= 0 } ?: ContentFactory.getInstance().createContent(component(), title, false).also {
                it.isCloseable = true
                it.putUserData(EXTRA_KEY, key)
                extraContents[key] = it
                manager.addContent(it)
                updatePlaceholder(toolWindow)
            }
            content.displayName = title
            manager.setSelectedContent(content, focus)
            if (focus) toolWindow.activate(null, true) else toolWindow.show()
        }
    }

    /* Events. */

    private inner class Events : DeviceManagerListener {
        override fun onAttached(connection: DeviceConnection) {
            attached(connection, show = AutoJs6Settings.getInstance().state.showLogOnConnect)
        }

        override fun onDetached(connection: DeviceConnection, reason: DisconnectReason) {
            detached(connection, reason)
        }

        override fun onLog(connection: DeviceConnection, line: String) {
            channelFor(connection).append(line)
        }

        override fun onScriptEvent(connection: DeviceConnection, event: ScriptEvent) {
            // The local id of a script started from an IDE is its absolute path (T10); AutoJs6 names it `$remote/...`.
            val name = event.name ?: return
            if (!event.isStarted) return
            val file = LocalFileSystem.getInstance().findFileByPath(event.id.replace('\\', '/')) ?: return
            AutoJs6LogSources.getInstance(project).rememberRemoteName(name, file)
        }
    }

    private fun channelFor(connection: DeviceConnection): DeviceLogChannel =
        channelMap.computeIfAbsent(connection.deviceId) { DeviceLogChannel(it, connection.deviceName) { level } }

    private fun attached(connection: DeviceConnection, show: Boolean) {
        if (project.isDisposed) return
        val existing = channelMap[connection.deviceId]
        val channel = channelFor(connection)
        channel.deviceName = connection.deviceName
        val version = connection.device?.appVersion.orEmpty().ifEmpty { "?" }
        val key = if (existing != null && !existing.connected) "log.system.reconnected" else "log.system.connected"
        if (existing == null || !existing.connected) channel.appendSystem(AutoJs6Bundle.message(key, connection.deviceName, version))
        channel.connected = true
        onEdt {
            val content = ensureTab(channel) ?: return@onEdt
            updateTab(content, channel)
            if (show && isFocusedProject()) show(channel, focus = false)
        }
    }

    private fun detached(connection: DeviceConnection, reason: DisconnectReason) {
        val channel = channelMap[connection.deviceId] ?: return
        // A newer connection of the same device (replaced, reconnected) keeps the log going.
        if (devices?.connections?.any { it !== connection && it.deviceId == connection.deviceId && it.isAttached } == true) return
        if (!channel.connected) return
        val detail = if (reason is DisconnectReason.Local) "" else " (${reason.description})"
        // The line first, like attached: whoever sees `connected == false` also sees the line.
        channel.appendSystem(AutoJs6Bundle.message("log.system.disconnected", connection.deviceName, detail))
        channel.connected = false
        onEdt {
            if (AutoJs6Settings.getInstance().state.disposeLogOnDisconnect) {
                remove(channel)
            } else {
                contents[channel.deviceId]?.let { updateTab(it, channel) }
            }
        }
    }

    /* Tool window (EDT). */

    /** Called by the tool window factory when `AutoJs6 Log` is first shown or touched. */
    internal fun install(toolWindow: ToolWindow) {
        toolWindow.contentManager.addContentManagerListener(object : ContentManagerListener {
            override fun contentRemoved(event: ContentManagerEvent) = onContentRemoved(event.content)
        })
        channels.forEach { addTab(toolWindow, it) }
        updatePlaceholder(toolWindow)
    }

    private fun toolWindow(): ToolWindow? = if (project.isDisposed) null else ToolWindowManager.getInstance(project).getToolWindow(TOOL_WINDOW_ID)

    private fun ensureTab(channel: DeviceLogChannel): Content? {
        val toolWindow = toolWindow() ?: return null
        // Touching the content manager creates the tool window content first (install), which may add this tab.
        toolWindow.contentManager
        if (channelMap[channel.deviceId] !== channel) return null
        return contents[channel.deviceId] ?: addTab(toolWindow, channel)
    }

    private fun addTab(toolWindow: ToolWindow, channel: DeviceLogChannel): Content {
        contents[channel.deviceId]?.let { return it }
        val panel = DeviceLogPanel(project, channel)
        val content = ContentFactory.getInstance().createContent(panel, channel.deviceName, false)
        content.isCloseable = true
        content.setDisposer(panel)
        content.preferredFocusableComponent = panel.console.preferredFocusableComponent
        content.putUserData(DEVICE_ID, channel.deviceId)
        contents[channel.deviceId] = content
        toolWindow.contentManager.addContent(content)
        updateTab(content, channel)
        updatePlaceholder(toolWindow)
        return content
    }

    private fun updateTab(content: Content, channel: DeviceLogChannel) {
        content.displayName = if (channel.connected) channel.deviceName else AutoJs6Bundle.message("log.tab.disconnected", channel.deviceName)
        content.icon = if (channel.connected) AutoJs6Icons.Device else AutoJs6Icons.DeviceDisconnected
        content.description = channel.deviceId
    }

    private fun show(channel: DeviceLogChannel, focus: Boolean) {
        val toolWindow = toolWindow() ?: return
        val content = ensureTab(channel) ?: return
        toolWindow.contentManager.setSelectedContent(content, focus)
        if (focus) toolWindow.activate(null, true) else toolWindow.show()
    }

    private fun remove(channel: DeviceLogChannel) {
        channelMap.remove(channel.deviceId, channel)
        val content = contents.remove(channel.deviceId) ?: return
        toolWindow()?.let { toolWindow ->
            toolWindow.contentManager.removeContent(content, true)
            updatePlaceholder(toolWindow)
        }
    }

    private fun onContentRemoved(content: Content) {
        content.getUserData(EXTRA_KEY)?.let { key ->
            if (extraContents[key] === content) extraContents.remove(key)
            toolWindow()?.let { updatePlaceholder(it) }
            return
        }
        val deviceId = content.getUserData(DEVICE_ID) ?: return
        if (contents[deviceId] === content) contents.remove(deviceId)
        // Closing the tab of a disconnected device drops its log; a connected device keeps logging for showDeviceLog.
        channelMap[deviceId]?.takeIf { !it.connected }?.let { channelMap.remove(deviceId, it) }
        toolWindow()?.let { updatePlaceholder(it) }
    }

    private fun updatePlaceholder(toolWindow: ToolWindow) {
        val manager = toolWindow.contentManager
        val current = placeholder
        if (contents.isNotEmpty() || extraContents.isNotEmpty()) {
            if (current != null) {
                placeholder = null
                manager.removeContent(current, true)
            }
            return
        }
        if (current != null && manager.getIndexOfContent(current) >= 0) return
        val panel = JBPanelWithEmptyText()
        panel.emptyText.text = AutoJs6Bundle.message("log.empty")
        panel.emptyText.appendSecondaryText(AutoJs6Bundle.message("log.empty.connect"), SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES) {
            ConnectDeviceAction.perform(panel)
        }
        val content = ContentFactory.getInstance().createContent(panel, "", false)
        content.isCloseable = false
        placeholder = content
        manager.addContent(content)
    }

    private fun isFocusedProject(): Boolean {
        val focused = IdeFocusManager.getGlobalInstance().lastFocusedFrame?.project
        return focused == null || focused == project
    }

    private fun onEdt(block: () -> Unit) {
        val application = ApplicationManager.getApplication()
        if (application.isDispatchThread) block() else application.invokeLater({ if (!project.isDisposed) block() }, project.disposed)
    }

    override fun dispose() {
        channelMap.clear()
    }

    companion object {
        const val TOOL_WINDOW_ID: String = "AutoJs6 Log"
        private val DEVICE_ID = Key.create<String>("AutoJs6.Log.DeviceId")
        private val EXTRA_KEY = Key.create<String>("AutoJs6.Log.ExtraTab")

        fun getInstance(project: Project): AutoJs6LogService = project.getService(AutoJs6LogService::class.java)
    }
}

/**
 * Setting "Write connection debug information to idea.log" (P3.4): debug level for the category of this plugin
 * (`#io.github.supermonster003.autojs6`, which covers the protocol logger and the plugin classes). Only a level this
 * switch raised is lowered again, so that the IDE's own debug log settings are left alone.
 */
internal object PluginDebugLog {
    const val CATEGORY: String = "#io.github.supermonster003.autojs6"

    private var raised = false

    @Synchronized
    fun apply(enabled: Boolean) {
        val logger = Logger.getInstance(CATEGORY)
        if (enabled && !raised && !logger.isDebugEnabled) {
            logger.setLevel(LogLevel.DEBUG)
            raised = true
        } else if (!enabled && raised) {
            logger.setLevel(LogLevel.INFO)
            raised = false
        }
    }

    val isRaised: Boolean @Synchronized get() = raised
}
