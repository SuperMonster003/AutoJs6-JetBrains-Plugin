package io.github.supermonster003.autojs6.jetbrains.extras.dts

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity

/**
 * Mounts the AutoJs6 declarations when a project opens (P6.4): unpacks the bundled package on first use, adds it to
 * the project's libraries when the project needs it, and keeps watching. Registered with the JavaScript plugin only.
 * Skipped in unit test mode, where tests call [ProjectDeclarations] themselves.
 */
class DeclarationsStartupActivity : ProjectActivity {
    override suspend fun execute(project: Project) {
        if (ApplicationManager.getApplication().isUnitTestMode) return
        val declarations = ProjectDeclarations.getInstance(project)
        declarations.startWatching()
        declarations.recheckAsync()
    }
}
