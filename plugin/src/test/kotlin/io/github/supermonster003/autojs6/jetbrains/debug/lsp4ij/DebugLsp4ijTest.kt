package io.github.supermonster003.autojs6.jetbrains.debug.lsp4ij

import com.intellij.execution.ExecutionException
import com.intellij.execution.RunManager
import com.intellij.execution.configurations.ConfigurationType
import com.intellij.execution.configurations.RuntimeConfigurationError
import com.intellij.execution.executors.DefaultDebugExecutor
import com.intellij.execution.runners.ExecutionEnvironmentBuilder
import com.intellij.execution.runners.ProgramRunner
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.util.Disposer
import com.intellij.ui.components.JBRadioButton
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.UIUtil
import com.redhat.devtools.lsp4ij.dap.DebugAdapterManager
import io.github.supermonster003.autojs6.devprotocol.debug.DebugConfigs
import io.github.supermonster003.autojs6.devprotocol.debug.DebugTransport
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.debug.AutoJs6DebugRunner
import io.github.supermonster003.autojs6.jetbrains.debug.AutoJs6DebugService
import io.github.supermonster003.autojs6.jetbrains.debug.DebugRequest
import io.github.supermonster003.autojs6.jetbrains.debug.DebugSettings
import io.github.supermonster003.autojs6.jetbrains.debug.DebugTestCase
import io.github.supermonster003.autojs6.jetbrains.debug.Lsp4ijSupport
import io.github.supermonster003.autojs6.jetbrains.run.AutoJs6ScriptConfigurationType
import io.github.supermonster003.autojs6.jetbrains.run.TargetMode
import org.jdom.Element
import javax.swing.JCheckBox
import javax.swing.JComponent
import javax.swing.JLabel

/**
 * The LSP4IJ side of debugging in an IDE with LSP4IJ and the JavaScript debugger (3-Probe P9.2 item 1): what
 * `autojs6-lsp4ij.xml` registers, the files whose breakpoints are sent (T156, T301 d), the generic DAP configuration
 * refused (T301 k), the `AutoJs6 Debug` configuration, and the LSP4IJ checks (T220).
 */
class DebugLsp4ijTest : DebugTestCase() {

    override fun tearDown() {
        try {
            Lsp4ijSupport.stateOverride = null
        } catch (e: Throwable) {
            addSuppressedException(e)
        } finally {
            super.tearDown()
        }
    }

    private val factory: AutoJs6DebugAdapterFactory
        get() = DebugAdapterManager.getInstance().getDebugAdapterServerById(DebugConfigs.DEBUG_TYPE)!!.factory as AutoJs6DebugAdapterFactory

    fun testTheLsp4ijPartIsRegistered() {
        assertEquals(Lsp4ijSupport.State.READY, Lsp4ijSupport.state(project))
        assertTrue(Lsp4ijSupport.bridge(project) is AutoJs6DebugBridgeImpl)
        assertTrue(ConfigurationType.CONFIGURATION_TYPE_EP.extensionList.any { it.id == AutoJs6DebugConfigurationType.ID })
        assertNotNull(factory)
        assertTrue(Lsp4ijSupport.hasJavaScriptDebugger())
        assertNotNull(lineType(DebugSessionTest.JAVASCRIPT_BREAKPOINT))
        assertFalse("JavaScript line breakpoints are used here (T222)", factory.supportsBreakpointType(lineType(DebugWithoutJavaScriptTest.DAP_BREAKPOINT)))
        val version = Lsp4ijSupport.installedVersion()
        if (version != null) assertFalse(version, Lsp4ijSupport.isOlder(version, Lsp4ijSupport.MIN_VERSION))

        val settings = RunManager.getInstance(project).createConfiguration("demo", AutoJs6ScriptConfigurationType.getInstance().configurationFactories[0])
        assertEquals(AutoJs6DebugRunner.RUNNER_ID, ProgramRunner.getRunner(DefaultDebugExecutor.EXECUTOR_ID, settings.configuration)?.runnerId)
    }

