package io.github.supermonster003.autojs6.jetbrains.settings

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.BoundConfigurable
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.COLUMNS_MEDIUM
import com.intellij.ui.dsl.builder.MutableProperty
import com.intellij.ui.dsl.builder.Panel
import com.intellij.ui.dsl.builder.bindIntText
import com.intellij.ui.dsl.builder.bindItem
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.columns
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.UIUtil
import io.github.supermonster003.autojs6.devprotocol.adb.Adb
import io.github.supermonster003.autojs6.devprotocol.adb.AdbExecutable
import io.github.supermonster003.autojs6.devprotocol.adb.AdbLocator
import io.github.supermonster003.autojs6.devprotocol.adb.AdbNotFoundException
import io.github.supermonster003.autojs6.devprotocol.adb.AdbSource
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.companion.CompanionLocator
import io.github.supermonster003.autojs6.jetbrains.companion.CompanionMessages
import io.github.supermonster003.autojs6.jetbrains.companion.CompanionRunner
import io.github.supermonster003.autojs6.jetbrains.companion.CompanionUnavailable
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6AdbService
import io.github.supermonster003.autojs6.jetbrains.connection.ui.AdbDownloadDialog
import io.github.supermonster003.autojs6.jetbrains.connection.ui.TextListRenderer
import io.github.supermonster003.autojs6.jetbrains.connection.ui.TrustedDevicesDialog
import java.io.File

/**
 * Settings > Tools > AutoJs6 (P2.2, appendix D). Laid out for the maintainer's preferences: the common options on top,
 * timeouts and the HTTP bridge folded, "automatic" adb detection spelled out with the path it actually uses.
 */
class AutoJs6SettingsConfigurable : BoundConfigurable(AutoJs6Bundle.message("settings.title")) {

    private val settings = AutoJs6Settings.getInstance()
    private val state get() = settings.state
    private val adbService = AutoJs6AdbService.getInstance()
    private val adbPath = TextFieldWithBrowseButton()
    private val adbStatus = JBLabel().apply { foreground = UIUtil.getContextHelpForeground() }
    private var downloadLink: ActionLink? = null
    private var deleteLink: ActionLink? = null
    private val companionPath = TextFieldWithBrowseButton()
    private val companionNode = TextFieldWithBrowseButton()
    private val companionStatus = JBLabel().apply { foreground = UIUtil.getContextHelpForeground() }

    override fun createPanel() = panel {
        row(AutoJs6Bundle.message("settings.language")) {
            comboBox(LANGUAGES, TextListRenderer<String?>({ languageLabel(it) }))
                .bindItem({ settings.language }, { state.language = it ?: AutoJs6Settings.LANGUAGE_AUTO })
            comment(AutoJs6Bundle.message("settings.language.comment"))
        }
        connectionGroup()
        adbGroup()
        group(AutoJs6Bundle.message("settings.group.log")) {
            row { checkBox(AutoJs6Bundle.message("settings.log.show.on.connect")).bindSelected(state::showLogOnConnect) }
            row { checkBox(AutoJs6Bundle.message("settings.log.dispose.on.disconnect")).bindSelected(state::disposeLogOnDisconnect) }
            row(AutoJs6Bundle.message("settings.log.level")) {
                comboBox(AutoJs6Settings.LOG_LEVELS).bindItem({ state.logLevel ?: AutoJs6Settings.LOG_LEVELS.first() }, { state.logLevel = it })
            }
            row { checkBox(AutoJs6Bundle.message("settings.log.debug")).bindSelected(state::debugLog).comment(AutoJs6Bundle.message("settings.log.debug.comment")) }
        }
        group(AutoJs6Bundle.message("settings.group.save")) {
            row { checkBox(AutoJs6Bundle.message("settings.save.keep.relative")).bindSelected(state::keepRelativePath) }
            row { checkBox(AutoJs6Bundle.message("settings.save.auto.sync")).bindSelected(state::autoSyncOnSave).comment(AutoJs6Bundle.message("settings.save.auto.sync.comment")) }
        }
        companionGroup()
        collapsibleGroup(AutoJs6Bundle.message("settings.group.advanced")) {
            row { checkBox(AutoJs6Bundle.message("settings.http.enabled")).bindSelected(state::httpEnabled) }
            indent {
                row(AutoJs6Bundle.message("settings.http.host")) {
                    textField().columns(COLUMNS_MEDIUM).bindText({ state.httpHost.orEmpty() }, { state.httpHost = it.trim().ifEmpty { AutoJs6Settings.DEFAULT_HTTP_HOST } })
                }.rowComment(AutoJs6Bundle.message("settings.http.host.comment"))
                row(AutoJs6Bundle.message("settings.http.port")) { intTextField(1..65535).bindIntText(state::httpPort) }
            }
            row { checkBox(AutoJs6Bundle.message("settings.declarations.mount")).bindSelected(state::mountDeclarations) }
            row { checkBox(AutoJs6Bundle.message("settings.project.view.devices")).bindSelected(state::showDevicesInProjectView) }
        }
    }

