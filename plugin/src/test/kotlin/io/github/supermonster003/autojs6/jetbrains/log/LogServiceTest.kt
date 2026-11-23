package io.github.supermonster003.autojs6.jetbrains.log

import com.intellij.execution.filters.HyperlinkInfo
import com.intellij.execution.filters.OpenFileHyperlinkInfo
import com.intellij.execution.impl.ConsoleViewImpl
import com.intellij.execution.impl.EditorHyperlinkSupport
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.supermonster003.autojs6.devprotocol.testing.FakeAutoJs6
import io.github.supermonster003.autojs6.devprotocol.testing.FakeBehavior
import io.github.supermonster003.autojs6.devprotocol.testing.FakePeer
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6DeviceService
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.freePort
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.withSettings
import java.nio.file.Files

/**
 * P3.4 / P3.5 against fake AutoJs6 devices: one log per device, system lines on connect / disconnect / reconnect, the
 * level filter, removing the log on disconnect (setting), the console of a tab, `file:line` hyperlinks and the mapping
 * table, the plugin debug log switch.
 */
class LogServiceTest : BasePlatformTestCase() {

    private val fakes = ArrayList<FakeAutoJs6>()

    override fun tearDown() {
        try {
            fakes.forEach { it.close() }
        } finally {
            super.tearDown()
        }
    }

    private fun fake(id: String, name: String): FakeAutoJs6 =
        FakeAutoJs6(FakeBehavior().apply { deviceId = id; deviceName = name; appVersion = "6.8.0" }).also { fakes.add(it) }

    /** A device service of its own listening on a free port, watched by the project's log service. */
    /** Returns `Unit` so that `fun testX() = withDevices { ... }` stays a `void` method (JUnit 3 skips the others). */
    private fun withDevices(change: io.github.supermonster003.autojs6.jetbrains.settings.AutoJs6Settings.SettingsState.() -> Unit = {}, block: (AutoJs6DeviceService, Int) -> Unit) {
        val port = freePort()
        withSettings({ serverPort = port; confirmUnknownDevices = false; showLogOnConnect = false; change() }) {
            val devices = ConnectionTestSupport.newService()
            try {
                assertTrue(devices.startListening(notify = false))
                AutoJs6LogService.getInstance(project).watch(devices, testRootDisposable)
                block(devices, port)
            } finally {
                Disposer.dispose(devices)
            }
        }
    }

    private fun connect(fake: FakeAutoJs6, port: Int, devices: AutoJs6DeviceService): FakePeer {
        val peer = fake.connect("127.0.0.1", port)
        val id = fake.behavior.deviceId
        waitUntil("$id to attach") { devices.connections.any { it.deviceId == id } }
        // The log service hears of the connection through a listener, a moment after the device service lists it.
        waitUntil("the log of $id") { AutoJs6LogService.getInstance(project).channel(id)?.connected == true }
        return peer
    }

    fun testOneLogPerDeviceWithLevelsAndSystemLines() = withDevices { devices, port ->
        val logs = AutoJs6LogService.getInstance(project)
        val peer = connect(fake("log-1", "Pixel Log"), port, devices)
        val channel = logs.channel("log-1")!!
        assertTrue(channel.connected)
        assertEquals("Pixel Log", channel.deviceName)

        peer.sendLog("12:00:00.000/I: hello")
        peer.sendLog("12:00:00.001/D: details")
        peer.sendLog("12:00:00.002/E: Error: boom\n    at \$remote/main.js:3")
        waitUntil("three frames") { channel.received == 3L }

        val entries = channel.snapshot()
        assertEquals(AutoJs6Bundle.message("log.system.connected", "Pixel Log", "6.8.0"), entries[0].text)
        assertTrue(entries[0].system)
        assertEquals(listOf(DeviceLogLevel.INFO, DeviceLogLevel.DEBUG, DeviceLogLevel.ERROR), entries.drop(1).map { it.level })

        logs.level = DeviceLogLevel.INFO
        try {
            val visible = channel.visibleEntries()
            assertEquals(listOf(true, false, false), visible.map { it.system })
            assertEquals(listOf(DeviceLogLevel.INFO, DeviceLogLevel.ERROR), visible.drop(1).map { it.level })
        } finally {
            logs.level = DeviceLogLevel.VERBOSE
        }

        assertTrue(logs.showDeviceLog("log-1"))
        assertFalse(logs.showDeviceLog("no-such-device"))

        peer.sendBye("user")
        waitUntil("the device to detach") { !channel.connected }
        val last = channel.snapshot().last()
        assertTrue(last.system)
        assertTrue(last.text, last.text.startsWith(AutoJs6Bundle.message("log.system.disconnected", "Pixel Log", "")))
        // The log is kept (setting off) and showDeviceLog still finds it.
        assertSame(channel, logs.channel("log-1"))
        assertTrue(logs.showDeviceLog("log-1"))

        // The same device again: same log, "reconnected".
        connect(fakes[0], port, devices)
        waitUntil("the log to be connected again") { channel.connected }
        assertSame(channel, logs.channel("log-1"))
        assertEquals(AutoJs6Bundle.message("log.system.reconnected", "Pixel Log", "6.8.0"), channel.snapshot().last().text)
    }

