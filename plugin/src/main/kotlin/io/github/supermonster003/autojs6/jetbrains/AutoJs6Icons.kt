package io.github.supermonster003.autojs6.jetbrains

import com.intellij.openapi.util.IconLoader
import javax.swing.Icon

/**
 * Custom icons of the plugin (T24, P0.7). Action icons should prefer `AllIcons` of the platform.
 *
 * Classic UI icons live in `/icons`, new UI tool window icons in `/expui/autojs6` and are mapped by
 * `AutoJs6IconMappings.json` (registered as `com.intellij.iconMapper` in plugin.xml).
 * Sizes, names and colors are checked by `IconConventionsTest`.
 */
object AutoJs6Icons {

    /** AutoJs6 mark, 16 x 16: actions, file templates, notifications. */
    @JvmField
    val AutoJs6: Icon = load("/icons/autojs6.svg")

    /** Tool window `AutoJs6` (D6): 13 x 13 in the classic UI, 20 x 20 / 16 x 16 in the new UI. */
    @JvmField
    val ToolWindow: Icon = load("/icons/toolWindowAutoJs6.svg")

    /** Tool window `AutoJs6 Log` (D6). */
    @JvmField
    val ToolWindowLog: Icon = load("/icons/toolWindowAutoJs6Log.svg")

    /** Connected device node, 16 x 16. A reconnecting device uses the platform's animated icon. */
    @JvmField
    val Device: Icon = load("/icons/device.svg")

    /** Disconnected device node (its log tab is kept), 16 x 16. */
    @JvmField
    val DeviceDisconnected: Icon = load("/icons/deviceDisconnected.svg")

    /** Companion pack `.aj6pack` (P9.2): file type and the "Companion Pack" submenus, 16 x 16. */
    @JvmField
    val CompanionPack: Icon = load("/icons/companionPack.svg")

    private fun load(path: String): Icon = IconLoader.getIcon(path, AutoJs6Icons::class.java)
}
