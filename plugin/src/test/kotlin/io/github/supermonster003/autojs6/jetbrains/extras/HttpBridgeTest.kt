package io.github.supermonster003.autojs6.jetbrains.extras

import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.notification.Notification
import com.intellij.notification.NotificationType
import com.intellij.notification.Notifications
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.withSettings
import io.github.supermonster003.autojs6.jetbrains.extras.http.AutoJs6HttpBridge
import io.github.supermonster003.autojs6.jetbrains.extras.http.HttpCommand
import io.github.supermonster003.autojs6.jetbrains.extras.http.HttpRequest
import io.github.supermonster003.autojs6.jetbrains.project.NewProjectAction
import java.net.BindException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.URI
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList

/**
 * P6.1 in the test IDE: the bridge listens and answers like the extension, a port in use is reported, the commands
 * route to registered actions (the project actions to the ids agreed with P4), paths are checked before an action runs,
 * [ActionInvoker] passes the project and the file to the action, and `newProject` with an existing folder creates the
 * project there without asking (like the extension).
 */
class HttpBridgeTest : BasePlatformTestCase() {

    private lateinit var bridge: AutoJs6HttpBridge
    private val requests: MutableList<HttpRequest> = CopyOnWriteArrayList()
    private val failures: MutableList<Throwable> = CopyOnWriteArrayList()
    private val notifications: MutableList<Notification> = CopyOnWriteArrayList()
    private val registered = ArrayList<String>()
    private val replaced = ArrayList<Pair<String, AnAction>>()
    private lateinit var savedBrowser: (String) -> Unit

    override fun setUp() {
        super.setUp()
        bridge = AutoJs6HttpBridge().also { Disposer.register(testRootDisposable, it) }
        bridge.requestHandler = { requests += it }
        bridge.failureReporter = { _, _, error -> failures += error }
        savedBrowser = ViewDocumentAction.browser
        val listener = object : Notifications {
            override fun notify(notification: Notification) {
                notifications += notification
            }
        }
        ApplicationManager.getApplication().messageBus.connect(testRootDisposable).subscribe(Notifications.TOPIC, listener)
    }

    override fun tearDown() {
        try {
            ViewDocumentAction.browser = savedBrowser
            registered.forEach { ActionManager.getInstance().unregisterAction(it) }
            replaced.forEach { (id, original) -> ActionManager.getInstance().replaceAction(id, original) }
        } catch (e: Throwable) {
            addSuppressedException(e)
        } finally {
            super.tearDown()
        }
    }

    private fun get(address: InetSocketAddress, pathAndQuery: String): Pair<Int, String> {
        val url = URI("http://127.0.0.1:${address.port}$pathAndQuery").toURL()
        // Like curl: no proxy. The IDE's proxy selector may need the EDT on its first use, which this test thread blocks.
        val connection = url.openConnection(Proxy.NO_PROXY) as HttpURLConnection
        connection.connectTimeout = 5_000
        connection.readTimeout = 5_000
        try {
            val code = connection.responseCode
            val body = if (code == 200) connection.inputStream.use { String(it.readBytes(), Charsets.UTF_8) } else ""
            return code to body
        } finally {
            connection.disconnect()
        }
    }

    private fun listen(): InetSocketAddress = bridge.start("127.0.0.1", 0) ?: throw AssertionError("Bridge did not start: $failures")

    /** The bridge's own dispatch instead of the recording handler of [setUp]. */
    private fun dispatchForReal() {
        val method = AutoJs6HttpBridge::class.java.getDeclaredMethod("dispatch", HttpRequest::class.java).apply { isAccessible = true }
        bridge.requestHandler = { request -> method.invoke(bridge, request) }
    }

    fun testExecAnswersLikeTheExtensionBeforeTheCommandRuns() {
        val address = listen()
        assertEquals(InetAddress.getByName("127.0.0.1"), address.address)
        assertEquals(200 to "command: run --> /sdcard/a.js", get(address, "/exec?cmd=run&path=%2Fsdcard%2Fa.js"))
        assertEquals(200 to "command: stopAll", get(address, "/exec?cmd=stopAll"))
        assertEquals("unknown commands are answered too, then reported", 200 to "command: nope", get(address, "/exec?cmd=nope"))
        waitUntil("three requests", LONG_WAIT) { requests.size == 3 }
        assertEquals(listOf(HttpRequest("run", "/sdcard/a.js"), HttpRequest("stopAll", null), HttpRequest("nope", null)), requests)
    }

