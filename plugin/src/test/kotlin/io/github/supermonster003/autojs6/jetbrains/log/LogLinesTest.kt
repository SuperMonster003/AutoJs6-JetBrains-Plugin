package io.github.supermonster003.autojs6.jetbrains.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** P3.5: levels of AutoJs6 console lines, `file:line` positions in log lines and the path matching of hyperlinks. */
class LogLinesTest {

    @Test
    fun levelsComeFromThePrefixAndContinuationsKeepThePreviousOne() {
        assertEquals(DeviceLogLevel.ERROR, LogLines.parse("12:34:56.789/E: boom", null).level)
        assertEquals(DeviceLogLevel.DEBUG, LogLines.parse("12:34:56.789/D: x", DeviceLogLevel.ERROR).level)
        assertEquals(DeviceLogLevel.VERBOSE, LogLines.parse("01:02:03.004/V: v", null).level)
        assertEquals(DeviceLogLevel.ASSERT, LogLines.parse("01:02:03.004/A: a", null).level)
        // No prefix: the level of the frame before, or info.
        assertEquals(DeviceLogLevel.WARN, LogLines.parse("    at main.js:3", DeviceLogLevel.WARN).level)
        assertEquals(DeviceLogLevel.INFO, LogLines.parse("plain text", null).level)
        // A letter that is not a level, or text that only looks like a time, is not a prefix.
        assertNull(LogLines.levelOf("12:34:56.789/X: no"))
        assertNull(LogLines.levelOf("at 12:30/E: no"))
    }

    @Test
    fun multiLineFramesStayOneEntryWithoutTrailingBreaks() {
        val entry = LogLines.parse("12:00:00.000/E: Error: boom\n    at \$remote/main.js:3\n    at main.js:1\r\n", null)
        assertEquals(DeviceLogLevel.ERROR, entry.level)
        assertEquals("12:00:00.000/E: Error: boom\n    at \$remote/main.js:3\n    at main.js:1", entry.text)
        assertFalse(entry.system)
    }

    @Test
    fun levelFilterThresholds() {
        assertTrue(DeviceLogLevel.WARN.passes(DeviceLogLevel.INFO))
        assertTrue(DeviceLogLevel.INFO.passes(DeviceLogLevel.INFO))
        assertFalse(DeviceLogLevel.DEBUG.passes(DeviceLogLevel.INFO))
        assertTrue(DeviceLogLevel.ASSERT.passes(DeviceLogLevel.ERROR))
        assertTrue(DeviceLogLevel.entries.all { it.passes(DeviceLogLevel.VERBOSE) })
        assertEquals(listOf("verbose", "debug", "info", "warn", "error"), DeviceLogLevel.FILTERS.map { it.setting })
        assertEquals(DeviceLogLevel.WARN, DeviceLogLevel.ofSetting("warn"))
        assertEquals(DeviceLogLevel.VERBOSE, DeviceLogLevel.ofSetting("bogus"))
        assertEquals(DeviceLogLevel.VERBOSE, DeviceLogLevel.ofSetting(null))
    }

    @Test
    fun findsRhinoMessagesStackLinesAndPaths() {
        val rhino = "12:00:00.000/E: ReferenceError: \"x\" is not defined. (main.js#3)"
        val found = LogLocations.find(rhino).single()
        assertEquals("main.js", found.path)
        assertEquals(3, found.line)
        assertNull(found.column)
        assertEquals("main.js#3", rhino.substring(found.start, found.end))

        val stack = LogLocations.find("    at \$remote/lib/util.js:12:5").single()
        assertEquals("\$remote/lib/util.js", stack.path)
        assertEquals(12, stack.line)
        assertEquals(5, stack.column)

        val device = LogLocations.find("at /storage/emulated/0/Scripts/demo/main.ts:7 (x)").single()
        assertEquals("/storage/emulated/0/Scripts/demo/main.ts", device.path)
        assertEquals(7, device.line)

        val windows = LogLocations.find("""error D:\work\demo\app.js:10:2""").single()
        assertEquals("""D:\work\demo\app.js""", windows.path)
        assertEquals(2, windows.column)

        val two = LogLocations.find("a.js:1 then b.lua:2")
        assertEquals(listOf("a.js" to 1, "b.lua" to 2), two.map { it.path to it.line })
    }

    @Test
    fun timesPortsVersionsAndLineZeroAreNotPositions() {
        assertTrue(LogLocations.find("12:34:56.789/I: started at 10:20, port 127.0.0.1:6347").isEmpty())
        assertTrue(LogLocations.find("main.js#0").isEmpty())
        assertTrue(LogLocations.find("main.js:2.5").isEmpty())
        assertTrue(LogLocations.find("mainjs:3").isEmpty())
        assertTrue(LogLocations.find("main.json:3").isEmpty())
    }

    @Test
    fun segmentsAndSuffixMatching() {
        assertEquals(listOf("main.js"), LogLocations.segments("\$remote/main.js"))
        assertEquals(listOf("lib", "a.js"), LogLocations.segments(""".\lib\a.js"""))
        assertEquals(listOf("D:", "a", "b.js"), LogLocations.segments("file:///D:/a/b.js"))
        val local = listOf("D:", "proj", "lib", "a.js")
        assertEquals(2, LogLocations.matchLength(local, listOf("x", "lib", "a.js"), ignoreCase = false))
        assertEquals(0, LogLocations.matchLength(local, listOf("lib", "b.js"), ignoreCase = false))
        assertEquals(0, LogLocations.matchLength(local, listOf("LIB", "A.js"), ignoreCase = false))
        assertEquals(2, LogLocations.matchLength(local, listOf("LIB", "A.js"), ignoreCase = true))
    }
}
