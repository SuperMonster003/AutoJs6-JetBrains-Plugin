package io.github.supermonster003.autojs6.jetbrains.companion

import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.vfs.VirtualFile
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle.message
import io.github.supermonster003.autojs6.jetbrains.run.AutoJs6RunAction
import java.nio.file.Path

/**
 * The companion pack actions (P9.2), titled like the commands of the VSCode extension 1.3.0 ("Companion Pack: Inspect"
 * ...). In the submenus "Companion Pack" of the context menus and of Tools > AutoJs6 they show the short text ("Inspect").
 *
 * A context menu acts on the clicked `.aj6pack` (and hides the action for other files); other places (Tools menu, Find
 * Action, shortcuts) choose the pack in a file chooser first.
 */
abstract class CompanionAction : DumbAwareAction() {

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    /** The bundle key of the text in the submenus. */
    protected abstract val shortTextKey: String

    /** Whether the action works on a pack (Inspect, Deploy); Make does not, so context menus never show it. */
    protected open val usesPack: Boolean get() = true

    override fun update(e: AnActionEvent) {
        e.presentation.text = if (isMenu(e)) message(shortTextKey) else templatePresentation.text
        e.presentation.isEnabledAndVisible = when {
            e.project == null -> false
            AutoJs6RunAction.isContextMenu(e) -> usesPack && clickedPack(e) != null
            else -> true
        }
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val service = CompanionService.getInstance(project)
        if (!usesPack) {
            perform(service, null)
            return
        }
        val pack = if (AutoJs6RunAction.isContextMenu(e)) clickedPack(e)?.toNioPath() else service.choosePack()
        perform(service, pack ?: return)
    }

    protected abstract fun perform(service: CompanionService, pack: Path?)

    companion object {
        /** The one local `.aj6pack` the context menu was opened on, if any. */
        fun clickedPack(e: AnActionEvent): VirtualFile? {
            val files = e.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY)?.toList() ?: listOfNotNull(e.getData(CommonDataKeys.VIRTUAL_FILE))
            return files.singleOrNull()?.takeIf { it.isInLocalFileSystem && CompanionPackFileType.matches(it) }
        }

        fun isMenu(e: AnActionEvent): Boolean = AutoJs6RunAction.isContextMenu(e) || e.place == ActionPlaces.MAIN_MENU
    }
}

/** "Companion Pack: Inspect" (P9.3). */
class CompanionInspectAction : CompanionAction() {
    override val shortTextKey: String get() = "companion.action.inspect.short"

    override fun perform(service: CompanionService, pack: Path?) {
        service.inspect(pack ?: return)
    }
}

/** "Companion Pack: Deploy to Devices" (P9.4). */
class CompanionDeployAction : CompanionAction() {
    override val shortTextKey: String get() = "companion.action.deploy.short"

    override fun perform(service: CompanionService, pack: Path?) {
        service.deploy(pack ?: return)
    }
}

/** "Companion Pack: Make" (P9.5). */
class CompanionMakeAction : CompanionAction() {
    override val shortTextKey: String get() = "companion.action.make.short"

    override val usesPack: Boolean get() = false

    override fun perform(service: CompanionService, pack: Path?) {
        service.make()
    }
}

/** The submenu "Companion Pack" of the project view and editor tab context menus: only for a `.aj6pack`. */
class CompanionPopupGroup : DefaultActionGroup(), DumbAware {

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project != null && CompanionAction.clickedPack(e) != null
    }
}