    fun testOtherPathsAreNotFound() {
        val address = listen()
        assertEquals(404, get(address, "/").first)
        assertEquals(404, get(address, "/exec/run?cmd=run").first)
        assertEquals(404, get(address, "/EXEC?cmd=run").first)
        assertTrue(requests.isEmpty())
    }

    fun testStopReleasesThePort() {
        val address = listen()
        bridge.stop()
        assertNull(bridge.address)
        ServerSocket().use { it.bind(InetSocketAddress("127.0.0.1", address.port)) }
    }

    fun testPortInUseIsReported() {
        ServerSocket().use { taken ->
            taken.bind(InetSocketAddress("127.0.0.1", 0))
            assertNull(bridge.start("127.0.0.1", taken.localPort))
            assertNull(bridge.address)
            assertEquals(1, failures.size)
            assertTrue("${failures.single()}", failures.single() is BindException)
        }
        val text = AutoJs6Bundle.message("extras.http.port.in.use", "127.0.0.1", 10347)
        assertTrue(text, text.contains("127.0.0.1:10347"))
    }

    fun testSettingsSwitchTheBridgeOnAndOff() {
        val port = ServerSocket(0).use { it.localPort }
        withSettings({ httpEnabled = true; httpHost = "127.0.0.1"; httpPort = port }) {
            assertEquals(port, bridge.applySettings()?.port)
            assertEquals(port, bridge.address?.port)
        }
        withSettings({ httpEnabled = false }) {
            assertNull(bridge.applySettings())
            assertNull(bridge.address)
        }
    }

    /** The six project action ids agreed with P4 are registered, and all 16 commands resolve to registered actions. */
    fun testEveryCommandRoutesToARegisteredAction() {
        val manager = ActionManager.getInstance()
        for (id in ExtrasActionIds.PROJECT_ACTIONS) {
            assertNotNull("project action $id is not registered", manager.getAction(id))
        }
        assertEquals(16, HttpCommand.entries.size)
        for (command in HttpCommand.entries) {
            assertNotNull("${command.cmd} -> ${command.actionId} is not registered", manager.getAction(command.actionId))
        }
    }

