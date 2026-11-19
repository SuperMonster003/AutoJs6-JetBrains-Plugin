package io.github.supermonster003.autojs6.jetbrains.extras

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DataSink
import com.intellij.openapi.actionSystem.UiDataProvider
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.ActionCallback
import com.intellij.openapi.vfs.VirtualFile
import javax.swing.JComponent

/**
 * Runs a registered action with a given project and files, as if they were selected (HTTP bridge, P6.1).
 *
 * The context comes from a detached component that provides the data: `ActionManager.tryToExecute` is the only way to
 * run an action with an own context that is neither deprecated in 2026.3 nor missing in 2024.2 (`ActionUtil.invokeAction`
 * and `AnActionEvent.createFromDataContext` are deprecated in 263, `AnActionEvent.createEvent` is missing in 242). The
 * action's own `update` decides whether it runs; the callback is rejected when it is disabled.
 */
object ActionInvoker {

    sealed interface Result {
        /** The action ran. */
        data object Done : Result

        /** No action with this id (for example a project action before P4 is installed). */
        data object Missing : Result

        /** The action is disabled in this context (no script file, no project, ...). */
        data object Rejected : Result
    }

    /** Must be called on the EDT. [extra] adds data of the action's own, such as [ExtrasActionIds.NEW_PROJECT_TARGET_DIR]. */
    fun invoke(actionId: String, project: Project?, files: List<VirtualFile>, place: String, extra: (DataSink) -> Unit = {}): Result {
        val action = ActionManager.getInstance().getAction(actionId) ?: return Result.Missing
        val component = ContextComponent(project, files, extra)
        val callback: ActionCallback = ActionManager.getInstance().tryToExecute(action, null, component, place, true)
        return if (callback.isRejected) Result.Rejected else Result.Done
    }

    /** Provides the project, the files and the extra data of an invocation. */
    private class ContextComponent(
        private val project: Project?,
        private val files: List<VirtualFile>,
        private val extra: (DataSink) -> Unit,
    ) : JComponent(), UiDataProvider {
        override fun uiDataSnapshot(sink: DataSink) {
            sink[CommonDataKeys.PROJECT] = project
            if (files.isNotEmpty()) {
                sink[CommonDataKeys.VIRTUAL_FILE] = files.first()
                sink[CommonDataKeys.VIRTUAL_FILE_ARRAY] = files.toTypedArray()
            }
            extra(sink)
        }
    }
}
