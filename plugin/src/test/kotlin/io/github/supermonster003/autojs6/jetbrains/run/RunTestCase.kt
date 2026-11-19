package io.github.supermonster003.autojs6.jetbrains.run

import com.intellij.notification.Notification
import com.intellij.notification.Notifications
import com.intellij.openapi.Disposable
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.supermonster003.autojs6.devprotocol.message.Features
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.message.Message
import io.github.supermonster003.autojs6.devprotocol.testing.FakeAutoJs6
import io.github.supermonster003.autojs6.devprotocol.testing.FakeBehavior
import io.github.supermonster003.autojs6.devprotocol.testing.FakePeer
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6DeviceService
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6TargetDeviceService
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.freePort
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.withSettings
import io.github.supermonster003.autojs6.jetbrains.log.AutoJs6LogService
import io.github.supermonster003.autojs6.jetbrains.log.AutoJs6LogSources
import io.github.supermonster003.autojs6.jetbrains.project.AutoJs6ProjectSync
import io.github.supermonster003.autojs6.jetbrains.settings.AutoJs6Settings
import java.awt.Component
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Base of the run platform tests (P3.1 - P3.3, P3.6): fake AutoJs6 devices on a device service of the test, the
 * project's run service pointed at it, notifications of the project collected, the seams of the run service restored.
 */
abstract class RunTestCase : BasePlatformTestCase() {

    private val fakes = ArrayList<FakeAutoJs6>()
    private val tempDirs = ArrayList<Path>()
    private lateinit var savedGuide: (Component?) -> Unit

    /** Notifications shown in the project since the test started. */
    protected val notifications: MutableList<Notification> = CopyOnWriteArrayList()

    protected val runService: AutoJs6RunService get() = AutoJs6RunService.getInstance(project)

    override fun setUp() {
        super.setUp()
        savedGuide = runService.connectGuide
        AutoJs6TargetDeviceService.getInstance(project).select(null)
        project.messageBus.connect(testRootDisposable).subscribe(Notifications.TOPIC, object : Notifications {
            override fun notify(notification: Notification) {
                notifications += notification
            }
        })
    }

    override fun tearDown() {
        try {
            runService.picker = DevicePicker.DIALOG
            runService.connectGuide = savedGuide
            runService.projectPacker = null
            AutoJs6ProjectSync.getInstance(project).clear()
            AutoJs6TargetDeviceService.getInstance(project).select(null)
            fakes.forEach { it.close() }
            tempDirs.forEach { dir -> dir.toFile().deleteRecursively() }
            AutoJs6LogSources.getInstance(project).clear()
        } catch (e: Throwable) {
            addSuppressedException(e)
        } finally {
            super.tearDown()
        }
    }

    /** A fake AutoJs6; [lifecycle] adds `script.lifecycle` (P7.4 hosts). */
    protected fun fake(id: String, name: String, lifecycle: Boolean = false, change: FakeBehavior.() -> Unit = {}): FakeAutoJs6 {
        val behavior = FakeBehavior().apply {
            deviceId = id
            deviceName = name
            appVersion = "6.8.0"
            if (lifecycle) features = features.orEmpty() + Features.SCRIPT_LIFECYCLE
            change()
        }
        return FakeAutoJs6(behavior).also { fakes.add(it) }
    }

    /**
     * A device service of its own on a free port, used by the run, log and target services until [block] returns.
     * Returns `Unit` so that `fun testX() = withDevices { ... }` stays a `void` method (JUnit 3 skips the others).
     */
    protected fun withDevices(change: AutoJs6Settings.SettingsState.() -> Unit = {}, block: (AutoJs6DeviceService, Int) -> Unit) {
        val port = freePort()
        withSettings({ serverPort = port; confirmUnknownDevices = false; showLogOnConnect = false; change() }) {
            val devices = ConnectionTestSupport.newService()
            val scope: Disposable = Disposer.newDisposable(testRootDisposable, "run test devices")
            try {
                assertTrue(devices.startListening(notify = false))
                AutoJs6LogService.getInstance(project).watch(devices, scope)
                runService.useDevices(devices, scope)
                block(devices, port)
            } finally {
                Disposer.dispose(scope)
                Disposer.dispose(devices)
            }
        }
    }

    protected fun connect(fake: FakeAutoJs6, port: Int, devices: AutoJs6DeviceService): FakePeer {
        val peer = fake.connect("127.0.0.1", port)
        val id = fake.behavior.deviceId
        waitUntil("$id to attach") { devices.connections.any { it.deviceId == id && it.isAttached } }
        return peer
    }

    protected fun AutoJs6DeviceService.connection(id: String): DeviceConnection = connections.first { it.deviceId == id }

    /** `command` messages of [peer] with `command` = [name]. */
    protected fun commands(peer: FakePeer, name: String): List<Message> =
        peer.messages("command").filter { it.dataObject.get("command")?.asString == name }

    protected fun awaitCommand(peer: FakePeer, name: String, predicate: (Message) -> Boolean = { true }): Message =
        peer.awaitMessage("command") { it.dataObject.get("command")?.asString == name && predicate(it) }

    /** Waits (EDT pumped) for a notification whose content is [content]. */
    protected fun awaitNotification(content: String): Notification {
        waitUntil("the notification \"$content\"") { notifications.any { it.content == content } }
        return notifications.first { it.content == content }
    }

    /** A directory on disk (run configurations and project runs use local paths), deleted after the test. */
    protected fun tempDir(): Path = Files.createTempDirectory("autojs6-run").toRealPath().also { tempDirs.add(it) }
}
