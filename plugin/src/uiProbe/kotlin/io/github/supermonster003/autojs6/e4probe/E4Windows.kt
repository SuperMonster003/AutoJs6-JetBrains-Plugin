package io.github.supermonster003.autojs6.e4probe

import com.google.gson.JsonObject
import com.intellij.ide.DataManager
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.actionSystem.impl.ActionButton
import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.SimpleColoredComponent
import com.intellij.ui.scale.JBUIScale
import java.awt.Component
import java.awt.Container
import java.awt.Dialog
import java.awt.Frame
import java.awt.Rectangle
import java.awt.Window
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import javax.imageio.ImageIO
import javax.swing.AbstractButton
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPasswordField
import javax.swing.JTabbedPane
import javax.swing.JTable
import javax.swing.JToggleButton
import javax.swing.JTree
import javax.swing.RootPaneContainer
import javax.swing.SwingUtilities
import javax.swing.text.JTextComponent

/** Windows, their texts, painting into PNG files and running actions (E4Probe ops). */
internal object E4Windows {
    fun registerOps() {
        E4Probe.register("windows") { E4Probe.edt { visibleWindows().mapIndexed { i, w -> describe(i, w) } } }
        E4Probe.register("texts") { args -> E4Probe.edt { texts(target(args.str("window") ?: "frame")) } }
        E4Probe.register("paint") { args ->
            E4Probe.edt {
                // `mask`: texts separated by `|`; text fields and labels showing one of them are covered (tokens, serials).
                val masks = args.str("mask")?.split('|')?.filter { it.isNotEmpty() } ?: emptyList()
                when (val t = target(args.str("window") ?: "frame")) {
                    is Window -> paint(t, Paths.get(args.str("path")!!), masks)
                    else -> paintComponent(t, Paths.get(args.str("path")!!))
                }
            }
        }
        E4Probe.register("action") { args -> action(args) }
        // OK or Cancel as the dialog's buttons do them (doOKAction / doCancelAction: Settings applies or cancels there;
        // close() alone does neither), in a write-safe context; waits up to 5 s for the window to go (false if it stays,
        // for example when OK finds an invalid field).
        E4Probe.register("closeDialog") { args ->
            val (window, wrapper) = E4Probe.edt { find(args.str("window") ?: "dialog").let { it to DialogWrapper.findInstance(it) } }
            if (wrapper == null) {
                // Not a DialogWrapper: 2026.3 shows Settings in a non-modal window of its own. Its OK / Cancel buttons
                // apply or discard; disposing the window would drop the changes (and leave its editor behind).
                val label = if (args.bool("ok") == true) "OK" else "Cancel"
                val button = E4Probe.edt { descendants(window).filterIsInstance<javax.swing.JButton>().firstOrNull { it.isShowing && plainText(it.text) == label } }
                if (button == null) {
                    E4Probe.edt { window.dispose() }
                    return@register true
                }
                E4Probe.later { if (window.isShowing) button.doClick() }
                val deadline = System.currentTimeMillis() + 5_000
                while (window.isShowing && System.currentTimeMillis() < deadline) Thread.sleep(100)
                return@register !window.isShowing
            }
            val method = if (args.bool("ok") == true) DialogWrapper::class.java.getDeclaredMethod("doOKAction") else DialogWrapper::class.java.getMethod("doCancelAction")
            method.isAccessible = true
            E4Probe.later { if (window.isShowing) method.invoke(wrapper) }
            val deadline = System.currentTimeMillis() + 5_000
            while (window.isShowing && System.currentTimeMillis() < deadline) Thread.sleep(100)
            !window.isShowing
        }
        // Why OK does nothing: the wrapper's closed / performing flags, the OK action's state and doValidateAll().
        E4Probe.register("dialogState") { args ->
            E4Probe.edt {
                val window = find(args.str("window") ?: "dialog")
                val wrapper = DialogWrapper.findInstance(window) ?: return@edt linkedMapOf("wrapper" to null)
                fun field(name: String) = runCatching { DialogWrapper::class.java.getDeclaredField(name).apply { isAccessible = true }.get(wrapper) }.getOrNull()
                val validate = DialogWrapper::class.java.getDeclaredMethod("doValidateAll").apply { isAccessible = true }
                val infos = runCatching { (validate.invoke(wrapper) as List<*>).map { (it as com.intellij.openapi.ui.ValidationInfo).let { i -> "${i.message} (okEnabled ${i.okEnabled}, ${i.component?.javaClass?.simpleName})" } } }
                val buttons = descendants(window).filterIsInstance<javax.swing.JButton>().filter { it.isShowing && !it.text.isNullOrBlank() }.map {
                    "${it.text} (${it.javaClass.simpleName}, enabled ${it.isEnabled}/${it.model.isEnabled}, action ${it.action?.javaClass?.name}, ${System.identityHashCode(it)})"
                }.toList()
                linkedMapOf(
                    "class" to wrapper.javaClass.name, "closed" to field("myClosed"), "performing" to field("myPerformAction"),
                    "okEnabled" to wrapper.isOKActionEnabled, "validation" to (infos.getOrNull() ?: listOf("failed: ${infos.exceptionOrNull()}")),
                    "buttons" to buttons, "modal" to (window as? java.awt.Dialog)?.isModal,
                )
            }
        }
        // The Settings dialog's view of the page shown: the current configurable, its isModified() and the modified set
        // (OK applies only that set). 2026.3 shows Settings as a non-modal window that it may reuse.
        E4Probe.register("settingsState") { args ->
            E4Probe.edt {
                val window = find(args.str("window") ?: "dialog")
                val wrapper = DialogWrapper.findInstance(window) ?: return@edt linkedMapOf("wrapper" to null)
                val editor = runCatching { wrapper.javaClass.getMethod("getEditor").invoke(wrapper) }.getOrNull()
                fun field(o: Any?, name: String): Any? {
                    var c: Class<*>? = o?.javaClass
                    while (c != null) {
                        runCatching { return c.getDeclaredField(name).apply { isAccessible = true }.get(o) }
                        c = c.superclass
                    }
                    return null
                }
                val context = field(field(editor, "filter"), "context")
                val current = runCatching { context?.javaClass?.getMethod("getCurrentConfigurable")?.invoke(context) }.getOrNull() as? com.intellij.openapi.options.Configurable
                val modified = runCatching { context?.javaClass?.getMethod("getModified")?.invoke(context) as? Collection<*> }.getOrNull()
                linkedMapOf(
                    "dialog" to wrapper.javaClass.simpleName, "modal" to (window as? java.awt.Dialog)?.isModal, "editor" to editor?.javaClass?.simpleName,
                    "current" to current?.displayName, "currentModified" to runCatching { current?.isModified }.getOrElse { "failed: $it" },
                    "modified" to modified?.map { (it as? com.intellij.openapi.options.Configurable)?.displayName },
                    "windowHash" to System.identityHashCode(window),
                )
            }
        }
        E4Probe.register("notifications") { E4NotificationRecorder.snapshot() }
        E4Probe.register("clearNotifications") { E4NotificationRecorder.clear(); true }
    }

