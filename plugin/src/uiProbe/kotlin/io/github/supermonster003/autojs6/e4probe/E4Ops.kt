package io.github.supermonster003.autojs6.e4probe

import com.google.gson.JsonObject
import com.intellij.codeInsight.completion.CodeCompletionHandlerBase
import com.intellij.codeInsight.completion.CompletionType
import com.intellij.codeInsight.daemon.impl.DaemonCodeAnalyzerImpl
import com.intellij.codeInsight.daemon.impl.HighlightInfo
import com.intellij.codeInsight.lookup.LookupManager
import com.intellij.diagnostic.MessagePool
import com.intellij.execution.ui.RunContentManager
import com.intellij.ide.IdeEventQueue
import com.intellij.ide.projectView.ProjectView
import com.intellij.ide.util.PropertiesComponent
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.notification.Notification
import com.intellij.notification.NotificationsManager
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.KeyboardShortcut
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.keymap.KeymapManager
import com.intellij.openapi.keymap.ex.KeymapManagerEx
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.IdeFocusManager
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.openapi.wm.WindowManager
import com.intellij.psi.PsiDocumentManager
import io.github.supermonster003.autojs6.e4probe.E4Windows.bool
import io.github.supermonster003.autojs6.e4probe.E4Windows.int
import io.github.supermonster003.autojs6.e4probe.E4Windows.str
import java.awt.Component
import java.awt.Frame
import java.awt.event.KeyEvent
import javax.swing.AbstractButton
import javax.swing.JCheckBox
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.JMenu
import javax.swing.JMenuItem
import javax.swing.JPopupMenu
import javax.swing.JSeparator
import javax.swing.KeyStroke
import javax.swing.MenuSelectionManager
import javax.swing.text.JTextComponent

/** Ops for menus, dialogs, editors, tool windows, keymaps, themes and the IDE's own state. */
internal object E4Ops {
    private fun project(): Project = E4Probe.currentProject() ?: throw IllegalStateException("No open project")

