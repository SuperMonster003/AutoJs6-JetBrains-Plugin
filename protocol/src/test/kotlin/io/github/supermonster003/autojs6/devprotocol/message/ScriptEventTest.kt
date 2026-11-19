package io.github.supermonster003.autojs6.devprotocol.message

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.supermonster003.autojs6.devprotocol.Harness
import io.github.supermonster003.autojs6.devprotocol.await
import io.github.supermonster003.autojs6.devprotocol.command.ScriptPayload
import io.github.supermonster003.autojs6.devprotocol.command.rerun
import io.github.supermonster003.autojs6.devprotocol.command.run
import io.github.supermonster003.autojs6.devprotocol.command.stop
import io.github.supermonster003.autojs6.devprotocol.command.stopAll
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceManagerListener
import io.github.supermonster003.autojs6.devprotocol.testing.FakeAutoJs6
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList

/** P3.3: `script` frames (protocol.md section 12), parsing and dispatch to connection and manager listeners. */
class ScriptEventTest {

    private val harness = Harness()

    @AfterEach
    fun tearDown() = harness.close()

    private fun parse(json: String): ScriptEvent? = ScriptEvent.parse(JsonParser.parseString(json).asJsonObject)

    @Test
    fun parsesTheExamplesOfProtocolMd() {
        val started = parse("""{"event":"started","id":"D:\\demo\\main.js","command":"run","executionId":12,"name":"${'$'}remote/main.js","ts":1763000000000}""")!!
        assertEquals(ScriptEvent(ScriptEventKind.STARTED, "D:\\demo\\main.js", "run", 12, "\$remote/main.js", 1763000000000), started)
        assertTrue(started.isStarted)
        assertNull(started.reason, "started events have no reason")

        val ended = parse(
            """{"event":"ended","id":"D:\\demo\\main.js","command":"run","executionId":12,"name":"${'$'}remote/main.js",""" +
                """"ts":1763000001234,"reason":"error","error":"ReferenceError: \"foo\" is not defined. (main.js#3)","durationMs":1234}"""
        )!!
        assertTrue(ended.isEnded)
        assertEquals(12L, ended.executionId)
        assertEquals(ScriptEndReason.ERROR, ended.reason)
        assertEquals("ReferenceError: \"foo\" is not defined. (main.js#3)", ended.error)
        assertEquals(1234L, ended.durationMs)

        val nothingStarted = parse("""{"event":"ended","id":"D:\\demo\\gone.js","command":"script.run","executionId":null,"ts":5,"reason":"error","error":"Failed to start script","durationMs":0}""")!!
        assertNull(nothingStarted.executionId, "a command that started nothing has no execution")
        assertEquals(ScriptEvent.COMMAND_SCRIPT_RUN, nothingStarted.command)
    }

    @Test
    fun isLenientButNeedsAnEventAndAnId() {
        assertNull(parse("""{"event":"paused","id":"a","command":"run","executionId":1}"""), "unknown event")
        assertNull(parse("""{"event":"started","command":"run","executionId":1}"""), "missing id")
        val odd = parse("""{"event":"ended","id":"a","executionId":"7","reason":"crashed","name":"","error":"  "}""")!!
        assertEquals("", odd.command)
        assertEquals(7L, odd.executionId, "numeric strings are accepted like other fields")
        assertNull(odd.reason, "unknown reason")
        assertNull(odd.name)
        assertNull(odd.error)
        assertEquals(ScriptEndReason.STOPPED, parse("""{"event":"ended","id":"a","reason":"STOPPED"}""")!!.reason)
    }

    @Test
    fun roundTripsThroughJson() {
        val event = ScriptEvent(ScriptEventKind.ENDED, "/p/a.js", "rerun", 3, "\$remote/a.js", 10, ScriptEndReason.STOPPED, null, 7)
        val message = MessageCodec.decode(MessageCodec.encode(event.toMessage()))
        assertEquals(MessageType.SCRIPT, message.type)
        assertEquals(event, ScriptEvent.parse(message.dataObject))
        assertTrue(event.toJson().has("executionId"))
        val none = ScriptEvent(ScriptEventKind.ENDED, "x", "run", null, reason = ScriptEndReason.ERROR, durationMs = 0).toJson()
        assertTrue(none["executionId"].isJsonNull, "executionId null is written, not left out")
        assertFalse(none.has("name"))
    }

    private class Events {
        val connection = CopyOnWriteArrayList<ScriptEvent>()
        val manager = CopyOnWriteArrayList<ScriptEvent>()
    }