    fun visibleWindows(): List<Window> = Window.getWindows().filter { it.isShowing }

    private fun describe(index: Int, w: Window): Map<String, Any?> = linkedMapOf(
        "index" to index,
        "class" to w.javaClass.name,
        "title" to titleOf(w),
        "modal" to (w as? Dialog)?.isModal,
        "focused" to w.isFocused,
        "bounds" to w.bounds.let { listOf(it.x, it.y, it.width, it.height) },
    )

    private fun titleOf(w: Window): String? = when (w) {
        is Frame -> w.title
        is Dialog -> w.title
        else -> null
    }

    /**
     * Window selectors: `frame` (the first project's frame), `dialog` (the topmost dialog), `dialog:<title part>`,
     * `popup` (the topmost window that is neither a frame nor a dialog), `focused`, `index:<n>` (of the `windows` op).
     */
    /** Titles of the modal dialogs that are showing (for messages). */
    fun modalTitles(): List<String?> = Window.getWindows().filter { it.isShowing && (it as? Dialog)?.isModal == true }.map { (it as Dialog).title }

    fun find(selector: String): Window {
        val windows = visibleWindows()
        val found = when {
            selector == "frame" -> E4Probe.frameWindow() ?: windows.firstOrNull { it is Frame }
            selector == "focused" -> windows.firstOrNull { it.isFocused } ?: windows.lastOrNull()
            selector == "dialog" -> windows.lastOrNull { it is Dialog }
            selector.startsWith("dialog:") -> windows.lastOrNull { it is Dialog && (titleOf(it) ?: "").contains(selector.removePrefix("dialog:")) }
            selector == "popup" -> windows.lastOrNull { it !is Frame && it !is Dialog }
            selector.startsWith("title:") -> windows.lastOrNull { (titleOf(it) ?: "").contains(selector.removePrefix("title:")) }
            selector.startsWith("index:") -> windows.getOrNull(selector.removePrefix("index:").toInt())
            else -> null
        }
        return found ?: throw IllegalStateException("No window for '$selector' among ${windows.map { "${it.javaClass.simpleName}(${titleOf(it)})" }}")
    }

