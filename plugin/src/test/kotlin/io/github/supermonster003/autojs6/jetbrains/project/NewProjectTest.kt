package io.github.supermonster003.autojs6.jetbrains.project

import com.google.gson.JsonParser
import com.intellij.notification.Notification
import com.intellij.notification.Notifications
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList

/**
 * New AutoJs6 projects (P4.2, T23): the template copy, existing files, the folder question, the action with a preset
 * folder, the generator of the New Project dialogs and the hint about declaration files.
 */
class NewProjectTest : BasePlatformTestCase() {

    private val tempDirs = ArrayList<Path>()

    private val notifications: MutableList<Notification> = CopyOnWriteArrayList()

    private val opened = ArrayList<Path>()

    private val asked = ArrayList<Path>()

    private var answer = true

    private lateinit var savedConfirm: (com.intellij.openapi.project.Project?, Path) -> Boolean

    private lateinit var savedOpen: (com.intellij.openapi.project.Project?, Path) -> Unit

    private lateinit var savedWhenOpened: (com.intellij.openapi.project.Project, () -> Unit) -> Unit

    override fun setUp() {
        super.setUp()
        savedConfirm = NewProjects.confirmNonEmpty
        savedOpen = NewProjects.openProject
        savedWhenOpened = NewProjects.whenOpened
        // The light test project never passes its startup activities.
        NewProjects.whenOpened = { _, action -> action() }
        NewProjects.confirmNonEmpty = { _, dir -> asked.add(dir); answer }
        NewProjects.openProject = { _, dir -> opened.add(dir) }
        project.messageBus.connect(testRootDisposable).subscribe(Notifications.TOPIC, object : Notifications {
            override fun notify(notification: Notification) {
                notifications += notification
            }
        })
    }

    override fun tearDown() {
        try {
            NewProjects.confirmNonEmpty = savedConfirm
            NewProjects.openProject = savedOpen
            NewProjects.whenOpened = savedWhenOpened
            FileEditorManager.getInstance(project).openFiles.forEach { FileEditorManager.getInstance(project).closeFile(it) }
            tempDirs.forEach { it.toFile().deleteRecursively() }
        } catch (e: Throwable) {
            addSuppressedException(e)
        } finally {
            super.tearDown()
        }
    }

    private fun tempDir(): Path = Files.createTempDirectory("autojs6-new-project").toRealPath().also { tempDirs.add(it) }

    private fun resource(relative: String): String =
        javaClass.getResourceAsStream("/projectTemplate/$relative")!!.use { String(it.readAllBytes(), StandardCharsets.UTF_8) }

    private fun read(dir: Path, relative: String): String = Files.readString(dir.resolve(relative))

    private fun config(dir: Path) = JsonParser.parseString(read(dir, "project.json")).asJsonObject

    fun testTemplateIsCopiedIntoANewFolder() {
        val dir = tempDir().resolve("My Demo")
        val result = NewProjects.create(project, dir)!!
        assertEquals(ProjectTemplate.FILES, result.created)
        assertEquals(emptyList<String>(), result.kept)
        // A new folder: nothing to ask; outside this project: opened as a project of its own.
        assertEquals(emptyList<Path>(), asked)
        assertEquals(listOf(dir), opened)

        // The files are the template's, only the placeholders of project.json are filled in.
        for (relative in ProjectTemplate.FILES - "project.json") assertEquals(relative, resource(relative), read(dir, relative))
        assertTrue(resource("project.json").contains(ProjectTemplate.NAME_PLACEHOLDER))
        val config = config(dir)
        assertEquals("My Demo", config.get("name").asString)
        assertEquals("org.autojs.autojs6.my_demo", config.get("packageName").asString)
        assertFalse(read(dir, "project.json").contains("PLACEHOLDER"))

        // The result is an AutoJs6 project that can be run: main.js is there, the helper script is ignored.
        val folder = NewProjects.refresh(dir)!!
        val created = AutoJs6Projects.resolve(folder)
        assertEquals("My Demo", created.name)
        assertEquals(folder.findChild("main.js"), created.mainFile())
        assertTrue(created.includes(folder.findFileByRelativePath("modules/autojs-utils.js")!!))
        assertFalse(created.includes(folder.findFileByRelativePath(".internal/create-dts-link.mjs")!!))
    }