    private fun lifecycleDevice(configure: FakeAutoJs6.() -> Unit = {}): Pair<DeviceConnection, Events> {
        val (_, target) = harness.serverFake {
            behavior.appVersion = "6.8.1"
            behavior.appVersionCode = 6641
            behavior.features = behavior.features.orEmpty() + Features.SCRIPT_LIFECYCLE
            configure()
        }
        val events = Events()
        harness.manager.addListener(object : DeviceManagerListener {
            override fun onScriptEvent(connection: DeviceConnection, event: ScriptEvent) {
                events.manager.add(event)
            }
        })
        val connection = harness.connect(target)
        connection.addListener(object : io.github.supermonster003.autojs6.devprotocol.connection.ConnectionListener {
            override fun onScriptEvent(connection: DeviceConnection, event: ScriptEvent) {
                events.connection.add(event)
            }
        })
        return connection to events
    }

    @Test
    fun runAndStopReportStartedThenEndedToBothListeners() {
        val (connection, events) = lifecycleDevice()
        assertTrue(connection.supportsScriptLifecycle)
        assertTrue(Features.SCRIPT_LIFECYCLE in connection.sharedFeatures)
        val payload = ScriptPayload("D:\\demo\\loop.js", "loop.js", "while (true) sleep(100)")

        connection.run(payload)
        await("started") { events.connection.size == 1 && events.manager.size == 1 }
        val started = events.connection[0]
        assertTrue(started.isStarted)
        assertEquals(payload.id, started.id)
        assertEquals("run", started.command)
        assertEquals("\$remote/loop.js", started.name)
        val executionId = started.executionId
        assertNotNull(executionId)

        connection.stop(payload.id)
        await("ended") { events.connection.size == 2 && events.manager.size == 2 }
        val ended = events.connection[1]
        assertTrue(ended.isEnded)
        assertEquals(executionId, ended.executionId)
        assertEquals(ScriptEndReason.STOPPED, ended.reason)
        assertEquals(events.connection, events.manager, "the manager forwards the same events")
    }

    @Test
    fun rerunEndsTheOldExecutionBeforeTheNewOneStarts() {
        val (connection, events) = lifecycleDevice()
        val payload = ScriptPayload("/home/me/a.js", "a.js", "")
        connection.run(payload)
        await("first started") { events.connection.size == 1 }
        connection.rerun(payload)
        await("old ended, new started") { events.connection.size == 3 }
        val (first, oldEnded, second) = events.connection
        assertEquals(first.executionId, oldEnded.executionId)
        assertEquals(ScriptEndReason.STOPPED, oldEnded.reason)
        assertTrue(second.isStarted)
        assertEquals("rerun", second.command)
        assertTrue(second.executionId!! > first.executionId!!)
        connection.stopAll()
        await("stopAll ends it") { events.connection.size == 4 }
        assertEquals(second.executionId, events.connection[3].executionId)
    }

    @Test
    fun shortScriptsErrorsAndFailedStartsAreReported() {
        val (connection, events) = lifecycleDevice {
            behavior.scriptRunMillis = 0
            behavior.scriptError = "Error: boom (a.js#1)"
        }
        connection.run(ScriptPayload("/p/a.js", "a.js", "throw new Error('boom')"))
        await("pair") { events.connection.size == 2 }
        assertEquals(ScriptEndReason.ERROR, events.connection[1].reason)
        assertEquals("Error: boom (a.js#1)", events.connection[1].error)

        connection.run(ScriptPayload("/p/b.js", "b.js", ""))
        await("second pair") { events.connection.size == 4 }
        assertEquals(listOf(true, false, true, false), events.connection.map { it.isStarted })
    }

    @Test
    fun aCommandThatStartsNothingGetsASingleEndedEvent() {
        val (connection, events) = lifecycleDevice { behavior.scriptStartFails = true }
        connection.run(ScriptPayload("/p/missing.js", "missing.js", ""))
        await("ended") { events.connection.size == 1 }
        val ended = events.connection[0]
        assertTrue(ended.isEnded)
        assertNull(ended.executionId)
        assertEquals(ScriptEndReason.ERROR, ended.reason)
        assertEquals("Failed to start script", ended.error)
    }

    @Test
    fun noEventsWithoutTheFeatureAndMalformedFramesAreIgnored() {
        val (fake, target) = harness.serverFake { behavior.scriptRunMillis = 0 }
        val events = CopyOnWriteArrayList<ScriptEvent>()
        val connection = harness.connect(target)
        connection.addListener(object : io.github.supermonster003.autojs6.devprotocol.connection.ConnectionListener {
            override fun onScriptEvent(connection: DeviceConnection, event: ScriptEvent) {
                events.add(event)
            }
        })
        assertFalse(connection.supportsScriptLifecycle)
        connection.run(ScriptPayload("/p/a.js", "a.js", ""))
        val peer = fake.peers[0]
        peer.send(Message(MessageType.SCRIPT, data = JsonObject().apply { addProperty("event", "started") }))
        peer.sendLog("after")
        await("log after the frames") { harness.events.logs.contains("after") }
        assertTrue(events.isEmpty(), "6.8.0 sends no events; a frame without id is dropped")
        assertEquals(1, peer.messages(MessageType.COMMAND).size)
    }
}
