package io.github.supermonster003.autojs6.e4probe

import com.google.gson.JsonObject
import com.intellij.execution.ProgramRunnerUtil
import com.intellij.execution.RunManager
import com.intellij.execution.configurations.ConfigurationType
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.impl.EditConfigurationsDialog
import com.intellij.execution.impl.EditorHyperlinkSupport
import com.intellij.notification.Notification
import com.intellij.openapi.editor.impl.EditorComponentImpl
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.ui.popup.util.PopupUtil
import com.intellij.openapi.util.TextRange
import io.github.supermonster003.autojs6.e4probe.E4Windows.bool
import io.github.supermonster003.autojs6.e4probe.E4Windows.str
import java.awt.Dialog
import java.awt.Frame
import javax.swing.JComponent
import javax.swing.RootPaneContainer

/** Ops around notifications, popups, console links, run configurations and the plugin's device state. */
internal object E4RunOps {
    private fun project(): Project = E4Probe.currentProject()!!

    // The AutoJs6 plugin is reached through its class loader, not as a dependency: the probe also runs in an IDE where
    // AutoJs6 is installed from disk during the test (E4 1.1).
    private fun aj6Class(name: String): Class<*> {
        val plugin = com.intellij.ide.plugins.PluginManagerCore.getPlugin(com.intellij.openapi.extensions.PluginId.getId(E4Probe.AUTOJS6_ID))
            ?: throw IllegalStateException("AutoJs6 is not installed")
        return Class.forName("io.github.supermonster003.autojs6.jetbrains.$name", true, plugin.pluginClassLoader)
    }

    private fun aj6Service(name: String): Any = com.intellij.openapi.application.ApplicationManager.getApplication().getService(aj6Class(name))

    private fun Any.call(name: String, vararg args: Any?): Any? =
        javaClass.methods.first { it.name == name && it.parameterCount == args.size }.invoke(this, *args)

    private val scriptEvents = java.util.concurrent.CopyOnWriteArrayList<String>()
    @Volatile private var scriptEventsOn = false

    /** Records the plugin's script lifecycle events (a proxy DeviceManagerListener), for runs that do not end. */
    private fun recordScriptEvents() {
        if (scriptEventsOn) return
        scriptEventsOn = true
        val service = aj6Class("connection.AutoJs6DeviceService").getMethod("getInstance").invoke(null)
        val type = service.javaClass.methods.first { it.name == "addListener" && it.parameterCount == 2 }.parameterTypes[0]
        val proxy = java.lang.reflect.Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { self, method, args ->
            when (method.name) {
                "equals" -> self === args?.get(0)
                "hashCode" -> System.identityHashCode(self)
                "toString" -> "E4ScriptEventRecorder"
                "onScriptEvent" -> { scriptEvents.add("${java.time.LocalTime.now()} ${args!![0]} ${args[1]}"); null }
                else -> null
            }
        }
        service.call("addListener", proxy, com.intellij.openapi.util.Disposer.newDisposable("E4 script events"))
    }

    /** The targets of an AutoJs6 run session (status, executionId, started), read by reflection. */
    fun runTargets(handler: Any?): Any? {
        if (handler == null || !handler.javaClass.name.endsWith("AutoJs6RunProcessHandler")) return null
        return (handler.call("getTargets") as List<*>).map { t ->
            linkedMapOf("connection" to t!!.call("getConnection").toString(), "status" to t.call("getStatus").toString(),
                "executionId" to t.call("getExecutionId"), "started" to t.call("getStarted"))
        }
    }

