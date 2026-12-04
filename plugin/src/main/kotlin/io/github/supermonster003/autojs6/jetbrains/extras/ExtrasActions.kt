package io.github.supermonster003.autojs6.jetbrains.extras

import com.intellij.ide.BrowserUtil
import com.intellij.ide.scratch.ScratchFileService
import com.intellij.ide.scratch.ScratchRootType
import com.intellij.lang.Language
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.PlatformCoreDataKeys
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.fileTypes.LanguageFileType
import com.intellij.openapi.fileTypes.PlainTextLanguage
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import io.github.supermonster003.autojs6.jetbrains.connection.toolwindow.AutoJs6StatusBarWidget
import io.github.supermonster003.autojs6.jetbrains.project.AutoJs6Projects
import io.github.supermonster003.autojs6.jetbrains.run.ScriptSources

/** "View Online Documentation" (P6.6, extension command `viewDocument`): opens the AutoJs6 documentation in the browser. */
class ViewDocumentAction : DumbAwareAction() {

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun actionPerformed(e: AnActionEvent) = browser(DOCS_URL)

    companion object {
        const val DOCS_URL: String = "https://supermonster003.github.io/AutoJs6-Documentation/"

        /** Opens a URL; tests replace it so that no browser starts. */
        @Volatile
        var browser: (String) -> Unit = { BrowserUtil.browse(it) }
    }
}

/**
 * "New AutoJs6 Script File" (P6.6, extension command `newUntitledFile`): a JavaScript scratch file (`autojs6.js`,
 * `autojs6_1.js`, ...) opened in the editor. Scratch files are the IDE's counterpart of VSCode's untitled files: they
 * need no project directory, and the run and save actions accept them like any script.
 */
class NewScriptFileAction : DumbAwareAction() {

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabled = e.project != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val file = create(project) ?: return
        OpenFileDescriptor(project, file).navigate(true)
    }

    companion object {
        const val FILE_NAME: String = "autojs6.js"

        /** Creates the scratch file; `null` when the IDE cannot (it logs why). */
        fun create(project: Project): VirtualFile? {
            val type = FileTypeManager.getInstance().getFileTypeByFileName(FILE_NAME)
            val language: Language = (type as? LanguageFileType)?.language ?: PlainTextLanguage.INSTANCE
            return ScratchRootType.getInstance().createScratchFile(project, FILE_NAME, language, "", ScratchFileService.Option.create_new_always)
        }
    }
}

/** "Select Device..." (P6.6, extension command `selectDevice`): the device list of the status bar, then the actions of the chosen device. */
class SelectDeviceAction : DumbAwareAction() {

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabled = e.project != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val component = e.getData(PlatformCoreDataKeys.CONTEXT_COMPONENT)
        AutoJs6StatusBarWidget.showDevicesPopup(project, component) { it.showCenteredInCurrentWindow(project) }
    }
}

/**
 * The buttons of the extension's editor title bar (P6.6): connect, run, stop, stop all, save, run project, save project,
 * new project. Shown in the floating toolbar at the top right of the editor (`EditorContextBarMenu`) when the file is a
 * script with an engine extension or the `project.json` of an AutoJs6 project (T146), so other editors stay unchanged.
 *
 * The children are looked up by id: the project actions belong to the `project` package (P4), and an id that is not
 * registered is left out instead of failing to load the plugin.
 */
class EditorToolbarGroup : ActionGroup(), DumbAware {

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project != null && appliesTo(e.getData(CommonDataKeys.VIRTUAL_FILE))
    }

    override fun getChildren(e: AnActionEvent?): Array<AnAction> {
        val manager = ActionManager.getInstance()
        return BUTTONS.mapNotNull { manager.getAction(it) }.toTypedArray()
    }

    companion object {
        /** In the order of the extension's `editor/title` menu. */
        val BUTTONS: List<String> = listOf(
            "AutoJs6.ConnectDevice",
            "AutoJs6.RunScript",
            "AutoJs6.StopScript",
            "AutoJs6.StopAllScripts",
            "AutoJs6.SaveToDevice",
            ExtrasActionIds.RUN_PROJECT,
            ExtrasActionIds.SAVE_PROJECT,
            ExtrasActionIds.NEW_PROJECT,
        )

        fun appliesTo(file: VirtualFile?): Boolean = ScriptSources.isRunnableScript(file) || AutoJs6Projects.isProjectConfig(file)
    }
}
