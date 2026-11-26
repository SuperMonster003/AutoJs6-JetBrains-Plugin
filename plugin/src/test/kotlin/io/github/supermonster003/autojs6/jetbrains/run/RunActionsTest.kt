package io.github.supermonster003.autojs6.jetbrains.run

import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.vfs.VirtualFile
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6DataKeys
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6TargetDeviceService
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionNotifications
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.withSettings

/**
 * P3.1 and P3.6 against fake devices: where the actions are and when they are available (T100), the commands they send
 * (unsaved text, `path` relative to the content root, ids of T101), the device of the context and the device dialog,
 * and the guide when no device is connected.
 */
class RunActionsTest : RunTestCase() {

    private fun action(id: String): AnAction = ActionManager.getInstance().getAction(id) ?: throw AssertionError("No action $id")

    /** An event from a context menu ([contextMenu]) or a toolbar, with [file] and [device] in the data context. */
    private fun event(action: AnAction, contextMenu: Boolean, file: VirtualFile? = null, device: DeviceConnection? = null): AnActionEvent {
        val context = SimpleDataContext.builder()
            .add(CommonDataKeys.PROJECT, project)
            .add(CommonDataKeys.VIRTUAL_FILE, file)
            .add(AutoJs6DataKeys.DEVICE, device)
            .build()
        val place = if (contextMenu) ActionPlaces.PROJECT_VIEW_POPUP else ActionPlaces.MAIN_TOOLBAR
        return AnActionEvent(null, context, place, action.templatePresentation.clone(), ActionManager.getInstance(), 0, contextMenu, !contextMenu)
    }

    private fun update(id: String, contextMenu: Boolean, file: VirtualFile? = null): AnActionEvent =
        action(id).let { action -> event(action, contextMenu, file).also { action.update(it) } }

    private fun perform(id: String, contextMenu: Boolean = true, file: VirtualFile? = null, device: DeviceConnection? = null) {
        val action = action(id)
        val e = event(action, contextMenu, file, device)
        action.update(e)
        assertTrue("$id is not enabled", e.presentation.isEnabled)
        action.actionPerformed(e)
    }

    private fun closeEditors() {
        val editors = FileEditorManager.getInstance(project)
        editors.openFiles.forEach { editors.closeFile(it) }
    }

    fun testActionsAreInTheirMenusAndToolbars() {
        val manager = ActionManager.getInstance()
        fun children(group: String): List<String?> =
            (manager.getAction(group) as DefaultActionGroup).childActionsOrStubs.filterNot { it is Separator }.map { manager.getId(it) }
        assertTrue(children("EditorPopupMenu").contains("AutoJs6.RunPopup"))
        assertTrue(children("ProjectViewPopupMenu").contains("AutoJs6.RunPopup"))
        assertTrue(children("AutoJs6.ToolsMenu").contains("AutoJs6.ToolsRunActions"))
        assertTrue(children("AutoJs6.DevicePopup").contains("AutoJs6.DeviceRunActions"))
        assertEquals("AutoJs6.StopAllScripts", children("AutoJs6.LogToolbar").first())
        assertTrue(children("MainToolbarRight").contains("AutoJs6.RunToolbar"))
        assertTrue(children("ToolbarRunGroup").contains("AutoJs6.RunToolbar"))
        val all = children("AutoJs6.RunActions")
        assertEquals(
            listOf("RunScript", "RunScriptOnDevice", "DebugScript", "RerunScript", "StopScript", "StopAllScripts", "SaveToDevice", "SaveToSpecificDevice").map { "AutoJs6.$it" },
            all,
        )
        all.forEach { id -> assertFalse(id, manager.getAction(id!!).templatePresentation.text.isNullOrBlank()) }
    }