    fun register() {
        E4Probe.register("scriptEvents") { args ->
            recordScriptEvents()
            if (args.bool("clear") == true) scriptEvents.clear()
            scriptEvents.toList()
        }
        // Check box lists (CheckBoxList) of `window`: text and checked state per row; `toggle` (text part) toggles that row
        // as the space key does, so that the dialog's listeners run.
        E4Probe.register("checkList") { args ->
            E4Probe.edt {
                val root = E4Windows.target(args.str("window") ?: "dialog")
                val list = E4Windows.descendants(root).filterIsInstance<com.intellij.ui.CheckBoxList<*>>().firstOrNull { it.isShowing } ?: throw IllegalStateException("No check box list")
                val texts = E4Windows.listItems(list)
                args.str("toggle")?.let { part ->
                    val i = texts.indexOfFirst { it.contains(part) }
                    if (i < 0) throw IllegalStateException("No row $part in $texts")
                    list.selectedIndex = i
                    list.ensureIndexIsVisible(i)
                    // A click on the check box of the row (its ClickListener toggles it and runs the dialog's listener); the
                    // space key would go to a focus owner, which an unfocused window does not have.
                    val before = list.isItemSelected(i)
                    val cell = list.getCellBounds(i, i)
                    val now = System.currentTimeMillis()
                    for (id in listOf(java.awt.event.MouseEvent.MOUSE_PRESSED, java.awt.event.MouseEvent.MOUSE_RELEASED, java.awt.event.MouseEvent.MOUSE_CLICKED)) {
                        val mask = if (id == java.awt.event.MouseEvent.MOUSE_PRESSED) java.awt.event.InputEvent.BUTTON1_DOWN_MASK else 0
                        list.dispatchEvent(java.awt.event.MouseEvent(list, id, now, mask, cell.x + 8, cell.y + cell.height / 2, 1, false, java.awt.event.MouseEvent.BUTTON1))
                    }
                    // CheckBoxList toggles the selected rows on a typed space (keyTyped), straight to the list.
                    if (list.isItemSelected(i) == before) {
                        list.dispatchEvent(java.awt.event.KeyEvent(list, java.awt.event.KeyEvent.KEY_TYPED, now + 50, 0, java.awt.event.KeyEvent.VK_UNDEFINED, ' '))
                    }
                }
                texts.mapIndexed { i, s -> linkedMapOf("t" to s, "checked" to list.isItemSelected(i)) }
            }
        }
        // A field of the plugin's settings state (setup of a scenario, not the item under test): `name`, optional `set`.
        // The synthetic libraries of the project (External Libraries) and the declarations mode of this project.
        E4Probe.register("libraries") {
            val project = project()
            val libraries = com.intellij.openapi.application.ReadAction.compute<List<String>, RuntimeException> {
                com.intellij.openapi.roots.AdditionalLibraryRootsProvider.EP_NAME.extensionList.flatMap { p ->
                    p.getAdditionalProjectLibraries(project).map { (it as? com.intellij.navigation.ItemPresentation)?.presentableText ?: it.javaClass.simpleName }
                }
            }
            val declarations = project.getService(aj6Class("extras.dts.ProjectDeclarations"))
            linkedMapOf("libraries" to libraries, "mode" to declarations?.call("getMode")?.toString())
        }
        E4Probe.register("pluginSetting") { args ->
            E4Probe.edt {
                val state = aj6Service("settings.AutoJs6Settings").call("getState")!!
                val name = args.str("name")!!
                val setter = state.javaClass.methods.firstOrNull { it.name == "set" + name.replaceFirstChar { c -> c.uppercase() } && it.parameterCount == 1 }
                args.str("set")?.let { value ->
                    val type = setter!!.parameterTypes[0]
                    setter.invoke(state, when (type) {
                        Int::class.javaPrimitiveType -> value.toInt()
                        Boolean::class.javaPrimitiveType -> value.toBoolean()
                        else -> value
                    })
                }
                state.javaClass.methods.firstOrNull { (it.name == "get" + name.replaceFirstChar { c -> c.uppercase() } || it.name == "is" + name.replaceFirstChar { c -> c.uppercase() }) && it.parameterCount == 0 }
                    ?.invoke(state)?.toString()
            }
        }
        // The text of an action as Find Action shows it (its template presentation).
        E4Probe.register("actionText") { args ->
            com.intellij.openapi.actionSystem.ActionManager.getInstance().getAction(args.str("id")!!)?.templatePresentation?.text
        }
        // Closes the project opened last when more than one is open (a project the New Project wizard created).
        E4Probe.register("closeProject") {
            E4Probe.edt {
                val projects = ProjectManager.getInstance().openProjects
                if (projects.size > 1) com.intellij.openapi.project.ex.ProjectManagerEx.getInstanceEx().forceCloseProject(projects.last()) else false
            }
        }
        E4Probe.register("notificationAction") { args ->
            val n = E4NotificationRecorder.find(args.str("contains")!!) ?: throw IllegalStateException("No notification containing ${args.str("contains")}")
            val action = n.actions.firstOrNull { it.templatePresentation.text == args.str("action") }
                ?: throw IllegalStateException("No action ${args.str("action")} in ${n.actions.map { it.templatePresentation.text }}")
            // NotificationAction reads the notification from the event's data context (Notification.get).
            val context = com.intellij.openapi.actionSystem.impl.SimpleDataContext.builder()
                .add(Notification.KEY, n).add(com.intellij.openapi.actionSystem.CommonDataKeys.PROJECT, project()).build()
            E4Probe.later { Notification.fire(n, action, context) }
            true
        }
        // The target selector's choice set directly (setup of later steps; the selector itself is tested in 3.8): the
        // connection whose device name is `deviceName`, or all devices without it.
        E4Probe.register("target") { args ->
            E4Probe.edt {
                val connections = aj6Service("connection.AutoJs6DeviceService").call("getConnections") as List<*>
                val wanted = args.str("deviceName")
                val connection = wanted?.let { w -> connections.firstOrNull { it!!.call("getDeviceName") == w } ?: throw IllegalStateException("No device $w") }
                val target = project().getService(aj6Class("connection.AutoJs6TargetDeviceService"))
                target.javaClass.methods.first { it.name == "select" && it.parameterCount == 1 }.invoke(target, connection)
                com.intellij.ide.ActivityTracker.getInstance().inc()
                wanted ?: "all"
            }
        }
        E4Probe.register("closePopups") {
            E4Probe.edt {
                var closed = 0
                for (w in E4Windows.visibleWindows()) {
                    if (w is Frame || w is Dialog) continue
                    val root = (w as? RootPaneContainer)?.rootPane ?: continue
                    val popup = E4Windows.descendants(root).firstNotNullOfOrNull { (it as? JComponent)?.let(PopupUtil::getPopupContainerFor) }
                    if (popup != null) {
                        popup.cancel()
                        closed++
                    }
                }
                for (c in E4Windows.lightweightPopups()) {
                    E4Windows.descendants(c).firstNotNullOfOrNull { (it as? JComponent)?.let(PopupUtil::getPopupContainerFor) }?.let {
                        it.cancel()
                        closed++
                    }
                }
                closed
            }
        }
        E4Probe.register("clickLink") { args ->
            E4Probe.edt {
                val root = E4Windows.target(args.str("window") ?: "tw:AutoJs6 Log")
                for (c in E4Windows.descendants(root).filterIsInstance<EditorComponentImpl>()) {
                    val editor = c.editor
                    val doc = editor.document
                    val link = E4Ops.hyperlinks(c).getAllHyperlinks(0, doc.textLength).lastOrNull {
                        doc.getText(TextRange(it.startOffset, it.endOffset)).contains(args.str("contains")!!)
                    } ?: continue
                    val info = EditorHyperlinkSupport.getHyperlinkInfo(link) ?: continue
                    info.navigate(project())
                    return@edt doc.getText(TextRange(link.startOffset, link.endOffset))
                }
                throw IllegalStateException("No link containing ${args.str("contains")}")
            }
        }
        E4Probe.register("devices") {
            val service = aj6Service("connection.AutoJs6DeviceService")
            linkedMapOf(
                "connections" to (service.call("getConnections") as List<*>).map { c ->
                    c!!
                    linkedMapOf("name" to c.toString(), "deviceName" to c.call("getDeviceName"), "id" to c.call("getDeviceId"), "type" to (c.call("getType") as Enum<*>).name, "attached" to c.call("isAttached"),
                        "features" to runCatching { c.call("getSharedFeatures") }.getOrNull(),
                        "deviceFeatures" to runCatching { c.call("getDevice")?.call("getFeatures") }.getOrNull())
                },
                "pending" to (service.call("getAwaitingApproval") as List<*>).map { it.toString() },
            )
        }
        E4Probe.register("runConfig") { args -> E4Probe.edt { runConfig(args) } }
        E4Probe.register("editConfigurations") { args ->
            val name = args.str("select")
            E4Probe.later {
                val manager = RunManager.getInstance(project())
                val settings = name?.let { n -> manager.allSettings.firstOrNull { it.name == n } }
                if (settings != null) manager.selectedConfiguration = settings
                EditConfigurationsDialog(project()).show()
            }
            true
        }
        E4Probe.register("configs") {
            val manager = RunManager.getInstance(project())
            manager.allSettings.map {
                linkedMapOf("name" to it.name, "type" to it.type.id, "temporary" to it.isTemporary, "selected" to (manager.selectedConfiguration === it),
                    "path" to it.configuration.takeIf { c -> c.javaClass.name.endsWith("AutoJs6RunConfiguration") }?.call("getPath"))
            }
        }
        // Smart mode and no background task: the Driver SDK's waitForIndicators calls classes that 2024.2 does not have.
        E4Probe.register("smart") {
            val project = project()
            val indicators = com.intellij.openapi.progress.impl.CoreProgressManager.getCurrentIndicators().filter { it.isRunning }
            linkedMapOf("smart" to !com.intellij.openapi.project.DumbService.getInstance(project).isDumb, "tasks" to indicators.map { it.text })
        }
        // Selects item `index` (or the first whose text contains `text`) of the `combo`-th combo box of `window`.
        E4Probe.register("combo") { args ->
            E4Probe.edt {
                val root = E4Windows.target(args.str("window") ?: "dialog")
                val boxes = E4Windows.descendants(root).filterIsInstance<javax.swing.JComboBox<*>>().filter { it.isShowing }.toList()
                val box = boxes.getOrNull(args.get("combo")?.asInt ?: 0) ?: throw IllegalStateException("No combo box among ${boxes.size}")
                @Suppress("UNCHECKED_CAST")
                val renderer = box.renderer as javax.swing.ListCellRenderer<Any?>
                val items = (0 until box.itemCount).map { E4Windows.rendered(renderer.getListCellRendererComponent(javax.swing.JList(), box.getItemAt(it), it, false, false)) }
                val text = args.str("text")
                val index = if (text != null) items.indexOfFirst { it.contains(text) } else args.get("index")?.asInt ?: -1
                if (index >= 0) {
                    box.selectedIndex = index
                    E4Windows.nudge(box)
                }
                linkedMapOf("items" to items, "selected" to box.selectedIndex)
            }
        }
        // Selects the row of the device list (AutoJs6 tool window) that contains `text` and shows its context menu items.
        E4Probe.register("deviceRow") { args ->
            E4Probe.edt {
                val root = E4Windows.target("tw:AutoJs6")
                val list = E4Windows.descendants(root).filterIsInstance<javax.swing.JList<*>>().firstOrNull { it.isShowing } ?: throw IllegalStateException("No device list")
                val index = E4Windows.listItems(list).indexOfFirst { it.contains(args.str("text")!!) }
                if (index < 0) throw IllegalStateException("No row ${args.str("text")} in ${E4Windows.listItems(list)}")
                list.selectedIndex = index
                list.requestFocusInWindow()
                index
            }
        }
        // Selects the row of the first table of `window` whose rendered cells contain `text`.
        E4Probe.register("tableSelect") { args ->
            E4Probe.edt {
                val root = E4Windows.target(args.str("window") ?: "dialog")
                val table = E4Windows.descendants(root).filterIsInstance<javax.swing.JTable>().firstOrNull { it.isShowing } ?: throw IllegalStateException("No table")
                val row = (0 until table.rowCount).firstOrNull { r ->
                    (0 until table.columnCount).any { col -> E4Windows.rendered(table.prepareRenderer(table.getCellRenderer(r, col), r, col)).contains(args.str("text")!!) }
                } ?: throw IllegalStateException("No row with ${args.str("text")}")
                table.selectionModel.setSelectionInterval(row, row)
                table.requestFocusInWindow()
                row
            }
        }
        E4Probe.register("configTypes") {
            ConfigurationType.CONFIGURATION_TYPE_EP.extensionList
                .filter { it.id.startsWith("AutoJs6") }
                .map { linkedMapOf("id" to it.id, "name" to it.displayName, "icon" to (it.icon != null)) }
        }
    }

