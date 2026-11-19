package io.github.supermonster003.autojs6.jetbrains.connection.ui

import com.intellij.ide.BrowserUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.panel
import io.github.supermonster003.autojs6.devprotocol.adb.PlatformTools
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6AdbService
import java.io.File
import javax.swing.JComponent

/**
 * Confirmation before downloading platform-tools (D11, T13): where it comes from, where it goes, and the Android SDK
 * license, which must be accepted before "Download" is enabled.
 */
class AdbDownloadDialog(project: Project?) : DialogWrapper(project, true) {

    private var accepted = false

    init {
        title = AutoJs6Bundle.message("connection.adb.download.title")
        setOKButtonText(AutoJs6Bundle.message("connection.adb.download.ok"))
        init()
        isOKActionEnabled = false
    }

    override fun createCenterPanel(): JComponent = panel {
        row { text(AutoJs6Bundle.message("connection.adb.download.intro")) }
        group(AutoJs6Bundle.message("connection.adb.download.details"), indent = false) {
            row(AutoJs6Bundle.message("connection.adb.download.source")) { text(PlatformTools.downloadUrl()) }
            row(AutoJs6Bundle.message("connection.adb.download.target")) { text(File(AutoJs6AdbService.getInstance().downloadRoot, "platform-tools").path) }
            row(AutoJs6Bundle.message("connection.adb.download.license")) {
                link(AutoJs6Bundle.message("connection.adb.download.license.link")) { BrowserUtil.browse(PlatformTools.LICENSE_URL) }
            }
        }
        row {
            checkBox(AutoJs6Bundle.message("connection.adb.download.accept")).bindSelected(::accepted).also { box ->
                box.component.addItemListener { isOKActionEnabled = box.component.isSelected }
            }
        }
        row { comment(AutoJs6Bundle.message("connection.adb.download.note")) }
    }
}
