package io.github.supermonster003.autojs6.jetbrains.debug.lsp4ij

import com.redhat.devtools.lsp4ij.dap.DebugAdapterManager
import io.github.supermonster003.autojs6.devprotocol.debug.DebugConfigs
import io.github.supermonster003.autojs6.jetbrains.debug.DebugSettings
import io.github.supermonster003.autojs6.jetbrains.debug.DebugTestCase
import io.github.supermonster003.autojs6.jetbrains.debug.Lsp4ijSupport

/**
 * 3-Probe P9.2 item 3 in an IDE without the JavaScript debugger (task `testWithoutJavaScript`, the JavaScript plugin
 * disabled, LSP4IJ present): breakpoints are LSP4IJ's DAP line breakpoints (T222), and a session stops at one.
 */
class DebugWithoutJavaScriptTest : DebugTestCase() {

    fun testDapBreakpointsStopASession() = withDevices { devices, port ->
        assertFalse(Lsp4ijSupport.hasJavaScriptDebugger())
        val factory = DebugAdapterManager.getInstance().getDebugAdapterServerById(DebugConfigs.DEBUG_TYPE)!!.factory
        assertTrue(factory.supportsBreakpointType(lineType(DAP_BREAKPOINT)))

        val probe = probe()
        connect(debugFake("dbg-dap", "Fake Phone", probe), port, devices)
        useChannel()
        val file = script("dap.js", SCRIPT)
        addBreakpoint(DAP_BREAKPOINT, file, 2)

        val tracked = startDebug(DebugSettings(name = "dap.js", path = file.path))
        awaitSuspended(tracked)
        val frame = tracked.session.currentStackFrame!!
        assertEquals(file, frame.sourcePosition?.file)
        assertEquals(2, frame.sourcePosition?.line)
        assertEquals(mapOf("a" to "20", "b" to "42"), variables(frame))
        assertEquals("62", evaluate(frame, "a + b"))

        stopAndAwait(tracked)
        assertEquals(emptyList<String>(), dialogs)
    }

    companion object {
        const val DAP_BREAKPOINT = "dap-breakpoint"
    }
}
