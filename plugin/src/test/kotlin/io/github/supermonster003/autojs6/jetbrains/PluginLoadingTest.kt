package io.github.supermonster003.autojs6.jetbrains

import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.ide.plugins.cl.PluginAwareClassLoader
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.supermonster003.autojs6.devprotocol.ProtocolDefaults

/**
 * Platform test (P0.1): the descriptor with all xi:include files loads in the test IDE, the bundled
 * protocol module is on the plugin class path, and bundle and icons resolve.
 */
class PluginLoadingTest : BasePlatformTestCase() {

    /**
     * PluginManagerCore.getPlugin is internal API since 2026.3; it is used only here, the test classes are not part
     * of the artifact that the Plugin Verifier checks. The plugin itself reads its descriptor via [AutoJs6Plugin.descriptor].
     */
    private fun loadedDescriptor() = PluginManagerCore.getPlugin(AutoJs6Plugin.pluginId)

    fun testPluginIsLoadedAndEnabled() {
        val descriptor = loadedDescriptor()
        assertNotNull("Plugin ${AutoJs6Plugin.ID} is not loaded", descriptor)
        descriptor!!
        assertTrue(descriptor.isEnabled)
        assertEquals("AutoJs6", descriptor.name)
        assertEquals("SuperMonster003", descriptor.vendor)
        assertEquals(System.getProperty("autojs6.pluginVersion"), descriptor.version)
        assertEquals("242", descriptor.sinceBuild)
        assertNull("until-build must not be set (D4)", descriptor.untilBuild)
        assertTrue(descriptor.description.orEmpty().contains("AutoJs6"))
        assertFalse("change-notes are generated from .changelog/lang_en.json", descriptor.changeNotes.isNullOrBlank())
    }

    /**
     * In an IDE the plugin classes are loaded by a PluginAwareClassLoader. In these platform tests they are on the
     * test class path (2024.2.6: `com.intellij.util.lang.PathClassLoader`, 2026-11-19), so the else branch runs here.
     */
    fun testOwnDescriptorComesFromThePluginClassLoader() {
        if (AutoJs6Plugin::class.java.classLoader is PluginAwareClassLoader) {
            assertEquals(AutoJs6Plugin.pluginId, AutoJs6Plugin.descriptor?.pluginId)
            assertEquals(System.getProperty("autojs6.pluginVersion"), AutoJs6Plugin.version)
        } else {
            assertNull(AutoJs6Plugin.descriptor)
            assertEquals("unknown", AutoJs6Plugin.version)
        }
    }

    fun testOnlyThePlatformIsAHardDependency() {
        val descriptor = loadedDescriptor()!!
        val required = descriptor.dependencies.filterNot { it.isOptional }.map { it.pluginId.idString }
        assertEquals(listOf("com.intellij.modules.platform"), required)
    }

    fun testProtocolModuleIsBundled() {
        assertEquals(AutoJs6Plugin::class.java.classLoader, ProtocolDefaults::class.java.classLoader)
        assertEquals(2, ProtocolDefaults.PROTOCOL_VERSION)
    }

    fun testBundleAndIconsResolve() {
        assertEquals("AutoJs6", AutoJs6Bundle.message("toolwindow.stripe.AutoJs6"))
        assertTrue(AutoJs6Bundle.message("connection.handshake.host.too.old", ProtocolDefaults.MIN_HOST_VERSION, "6.7.0", 4900).contains("6.8.0"))
        for (icon in listOf(AutoJs6Icons.AutoJs6, AutoJs6Icons.Device, AutoJs6Icons.DeviceDisconnected)) {
            assertEquals(16, icon.iconWidth)
        }
        for (icon in listOf(AutoJs6Icons.ToolWindow, AutoJs6Icons.ToolWindowLog)) {
            assertTrue(icon.iconWidth in setOf(13, 16, 20))
        }
    }
}
