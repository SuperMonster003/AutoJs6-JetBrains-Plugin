package io.github.supermonster003.autojs6.e4probe

import com.google.gson.JsonObject
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.progress.impl.CoreProgressManager
import com.intellij.openapi.ui.Splitter
import io.github.supermonster003.autojs6.e4probe.E4Windows.bool
import io.github.supermonster003.autojs6.e4probe.E4Windows.int
import io.github.supermonster003.autojs6.e4probe.E4Windows.str
import java.awt.datatransfer.DataFlavor
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import javax.swing.JTree
import javax.swing.tree.TreePath

/** Ops for trees (device files, Project view), typing, splitters, the clipboard and background tasks. */
internal object E4FsOps {
    fun register() {
        E4Probe.register("tree") { args -> E4Probe.edt { tree(args) } }
        // Chooses `path` in the IDE's file chooser that is open (its file system tree selects it, then OK unless
        // `ok` is false): typing into the path field only moves the tree later, and OK takes the tree's selection.
        E4Probe.register("chooseFile") { args ->
            val path = args.str("path")!!.replace('\\', '/')
            val file = com.intellij.openapi.vfs.LocalFileSystem.getInstance().refreshAndFindFileByPath(path) ?: throw IllegalStateException("No file $path")
            val selected = java.util.concurrent.CountDownLatch(1)
            val chooser = E4Probe.edt {
                val window = E4Windows.find(args.str("window") ?: "dialog")
                val wrapper = com.intellij.openapi.ui.DialogWrapper.findInstance(window) ?: throw IllegalStateException("No dialog wrapper in $window")
                val field = generateSequence<Class<*>>(wrapper.javaClass) { it.superclass }.flatMap { it.declaredFields.asSequence() }
                    .firstOrNull { com.intellij.openapi.fileChooser.FileSystemTree::class.java.isAssignableFrom(it.type) }
                    ?: throw IllegalStateException("Not a file chooser: ${wrapper.javaClass.name}")
                field.isAccessible = true
                (field.get(wrapper) as com.intellij.openapi.fileChooser.FileSystemTree).select(file) { selected.countDown() }
                wrapper
            }
            val done = selected.await(15, java.util.concurrent.TimeUnit.SECONDS)
            if (args.bool("ok") != false) {
                val ok = com.intellij.openapi.ui.DialogWrapper::class.java.getDeclaredMethod("doOKAction").apply { isAccessible = true }
                E4Probe.later { ok.invoke(chooser) }
            }
            linkedMapOf("chooser" to chooser.javaClass.name, "selected" to done)
        }
        E4Probe.register("type") { args ->
            val text = args.str("text")!!
            E4Probe.later {
                val target = args.str("target")?.let { treeOf(it) ?: E4Windows.contextComponent(it) } ?: com.intellij.openapi.wm.IdeFocusManager.getGlobalInstance().focusOwner
                if (target != null) {
                    target.requestFocusInWindow()
                    E4Ops.typeText(target, text)
                }
            }
            true
        }
        E4Probe.register("splitter") { args ->
            E4Probe.edt {
                val root = E4Windows.target(args.str("window") ?: "tw:AutoJs6")
                val splitter = E4Windows.descendants(root).filterIsInstance<Splitter>().firstOrNull { it.isShowing } ?: throw IllegalStateException("No splitter")
                args.get("set")?.takeIf { !it.isJsonNull }?.let { splitter.proportion = it.asFloat }
                linkedMapOf("proportion" to splitter.proportion, "vertical" to splitter.isVertical)
            }
        }
        E4Probe.register("clipboard") {
            CopyPasteManager.getInstance().getContents<String>(DataFlavor.stringFlavor)
        }
        E4Probe.register("tasks") { args ->
            val cancel = args.str("cancel")
            CoreProgressManager.getCurrentIndicators().filter { it.isRunning }.map { i ->
                // The task title (ProgressWindow.getTitle): what the status bar shows when the text is a sub-step.
                val title = runCatching { i.javaClass.methods.firstOrNull { it.name == "getTitle" && it.parameterCount == 0 }?.invoke(i) as? String }.getOrNull()
                if (cancel != null && listOf(i.text, i.text2, title).any { (it ?: "").contains(cancel) }) i.cancel()
                linkedMapOf("text" to (i.text?.takeIf { it.isNotEmpty() } ?: title), "text2" to i.text2, "title" to title, "fraction" to i.fraction, "indeterminate" to i.isIndeterminate, "cancelled" to i.isCanceled)
            }
        }
        // The real context menu of a list or tree row: selects the row containing `text` in `window` (deviceList,
        // deviceFiles, projectView), right-clicks it, reads the menu (expanding `expand`), optionally paints, closes.
        E4Probe.register("contextMenu") { args ->
            val target = E4Probe.edt {
                val window = args.str("window") ?: "deviceList"
                val c = treeOf(window) ?: E4Windows.contextComponent(window) ?: throw IllegalStateException("No component")
                val text = args.str("text")!!
                val bounds = when (c) {
                    is javax.swing.JList<*> -> {
                        val i = E4Windows.listItems(c).indexOfFirst { it.contains(text) }
                        if (i < 0) throw IllegalStateException("No row $text")
                        c.selectedIndex = i
                        c.getCellBounds(i, i)
                    }
                    is JTree -> {
                        tree(JsonObject().apply { addProperty("window", args.str("window")); addProperty("text", text); addProperty("select", true) })
                        c.getRowBounds(c.minSelectionRow)
                    }
                    else -> throw IllegalStateException("Not a list or tree: ${c.javaClass.name}")
                }
                c to bounds
            }
            val (c, b) = target
            // Through the IDE's event queue, as a person's click: data contexts are cached until the next input event, so
            // a click dispatched straight to the component would get the data of the previous selection. The popup trigger
            // comes with the release on Windows (with the press elsewhere): PopupHandler handles either.
            val now = System.currentTimeMillis()
            val queue = com.intellij.ide.IdeEventQueue.getInstance()
            queue.postEvent(MouseEvent(c, MouseEvent.MOUSE_PRESSED, now, java.awt.event.InputEvent.BUTTON3_DOWN_MASK, b.x + 8, b.y + b.height / 2, 1, false, MouseEvent.BUTTON3))
            queue.postEvent(MouseEvent(c, MouseEvent.MOUSE_RELEASED, now + 30, 0, b.x + 8, b.y + b.height / 2, 1, true, MouseEvent.BUTTON3))
            Thread.sleep(900)
            E4Probe.edt {
                val menus = java.awt.Window.getWindows().flatMap { E4Windows.descendants(it).toList() }.filterIsInstance<javax.swing.JPopupMenu>().filter { it.isShowing }
                val menu = menus.lastOrNull() ?: throw IllegalStateException("No context menu shown")
                try {
                    val items = menu.components.mapNotNull { x ->
                        when (x) {
                            is javax.swing.JSeparator -> mapOf("separator" to true)
                            is javax.swing.JMenuItem -> linkedMapOf("text" to x.text, "enabled" to x.isEnabled, "submenu" to (x is javax.swing.JMenu), "icon" to (x.icon != null))
                            else -> null
                        }
                    }
                    args.str("paint")?.let { E4Windows.paint(E4Probe.frameWindow()!!, java.nio.file.Paths.get(it)) }
                    // `click`: the item with this text is chosen as a click would (the menu closes first).
                    val chosen = args.str("click")?.let { wanted ->
                        menu.components.filterIsInstance<javax.swing.JMenuItem>().firstOrNull { it.text == wanted } ?: throw IllegalStateException("No item $wanted in $items")
                    }
                    if (chosen != null) {
                        javax.swing.MenuSelectionManager.defaultManager().clearSelectedPath()
                        menu.isVisible = false
                        E4Probe.later { chosen.doClick(0) }
                    }
                    items
                } finally {
                    javax.swing.MenuSelectionManager.defaultManager().clearSelectedPath()
                    menu.isVisible = false
                }
            }
        }
        // Diagnostics: the data context of `window` (deviceList etc.) for the data key `key`, and the data providers above it.
        E4Probe.register("dataContext") { args ->
            E4Probe.edt {
                val window = args.str("window") ?: "deviceList"
                val c = treeOf(window) ?: E4Windows.contextComponent(window) ?: throw IllegalStateException("No component")
                val key = com.intellij.openapi.actionSystem.DataKey.create<Any>(args.str("key") ?: "AutoJs6.Device")
                val context = com.intellij.ide.DataManager.getInstance().getDataContext(c)
                val chain = generateSequence(c as java.awt.Component?) { it.parent }.filter {
                    it is com.intellij.openapi.actionSystem.UiDataProvider || it is com.intellij.openapi.actionSystem.DataProvider
                }.map { it.javaClass.name }.toList()
                linkedMapOf("value" to context.getData(key)?.toString(), "selected" to (c as? javax.swing.JList<*>)?.selectedIndex,
                    "selectedValue" to (c as? javax.swing.JList<*>)?.selectedValue?.javaClass?.name, "providers" to chain)
            }
        }
        E4Probe.register("systemDir") { com.intellij.openapi.application.PathManager.getSystemPath() }
        // Bounds (in pixels of a painted picture of `window`) of the components to mask in screenshots: text fields
        // whose text contains `text`, and components whose class name contains `cls`.
        E4Probe.register("maskBounds") { args ->
            E4Probe.edt {
                val window = E4Windows.find(args.str("window") ?: "frame")
                val scale = com.intellij.ui.scale.JBUIScale.sysScale(window).toDouble()
                E4Windows.descendants(window).filter { c ->
                    c.isShowing && ((args.str("text") != null && c is javax.swing.text.JTextComponent && c.text.contains(args.str("text")!!)) ||
                        (args.str("cls") != null && c.javaClass.name.contains(args.str("cls")!!)))
                }.map { c ->
                    val p = javax.swing.SwingUtilities.convertPoint(c, 0, 0, window)
                    listOf((p.x * scale).toInt(), (p.y * scale).toInt(), (c.width * scale).toInt(), (c.height * scale).toInt())
                }.toList()
            }
        }
    }

