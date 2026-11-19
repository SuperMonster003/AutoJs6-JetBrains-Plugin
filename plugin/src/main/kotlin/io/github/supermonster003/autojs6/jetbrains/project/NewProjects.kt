package io.github.supermonster003.autojs6.jetbrains.project

import com.intellij.ide.impl.ProjectUtil
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.startup.StartupManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.Key
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionNotifications
import java.io.IOException
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/**
 * Creating an AutoJs6 project (P4.2): the action "New AutoJs6 Project...", the generators of the IDE's own New
 * Project dialogs and the commands of P6 all end here.
 */
object NewProjects {

    /** Asks whether to add the template to the folder [dir] that already has files; replaced in tests. */
    @Volatile
    var confirmNonEmpty: (Project?, Path) -> Boolean = { project, dir ->
        Messages.showOkCancelDialog(
            project,
            AutoJs6Bundle.message("project.new.not.empty.message", dir.toString()),
            AutoJs6Bundle.message("project.new.title"),
            AutoJs6Bundle.message("project.new.not.empty.ok"),
            Messages.getCancelButton(),
            Messages.getWarningIcon(),
        ) == Messages.OK
    }

    /** Opens the new project folder [dir] as a project, like File | Open; replaced in tests. */
    @Volatile
    var openProject: (Project?, Path) -> Unit = { project, dir ->
        val opened = ProjectUtil.openOrImport(dir, project, false)
        if (opened != null) whenOpened(opened) { welcome(opened, dir) }
    }

    /** Runs the action on the EDT once [Project] is open (startup activities done); replaced in tests, whose project never gets there. */
    @Volatile
    var whenOpened: (Project, () -> Unit) -> Unit = { project, action -> afterStartup(project, action) }

    /** Actions waiting for the startup activities of their project ([NewProjectStartupActivity]). */
    private val waiting = ConcurrentHashMap<Project, () -> Unit>()

    /** Set by [NewProjectStartupActivity] once it ran for the project. */
    private val STARTED = Key.create<Boolean>("AutoJs6.NewProject.Started")

    /**
     * Public API only (`StartupManager.runAfterOpened` is internal, `runWhenProjectIsInitialized` deprecated): the action
     * waits for the startup activity of this plugin, or runs now when that has run already. Whichever of the two comes
     * second takes the action, so it runs once.
     */
    private fun afterStartup(project: Project, action: () -> Unit) {
        waiting[project] = action
        Disposer.register(project) { waiting.remove(project) }
        if (project.getUserData(STARTED) == true || StartupManager.getInstance(project).postStartupActivityPassed()) runWaiting(project)
    }

    internal fun started(project: Project) {
        project.putUserData(STARTED, true)
        runWaiting(project)
    }

    private fun runWaiting(project: Project) {
        val action = waiting.remove(project) ?: return
        ApplicationManager.getApplication().invokeLater({ action() }, project.disposed)
    }

    /**
     * Copies the template into [dir] after asking about a folder that has files already, then opens it: in [project]
     * when the folder is part of it, otherwise as a project of its own. Null when declined or failed (reported).
     */
    fun create(project: Project?, dir: Path, ask: Boolean = true): ProjectTemplate.Result? {
        if (ask && !ProjectTemplate.isEmpty(dir) && !confirmNonEmpty(project, dir)) return null
        val result = copy(project, dir) ?: return null
        val folder = refresh(dir)
        if (project != null && !project.isDisposed && folder != null && ProjectFileIndex.getInstance(project).isInContent(folder)) {
            welcome(project, dir)
        } else {
            openProject(project, dir)
        }
        return result
    }

    /** Copies the template into [dir]; null when that failed (reported to [project]). */
    fun copy(project: Project?, dir: Path): ProjectTemplate.Result? = try {
        ProjectTemplate.create(dir)
    } catch (e: IOException) {
        ConnectionNotifications.error(project, AutoJs6Bundle.message("project.new.failed", dir.toString(), e.message ?: e.javaClass.simpleName))
        null
    }

    /** Refreshes the folder [dir] in the VFS, its new files included. */
    fun refresh(dir: Path): VirtualFile? {
        val folder = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(dir) ?: return null
        VfsUtil.markDirtyAndRefresh(false, true, true, folder)
        return folder
    }

    /** Opens `main.js` of the new project in [dir] and says how to get the declaration files. */
    fun welcome(project: Project, dir: Path) {
        ApplicationManager.getApplication().invokeLater({
            val folder = refresh(dir)
            val main = folder?.let { AutoJs6Projects.of(it)?.mainFile() }
            if (main != null) OpenFileDescriptor(project, main).navigate(true)
            val name = folder?.let { AutoJs6Projects.projectName(it) } ?: dir.fileName.toString()
            NotificationGroupManager.getInstance().getNotificationGroup(ConnectionNotifications.GROUP)
                .createNotification(
                    AutoJs6Bundle.message("project.new.created.title", name),
                    AutoJs6Bundle.message("project.new.created.declarations"),
                    NotificationType.INFORMATION,
                )
                .addAction(ConnectionNotifications.openSettingsAction())
                .notify(project)
        }, project.disposed)
    }
}

/** Runs what a new project left for after its opening: the editor with `main.js` and the notification ([NewProjects]). */
class NewProjectStartupActivity : ProjectActivity {
    override suspend fun execute(project: Project) = NewProjects.started(project)
}