    fun testOnlyRhinoScriptsAreDebuggable() = withDevices { devices, port ->
        val names = listOf("main.js", "tool.ts", "hello.node.js", "module.mjs", "types.d.ts", "app.bun.js", "README.md")
        val files = names.associateWith { script(it, "") }
        // Q66: outside AutoJs6 projects, only with a device connected.
        assertFalse(AutoJs6DebugService.isDebuggableFile(project, files.getValue("main.js")))

        connect(fake("dbg-files", "Fake Phone"), port, devices)
        val expected = mapOf(
            "main.js" to true, "tool.ts" to true, "hello.node.js" to false, "module.mjs" to false,
            "types.d.ts" to false, "app.bun.js" to false, "README.md" to false,
        )
        for ((name, debuggable) in expected) {
            val file = files.getValue(name)
            assertEquals(name, debuggable, AutoJs6DebugService.isDebuggableFile(project, file))
            assertEquals(name, debuggable, factory.isDebuggableFile(file, project))
        }
    }

    fun testAGenericDapConfigurationIsRefused() {
        val settings = RunManager.getInstance(project).createConfiguration("generic", AutoJs6DebugConfigurationType.getInstance().configurationFactories[0])
        val environment = ExecutionEnvironmentBuilder.create(DefaultDebugExecutor.getDebugExecutorInstance(), settings).build()
        try {
            factory.createDebugAdapterDescriptor(AutoJs6DebugOptions(), environment)
            fail("a descriptor without a session of AutoJs6")
        } catch (e: ExecutionException) {
            assertEquals(AutoJs6Bundle.message("debug.config.lsp4ij.generic"), e.message)
        }
    }

    fun testTheDebugConfigurationKeepsItsSettings() {
        val created = RunManager.getInstance(project).createConfiguration("worker", AutoJs6DebugConfigurationType.getInstance().configurationFactories[0])
        val configuration = created.configuration as AutoJs6DebugConfiguration
        val settings = DebugSettings(
            name = "worker",
            request = DebugRequest.ATTACH,
            targetMode = TargetMode.DEVICE,
            deviceId = "dbg-1",
            deviceName = "Fake Phone",
            targetId = "17",
            targetName = "worker.js",
            waitForTarget = false,
            stopOnEntry = true,
            justMyCode = false,
            stopAllThreads = false,
            uiThreadPauseTimeoutMs = 1234,
            debugChildScripts = false,
            childSessions = false,
            transport = DebugTransport.TUNNEL,
            terminateOnDisconnect = true,
        )
        configuration.apply(settings)
        assertEquals(settings, configuration.settings())

        val element = Element("configuration")
        configuration.writeExternal(element)
        val copy = RunManager.getInstance(project).createConfiguration("worker", AutoJs6DebugConfigurationType.getInstance().configurationFactories[0])
            .configuration as AutoJs6DebugConfiguration
        copy.readExternal(element)
        assertEquals(settings, copy.settings())

        copy.checkConfiguration()
        copy.apply(settings.copy(targetId = null, targetName = null))
        assertCheckFails(copy, AutoJs6Bundle.message("debug.config.no.target"))
        copy.apply(DebugSettings(name = "project", isProject = true))
        assertCheckFails(copy, AutoJs6Bundle.message("debug.config.no.path"))
        copy.apply(DebugSettings(name = "device", path = "/scripts/main.js", targetMode = TargetMode.DEVICE))
        assertCheckFails(copy, AutoJs6Bundle.message("run.error.no.device"))
        copy.apply(DebugSettings(name = "fine", path = "/scripts/main.js"))
        copy.checkConfiguration()
    }