    fun register() {
        E4Probe.register("menu") { args -> E4Probe.touchInput(); E4Probe.edt { menu(args) } }
        E4Probe.register("click") { args -> click(args) }
        E4Probe.register("check") { args -> E4Probe.edt { check(args) } }
        E4Probe.register("setField") { args -> E4Probe.edt { setField(args) } }
        E4Probe.register("selectItem") { args -> E4Probe.edt { selectItem(args) } }
        // "Always Select Opened File" of the Project view pane (`on`); returns the state before.
        E4Probe.register("autoscroll") { args ->
            E4Probe.edt {
                val view = com.intellij.ide.projectView.ProjectView.getInstance(project())
                val pane = com.intellij.ide.projectView.impl.ProjectViewPane.ID
                val before = view.isAutoscrollFromSource(pane)
                val setter = view.javaClass.methods.firstOrNull { it.name == "setAutoscrollFromSource" && it.parameterCount == 2 }
                    ?: throw IllegalStateException("No setAutoscrollFromSource in ${view.javaClass.name}")
                setter.invoke(view, args.bool("on") == true, pane)
                before
            }
        }
        // The info text of the status bar (StatusBar.Info.set; painted, not a label).
        E4Probe.register("statusInfo") { E4Probe.edt { com.intellij.openapi.wm.WindowManager.getInstance().getStatusBar(project())?.info } }
        // Expands the folded groups (collapsibleGroup of the UI DSL) of `window` titled `text` (every one without `text`);
        // returns the titles of the groups it expanded.
        E4Probe.register("expandGroups") { args ->
            E4Probe.edt {
                val root = E4Windows.target(args.str("window") ?: "dialog")
                val text = args.str("text")
                E4Windows.descendants(root).filter { it.javaClass.name.contains("CollapsibleTitledSeparator") }.mapNotNull { c ->
                    val title = E4Windows.plainText(runCatching { c.javaClass.getMethod("getText").invoke(c) as? String }.getOrNull())
                    if (text != null && title != text) return@mapNotNull null
                    val expand = c.javaClass.methods.firstOrNull { it.name == "setExpanded" && it.parameterCount == 1 } ?: return@mapNotNull null
                    expand.invoke(c, true)
                    title ?: ""
                }.toList().also { (root as? java.awt.Container)?.revalidate() }
            }
        }
        E4Probe.register("key") { args -> key(args) }
        E4Probe.register("showToolWindow") { args ->
            E4Probe.edt {
                val tw = ToolWindowManager.getInstance(project()).getToolWindow(args.str("id")!!) ?: throw IllegalStateException("No tool window ${args.str("id")}")
                if (args.bool("hide") == true) tw.hide(null) else tw.show(null)
                linkedMapOf("visible" to tw.isVisible, "contents" to tw.contentManager.contents.map { it.displayName }, "selected" to tw.contentManager.selectedContent?.displayName)
            }
        }
        E4Probe.register("selectContent") { args ->
            E4Probe.edt {
                val tw = ToolWindowManager.getInstance(project()).getToolWindow(args.str("id")!!)!!
                val content = tw.contentManager.contents.firstOrNull { it.displayName == args.str("name") } ?: throw IllegalStateException("No content ${args.str("name")} among ${tw.contentManager.contents.map { it.displayName }}")
                tw.contentManager.setSelectedContent(content)
                true
            }
        }
        E4Probe.register("openFile") { args -> E4Probe.edt { openFile(args) } }
        E4Probe.register("editor") { E4Probe.edt { editorState() } }
        E4Probe.register("setText") { args -> E4Probe.edtWrite { setText(args) } }
        E4Probe.register("saveAll") { E4Probe.edtWrite { FileDocumentManager.getInstance().saveAllDocuments(); true } }
        E4Probe.register("closeEditors") { E4Probe.edt { FileEditorManager.getInstance(project()).openFiles.forEach { FileEditorManager.getInstance(project()).closeFile(it) }; true } }
        // The open editor tabs (their names; a diff opened as a tab is one of them); `close` closes those containing it.
        E4Probe.register("tabs") { args ->
            E4Probe.edt {
                val manager = FileEditorManager.getInstance(project())
                val close = args.str("close")
                val files = manager.openFiles.toList()
                if (close != null) files.filter { it.presentableName.contains(close) || it.name.contains(close) }.forEach { manager.closeFile(it) }
                files.map { it.presentableName }
            }
        }
        E4Probe.register("highlights") { E4Probe.edt { highlights() } }
        E4Probe.register("lineMarkers") { E4Probe.edt { lineMarkers() } }
        E4Probe.register("complete") { args -> E4Probe.edt { complete(args) } }
        E4Probe.register("consoles") { args -> E4Probe.edt { consoles(E4Windows.target(args.str("window") ?: "tw:AutoJs6 Log"), args.bool("full") == true) } }
        E4Probe.register("runContents") { E4Probe.edt { runContents() } }
        E4Probe.register("keymap") { args -> E4Probe.edt { keymap(args) } }
        E4Probe.register("settings") { args ->
            val name = args.str("name")!!
            E4Probe.later { ShowSettingsUtil.getInstance().showSettingsDialog(project(), name) }
            true
        }
        E4Probe.register("frameBounds") { args ->
            E4Probe.edt {
                // `window`: another window (a diff window, a dialog) instead of the project frame.
                val frame = args.str("window")?.let { E4Windows.find(it) } ?: E4Probe.frameWindow()!!
                (frame as? Frame)?.extendedState = Frame.NORMAL
                frame.setBounds(args.int("x") ?: 40, args.int("y") ?: 40, args.int("w")!!, args.int("h")!!)
                frame.validate()
                listOf(frame.x, frame.y, frame.width, frame.height)
            }
        }
        // Moves `window` (a dialog) over the middle of the project frame, its size kept (top-aligned when taller).
        E4Probe.register("center") { args ->
            E4Probe.edt {
                val window = E4Windows.find(args.str("window")!!)
                val frame = E4Probe.frameWindow()!!
                window.setLocation(frame.x + (frame.width - window.width) / 2, frame.y + maxOf(0, (frame.height - window.height) / 2))
                listOf(window.x - frame.x, window.y - frame.y, window.width, window.height)
            }
        }
        E4Probe.register("expireNotifications") {
            E4Probe.edt {
                NotificationsManager.getNotificationsManager().getNotificationsOfType(Notification::class.java, null).forEach { it.expire() }
                true
            }
        }
        E4Probe.register("ideErrors") { args -> E4Probe.edt { ideErrors(args) } }
        E4Probe.register("projectView") { args ->
            // The selection is made asynchronously; wait for it, so that the next action's context has the file.
            val done = E4Probe.edt { projectView(args) } as? com.intellij.openapi.util.ActionCallback
            val deadline = System.currentTimeMillis() + 10_000
            while (done != null && !done.isProcessed && System.currentTimeMillis() < deadline) Thread.sleep(100)
            done?.isDone ?: true
        }
        E4Probe.register("property") { args ->
            val props = PropertiesComponent.getInstance()
            args.str("set")?.let { props.setValue(args.str("key")!!, it) }
            props.getValue(args.str("key")!!)
        }
        E4Probe.register("focusOwner") {
            E4Probe.edt {
                val owner = IdeFocusManager.getGlobalInstance().focusOwner
                linkedMapOf("class" to owner?.javaClass?.name, "editor" to (owner != null && FileEditorManager.getInstance(project()).selectedTextEditor?.contentComponent === owner))
            }
        }
        E4Probe.register("stripeIcons") { E4Probe.edt { stripeIcons() } }
    }