    /**
     * Component targets: the window selectors of [find], plus `tw:<tool window id>` (its component), `projectView` (the
     * Project view tree), `editor` (the selected text editor), `statusBar`, and `<target>>>class:<simple name>` (the
     * first component of that class below the target).
     */
    fun target(selector: String): Component {
        if (selector.contains(">>class:")) {
            val base = target(selector.substringBefore(">>class:"))
            val name = selector.substringAfter(">>class:")
            return descendants(base).firstOrNull { it.javaClass.simpleName == name || it.javaClass.name == name }
                ?: throw IllegalStateException("No $name below ${selector.substringBefore(">>class:")}")
        }
        val project = E4Probe.currentProject()
        return when {
            selector.startsWith("tw:") -> {
                val tw = com.intellij.openapi.wm.ToolWindowManager.getInstance(project!!).getToolWindow(selector.removePrefix("tw:"))
                    ?: throw IllegalStateException("No tool window ${selector.removePrefix("tw:")}")
                tw.component
            }
            selector == "projectView" -> com.intellij.ide.projectView.ProjectView.getInstance(project!!).currentProjectViewPane?.tree
                ?: throw IllegalStateException("No Project view pane")
            selector == "editor" -> FileEditorManager.getInstance(project!!).selectedTextEditor?.component ?: throw IllegalStateException("No editor")
            selector == "statusBar" -> com.intellij.openapi.wm.WindowManager.getInstance().getStatusBar(project!!)?.component
                ?: throw IllegalStateException("No status bar")
            // A popup of a window that is not active is lightweight: it lives in the frame's layered pane, not in a window.
            selector == "popup" -> visibleWindows().lastOrNull { it !is Frame && it !is Dialog } ?: lightweightPopups().lastOrNull()
                ?: throw IllegalStateException("No popup (window or lightweight)")
            else -> find(selector)
        }
    }

    /** Popup contents shown in the layered panes of the visible frames and dialogs (lightweight popups). */
    fun lightweightPopups(): List<Component> = visibleWindows().flatMap { w ->
        val layered = (w as? RootPaneContainer)?.layeredPane ?: return@flatMap emptyList()
        layered.components.filter { it.isShowing && layered.getLayer(it) >= javax.swing.JLayeredPane.POPUP_LAYER && it !is javax.swing.JRootPane }
            .filter { c -> descendants(c).any { it is JComponent && com.intellij.openapi.ui.popup.util.PopupUtil.getPopupContainerFor(it) != null } }
    }

    fun descendants(root: Component): Sequence<Component> = sequence {
        yield(root)
        if (root is Container) for (child in root.components) yieldAll(descendants(child))
    }