    fun testCommandsRunTheirActionsAfterTheirPathsAreChecked() {
        val opened = CopyOnWriteArrayList<String>()
        ViewDocumentAction.browser = { opened += it }
        dispatchForReal()
        val address = listen()

        get(address, "/exec?cmd=viewDocument&path=ignored")
        waitUntil("the documentation opened", LONG_WAIT) { opened.isNotEmpty() }
        assertEquals(listOf(ViewDocumentAction.DOCS_URL), opened)

        get(address, "/exec?cmd=nope")
        waitUntil("an error for the unknown command", LONG_WAIT) { notifications.any { it.content == AutoJs6Bundle.message("extras.http.unknown", "nope") } }

        // The light fixture's files live in memory; the bridge resolves paths on the local file system.
        val dir = Files.createTempDirectory("jb-p6-http")
        val image = Files.write(dir.resolve("logo.png"), byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47))
        try {
            val missing = dir.resolve("missing.js").toUri().toString()
            get(address, "/exec?cmd=stop&path=$missing")
            waitUntil("an error for the missing file", LONG_WAIT) {
                notifications.any { it.type == NotificationType.ERROR && it.content == AutoJs6Bundle.message("extras.http.not.found", "stop", missing) }
            }

            val text = image.toString()
            get(address, "/exec?cmd=run&path=" + URLEncoder.encode(text, Charsets.UTF_8))
            waitUntil("an error for a file that is not a script", LONG_WAIT) {
                notifications.any { it.content == AutoJs6Bundle.message("extras.http.not.script", "run", text) }
            }
        } finally {
            Files.deleteIfExists(image)
            Files.deleteIfExists(dir)
        }
    }

    fun testInvokerPassesProjectAndFileAndReportsDisabledActions() {
        // The headless data manager of tests ignores the component's data; the IDE's own one reads it.
        HeadlessDataManager.fallbackToProductionDataManager(testRootDisposable)
        val action = CaptureAction()
        register("AutoJs6.Test.Capture", action)
        val file = myFixture.tempDirFixture.createFile("a.js", "toast(1)")

        assertEquals(ActionInvoker.Result.Done, ActionInvoker.invoke("AutoJs6.Test.Capture", project, listOf(file), AutoJs6HttpBridge.PLACE))
        assertEquals(listOf(Call(project, file, AutoJs6HttpBridge.PLACE)), action.calls)

        action.enabled = false
        assertEquals(ActionInvoker.Result.Rejected, ActionInvoker.invoke("AutoJs6.Test.Capture", project, listOf(file), AutoJs6HttpBridge.PLACE))
        assertEquals(1, action.calls.size)

        assertEquals(ActionInvoker.Result.Missing, ActionInvoker.invoke("AutoJs6.Test.NoSuchAction", project, emptyList(), AutoJs6HttpBridge.PLACE))
    }

    /** The bridge names the key only (no code dependency on the `project` package); it must be the key P4.2 reads. */
    fun testTheTargetFolderKeyIsTheOneOfTheNewProjectAction() {
        assertSame(NewProjectAction.TARGET_DIR, ExtrasActionIds.NEW_PROJECT_TARGET_DIR)
    }

    fun testNewProjectWithAnExistingFolderCreatesTheProjectThereWithoutAsking() {
        HeadlessDataManager.fallbackToProductionDataManager(testRootDisposable)
        val action = CaptureAction()
        replace(ExtrasActionIds.NEW_PROJECT, action)
        dispatchForReal()
        val address = listen()
        val dir = Files.createTempDirectory("jb-p6-http")
        val script = Files.write(dir.resolve("main.js"), "toast(1)".toByteArray())
        try {
            get(address, "/exec?cmd=newProject&path=" + URLEncoder.encode(dir.toString(), Charsets.UTF_8))
            waitUntil("newProject with a folder", LONG_WAIT) { action.calls.size == 1 }
            assertEquals(dir.toRealPath(), action.calls[0].targetDir?.toRealPath())
            assertEquals(dir.fileName.toString(), action.calls[0].file?.name)

            // A file or a missing folder: the folder chooser asks (it starts at the file), as in the extension.
            get(address, "/exec?cmd=newProject&path=" + URLEncoder.encode(script.toString(), Charsets.UTF_8))
            waitUntil("newProject with a file", LONG_WAIT) { action.calls.size == 2 }
            assertNull(action.calls[1].targetDir)
            assertEquals("main.js", action.calls[1].file?.name)

            get(address, "/exec?cmd=newProject&path=" + URLEncoder.encode(dir.resolve("missing").toString(), Charsets.UTF_8))
            waitUntil("newProject with a missing folder", LONG_WAIT) { action.calls.size == 3 }
            assertEquals(Call(action.calls[2].project, null, AutoJs6HttpBridge.PLACE), action.calls[2])
        } finally {
            Files.deleteIfExists(script)
            Files.deleteIfExists(dir)
        }
    }

    fun testProjectForPrefersTheProjectOfTheFile() {
        val file = myFixture.tempDirFixture.createFile("b.js", "")
        assertEquals(project, AutoJs6HttpBridge.projectFor(file))
        assertEquals(project, AutoJs6HttpBridge.projectFor(null))
    }

    private fun register(id: String, action: AnAction) {
        ActionManager.getInstance().registerAction(id, action)
        registered += id
    }

    private fun replace(id: String, action: AnAction) {
        val manager = ActionManager.getInstance()
        val original = manager.getAction(id) ?: throw AssertionError("$id is not registered")
        manager.replaceAction(id, action)
        replaced += id to original
    }

    private data class Call(val project: Project?, val file: VirtualFile?, val place: String, val targetDir: Path? = null)

    private companion object {
        /** Upper bound only: the first tests of a run share the EDT with the IDE's own start-up work. */
        const val LONG_WAIT: Long = 30_000
    }

    private class CaptureAction : AnAction() {
        @Volatile
        var enabled = true
        val calls: MutableList<Call> = CopyOnWriteArrayList()

        override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT

        override fun update(e: AnActionEvent) {
            e.presentation.isEnabled = enabled
        }

        override fun actionPerformed(e: AnActionEvent) {
            calls += Call(e.project, e.getData(CommonDataKeys.VIRTUAL_FILE), e.place, e.getData(ExtrasActionIds.NEW_PROJECT_TARGET_DIR))
        }
    }
}