    /**
     * The tool window buttons of the frame's stripes (new UI: `SquareStripeButton`, classic UI: `StripeButton`): title,
     * icon size, how many pixels the icon paints (an icon that failed to load paints one black pixel), and the icon's
     * description (the resource path for `CachedImageIcon`).
     */
    private fun stripeIcons(): List<Map<String, Any?>> {
        val frame = E4Probe.frameWindow() ?: throw IllegalStateException("No frame")
        val buttons = com.intellij.util.ui.UIUtil.uiTraverser(frame).filter(JComponent::class.java)
            .filter { it.isShowing && (it.javaClass.simpleName == "SquareStripeButton" || it.javaClass.simpleName == "StripeButton") }.toList()
        return buttons.map { button ->
            val presentation = (button as? com.intellij.openapi.actionSystem.impl.ActionButton)?.presentation
            val icon = presentation?.icon ?: (button as? AbstractButton)?.icon
            val title = presentation?.text ?: (button as? AbstractButton)?.text
            var painted = 0
            if (icon != null && icon.iconWidth > 0 && icon.iconHeight > 0) {
                val image = com.intellij.util.ui.ImageUtil.createImage(button.graphicsConfiguration, icon.iconWidth, icon.iconHeight, java.awt.image.BufferedImage.TYPE_INT_ARGB)
                val g = image.createGraphics()
                try { icon.paintIcon(button, g, 0, 0) } finally { g.dispose() }
                val raw = com.intellij.util.ui.ImageUtil.toBufferedImage(image)
                for (y in 0 until raw.height) for (x in 0 until raw.width) if ((raw.getRGB(x, y) ushr 24) > 0) painted++
            }
            // The resource path of a CachedImageIcon's loader, else the icon's own description.
            val description = icon?.toString()
            val path = description?.let { Regex("path=([^,)]+\\.(?:svg|png))").find(it)?.groupValues?.get(1) }
            linkedMapOf("title" to title, "class" to button.javaClass.simpleName, "width" to icon?.iconWidth, "height" to icon?.iconHeight,
                "painted" to painted, "icon" to (path ?: description?.take(160)))
        }
    }

    /**
     * Shows the context menu of action group `group` (or of `EditorPopupMenu` / `ProjectViewPopupMenu`) for the component
     * of `target`, reads its items (text, enabled, shortcut, separators), opens the submenus named in `expand` (a `/` path)
     * and reads theirs, optionally paints it, and closes it. Nothing is clicked: the menu is the real one the IDE builds.
     */
    private fun menu(args: JsonObject): Any? {
        val group = ActionManager.getInstance().getAction(args.str("group")!!) as? ActionGroup ?: throw IllegalArgumentException("No group ${args.str("group")}")
        val place = args.str("place") ?: ActionPlaces.EDITOR_POPUP
        val invoker = E4Windows.contextComponent(args.str("target") ?: "frame") ?: throw IllegalStateException("No component for ${args.str("target")}")
        val popup = ActionManager.getInstance().createActionPopupMenu(place, group).component
        popup.show(invoker, 10, 10)
        val result = ArrayList<Any?>()
        try {
            var menu: JPopupMenu = popup
            result.add(items(menu))
            val path = args.str("expand")?.split('/')?.filter { it.isNotBlank() } ?: emptyList()
            for (name in path) {
                val sub = menu.components.filterIsInstance<JMenu>().firstOrNull { it.text == name } ?: throw IllegalStateException("No submenu $name in ${items(menu)}")
                sub.doClick(0)
                IdeEventQueue.getInstance().flushQueue()
                menu = sub.popupMenu
                result.add(items(menu))
            }
            args.str("paint")?.let { E4Windows.paint(WindowManager.getInstance().getFrame(project())!!, java.nio.file.Paths.get(it)) }
        } finally {
            MenuSelectionManager.defaultManager().clearSelectedPath()
            popup.isVisible = false
        }
        return result
    }

