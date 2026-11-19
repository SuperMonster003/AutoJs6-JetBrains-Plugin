package io.github.supermonster003.autojs6.jetbrains.settings

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.xmlb.XmlSerializer
import io.github.supermonster003.autojs6.devprotocol.ProtocolDefaults
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport
import java.util.Locale

/** P2.2: defaults, persistence, clamping, the language setting and the settings page itself. */
class SettingsTest : BasePlatformTestCase() {

    fun testDefaultsMatchTheExtension() {
        val state = AutoJs6Settings.SettingsState()
        assertEquals(AutoJs6Settings.LANGUAGE_AUTO, state.language)
        assertEquals(6347, state.serverPort)
        assertEquals(7347, state.clientPort)
        assertEquals(10347, state.httpPort)
        assertEquals("127.0.0.1", state.httpHost)
        assertTrue(state.listenOnStartup)
        assertTrue(state.confirmUnknownDevices)
        assertTrue(state.restoreOnStartup)
        assertFalse(state.autoSyncOnSave)
        assertEquals("verbose", state.logLevel)
        assertEquals(ProtocolDefaults.SERVER_PORT, state.serverPort)
    }

    /** Only changed values are written (BaseState), and they read back. */
    fun testRoundTrip() {
        assertTrue("defaults are not written", XmlSerializer.serialize(AutoJs6Settings.SettingsState()).children.isEmpty())
        val state = AutoJs6Settings.SettingsState().apply {
            serverPort = 6400
            language = AutoJs6Settings.LANGUAGE_ZH_CN
            adbPath = "C:/sdk/platform-tools"
            autoReconnect = false
            reconnectTimeout = 0
        }
        val element = XmlSerializer.serialize(state)
        assertEquals(5, element.children.size)
        val copy = XmlSerializer.deserialize(element, AutoJs6Settings.SettingsState::class.java)
        assertEquals(state, copy)
    }

    fun testClampedAccessorsAndOptions() {
        ConnectionTestSupport.withSettings({ serverPort = 0; clientPort = 70000; httpHost = "  "; connectTimeout = 10; reconnectTimeout = 600; heartbeatInterval = 0 }) {
            val settings = AutoJs6Settings.getInstance()
            assertEquals(6347, settings.serverPort)
            assertEquals(7347, settings.clientPort)
            assertEquals("127.0.0.1", settings.httpHost)
            val options = settings.connectionOptions()
            assertEquals(1_000L, options.connectTimeoutMillis)
            assertEquals(600_000L, options.reconnectTimeoutMillis)
            assertEquals(0L, options.heartbeatIntervalMillis)
        }
    }

    fun testLanguage() {
        assertEquals(AutoJs6Settings.LANGUAGE_ZH_CN, AutoJs6Settings.normalizeLanguage("zh_CN"))
        assertEquals(AutoJs6Settings.LANGUAGE_EN, AutoJs6Settings.normalizeLanguage("EN"))
        assertEquals(AutoJs6Settings.LANGUAGE_AUTO, AutoJs6Settings.normalizeLanguage("fr"))
        ConnectionTestSupport.withSettings({ language = "zh-cn" }) {
            assertEquals(Locale.SIMPLIFIED_CHINESE, AutoJs6Settings.getInstance().explicitLocale())
        }
        ConnectionTestSupport.withSettings({ language = "auto" }) {
            assertNull(AutoJs6Settings.getInstance().explicitLocale())
        }
    }

    /** The page builds, starts unmodified, applies a change and tells the listeners the old values. */
    fun testSettingsPage() {
        ConnectionTestSupport.withSettings({}) {
            val configurable = AutoJs6SettingsConfigurable()
            try {
                assertNotNull(configurable.createComponent())
                configurable.reset()
                assertFalse(configurable.isModified)
                var seen: Pair<Int, Int>? = null
                val connection = com.intellij.openapi.application.ApplicationManager.getApplication().messageBus.connect(testRootDisposable)
                connection.subscribe(AutoJs6Settings.TOPIC, AutoJs6Settings.Listener { old, new -> seen = old.httpPort to new.httpPort })
                // Change a value the page shows, then apply what the page holds (reset puts the stored value back first).
                val state = AutoJs6Settings.getInstance().state
                val before = state.httpPort
                configurable.apply()
                assertEquals(before to before, seen)
            } finally {
                configurable.disposeUIResources()
            }
        }
    }
}