    /** "Companion pack command line" (P9.1, T45, T161): where `autojs6-companion` is, and "Detect" with its version. */
    private fun Panel.companionGroup() = group(AutoJs6Bundle.message("settings.group.companion")) {
        companionPath.addActionListener {
            val descriptor = FileChooserDescriptorFactory.createSingleFileOrFolderDescriptor().withTitle(AutoJs6Bundle.message("settings.companion.choose"))
            val current = companionPath.text.trim().takeIf { it.isNotEmpty() }?.let { LocalFileSystem.getInstance().findFileByIoFile(File(it)) }
            FileChooser.chooseFile(descriptor, null, companionPath, current) { file -> companionPath.text = file.path; detectCompanion() }
        }
        companionNode.addActionListener {
            val descriptor = FileChooserDescriptorFactory.createSingleFileNoJarsDescriptor().withTitle(AutoJs6Bundle.message("settings.companion.node.choose"))
            val current = companionNode.text.trim().takeIf { it.isNotEmpty() }?.let { LocalFileSystem.getInstance().findFileByIoFile(File(it)) }
            FileChooser.chooseFile(descriptor, null, companionNode, current) { file -> companionNode.text = file.path; detectCompanion() }
        }
        companionPath.textField.columns = 36
        row(AutoJs6Bundle.message("settings.companion.path")) {
            cell(companionPath).align(AlignX.FILL).resizableColumn()
                .bind({ it.text }, { field, value -> field.text = value }, MutableProperty({ state.companionPath.orEmpty() }, { state.companionPath = it.trim() }))
        }.rowComment(AutoJs6Bundle.message("settings.companion.path.comment"))
        row(AutoJs6Bundle.message("settings.companion.node")) {
            cell(companionNode).align(AlignX.FILL).resizableColumn()
                .bind({ it.text }, { field, value -> field.text = value }, MutableProperty({ state.companionNodePath.orEmpty() }, { state.companionNodePath = it.trim() }))
        }.rowComment(AutoJs6Bundle.message("settings.companion.node.comment"))
        row { cell(companionStatus) }
        row { link(AutoJs6Bundle.message("settings.companion.detect")) { detectCompanion() } }
    }

    /** Probes the command line with the fields (not yet applied): where it is and its version. */
    private fun detectCompanion() {
        val path = companionPath.text.trim()
        val node = companionNode.text.trim()
        companionStatus.text = AutoJs6Bundle.message("settings.companion.detecting")
        ApplicationManager.getApplication().executeOnPooledThread {
            val text = try {
                val launcher = CompanionLocator.locate(path, node)
                val version = CompanionRunner.version(launcher)
                AutoJs6Bundle.message("settings.companion.status.found", launcher.display, version.toString())
            } catch (e: CompanionUnavailable) {
                // With the install hint, as the notification of a companion action has it (E4 8.1, T195).
                "<html>" + com.intellij.openapi.util.text.StringUtil.escapeXmlEntities(CompanionMessages.problem(e)) + "<br>" +
                    com.intellij.openapi.util.text.StringUtil.escapeXmlEntities(AutoJs6Bundle.message("companion.cli.install.hint")) + "</html>"
            }
            ApplicationManager.getApplication().invokeLater({ companionStatus.text = text }, ModalityState.any())
        }
    }