    fun testFolderWithFilesIsAskedAboutAndKept() {
        val dir = tempDir().resolve("existing")
        Files.createDirectories(dir)
        Files.writeString(dir.resolve("main.js"), "toast('mine')")
        Files.writeString(dir.resolve("notes.txt"), "keep")

        answer = false
        assertNull(NewProjects.create(project, dir))
        assertEquals(listOf(dir), asked)
        assertFalse(Files.exists(dir.resolve("project.json")))
        assertEquals(emptyList<Path>(), opened)

        answer = true
        val result = NewProjects.create(project, dir)!!
        assertEquals(listOf(dir, dir), asked)
        assertEquals(listOf("main.js"), result.kept)
        assertEquals(ProjectTemplate.FILES - "main.js", result.created)
        assertEquals("toast('mine')", read(dir, "main.js"))
        assertEquals("keep", read(dir, "notes.txt"))
        assertEquals(listOf(dir), opened)

        // A second time adds nothing.
        val again = ProjectTemplate.create(dir)
        assertEquals(emptyList<String>(), again.created)
        assertEquals(ProjectTemplate.FILES, again.kept)
    }

    fun testActionWithAPresetFolder() {
        val dir = tempDir().resolve("from-action")
        val action = ActionManager.getInstance().getAction("AutoJs6.NewProject")
        assertInstanceOf(action, NewProjectAction::class.java)
        val context = SimpleDataContext.builder()
            .add(CommonDataKeys.PROJECT, project)
            .add(NewProjectAction.TARGET_DIR, dir)
            .build()
        val event = TestActionEvent.createTestEvent(action, context)
        action.update(event)
        assertTrue(event.presentation.isEnabledAndVisible)
        action.actionPerformed(event)
        assertTrue(Files.isRegularFile(dir.resolve("main.js")))
        assertEquals("from_action", config(dir).get("packageName").asString.removePrefix("org.autojs.autojs6."))
        assertEquals(listOf(dir), opened)
    }

    fun testGeneratorFillsTheProjectFolderAndShowsTheHint() {
        val dir = tempDir().resolve("Generated")
        Files.createDirectories(dir.resolve(".idea"))
        val baseDir = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(dir)!!
        val generator = AutoJs6ProjectGenerator()
        assertEquals("AutoJs6", generator.id)
        assertEquals("AutoJs6", AutoJs6NewProjectWizard().name)
        assertNotNull(generator.createPeer().component)
        generator.generateProject(project, baseDir, Unit, module)
        assertTrue(ProjectTemplate.FILES.all { Files.isRegularFile(dir.resolve(it)) })
        // The dialog opened the project already: no second project, no question about the .idea folder.
        assertEquals(emptyList<Path>(), opened)
        assertEquals(emptyList<Path>(), asked)

        val title = AutoJs6Bundle.message("project.new.created.title", "Generated")
        waitUntil("the hint about declaration files") { notifications.any { it.title == title } }
        val hint = notifications.first { it.title == title }
        assertEquals(AutoJs6Bundle.message("project.new.created.declarations"), hint.content)
        assertEquals(1, hint.actions.size)
        waitUntil("main.js in an editor") { FileEditorManager.getInstance(project).openFiles.any { it.name == "main.js" && it.parent == baseDir } }
    }

    fun testPackageSuffix() {
        assertEquals("my_demo", ProjectTemplate.packageSuffix("My Demo"))
        assertEquals("demo", ProjectTemplate.packageSuffix("demo-项目"))
        // No pinyin (Q82 = A): a name without ASCII letters or digits gets the default.
        assertEquals("app", ProjectTemplate.packageSuffix("我的脚本"))
        assertEquals("app", ProjectTemplate.packageSuffix(""))
        assertEquals("app_3d_print", ProjectTemplate.packageSuffix("3D Print"))
        assertEquals("a_b_c", ProjectTemplate.packageSuffix("__a.b--c__"))
        assertEquals("n_code", ProjectTemplate.packageSuffix("Ünïcode"))
    }

    fun testNameIsEscapedInProjectJson() {
        val dir = tempDir().resolve("quoted")
        val name = "say \"hi\" \\ <b> & 'x'"
        ProjectTemplate.create(dir, name)
        assertEquals(name, config(dir).get("name").asString)
    }
}
