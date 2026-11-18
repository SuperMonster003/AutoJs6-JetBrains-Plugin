package io.github.supermonster003.autojs6.devprotocol.frame

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Frame layer of the development connection (protocol.md section 2): an 8-byte big-endian header
 * (int32 payload length, int32 frame type) followed by the payload.
 */
object FrameFormat {

    const val HEADER_SIZE: Int = 8

    /** Largest payload of one frame; anything larger (or a negative length) means the stream is out of sync. */
    const val MAX_FRAME_SIZE: Int = 64 * 1024 * 1024
}

/** Frame types. Any other value in a header means the stream is out of sync. */
enum class FrameType(val code: Int) {
    /** UTF-8 JSON text of one message. */
    JSON(1),

    /** Raw bytes; only used for project zip archives (`bytes_command`). */
    BYTES(2);

    companion object {
        fun of(code: Int): FrameType? = entries.firstOrNull { it.code == code }
    }
}

/** One complete frame. The payload array is owned by the frame; callers must not modify it. */
class Frame(val type: FrameType, val payload: ByteArray) {

    val size: Int get() = payload.size

    override fun toString(): String = "Frame(type=$type, size=$size)"
}

/**
 * The header was invalid (unknown type, negative or oversized length). Both sides treat this as protocol desync and
 * close the connection, because the frame boundaries can no longer be trusted.
 */
class FrameDesyncException(message: String) : IOException(message)

/** A frame to be sent is larger than [FrameFormat.MAX_FRAME_SIZE]; the peer would treat it as desync. */
class FrameTooLargeException(val size: Long) :
    IllegalArgumentException("Frame payload of $size bytes exceeds the limit of ${FrameFormat.MAX_FRAME_SIZE} bytes")

object FrameEncoder {

    /** Header of a frame with [payloadSize] bytes of payload. */
    fun header(type: FrameType, payloadSize: Int): ByteArray {
        checkSize(payloadSize.toLong())
        return ByteBuffer.allocate(FrameFormat.HEADER_SIZE).order(ByteOrder.BIG_ENDIAN)
            .putInt(payloadSize)
            .putInt(type.code)
            .array()
    }

    /** Header and payload in one array (convenient for small frames and tests). */
    fun encode(type: FrameType, payload: ByteArray): ByteArray {
        val header = header(type, payload.size)
        return header + payload
    }

    /** Writes header and payload without copying the payload. Does not flush. */
    fun write(output: OutputStream, type: FrameType, payload: ByteArray) {
        output.write(header(type, payload.size))
        output.write(payload)
    }

    fun checkSize(size: Long) {
        if (size < 0 || size > FrameFormat.MAX_FRAME_SIZE) throw FrameTooLargeException(size)
    }
}

/**
 * Incremental decoder for a byte stream that may split frames across reads or coalesce several frames into one read.
 * Not thread-safe. After a [FrameDesyncException] the buffered bytes are dropped and the decoder must not be used for
 * the same stream again.
 */
class FrameDecoder(private val maxFrameSize: Int = FrameFormat.MAX_FRAME_SIZE) {

    private var buffer = ByteArray(0)
    private var length = 0

    /** Bytes received but not yet returned as part of a complete frame. */
    val pending: Int get() = length

    fun reset() {
        buffer = ByteArray(0)
        length = 0
    }

    /** Feeds [chunk] and returns every frame completed by it, in order. */
    fun push(chunk: ByteArray, offset: Int = 0, count: Int = chunk.size - offset): List<Frame> {
        append(chunk, offset, count)
        val frames = ArrayList<Frame>()
        var start = 0
        while (length - start >= FrameFormat.HEADER_SIZE) {
            val header = ByteBuffer.wrap(buffer, start, FrameFormat.HEADER_SIZE).order(ByteOrder.BIG_ENDIAN)
            val size = header.getInt()
            val code = header.getInt()
            val type = FrameType.of(code)
            if (type == null || size < 0 || size > maxFrameSize) {
                reset()
                throw FrameDesyncException("Invalid frame header {length: $size, type: $code}")
            }
            val total = FrameFormat.HEADER_SIZE + size
            if (length - start < total) break
            frames.add(Frame(type, buffer.copyOfRange(start + FrameFormat.HEADER_SIZE, start + total)))
            start += total
        }
        if (start > 0) {
            System.arraycopy(buffer, start, buffer, 0, length - start)
            length -= start
        }
        return frames
    }

    private fun append(chunk: ByteArray, offset: Int, count: Int) {
        require(offset >= 0 && count >= 0 && offset + count <= chunk.size) { "Invalid range $offset + $count of ${chunk.size}" }
        if (length + count > buffer.size) {
            buffer = buffer.copyOf(maxOf(buffer.size * 2, length + count, 256))
        }
        System.arraycopy(chunk, offset, buffer, length, count)
        length += count
    }
}

/**
 * Blocking frame reader for a socket input stream (used by the connection's reader thread). Validates each header
 * before allocating the payload, so a corrupt length never allocates up to 2 GB.
 */
class FrameReader(private val input: InputStream, private val maxFrameSize: Int = FrameFormat.MAX_FRAME_SIZE) {

    private val header = ByteArray(FrameFormat.HEADER_SIZE)

    /**
     * Reads the next frame. Returns `null` at a clean end of stream (between frames); throws [EOFException] when the
     * stream ends inside a frame and [FrameDesyncException] for an invalid header.
     */
    fun read(): Frame? {
        val first = input.read()
        if (first < 0) return null
        header[0] = first.toByte()
        readFully(header, 1, FrameFormat.HEADER_SIZE - 1)
        val buffer = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN)
        val size = buffer.getInt()
        val code = buffer.getInt()
        val type = FrameType.of(code)
        if (type == null || size < 0 || size > maxFrameSize) {
            throw FrameDesyncException("Invalid frame header {length: $size, type: $code}")
        }
        val payload = ByteArray(size)
        readFully(payload, 0, size)
        return Frame(type, payload)
    }

    private fun readFully(target: ByteArray, offset: Int, count: Int) {
        var done = 0
        while (done < count) {
            val n = input.read(target, offset + done, count - done)
            if (n < 0) throw EOFException("Stream ended inside a frame (${done} of $count bytes)")
            done += n
        }
    }
}
