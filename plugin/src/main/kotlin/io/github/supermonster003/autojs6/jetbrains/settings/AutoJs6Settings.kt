package io.github.supermonster003.autojs6.jetbrains.settings

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.RoamingType
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.util.messages.Topic
import io.github.supermonster003.autojs6.devprotocol.ProtocolDefaults
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionOptions
import java.util.Locale

/**
 * Settings > Tools > AutoJs6 (P2.2, T15, ROADMAP appendix D). Application level: one IDE process shares the devices
 * (T4). Keys and defaults mirror the VSCode extension's `autojs6.*` configuration; [VSCODE_KEYS] records the mapping
 * that `SettingsAppendixTest` checks against the roadmap.
 */
@Service(Service.Level.APP)
@State(name = "AutoJs6Settings", storages = [Storage(value = "autojs6.xml", roamingType = RoamingType.DISABLED)])
class AutoJs6Settings : SimplePersistentStateComponent<AutoJs6Settings.SettingsState>(SettingsState()) {

    class SettingsState : BaseState() {
        /** `auto`, `en` or `zh-cn` (T16). */
        var language by string(LANGUAGE_AUTO)

        var serverPort by property(ProtocolDefaults.SERVER_PORT)

        /** Start listening when the first project opens (T8). Added by this plugin. */
        var listenOnStartup by property(true)
        var confirmUnknownDevices by property(true)
        var clientPort by property(ProtocolDefaults.DEVICE_PORT)
        var httpEnabled by property(true)
        var httpHost by string(DEFAULT_HTTP_HOST)
        var httpPort by property(ProtocolDefaults.HTTP_BRIDGE_PORT)

        /** Blank = detect automatically (T13). A file or a directory that contains adb. */
        var adbPath by string("")
        var discoveryEnabled by property(true)
        var connectTimeout by property(8_000)
        var handshakeTimeout by property(6_000)
        var heartbeatInterval by property(15_000)
        var heartbeatTimeout by property(10_000)
        var autoReconnect by property(true)
        var maxReconnectAttempts by property(0)

        /** Seconds, like the extension; 0 = unlimited. */
        var reconnectTimeout by property(300)
        var reconnectMaxDelay by property(10_000)
        var restoreOnStartup by property(true)
        var showLogOnConnect by property(true)
        var disposeLogOnDisconnect by property(false)
        var debugLog by property(false)
        var keepRelativePath by property(true)

        /** Added by this plugin: save to device / save project after a document is saved (D9 (c), T20, P4.6). */
        var autoSyncOnSave by property(false)

        /** Added by this plugin: mount the AutoJs6 declarations as a JavaScript library (D9 (a), D17, P6.4). */
        var mountDeclarations by property(true)

        /** Added by this plugin: lowest log level shown by default (D9 (d), P3.5): verbose, debug, info, warn, error. */
        var logLevel by string(LOG_LEVELS.first())

        /**
         * Added by this plugin: the command line `autojs6-companion` (P9.1, T45): its executable (the `.cmd` of npm on
         * Windows), its package directory (`dist/cli.js` runs with Node.js) or that script; blank to look it up in PATH.
         */
        var companionPath by string("")

        /** Added by this plugin: Node.js for a package directory or script in [companionPath]; blank for `node` in PATH (T161). */
        var companionNodePath by string("")

        /** Added by this plugin: the "AutoJs6 devices" node of the Project view (D14, P5.7). */
        var showDevicesInProjectView by property(true)
    }

    /* Clamped accessors (VSCode extension `settings.ts`). */

    val language: String get() = normalizeLanguage(state.language)
    val serverPort: Int get() = port(state.serverPort, ProtocolDefaults.SERVER_PORT)
    val clientPort: Int get() = port(state.clientPort, ProtocolDefaults.DEVICE_PORT)
    val httpPort: Int get() = port(state.httpPort, ProtocolDefaults.HTTP_BRIDGE_PORT)
    val httpHost: String get() = state.httpHost?.trim().orEmpty().ifEmpty { DEFAULT_HTTP_HOST }
    val adbPath: String get() = state.adbPath?.trim().orEmpty()

    fun connectionOptions(): ConnectionOptions = with(state) {
        ConnectionOptions(
            connectTimeoutMillis = connectTimeout.coerceIn(1_000, 120_000).toLong(),
            handshakeTimeoutMillis = handshakeTimeout.coerceIn(1_000, 120_000).toLong(),
            heartbeatIntervalMillis = heartbeatInterval.coerceIn(0, 600_000).toLong(),
            heartbeatTimeoutMillis = heartbeatTimeout.coerceIn(1_000, 600_000).toLong(),
            autoReconnect = autoReconnect,
            maxReconnectAttempts = maxReconnectAttempts.coerceIn(0, 10_000),
            reconnectTimeoutMillis = reconnectTimeout.coerceIn(0, 86_400) * 1_000L,
            reconnectMaxDelayMillis = reconnectMaxDelay.coerceIn(1_000, 600_000).toLong(),
        )
    }

