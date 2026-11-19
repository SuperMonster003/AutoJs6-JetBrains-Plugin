package io.github.supermonster003.autojs6.jetbrains.run

import com.intellij.execution.PsiLocation
import com.intellij.execution.RunManager
import com.intellij.execution.actions.ConfigurationContext
import com.intellij.execution.configurations.RuntimeConfigurationError
import com.intellij.execution.configurations.RuntimeConfigurationException
import com.intellij.execution.configurations.RuntimeConfigurationWarning
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.runners.ExecutionEnvironmentBuilder
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.JDOMUtil
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.psi.PsiElement
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBRadioButton
import com.intellij.util.ui.UIUtil
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import org.jdom.Element
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.JComboBox

/**
 * P3.2 and P3.3: the two run configuration types (save and restore, checks, the editor), generating them from files and
 * `project.json` (Q66), the gutter icon, and a run through the runner with the status of each device.
 */
class RunConfigurationTest : RunTestCase() {

    private fun newConfiguration(isProject: Boolean): AutoJs6RunConfiguration {
        val type = if (isProject) AutoJs6ProjectConfigurationType.getInstance().factory else AutoJs6ScriptConfigurationType.getInstance().factory
        return type.createTemplateConfiguration(project) as AutoJs6RunConfiguration
    }

    private inline fun <reified E : RuntimeConfigurationException> assertProblem(expected: String, block: () -> Unit) {
        try {
            block()
        } catch (e: RuntimeConfigurationException) {
            assertTrue("${e.javaClass.simpleName}: ${e.message}", e is E)
            assertEquals(expected, e.message)
            return
        }
        fail("No ${E::class.java.simpleName}: $expected")
    }

    /** A script and an AutoJs6 project on disk (run configurations store local paths). */
    private class Disk(val root: Path, val script: Path, val projectDir: Path)

    private fun disk(): Disk {
        val root = tempDir()
        val script = Files.writeString(root.resolve("main.js"), "toast(1)")
        val projectDir = Files.createDirectories(root.resolve("demo"))
        Files.writeString(projectDir.resolve("project.json"), PROJECT_JSON)
        Files.writeString(projectDir.resolve("main.js"), "toast(2)")
        LocalFileSystem.getInstance().refreshAndFindFileByNioFile(root)!!.refresh(false, true)
        return Disk(root, script, projectDir)
    }

    private fun independent(path: Path): String = FileUtil.toSystemIndependentName(path.toString())

    fun testTypesAndOptionsSurviveSaveAndRestore() {
        assertEquals("AutoJs6Script", AutoJs6ScriptConfigurationType.getInstance().id)
        assertEquals("AutoJs6Project", AutoJs6ProjectConfigurationType.getInstance().id)
        assertEquals(AutoJs6Bundle.message("run.configuration.script.name"), AutoJs6ScriptConfigurationType.getInstance().displayName)
        assertEquals(AutoJs6Bundle.message("run.configuration.project.name"), AutoJs6ProjectConfigurationType.getInstance().displayName)
        assertFalse(newConfiguration(false).isProject)
        assertTrue(newConfiguration(true).isProject)
        assertEquals(TargetMode.FOLLOW, newConfiguration(false).targetMode)

        val configuration = newConfiguration(false)
        configuration.path = "  /scripts/daily/main.js "
        configuration.targetMode = TargetMode.DEVICE
        configuration.deviceId = "dev-1"
        configuration.deviceName = "Pixel 8"
        val element = Element("configuration")
        configuration.writeExternal(element)
        val restored = newConfiguration(false)
        restored.readExternal(JDOMUtil.load(JDOMUtil.writeElement(element)))
        assertEquals("/scripts/daily/main.js", restored.path)
        assertEquals(TargetMode.DEVICE, restored.targetMode)
        assertEquals("dev-1", restored.deviceId)
        assertEquals("Pixel 8", restored.deviceName)

        restored.targetMode = TargetMode.ASK
        val again = newConfiguration(false)
        again.readExternal(Element("configuration").also { restored.writeExternal(it) })
        assertEquals(TargetMode.ASK, again.targetMode)
        assertNull(newConfiguration(false).apply { path = "   " }.path)

        // New configurations do not open the Run tool window (T72).
        val manager = RunManager.getInstance(project)
        val settings = manager.createConfiguration("main.js", AutoJs6ScriptConfigurationType.getInstance().factory)
        assertFalse(settings.isActivateToolWindowBeforeRun)
        assertFalse(settings.isFocusToolWindowBeforeRun)
        assertFalse(AutoJs6RunConfiguration.anyIn(project))
        manager.addConfiguration(settings)
        try {
            assertTrue(AutoJs6RunConfiguration.anyIn(project))
        } finally {
            manager.removeConfiguration(settings)
        }
    }

