package io.github.supermonster003.autojs6.jetbrains.extras.dts

import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.extensions.PluginId
import com.intellij.openapi.roots.AdditionalLibraryRootsProvider
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.jetbrains.jsonSchema.ide.JsonSchemaService
import io.github.supermonster003.autojs6.jetbrains.extras.schema.ProjectConfigSchemaTest

/**
 * T3, P6.4, P6.5 in an IDE without JavaScript support (task `testWithoutJavaScript`, the JavaScript plugin disabled):
 * the plugin loads, nothing of the declaration mounting is registered, and the project.json schema still applies.
 */
class DeclarationsWithoutJavaScriptTest : BasePlatformTestCase() {

    override fun setUp() {
        super.setUp()
        ProjectConfigSchemaTest.allowPluginJar(testRootDisposable)
    }

    override fun tearDown() {
        try {
            JsonSchemaService.Impl.get(project).reset()
        } catch (e: Throwable) {
            addSuppressedException(e)
        } finally {
            super.tearDown()
        }
    }

    fun testThePluginLoadsWithoutTheDeclarationMounting() {
        assertFalse("JavaScript is disabled in this test IDE", PluginManagerCore.getPlugin(PluginId.getId("JavaScript"))?.isEnabled == true)
        assertTrue(PluginManagerCore.getPlugin(PluginId.getId("io.github.supermonster003.autojs6.jetbrains"))!!.isEnabled)
        assertNotNull(ActionManager.getInstance().getAction("AutoJs6.ExtrasActions"))

        assertNull(ActionManager.getInstance().getAction("AutoJs6.ToggleProjectDeclarations"))
        // By name: the provider class implements an interface of the JavaScript plugin and cannot be loaded here.
        val provider = "io.github.supermonster003.autojs6.jetbrains.extras.dts.DeclarationsLibraryProvider"
        assertFalse(AdditionalLibraryRootsProvider.EP_NAME.extensionList.any { it.javaClass.name == provider })
    }

    fun testTheProjectConfigSchemaDoesNotNeedJavaScript() {
        val config = myFixture.tempDirFixture.createFile("project.json", """{"name": "demo", "main": "main.js"}""")
        val schemas = JsonSchemaService.Impl.get(project).getSchemaFilesForFile(config).map { it.name }
        assertTrue(schemas.toString(), schemas.any { it.startsWith("autojs6-project.schema") })
    }
}
