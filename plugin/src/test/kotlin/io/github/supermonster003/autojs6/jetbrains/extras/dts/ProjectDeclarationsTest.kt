package io.github.supermonster003.autojs6.jetbrains.extras.dts

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.util.io.NioFiles
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.withSettings
import io.github.supermonster003.autojs6.jetbrains.extras.dts.ProjectDeclarations.Mode
import io.github.supermonster003.autojs6.jetbrains.extras.dts.ProjectDeclarations.Reason
import io.github.supermonster003.autojs6.jetbrains.extras.dts.ProjectDeclarations.Source
import io.github.supermonster003.autojs6.jetbrains.settings.AutoJs6Settings
import java.nio.file.Files
import java.nio.file.Path

/**
 * P6.4 (D9, D17, T18): when a project's declarations are mounted and from where, the per-project choice and the
 * settings texts. Registration with and without the JavaScript plugin: [DeclarationsJsTest] and
 * [DeclarationsWithoutJavaScriptTest].
 */
class ProjectDeclarationsTest : BasePlatformTestCase() {

    private lateinit var storeDir: Path
    private lateinit var store: DeclarationsStore
    private lateinit var declarations: ProjectDeclarations

    override fun setUp() {
        super.setUp()
        storeDir = FileUtil.createTempDirectory("jb-p6-dts", null, true).toPath()
        VfsRootAccess.allowRootAccess(testRootDisposable, storeDir.toString())
        store = DeclarationsStore(storeDir.resolve("autojs6-dts"))
        DeclarationsStore.setInstanceForTests(store)
        declarations = ProjectDeclarations.getInstance(project)
        declarations.loadState(ProjectDeclarations.DeclarationsState())
    }

    override fun tearDown() {
        try {
            declarations.waitForChecks()
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
            declarations.loadState(ProjectDeclarations.DeclarationsState())
            DeclarationsStore.setInstanceForTests(null)
            NioFiles.deleteRecursively(storeDir)
        } catch (e: Throwable) {
            addSuppressedException(e)
        } finally {
            super.tearDown()
        }
    }

    private fun autoJs6Project() = myFixture.tempDirFixture.createFile("project.json", """{"main": "main.js"}""")

    private fun installCopy(version: String = "99.0.0"): DeclarationsStore.Copy {
        val tarball = DeclarationsTestTarballs.write(storeDir.resolve("test.tgz"))
        return store.install(tarball, DeclarationsTestTarballs.release(tarball, version), DeclarationsStore.Origin.DOWNLOADED)
    }

    fun testByDefaultOnlyAutoJs6ProjectsAreMounted() {
        assertEquals(Mode.AUTO, declarations.mode)
        assertFalse(declarations.isAutoJs6Project())
        assertEquals(Source.NotMounted(Reason.NOT_AUTOJS6), declarations.source())
        assertFalse(declarations.isMounted())
        assertNull(declarations.libraryRoot())

        autoJs6Project()
        assertTrue(declarations.isAutoJs6Project())
        assertEquals(Source.Pending, declarations.source())
        assertTrue(declarations.isMounted())
        assertNull(declarations.libraryRoot())

        val copy = installCopy()
        assertEquals(Source.PluginCopy(copy), declarations.source())
        declarations.recheck()
        val (root, mounted) = declarations.libraryRoot() ?: throw AssertionError("no library root")
        assertEquals(copy, mounted)
        assertTrue(root.path, Files.isSameFile(copy.root, root.toNioPath()))
    }

    fun testTheProjectChoiceAndTheSettingsSwitch() {
        val copy = installCopy()
        declarations.state.mode = Mode.ON
        assertEquals(Source.PluginCopy(copy), declarations.source())
        declarations.state.mode = Mode.OFF
        assertEquals(Source.NotMounted(Reason.OFF), declarations.source())
        autoJs6Project()
        assertEquals(Source.NotMounted(Reason.OFF), declarations.source())
        declarations.state.mode = Mode.AUTO
        assertEquals(Source.PluginCopy(copy), declarations.source())
        withSettings({ mountDeclarations = false }) {
            assertEquals(Source.NotMounted(Reason.DISABLED), declarations.source())
            declarations.state.mode = Mode.ON
            assertEquals(Source.NotMounted(Reason.DISABLED), declarations.source())
            assertNull(declarations.libraryRoot())
        }
        assertEquals(Source.PluginCopy(copy), declarations.source())
    }

    fun testTheProjectsOwnCopyComesFirst() {
        installCopy()
        autoJs6Project()
        myFixture.tempDirFixture.createFile("node_modules/@sm003/autojs6-dts/package.json", """{"name": "@sm003/autojs6-dts", "version": "4.90.0"}""")
        val source = declarations.source() as? Source.ProjectCopy ?: throw AssertionError(declarations.source().toString())
        assertEquals("4.90.0", source.version)
        assertTrue(source.dir.path, source.dir.path.endsWith(DeclarationsPackage.NODE_MODULES_PATH))
        assertNull("the project indexes its own copy", declarations.libraryRoot())
    }

