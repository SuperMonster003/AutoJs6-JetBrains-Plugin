package io.github.supermonster003.autojs6.jetbrains.extras

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import io.github.supermonster003.autojs6.jetbrains.extras.http.AutoJs6HttpBridge

/**
 * Starts the HTTP command bridge (P6.1) when the first project opens; later projects find it started. Skipped in unit
 * test mode, where tests start what they need.
 */
class ExtrasStartupActivity : ProjectActivity {
    override suspend fun execute(project: Project) {
        if (ApplicationManager.getApplication().isUnitTestMode) return
        AutoJs6HttpBridge.getInstance().ensureStarted()
    }
}