    fun testManyLinesArriveWithoutLoss() = withDevices { devices, port ->
        val peer = connect(fake("log-burst", "Burst"), port, devices)
        val channel = AutoJs6LogService.getInstance(project).channel("log-burst")!!
        repeat(LINES) { peer.sendLog("12:00:00.000/I: line $it") }
        waitUntil("$LINES frames", timeoutMillis = 30_000) { channel.received == LINES.toLong() }
        val texts = channel.snapshot().filterNot { it.system }.map { it.text }
        assertEquals((0 until LINES).map { "12:00:00.000/I: line $it" }, texts)
    }

    fun testLogIsRemovedOnDisconnectWhenTheSettingIsOn() = withDevices({ disposeLogOnDisconnect = true }) { devices, port ->
        val logs = AutoJs6LogService.getInstance(project)
        val peer = connect(fake("log-gone", "Gone"), port, devices)
        assertNotNull(logs.channel("log-gone"))
        peer.sendBye("user")
        waitUntil("the log to be removed") { logs.channel("log-gone") == null }
        assertFalse(logs.showDeviceLog("log-gone"))
    }

    fun testConsoleOfATabFollowsTheLevelFilter() {
        val logs = AutoJs6LogService.getInstance(project)
        val channel = DeviceLogChannel("panel-1", "Panel") { logs.level }
        channel.append("12:00:00.000/D: debug line")
        channel.append("12:00:00.001/W: warn line")
        val panel = DeviceLogPanel(project, channel)
        Disposer.register(testRootDisposable, panel)
        val console = panel.console as ConsoleViewImpl
        console.flushDeferredText()
        assertTrue(console.text, console.text.contains("debug line") && console.text.contains("warn line"))

        // ConsoleView.clear() empties the document with a flush request of its own: wait for the console to settle.
        logs.level = DeviceLogLevel.WARN
        try {
            channel.refilter()
            waitUntil("the console to drop the debug line") { !console.text.contains("debug line") }
            waitUntil("the console to show the warn line once") { console.text.split("warn line").size == 2 }
            channel.append("12:00:00.002/E: later error")
            waitUntil("the later error") { console.text.contains("later error") }
        } finally {
            logs.level = DeviceLogLevel.VERBOSE
        }

        channel.clear()
        assertTrue(channel.snapshot().isEmpty())
        waitUntil("the console to be empty") { console.text.isBlank() }
    }

