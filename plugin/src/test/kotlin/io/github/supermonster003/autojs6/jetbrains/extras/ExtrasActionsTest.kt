package io.github.supermonster003.autojs6.jetbrains.extras

import com.intellij.ide.scratch.ScratchUtil
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * P6.6: where the extra actions are and when they are available, what they do, the editor toolbar of the extension's
 * title bar buttons, and the F11 row of appendix A (documentation, new file, title bar buttons, context menus, shortcuts).
 */
class ExtrasActionsTest : BasePlatformTestCase() {

    private lateinit var savedBrowser: (String) -> Unit

    override fun setUp() {
        super.setUp()
        savedBrowser = ViewDocumentAction.browser
    }

    override fun tearDown() {
        try {
            ViewDocumentAction.browser = savedBrowser
        } catch (e: Throwable) {
            addSuppressedException(e)
        } finally {
            super.tearDown()
        }
    }

    private fun action(id: String): AnAction = ActionManager.getInstance().getAction(id) ?: throw AssertionError("No action $id")

    private fun event(action: AnAction, project: Project?, file: VirtualFile? = null, place: String = ActionPlaces.EDITOR_POPUP): AnActionEvent {
        val context = SimpleDataContext.builder()
            .add(CommonDataKeys.PROJECT, project)
            .add(CommonDataKeys.VIRTUAL_FILE, file)
            .build()
        return AnActionEvent(null, context, place, action.templatePresentation.clone(), ActionManager.getInstance(), 0, false, false)
    }

    private fun updated(id: String, project: Project?, file: VirtualFile? = null): AnActionEvent =
        action(id).let { action -> event(action, project, file).also { action.update(it) } }

    /** Ids of the direct children of a registered group, references resolved. */
    private fun children(groupId: String): List<String> {
        val manager = ActionManager.getInstance()
        val children = when (val group = action(groupId)) {
            is DefaultActionGroup -> group.getChildActionsOrStubs().toList()
            is ActionGroup -> group.getChildren(null).toList()
            else -> throw AssertionError("$groupId is not a group")
        }
        return children.mapNotNull { manager.getId(it) }
    }

    fun testActionsAreInTheToolsMenuAndTheNewMenu() {
        assertTrue(ExtrasActionIds.VIEW_DOCUMENT in children("AutoJs6.ExtrasActions"))
        assertTrue(ExtrasActionIds.NEW_SCRIPT_FILE in children("AutoJs6.ExtrasActions"))
        assertTrue(ExtrasActionIds.SELECT_DEVICE in children("AutoJs6.ExtrasActions"))
        assertTrue("AutoJs6.ExtrasActions" in children("AutoJs6.ToolsMenu"))
        assertTrue("AutoJs6.NewFileActions" in children("NewGroup"))
        assertEquals(listOf(ExtrasActionIds.NEW_SCRIPT_FILE), children("AutoJs6.NewFileActions"))
        assertTrue("AutoJs6.EditorToolbar" in children("EditorContextBarMenu"))
    }

    fun testAvailability() {
        assertTrue(updated(ExtrasActionIds.VIEW_DOCUMENT, null).presentation.isEnabledAndVisible)
        assertTrue(updated(ExtrasActionIds.NEW_SCRIPT_FILE, project).presentation.isEnabled)
        assertFalse(updated(ExtrasActionIds.NEW_SCRIPT_FILE, null).presentation.isEnabled)
        assertTrue(updated(ExtrasActionIds.SELECT_DEVICE, project).presentation.isEnabled)
        assertFalse(updated(ExtrasActionIds.SELECT_DEVICE, null).presentation.isEnabled)
    }

    fun testViewDocumentOpensTheDocumentationSite() {
        val opened = ArrayList<String>()
        ViewDocumentAction.browser = { opened += it }
        val action = action(ExtrasActionIds.VIEW_DOCUMENT)
        action.actionPerformed(event(action, project))
        assertEquals(listOf("https://docs.autojs6.com/"), opened)
    }