    private fun items(menu: JPopupMenu): List<Map<String, Any?>> = menu.components.mapNotNull { c ->
        when (c) {
            is JSeparator -> mapOf("separator" to true)
            is JMenu -> linkedMapOf("text" to c.text, "enabled" to c.isEnabled, "submenu" to true, "icon" to (c.icon != null))
            is JMenuItem -> linkedMapOf("text" to c.text, "enabled" to c.isEnabled, "shortcut" to c.accelerator?.let(KeymapUtilShim::text), "icon" to (c.icon != null))
            else -> null
        }
    }

    /** Clicks the button (or toolbar action button) with text `text` in `window`, without waiting (it may open a dialog). */
    private fun click(args: JsonObject): Any? {
        val text = args.str("text")!!
        val found = E4Probe.edt {
            val root = E4Windows.target(args.str("window") ?: "dialog")
            E4Windows.descendants(root).firstOrNull { c ->
                c.isShowing && when (c) {
                    is AbstractButton -> E4Windows.plainText(c.text) == text || c.accessibleContext?.accessibleName == text
                    is com.intellij.ui.InplaceButton -> c.toolTipText == text || c.accessibleContext?.accessibleName == text
                    // `contains`: toolbar buttons whose text names the configuration (Rerun 'main.js').
                    is com.intellij.openapi.actionSystem.impl.ActionButton -> c.presentation.text == text || c.accessibleContext?.accessibleName == text ||
                        (args.bool("contains") == true && c.presentation.text?.contains(text) == true)
                    is com.intellij.ui.components.labels.LinkLabel<*> -> c.text == text
                    is com.intellij.ui.components.ActionLink -> c.text == text
                    // Editor notification banners (EditorNotificationPanel.createActionLabel).
                    is com.intellij.ui.HyperlinkLabel -> E4Windows.plainText(c.text) == text
                    else -> false
                }
            } ?: throw IllegalStateException("No button '$text' in ${args.str("window")}")
        }
        // Toolbar buttons (ToolbarDecorator's Remove, ...) update their enabled state on input only.
        if (found is com.intellij.openapi.actionSystem.impl.ActionButton) {
            E4Probe.touchInput()
            Thread.sleep(500)
        }
        // `sync`: click on the EDT and wait, returning what the click threw (diagnosis of a click without effect).
        if (args.bool("sync") == true && found is AbstractButton) {
            return E4Probe.edt { runCatching { found.doClick() }.exceptionOrNull()?.let { "${it.javaClass.name}: ${it.message}" } ?: "clicked" }
        }
        E4Probe.later {
            when (found) {
                is AbstractButton -> found.doClick()
                is com.intellij.ui.InplaceButton -> found.doClick()
                is com.intellij.openapi.actionSystem.impl.ActionButton -> found.click()
                is com.intellij.ui.components.labels.LinkLabel<*> -> found.doClick()
                is com.intellij.ui.HyperlinkLabel -> found.doClick()
            }
        }
        return true
    }

    private fun check(args: JsonObject): Any? {
        val root = E4Windows.target(args.str("window") ?: "dialog")
        val box = E4Windows.descendants(root).filterIsInstance<JCheckBox>().firstOrNull { E4Windows.plainText(it.text) == args.str("text") }
            ?: throw IllegalStateException("No check box ${args.str("text")}")
        if (box.isSelected != args.bool("selected")) box.doClick().also { E4Windows.nudge(box) }
        return box.isSelected
    }

