package io.github.supermonster003.autojs6.jetbrains.extras

import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.KeyboardShortcut
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.keymap.Keymap
import com.intellij.openapi.keymap.KeymapManager
import javax.swing.KeyStroke

/**
 * Q88 = B (T154): on Linux the two-stroke shortcuts start with Ctrl+Alt+6, as on Windows. The bundled keymap
 * `Default for XWin` (the parent of `Default for GNOME` and `Default for KDE`) binds Ctrl+Alt+6 alone to "Show Coverage
 * Data" (`SwitchCoverage`); the key dispatcher would run that action instead of waiting for the second keystroke.
 * Plugin XML only changes the shortcuts of the plugin's own actions, so the binding is removed here at runtime.
 *
 * Bundled keymaps are never saved (their scheme state is `NON_PERSISTENT`), so nothing reaches the user's settings: the
 * removal lasts while the plugin is loaded and is undone when the plugin is unloaded ([dispose]). Copies of the keymap
 * made by the user inherit the removal unless they bind the action themselves.
 */
@Service(Service.Level.APP)
class XWinShortcutTakeover : Disposable {

    private var taken: Keymap? = null

    /** `true` while the built-in binding is removed. */
    val isApplied: Boolean get() = taken != null

    /** Removes the built-in binding; does nothing when it is already removed or not there. Call on the EDT. */
    fun apply() {
        if (taken != null) return
        val keymap = KeymapManager.getInstance().getKeymap(KEYMAP) ?: return
        if (SHORTCUT !in keymap.getShortcuts(ACTION)) return
        keymap.removeShortcut(ACTION, SHORTCUT)
        taken = keymap
    }

    /** Puts the built-in binding back (plugin unloaded, tests). Call on the EDT. */
    fun restore() {
        val keymap = taken ?: return
        taken = null
        if (SHORTCUT !in keymap.getShortcuts(ACTION)) keymap.addShortcut(ACTION, SHORTCUT)
    }

    override fun dispose() {
        // On IDE exit the application is disposed before its services: putting the binding back would fire a keymap
        // event on a disposed message bus (an error in idea.log, E4 F16). Nothing needs it then, since bundled keymaps
        // are never saved; only an unload of the plugin (the application still alive) restores the binding.
        if (ApplicationManager.getApplication()?.isDisposed != false) {
            taken = null
            return
        }
        restore()
    }

    companion object {
        const val KEYMAP: String = "Default for XWin"
        const val ACTION: String = "SwitchCoverage"
        val SHORTCUT: KeyboardShortcut = KeyboardShortcut(KeyStroke.getKeyStroke("control alt 6"), null)

        fun getInstance(): XWinShortcutTakeover = ApplicationManager.getApplication().getService(XWinShortcutTakeover::class.java)
    }
}
