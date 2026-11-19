package io.github.supermonster003.autojs6.jetbrains.project

import com.intellij.ide.util.projectWizard.WebProjectTemplate
import com.intellij.ide.util.projectWizard.WebTemplateNewProjectWizard
import com.intellij.ide.util.projectWizard.SettingsStep
import com.intellij.ide.wizard.GeneratorNewProjectWizard
import com.intellij.openapi.module.Module
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.platform.ProjectGeneratorPeer
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Icons
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JPanel

/**
 * "AutoJs6" in the New Project dialogs of the IDEs (P4.2): WebStorm, PyCharm and the other IDEs that list
 * `directoryProjectGenerator`s use this directly, IntelliJ IDEA through [AutoJs6NewProjectWizard]. The project folder
 * gets the template; files that are there already stay.
 */
class AutoJs6ProjectGenerator : WebProjectTemplate<Any>() {

    override fun getId(): String = ID

    override fun getName(): String = AutoJs6Bundle.message("project.generator.name")

    override fun getDescription(): String = AutoJs6Bundle.message("project.generator.description")

    override fun getIcon(): Icon = AutoJs6Icons.AutoJs6

    override fun getLogo(): Icon = AutoJs6Icons.AutoJs6

    override fun generateProject(project: Project, baseDir: VirtualFile, settings: Any, module: Module) {
        val dir = baseDir.toNioPath()
        if (NewProjects.copy(project, dir) == null) return
        NewProjects.whenOpened(project) { NewProjects.welcome(project, dir) }
    }

    override fun createPeer(): ProjectGeneratorPeer<Any> = Peer()

    /** No settings of its own: the folder and the name come from the dialog. */
    private class Peer : ProjectGeneratorPeer<Any> {
        private val panel = JPanel()

        override fun getComponent(): JComponent = panel

        override fun buildUI(settingsStep: SettingsStep) = Unit

        override fun getSettings(): Any = Unit

        override fun validate(): ValidationInfo? = null

        override fun isBackgroundJobRunning(): Boolean = false
    }

    companion object {
        const val ID: String = "AutoJs6"
    }
}

/** The AutoJs6 generator in the New Project dialog of IntelliJ IDEA (P4.2). */
class AutoJs6NewProjectWizard : GeneratorNewProjectWizard by WebTemplateNewProjectWizard(AutoJs6ProjectGenerator())
