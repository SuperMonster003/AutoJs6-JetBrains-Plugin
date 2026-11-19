package io.github.supermonster003.autojs6.jetbrains.extras

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import io.github.supermonster003.autojs6.jetbrains.extras.http.AutoJs6HttpBridge

/**
 * Starts the HTTP command bridge (P6.1) and takes the first keystroke of the shortcuts over in the Linux keymaps
 * ([XWinShortcutTakeover], Q88 = B) when the first project opens; later projects find both done. Skipped in unit test
 * mode, where tests start what they need.
 */
class ExtrasStartupActivity : ProjectActivity {
    override suspend fun execute(project: Project) {
        if (ApplicationManager.getApplication().isUnitTestMode) return
        ApplicationManager.getApplication().invokeLater { XWinShortcutTakeover.getInstance().apply() }
        AutoJs6HttpBridge.getInstance().ensureStarted()
    }
}
