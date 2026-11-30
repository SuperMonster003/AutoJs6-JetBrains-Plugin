package io.github.supermonster003.autojs6.jetbrains.project

import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionTarget
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.message.ByeReason
import io.github.supermonster003.autojs6.devprotocol.request.DeviceRequests
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6AdbService
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import io.github.supermonster003.autojs6.jetbrains.run.RunTestCase
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.Random
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList

/**
 * P1.4 on a real device (E3), 3-Probe Q239: a project archive that needs longer than the heartbeat allows on a slow
 * Wi-Fi. Runs only when `AUTOJS6_E3_SERIAL` names the device; `AUTOJS6_E3_REPORT` (optional) receives one PASS / FAIL
 * line per check.
 *
 *     AUTOJS6_E3_SERIAL=<serial> AUTOJS6_E3_REPORT=<file> ./gradlew :plugin:test --tests "*SlowLinkRealDeviceE3Test*" --rerun --no-configuration-cache
 *
 * No taps on the phone and no Wi-Fi: server mode is switched on by the helper script (as in [ProjectRealDeviceE3Test]),
 * and the plugin connects to a local port ([SlowLink]) that passes everything on through `adb forward`, the direction to
 * the device at 1 MiB/s (`AUTOJS6_E3_KIB_PER_SECOND` sets another rate). The project is a folder `jb-q239-e3-<random>` with a 36 MiB file that does not compress, deleted
 * on the device at the end and checked to be gone; server mode, discovery and forwards are left as found. Device ids are
 * not printed. About 3 minutes.
 *
 * The transfer takes about 36 s. The IDE sends its ping after 15 - 20 s of silence and allows 10 s for the answer, but
 * the ping is behind the archive. The project is saved right after connecting: AutoJs6 looks at its heartbeat every 20 s
 * and sends its own ping only after 20 s without a whole message, so the first one would come after 40 s - nothing
 * arrives from the device during the transfer. AutoJs6 itself drops a connection after 60 s without a whole message.
 *
 * That is AutoJs6 without 3-Probe Q240 (6.8.0). With it (6.8.1) received bytes count, so that the rate may be lower (a
 * transfer of 90 s at 400 KiB/s), and AutoJs6 pings every 5 s while the archive arrives, so that the IDE is not silent
 * long enough to send a ping itself.
 */
class SlowLinkRealDeviceE3Test : RunTestCase() {

    private val serial: String? = System.getenv("AUTOJS6_E3_SERIAL")?.trim()?.takeIf { it.isNotEmpty() }
    private val bytesPerSecond = (System.getenv("AUTOJS6_E3_KIB_PER_SECOND")?.trim()?.toIntOrNull() ?: 1024) * 1024
    private val results = ArrayList<String>()
    private val prefix = "jb-q239-e3-" + UUID.randomUUID().toString().replace("-", "").take(8)

    private lateinit var device: ProjectRealDeviceE3Test.E3Device

    /** The working directory of AutoJs6 on the device (`fs.roots`). */
    private var wd: String = ""

    private val service: AutoJs6ProjectService get() = AutoJs6ProjectService.getInstance(project)

    private fun check(name: String, ok: Boolean, detail: String? = null) {
        results.add((if (ok) "PASS " else "FAIL ") + name + (detail?.let { " | $it" } ?: ""))
    }

