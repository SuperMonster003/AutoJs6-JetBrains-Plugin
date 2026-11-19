package io.github.supermonster003.autojs6.jetbrains.extras

import com.intellij.openapi.actionSystem.DataKey
import java.nio.file.Path

/**
 * Action ids used by the extras (P6). The project actions belong to the `project` package (P4); the HTTP bridge and the
 * editor toolbar reach them only by these ids through the action manager, so this package does not import `project`.
 */
object ExtrasActionIds {
    const val VIEW_DOCUMENT: String = "AutoJs6.ViewDocument"
    const val NEW_SCRIPT_FILE: String = "AutoJs6.NewScriptFile"
    const val SELECT_DEVICE: String = "AutoJs6.SelectDevice"
    const val TOGGLE_PROJECT: String = "AutoJs6.ToggleProjectDeclarations"

    const val NEW_PROJECT: String = "AutoJs6.NewProject"
    const val RUN_PROJECT: String = "AutoJs6.RunProject"
    const val RERUN_PROJECT: String = "AutoJs6.RerunProject"
    const val SAVE_PROJECT: String = "AutoJs6.SaveProject"
    const val RESYNC_PROJECT: String = "AutoJs6.ResyncProject"
    const val PULL_PROJECT_CHANGES: String = "AutoJs6.PullProjectChanges"

    /**
     * The folder in which [NEW_PROJECT] creates the project without asking (P4.2, `NewProjectAction.TARGET_DIR`): keys
     * with the same name are the same key, so the action is still reached by name only.
     */
    val NEW_PROJECT_TARGET_DIR: DataKey<Path> = DataKey.create("AutoJs6.NewProject.TargetDir")

    /** The six project actions agreed with P4 (batch 5). */
    val PROJECT_ACTIONS: List<String> = listOf(NEW_PROJECT, RUN_PROJECT, RERUN_PROJECT, SAVE_PROJECT, RESYNC_PROJECT, PULL_PROJECT_CHANGES)
}
