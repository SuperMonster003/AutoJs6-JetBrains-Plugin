package io.github.supermonster003.autojs6.jetbrains.debug.lsp4ij

import com.google.gson.JsonObject
import com.intellij.ide.passwordSafe.PasswordSafe
import io.github.supermonster003.autojs6.devprotocol.debug.Dap
import io.github.supermonster003.autojs6.devprotocol.debug.DebugPairing
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import io.github.supermonster003.autojs6.jetbrains.debug.AutoJs6DebugService
import io.github.supermonster003.autojs6.jetbrains.debug.AutoJs6DebugSession
import io.github.supermonster003.autojs6.jetbrains.debug.DebugRequest
import io.github.supermonster003.autojs6.jetbrains.debug.DebugSettings
import io.github.supermonster003.autojs6.jetbrains.debug.DebugTestCase
import io.github.supermonster003.autojs6.jetbrains.debug.FakeProbe
import io.github.supermonster003.autojs6.jetbrains.debug.Lsp4ijSupport

/**
 * Debug sessions end to end in an IDE with LSP4IJ and the JavaScript debugger (3-Probe P9.2 items 2 and 3, the spike
 * scenarios): started through [AutoJs6DebugService] like the Debug button, bootstrapped over `debug.info` /
 * `debug.start` of a fake AutoJs6, relayed to [FakeProbe]; JavaScript line breakpoints (T222), frames, variables,
 * evaluate, `continued` (Q143 B), LAN pairing keys (Q122 B, Q160 A), attach, and the problems of the bootstrap.
 */
class DebugSessionTest : DebugTestCase() {

    fun testLaunchStopsAtAJavaScriptBreakpoint() = withDevices { devices, port ->
        val probe = probe()
        connect(debugFake("dbg-1", "Fake Phone", probe), port, devices)
        useChannel()
        val file = script("main.js", SCRIPT)
        assertTrue(Lsp4ijSupport.hasJavaScriptDebugger())
        addBreakpoint(JAVASCRIPT_BREAKPOINT, file, 2)

        val tracked = startDebug(DebugSettings(name = "main.js", path = file.path))
        awaitSuspended(tracked)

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

        /** Not a real key: 3-Probe Debugger hands out 64 hex digits. */
        private const val PAIRING_KEY = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
    }
}
