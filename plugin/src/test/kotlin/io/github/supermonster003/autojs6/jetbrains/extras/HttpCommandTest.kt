package io.github.supermonster003.autojs6.jetbrains.extras

import io.github.supermonster003.autojs6.jetbrains.extras.http.HttpCommand
import io.github.supermonster003.autojs6.jetbrains.extras.http.HttpRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.file.Paths

/** P6.1 without an IDE: the 16 commands of the HTTP bridge and how a query is parsed (T17). */
class HttpCommandTest {

    @Test
    fun theSixteenCommandsOfTheExtensionInItsOrder() {
        // DEVICE_TRIGGERABLE_COMMANDS of the VSCode extension.
        val expected = listOf(
            "viewDocument", "connect", "disconnectAll", "run", "runOnDevice", "stop", "stopAll", "rerun", "save",
            "saveToDevice", "newUntitledFile", "newProject", "runProject", "saveProject", "showQrCode", "rerunProject",
        )
        assertEquals(expected, HttpCommand.entries.map { it.cmd })
        assertEquals(16, HttpCommand.entries.map { it.actionId }.toSet().size)
    }

    @Test
    fun projectCommandsUseTheAgreedProjectActionIds() {
        val projectCommands = HttpCommand.entries.filter { it.actionId in ExtrasActionIds.PROJECT_ACTIONS }.associate { it.cmd to it.actionId }
        assertEquals(
            mapOf(
                "newProject" to "AutoJs6.NewProject",
                "runProject" to "AutoJs6.RunProject",
                "saveProject" to "AutoJs6.SaveProject",
                "rerunProject" to "AutoJs6.RerunProject",
            ),
            projectCommands,
        )
        assertEquals(HttpCommand.Target.DIRECTORY, HttpCommand.NEW_PROJECT.target)
        for (command in listOf(HttpCommand.RUN_PROJECT, HttpCommand.SAVE_PROJECT, HttpCommand.RERUN_PROJECT)) {
            assertEquals(HttpCommand.Target.PROJECT, command.target)
        }
    }

    @Test
    fun commandsAreCaseSensitive() {
        assertEquals(HttpCommand.RUN, HttpCommand.of("run"))
        assertEquals(HttpCommand.SHOW_QR_CODE, HttpCommand.of("showQrCode"))
        assertNull(HttpCommand.of("Run"))
        assertNull(HttpCommand.of("showqrcode"))
        assertNull(HttpCommand.of(""))
    }

    @Test
    fun queryIsDecodedLikeUrlSearchParams() {
        assertEquals(HttpRequest("run", "D:/scripts/a b.js"), HttpRequest.parse("cmd=run&path=D%3A%2Fscripts%2Fa+b.js"))
        assertEquals(HttpRequest("run", "/sdcard/a&b.js"), HttpRequest.parse("path=%2Fsdcard%2Fa%26b.js&cmd=run"))
        assertEquals(HttpRequest("stopAll", null), HttpRequest.parse("cmd=stopAll"))
        assertEquals(HttpRequest("stopAll", null), HttpRequest.parse("cmd=stopAll&path="))
        assertEquals("first value wins", HttpRequest("run", null), HttpRequest.parse("cmd=run&cmd=stop"))
        assertEquals(HttpRequest("", null), HttpRequest.parse(null))
        assertEquals(HttpRequest("", null), HttpRequest.parse("path"))
        assertEquals("invalid escapes stay as they are", HttpRequest("run", "100%"), HttpRequest.parse("cmd=run&path=100%"))
    }

    @Test
    fun responseTextIsTheExtensions() {
        assertEquals("command: stopAll", HttpRequest("stopAll", null).responseText())
        assertEquals("command: run --> /a.js", HttpRequest("run", "/a.js").responseText())
    }

    @Test
    fun pathsAreFileUrisOrPlainPaths() {
        val dir = Paths.get(System.getProperty("java.io.tmpdir")).toAbsolutePath()
        val file = dir.resolve("jb-p6-a.js")
        assertEquals(file, HttpRequest.refinePath(file.toUri().toString()))
        assertEquals(file, HttpRequest.refinePath(file.toString()))
        assertEquals(file, HttpRequest.refinePath("  $file  "))
        assertNull("only file URIs name local files", HttpRequest.refinePath("https://supermonster003.github.io/AutoJs6-Documentation/a.js"))
        assertNull(HttpRequest.refinePath("   "))
        assertNull(HttpRequest("run", null).localPath())
    }
}
