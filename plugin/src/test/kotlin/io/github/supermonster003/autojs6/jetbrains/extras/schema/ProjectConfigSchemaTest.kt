package io.github.supermonster003.autojs6.jetbrains.extras.schema

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.Disposable
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.extensions.PluginId
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.jetbrains.jsonSchema.ide.JsonSchemaService
import com.jetbrains.jsonSchema.impl.inspections.JsonSchemaComplianceInspection
import io.github.supermonster003.autojs6.jetbrains.TextConventions
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.withSettings
import io.github.supermonster003.autojs6.jetbrains.settings.AutoJs6Settings
import java.io.File
import java.util.Locale

/** P6.5 (T19): which files get the project.json schema, the checks it adds, and its two languages. */
class ProjectConfigSchemaTest : BasePlatformTestCase() {

    private val valid = """{"name": "demo", "main": "main.js", "versionCode": 2, "launchConfig": {"logsVisible": true}, "custom": 1}"""

    override fun setUp() {
        super.setUp()
        allowPluginJar(testRootDisposable)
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

    private fun schemasOf(file: VirtualFile): List<String> =
        JsonSchemaService.Impl.get(project).getSchemaFilesForFile(file).map { it.name }.filter { it.startsWith("autojs6-project") }

    fun testOnlyAutoJs6ProjectConfigsGetTheSchema() {
        val config = myFixture.tempDirFixture.createFile("project.json", valid)
        val notAProject = myFixture.tempDirFixture.createFile("other/project.json", """{"foo": 1}""")
        val packageJson = myFixture.tempDirFixture.createFile("package.json", valid)
        assertEquals(1, schemasOf(config).size)
        assertEquals(emptyList<String>(), schemasOf(notAProject))
        assertEquals(emptyList<String>(), schemasOf(packageJson))
    }

    fun testWrongValuesAreReported() {
        myFixture.enableInspections(JsonSchemaComplianceInspection::class.java)
        myFixture.configureByText("project.json", """{"name": "demo", "main": "main.js", "versionCode": "abc", "launchConfig": {"logsVisible": 1}}""")
        assertEquals(listOf("\"abc\"", "1"), reported())
        WriteCommandAction.runWriteCommandAction(project) { myFixture.editor.document.setText(valid) }
        assertEquals(emptyList<String>(), reported())
    }

    private fun reported(): List<String> = myFixture.doHighlighting()
        .filter { it.severity >= HighlightSeverity.WEAK_WARNING && it.description != null }
        .sortedBy { it.startOffset }
        .map { myFixture.editor.document.getText(TextRange(it.startOffset, it.endOffset)) }

    fun testDescriptionsFollowThePluginLanguage() {
        assertEquals(ProjectConfigSchemaProvider.ENGLISH, ProjectConfigSchemaProvider.resourcePath(Locale.ROOT))
        assertEquals(ProjectConfigSchemaProvider.ENGLISH, ProjectConfigSchemaProvider.resourcePath(Locale.TRADITIONAL_CHINESE))
        assertEquals(ProjectConfigSchemaProvider.SIMPLIFIED_CHINESE, ProjectConfigSchemaProvider.resourcePath(Locale.SIMPLIFIED_CHINESE))
        assertEquals(ProjectConfigSchemaProvider.SIMPLIFIED_CHINESE, ProjectConfigSchemaProvider.resourcePath(Locale.forLanguageTag("zh-Hans-CN")))

        val config = myFixture.tempDirFixture.createFile("project.json", valid)
        val settings = AutoJs6Settings.getInstance()
        withSettings({ language = AutoJs6Settings.LANGUAGE_EN }) {
            JsonSchemaService.Impl.get(project).reset()
            assertEquals(listOf("autojs6-project.schema.json"), schemasOf(config))
            val before = AutoJs6Settings.SettingsState().apply { copyFrom(settings.state) }
            settings.state.language = AutoJs6Settings.LANGUAGE_ZH_CN
            settings.fireChanged(before)
            assertEquals(listOf("autojs6-project.schema.zh_CN.json"), schemasOf(config))
            assertEquals("AutoJs6 项目配置", ProjectConfigSchemaProvider.getPresentableName())
        }
    }

    fun testBothLanguagesDescribeTheSameSchema() {
        val schemas = File(TextConventions.resourcesDir, "schemas")
        val english = JsonParser.parseString(schemas.resolve("autojs6-project.schema.json").readText()).asJsonObject
        val chinese = JsonParser.parseString(schemas.resolve("autojs6-project.schema.zh_CN.json").readText()).asJsonObject
        assertEquals("http://json-schema.org/draft-07/schema#", english.get("\$schema").asString)
        // Each language has its own id, so the IDE does not take one file for the other.
        assertEquals("https://docs.autojs6.com/schemas/project.json", english.remove("\$id").asString)
        assertEquals("https://docs.autojs6.com/schemas/project.zh_CN.json", chinese.remove("\$id").asString)
        assertEquals(withoutTexts(english), withoutTexts(chinese))
        val englishTexts = texts(english)
        val chineseTexts = texts(chinese)
        assertEquals(englishTexts.size, chineseTexts.size)
        // Every field of api/projectConfig.md has a description (95 texts when written); guards against an emptied schema.
        assertTrue(englishTexts.size.toString(), englishTexts.size >= 90)
        for (text in englishTexts) assertTrue(text, text.isNotBlank() && text.none { it.code in 0x4E00..0x9FFF })
        for (text in chineseTexts) assertTrue(text, text.isNotBlank())
        for (text in englishTexts + chineseTexts) assertEquals(text, emptyList<String>(), TextConventions.nonAsciiPunctuation(text))
        assertTrue(chineseTexts.count { text -> text.any { it.code in 0x4E00..0x9FFF } } > chineseTexts.size * 9 / 10)
    }

    private fun withoutTexts(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonObject().also { copy ->
            for ((key, value) in element.entrySet()) {
                if (!((key == "description" || key == "title") && value.isJsonPrimitive)) copy.add(key, withoutTexts(value))
            }
        }
        is JsonArray -> JsonArray().also { copy -> element.forEach { copy.add(withoutTexts(it)) } }
        else -> element
    }

    private fun texts(element: JsonElement): List<String> = when (element) {
        is JsonObject -> element.entrySet().flatMap { (key, value) ->
            if ((key == "description" || key == "title") && value.isJsonPrimitive) listOf(value.asString) else texts(value)
        }
        is JsonArray -> element.flatMap { texts(it) }
        else -> emptyList()
    }

    companion object {
        /**
         * The test IDE reads the plugin from its sandbox, outside the roots that tests may read through the VFS; so does
         * LSP4IJ (3-Probe P9.2), whose JSON schemas the schema service lists as well.
         */
        fun allowPluginJar(disposable: Disposable) {
            for (id in listOf("io.github.supermonster003.autojs6.jetbrains", "com.redhat.devtools.lsp4ij")) {
                val plugin = PluginManagerCore.getPlugin(PluginId.getId(id)) ?: continue
                VfsRootAccess.allowRootAccess(disposable, plugin.pluginPath.toString())
            }
        }
    }
}
