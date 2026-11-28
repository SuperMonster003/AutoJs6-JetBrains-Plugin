package io.github.supermonster003.autojs6.devprotocol.debug

import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * A loopback TCP port that forwards each connection to [targetHost]:[targetPort] unchanged (3-Probe P9.3): the Node.js
 * attach of a LAN session reaches the Node Inspector relay of 3-Probe Debugger on the phone through it, the same as the
 * local pipe of the VSCode extension (T157), so that the JavaScript debugger of the IDE attaches to `127.0.0.1` and the
 * relay builds `webSocketDebuggerUrl` from that address. Connections bypass the system proxy (the phone is on the LAN).
 */
class TcpPipe private constructor(
    private val server: ServerSocket,
    private val targetHost: String,
    private val targetPort: Int,
    private val connectTimeoutMillis: Int,
    private val log: (String) -> Unit,
) : Closeable {

    private val closed = AtomicBoolean()
    private val sockets = CopyOnWriteArrayList<Socket>()

    /** The loopback port to connect to. */
    val port: Int get() = server.localPort

    val isClosed: Boolean get() = closed.get()

    private fun acceptLoop() {
        while (!closed.get()) {
            val client = try {
                server.accept()
            } catch (e: IOException) {
                if (!closed.get()) log("pipe to $targetHost:$targetPort stopped accepting: ${e.message}")
                return
            }
            sockets += client
            if (closed.get()) {
                release(client)
                return
            }
            thread(name = "AutoJs6 pipe connect", isDaemon = true) { connect(client) }
        }
    }

    private fun connect(client: Socket) {
        val target = Socket(Proxy.NO_PROXY)
        sockets += target
        try {
            target.connect(InetSocketAddress(targetHost, targetPort), connectTimeoutMillis)
            target.tcpNoDelay = true
            client.tcpNoDelay = true
        } catch (e: IOException) {
            log("pipe cannot reach $targetHost:$targetPort: ${e.message}")
            release(client)
            release(target)
            return
        }
        if (closed.get()) {
            release(client)
            release(target)
            return
        }
        val ended = AtomicInteger()
        pump(client, target, ended)
        pump(target, client, ended)
    }

    private fun pump(from: Socket, to: Socket, ended: AtomicInteger) = thread(name = "AutoJs6 pipe", isDaemon = true) {
        try {
            val input = from.getInputStream()
            val output = to.getOutputStream()
            val buffer = ByteArray(BUFFER_BYTES)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                output.write(buffer, 0, count)
                output.flush()
            }
            try {
                to.shutdownOutput()
            } catch (e: IOException) {
                // the other side is gone already
            }
            if (ended.incrementAndGet() == 2) {
                release(from)
                release(to)
            }
        } catch (e: IOException) {
            release(from)
            release(to)
        }
    }

    private fun release(socket: Socket) {
        sockets -= socket
        try {
            socket.close()
        } catch (e: IOException) {
            // nothing to do
        }
    }

    /** Stops accepting and closes every forwarded connection. */
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try {
            server.close()
        } catch (e: IOException) {
            // nothing to do
        }
        for (socket in sockets) release(socket)
    }

    companion object {
        const val CONNECT_TIMEOUT_MILLIS: Int = 5_000
        private const val BUFFER_BYTES = 16 * 1024

        /**
         * Opens a pipe on loopback: at [preferredLocalPort] when it is free (T315: the Node.js default port 9229), else on
         * a free port.
         */
        @JvmStatic
        fun open(
            targetHost: String,
            targetPort: Int,
            log: (String) -> Unit = {},
            connectTimeoutMillis: Int = CONNECT_TIMEOUT_MILLIS,
            preferredLocalPort: Int = 0,
        ): TcpPipe {
            val loopback = InetAddress.getLoopbackAddress()
            val server = preferredLocalPort.takeIf { it in 1..65535 }?.let { port ->
                try {
                    ServerSocket(port, BACKLOG, loopback)
                } catch (e: IOException) {
                    null
                }
            } ?: ServerSocket(0, BACKLOG, loopback)
            val pipe = TcpPipe(server, targetHost, targetPort, connectTimeoutMillis, log)
            thread(name = "AutoJs6 pipe accept", isDaemon = true) { pipe.acceptLoop() }
            return pipe
        }

        private const val BACKLOG = 50
    }
}