    fun testLargeProjectOnASlowLink() {
        val serial = serial ?: return
        val adbService = AutoJs6AdbService.getInstance()
        val found = adbService.detect()
        check("adb detected", found != null, found?.let { "${it.source}, ${it.version}" })
        device = ProjectRealDeviceE3Test.E3Device(serial, adbService.adb)
        device.launchHost()
        Thread.sleep(2_000)
        val before = device.helper("state", expect = Regex("^state "))
        check("host helper script runs", before != null, before)
        if (before == null) return finish()
        val serverBefore = before.contains(" server=true")
        val normallyBefore = Regex(" normally=(\\w+)").find(before)?.groupValues?.get(1) ?: "true"
        val discoveryBefore = Regex(" discovery=(\\w+)").find(before)?.groupValues?.get(1) ?: "true"
        val forwardsBefore = device.forwards()
        val backgroundBefore = service.background
        service.background = false
        try {
            if (serverBefore) device.helper("server-stop", "false", expect = Regex("^server-stop"))
            val started = device.helper("server-start", discoveryBefore, expect = Regex("^(server-start|error)"))
            check("server mode on", started?.contains("listening=true") == true, started)
            // The memory diagnostics of AutoJs6 may log some 20 s later that the runtime of the helper script was not
            // reclaimed. Sent to the IDE during the transfer, that line would count as liveness.
            Thread.sleep(QUIET_MILLIS)
            val forward = device.adb("forward", "tcp:0", "tcp:$DEVICE_PORT").trim().toInt()
            try {
                SlowLink(forward, bytesPerSecond).use { link -> slowLinkChecks(link) }
            } catch (e: Throwable) {
                check("no unexpected error", false, e.toString().lines().first().take(300))
            } finally {
                device.adb("forward", "--remove", "tcp:$forward")
            }
            check("the forward is removed", device.forwards() == forwardsBefore, "${device.forwards()} forward(s)")
        } finally {
            service.background = backgroundBefore
            device.helper("server-stop", normallyBefore, discoveryBefore, expect = Regex("^server-stop"))
            if (serverBefore) device.helper("server-start", discoveryBefore, expect = Regex("^(server-start|error)"))
            val after = device.helper("state", expect = Regex("^state "))
            check("device left as found (server mode, discovery)", after == before, after)
            if (wd.startsWith("/")) {
                device.shell("rm -rf $wd/$prefix")
                val left = device.shell("ls -d $wd/$prefix* 2>/dev/null").trim()
                check("the temporary folder on the device is deleted", left.isEmpty(), left.ifEmpty { "none left" })
            }
            device.cleanup()
        }
        finish()
    }

    private fun slowLinkChecks(link: SlowLink) {
        val dir = tempDir().resolve(prefix)
        write(dir, "project.json", """{"name": "$prefix", "main": "main.js"}""".toByteArray())
        write(dir, "main.js", "console.log('slow link');\n".toByteArray())
        write(dir, "data.bin", ByteArray(FILE_BYTES).also { Random(239).nextBytes(it) })
        val target = AutoJs6Projects.resolve(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(dir)!!.also { it.refresh(false, true) })
        val local = Files.walk(dir).use { paths ->
            paths.filter { Files.isRegularFile(it) }.map { FileUtil.toSystemIndependentName(dir.relativize(it).toString()) }.toList().toSet()
        }
        withDevices({ autoReconnect = false }) { devices, _ ->
            val connection = awaitAttached(devices.connect(ConnectionTarget.lan("127.0.0.1", link.port)))
            check("attached through the slow link", connection?.isAttached == true,
                connection?.let { c -> c.device?.let { "${c.deviceName}, AutoJs6 ${it.appVersion} (${it.appVersionCode})" } })
            if (connection == null) return@withDevices
            val roots = DeviceRequests(connection).roots()
            pollFor(15_000) { roots.isDone.takeIf { it } }
            wd = roots.getNow(null)?.workingDir.orEmpty()
            check("working directory known", wd.startsWith("/"), wd)
            if (!wd.startsWith("/")) return@withDevices
            val remote = "$wd/$prefix"

            val started = System.nanoTime()
            val before = link.forwarded
            var outcome: AutoJs6ProjectService.Outcome? = null
            service.saveProject(target, listOf(connection)) { outcome = it }
            pollFor(30_000) { outcome }
            check("the project is sent", outcome?.sent == listOf(connection) && outcome?.error == null, outcome?.error?.toString())
            var silence = 0L
            pollFor(60_000L + 2_000L * FILE_BYTES / bytesPerSecond) {
                silence = maxOf(silence, connection.idleMillis)
                (!connection.isOpen || link.forwarded - before >= FILE_BYTES).takeIf { it }
            }
            val seconds = (System.nanoTime() - started) / 1_000_000_000
            check("the connection outlives a transfer that is longer than the heartbeat", connection.isAttached && seconds > 30,
                "$seconds s, ${(link.forwarded - before) / 1024} KiB passed on, ${connection.closeFuture.getNow(null) ?: "connected"}")
            check("a ping waited behind the archive, or AutoJs6 sent its own meanwhile", connection.pingsSent >= 1 || silence < 10_000,
                "${connection.pingsSent} ping(s), longest silence $silence ms")
            if (connection.isAttached) {
                val arrived = pollFor(30_000) { device.files(remote).takeIf { files -> files == local && local.all { device.md5("$remote/$it") == md5(dir.resolve(it)) } } }
                check("the project arrives (md5)", arrived != null, device.files(remote).sorted().joinToString())
                // One heartbeat after the transfer: 15 - 20 s of silence, then the ping and at most 10 s for the answer.
                val pings = connection.pingsSent
                pollFor(35_000) { (!connection.isOpen).takeIf { it } }
                check("the heartbeat goes on after the transfer", connection.isAttached && connection.pingsSent > pings,
                    "${connection.pingsSent - pings} ping(s), ${connection.closeFuture.getNow(null) ?: "connected"}")
            }
            connection.disconnect(ByeReason.USER)
            waitUntil("the connection to close", 10_000) { devices.connections.isEmpty() }
        }
    }

