package io.github.supermonster003.autojs6.jetbrains

import com.intellij.ide.plugins.cl.PluginAwareClassLoader
import com.intellij.openapi.extensions.PluginDescriptor
import com.intellij.openapi.extensions.PluginId
import org.jetbrains.annotations.NonNls

/** Identity of the plugin (ROADMAP section 4). */
object AutoJs6Plugin {

    @NonNls
    const val ID: String = "io.github.supermonster003.autojs6.jetbrains"

    val pluginId: PluginId
        get() = PluginId.getId(ID)

    /**
     * The descriptor of this plugin, taken from the class loader that loaded it, or `null` when the classes are
     * not loaded by a plugin class loader (for example in plain unit tests).
     *
     * The plugin lookups of PluginManager and PluginManagerCore (getPlugin, findEnabledPlugin, getPluginByClass)
     * are internal API since 2026.3 (Plugin Verifier, ROADMAP T48); PluginAwareClassLoader.getPluginDescriptor is
     * public from 2024.2 to 2026.3.
     */
    val descriptor: PluginDescriptor?
        get() = (AutoJs6Plugin::class.java.classLoader as? PluginAwareClassLoader)
            ?.pluginDescriptor
            ?.takeIf { it.pluginId == pluginId }

    /** Plugin version, sent as `clientVersion` in `hello` (T5). */
    val version: String
        get() = descriptor?.version ?: "unknown"
}
