package io.github.supermonster003.autojs6.jetbrains.debug.lsp4ij

import com.google.gson.JsonObject
import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.xdebugger.impl.XDebugSessionImpl
import io.github.supermonster003.autojs6.devprotocol.debug.Dap
import io.github.supermonster003.autojs6.devprotocol.debug.DebugPairing
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import io.github.supermonster003.autojs6.jetbrains.debug.AutoJs6DebugService
import io.github.supermonster003.autojs6.jetbrains.debug.AutoJs6DebugSession
import io.github.supermonster003.autojs6.jetbrains.debug.DebugRequest
import io.github.supermonster003.autojs6.jetbrains.debug.DebugSettings
import io.github.supermonster003.autojs6.jetbrains.debug.DebugMessages
import io.github.supermonster003.autojs6.jetbrains.debug.DebugTestCase
import io.github.supermonster003.autojs6.jetbrains.debug.FakeProbe
import io.github.supermonster003.autojs6.jetbrains.debug.Lsp4ijSupport
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

/**
 * Debug sessions end to end in an IDE with LSP4IJ and the JavaScript debugger (3-Probe P9.2 items 2 and 3, the spike
 * scenarios): started through [AutoJs6DebugService] like the Debug button, bootstrapped over `debug.info` /
 * `debug.start` of a fake AutoJs6, relayed to [FakeProbe]; JavaScript line breakpoints (T222), frames, variables,
 * evaluate, `continued` (Q143 B), LAN pairing keys (Q122 B, Q160 A), attach, and the problems of the bootstrap.
 */
class DebugSessionTest : DebugTestCase() {

    override fun tearDown() {
        try {
            DebugMessages.pairingTimeoutAfterMillis = PAIRING_TIMEOUT_AFTER_MILLIS
            AutoJs6DebugSession.testProgress = null
        } catch (e: Throwable) {
            addSuppressedException(e)
        } finally {
            super.tearDown()
        }
    }

    fun testLaunchStopsAtAJavaScriptBreakpoint() = withDevices { devices, port ->
        val probe = probe()
        connect(debugFake("dbg-1", "Fake Phone", probe), port, devices)
        useChannel()
        val file = script("main.js", SCRIPT)
        assertTrue(Lsp4ijSupport.hasJavaScriptDebugger())
        addBreakpoint(JAVASCRIPT_BREAKPOINT, file, 2)

        val tracked = startDebug(DebugSettings(name = "main.js", path = file.path))
        awaitSuspended(tracked)
        // T311: the console says once what is being prepared.
        val preparing = AutoJs6Bundle.message("debug.console.preparing", "main.js", "Fake Phone")
        assertEquals(consoleOf(tracked.session), 1, consoleOf(tracked.session).split(preparing).size - 1)

        val frame = tracked.session.currentStackFrame!!
        assertEquals(file, frame.sourcePosition?.file)
        assertEquals(2, frame.sourcePosition?.line)
        assertEquals(mapOf("a" to "20", "b" to "42"), variables(frame))
        assertEquals("62", evaluate(frame, "a + b"))

        val initialize = probe.requests("initialize").single()
        assertEquals("autojs6-jetbrains", FakeProbe.str(Dap.arguments(initialize)?.get("clientID")))
        assertEquals("autojs6", FakeProbe.str(Dap.arguments(initialize)?.get("adapterID")))

        val launch = Dap.arguments(probe.requests("launch").single())!!
        assertEquals("autojs6", FakeProbe.str(launch["type"]))
        assertEquals("launch", FakeProbe.str(launch["request"]))
        assertEquals(file.toNioPath().toString(), FakeProbe.str(launch["program"]))
        assertEquals(SCRIPT, FakeProbe.str(launch["content"]))
        assertFalse("not a LAN channel: no child sessions here", launch["childSessions"].asBoolean)
        assertTrue(launch["terminateOnDisconnect"].asBoolean)
        assertNull(launch[DebugPairing.KEY_ARGUMENT])
        assertNull(launch[DebugPairing.SAVES_KEY_ARGUMENT])

        val breakpoints = probe.requests("setBreakpoints").mapNotNull { Dap.arguments(it) }.first { it.getAsJsonArray("breakpoints").size() > 0 }
        assertEquals(file.toNioPath().toString(), FakeProbe.str(breakpoints.getAsJsonObject("source")["path"]))
        assertEquals(3, breakpoints.getAsJsonArray("breakpoints")[0].asJsonObject["line"].asInt)

        // Q143 B: a `continued` from the phone (the script was resumed there) resumes the IDE side as well.
        probe.event("continued", FakeProbe.obj("threadId" to 1, "allThreadsContinued" to true))
        waitUntil("the session to resume after continued", 10_000) { !tracked.session.isSuspended }
        assertTrue(tracked.resumed.get() > 0)

        stopAndAwait(tracked)
        waitUntil("the channel to be closed", 10_000) { cleanups.get() == 1 }
        assertEquals(emptyList<String>(), dialogs)
    }

