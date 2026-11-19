package io.github.supermonster003.autojs6.jetbrains.extras.dts

import com.intellij.navigation.ItemPresentation
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.roots.AdditionalLibraryRootsProvider
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.util.io.NioFiles
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.nio.file.Path

/**
 * P6.4 with the JavaScript plugin (the test IDE of `test` loads it): the library provider, the settings page and the
 * action are registered, and the mounted declarations reach JavaScript completion. Without the plugin see
 * [DeclarationsWithoutJavaScriptTest].
 */
class DeclarationsJsTest : BasePlatformTestCase() {

    private lateinit var storeDir: Path
    private lateinit var declarations: ProjectDeclarations

    override fun setUp() {
        super.setUp()
        storeDir = FileUtil.createTempDirectory("jb-p6-dts", null, true).toPath()
        VfsRootAccess.allowRootAccess(testRootDisposable, storeDir.toString())
        val store = DeclarationsStore(storeDir.resolve("autojs6-dts"))
        DeclarationsStore.setInstanceForTests(store)
        val tarball = DeclarationsTestTarballs.write(storeDir.resolve("test.tgz"))
        store.install(tarball, DeclarationsTestTarballs.release(tarball, "99.0.0"), DeclarationsStore.Origin.DOWNLOADED)
        declarations = ProjectDeclarations.getInstance(project)
        declarations.loadState(ProjectDeclarations.DeclarationsState())
    }

    override fun tearDown() {
        try {
            declarations.loadState(ProjectDeclarations.DeclarationsState().apply { mode = ProjectDeclarations.Mode.OFF })
            updateRoots()
            declarations.loadState(ProjectDeclarations.DeclarationsState())
            DeclarationsStore.setInstanceForTests(null)
            NioFiles.deleteRecursively(storeDir)
        } catch (e: Throwable) {
            addSuppressedException(e)
        } finally {
            super.tearDown()
        }
    }

    /** Also waits for a check that a new `project.json` started, so that its roots change is not missed. */
    private fun updateRoots() {
        declarations.waitForChecks()
        declarations.recheck()
        declarations.waitForChecks()
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
        IndexingTestUtil.waitUntilIndexesAreReady(project)
    }

    private fun libraries(): List<String?> =
        DeclarationsLibraryProvider().getAdditionalProjectLibraries(project).map { (it as ItemPresentation).presentableText }

    fun testRegisteredWithJavaScriptSupport() {
        assertTrue(AdditionalLibraryRootsProvider.EP_NAME.extensionList.any { it is DeclarationsLibraryProvider })
        val manager = ActionManager.getInstance()
        assertNotNull(manager.getAction("AutoJs6.ToggleProjectDeclarations"))
        val group = manager.getAction("AutoJs6.ExtrasActions") as DefaultActionGroup
        assertTrue(group.getChildActionsOrStubs().any { manager.getId(it) == "AutoJs6.ToggleProjectDeclarations" })
        val ids = Configurable.PROJECT_CONFIGURABLE.getExtensions(project).map { it.id }
        assertTrue(ids.toString(), "io.github.supermonster003.autojs6.jetbrains.settings.declarations" in ids)
    }

    fun testMountedDeclarationsReachCompletion() {
        updateRoots()
        assertEquals(emptyList<String?>(), libraries())
        myFixture.configureByText("before.js", "images.requestScr<caret>")
        val before = myFixture.completeBasic()
        assertEquals("images.requestScr", myFixture.editor.document.text)
        assertTrue(before.orEmpty().none { it.lookupString == "requestScreenCapture" })

        myFixture.tempDirFixture.createFile("project.json", """{"main": "main.js"}""")
        updateRoots()
        assertEquals(listOf<String?>("@sm003/autojs6-dts 99.0.0"), libraries())
        myFixture.configureByText("main.js", "images.requestScr<caret>")
        val items = myFixture.completeBasic()
        val text = myFixture.editor.document.text
        assertTrue(text, text.startsWith("images.requestScreenCapture") || items.orEmpty().any { it.lookupString == "requestScreenCapture" })

        declarations.state.mode = ProjectDeclarations.Mode.OFF
        updateRoots()
        assertEquals(emptyList<String?>(), libraries())
    }
}