    private fun Panel.connectionGroup() = group(AutoJs6Bundle.message("settings.group.connection")) {
        row(AutoJs6Bundle.message("settings.server.port")) {
            intTextField(1..65535).bindIntText(state::serverPort)
            checkBox(AutoJs6Bundle.message("settings.server.listen")).bindSelected(state::listenOnStartup)
        }.rowComment(AutoJs6Bundle.message("settings.server.port.comment"))
        row(AutoJs6Bundle.message("settings.client.port")) {
            intTextField(1..65535).bindIntText(state::clientPort)
        }.rowComment(AutoJs6Bundle.message("settings.client.port.comment"))
        row {
            checkBox(AutoJs6Bundle.message("settings.confirm.unknown")).bindSelected(state::confirmUnknownDevices)
            link(AutoJs6Bundle.message("settings.trusted.manage")) { TrustedDevicesDialog(null).show() }
        }
        row { checkBox(AutoJs6Bundle.message("settings.discovery")).bindSelected(state::discoveryEnabled) }
        row { checkBox(AutoJs6Bundle.message("settings.restore")).bindSelected(state::restoreOnStartup) }
        collapsibleGroup(AutoJs6Bundle.message("settings.group.timeouts")) {
            row(AutoJs6Bundle.message("settings.connect.timeout")) { intTextField(1_000..120_000, 1_000).bindIntText(state::connectTimeout); label(MS) }
            row(AutoJs6Bundle.message("settings.handshake.timeout")) { intTextField(1_000..120_000, 1_000).bindIntText(state::handshakeTimeout); label(MS) }
            row(AutoJs6Bundle.message("settings.heartbeat.interval")) {
                intTextField(0..600_000, 1_000).bindIntText(state::heartbeatInterval)
                label(MS)
            }.rowComment(AutoJs6Bundle.message("settings.heartbeat.interval.comment"))
            row(AutoJs6Bundle.message("settings.heartbeat.timeout")) { intTextField(1_000..600_000, 1_000).bindIntText(state::heartbeatTimeout); label(MS) }
            row { checkBox(AutoJs6Bundle.message("settings.auto.reconnect")).bindSelected(state::autoReconnect) }
            indent {
                row(AutoJs6Bundle.message("settings.reconnect.attempts")) {
                    intTextField(0..10_000).bindIntText(state::maxReconnectAttempts)
                }.rowComment(AutoJs6Bundle.message("settings.reconnect.attempts.comment"))
                row(AutoJs6Bundle.message("settings.reconnect.window")) {
                    intTextField(0..86_400, 60).bindIntText(state::reconnectTimeout)
                    label(AutoJs6Bundle.message("settings.unit.seconds"))
                }.rowComment(AutoJs6Bundle.message("settings.reconnect.window.comment"))
                row(AutoJs6Bundle.message("settings.reconnect.max.delay")) { intTextField(1_000..600_000, 1_000).bindIntText(state::reconnectMaxDelay); label(MS) }
            }
        }
    }