    fun testChecksAndRequests() {
        val disk = disk()
        val script = newConfiguration(false)
        assertProblem<RuntimeConfigurationError>(AutoJs6Bundle.message("run.error.no.script")) { script.checkConfiguration() }
        val missing = independent(disk.root.resolve("missing.js"))
        script.path = disk.root.resolve("missing.js").toString()
        assertProblem<RuntimeConfigurationError>(AutoJs6Bundle.message("run.error.not.found", missing)) { script.checkConfiguration() }
        script.path = disk.root.toString()
        assertProblem<RuntimeConfigurationError>(AutoJs6Bundle.message("run.error.directory", independent(disk.root))) { script.checkConfiguration() }
        script.path = disk.script.toString()
        script.checkConfiguration()
        assertEquals("main.js", script.suggestedName())
        val request = script.request()
        assertTrue(request is RunRequest.Script)
        assertEquals(ScriptSources.scriptId(disk.script.toString()), request.id)
        assertEquals("main.js", request.name)

        // A specific device: required, and a warning while it is away.
        script.targetMode = TargetMode.DEVICE
        assertProblem<RuntimeConfigurationError>(AutoJs6Bundle.message("run.error.no.device")) { script.checkConfiguration() }
        script.deviceId = "away"
        script.deviceName = "Away Phone"
        assertProblem<RuntimeConfigurationWarning>(AutoJs6Bundle.message("run.warning.device.offline", "Away Phone")) { script.checkConfiguration() }

        val projectRun = newConfiguration(true)
        assertProblem<RuntimeConfigurationError>(AutoJs6Bundle.message("run.error.no.project")) { projectRun.checkConfiguration() }
        projectRun.path = disk.script.toString()
        assertProblem<RuntimeConfigurationError>(AutoJs6Bundle.message("run.error.not.directory", independent(disk.script))) { projectRun.checkConfiguration() }
        projectRun.path = disk.root.toString()
        assertProblem<RuntimeConfigurationError>(AutoJs6Bundle.message("run.error.no.project.json", independent(disk.root))) { projectRun.checkConfiguration() }
        projectRun.path = disk.projectDir.toString()
        projectRun.checkConfiguration()
        assertEquals("Demo App", projectRun.suggestedName())
        val projectRequest = projectRun.request()
        assertTrue(projectRequest is RunRequest.Project)
        assertEquals("Demo App", projectRequest.name)
        assertEquals(ScriptSources.scriptId(disk.projectDir.toString()), projectRequest.id)
    }

    fun testEditorShowsWhatFollowMeansAndKeepsAnAwayDevice() {
        val configuration = newConfiguration(false).apply {
            path = "/scripts/main.js"
            targetMode = TargetMode.DEVICE
            deviceId = "away"
            deviceName = "Away Phone"
        }
        val editor = configuration.configurationEditor as AutoJs6RunConfigurationEditor
        Disposer.register(testRootDisposable, editor)
        val component = editor.component
        editor.resetFrom(configuration)

        val radios = UIUtil.findComponentsOfType(component, JBRadioButton::class.java)
        assertEquals(
            listOf(
                AutoJs6Bundle.message("run.editor.target.follow", AutoJs6Bundle.message("run.editor.target.none")),
                AutoJs6Bundle.message("run.editor.target.device"),
                AutoJs6Bundle.message("run.editor.target.ask"),
            ),
            radios.map { it.text },
        )
        assertTrue(radios[1].isSelected)
        @Suppress("UNCHECKED_CAST")
        val combo = UIUtil.findComponentsOfType(component, JComboBox::class.java).single() as JComboBox<Any>
        assertEquals(AutoJs6Bundle.message("run.editor.device.offline", "Away Phone"), combo.selectedItem.toString())
        assertTrue(combo.isEnabled)

        val copy = newConfiguration(false)
        editor.applyTo(copy)
        assertEquals("/scripts/main.js", copy.path)
        assertEquals(TargetMode.DEVICE, copy.targetMode)
        assertEquals("away", copy.deviceId)
        assertEquals("Away Phone", copy.deviceName)

        radios[2].doClick(0)
        assertFalse(combo.isEnabled)
        editor.applyTo(copy)
        assertEquals(TargetMode.ASK, copy.targetMode)
        // The remembered device stays for a later switch back.
        assertEquals("away", copy.deviceId)
    }