    fun testLanPairingKeysAreKeptAndSentAgain() = withDevices { devices, port ->
        val probe = probe()
        val fake = debugFake("dbg-lan", "Fake Phone", probe)
        connect(fake, port, devices)
        useChannel(lan = true, host = "192.168.9.9")
        val identity = DebugPairing.identity("dbg-lan", "192.168.9.9")!!
        val file = script("lan.js", SCRIPT)
        addBreakpoint(JAVASCRIPT_BREAKPOINT, file, 2)

        // The phone asks for confirmation: no launch response for 3 s, then a key with the response.
        probe.launchDelayMillis = 3_000
        probe.pairingKey = PAIRING_KEY
        val waiting = AutoJs6Bundle.message("debug.pairing.waiting", "Fake Phone")
        val first = startDebug(DebugSettings(name = "lan.js", path = file.path, childSessions = true))
        val hint = awaitNotification(waiting)
        awaitSuspended(first)
        waitUntil("the waiting hint to go away", 10_000) { hint.isExpired }
        awaitNotification(AutoJs6Bundle.message("debug.pairing.stored", "Fake Phone"))
        waitUntil("the key in PasswordSafe", 10_000) {
            PasswordSafe.instance.getPassword(AutoJs6DebugSession.pairingAttributes(identity)) == PAIRING_KEY
        }
        val firstLaunch = Dap.arguments(probe.requests("launch").single())!!
        assertTrue(firstLaunch[DebugPairing.SAVES_KEY_ARGUMENT].asBoolean)
        assertNull(firstLaunch[DebugPairing.KEY_ARGUMENT])
        assertTrue("child sessions are asked for, and a LAN channel has them", firstLaunch["childSessions"].asBoolean)
        stopAndAwait(first)

        // The second session sends the kept key; the phone answers at once, so there is no waiting hint.
        probe.launchDelayMillis = 0
        probe.pairingKey = null
        val hintsBefore = notifications.count { it.content == waiting }
        val second = startDebug(DebugSettings(name = "lan.js", path = file.path))
        awaitSuspended(second)
        val secondLaunch = Dap.arguments(probe.requests("launch")[1])!!
        assertEquals(PAIRING_KEY, FakeProbe.str(secondLaunch[DebugPairing.KEY_ARGUMENT]))
        assertTrue(secondLaunch[DebugPairing.SAVES_KEY_ARGUMENT].asBoolean)
        pause(AutoJs6DebugSession.PAIRING_HINT_DELAY_MILLIS + 500)
        assertEquals(hintsBefore, notifications.count { it.content == waiting })
        stopAndAwait(second)
        assertEquals(emptyList<String>(), dialogs)
    }

    /** T312 (E4 2026-11-27 P9.2 item 12): Pause Program works on a running script; Resume runs it on. */
    fun testPauseProgramPausesARunningScript() = withDevices { devices, port ->
        val probe = probe()
        connect(debugFake("dbg-pause", "Fake Phone", probe), port, devices)
        useChannel()
        val file = script("pause.js", SCRIPT)

        val tracked = startDebug(DebugSettings(name = "pause.js", path = file.path))
        waitUntil("the configuration to be done", 30_000) { probe.requests("configurationDone").isNotEmpty() }
        assertFalse(tracked.session.isSuspended)
        assertTrue("the Pause action is enabled", (tracked.session as XDebugSessionImpl).isPauseActionSupported)
        tracked.session.pause()
        awaitSuspended(tracked)
        assertEquals(1, probe.requests("pause").size)
        assertEquals(1, tracked.paused.get())

        tracked.session.resume()
        waitUntil("the continue request", 10_000) { probe.requests("continue").isNotEmpty() }
        // The fake script ends when it continues.
        waitUntil("the session to end", 20_000) { tracked.stopped.get() || tracked.session.isStopped }
        assertEquals(emptyList<String>(), dialogs)
    }