    /** Sets the `index`-th text field (not editors, not password fields unless `password`) of `window`. */
    private fun setField(args: JsonObject): Any? {
        val root = E4Windows.target(args.str("window") ?: "dialog")
        val password = args.bool("password") == true
        val fields = E4Windows.descendants(root).filterIsInstance<JTextComponent>()
            .filter { it.isShowing && it !is com.intellij.openapi.editor.impl.EditorComponentImpl && ((it is javax.swing.JPasswordField) == password) }.toList()
        // `match`: the field whose current text is this, editor-based fields (EditorTextField, as the New Project wizard
        // has them in 2026.3) included.
        args.str("match")?.let { match ->
            fields.firstOrNull { it.text == match }?.let { it.text = args.str("text"); E4Windows.nudge(it); return it.text.length }
            val editor = E4Windows.descendants(root).filterIsInstance<com.intellij.ui.EditorTextField>().firstOrNull { it.isShowing && it.text == match }
                ?: throw IllegalStateException("No text field with '$match' among ${fields.map { it.text }}")
            // A document change: in a write-safe context, so later (the caller waits a moment).
            val text = args.str("text") ?: ""
            E4Probe.later { editor.text = text }
            return text.length
        }
        // `before`: the field right above the comment that starts with this text (a settings row and its comment).
        args.str("before")?.let { before ->
            val all = E4Windows.descendants(root).filterIsInstance<JTextComponent>().filter { it.isShowing }.toList()
            val at = all.indexOfFirst { (E4Windows.plainText(it.text) ?: "").startsWith(before) }
            val field = all.getOrNull(at - 1)?.takeIf { at > 0 && it !is javax.swing.JEditorPane }
                ?: throw IllegalStateException("No text field before '$before' among ${all.map { E4Windows.plainText(it.text)?.take(30) }}")
            field.text = args.str("text")
            E4Windows.nudge(field)
            return field.text.length
        }
        val field = fields.getOrNull(args.int("index") ?: 0) ?: throw IllegalStateException("No text field ${args.int("index")} among ${fields.size}")
        field.text = args.str("text")
        E4Windows.nudge(field)
        return field.text.length
    }

    /** Selects the list item whose rendered text contains `text` in `window`; `enter` then sends Enter to the list. */
    private fun selectItem(args: JsonObject): Any? {
        val root = E4Windows.target(args.str("window") ?: "popup")
        val lists = E4Windows.descendants(root).filterIsInstance<JList<*>>().filter { it.isShowing }.toList()
        for (list in lists) {
            val index = E4Windows.listItems(list).indexOfFirst { it.contains(args.str("text")!!) }
            if (index < 0) continue
            list.selectedIndex = index
            list.ensureIndexIsVisible(index)
            if (args.bool("enter") == true) {
                // A list popup chooses its selected item itself; other lists get the Enter key.
                val popup = com.intellij.openapi.ui.popup.util.PopupUtil.getPopupContainerFor(list)
                if (popup is com.intellij.ui.popup.list.ListPopupImpl) E4Probe.later { popup.handleSelect(true) }
                else E4Probe.later { dispatchKey(list, KeyEvent.VK_ENTER, 0) }
            } else if (args.bool("doubleClick") == true) {
                val bounds = list.getCellBounds(index, index)
                E4Probe.later { doubleClick(list, bounds.x + 5, bounds.y + bounds.height / 2) }
            }
            return index
        }
        throw IllegalStateException("No list item containing '${args.str("text")}'")
    }

    /**
     * Sends a key press to `target` (default: the focused component) through the IDE's event queue, so that keymaps and
     * shortcuts apply as for a typed key. `keyCode` is a KeyEvent.VK_* value, `modifiers` the InputEvent.*_DOWN_MASK bits.
     */
    private fun key(args: JsonObject): Any? {
        val code = args.int("keyCode")!!
        val modifiers = args.int("modifiers") ?: 0
        // A shortcut's action reads the data context, which stays cached until the next input event through the IDE's
        // queue: without one, Ctrl+Shift+F10 right after opening another file ran in the context of the previous one.
        if (!com.intellij.openapi.application.ApplicationManager.getApplication().isDispatchThread) E4Probe.touchInput()
        E4Probe.later {
            val target = args.str("target")?.let { E4Windows.contextComponent(it) } ?: IdeFocusManager.getGlobalInstance().focusOwner
            if (target != null) {
                // Through the IDE's focus manager, so that it also becomes the frame's last focused component (a tool window
                // shown before keeps it otherwise).
                E4Probe.currentProject()?.let { com.intellij.openapi.wm.IdeFocusManager.getInstance(it).requestFocus(target, true) }
                    ?: (target as? JComponent)?.requestFocusInWindow()
                dispatchKey(target, code, modifiers)
            }
        }
        return true
    }