    fun testHyperlinksResolveThroughRecentFilesNamesAndRoots() {
        // The light test project is shared: forget what the run tests remembered.
        AutoJs6LogSources.getInstance(project).clear()
        val first = myFixture.addFileToProject("one/main.js", "").virtualFile
        val second = myFixture.addFileToProject("two/main.js", "").virtualFile
        val util = myFixture.addFileToProject("demo/lib/util.js", "abcdefghij${LF}".repeat(20)).virtualFile
        val sources = AutoJs6LogSources.getInstance(project)

        // Roots: the longest tail of a device path that exists under a content root, or under a project run recently.
        assertEquals(util, sources.resolve("/storage/emulated/0/Scripts/demo/lib/util.js"))
        assertNull(sources.resolve("\$remote/lib/util.js"))
        sources.rememberProject(util.parent.parent)
        assertEquals(util, sources.resolve("\$remote/lib/util.js"))
        assertNull(sources.resolve("\$remote/missing.js"))

        // Recent files win over roots; the newest of equal matches first.
        sources.rememberFile(second)
        sources.rememberFile(first)
        assertEquals(first, sources.resolve("\$remote/main.js"))
        sources.rememberFile(second)
        assertEquals(second, sources.resolve("\$remote/main.js"))
        assertEquals(first, sources.resolve("/sdcard/one/main.js"))
        assertEquals(listOf(second, first), sources.recentFiles.take(2))

        // A name AutoJs6 reported for a script started from this project wins over everything.
        sources.rememberRemoteName("\$remote/main.js", first)
        assertEquals(first, sources.resolve("\$remote/main.js"))

        // Local absolute paths are used as they are.
        val dir = Files.createTempDirectory("autojs6-log")
        val local = Files.writeString(dir.resolve("local.js"), "")
        try {
            val file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(local)!!
            assertEquals(file, sources.resolve(local.toString()))
        } finally {
            Files.deleteIfExists(local)
            Files.deleteIfExists(dir)
        }

        // The console filter turns the positions into links to those files (0-based line and column).
        val filter = AutoJs6LogFilter(project)
        val line = "    at \$remote/lib/util.js:12:5 and missing.js:3\n"
        val result = filter.applyFilter(line, 100 + line.length)!!
        val item = result.resultItems.single()
        assertEquals("\$remote/lib/util.js:12:5", line.substring(item.highlightStartOffset - 100, item.highlightEndOffset - 100))
        val info = item.hyperlinkInfo as OpenFileHyperlinkInfo
        assertEquals(util, info.virtualFile)
        val descriptor = info.descriptor!!
        if (descriptor.line >= 0) {
            assertEquals(11, descriptor.line)
            assertEquals(4, descriptor.column)
        } else {
            val document = FileDocumentManager.getInstance().getDocument(util)!!
            assertEquals(document.getLineStartOffset(11) + 4, descriptor.offset)
        }
        assertNull(filter.applyFilter("no positions here\n", 18))
    }

    /**
     * Q97 = B (T209): the log console has the plugin's filters only. Device paths that map to local files and web
     * addresses are links, each once; a "text: number" line stays text. (The platform's predefined filters, which made
     * such lines "path:line" links, are computed only once a console is shown, so the E4 smoke run checks their absence
     * in a real IDE.)
     */
    fun testLogConsoleLinksMappedPathsAndWebAddresses() {
        AutoJs6LogSources.getInstance(project).clear()
        val util = myFixture.addFileToProject("q97/lib/util.js", "abcdefghij${LF}".repeat(20)).virtualFile
        AutoJs6LogSources.getInstance(project).rememberProject(util.parent.parent)

        val screen = "12:00:00.000/D: Screen: 1800 x 2880"
        val web = "12:00:00.001/I: docs at https://example.com/autojs6"
        val stack = "    at \$remote/lib/util.js:12:5"
        val channel = DeviceLogChannel("q97", "Q97") { DeviceLogLevel.VERBOSE }
        listOf(screen, web, stack).forEach { channel.append(it) }
        val panel = DeviceLogPanel(project, channel)
        Disposer.register(testRootDisposable, panel)
        val console = panel.console as ConsoleViewImpl
        console.flushDeferredText()
        waitUntil("the links of the device log") { links(console).size >= 2 }
        // The filters run in the background: give a late link the chance to appear before checking there is none.
        Thread.sleep(500)
        com.intellij.testFramework.PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        val found = links(console)
        assertTrue(found.toString(), found.none { (text, _) -> text.contains("Screen") })
        val url = found.filter { (text, _) -> text == "https://example.com/autojs6" }
        assertEquals(found.toString(), 1, url.size)
        val file = found.single { (text, _) -> text == "\$remote/lib/util.js:12:5" }
        assertEquals(util, (file.second as OpenFileHyperlinkInfo).virtualFile)
        assertEquals(found.toString(), 2, found.size)
    }

    /** The console's links as (text, info), in document order. */
    private fun links(console: ConsoleViewImpl): List<Pair<String, HyperlinkInfo?>> {
        val document = console.editor!!.document
        return console.hyperlinks.getAllHyperlinks(0, document.textLength).sortedBy { it.startOffset }
            .map { document.getText(TextRange(it.startOffset, it.endOffset)) to EditorHyperlinkSupport.getHyperlinkInfo(it) }
    }

    fun testDebugLogSwitchRaisesThePluginCategory() {
        val child = Logger.getInstance("#io.github.supermonster003.autojs6.devprotocol")
        PluginDebugLog.apply(true)
        try {
            assertTrue(child.isDebugEnabled)
        } finally {
            PluginDebugLog.apply(false)
        }
        assertFalse(PluginDebugLog.isRaised)
    }

    companion object {
        private const val LINES = 3_000
        private const val LF = '\n'
    }
}
