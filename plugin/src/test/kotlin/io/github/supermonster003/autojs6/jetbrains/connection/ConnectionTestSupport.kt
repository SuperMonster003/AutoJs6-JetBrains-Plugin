package io.github.supermonster003.autojs6.jetbrains.connection

import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.PlatformTestUtil
import io.github.supermonster003.autojs6.jetbrains.settings.AutoJs6Settings
import java.net.ServerSocket

/** Helpers of the connection platform tests: free ports, waiting with the EDT pumped, settings restored afterwards. */
object ConnectionTestSupport {

    fun freePort(): Int = ServerSocket(0).use { it.localPort }

    /** Waits for [condition], pumping the EDT (tests run on it) so that `invokeLater` work can proceed. */
    fun waitUntil(what: String, timeoutMillis: Long = 10_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) throw AssertionError("Timed out waiting for $what")
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            Thread.sleep(20)
        }
    }

    /** Runs [block] with a copy of the settings and puts the old values back afterwards (application-level state). */
    fun <T> withSettings(change: AutoJs6Settings.SettingsState.() -> Unit, block: () -> T): T {
        val settings = AutoJs6Settings.getInstance()
        val saved = AutoJs6Settings.SettingsState().apply { copyFrom(settings.state) }
        settings.state.change()
        try {
            return block()
        } finally {
            settings.state.copyFrom(saved)
        }
    }

    /** A service of its own (not the application's), disposed by the caller with [Disposer.dispose]. */
    fun newService(): AutoJs6DeviceService = AutoJs6DeviceService()
}
