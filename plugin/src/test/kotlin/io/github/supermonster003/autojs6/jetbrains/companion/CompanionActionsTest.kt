package io.github.supermonster003.autojs6.jetbrains.companion

import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle.message
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Icons
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** P9.2: the file type `.aj6pack`, where the companion pack actions are, when they show and what they act on. */
class CompanionActionsTest : BasePlatformTestCase() {

    private lateinit var root: Path
    private lateinit var cli: FakeCli
    private lateinit var service: CompanionService
    private var chosen: Path? = null

    override fun setUp() {
        super.setUp()
        root = Files.createTempDirectory("aj6-companion-actions")
        cli = FakeCli(Files.createDirectories(root.resolve("cli")))
        cli.respond("inspect", stdout = CompanionSamples.inspectPass)
        service = CompanionService.getInstance(project)
        service.background = false
        service.resolver = { cli.resolved() }
        service.ui = object : CompanionService.Ui by CompanionDialogs(project) {
            override fun choosePack(): Path? = chosen
        }
    }

    override fun tearDown() {
        try {
            CompanionCli.getInstance().end()
            service.ui = CompanionDialogs(project)
            service.background = true
            service.resolver = { CompanionCli.getInstance().resolve() }
            FileUtil.delete(root)
        } catch (e: Throwable) {
            addSuppressedException(e)
        } finally {
            super.tearDown()
        }
    }

    private fun action(id: String): AnAction = ActionManager.getInstance().getAction(id) ?: throw AssertionError("No action $id")

    private fun children(groupId: String): List<String> {
        val manager = ActionManager.getInstance()
        val children = when (val group = action(groupId)) {
            is DefaultActionGroup -> group.getChildActionsOrStubs().toList()
            is ActionGroup -> group.getChildren(null).toList()
            else -> throw AssertionError("$groupId is not a group")
        }
        return children.mapNotNull { manager.getId(it) }
    }