    /**
     * T310 (E4 2026-11-27 P9.2 item 10): the phone refused the pairing. The console and a notification say so in the
     * plugin language, without exception classes or the error code, and the session ends.
     */
    fun testARefusedPairingIsExplained() = withDevices { devices, port ->
        val probe = probe()
        connect(debugFake("dbg-refused", "Fake Phone", probe), port, devices)
        useChannel(lan = true, host = "192.168.9.8")
        probe.launchError = DebugMessages.PAIRING_REFUSED to "3-Probe Debugger: the pairing was refused on the phone"
        val file = script("refused.js", SCRIPT)

        val tracked = startDebug(DebugSettings(name = "refused.js", path = file.path))
        val text = AutoJs6Bundle.message("debug.start.pairing.refused", "Fake Phone")
        val notification = awaitNotification(text)
        assertEquals(listOf(AutoJs6Bundle.message("debug.action.retry")), notification.actions.map { it.templateText })
        waitUntil("the session to end", 20_000) { tracked.stopped.get() || tracked.session.isStopped }
        assertStartFailureConsole(consoleOf(tracked.session), text)
        assertEquals("one notification", 1, notifications.count { it.content == text })
        waitUntil("the channel to be closed", 10_000) { cleanups.get() == 1 }
        assertEquals(emptyList<String>(), dialogs)
    }

    /** T310: nobody answered on the phone within 90 s (here: a shorter deadline). */
    fun testAPairingTimeoutIsExplained() = withDevices { devices, port ->
        val probe = probe()
        connect(debugFake("dbg-timeout", "Fake Phone", probe), port, devices)
        useChannel(lan = true, host = "192.168.9.7")
        DebugMessages.pairingTimeoutAfterMillis = 1_000
        probe.launchDelayMillis = 2_000
        probe.launchError = DebugMessages.PAIRING_REFUSED to "3-Probe Debugger: the pairing was not confirmed in time"
        val file = script("timeout.js", SCRIPT)

        val tracked = startDebug(DebugSettings(name = "timeout.js", path = file.path))
        // The waiting hint first, then the explanation; the hint goes away.
        val hint = awaitNotification(AutoJs6Bundle.message("debug.pairing.waiting", "Fake Phone"))
        val text = AutoJs6Bundle.message("debug.start.pairing.timeout", "Fake Phone", DebugMessages.PAIRING_CONFIRM_SECONDS)
        awaitNotification(text)
        waitUntil("the session to end", 20_000) { tracked.stopped.get() || tracked.session.isStopped }
        waitUntil("the waiting hint to go away", 10_000) { hint.isExpired }
        assertStartFailureConsole(consoleOf(tracked.session), text)
        assertTrue(text, text.contains("90"))
        assertEquals(emptyList<String>(), dialogs)
    }

    /** T310: other refusals keep 3-Probe's text, without the error code. */
    fun testOtherStartFailuresAreExplained() {
        assertEquals(
            AutoJs6Bundle.message("debug.start.token", "Pixel"),
            DebugMessages.startFailure("token_required", "3-Probe Debugger: a token is required", "Pixel", 0),
        )
        assertEquals(
            AutoJs6Bundle.message("debug.start.too.many", "Pixel"),
            DebugMessages.startFailure("too_many_sessions", "3-Probe Debugger: too many sessions", "Pixel", 0),
        )
        assertEquals(
            AutoJs6Bundle.message("debug.start.failed", "Pixel", "3-Probe Debugger: the host is unavailable"),
            DebugMessages.startFailure("host_unavailable", "3-Probe Debugger: the host is unavailable", "Pixel", 0),
        )
        assertEquals(AutoJs6Bundle.message("debug.start.failed", "Pixel", "busy"), DebugMessages.startFailure("busy", null, "Pixel", 0))
        assertEquals(
            AutoJs6Bundle.message("debug.start.pairing.timeout", "Pixel", 90),
            DebugMessages.startFailure(DebugMessages.PAIRING_REFUSED, null, "Pixel", 90_000),
        )
        assertEquals(
            AutoJs6Bundle.message("debug.start.pairing.refused", "Pixel"),
            DebugMessages.startFailure(DebugMessages.PAIRING_REFUSED, null, "Pixel", 3_000),
        )
    }