    /** Locale of the plugin's own texts, or `null` to follow the IDE (T16). */
    fun explicitLocale(): Locale? = when (language) {
        LANGUAGE_EN -> Locale.ROOT
        LANGUAGE_ZH_CN -> Locale.SIMPLIFIED_CHINESE
        else -> null
    }

    /** Called by the settings page after Apply; listeners restart what depends on the changed values. */
    fun fireChanged(old: SettingsState) {
        ApplicationManager.getApplication().messageBus.syncPublisher(TOPIC).settingsChanged(old, state)
    }

    fun interface Listener {
        fun settingsChanged(old: SettingsState, new: SettingsState)
    }

    companion object {
        const val LANGUAGE_AUTO: String = "auto"
        const val LANGUAGE_EN: String = "en"
        const val LANGUAGE_ZH_CN: String = "zh-cn"
        const val DEFAULT_HTTP_HOST: String = "127.0.0.1"
        val LOG_LEVELS: List<String> = listOf("verbose", "debug", "info", "warn", "error")

        @JvmField
        @Topic.AppLevel
        val TOPIC: Topic<Listener> = Topic(Listener::class.java, Topic.BroadcastDirection.NONE)

        /**
         * VSCode extension key -> property of [SettingsState] (ROADMAP appendix D). The 22 keys of the extension's
         * `contributes.configuration`; the plugin's own additions are [PLUGIN_ONLY_KEYS].
         */
        val VSCODE_KEYS: Map<String, String> = linkedMapOf(
            "autojs6.language" to "language",
            "autojs6.server.port" to "serverPort",
            "autojs6.server.confirmUnknownDevices" to "confirmUnknownDevices",
            "autojs6.client.port" to "clientPort",
            "autojs6.http.enabled" to "httpEnabled",
            "autojs6.http.host" to "httpHost",
            "autojs6.http.port" to "httpPort",
            "autojs6.adb.path" to "adbPath",
            "autojs6.discovery.enabled" to "discoveryEnabled",
            "autojs6.connection.connectTimeout" to "connectTimeout",
            "autojs6.connection.handshakeTimeout" to "handshakeTimeout",
            "autojs6.connection.heartbeatInterval" to "heartbeatInterval",
            "autojs6.connection.heartbeatTimeout" to "heartbeatTimeout",
            "autojs6.connection.autoReconnect" to "autoReconnect",
            "autojs6.connection.maxReconnectAttempts" to "maxReconnectAttempts",
            "autojs6.connection.reconnectTimeout" to "reconnectTimeout",
            "autojs6.connection.reconnectMaxDelay" to "reconnectMaxDelay",
            "autojs6.connection.restoreOnStartup" to "restoreOnStartup",
            "autojs6.log.showChannelOnConnect" to "showLogOnConnect",
            "autojs6.log.disposeChannelOnDisconnect" to "disposeLogOnDisconnect",
            "autojs6.log.debug" to "debugLog",
            "autojs6.save.keepRelativePath" to "keepRelativePath",
        )

        /** Settings the extension does not have (appendix D rows with "(无)"). */
        val PLUGIN_ONLY_KEYS: List<String> = listOf("listenOnStartup", "autoSyncOnSave", "mountDeclarations", "logLevel", "companionPath", "companionNodePath", "showDevicesInProjectView")

        fun normalizeLanguage(value: String?): String = when (value?.trim()?.lowercase()?.replace('_', '-')) {
            LANGUAGE_EN, "en-us" -> LANGUAGE_EN
            LANGUAGE_ZH_CN, "zh", "zh-hans" -> LANGUAGE_ZH_CN
            else -> LANGUAGE_AUTO
        }

        private fun port(value: Int, fallback: Int): Int = value.takeIf { it in 1..65535 } ?: fallback

        @JvmStatic
        fun getInstance(): AutoJs6Settings = ApplicationManager.getApplication().getService(AutoJs6Settings::class.java)

        /** `null` before the application exists (plain unit tests). */
        fun instanceOrNull(): AutoJs6Settings? = try {
            ApplicationManager.getApplication()?.getService(AutoJs6Settings::class.java)
        } catch (e: Throwable) {
            null
        }
    }
}
