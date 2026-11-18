package io.github.supermonster003.autojs6.devprotocol.frame

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.EOFException
import java.io.InputStream
import java.nio.ByteBuffer

/** P1.1: frame header, coalesced and split frames, oversized and invalid headers (VSCode extension protocol.test.ts). */
class FrameCodecTest {

    private fun json(text: String) = FrameEncoder.encode(FrameType.JSON, text.toByteArray(Charsets.UTF_8))

    private fun header(length: Int, type: Int): ByteArray = ByteBuffer.allocate(8).putInt(length).putInt(type).array()

    @Test
    fun headerIsBigEndianLengthThenType() {
        val payload = """{"type":"hello"}""".toByteArray()
        val frame = FrameEncoder.encode(FrameType.JSON, payload)
        assertEquals(FrameFormat.HEADER_SIZE + payload.size, frame.size)
        val buffer = ByteBuffer.wrap(frame)
        assertEquals(payload.size, buffer.getInt())
        assertEquals(1, buffer.getInt())
        assertArrayEquals(payload, frame.copyOfRange(8, frame.size))
        assertEquals(2, ByteBuffer.wrap(FrameEncoder.encode(FrameType.BYTES, byteArrayOf(1))).getInt(4))
    }

    @Test
    fun coalescedAndSplitFrames() {
        val a = json("""{"type":"a"}""")
        val b = FrameEncoder.encode(FrameType.BYTES, byteArrayOf(1, 2, 3))
        val c = json("""{"type":"c","data":{"text":"中文"}}""")
        val all = a + b + c
        val decoder = FrameDecoder()

        assertEquals(0, decoder.push(all.copyOfRange(0, 3)).size, "half a header")
        val second = decoder.push(all.copyOfRange(3, a.size + 5))
        assertEquals(1, second.size)
        assertEquals(FrameType.JSON, second[0].type)
        assertEquals("""{"type":"a"}""", second[0].payload.toString(Charsets.UTF_8))
        val rest = decoder.push(all.copyOfRange(a.size + 5, all.size))
        assertEquals(listOf(FrameType.BYTES, FrameType.JSON), rest.map { it.type })
        assertArrayEquals(byteArrayOf(1, 2, 3), rest[0].payload)
        assertEquals("""{"type":"c","data":{"text":"中文"}}""", rest[1].payload.toString(Charsets.UTF_8))
        assertEquals(0, decoder.pending)
    }

    @Test
    fun byteByByteDeliveryAndEmptyPayload() {
        val frames = json("""{"type":"x"}""") + FrameEncoder.encode(FrameType.BYTES, ByteArray(0)) + json("""{"type":"y"}""")
        val decoder = FrameDecoder()
        val out = frames.flatMap { decoder.push(byteArrayOf(it)) }
        assertEquals(3, out.size)
        assertEquals(0, out[1].size)
        assertEquals("""{"type":"y"}""", out[2].payload.toString(Charsets.UTF_8))
    }

    @Test
    fun oversizedNegativeAndUnknownHeadersAreDesync() {
        val small = FrameDecoder(maxFrameSize = 1024)
        assertThrows(FrameDesyncException::class.java) { small.push(header(2048, 1)) }
        assertEquals(0, small.pending, "the buffer is dropped after desync")
        assertThrows(FrameDesyncException::class.java) { FrameDecoder().push(header(-1, 1)) }
        assertThrows(FrameDesyncException::class.java) { FrameDecoder().push(header(1, 9)) }
        assertThrows(FrameDesyncException::class.java) { FrameDecoder().push(header(1, 0)) }
        // The default limit is 64 MB; one byte more is desync before any payload arrives.
        assertThrows(FrameDesyncException::class.java) { FrameDecoder().push(header(FrameFormat.MAX_FRAME_SIZE + 1, 2)) }
        assertEquals(0, FrameDecoder().push(header(FrameFormat.MAX_FRAME_SIZE, 2)).size, "exactly 64 MB is allowed")
    }

    @Test
    fun encoderRefusesOversizedPayloads() {
        assertThrows(FrameTooLargeException::class.java) { FrameEncoder.header(FrameType.BYTES, FrameFormat.MAX_FRAME_SIZE + 1) }
        assertThrows(FrameTooLargeException::class.java) { FrameEncoder.checkSize(-1) }
        FrameEncoder.checkSize(FrameFormat.MAX_FRAME_SIZE.toLong())
    }

    @Test
    fun streamReaderHandlesSplitReadsAndEndOfStream() {
        val data = json("""{"type":"a"}""") + FrameEncoder.encode(FrameType.BYTES, ByteArray(300) { it.toByte() })
        val reader = FrameReader(TrickleInputStream(data, 7))
        assertEquals("""{"type":"a"}""", reader.read()!!.payload.toString(Charsets.UTF_8))
        val bytes = reader.read()!!
        assertEquals(FrameType.BYTES, bytes.type)
        assertEquals(300, bytes.size)
        assertNull(reader.read(), "clean end of stream between frames")

        val truncated = FrameReader(ByteArrayInputStream(json("""{"type":"a"}""").copyOfRange(0, 12)))
        assertThrows(EOFException::class.java) { truncated.read() }
        assertThrows(FrameDesyncException::class.java) { FrameReader(ByteArrayInputStream(header(5, 3) + ByteArray(5))).read() }
        assertThrows(FrameDesyncException::class.java) { FrameReader(ByteArrayInputStream(header(Int.MAX_VALUE, 1))).read() }
    }

    /** Delivers at most [step] bytes per read, like a slow socket. */
    private class TrickleInputStream(private val data: ByteArray, private val step: Int) : InputStream() {
        private var position = 0
        override fun read(): Int = if (position < data.size) data[position++].toInt() and 0xff else -1
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (position >= data.size) return -1
            val n = minOf(len, step, data.size - position)
            System.arraycopy(data, position, b, off, n)
            position += n
            return n
        }
    }
}