    /**
     * The project save uses the debugger's launch indicator. The session goes on once the device copy matches.
     */
    fun testAProjectDebugSaysItSavesTheProject() = withDevices { devices, port ->
        val probe = probe()
        val fake = debugFake("dbg-project", "Fake Phone", probe)
        connect(fake, port, devices)
        useChannel()
        val dir = tempDir().resolve("demo-app")
        Files.createDirectories(dir.resolve("lib"))
        Files.writeString(dir.resolve("project.json"), PROJECT_JSON)
        Files.writeString(dir.resolve("main.js"), SCRIPT)
        Files.writeString(dir.resolve("lib/a.js"), "module.exports = 1;\n")
        val remote = fake.fs.workingDir + "/demo-app"
        val indicators = CopyOnWriteArrayList<ProgressIndicator>()
        AutoJs6DebugSession.testProgress = { indicator ->
            indicators += indicator
            // The fake does not unpack the archive. Leave one file outstanding until the save is visible.
            for (relative in listOf("project.json", "main.js")) {
                fake.fs.writeFile("$remote/$relative", Files.readAllBytes(dir.resolve(relative)))
            }
        }

        val tracked = startDebug(DebugSettings(name = "Demo App", path = dir.toString(), isProject = true))
        val title = AutoJs6Bundle.message("debug.project.saving.progress", "Demo App", "Fake Phone")
        val partial = AutoJs6Bundle.message("debug.project.saving.percent", title, 66)
        val details = AutoJs6Bundle.message("debug.project.saving.left", 1, 3)
        waitUntil("the collapsed launch text and file progress", 15_000) {
            indicators.singleOrNull()?.let {
                it.text == partial && it.text2 == details && !it.isIndeterminate && it.fraction == 2.0 / 3
            } == true
        }
        assertTrue("launch must wait for the device copy", probe.requests("launch").isEmpty())
        fake.fs.writeFile("$remote/lib/a.js", Files.readAllBytes(dir.resolve("lib/a.js")))
        waitUntil("the launch", 30_000) { probe.requests("launch").isNotEmpty() }
        assertFalse("save text left after launch", indicators.single().text.orEmpty().contains(title))
        val console = consoleOf(tracked.session)
        assertEquals(console, 1, console.split(AutoJs6Bundle.message("debug.project.saving", "Demo App", "Fake Phone")).size - 1)
        stopAndAwait(tracked)
        assertEquals(emptyList<String>(), dialogs)
    }

    fun testCancellingProjectSaveStopsTheLaunch() = withDevices { devices, port ->
        val probe = probe()
        connect(debugFake("dbg-cancel-project", "Fake Phone", probe), port, devices)
        useChannel()
        val dir = tempDir().resolve("cancel-project")
        Files.createDirectories(dir)
        Files.writeString(dir.resolve("project.json"), PROJECT_JSON)
        Files.writeString(dir.resolve("main.js"), SCRIPT)
        val saving = AtomicReference<ProgressIndicator>()
        AutoJs6DebugSession.testProgress = saving::set
        val tracked = startDebug(DebugSettings(name = "Cancel save", path = dir.toString(), isProject = true))
        waitUntil("the project save to start", 15_000) { saving.get() != null }
        saving.get().cancel()
        waitUntil("the cancelled launch to end", 15_000) { tracked.session.isStopped }
        assertTrue("a cancelled save sent a launch", probe.requests("launch").isEmpty())
        assertFalse(consoleOf(tracked.session).contains("CancellationException"))
    }

