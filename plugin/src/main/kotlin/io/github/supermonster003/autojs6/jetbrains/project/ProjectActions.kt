package io.github.supermonster003.autojs6.jetbrains.project

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.PlatformCoreDataKeys
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.vfs.VirtualFile
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6DataKeys
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionNotifications
import io.github.supermonster003.autojs6.jetbrains.run.AutoJs6RunAction
import io.github.supermonster003.autojs6.jetbrains.run.AutoJs6RunService

/** The project a project action works on, found from its context (T131). */
sealed interface ProjectTarget {
    class Found(val project: AutoJs6Project) : ProjectTarget

    /** A `project.json` that cannot be used; the action stays available and says why. */
    class Problem(val message: String) : ProjectTarget

    /** No AutoJs6 project around the context. */
    object None : ProjectTarget
}

/**
 * Base of the project actions (P4, T131). The project is the one of the context's file or folder
 * (`VIRTUAL_FILE_ARRAY` / `VIRTUAL_FILE`: project view selection, editor), otherwise of the selected editor, otherwise
 * of the IDE project's directory; context menus of files use only their selection. Visibility follows T100: context
 * menus hide the action when there is no AutoJs6 project, other places show it disabled. A broken `project.json`
 * keeps the action available, which then reports the problem.
 *
 * Other features (P6: HTTP bridge, toolbars) call these actions by id through `ActionManager`, with the project's
 * directory or any file in it as `CommonDataKeys.VIRTUAL_FILE` and, optionally, the device as
 * [AutoJs6DataKeys.DEVICE].
 */
abstract class AutoJs6ProjectAction : DumbAwareAction() {

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val project = e.project
        if (project == null) {
            e.presentation.isEnabledAndVisible = false
            return
        }
        val available = target(e, project) !is ProjectTarget.None
        e.presentation.isEnabled = available
        e.presentation.isVisible = available || !AutoJs6RunAction.isContextMenu(e)
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        when (val target = target(e, project)) {
            is ProjectTarget.Found -> perform(e, project, target.project)
            is ProjectTarget.Problem -> ConnectionNotifications.error(project, target.message)
            ProjectTarget.None -> ConnectionNotifications.warning(project, AutoJs6Bundle.message("project.error.no.context"))
        }
    }

    protected abstract fun perform(e: AnActionEvent, project: Project, target: AutoJs6Project)

    /**
     * The devices to send to: the device of the context, otherwise the target selector (D15). Without any device the
     * connect popup opens (P3.6) and the result is empty.
     */
    protected fun targets(e: AnActionEvent, project: Project): List<DeviceConnection> {
        val service = AutoJs6RunService.getInstance(project)
        val connections = service.connections()
        if (connections.isEmpty()) {
            service.guideNoDevice(e.getData(PlatformCoreDataKeys.CONTEXT_COMPONENT))
            return emptyList()
        }
        e.getData(AutoJs6DataKeys.DEVICE)?.takeIf { it.isAttached }?.let { return listOf(it) }
        return service.targets(connections)
    }

    companion object {

        fun target(e: AnActionEvent, project: Project): ProjectTarget {
            val file = contextFile(e, project) ?: return ProjectTarget.None
            return try {
                ProjectTarget.Found(AutoJs6Projects.resolve(file))
            } catch (error: InvalidProjectException) {
                when (error.kind) {
                    InvalidProjectException.Kind.INVALID_CONFIG -> ProjectTarget.Problem(error.message ?: "")
                    else -> ProjectTarget.None
                }
            }
        }

        private fun contextFile(e: AnActionEvent, project: Project): VirtualFile? {
            val selected = e.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY)?.firstOrNull() ?: e.getData(CommonDataKeys.VIRTUAL_FILE)
            if (selected != null) return selected
            if (AutoJs6RunAction.isContextMenu(e) && e.getData(AutoJs6DataKeys.DEVICE) == null) return null
            return FileEditorManager.getInstance(project).selectedFiles.firstOrNull() ?: project.guessProjectDir()
        }
    }
}

/** "Run AutoJs6 Project": syncs the project (changed files only) and runs it (`run_project`, P4.3). */
class RunProjectAction : AutoJs6ProjectAction() {
    override fun perform(e: AnActionEvent, project: Project, target: AutoJs6Project) {
        val devices = targets(e, project).ifEmpty { return }
        AutoJs6ProjectService.getInstance(project).runProject(target, devices)
    }
}

/** "Rerun AutoJs6 Project": `stopAll` on the devices, then "Run AutoJs6 Project" one second later (like the VSCode extension). */
class RerunProjectAction : AutoJs6ProjectAction() {
    override fun perform(e: AnActionEvent, project: Project, target: AutoJs6Project) {
        val devices = targets(e, project).ifEmpty { return }
        AutoJs6ProjectService.getInstance(project).rerunProject(target, devices)
    }
}

/** "Save AutoJs6 Project to Device": syncs the project (changed files only) and saves it (`save_project`, P4.3). */
class SaveProjectAction : AutoJs6ProjectAction() {
    override fun perform(e: AnActionEvent, project: Project, target: AutoJs6Project) {
        val devices = targets(e, project).ifEmpty { return }
        AutoJs6ProjectService.getInstance(project).saveProject(target, devices)
    }
}

/** "Resync AutoJs6 Project": every file again (`override`), after a confirmation (P4.4). */
class ResyncProjectAction : AutoJs6ProjectAction() {
    override fun perform(e: AnActionEvent, project: Project, target: AutoJs6Project) {
        val devices = targets(e, project).ifEmpty { return }
        AutoJs6ProjectService.getInstance(project).resyncProject(target, devices, confirm = true)
    }
}

/**
 * "Pull Project Changes from Device...": compares the project folder on one device with the local project and pulls the
 * files the user checks (P4.5). The device is the one of the context, otherwise the only target device, otherwise
 * the user picks one.
 */
class PullProjectChangesAction : AutoJs6ProjectAction() {
    override fun perform(e: AnActionEvent, project: Project, target: AutoJs6Project) {
        val service = AutoJs6RunService.getInstance(project)
        val connections = service.connections()
        if (connections.isEmpty()) {
            service.guideNoDevice(e.getData(PlatformCoreDataKeys.CONTEXT_COMPONENT))
            return
        }
        val pull = AutoJs6ProjectPull.getInstance(project)
        val device = e.getData(AutoJs6DataKeys.DEVICE)?.takeIf { it.isAttached }
        if (device != null) pull.pull(target, device) else pull.pull(target, connections, service.targets(connections))
    }
}
