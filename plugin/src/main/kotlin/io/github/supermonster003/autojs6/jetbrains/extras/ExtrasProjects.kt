package io.github.supermonster003.autojs6.jetbrains.extras

import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.vfs.VirtualFile
import io.github.supermonster003.autojs6.jetbrains.run.AutoJs6ProjectDetector

/**
 * AutoJs6 project detection for the extras features (editor toolbar, declaration files, `project.json` schema).
 *
 * The extras package asks only this object, so that the project model of P4 (P4.1) replaces one implementation here
 * instead of every caller. Until P4 is integrated it delegates to the detector of the run package.
 */
internal object ExtrasProjects {

    const val CONFIG: String = AutoJs6ProjectDetector.CONFIG

    /** `true` for a `project.json` of an AutoJs6 project. */
    fun isProjectConfig(file: VirtualFile?): Boolean = AutoJs6ProjectDetector.isProjectConfig(file)

    /** The directory of the AutoJs6 project [file] (a file or a directory) belongs to, or `null`. */
    fun projectDirOf(file: VirtualFile?): VirtualFile? = AutoJs6ProjectDetector.projectDirOf(file)

    /**
     * The AutoJs6 project directories of an IDE project: content roots that are AutoJs6 projects or lie inside one,
     * and their direct subdirectories that are AutoJs6 projects (a workspace with several projects side by side).
     */
    fun projectDirs(project: Project): List<VirtualFile> {
        if (project.isDisposed) return emptyList()
        val result = LinkedHashSet<VirtualFile>()
        for (root in ProjectRootManager.getInstance(project).contentRoots) {
            val dir = projectDirOf(root)
            if (dir != null) {
                result += dir
                continue
            }
            root.children.filter { it.isDirectory && AutoJs6ProjectDetector.configOf(it) != null }.forEach { result += it }
        }
        return result.toList()
    }
}