    private fun assertStartFailureConsole(console: String, text: String) {
        assertTrue(console, console.contains(text))
        for (unwanted in listOf("Exception", "pairing_refused", "jsonrpc", "the connection to 3-Probe Debugger ended")) {
            assertFalse("\"$unwanted\" in the console: $console", console.contains(unwanted))
        }
        assertEquals(console, 1, console.split(text).size - 1)
    }

    fun testAttachSendsTheTarget() = withDevices { devices, port ->
        val probe = probe()
        probe.attachError = null
        connect(debugFake("dbg-attach", "Fake Phone", probe), port, devices)
        useChannel()

        val tracked = startDebug(DebugSettings(name = "worker", request = DebugRequest.ATTACH, targetName = "worker.js", waitForTarget = true))
        waitUntil("the attach request", 30_000) { probe.requests("attach").isNotEmpty() }
        val attach = Dap.arguments(probe.requests("attach").single())!!
        assertEquals("attach", FakeProbe.str(attach["request"]))
        assertEquals("worker.js", FakeProbe.str(attach["targetName"]))
        assertTrue(attach["waitForTarget"].asBoolean)
        assertFalse(attach["terminateOnDisconnect"].asBoolean)
        assertNull(attach["program"])
        assertNull(attach["content"])
        assertTrue(probe.requests("launch").isEmpty())

        stopAndAwait(tracked)
        waitUntil("the channel to be closed", 10_000) { cleanups.get() == 1 }
    }

    fun testNoDebuggerOnThePhoneIsReported() = withDevices { devices, port ->
        val probe = probe()
        val info = FakeProbe.obj("supported" to true, "available" to false, "reason" to "not_installed")
        connect(debugFake("dbg-missing", "Fake Phone", probe, info), port, devices)
        useChannel()
        val file = script("missing.js", SCRIPT)

        AutoJs6DebugService.getInstance(project).start(DebugSettings(name = "missing.js", path = file.path))
        awaitNotification(AutoJs6Bundle.message("debug.problem.not.installed", "Fake Phone"))
        pause(500)
        assertTrue(probe.requests.isEmpty())
        assertEquals(0, cleanups.get())
    }

    fun testAStoppedDebuggerAsksToOpenItOnce() = withDevices { devices, port ->
        // 3-Probe N1: a new install is in the Android stopped state, which AutoJs6 reports as "activation_required".
        val probe = probe()
        val info = FakeProbe.obj("supported" to true, "available" to false, "reason" to "activation_required", "pluginVersion" to "1.1.0", "state" to "stopped")
        connect(debugFake("dbg-stopped", "Fake Phone", probe, info), port, devices)
        useChannel()
        val file = script("stopped.js", SCRIPT)

        AutoJs6DebugService.getInstance(project).start(DebugSettings(name = "stopped.js", path = file.path))
        awaitNotification(AutoJs6Bundle.message("debug.problem.activation.required", "Fake Phone") + " " + AutoJs6Bundle.message("debug.problem.first.open"))
        pause(500)
        assertTrue(probe.requests.isEmpty())
    }

    fun testAnAppWithoutRemoteDebuggingIsReported() = withDevices { devices, port ->
        val probe = probe()
        connect(debugFake("dbg-packaged", "Fake Phone", probe, JsonObject().apply { addProperty("supported", false) }), port, devices)
        useChannel()
        val file = script("packaged.js", SCRIPT)

        AutoJs6DebugService.getInstance(project).start(DebugSettings(name = "packaged.js", path = file.path))
        awaitNotification(AutoJs6Bundle.message("debug.problem.no.remote", "Fake Phone"))
        pause(500)
        assertTrue(probe.requests.isEmpty())
    }

    companion object {
        const val JAVASCRIPT_BREAKPOINT = "javascript"

        private const val PROJECT_JSON = """{"name": "Demo App", "main": "main.js"}"""

        private val PAIRING_TIMEOUT_AFTER_MILLIS = DebugMessages.pairingTimeoutAfterMillis

        /** Not a real key: 3-Probe Debugger hands out 64 hex digits. */
        private const val PAIRING_KEY = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
    }
}