    /**
     * Posts a key press and release for [target] to the event queue (the IDE's queue dispatches them with its keymap);
     * dispatching them directly from inside another event breaks the thread context of 2024.2.
     */
    fun dispatchKey(target: Component, code: Int, modifiers: Int) {
        // The IDE window is usually not focused (the maintainer keeps working): events posted to the queue would be
        // retargeted to a focus owner that does not exist. So the keymap dispatcher gets the event first (shortcuts,
        // with the target as context), then the target itself (its own key bindings, e.g. Enter in a list).
        val now = System.currentTimeMillis()
        for ((id, time) in listOf(KeyEvent.KEY_PRESSED to now, KeyEvent.KEY_RELEASED to now + 20)) {
            val e = KeyEvent(target, id, time, modifiers, code, KeyEvent.CHAR_UNDEFINED)
            val handled = runCatching { IdeEventQueue.getInstance().keyEventDispatcher.dispatchKeyEvent(e) }.getOrDefault(false)
            if (!handled && !e.isConsumed) target.dispatchEvent(e)
        }
    }

    /**
     * Two clicks of the left button at ([x], [y]) of [target], dispatched to it: DoubleClickListener (ClickListener) counts
     * the presses itself, so a single event with clickCount 2 is not a double click for it.
     */
    fun doubleClick(target: Component, x: Int, y: Int) {
        val now = System.currentTimeMillis()
        for (count in 1..2) {
            for (id in listOf(java.awt.event.MouseEvent.MOUSE_PRESSED, java.awt.event.MouseEvent.MOUSE_RELEASED, java.awt.event.MouseEvent.MOUSE_CLICKED)) {
                val mask = if (id == java.awt.event.MouseEvent.MOUSE_PRESSED) java.awt.event.InputEvent.BUTTON1_DOWN_MASK else 0
                target.dispatchEvent(java.awt.event.MouseEvent(target, id, now + count * 40, mask, x, y, count, false, java.awt.event.MouseEvent.BUTTON1))
            }
        }
    }

    /** KEY_TYPED events for [text] straight to [target] (speed search, filters, typing into an editor). */
    fun typeText(target: Component, text: String) {
        for (ch in text) target.dispatchEvent(KeyEvent(target, KeyEvent.KEY_TYPED, System.currentTimeMillis(), 0, KeyEvent.VK_UNDEFINED, ch))
    }

    private fun file(path: String): VirtualFile = LocalFileSystem.getInstance().refreshAndFindFileByPath(path.replace('\\', '/'))
        ?: throw IllegalStateException("No file $path")

    private fun openFile(args: JsonObject): Any? {
        val project = project()
        val editor = FileEditorManager.getInstance(project).openTextEditor(OpenFileDescriptor(project, file(args.str("path")!!), (args.int("line") ?: 1) - 1, 0), args.bool("focus") != false)
        return editor != null
    }

    private fun editorState(): Any? {
        val project = project()
        val manager = FileEditorManager.getInstance(project)
        val editor = manager.selectedTextEditor
        val file = manager.selectedFiles.firstOrNull()
        return linkedMapOf(
            "file" to file?.path,
            "presentableName" to file?.presentableName,
            "tabTitle" to file?.let { com.intellij.openapi.fileEditor.impl.EditorTabPresentationUtil.getEditorTabTitle(project, it) },
            "tooltip" to file?.let { (manager as? com.intellij.openapi.fileEditor.ex.FileEditorManagerEx)?.let { _ -> tabTooltip(project, it) } },
            "modified" to (editor != null && FileDocumentManager.getInstance().isDocumentUnsaved(editor.document)),
            "text" to editor?.document?.text?.take(4000),
            "caretLine" to editor?.caretModel?.logicalPosition?.line?.plus(1),
            "open" to manager.openFiles.map { it.presentableName },
            "writable" to file?.isWritable,
            // Editor notification banners (EditorNotificationPanel) shown above the selected editor.
            "banners" to E4Windows.descendants(WindowManager.getInstance().getFrame(project)!!)
                .filter { it is com.intellij.ui.EditorNotificationPanel && it.isShowing }
                .map { E4Windows.texts(it) }.toList(),
        )
    }