    fun testNewScriptFileCreatesAndOpensAJavaScriptScratchFile() {
        val action = action(ExtrasActionIds.NEW_SCRIPT_FILE)
        action.actionPerformed(event(action, project))
        val first = FileEditorManager.getInstance(project).selectedFiles.single()
        action.actionPerformed(event(action, project))
        val second = FileEditorManager.getInstance(project).selectedFiles.single()
        try {
            for (file in listOf(first, second)) {
                assertTrue(file.path, ScratchUtil.isScratch(file))
                assertEquals("js", file.extension)
                assertTrue(file.name, file.name.startsWith("autojs6"))
                assertEquals("", String(file.contentsToByteArray(), Charsets.UTF_8))
            }
            assertFalse("a new file every time", first == second)
        } finally {
            FileEditorManager.getInstance(project).closeFile(first)
            FileEditorManager.getInstance(project).closeFile(second)
            WriteAction.run<Exception> {
                first.delete(this)
                second.delete(this)
            }
        }
    }

    fun testEditorToolbarAppliesToScriptsAndAutoJs6ProjectConfigsOnly() {
        val script = myFixture.addFileToProject("main.js", "toast(1)").virtualFile
        val config = myFixture.addFileToProject("app/project.json", """{"name": "app", "main": "main.js"}""").virtualFile
        val otherConfig = myFixture.addFileToProject("nx/project.json", """{"targets": {}}""").virtualFile
        val readme = myFixture.addFileToProject("README.md", "# readme").virtualFile

        assertTrue(updated("AutoJs6.EditorToolbar", project, script).presentation.isVisible)
        assertTrue(updated("AutoJs6.EditorToolbar", project, config).presentation.isVisible)
        assertFalse(updated("AutoJs6.EditorToolbar", project, otherConfig).presentation.isVisible)
        assertFalse(updated("AutoJs6.EditorToolbar", project, readme).presentation.isVisible)
        assertFalse(updated("AutoJs6.EditorToolbar", null, script).presentation.isVisible)
    }

    /** The eight buttons of the extension's title bar, in its order; project buttons only once P4 registers them. */
    fun testEditorToolbarButtons() {
        assertEquals(8, EditorToolbarGroup.BUTTONS.size)
        val group = action("AutoJs6.EditorToolbar") as ActionGroup
        val manager = ActionManager.getInstance()
        val ids = group.getChildren(null).map { manager.getId(it) ?: throw AssertionError("unregistered button $it") }
        assertEquals(EditorToolbarGroup.BUTTONS.filter { manager.getAction(it) != null }, ids)
        for (id in EditorToolbarGroup.BUTTONS - ExtrasActionIds.PROJECT_ACTIONS.toSet()) {
            assertTrue("$id is not registered", id in ids)
        }
        for (id in ids) {
            assertNotNull("$id has no icon for the toolbar", manager.getAction(id)!!.templatePresentation.icon)
        }
    }

    /**
     * Appendix A, F11: view online documentation, new file, title bar buttons, context menus and shortcuts all map to
     * actions (the shortcuts are checked by [ShortcutsTest]).
     */
    fun testAppendixAF11RowMapsToActions() {
        val f11 = mapOf(
            "viewDocument" to ExtrasActionIds.VIEW_DOCUMENT,
            "newUntitledFile" to ExtrasActionIds.NEW_SCRIPT_FILE,
            "editor/title" to "AutoJs6.EditorToolbar",
            "editor/context, explorer/context" to "AutoJs6.RunPopup",
        )
        for ((feature, id) in f11) {
            assertNotNull("$feature -> $id", ActionManager.getInstance().getAction(id))
        }
        assertTrue("AutoJs6.RunPopup" in children("EditorPopupMenu"))
        assertTrue("AutoJs6.RunPopup" in children("ProjectViewPopupMenu"))
    }
}