    private fun local(name: String): VirtualFile {
        val path = if (name.endsWith(".aj6pack", ignoreCase = true)) CompanionSamples.pack(root.resolve(name)) else root.resolve(name).also { Files.writeString(it, "x") }
        return LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path)!!
    }

    private fun event(action: AnAction, place: String, project: Project? = this.project, files: List<VirtualFile> = emptyList()): AnActionEvent {
        val context = SimpleDataContext.builder()
            .add(CommonDataKeys.PROJECT, project)
            .add(CommonDataKeys.VIRTUAL_FILE, files.firstOrNull())
            .add(CommonDataKeys.VIRTUAL_FILE_ARRAY, files.takeIf { it.isNotEmpty() }?.toTypedArray())
            .build()
        return AnActionEvent(null, context, place, action.templatePresentation.clone(), ActionManager.getInstance(), 0, false, false)
    }

    private fun updated(id: String, place: String, project: Project? = this.project, files: List<VirtualFile> = emptyList()): AnActionEvent =
        action(id).let { action -> event(action, place, project, files).also { action.update(it) } }

    fun testFileType() {
        assertSame(CompanionPackFileType, FileTypeManager.getInstance().getFileTypeByFileName("lab.aj6pack"))
        assertSame(CompanionPackFileType, local("lab.aj6pack").fileType)
        assertTrue(CompanionPackFileType.isBinary)
        assertSame(AutoJs6Icons.CompanionPack, CompanionPackFileType.icon)
        assertEquals(message("companion.filetype.description"), CompanionPackFileType.description)
        assertTrue(CompanionPackFileType.matches(local("UPPER.AJ6PACK")))
        assertFalse(CompanionPackFileType.matches(local("main.js")))
        assertFalse(CompanionPackFileType.matches(null))
    }

    fun testActionsAreInTheMenus() {
        assertEquals(listOf(INSPECT, DEPLOY, MAKE), children("AutoJs6.CompanionTools"))
        assertEquals(listOf(INSPECT, DEPLOY), children("AutoJs6.CompanionPopup"))
        val tools = children("AutoJs6.ToolsMenu")
        assertTrue(tools.indexOf("AutoJs6.CompanionTools") in 0 until tools.indexOf("AutoJs6.ExtrasActions"))
        assertTrue("AutoJs6.CompanionPopup" in children("ProjectViewPopupMenu"))
        assertTrue("AutoJs6.CompanionPopup" in children("EditorTabPopupMenu"))
        assertTrue(action(INSPECT) is CompanionInspectAction)
        assertTrue(action(DEPLOY) is CompanionDeployAction)
        assertTrue(action(MAKE) is CompanionMakeAction)
    }

    /** Context menus: only for one local `.aj6pack`; the short texts in the submenus, the full ones elsewhere. */
    fun testAvailability() {
        val pack = local("lab.aj6pack")
        val script = local("main.js")
        val popup = ActionPlaces.PROJECT_VIEW_POPUP
        val inspect = updated(INSPECT, popup, files = listOf(pack)).presentation
        assertTrue(inspect.isEnabledAndVisible)
        assertEquals(message("companion.action.inspect.short"), inspect.text)
        assertTrue(updated(DEPLOY, ActionPlaces.EDITOR_TAB_POPUP, files = listOf(pack)).presentation.isEnabledAndVisible)
        assertFalse(updated(INSPECT, popup, files = listOf(script)).presentation.isVisible)
        assertFalse(updated(INSPECT, popup, files = listOf(pack, local("other.aj6pack"))).presentation.isVisible)
        assertFalse(updated(MAKE, popup, files = listOf(pack)).presentation.isVisible)
        assertFalse(updated(INSPECT, popup, project = null, files = listOf(pack)).presentation.isVisible)
        // Tools menu: every action, with the short texts; Find Action: the full titles.
        val make = updated(MAKE, ActionPlaces.MAIN_MENU).presentation
        assertTrue(make.isEnabledAndVisible)
        assertEquals(message("companion.action.make.short"), make.text)
        val search = updated(DEPLOY, ActionPlaces.ACTION_SEARCH).presentation
        assertTrue(search.isEnabledAndVisible)
        assertEquals(message("action.AutoJs6.Companion.Deploy.text"), search.text)

        val group = action("AutoJs6.CompanionPopup")
        assertTrue(event(group, popup, files = listOf(pack)).also { group.update(it) }.presentation.isVisible)
        assertFalse(event(group, popup, files = listOf(script)).also { group.update(it) }.presentation.isVisible)
        assertFalse(event(group, popup, files = emptyList()).also { group.update(it) }.presentation.isVisible)
    }

    /** A context menu acts on the clicked pack; the Tools menu chooses one first. */
    fun testWhatTheActionsActOn() {
        val pack = local("lab.aj6pack")
        val inspect = action(INSPECT)
        inspect.actionPerformed(event(inspect, ActionPlaces.PROJECT_VIEW_POPUP, files = listOf(pack)))
        assertEquals(listOf("inspect", pack.toNioPath().toString(), "--index", "--json"), cli.calls.single().args)

        val other = CompanionSamples.pack(root.resolve("chosen.aj6pack"))
        chosen = other
        inspect.actionPerformed(event(inspect, ActionPlaces.MAIN_MENU, files = listOf(pack)))
        assertEquals(other.toString(), cli.calls.last().args[1])
        chosen = null
        inspect.actionPerformed(event(inspect, ActionPlaces.MAIN_MENU))
        assertEquals(2, cli.calls.size)
        waitForSlot()
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
    }

    private fun waitForSlot() {
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
        while (CompanionCli.getInstance().isBusy && System.nanoTime() < until) Thread.sleep(20)
        assertFalse(CompanionCli.getInstance().isBusy)
    }

    private companion object {
        const val INSPECT = "AutoJs6.Companion.Inspect"
        const val DEPLOY = "AutoJs6.Companion.Deploy"
        const val MAKE = "AutoJs6.Companion.Make"
    }
}