    /** The tooltip of an editor tab, as the editor tab title providers of the platform give it. */
    private fun tabTooltip(project: Project, file: VirtualFile): String? = try {
        val ep = com.intellij.openapi.fileEditor.impl.EditorTabTitleProvider.EP_NAME
        ep.extensionList.firstNotNullOfOrNull { provider ->
            provider.javaClass.methods.firstOrNull { it.name == "getEditorTabTooltipText" && it.parameterCount == 2 }?.invoke(provider, project, file) as? String
        }
    } catch (e: Exception) {
        "error: $e"
    }

    /** Replaces the text of the selected editor without saving (the file stays modified). */
    private fun setText(args: JsonObject): Any? {
        val project = project()
        val editor = FileEditorManager.getInstance(project).selectedTextEditor ?: throw IllegalStateException("No editor")
        WriteCommandAction.runWriteCommandAction(project) {
            val doc = editor.document
            if (args.has("append")) doc.insertString(doc.textLength, args.str("append")!!) else doc.setText(args.str("text")!!)
        }
        args.int("caret")?.let { editor.caretModel.moveToOffset(it) }
        args.str("caretAfter")?.let { editor.caretModel.moveToOffset(editor.document.text.indexOf(it) + it.length) }
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        return editor.document.textLength
    }

    private fun highlights(): Any? {
        val project = project()
        val editor = FileEditorManager.getInstance(project).selectedTextEditor ?: throw IllegalStateException("No editor")
        val infos: List<HighlightInfo> = DaemonCodeAnalyzerImpl.getHighlights(editor.document, HighlightSeverity.WEAK_WARNING, project)
        return infos.map { linkedMapOf("severity" to it.severity.name, "text" to it.text, "description" to it.description, "line" to editor.document.getLineNumber(it.startOffset) + 1) }
    }

    private fun lineMarkers(): Any? {
        val project = project()
        val editor = FileEditorManager.getInstance(project).selectedTextEditor ?: throw IllegalStateException("No editor")
        // Line markers (run icons among them) as the gutter draws them: the gutter's renderers per line.
        val out = ArrayList<Map<String, Any?>>()
        for (h in editor.markupModel.allHighlighters + (editor as EditorEx).filteredDocumentMarkupModel.allHighlighters) {
            val renderer = h.gutterIconRenderer ?: continue
            out.add(linkedMapOf("line" to editor.document.getLineNumber(h.startOffset) + 1, "tooltip" to renderer.tooltipText, "class" to renderer.javaClass.name, "actions" to renderer.popupMenuActions?.let { g -> (g as? com.intellij.openapi.actionSystem.DefaultActionGroup)?.childActionsOrStubs?.map { it.templatePresentation.text } }))
        }
        return out
    }

    /** Basic completion at the caret (or after `after`): the lookup strings, and the documentation of `doc` if given. */
    private fun complete(args: JsonObject): Any? {
        val project = project()
        val editor = FileEditorManager.getInstance(project).selectedTextEditor ?: throw IllegalStateException("No editor")
        args.str("after")?.let { editor.caretModel.moveToOffset(editor.document.text.indexOf(it) + it.length) }
        CodeCompletionHandlerBase(CompletionType.BASIC, true, false, true).invokeCompletion(project, editor, 1)
        val lookup = LookupManager.getActiveLookup(editor)
        val items = lookup?.items?.map { item ->
            val p = com.intellij.codeInsight.lookup.LookupElementPresentation()
            item.renderElement(p)
            linkedMapOf("lookup" to item.lookupString, "type" to p.typeText, "tail" to p.tailText)
        } ?: emptyList()
        (lookup as? com.intellij.codeInsight.lookup.impl.LookupImpl)?.hideLookup(true)
        return items
    }