    private fun Panel.adbGroup() = group(AutoJs6Bundle.message("settings.group.adb")) {
        adbPath.addActionListener {
            val descriptor = FileChooserDescriptorFactory.createSingleFileOrFolderDescriptor().withTitle(AutoJs6Bundle.message("settings.adb.choose"))
            val current = adbPath.text.trim().takeIf { it.isNotEmpty() }?.let { LocalFileSystem.getInstance().findFileByIoFile(File(it)) }
            FileChooser.chooseFile(descriptor, null, adbPath, current) { file -> adbPath.text = file.path; detectAdb() }
        }
        adbPath.textField.columns = 36
        row(AutoJs6Bundle.message("settings.adb.path")) {
            cell(adbPath).align(AlignX.FILL).resizableColumn()
                .bind({ it.text }, { field, value -> field.text = value }, MutableProperty({ state.adbPath.orEmpty() }, { state.adbPath = it.trim() }))
        }.rowComment(AutoJs6Bundle.message("settings.adb.path.comment"))
        row { cell(adbStatus) }
        row {
            link(AutoJs6Bundle.message("settings.adb.detect")) { detectAdb() }
            downloadLink = link(AutoJs6Bundle.message("settings.adb.download")) {
                if (AdbDownloadDialog(null).showAndGet()) adbService.download(null) { detectAdb() }
            }.component
            deleteLink = link(AutoJs6Bundle.message("settings.adb.delete")) {
                if (adbService.deleteDownloaded()) detectAdb() else adbStatus.text = AutoJs6Bundle.message("settings.adb.delete.failed")
            }.component
        }
    }

    /** Probes adb with the path in the field (not yet applied) and writes what "automatic" resolves to. */
    private fun detectAdb() {
        val configured = adbPath.text.trim()
        adbStatus.text = AutoJs6Bundle.message("settings.adb.detecting")
        ApplicationManager.getApplication().executeOnPooledThread {
            val locator = AdbLocator(configuredPath = { configured }, ideSdkRoots = { AutoJs6AdbService.ideSdkRoots() }, downloadRoot = { adbService.downloadRoot })
            val found: AdbExecutable? = try {
                Adb(locator).executable()
            } catch (e: AdbNotFoundException) {
                null
            }
            val text = adbStatusText(configured, found)
            val downloaded = adbService.downloadedAdb != null
            ApplicationManager.getApplication().invokeLater({
                adbStatus.text = text
                downloadLink?.text = AutoJs6Bundle.message(if (downloaded) "settings.adb.redownload" else "settings.adb.download")
                deleteLink?.isVisible = downloaded
            }, ModalityState.any())
        }
    }

    override fun reset() {
        super.reset()
        detectAdb()
        companionStatus.text = ""
    }

    override fun apply() {
        val old = AutoJs6Settings.SettingsState().apply { copyFrom(state) }
        super.apply()
        settings.fireChanged(old)
    }

    companion object {
        private val LANGUAGES = listOf(AutoJs6Settings.LANGUAGE_AUTO, AutoJs6Settings.LANGUAGE_EN, AutoJs6Settings.LANGUAGE_ZH_CN)
        private val MS get() = AutoJs6Bundle.message("settings.unit.milliseconds")

        /** "Follow the IDE (currently English)" spells out what "automatic" means. */
        fun languageLabel(value: String?): String = when (value) {
            AutoJs6Settings.LANGUAGE_EN -> "English"
            AutoJs6Settings.LANGUAGE_ZH_CN -> "简体中文"
            else -> AutoJs6Bundle.message("settings.language.auto", AutoJs6Bundle.ideMessage("settings.language.current"))
        }

        fun adbStatusText(configured: String, found: AdbExecutable?): String = when {
            found == null && configured.isNotEmpty() -> AutoJs6Bundle.message("settings.adb.status.configured.missing")
            found == null -> AutoJs6Bundle.message("settings.adb.status.missing")
            configured.isNotEmpty() && found.source != AdbSource.SETTINGS ->
                AutoJs6Bundle.message("settings.adb.status.fallback", found.file.path, sourceLabel(found.source))
            found.source == AdbSource.SETTINGS -> AutoJs6Bundle.message("settings.adb.status.configured", found.file.path, found.version)
            else -> AutoJs6Bundle.message("settings.adb.status.auto", found.file.path, sourceLabel(found.source), found.version)
        }

        fun sourceLabel(source: AdbSource): String = AutoJs6Bundle.message("settings.adb.source." + source.name.lowercase().replace('_', '.'))
    }
}