    /** T314 (E4 2026-11-27 item 6): the fields of the other mode are hidden with their labels and keep their values. */
    fun testTheEditorHidesTheFieldsOfTheOtherMode() {
        val created = RunManager.getInstance(project).createConfiguration("form", AutoJs6DebugConfigurationType.getInstance().configurationFactories[0])
        val configuration = created.configuration as AutoJs6DebugConfiguration
        configuration.apply(DebugSettings(name = "form", path = "/scripts/main.js", stopOnEntry = true))
        val editor = configuration.configurationEditor as AutoJs6DebugConfigurationEditor
        Disposer.register(testRootDisposable, editor)
        val form = editor.component
        editor.resetFrom(configuration)

        fun <T : JComponent> named(name: String, type: Class<T>): T =
            UIUtil.findComponentsOfType(form, type).single { it.name == AutoJs6DebugConfigurationEditor.NAME_PREFIX + name }
        val request = named("request", ComboBox::class.java)
        val path = named("path", TextFieldWithBrowseButton::class.java)
        val targetId = named("targetId", JBTextField::class.java)
        val launchFields = listOf<JComponent>(path, named("project", JCheckBox::class.java), named("stopOnEntry", JCheckBox::class.java))
        val attachFields = listOf<JComponent>(targetId, named("targetName", JBTextField::class.java), named("waitForTarget", JCheckBox::class.java))
        val labels = UIUtil.findComponentsOfType(form, JLabel::class.java).filter { it.labelFor != null }
        fun labelOf(field: JComponent): JLabel? = labels.singleOrNull { it.labelFor === field }
        fun assertShown(fields: List<JComponent>, shown: Boolean) {
            for (field in fields) {
                assertEquals(field.name, shown, field.isVisible)
                labelOf(field)?.let { assertEquals("label of ${field.name}", shown, it.isVisible) }
                // Hidden, not greyed out.
                assertTrue(field.name, field.isEnabled)
            }
        }
        assertEquals(AutoJs6Bundle.message("debug.editor.path"), labelOf(path)!!.text)
        assertEquals(AutoJs6Bundle.message("debug.editor.target.id"), labelOf(targetId)!!.text)

        assertShown(launchFields, true)
        assertShown(attachFields, false)
        request.selectedItem = DebugRequest.ATTACH
        assertShown(launchFields, false)
        assertShown(attachFields, true)
        targetId.text = "17"
        request.selectedItem = DebugRequest.LAUNCH
        assertShown(launchFields, true)
        assertShown(attachFields, false)
        assertEquals("/scripts/main.js", path.text.replace('\\', '/'))

        // The device list shows only for "This device".
        val devices = named("devices", ComboBox::class.java)
        assertShown(listOf(devices), false)
        named("device", JBRadioButton::class.java).doClick(0)
        assertShown(listOf(devices), true)
        named("ask", JBRadioButton::class.java).doClick(0)
        assertShown(listOf(devices), false)

        // Values typed in the hidden mode are kept.
        val copy = RunManager.getInstance(project).createConfiguration("form", AutoJs6DebugConfigurationType.getInstance().configurationFactories[0])
            .configuration as AutoJs6DebugConfiguration
        editor.applyTo(copy)
        assertEquals(DebugRequest.LAUNCH, copy.settings().request)
        assertEquals("/scripts/main.js", copy.settings().path)
        assertEquals("17", copy.settings().targetId)
        assertTrue(copy.settings().stopOnEntry)
        assertEquals(TargetMode.ASK, copy.settings().targetMode)
    }

    fun testAnOldLsp4ijAsksForAnUpdate() {
        Lsp4ijSupport.stateOverride = { Lsp4ijSupport.State.TOO_OLD }
        AutoJs6DebugService.getInstance(project).start(DebugSettings(name = "main.js", path = "/nowhere/main.js"))
        val notification = awaitNotification(Lsp4ijSupport.message(Lsp4ijSupport.State.TOO_OLD))
        assertEquals(listOf(AutoJs6Bundle.message("debug.lsp4ij.action.plugins")), notification.actions.map { it.templateText })

        val created = RunManager.getInstance(project).createConfiguration("old", AutoJs6DebugConfigurationType.getInstance().configurationFactories[0])
        (created.configuration as AutoJs6DebugConfiguration).apply(DebugSettings(name = "old", path = "/scripts/main.js"))
        assertCheckFails(created.configuration as AutoJs6DebugConfiguration, Lsp4ijSupport.message(Lsp4ijSupport.State.TOO_OLD))
    }

    fun testVersionsAreCompared() {
        assertTrue(Lsp4ijSupport.isOlder("0.29.9", "0.30.0"))
        assertTrue(Lsp4ijSupport.isOlder("0.9.0", "0.30.0"))
        assertFalse(Lsp4ijSupport.isOlder("0.30.0-SNAPSHOT", "0.30.0"))
        assertFalse(Lsp4ijSupport.isOlder("0.30.0", "0.30.0"))
        assertFalse(Lsp4ijSupport.isOlder("0.30.1", "0.30.0"))
        assertFalse(Lsp4ijSupport.isOlder("1.0.0-20261120", "0.30.0"))
        assertFalse("unknown versions are not refused", Lsp4ijSupport.isOlder("nightly", "0.30.0"))
    }

    private fun assertCheckFails(configuration: AutoJs6DebugConfiguration, message: String) {
        try {
            configuration.checkConfiguration()
            fail("expected: $message")
        } catch (e: RuntimeConfigurationError) {
            assertEquals(message, e.localizedMessage)
        }
    }
}