    /**
     * Creates (or replaces) run configuration `name` of `type` (script / project) for `path` with target `target`
     * (follow / ask / device with `deviceId` and `deviceName`); `run` = true runs it with the Run executor.
     */
    private fun runConfig(args: JsonObject): Any? {
        val manager = RunManager.getInstance(project())
        val typeId = if (args.str("type") == "project") "AutoJs6Project" else "AutoJs6Script"
        val factory = ConfigurationType.CONFIGURATION_TYPE_EP.extensionList.first { it.id == typeId }.configurationFactories.first()
        val name = args.str("name")!!
        manager.allSettings.filter { it.name == name }.forEach { manager.removeConfiguration(it) }
        val settings = manager.createConfiguration(name, factory)
        val config: Any = settings.configuration
        config.call("setPath", args.str("path"))
        val mode = when (args.str("target")) {
            "ask" -> "ASK"
            "device" -> "DEVICE"
            else -> "FOLLOW"
        }
        val modeClass = aj6Class("run.TargetMode")
        config.call("setTargetMode", modeClass.enumConstants.first { (it as Enum<*>).name == mode })
        args.str("deviceId")?.let { config.call("setDeviceId", it) }
        args.str("deviceName")?.let { config.call("setDeviceName", it) }
        manager.addConfiguration(settings)
        manager.selectedConfiguration = settings
        if (args.has("run") && args.get("run").asBoolean) {
            E4Probe.later { ProgramRunnerUtil.executeConfiguration(settings, DefaultRunExecutor.getRunExecutorInstance()) }
        }
        return name
    }
}
