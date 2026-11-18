package io.github.supermonster003.autojs6.devprotocol.command

import io.github.supermonster003.autojs6.devprotocol.Harness
import io.github.supermonster003.autojs6.devprotocol.await
import io.github.supermonster003.autojs6.devprotocol.message.MessageCodec
import io.github.supermonster003.autojs6.devprotocol.message.MessageType
import io.github.supermonster003.autojs6.devprotocol.sync.Md5
import io.github.supermonster003.autojs6.devprotocol.sync.ProjectIgnore
import io.github.supermonster003.autojs6.devprotocol.sync.ProjectSync
import io.github.supermonster003.autojs6.devprotocol.sync.SyncManifest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.util.zip.ZipInputStream

/** P1.7: v1 script commands and the project zip + `bytes_command` pair. */
class CommandsTest {

    private val harness = Harness()

    @TempDir
    lateinit var tempDir: Path

    @AfterEach
    fun tearDown() = harness.close()

    @Test
    fun scriptCommandsOnTheWire() {
        val local = listOf("D:", "work", "demo", "lib", "util.js").joinToString(BACKSLASH)
        val payload = ScriptPayload(local, "util.js", "log(1)", listOf("lib", "util.js").joinToString(BACKSLASH))
        assertEquals(listOf("run", "stop", "rerun", "stopAll", "save"), ScriptCommand.values().map { it.wire })

        for (command in listOf(ScriptCommand.RUN, ScriptCommand.RERUN, ScriptCommand.SAVE)) {
            val message = Commands.script(command, payload)
            assertEquals(MessageType.COMMAND, message.type)
            assertNull(message.id)
            val data = message.dataObject
            assertEquals(command.wire, data["command"].asString, "rerun is sent natively (T61)")
            assertEquals(local, data["id"].asString, "the id stays the local path (T10)")
            assertEquals("util.js", data["name"].asString)
            assertEquals("log(1)", data["script"].asString)
            assertEquals("lib/util.js", data["path"].asString, "relative POSIX path")
        }
        assertFalse(Commands.script(ScriptCommand.RUN, payload.copy(path = null)).dataObject.has("path"))

        val stop = Commands.stop(local).dataObject
        assertEquals(setOf("command", "id"), stop.keySet())
        assertEquals("stop", stop["command"].asString)
        assertEquals(setOf("command"), Commands.stopAll().dataObject.keySet())
        assertEquals("stopAll", Commands.stopAll().dataObject["command"].asString)

        val project = Commands.projectCommand(ProjectCommand.SAVE_PROJECT, "0123456789abcdef0123456789abcdef", local, "demo", false, listOf("lib" + BACKSLASH + "old.js", "a.js"))
        assertEquals(MessageType.BYTES_COMMAND, project.type)
        val decoded = MessageCodec.decode(MessageCodec.encode(project))
        assertEquals("0123456789abcdef0123456789abcdef", decoded.md5, "md5 sits next to type and data")
        val data = decoded.dataObject
        assertEquals("save_project", data["command"].asString)
        assertEquals(local, data["id"].asString)
        assertEquals("demo", data["name"].asString)
        assertFalse(data["override"].asBoolean)
        assertEquals(listOf("lib/old.js", "a.js"), data["deletedFiles"].asJsonArray.map { it.asString })
        assertEquals("run_project", ProjectCommand.RUN_PROJECT.wire)
    }

    @Test
    fun commandsReachTheDeviceInOrder() {
        val (fake, target) = harness.serverFake()
        val connection = harness.connect(target)
        val payload = ScriptPayload("/home/me/demo/main.js", "main.js", "log(1)", "main.js")
        assertTrue(connection.run(payload))
        assertTrue(connection.rerun(payload))
        assertTrue(connection.save(payload.copy(path = "lib" + BACKSLASH + "a.js")))
        assertTrue(connection.stop(payload.id))
        assertTrue(connection.stopAll())
        val peer = fake.peers[0]
        await("five commands") { peer.messages(MessageType.COMMAND).size == 5 }
        val commands = peer.messages(MessageType.COMMAND).map { it.dataObject }
        assertEquals(listOf("run", "rerun", "save", "stop", "stopAll"), commands.map { it["command"].asString })
        assertEquals("lib/a.js", commands[2]["path"].asString)
        assertEquals("/home/me/demo/main.js", commands[3]["id"].asString)

        connection.disconnect()
        connection.closeFuture.await()
        assertFalse(connection.stopAll(), "nothing is sent after close")
    }

    @Test
    fun projectArchiveIsSentAsBytesThenBytesCommand() {
        val dir = tempDir.resolve("demo")
        write(dir, "project.json", """{"name": "demo", "main": "main.js"}""")
        write(dir, "main.js", "log(1)")
        write(dir, "lib/util.js", "module.exports = 1")
        val filter = ProjectIgnore.of(dir)
        val (fake, target) = harness.serverFake()
        val connection = harness.connect(target)
        val peer = fake.peers[0]

        val first = ProjectSync.diff(dir, filter, SyncManifest.EMPTY)
        assertTrue(connection.sendProject(ProjectCommand.RUN_PROJECT, first, dir.toString(), "demo"))
        val run = peer.awaitMessage(MessageType.BYTES_COMMAND)
        assertEquals(1, peer.receivedBytes.size, "the zip arrives before its bytes_command")
        assertArrayEquals(first.zip, peer.receivedBytes[0])
        assertEquals(Md5.of(peer.receivedBytes[0]), run.md5)
        val runData = run.dataObject
        assertEquals("run_project", runData["command"].asString)
        assertEquals(dir.toString(), runData["id"].asString)
        assertEquals("demo", runData["name"].asString)
        assertTrue(runData["override"].asBoolean, "the first archive is the whole project")
        assertEquals(0, runData["deletedFiles"].asJsonArray.size())
        assertEquals(listOf("lib/util.js", "main.js", "project.json"), entries(peer.receivedBytes[0]))

        // Incremental save: one touched file, one deleted file.
        Files.delete(dir.resolve("lib").resolve("util.js"))
        val main = dir.resolve("main.js")
        Files.setLastModifiedTime(main, FileTime.fromMillis(Files.getLastModifiedTime(main).toMillis() + 5_000))
        val second = ProjectSync.diff(dir, filter, first.manifest)
        assertTrue(connection.sendProject(ProjectCommand.SAVE_PROJECT, second, dir.toString(), "demo"))
        val save = peer.awaitMessage(MessageType.BYTES_COMMAND) { it.dataObject["command"].asString == "save_project" }
        assertEquals(2, peer.receivedBytes.size)
        assertEquals(Md5.of(peer.receivedBytes[1]), save.md5)
        assertFalse(save.dataObject["override"].asBoolean)
        assertEquals(listOf("lib/util.js"), save.dataObject["deletedFiles"].asJsonArray.map { it.asString })
        assertEquals(listOf("main.js"), entries(peer.receivedBytes[1]))

        connection.disconnect()
        connection.closeFuture.await()
        assertFalse(connection.sendProject(ProjectCommand.RUN_PROJECT, second, dir.toString(), "demo"))
    }

    private fun write(dir: Path, relative: String, text: String) {
        val file = dir.resolve(relative)
        Files.createDirectories(file.parent)
        Files.writeString(file, text)
    }

    private fun entries(zip: ByteArray): List<String> = ZipInputStream(ByteArrayInputStream(zip)).use { input ->
        generateSequence { input.nextEntry }.map { it.name }.toList()
    }

    private companion object {
        val BACKSLASH: String = 92.toChar().toString()
    }
}