    private fun treeOf(selector: String): JTree? = when (selector) {
        "projectView" -> E4Windows.target("projectView") as? JTree
        "deviceFiles" -> E4Windows.descendants(E4Windows.target("tw:AutoJs6")).filterIsInstance<JTree>().firstOrNull { it.isShowing }
        else -> null
    }

    /**
     * Tree op on `window` (`deviceFiles`, `projectView` or a window selector): finds the row whose rendered text contains
     * `text` (the `nth` match, below the row matching `under` if given), then `expand`, `collapse`, `select` (adds to the
     * selection with `add`), `enter` (Enter key) or `doubleClick` it. Returns the rows (text, depth, selected, expanded).
     */
    private fun tree(args: JsonObject): Any? {
        val selector = args.str("window") ?: "deviceFiles"
        val tree = treeOf(selector) ?: E4Windows.descendants(E4Windows.target(selector)).filterIsInstance<JTree>().firstOrNull { it.isShowing }
            ?: throw IllegalStateException("No tree in $selector")
        fun text(row: Int): String {
            val path = tree.getPathForRow(row)
            val rc = tree.cellRenderer.getTreeCellRendererComponent(tree, path.lastPathComponent, tree.isRowSelected(row), tree.isExpanded(row), tree.model.isLeaf(path.lastPathComponent), row, false)
            return E4Windows.rendered(rc)
        }
        val wanted = args.str("text")
        if (wanted != null) {
            var from = 0
            args.str("under")?.let { u -> from = (0 until tree.rowCount).firstOrNull { text(it).contains(u) }?.plus(1) ?: throw IllegalStateException("No row $u") }
            val matches = (from until tree.rowCount).filter { text(it).contains(wanted) }
            val row = matches.getOrNull(args.int("nth") ?: 0) ?: throw IllegalStateException("No row '$wanted' among ${(0 until minOf(tree.rowCount, 60)).map(::text)}")
            val path: TreePath = tree.getPathForRow(row)
            if (args.bool("expand") == true) tree.expandPath(path)
            if (args.bool("collapse") == true) tree.collapsePath(path)
            if (args.bool("select") == true || args.bool("enter") == true || args.bool("doubleClick") == true) {
                if (args.bool("add") == true) tree.addSelectionPath(path) else tree.selectionPath = path
                tree.scrollPathToVisible(path)
                tree.requestFocusInWindow()
            }
            if (args.bool("enter") == true) E4Probe.later { E4Ops.dispatchKey(tree, KeyEvent.VK_ENTER, 0) }
            if (args.bool("doubleClick") == true) {
                val b = tree.getRowBounds(row)
                E4Probe.later { E4Ops.doubleClick(tree, b.x + b.width / 2, b.y + b.height / 2) }
            }
        }
        return (0 until minOf(tree.rowCount, 400)).map { r ->
            val p = tree.getPathForRow(r)
            val node = p.lastPathComponent
            linkedMapOf("t" to text(r), "depth" to p.pathCount - 1, "selected" to tree.isRowSelected(r), "expanded" to tree.isExpanded(r),
                "leaf" to tree.model.isLeaf(node), "enabled" to tree.cellRenderer.getTreeCellRendererComponent(tree, node, false, false, false, r, false).isEnabled,
                "foreground" to tree.cellRenderer.getTreeCellRendererComponent(tree, node, false, false, false, r, false).let { c -> fg(c) })
        }
    }

    /** Foreground colors of the colored fragments of a renderer (gray when disconnected, red for errors). */
    private fun fg(c: java.awt.Component): String? {
        val colored = E4Windows.descendants(c).filterIsInstance<com.intellij.ui.SimpleColoredComponent>().firstOrNull() ?: return null
        val out = ArrayList<String>()
        val it = colored.iterator()
        while (it.hasNext()) {
            it.next()
            it.textAttributes.fgColor?.let { col -> out.add(String.format("#%06x", col.rgb and 0xffffff)) }
        }
        return out.distinct().joinToString(",")
    }
}