    fun testConfigurationsFromContextFollowQ66() {
        val config = myFixture.addFileToProject("demo/project.json", PROJECT_JSON)
        val main = myFixture.addFileToProject("demo/sub/main.js", "toast(1)")
        val plain = myFixture.addFileToProject("plain/tool.js", "toast(2)")

        fun all(element: PsiElement) = ConfigurationContext.createEmptyContextForLocation(PsiLocation(element)).configurationsFromContext.orEmpty()
        fun fromContext(element: PsiElement): List<AutoJs6RunConfiguration> = all(element).mapNotNull { it.configuration as? AutoJs6RunConfiguration }
        fun describe(element: PsiElement) = all(element).map { "${it.configurationType.id}:${it.configuration.name}" }

        // Producers are not dumb aware: wait for indexing of the new files, or the platform skips them.
        IndexingTestUtil.waitUntilIndexesAreReady(project)

        // A script of an AutoJs6 project.
        val script = fromContext(main).single()
        // Inside the project it replaces the IDE's own configurations (Node.js and so on).
        assertEquals(describe(main).toString(), 1, all(main).size)
        assertFalse(script.isProject)
        assertEquals(main.virtualFile.path, script.path)
        assertEquals("main.js", script.name)

        // project.json and the project directory.
        for (element in listOf<PsiElement>(config, config.containingDirectory)) {
            val project = fromContext(element).single()
            assertTrue(project.isProject)
            assertEquals(config.virtualFile.parent.path, project.path)
            assertEquals("Demo App", project.name)
        }

        // A script outside AutoJs6 projects: only with AutoJs6 configurations in the project or a device connected, and
        // then first (Node.js yields to every other configuration, the platform keeps the first).
        assertEmpty(fromContext(plain))
        assertEmpty(fromContext(myFixture.addFileToProject("plain/project.json", "{\"dependencies\": {}}")))
        val manager = RunManager.getInstance(project)
        val settings = manager.createConfiguration("tool.js", AutoJs6ScriptConfigurationType.getInstance().factory)
        (settings.configuration as AutoJs6RunConfiguration).path = plain.virtualFile.path
        manager.addConfiguration(settings)
        try {
            assertEquals(describe(plain).toString(), 1, fromContext(plain).size)
            assertTrue(describe(plain).toString(), all(plain).first().configuration is AutoJs6RunConfiguration)
            // The existing configuration is found for its file.
            assertSame(settings, ConfigurationContext.createEmptyContextForLocation(PsiLocation(plain)).findExisting())
        } finally {
            manager.removeConfiguration(settings)
        }
        assertEmpty(fromContext(plain))
        withDevices { devices, port ->
            connect(fake("ctx-1", "Context Phone"), port, devices)
            assertEquals(describe(plain).toString(), 1, fromContext(plain).size)
            assertTrue(describe(plain).toString(), all(plain).first().configuration is AutoJs6RunConfiguration)
        }
    }

    fun testGutterIconOnTheFirstLine() {
        val contributor = AutoJs6RunLineMarkerContributor()
        val config = myFixture.addFileToProject("demo/project.json", PROJECT_JSON)
        val main = myFixture.addFileToProject("demo/main.js", "toast(1)")
        val plain = myFixture.addFileToProject("plain/tool.js", "toast(2)")
        val other = myFixture.addFileToProject("other/project.json", "{\"dependencies\": {}}")

        val first = config.findElementAt(0)!!
        assertNotNull(contributor.getInfo(first))
        val last = config.findElementAt(config.textLength - 1)!!
        if (last !== first) assertNull(contributor.getInfo(last))

        assertNotNull(contributor.getInfo(main.findElementAt(0)!!))
        assertNull(contributor.getInfo(plain.findElementAt(0)!!))
        assertNull(contributor.getInfo(other.findElementAt(0)!!))
    }

    fun testRunThroughTheRunnerShowsEachDevice() = withDevices { devices, port ->
        val disk = disk()
        val peer = connect(fake("cfg-1", "Lifecycle Phone", lifecycle = true) { scriptRunMillis = 200L }, port, devices)
        val oldPeer = connect(fake("cfg-2", "Old Phone"), port, devices)
        val configuration = newConfiguration(false).apply { path = disk.script.toString() }
        val executor = DefaultRunExecutor.getRunExecutorInstance()
        val environment = ExecutionEnvironmentBuilder.create(project, executor, configuration).build()
        assertTrue(environment.runner is AutoJs6ProgramRunner)

        val state = configuration.getState(executor, environment) as AutoJs6RunState
        val result = state.execute(executor, environment.runner)
        val handler = result.processHandler as AutoJs6RunProcessHandler
        val view = result.executionConsole as AutoJs6RunStatusView
        Disposer.register(testRootDisposable, view)
        assertEquals(listOf("cfg-1", "cfg-2"), handler.targets.map { it.connection.deviceId }.sorted())

        handler.startNotify()
        waitUntil("the run to end") { handler.isProcessTerminated }
        assertEquals(0, handler.exitCode)
        val byId = handler.targets.associateBy { it.connection.deviceId }
        assertEquals(AutoJs6RunProcessHandler.Status.FINISHED, byId.getValue("cfg-1").status)
        assertEquals(AutoJs6RunProcessHandler.Status.SENT, byId.getValue("cfg-2").status)
        assertEquals(ScriptSources.scriptId(disk.script.toString()), awaitCommand(peer, "run").dataObject.get("id").asString)
        assertEquals("toast(1)", awaitCommand(oldPeer, "run").dataObject.get("script").asString)
        fun labels() = UIUtil.findComponentsOfType(view.component, JBLabel::class.java).map { it.text }
        // The view refreshes on the EDT after each status change: wait for the last refresh, not just the first end.
        val finished = AutoJs6RunStatusView.statusText(byId.getValue("cfg-1"))
        waitUntil("the status view to show both ends") { labels().containsAll(listOf(AutoJs6Bundle.message("run.status.sent"), finished)) }
        assertTrue(labels().contains(AutoJs6Bundle.message("run.status.header", "main.js", 2)))
    }

    companion object {
        private const val PROJECT_JSON = "{\"name\": \"Demo App\", \"main\": \"main.js\", \"packageName\": \"org.autojs.demo\", \"versionName\": \"1.0.0\"}"
    }
}