    private fun write(dir: Path, relative: String, content: ByteArray) {
        Files.createDirectories(dir)
        Files.write(dir.resolve(relative), content)
    }

    private fun md5(path: Path): String =
        MessageDigest.getInstance("MD5").digest(Files.readAllBytes(path)).joinToString("") { "%02x".format(it) }

    private fun awaitAttached(future: CompletableFuture<DeviceConnection>): DeviceConnection? {
        pollFor(30_000) { future.isDone.takeIf { it } }
        return if (future.isDone && !future.isCompletedExceptionally) future.join() else null
    }

    /** Polls [value] with the EDT pumped until it is not null. */
    private fun <T> pollFor(timeoutMillis: Long, value: () -> T?): T? {
        var result: T? = null
        try {
            waitUntil("value", timeoutMillis) { value().also { result = it } != null }
        } catch (e: AssertionError) {
            return null
        }
        return result
    }

    private fun finish() {
        System.getenv("AUTOJS6_E3_REPORT")?.takeIf { it.isNotBlank() }?.let { File(it).writeText(results.joinToString("\n", postfix = "\n")) }
        val failed = results.filter { it.startsWith("FAIL") }
        assertTrue("E3 failures:\n" + failed.joinToString("\n"), failed.isEmpty())
    }

    /** A port of this computer that passes everything on to [target] and back, towards [target] at [bytesPerSecond]. */
    private class SlowLink(private val target: Int, private val bytesPerSecond: Int) : AutoCloseable {
        private val server = ServerSocket()
        private val sockets = CopyOnWriteArrayList<Socket>()
        private val threads = CopyOnWriteArrayList<Thread>()

        /** Bytes passed on to [target]. */
        @Volatile
        var forwarded = 0L
            private set

        val port: Int get() = server.localPort

        init {
            server.receiveBufferSize = CHUNK * 4
            server.bind(InetSocketAddress(InetAddress.getLoopbackAddress(), 0))
            start("accept") {
                while (true) {
                    val ide = server.accept().also { sockets += it }
                    val phone = Socket(InetAddress.getLoopbackAddress(), target).also { sockets += it }
                    start("to the device") { slowly(ide, phone) }
                    start("from the device") { phone.getInputStream().transferTo(ide.getOutputStream()); ide.shutdownOutput() }
                }
            }
        }

        private fun slowly(from: Socket, to: Socket) {
            val buffer = ByteArray(CHUNK)
            var free = System.nanoTime()
            while (true) {
                val read = from.getInputStream().read(buffer)
                if (read < 0) break
                to.getOutputStream().write(buffer, 0, read)
                forwarded += read
                free = maxOf(free, System.nanoTime() - 100_000_000L) + read * 1_000_000_000L / bytesPerSecond
                val millis = (free - System.nanoTime()) / 1_000_000
                if (millis > 0) Thread.sleep(millis)
            }
            to.shutdownOutput()
        }

        private fun start(name: String, block: () -> Unit) {
            threads += Thread({
                try {
                    block()
                } catch (e: IOException) {
                    // Closed: the other direction ends as well.
                } catch (e: InterruptedException) {
                    // close()
                }
            }, "AutoJs6 slow link $name").also { it.isDaemon = true; it.start() }
        }

        override fun close() {
            server.close()
            sockets.forEach { it.close() }
            threads.forEach { it.interrupt(); it.join(2_000) }
        }
    }

    private companion object {
        const val DEVICE_PORT = 7347
        const val QUIET_MILLIS = 40_000L
        const val FILE_BYTES = 36 * 1024 * 1024
        const val CHUNK = 16 * 1024
    }
}