    fun testAvailabilityFollowsTheFilesOfTheContext() {
        closeEditors()
        val script = myFixture.addFileToProject("demo/main.js", "toast(1)").virtualFile
        val notes = myFixture.addFileToProject("demo/notes.txt", "any text file counts").virtualFile
        val archive = myFixture.addFileToProject("demo/pack.zip", "").virtualFile

        // T100: text files of any extension; not directories, not binary files.
        assertTrue(ScriptSources.isScript(script))
        assertTrue(ScriptSources.isScript(notes))
        assertFalse(ScriptSources.isScript(script.parent))
        assertFalse(ScriptSources.isScript(archive))

        // Context menus: shown for a script, hidden for a directory.
        assertTrue(update("AutoJs6.RunScript", contextMenu = true, file = script).presentation.isEnabledAndVisible)
        assertTrue(update("AutoJs6.SaveToDevice", contextMenu = true, file = notes).presentation.isEnabledAndVisible)
        assertFalse(update("AutoJs6.RunScript", contextMenu = true, file = script.parent).presentation.isVisible)

        // Toolbars and menus: shown but disabled without an editor, enabled for the selected editor.
        update("AutoJs6.RunScript", contextMenu = false).presentation.let {
            assertTrue(it.isVisible)
            assertFalse(it.isEnabled)
        }
        myFixture.openFileInEditor(script)
        assertTrue(update("AutoJs6.RunScript", contextMenu = false).presentation.isEnabledAndVisible)
        assertTrue(update("AutoJs6.StopScript", contextMenu = false).presentation.isEnabledAndVisible)

        // Stop All needs no file.
        closeEditors()
        assertTrue(update("AutoJs6.StopAllScripts", contextMenu = true).presentation.isEnabledAndVisible)
        assertTrue(update("AutoJs6.StopAllScripts", contextMenu = false).presentation.isEnabledAndVisible)
    }

    fun testRunAndSaveSendTheEditorTextWithTheRelativePath() = withDevices { devices, port ->
        val peer = connect(fake("run-1", "Pixel Run"), port, devices)
        val file = myFixture.addFileToProject("lib/util.js", "saved text").virtualFile
        myFixture.openFileInEditor(file)
        WriteCommandAction.runWriteCommandAction(project) { myFixture.editor.document.setText("unsaved text") }

        perform("AutoJs6.RunScript", file = file)
        val run = awaitCommand(peer, "run").dataObject
        assertEquals(ScriptSources.scriptId(file), run.get("id").asString)
        assertEquals("util.js", run.get("name").asString)
        assertEquals("unsaved text", run.get("script").asString)
        assertEquals("lib/util.js", run.get("path").asString)
        // The action does not save the editor.
        assertTrue(FileDocumentManager.getInstance().isFileModified(file))

        perform("AutoJs6.SaveToDevice", file = file)
        val save = awaitCommand(peer, "save").dataObject
        assertEquals("lib/util.js", save.get("path").asString)
        assertEquals("unsaved text", save.get("script").asString)
        assertEquals(NotificationType.INFORMATION, awaitNotification(AutoJs6Bundle.message("run.notify.saved", "util.js", 1)).type)

        // keepRelativePath off: no path.
        withSettings({ keepRelativePath = false }) {
            perform("AutoJs6.SaveToDevice", contextMenu = false)
            waitUntil("a second save") { commands(peer, "save").size == 2 }
            assertNull(commands(peer, "save")[1].dataObject.get("path"))
        }
    }

    fun testRerunStopAndStopAll() = withDevices { devices, port ->
        val peer = connect(fake("run-2", "Pixel Stop", lifecycle = true), port, devices)
        val file = myFixture.addFileToProject("loop.js", "setInterval(() => {}, 1000)").virtualFile
        val id = ScriptSources.scriptId(file)

        perform("AutoJs6.RunScript", file = file)
        waitUntil("the script to start") { peer.runningScripts.size == 1 }
        val before = peer.runningScripts.single()
        assertEquals(id, before.first)
        perform("AutoJs6.RerunScript", file = file)
        awaitCommand(peer, "rerun") { it.dataObject.get("id").asString == id }
        waitUntil("the rerun to replace the run") { peer.runningScripts.size == 1 && peer.runningScripts.single() != before }

        perform("AutoJs6.StopScript", file = file)
        assertEquals(listOf("command", "id"), awaitCommand(peer, "stop").dataObject.keySet().sorted())
        assertEquals(id, commands(peer, "stop").single().dataObject.get("id").asString)
        waitUntil("the script to stop") { peer.runningScripts.isEmpty() }

        perform("AutoJs6.RunScript", file = file)
        waitUntil("the script to run again") { peer.runningScripts.isNotEmpty() }
        perform("AutoJs6.StopAllScripts", contextMenu = false)
        awaitCommand(peer, "stopAll")
        waitUntil("all scripts to stop") { peer.runningScripts.isEmpty() }
    }

