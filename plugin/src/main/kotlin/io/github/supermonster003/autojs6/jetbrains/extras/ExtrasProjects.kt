package io.github.supermonster003.autojs6.jetbrains.extras

import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.vfs.VirtualFile
import io.github.supermonster003.autojs6.jetbrains.project.AutoJs6Projects

/** Which parts of an IDE project are AutoJs6 projects, for the declaration files (P6.4); the model is P4.1's. */
internal object ExtrasProjects {

    /**
     * The AutoJs6 project directories of an IDE project: content roots that are AutoJs6 projects or lie inside one,
     * and their direct subdirectories that are AutoJs6 projects (a workspace with several projects side by side).
     */
    fun projectDirs(project: Project): List<VirtualFile> {
        if (project.isDisposed) return emptyList()
        val result = LinkedHashSet<VirtualFile>()
        for (root in ProjectRootManager.getInstance(project).contentRoots) {
            val dir = AutoJs6Projects.projectDirOf(root)
            if (dir != null) {
                result += dir
                continue
            }
            root.children.filter { it.isDirectory && AutoJs6Projects.configOf(it) != null }.forEach { result += it }
        }
        return result.toList()
    }
}
