package io.github.supermonster003.autojs6.jetbrains.debug

import com.intellij.execution.RunManager
import com.intellij.execution.configurations.ConfigurationType
import com.intellij.execution.executors.DefaultDebugExecutor
import com.intellij.execution.runners.ProgramRunner
import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.notification.Notification
import com.intellij.notification.Notifications
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.extensions.PluginId
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.run.AutoJs6ScriptConfigurationType

/**
 * 3-Probe P9.2 (Q33 A, T220) in an IDE without LSP4IJ (task `testWithoutLsp4ij`, LSP4IJ disabled): the plugin loads,
 * nothing of `autojs6-lsp4ij.xml` is registered, and the Debug button and "Debug on AutoJs6" ask for LSP4IJ.
 */
class DebugWithoutLsp4ijTest : BasePlatformTestCase() {

    private val notifications = mutableListOf<Notification>()

    override fun setUp() {
        super.setUp()
        project.messageBus.connect(testRootDisposable).subscribe(Notifications.TOPIC, object : Notifications {
            override fun notify(notification: Notification) {
                notifications += notification
            }
        })
    }

    fun testThePluginLoadsWithoutTheLsp4ijPart() {
        assertFalse("LSP4IJ is disabled in this test IDE", PluginManagerCore.getPlugin(Lsp4ijSupport.pluginId)?.isEnabled == true)
        assertTrue(PluginManagerCore.getPlugin(PluginId.getId("io.github.supermonster003.autojs6.jetbrains"))!!.isEnabled)

        assertTrue(ConfigurationType.CONFIGURATION_TYPE_EP.extensionList.none { it.id == "AutoJs6Debug" })
        assertNull(Lsp4ijSupport.bridge(project))
        assertNotNull(ActionManager.getInstance().getAction("AutoJs6.DebugScript"))

        val settings = RunManager.getInstance(project).createConfiguration("demo", AutoJs6ScriptConfigurationType.getInstance().configurationFactories[0])
        val runner = ProgramRunner.getRunner(DefaultDebugExecutor.EXECUTOR_ID, settings.configuration)
        assertEquals(AutoJs6DebugRunner.RUNNER_ID, runner?.runnerId)
    }

    fun testDebuggingAsksForLsp4ij() {
        val state = Lsp4ijSupport.state(project)
        assertTrue(state.toString(), state == Lsp4ijSupport.State.MISSING || state == Lsp4ijSupport.State.DISABLED)

        AutoJs6DebugService.getInstance(project).start(DebugSettings(name = "main.js", path = "/nowhere/main.js"))
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()

        val notification = notifications.singleOrNull()
        assertNotNull(notifications.map { it.content }.toString(), notification)
        assertEquals(Lsp4ijSupport.message(state), notification!!.content)
        val action = AutoJs6Bundle.message(if (state == Lsp4ijSupport.State.MISSING) "debug.lsp4ij.action.install" else "debug.lsp4ij.action.enable")
        assertEquals(listOf(action), notification.actions.map { it.templateText })
    }
}
