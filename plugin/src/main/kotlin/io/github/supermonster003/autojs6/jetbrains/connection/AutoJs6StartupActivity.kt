package io.github.supermonster003.autojs6.jetbrains.connection

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity

/**
 * T8: when the first project opens, start listening on 6347 and restore the connections this IDE had opened (P2.3).
 * Later projects find the service already started. Skipped in unit test mode, where tests start what they need.
 */
class AutoJs6StartupActivity : ProjectActivity {
    override suspend fun execute(project: Project) {
        if (ApplicationManager.getApplication().isUnitTestMode) return
        AutoJs6DeviceService.getInstance().ensureStarted()
    }
}