    fun testTargetsComeFromTheContextTheSelectorOrTheDialog() = withDevices { devices, port ->
        val first = connect(fake("run-a", "Phone A"), port, devices)
        val second = connect(fake("run-b", "Phone B"), port, devices)
        val a = devices.connection("run-a")
        val b = devices.connection("run-b")
        val file = myFixture.addFileToProject("main.js", "toast(1)").virtualFile

        // The target selector: all devices, then one.
        perform("AutoJs6.RunScript", file = file)
        awaitCommand(first, "run")
        awaitCommand(second, "run")
        AutoJs6TargetDeviceService.getInstance(project).select(a)
        perform("AutoJs6.RunScript", file = file)
        waitUntil("a second run on A") { commands(first, "run").size == 2 }

        // The device of the context (device list) wins over the selector, with the selected editor.
        myFixture.openFileInEditor(file)
        perform("AutoJs6.RunScript", contextMenu = true, device = b)
        waitUntil("a second run on B") { commands(second, "run").size == 2 }
        assertEquals(2, commands(first, "run").size)

        // "Run on Device...": the dialog gets the title and the selector's devices; cancelling sends nothing.
        val picks = ArrayList<Pair<String, List<DeviceConnection>>>()
        runService.picker = DevicePicker { _, connections, title, preselected ->
            assertEquals(setOf(a, b), connections.toSet())
            picks += title to preselected
            if (picks.size == 1) listOf(b) else null
        }
        perform("AutoJs6.RunScriptOnDevice", file = file)
        waitUntil("a third run on B") { commands(second, "run").size == 3 }
        assertEquals(AutoJs6Bundle.message("run.picker.title.run") to listOf(a), picks[0])
        perform("AutoJs6.SaveToSpecificDevice", file = file)
        assertEquals(AutoJs6Bundle.message("run.picker.title.save"), picks[1].first)
        perform("AutoJs6.StopAllScripts", contextMenu = false)
        awaitCommand(first, "stopAll")
        assertEquals(2, commands(first, "run").size)
        assertEquals(3, commands(second, "run").size)
        assertTrue(commands(first, "save").isEmpty() && commands(second, "save").isEmpty())
    }

    fun testNoDeviceOpensTheConnectPopupWithANotification() = withDevices { devices, port ->
        val components = ArrayList<java.awt.Component?>()
        runService.connectGuide = { components += it }
        val file = myFixture.addFileToProject("main.js", "toast(1)").virtualFile

        perform("AutoJs6.RunScript", file = file)
        waitUntil("the connect popup") { components.size == 1 }
        val notification = awaitNotification(AutoJs6Bundle.message("run.guide.no.device"))
        assertEquals(ConnectionNotifications.GROUP, notification.groupId)
        assertEquals(AutoJs6Bundle.message("run.guide.title"), notification.title)
        assertEquals(NotificationType.WARNING, notification.type)
        assertEquals(listOf(AutoJs6Bundle.message("action.AutoJs6.ConnectDevice.text")), notification.actions.map { it.templatePresentation.text })

        // Stop All too; save as well.
        perform("AutoJs6.StopAllScripts", contextMenu = false)
        perform("AutoJs6.SaveToDevice", file = file)
        waitUntil("two more popups") { components.size == 3 }

        // A run configuration whose device is away (another one is connected) names the device and the configuration.
        connect(fake("run-here", "Phone Here"), port, devices)
        val configuration = AutoJs6ScriptConfigurationType.getInstance().factory.createTemplateConfiguration(project) as AutoJs6RunConfiguration
        configuration.name = "Daily task"
        configuration.targetMode = TargetMode.DEVICE
        configuration.deviceId = "away"
        configuration.deviceName = "Old Phone"
        assertNull(configuration.resolveTargets(runService))
        waitUntil("the popup for the configuration") { components.size == 4 }
        awaitNotification(AutoJs6Bundle.message("run.guide.device.missing", "Old Phone", "Daily task"))
    }
}