    fun testTheBundledPackageIsUnpackedOnlyWhenAProjectNeedsIt() {
        declarations.prepare()
        assertNull(store.current())

        autoJs6Project()
        assertEquals(Source.Pending, declarations.source())
        declarations.prepare()
        val source = declarations.source() as? Source.PluginCopy ?: throw AssertionError(declarations.source().toString())
        assertEquals(store.bundled!!.version, source.copy.version)
        assertEquals(DeclarationsStore.Origin.BUNDLED, source.copy.origin)
        assertNotNull(declarations.libraryRoot())
    }

    fun testTheToggleSwitchesBetweenTheDefaultAndTheOtherChoice() {
        assertEquals(Mode.AUTO, ToggleProjectDeclarationsAction.modeFor(mounted = true, autoJs6Project = true))
        assertEquals(Mode.ON, ToggleProjectDeclarationsAction.modeFor(mounted = true, autoJs6Project = false))
        assertEquals(Mode.OFF, ToggleProjectDeclarationsAction.modeFor(mounted = false, autoJs6Project = true))
        assertEquals(Mode.AUTO, ToggleProjectDeclarationsAction.modeFor(mounted = false, autoJs6Project = false))

        installCopy()
        val action = ToggleProjectDeclarationsAction()
        assertFalse(action.isSelected(event(action)))
        action.setSelected(event(action), true)
        assertEquals(Mode.ON, declarations.mode)
        assertTrue(action.isSelected(event(action)))
        action.setSelected(event(action), false)
        assertEquals(Mode.AUTO, declarations.mode)

        autoJs6Project()
        assertTrue(action.isSelected(event(action)))
        action.setSelected(event(action), false)
        assertEquals(Mode.OFF, declarations.mode)
        assertFalse(action.isSelected(event(action)))
        action.setSelected(event(action), true)
        assertEquals(Mode.AUTO, declarations.mode)
        declarations.waitForChecks()

        val enabled = event(action).also { action.update(it) }
        assertTrue(enabled.presentation.isEnabledAndVisible)
        withSettings({ mountDeclarations = false }) {
            val disabled = event(action).also { action.update(it) }
            assertTrue(disabled.presentation.isVisible)
            assertFalse(disabled.presentation.isEnabled)
            assertEquals(AutoJs6Bundle.message("extras.dts.toggle.disabled"), disabled.presentation.description)
        }
        val withoutProject = event(action, withProject = false).also { action.update(it) }
        assertFalse(withoutProject.presentation.isVisible)
    }

    fun testSettingsTexts() {
        withSettings({ language = AutoJs6Settings.LANGUAGE_EN }) {
            val texts = listOf(
                DeclarationsConfigurable.sourceText(Source.NotMounted(Reason.DISABLED)),
                DeclarationsConfigurable.sourceText(Source.NotMounted(Reason.OFF)),
                DeclarationsConfigurable.sourceText(Source.NotMounted(Reason.NOT_AUTOJS6)),
                DeclarationsConfigurable.sourceText(Source.Pending),
            )
            assertEquals(texts.toString(), texts.size, texts.toSet().size)
            texts.forEach { assertTrue(it, it.isNotBlank()) }
            assertEquals(3, Mode.entries.map { DeclarationsConfigurable.modeLabel(it) }.toSet().size)
            val bundled = store.bundled!!.version
            assertTrue(DeclarationsConfigurable.pluginCopyText(store).contains(bundled))

            val tarball = DeclarationsTestTarballs.write(storeDir.resolve("test.tgz"))
            val bundledCopy = store.install(tarball, DeclarationsTestTarballs.release(tarball, bundled), DeclarationsStore.Origin.BUNDLED)
            assertTrue(DeclarationsConfigurable.sourceText(Source.PluginCopy(bundledCopy)).contains(bundled))
            val bundledText = DeclarationsConfigurable.pluginCopyText(store)
            assertTrue(bundledText, bundledText.contains(bundled))
            installCopy("99.0.0")
            val downloadedText = DeclarationsConfigurable.pluginCopyText(store)
            assertTrue(downloadedText, downloadedText.contains("99.0.0") && downloadedText.contains(bundled))
            assertFalse(downloadedText == bundledText)

            val dir = myFixture.tempDirFixture.findOrCreateDir("node_modules/@sm003/autojs6-dts")
            assertTrue(DeclarationsConfigurable.sourceText(Source.ProjectCopy(dir, "4.90.0")).contains("4.90.0"))
        }
    }

    private fun event(action: ToggleProjectDeclarationsAction, withProject: Boolean = true): AnActionEvent {
        val context = SimpleDataContext.builder().add(CommonDataKeys.PROJECT, if (withProject) project else null).build()
        return AnActionEvent(null, context, ActionPlaces.MAIN_MENU, action.templatePresentation.clone(), ActionManager.getInstance(), 0, false, false)
    }
}
