package io.github.supermonster003.autojs6.jetbrains.run

import com.intellij.execution.actions.ConfigurationContext
import com.intellij.execution.actions.ConfigurationFromContext
import com.intellij.execution.actions.LazyRunConfigurationProducer
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.lineMarker.ExecutorAction
import com.intellij.execution.lineMarker.RunLineMarkerContributor
import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Ref
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiUtilCore
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.project.AutoJs6Projects

/**
 * When run configurations and gutter icons are offered for a script (Q66 = A): the file has an engine extension and
 * belongs to an AutoJs6 project, or a device is connected, or the project already has AutoJs6 run configurations.
 * Other JS / TS files stay with the IDE's own producers (Node.js and so on); in these cases the AutoJs6 configuration comes first.
 */
object AutoJs6RunContext {

    fun appliesTo(project: Project, file: VirtualFile): Boolean {
        if (!ScriptSources.isRunnableScript(file) || file.name == AutoJs6Projects.CONFIG) return false
        return AutoJs6Projects.projectDirOf(file) != null ||
            AutoJs6RunService.getInstance(project).hasConnections() ||
            AutoJs6RunConfiguration.anyIn(project)
    }

    /** The script of [context], or `null`. */
    fun script(context: ConfigurationContext): VirtualFile? {
        val file = context.location?.virtualFile ?: return null
        return file.takeIf { appliesTo(context.project, it) }
    }

    /** The AutoJs6 project of [context]: its directory selected, or its `project.json`. */
    fun projectDir(context: ConfigurationContext): VirtualFile? {
        val file = context.location?.virtualFile ?: return null
        return when {
            file.isDirectory -> file.takeIf { AutoJs6Projects.configOf(it) != null }
            AutoJs6Projects.isProjectConfig(file) -> file.parent
            else -> null
        }
    }

    fun samePath(a: String?, b: VirtualFile): Boolean = a != null && FileUtil.pathsEqual(FileUtil.toSystemIndependentName(a), b.path)
}

/** `AutoJs6 Script` from a file (Shift+F10, context menu "Run", gutter icon). */
class AutoJs6ScriptConfigurationProducer : LazyRunConfigurationProducer<AutoJs6RunConfiguration>() {

    override fun getConfigurationFactory(): ConfigurationFactory = AutoJs6ScriptConfigurationType.getInstance().factory

    override fun setupConfigurationFromContext(configuration: AutoJs6RunConfiguration, context: ConfigurationContext, sourceElement: Ref<PsiElement>): Boolean {
        val file = AutoJs6RunContext.script(context) ?: return false
        configuration.path = file.path
        configuration.name = file.name
        return true
    }

    override fun isConfigurationFromContext(configuration: AutoJs6RunConfiguration, context: ConfigurationContext): Boolean {
        val file = AutoJs6RunContext.script(context) ?: return false
        return !configuration.isProject && AutoJs6RunContext.samePath(configuration.path, file)
    }

    /**
     * Inside an AutoJs6 project the AutoJs6 configuration replaces the others. Outside (a device connected or AutoJs6
     * configurations in the project, Q66 = A) it is preferred too: not preferring it would drop it, and Node.js yields to
     * every other configuration anyway (it is only preferred to `DatabaseScript`), so the two cannot be offered side by side.
     */
    override fun isPreferredConfiguration(self: ConfigurationFromContext, other: ConfigurationFromContext): Boolean = true

    override fun shouldReplace(self: ConfigurationFromContext, other: ConfigurationFromContext): Boolean = inProject(self)

    /** The file of the context (not the stored path: the context may be a file of another file system). */
    private fun inProject(self: ConfigurationFromContext): Boolean {
        val configuration = self.configuration as? AutoJs6RunConfiguration ?: return false
        val file = PsiUtilCore.getVirtualFile(self.sourceElement) ?: ScriptSources.find(configuration.path)
        return AutoJs6Projects.projectDirOf(file) != null
    }
}

/** `AutoJs6 Project` from a project directory or its `project.json`. */
class AutoJs6ProjectConfigurationProducer : LazyRunConfigurationProducer<AutoJs6RunConfiguration>() {

    override fun getConfigurationFactory(): ConfigurationFactory = AutoJs6ProjectConfigurationType.getInstance().factory

    override fun setupConfigurationFromContext(configuration: AutoJs6RunConfiguration, context: ConfigurationContext, sourceElement: Ref<PsiElement>): Boolean {
        val dir = AutoJs6RunContext.projectDir(context) ?: return false
        configuration.path = dir.path
        configuration.name = AutoJs6Projects.projectName(dir)
        return true
    }

    override fun isConfigurationFromContext(configuration: AutoJs6RunConfiguration, context: ConfigurationContext): Boolean {
        val dir = AutoJs6RunContext.projectDir(context) ?: return false
        return configuration.isProject && AutoJs6RunContext.samePath(configuration.path, dir)
    }

    override fun isPreferredConfiguration(self: ConfigurationFromContext, other: ConfigurationFromContext): Boolean = true

    override fun shouldReplace(self: ConfigurationFromContext, other: ConfigurationFromContext): Boolean = true
}

/**
 * Gutter run icon on the first line of a script (JS / TS, `autojs6-javascript.xml`) or of a `project.json`
 * (`autojs6-json.xml`), in the cases of [AutoJs6RunContext]. The icon's actions are the executors of the producers above.
 */
class AutoJs6RunLineMarkerContributor : RunLineMarkerContributor() {

    override fun getInfo(element: PsiElement): Info? {
        if (element.firstChild != null) return null
        val psiFile = element.containingFile ?: return null
        val file = psiFile.virtualFile ?: return null
        val first = psiFile.viewProvider.contents.indexOfFirst { !it.isWhitespace() }
        if (first < 0 || element.textRange.startOffset != first) return null
        val config = file.name == AutoJs6Projects.CONFIG
        val applies = if (config) {
            AutoJs6Projects.isProjectConfig(file)
        } else {
            AutoJs6RunContext.appliesTo(psiFile.project, file)
        }
        if (!applies) return null
        // withExecutorActions() would show the platform's "Run Test" tooltip (E4, T190).
        val tooltip = AutoJs6Bundle.message(if (config) "action.AutoJs6.RunProject.text" else "action.AutoJs6.RunScript.text")
        return Info(AllIcons.RunConfigurations.TestState.Run, ExecutorAction.getActions(1)) { tooltip }
    }
}