    /** Paints one component (not a window) into a PNG at the screen's pixel scale. */
    fun paintComponent(c: Component, path: Path): Map<String, Any?> {
        val scale = JBUIScale.sysScale(c).toDouble()
        val image = BufferedImage(maxOf(1, Math.round(c.width * scale).toInt()), maxOf(1, Math.round(c.height * scale).toInt()), BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        try {
            g.scale(scale, scale)
            c.paint(g)
        } finally {
            g.dispose()
        }
        Files.createDirectories(path.toAbsolutePath().parent)
        ImageIO.write(image, "png", path.toFile())
        return linkedMapOf("path" to path.toString(), "width" to image.width, "height" to image.height, "scale" to scale)
    }

    /** Flat list of the texts a user sees in [root], in component order: `kind|text` plus enabled / selected flags. */
    fun texts(root: Component): List<Map<String, Any?>> {
        val out = ArrayList<Map<String, Any?>>()
        collect(root, out, 0)
        return out
    }

    private fun entry(out: MutableList<Map<String, Any?>>, kind: String, text: String?, c: Component, extra: Map<String, Any?> = emptyMap()) {
        if (text.isNullOrBlank() && extra.isEmpty()) return
        val map = linkedMapOf<String, Any?>("k" to kind, "t" to text?.let(::plain), "e" to c.isEnabled)
        map.putAll(extra)
        out.add(map)
    }

    private fun collect(c: Component, out: MutableList<Map<String, Any?>>, depth: Int) {
        if (!c.isVisible || depth > 60) return
        var descend = true
        // Group titles (TitledSeparator, the folded groups of the UI DSL): the title paints itself in recent versions.
        if (c.javaClass.name.contains("TitledSeparator")) {
            val title = runCatching { c.javaClass.getMethod("getText").invoke(c) as? String }.getOrNull()
            val expanded = runCatching { c.javaClass.getMethod("getExpanded").invoke(c) as? Boolean }.getOrNull()
            entry(out, "separator", title, c, if (expanded != null) mapOf("expanded" to expanded) else emptyMap())
        }
        when (c) {
            is JPasswordField -> entry(out, "password", null, c, mapOf("length" to c.password.size, "echo" to c.echoChar.code))
            is JTextComponent -> {
                val editor = editorOf(c)
                if (editor != null) {
                    entry(out, "editor", editor.document.text.take(4000), c)
                } else {
                    entry(out, "field", c.text, c, mapOf("editable" to c.isEditable))
                }
                descend = false
            }
            is JToggleButton -> entry(out, if (c is javax.swing.JRadioButton) "radio" else "check", c.text, c, mapOf("selected" to c.isSelected))
            is AbstractButton -> entry(out, "button", c.text ?: c.accessibleContext?.accessibleName, c)
            is com.intellij.ui.InplaceButton -> entry(out, "inplaceButton", c.toolTipText ?: c.accessibleContext?.accessibleName, c)
            is javax.swing.JProgressBar -> entry(out, "progressBar", c.string, c, mapOf("indeterminate" to c.isIndeterminate, "percent" to c.percentComplete * 100))
            is com.intellij.openapi.wm.impl.status.TextPanel -> {
                val value = c.text.orEmpty()
                val fits = c.getFontMetrics(c.font).stringWidth(value) <= c.width - c.insets.left - c.insets.right
                entry(out, "progressText", value, c, mapOf("fits" to fits))
            }
            is ActionButton -> {
                val p = c.presentation
                entry(out, "actionButton", p.text ?: c.accessibleContext?.accessibleName, c, mapOf("enabled" to p.isEnabled, "visible" to p.isVisible))
            }
            is JLabel -> entry(out, "label", c.text, c)
            is SimpleColoredComponent -> entry(out, "colored", c.getCharSequence(false).toString(), c)
            is JList<*> -> {
                listItems(c).forEachIndexed { i, text ->
                    val value = c.model.getElementAt(i)
                    val extra = linkedMapOf<String, Any?>("index" to i, "selected" to c.isSelectedIndex(i))
                    // Popup lists (action popups): per-item enabled state and separators from the popup model.
                    reflectBool(value, "isEnabled")?.let { extra["enabled"] = it }
                    reflectBool(c.model, "isSeparatorAboveOf", value)?.let { if (it) extra["separatorAbove"] = true }
                    entry(out, "item", text, c, extra)
                }
                descend = false
            }
            is JTree -> {
                for (row in 0 until minOf(c.rowCount, 500)) {
                    val path = c.getPathForRow(row) ?: continue
                    val rc = c.cellRenderer.getTreeCellRendererComponent(c, path.lastPathComponent, c.isRowSelected(row), c.isExpanded(row), c.model.isLeaf(path.lastPathComponent), row, false)
                    entry(out, "row", rendered(rc), c, mapOf("row" to row, "depth" to path.pathCount - 1, "selected" to c.isRowSelected(row), "expanded" to c.isExpanded(row)))
                }
                descend = false
            }
            is JTable -> {
                for (row in 0 until minOf(c.rowCount, 200)) {
                    val cells = (0 until c.columnCount).map { col ->
                        val rc = c.prepareRenderer(c.getCellRenderer(row, col), row, col)
                        rendered(rc)
                    }
                    entry(out, "tableRow", cells.joinToString(" | "), c, mapOf("row" to row, "selected" to c.isRowSelected(row)))
                }
                descend = false
            }
            is JComboBox<*> -> {
                val item = c.selectedItem
                val rc = (c.renderer as javax.swing.ListCellRenderer<Any?>).getListCellRendererComponent(JList(), item, -1, false, false)
                entry(out, "combo", rendered(rc), c)
                descend = false
            }
            is JTabbedPane -> for (i in 0 until c.tabCount) entry(out, "tab", c.getTitleAt(i), c, mapOf("selected" to (c.selectedIndex == i)))
            // Painted texts of IDE components (status bar TextPanel and the like): any public getText().
            is JComponent -> textByReflection(c)?.let { entry(out, "text", it, c, mapOf("class" to c.javaClass.simpleName)) }
        }
        if (descend && c is Container) {
            for (child in c.components) collect(child, out, depth + 1)
        }
    }

    private fun editorOf(c: JTextComponent): EditorEx? = (c as? com.intellij.openapi.editor.impl.EditorComponentImpl)?.editor

    private fun textByReflection(c: JComponent): String? = try {
        c.javaClass.methods.firstOrNull { it.name == "getText" && it.parameterCount == 0 && it.returnType == String::class.java }?.invoke(c) as? String
    } catch (e: Exception) {
        null
    }

    fun reflectBool(target: Any?, name: String, vararg args: Any?): Boolean? = try {
        target?.javaClass?.methods?.firstOrNull { it.name == name && it.parameterCount == args.size }?.let { m ->
            m.isAccessible = true
            m.invoke(target, *args) as? Boolean
        }
    } catch (e: Exception) {
        null
    }

    fun listItems(list: JList<*>): List<String> {
        @Suppress("UNCHECKED_CAST")
        val l = list as JList<Any?>
        return (0 until minOf(l.model.size, 300)).map { i ->
            val value = l.model.getElementAt(i)
            val rc = l.cellRenderer?.getListCellRendererComponent(l, value, i, false, false)
            if (rc != null) rendered(rc) else value.toString()
        }
    }

    /** Text of a renderer component (labels and colored components inside it). */
    fun rendered(c: Component): String {
        val parts = ArrayList<String>()
        fun walk(x: Component) {
            when (x) {
                is JLabel -> x.text?.let { parts.add(plain(it)) }
                is SimpleColoredComponent -> parts.add(x.getCharSequence(false).toString())
                is AbstractButton -> x.text?.let { parts.add(plain(it)) }
                is JTextComponent -> parts.add(x.text)
            }
            if (x is Container) x.components.forEach(::walk)
        }
        walk(c)
        return parts.filter { it.isNotBlank() }.joinToString(" ")
    }

    fun plainText(text: String?): String? = text?.let(::plain)

    /**
     * A harmless Shift release on [c] (EDT), after a value was set without input: the Settings dialog notices changes
     * on input inside its editor only (an AWT event listener), so OK would otherwise apply nothing.
     */
    fun nudge(c: Component) {
        c.dispatchEvent(java.awt.event.KeyEvent(c, java.awt.event.KeyEvent.KEY_RELEASED, System.currentTimeMillis(), 0, java.awt.event.KeyEvent.VK_SHIFT, java.awt.event.KeyEvent.CHAR_UNDEFINED))
    }

    private fun plain(text: String): String {
        val html = text.contains('<')
        var s = if (html) text.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n").replace(Regex("<[^>]+>"), "") else text
        // Entities with or without markup: the platform escapes non-ASCII text of HTML labels and comments as "&#26412;".
        if (s.contains('&')) {
            s = s.replace(NUMERIC_ENTITY) { m ->
                val v = m.groupValues[1]
                val code = if (v.startsWith("x") || v.startsWith("X")) v.substring(1).toIntOrNull(16) else v.toIntOrNull()
                code?.let { String(Character.toChars(it)) } ?: m.value
            }.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
        }
        return if (html) s.replace(Regex("[ \\t]*\\n[ \\t]*"), " ").trim() else s
    }

    private val NUMERIC_ENTITY = Regex("&#([xX][0-9a-fA-F]+|\\d+);")

    /**
     * Paints [window] (with the popups and dialogs shown above it) into a PNG at the screen's pixel scale, without a screen
     * capture: other windows on the desktop do not appear in it.
     */
    fun paint(window: Window, path: Path, masks: List<String> = emptyList()): Map<String, Any?> {
        val scale = JBUIScale.sysScale(window).toDouble()
        val bounds = window.bounds
        val image = BufferedImage(Math.round(bounds.width * scale).toInt(), Math.round(bounds.height * scale).toInt(), BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        var masked = 0
        try {
            g.scale(scale, scale)
            paintInto(window, g, Rectangle(0, 0, bounds.width, bounds.height))
            masked += maskInto(window, g, masks)
            val origin = window.locationOnScreen
            for (other in visibleWindows()) {
                if (other === window || !isAbove(other, window)) continue
                val at = other.locationOnScreen
                val g2 = g.create() as java.awt.Graphics2D
                g2.translate(at.x - origin.x, at.y - origin.y)
                paintInto(other, g2, Rectangle(0, 0, other.width, other.height))
                masked += maskInto(other, g2, masks)
                g2.dispose()
            }
        } finally {
            g.dispose()
        }
        Files.createDirectories(path.toAbsolutePath().parent)
        ImageIO.write(image, "png", path.toFile())
        return linkedMapOf("path" to path.toString(), "width" to image.width, "height" to image.height, "scale" to scale, "masked" to masked)
    }

    /** Covers the text fields and labels of [w] whose text contains one of [masks] with a grey block; returns how many. */
    private fun maskInto(w: Window, g: java.awt.Graphics2D, masks: List<String>): Int {
        if (masks.isEmpty()) return 0
        var count = 0
        for (c in descendants(w)) {
            if (!c.isShowing) continue
            val text = when (c) {
                is JTextComponent -> c.text
                is JLabel -> c.text
                is SimpleColoredComponent -> c.getCharSequence(false).toString()
                else -> null
            } ?: continue
            if (masks.none { text.contains(it) }) continue
            val p = SwingUtilities.convertPoint(c, 0, 0, w)
            val g2 = g.create() as java.awt.Graphics2D
            g2.clip = null
            g2.color = java.awt.Color(0x9A, 0x9C, 0xA3)
            g2.fillRoundRect(p.x, p.y + 1, c.width, c.height - 2, 6, 6)
            g2.dispose()
            count++
        }
        return count
    }

    private fun paintInto(w: Window, g: java.awt.Graphics2D, clip: Rectangle) {
        g.clip = clip
        val root = (w as? RootPaneContainer)?.rootPane
        if (root != null) {
            val p = SwingUtilities.convertPoint(root, 0, 0, w)
            val g2 = g.create() as java.awt.Graphics2D
            g2.translate(p.x, p.y)
            root.paint(g2)
            g2.dispose()
        } else {
            w.paint(g)
        }
    }

    /** Owned by [base] (directly or through other windows): popups, tool windows that float, dialogs. */
    private fun isAbove(other: Window, base: Window): Boolean {
        var owner = other.owner
        while (owner != null) {
            if (owner === base) return true
            owner = owner.owner
        }
        return false
    }

    /**
     * Runs an action by id with the data context of `target`: `editor` (the selected editor of the first project), `frame`
     * (default), or a window selector. `now = false` (default) schedules it, so that a modal dialog it opens does not block.
     */
    private fun action(args: JsonObject): Any? {
        val id = args.str("id")!!
        val place = args.str("place") ?: ActionPlaces.UNKNOWN
        val action: AnAction = ActionManager.getInstance().getAction(id) ?: throw IllegalArgumentException("No action $id")
        // The data context must see the selection the ops made (it is cached until the next input event).
        if (!ApplicationManager.getApplication().isDispatchThread) E4Probe.touchInput()
        val run = {
            val component = contextComponent(args.str("target") ?: "frame")
            ActionManager.getInstance().tryToExecute(action, null, component, place, true)
            Unit
        }
        if (args.bool("now") == true) E4Probe.edt(run) else E4Probe.later(run)
        return true
    }

    fun contextComponent(target: String): Component? = when {
        target == "editor" -> E4Probe.currentProject()?.let { FileEditorManager.getInstance(it).selectedTextEditor?.contentComponent }
        target == "frame" -> (E4Probe.frameWindow() as? RootPaneContainer)?.rootPane
        // The device list of the AutoJs6 tool window (its selected row is the DEVICE of the data context).
        target == "deviceList" -> descendants(target("tw:AutoJs6")).firstOrNull { it is JList<*> && it.isShowing }
        // The device file tree below it (its selected rows are the data of the device file actions).
        target == "deviceFiles" -> descendants(target("tw:AutoJs6")).firstOrNull { it is javax.swing.JTree && it.isShowing }
        target.startsWith("tw:") || target == "projectView" || target == "statusBar" || target.contains(">>class:") -> target(target)
        else -> (find(target) as? RootPaneContainer)?.rootPane
    }

    @Suppress("unused")
    private fun dataContextOf(c: Component) = DataManager.getInstance().getDataContext(c)

    internal fun JsonObject.str(name: String): String? = if (has(name) && !get(name).isJsonNull) get(name).asString else null
    internal fun JsonObject.bool(name: String): Boolean? = if (has(name) && !get(name).isJsonNull) get(name).asBoolean else null
    internal fun JsonObject.int(name: String): Int? = if (has(name) && !get(name).isJsonNull) get(name).asInt else null

    @Suppress("unused")
    private fun JComponent.debugName(): String = "${javaClass.simpleName}:${accessibleContext?.accessibleName}"
}
