package io.github.supermonster003.autojs6.jetbrains.project

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DataKey
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.vfs.VirtualFile
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import java.nio.file.Path

/**
 * "New AutoJs6 Project...": copies the project template into an empty or new folder (P4.2). The folder comes from
 * [TARGET_DIR] when a caller has one (P6), otherwise from a folder chooser that starts at the selected folder.
 */
class NewProjectAction : DumbAwareAction() {

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project
        val preset = e.getData(TARGET_DIR)
        val dir = preset ?: choose(e) ?: return
        NewProjects.create(project, dir)
    }

    private fun choose(e: AnActionEvent): Path? {
        val descriptor = FileChooserDescriptorFactory.createSingleFolderDescriptor()
            .withTitle(AutoJs6Bundle.message("project.new.title"))
            .withDescription(AutoJs6Bundle.message("project.new.choose"))
        val selected: VirtualFile? = e.getData(CommonDataKeys.VIRTUAL_FILE)?.let { if (it.isDirectory) it else it.parent }
        val folder = FileChooser.chooseFile(descriptor, e.project, selected?.takeIf { it.isInLocalFileSystem }) ?: return null
        return folder.takeIf { it.isInLocalFileSystem }?.toNioPath()
    }

    companion object {
        /** Folder for the new project, so that no chooser is shown. */
        @JvmField
        val TARGET_DIR: DataKey<Path> = DataKey.create("AutoJs6.NewProject.TargetDir")
    }
}