    /** Console editors below [root]: text, the distinct foreground colors per line, and hyperlink ranges. */
    private fun consoles(root: Component, full: Boolean = false): Any? = E4Windows.descendants(root).filterIsInstance<com.intellij.openapi.editor.impl.EditorComponentImpl>().filter { it.isShowing }.map { c ->
        val editor = c.editor
        val doc = editor.document
        val colors = HashMap<Int, MutableSet<String>>()
        for (h in editor.markupModel.allHighlighters + editor.filteredDocumentMarkupModel.allHighlighters) {
            if (!h.isValid) continue
            val line = doc.getLineNumber(h.startOffset) + 1
            val attrs = h.getTextAttributes(editor.colorsScheme)
            attrs?.foregroundColor?.let { colors.getOrPut(line) { HashSet() }.add(String.format("#%06x", it.rgb and 0xffffff)) }
        }
        val support = hyperlinks(c)
        val all = support.getAllHyperlinks(0, doc.textLength).map { h -> linkedMapOf("line" to doc.getLineNumber(h.startOffset) + 1, "text" to doc.getText(com.intellij.openapi.util.TextRange(h.startOffset, h.endOffset)), "info" to com.intellij.execution.impl.EditorHyperlinkSupport.getHyperlinkInfo(h)?.javaClass?.name) }
        linkedMapOf("text" to if (full) doc.text else doc.text.takeLast(8000), "head" to doc.text.take(3000), "lines" to doc.lineCount, "colors" to colors.toSortedMap().mapKeys { it.key.toString() }, "links" to all)
    }.toList()

    /**
     * The hyperlinks of a console editor: the console's own support (EditorHyperlinkSupport.get makes a new, empty one
     * for an editor that has none under its key, which is the case for consoles of recent versions).
     */
    fun hyperlinks(c: com.intellij.openapi.editor.impl.EditorComponentImpl): com.intellij.execution.impl.EditorHyperlinkSupport {
        val console = generateSequence(c as Component?) { it.parent }.filterIsInstance<com.intellij.execution.impl.ConsoleViewImpl>().firstOrNull()
        return console?.hyperlinks ?: com.intellij.execution.impl.EditorHyperlinkSupport.get(c.editor)
    }

    private fun runContents(): Any? = RunContentManager.getInstance(project()).allDescriptors.map { d ->
        val handler = d.processHandler
        linkedMapOf(
            "name" to d.displayName,
            "terminated" to handler?.isProcessTerminated,
            "exitCode" to handler?.exitCode,
            "texts" to d.component?.let { E4Windows.texts(it) },
            "selected" to (RunContentManager.getInstance(project()).selectedContent === d),
            "targets" to E4RunOps.runTargets(handler),
        )
    }

    /** Active keymap (`set` switches it by name), the action ids of `keystroke`, the shortcuts of `action`. */
    private fun keymap(args: JsonObject): Any? {
        val manager = KeymapManagerEx.getInstanceEx()
        args.str("set")?.let { name ->
            val keymap = manager.getKeymap(name) ?: throw IllegalStateException("No keymap $name among ${manager.allKeymaps.map { it.name }}")
            manager.activeKeymap = keymap
        }
        val active = KeymapManager.getInstance().activeKeymap
        return linkedMapOf(
            "active" to active.name,
            "all" to manager.allKeymaps.map { it.name },
            "actionsOf" to args.str("keystroke")?.let { ks ->
                val parts = ks.split(',').map { KeyStroke.getKeyStroke(it.trim()) ?: throw IllegalArgumentException("Bad keystroke $it") }
                active.getActionIds(KeyboardShortcut(parts[0], parts.getOrNull(1))).toList()
            },
            "shortcutsOf" to args.str("action")?.let { id -> active.getShortcuts(id).map { it.toString() } },
        )
    }

    /** Errors of the IDE error reporter (the red badge), optionally only those that mention `filter`. */
    private fun ideErrors(args: JsonObject): Any? {
        val filter = args.str("filter")
        return MessagePool.getInstance().getFatalErrors(true, true).map { m ->
            linkedMapOf("message" to m.message, "throwable" to m.throwableText.take(3000))
        }.filter { filter == null || it.toString().contains(filter) }
    }

    /** Project view: select `select` (a file path) and return the visible rows. */
    private fun projectView(args: JsonObject): Any? {
        val project = project()
        val view = ProjectView.getInstance(project)
        com.intellij.openapi.wm.ToolWindowManager.getInstance(project).getToolWindow("Project")?.show()
        return args.str("select")?.let { path -> view.selectCB(null, file(path), true) }
    }

    private object KeymapUtilShim {
        fun text(ks: KeyStroke): String = com.intellij.openapi.keymap.KeymapUtil.getKeystrokeText(ks)
    }
}
