package io.github.supermonster003.autojs6.jetbrains.connection

import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.supermonster003.autojs6.devprotocol.adb.Adb
import io.github.supermonster003.autojs6.devprotocol.command.Commands
import io.github.supermonster003.autojs6.devprotocol.command.ScriptCommand
import io.github.supermonster003.autojs6.devprotocol.command.ScriptPayload
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionTarget
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionType
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceManagerListener
import io.github.supermonster003.autojs6.devprotocol.connection.Endpoint
import io.github.supermonster003.autojs6.devprotocol.connection.PairingVerdict
import io.github.supermonster003.autojs6.devprotocol.discovery.DiscoveredDevice
import io.github.supermonster003.autojs6.devprotocol.message.ByeReason
import io.github.supermonster003.autojs6.devprotocol.message.MessageType
import io.github.supermonster003.autojs6.devprotocol.testing.FakeAutoJs6
import io.github.supermonster003.autojs6.devprotocol.testing.FakeBehavior
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.freePort
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import java.io.File
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList

/**
 * E3 of P2 against a real device with AutoJs6 6.8.0+ (a debuggable host takes the helper script through `run-as`, a release host from the shared
 * Download folder). Skipped unless
 * `AUTOJS6_E3_SERIAL` names the device; `AUTOJS6_E3_REPORT` (optional) receives one PASS / FAIL line per check.
 *
 *     AUTOJS6_E3_SERIAL=<serial> AUTOJS6_E3_REPORT=<file> ./gradlew :plugin:test --tests "*RealDeviceE3Test*" --rerun
 *
 * No taps on the phone: a helper script started through `RunIntentActivity` switches server mode (with LAN discovery)
 * on and off and makes client mode connect through `adb reverse`, or with a QR token as a scan would. The device is left
 * as found (server mode, discovery option, client flags; no files). The IDE side is the plugin's own services with the
 * listener on a free port (not 6347, which a running IDE may hold). Device ids and tokens are not printed.
 */
class RealDeviceE3Test : BasePlatformTestCase() {

    private val serial: String? = System.getenv("AUTOJS6_E3_SERIAL")?.trim()?.takeIf { it.isNotEmpty() }
    private val results = ArrayList<String>()

    private fun check(name: String, ok: Boolean, detail: String? = null) {
        results.add((if (ok) "PASS " else "FAIL ") + name + (detail?.let { " | $it" } ?: ""))
    }

    fun testRealDevice() {
        val serial = serial ?: return
        val store = AutoJs6ConnectionStore.getInstance()
        store.load().forEach { store.forget(it) }
        val adbService = AutoJs6AdbService.getInstance()
        val found = adbService.detect()
        check("adb detected", found != null, found?.let { "${it.source}, ${it.version}" })
        val adb = adbService.adb
        val listed = adb.listDevices().firstOrNull { it.serial == serial }
        check("adb devices -l lists the device", listed?.isOnline == true, listed?.let { "${it.state}, ${it.displayName}" })
        val device = HostDevice(serial, adb)
        device.shell("monkey -p ${HostDevice.PKG} -c android.intent.category.LAUNCHER 1")
        Thread.sleep(2_000)
        val before = device.helper("state", expect = Regex("^state "))
        check("host helper script runs", before != null, before)
        if (before == null) return finish()
        val serverBefore = before.contains(" server=true")
        val normallyBefore = Regex(" normally=(\\w+)").find(before)?.groupValues?.get(1) ?: "true"
        val discoveryBefore = Regex(" discovery=(\\w+)").find(before)?.groupValues?.get(1) ?: "true"
        val clientNormallyBefore = Regex(" clientNormally=(\\w+)").find(before)?.groupValues?.get(1) ?: "true"
        var reversePort = 0
        var deviceId: String? = null
        // The hello of a real IDE carries the plugin version; hosts with P7.1 refuse "unknown" in client mode (T188).
        AutoJs6DeviceService.testClientVersion = System.getProperty("autojs6.pluginVersion")
        try {
            ConnectionTestSupport.withSettings({ serverPort = freePort(); listenOnStartup = false; restoreOnStartup = true; confirmUnknownDevices = true }) {
                if (serverBefore) device.helper("server-stop", "false", expect = Regex("^server-stop"))
                val started = device.helper("server-start", "true", expect = Regex("^(server-start|error)"))
                check("server mode on with LAN discovery", started?.contains("listening=true discovery=true") == true, started)

                deviceId = serverModeChecks(device, listed?.displayName)
                reversePort = clientModeChecks(device)
            }
        } finally {
            AutoJs6DeviceService.testClientVersion = null
            if (reversePort > 0) device.adb("reverse", "--remove", "tcp:$reversePort")
            device.helper("client-stop", expect = Regex("^client-stop"))
            device.helper("client-normally", clientNormallyBefore, expect = Regex("^client-normally"))
            device.helper("server-stop", normallyBefore, discoveryBefore, expect = Regex("^server-stop"))
            if (serverBefore) device.helper("server-start", discoveryBefore, expect = Regex("^(server-start|error)"))
            val after = device.helper("state", expect = Regex("^state "))
            check("device left as found", after == before.replace(" client=true", " client=false"), after)
            device.cleanup()
            deviceId?.let { store.untrust(listOf(it)) }
            store.load().forEach { store.forget(it) }
        }
        finish()
    }

    /**
     * P2.4 without adb in the environment: downloads platform-tools once into the test IDE's system directory (needs
     * `AUTOJS6_E3_DOWNLOAD=1`), unpacks and verifies it, finds it with an empty environment and runs `adb version`.
     * It does not talk to the adb server: a client of another version would restart the server that other sessions
     * share. Deletes the copy afterwards.
     */
    fun testDownloadPlatformTools() {
        if (System.getenv("AUTOJS6_E3_DOWNLOAD") != "1") return
        val service = AutoJs6AdbService.getInstance()
        service.deleteDownloaded()
        val done = CompletableFuture<io.github.supermonster003.autojs6.devprotocol.adb.AdbExecutable?>()
        val started = System.currentTimeMillis()
        service.download(project) { done.complete(it) }
        pollFor(300_000) { done.isDone.takeIf { it } }
        val installed = done.getNow(null)
        check("download, unpack and verify platform-tools", installed != null && installed.file.isFile,
            installed?.let { "${it.version}, ${(System.currentTimeMillis() - started) / 1000} s" } ?: "failed")
        val emptyHome = FileUtil.createTempDirectory("aj6-jb-e3-home", null)
        try {
            val locator = io.github.supermonster003.autojs6.devprotocol.adb.AdbLocator(
                downloadRoot = { service.downloadRoot }, environment = { null }, userHome = emptyHome.path,
            )
            val found = try {
                Adb(locator).executable()
            } catch (e: io.github.supermonster003.autojs6.devprotocol.adb.AdbNotFoundException) {
                null
            }
            check("empty environment: the downloaded adb is found and runs", found?.source == io.github.supermonster003.autojs6.devprotocol.adb.AdbSource.DOWNLOADED,
                found?.let { "${it.source}, ${it.version}" })
        } finally {
            FileUtil.delete(emptyHome)
        }
        check("delete the downloaded copy", service.deleteDownloaded() && service.downloadedAdb == null)
        finish()
    }

    /** LAN, discovery, ADB, target selection, IDE restart and explicit disconnect. Returns the device id. */
    private fun serverModeChecks(device: HostDevice, label: String?): String? {
        val serial = device.serial
        val ip = Regex("inet (\\d+\\.\\d+\\.\\d+\\.\\d+)").find(device.shell("ip -4 addr show wlan0"))?.groupValues?.get(1)
        var service: AutoJs6DeviceService? = ConnectionTestSupport.newService()
        var deviceId: String? = null
        fun current(): AutoJs6DeviceService = service!!
        fun restart(): AutoJs6DeviceService {
            service?.let { Disposer.dispose(it) }
            service = null
            return ConnectionTestSupport.newService().also { service = it }
        }
        try {
            // P2.3 / P2.5: server mode over the LAN, and discovery of the same device.
            if (ip != null) {
                val lan = awaitAttached(current().connect(ConnectionTarget(ConnectionType.SERVER_LAN, Endpoint(ip, 7347))))
                check("LAN (server mode): attached", lan?.isAttached == true, lan?.let { describe(it) })
                deviceId = lan?.deviceId
                lan?.disconnect(ByeReason.USER)
                waitUntil("LAN connection closed", 10_000) { current().connections.isEmpty() }
                val discovered = CopyOnWriteArrayList<DiscoveredDevice>()
                val discovery = LanDiscovery { list -> discovered.clear(); discovered.addAll(list) }
                discovery.start()
                val hit = try {
                    pollFor(20_000) { discovered.firstOrNull { it.host == ip } }
                } finally {
                    discovery.stop()
                }
                check("LAN discovery (mDNS): device found", hit != null, hit?.let { "${it.name}, AutoJs6 ${it.version}, protocol ${it.protocolVersion}, port ${it.port}" } ?: "${discovered.size} other(s)")
            } else {
                check("LAN (server mode): device has a wlan0 address", false, "no address")
            }

            // P2.4: ADB through the plugin's adb and forward.
            val adbTarget = ConnectionTarget.adb(serial, label)
            val adbConnection = awaitAttached(current().connect(adbTarget))
            check("ADB (server mode): attached", adbConnection?.isAttached == true, adbConnection?.let { describe(it) })
            deviceId = adbConnection?.deviceId ?: deviceId
            check("ADB: forward to 7347 while connected", device.forwards() == 1, "${device.forwards()} forward(s)")

            // P2.9: real device + fake device, only the selected target receives "run".
            if (adbConnection != null) targetChecks(current(), adbConnection)

            // P2.1 / P2.3: IDE closes -> bye(shutdown) seen by the device; next start restores the connection.
            device.adb("logcat", "-c")
            Disposer.dispose(current())
            service = null
            val bye = pollFor(10_000) { device.logcat().takeIf { it.contains("peer said bye: shutdown") } }
            check("IDE close: device got bye(shutdown)", bye != null)
            check("IDE close: forward removed", device.forwards() == 0, "${device.forwards()} forward(s)")
            restart().ensureStarted()
            val restored = pollFor(25_000) { current().connections.firstOrNull { it.type == ConnectionType.SERVER_ADB } }
            check("IDE start: ADB connection restored", restored != null, restored?.let { describe(it) })

            // P2.3: an explicit disconnect is not restored at the next start.
            restored?.disconnect(ByeReason.USER)
            waitUntil("restored connection closed", 10_000) { current().connections.isEmpty() }
            check("explicit disconnect: forward removed", device.forwards() == 0, "${device.forwards()} forward(s)")
            restart().ensureStarted()
            Thread.sleep(5_000)
            check("explicit disconnect: nothing restored", current().connections.isEmpty() && !current().manager.isReconnecting)
        } finally {
            service?.let { Disposer.dispose(it) }
        }
        return deviceId
    }

    private fun targetChecks(service: AutoJs6DeviceService, real: DeviceConnection) {
        val logs = CopyOnWriteArrayList<Pair<String, String>>()
        service.manager.addListener(object : DeviceManagerListener {
            override fun onLog(connection: DeviceConnection, line: String) {
                logs.add(connection.deviceId to line)
            }
        })
        FakeAutoJs6(FakeBehavior().apply { deviceId = "e3-fake"; deviceName = "E3 Fake" }).use { fake ->
            val fakeConnection = awaitAttached(service.connect(ConnectionTarget(ConnectionType.SERVER_LAN, Endpoint("127.0.0.1", fake.listen()))))
            check("fake device attached next to the real one", fakeConnection != null && service.connections.size == 2)
            if (fakeConnection == null) return
            val target = AutoJs6TargetDeviceService.getInstance(project)
            target.watch(service, testRootDisposable)
            try {
                val first = runOnTargets(target.apply { select(real) }.targets(service.connections))
                val realRan = pollFor(15_000) { logs.firstOrNull { it.first == real.deviceId && it.second.contains(first) } } != null
                Thread.sleep(500)
                check("target = real device: it runs, the fake gets nothing", realRan && fake.peers.single().messages(MessageType.COMMAND).isEmpty())

                val second = runOnTargets(target.apply { select(fakeConnection) }.targets(service.connections))
                val fakeGot = pollFor(5_000) { fake.peers.single().messages(MessageType.COMMAND).firstOrNull() } != null
                Thread.sleep(3_000)
                check("target = fake: it gets run, the real device runs nothing", fakeGot && logs.none { it.second.contains(second) })

                fakeConnection.disconnect(ByeReason.USER)
                waitUntil("fake closed", 10_000) { service.connections.size == 1 }
                check("selected device left: target back to all devices", target.selectedDeviceId == null)
            } finally {
                target.select(null)
            }
        }
    }

    /** Sends "run" of a one-line script to [targets]; returns the marker it logs. */
    private fun runOnTargets(targets: List<DeviceConnection>): String {
        val marker = "AJ6JBE3-" + UUID.randomUUID().toString().take(8)
        targets.forEach { it.send(Commands.script(ScriptCommand.RUN, ScriptPayload("jb-e3-$marker.js", "jb-e3-$marker.js", "console.log('$marker');"))) }
        return marker
    }

    /** Client mode through adb reverse: pairing answers, trust, QR token, confirmation off, bye(shutdown). */
    private fun clientModeChecks(device: HostDevice): Int {
        val service = ConnectionTestSupport.newService()
        val pairing = AutoJs6PairingService.getInstance()
        val store = AutoJs6ConnectionStore.getInstance()
        var disposed = false
        try {
            check("IDE listening (free port)", service.startListening(notify = false))
            val port = service.manager.listeningPort
            device.adb("reverse", "tcp:$port", "tcp:$port")
            val address = "127.0.0.1:$port"

            fun connect(token: String = ""): Boolean = device.helper("client", address, token, expect = Regex("^(client started|error)")) == "client started"
            fun question(): DeviceConnection? = pollFor(20_000) { pairing.pending().firstOrNull { it.type == ConnectionType.CLIENT_LAN } }
            fun attached(): DeviceConnection? = pollFor(20_000) { service.connections.firstOrNull { it.type == ConnectionType.CLIENT_LAN } }
            fun close(connection: DeviceConnection?) {
                connection?.disconnect(ByeReason.USER)
                waitUntil("client connection closed", 10_000) { service.connections.none { it.type == ConnectionType.CLIENT_LAN } }
                Thread.sleep(1_000)
            }

            connect()
            val once = question()
            check("client mode: unknown device is asked", once != null)
            val id = once?.deviceId ?: return port
            store.untrust(listOf(id))
            pairing.answer(once, PairingVerdict.ALLOW)
            val onceAttached = attached()
            check("allow once: attached, not remembered", onceAttached != null && !store.isTrusted(id), onceAttached?.let { describe(it) })
            close(onceAttached)

            connect()
            question()?.let { pairing.answer(it, PairingVerdict.TRUST) }
            val remembered = attached()
            check("allow and remember: attached and trusted", remembered != null && store.isTrusted(id))
            close(remembered)

            connect()
            val trusted = attached()
            check("trusted device: attached without a question", trusted != null && pairing.pending().isEmpty())
            close(trusted)

            store.untrust(listOf(id))
            connect()
            val askedAgain = question()
            check("trust removed: asked again", askedAgain != null)
            askedAgain?.let { pairing.answer(it, PairingVerdict.DENY) }
            Thread.sleep(3_000)
            check("deny: not attached", service.connections.none { it.type == ConnectionType.CLIENT_LAN })
            device.helper("client-stop", expect = Regex("^client-stop"))

            connect(pairing.tokens.issue())
            val scanned = attached()
            check("QR token: attached without a question, then trusted", scanned != null && store.isTrusted(id))
            close(scanned)
            store.untrust(listOf(id))

            ConnectionTestSupport.withSettings({ confirmUnknownDevices = false }) {
                connect()
                val unasked = attached()
                check("confirmation off: attached without a question", unasked != null && !store.isTrusted(id))
                device.adb("logcat", "-c")
                Disposer.dispose(service)
                disposed = true
                val bye = pollFor(10_000) { device.logcat().takeIf { it.contains("peer said bye: shutdown") } }
                check("IDE close (client mode): device got bye(shutdown)", bye != null)
            }
            return port
        } finally {
            if (!disposed) Disposer.dispose(service)
        }
    }

    private fun describe(connection: DeviceConnection): String {
        val hello = connection.device
        return "${connection.deviceName}, AutoJs6 ${hello?.appVersion} (${hello?.appVersionCode}), protocol ${hello?.protocolVersion}"
    }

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

    /** The device side: adb as the plugin runs it, the helper script and logcat. */
    private class HostDevice(val serial: String, private val adb: Adb) {
        private val helperSource = RealDeviceE3Test::class.java.getResource("/e3/aj6-jb-e3-helper.js")!!.readText()

        fun adb(vararg args: String): String = adb.exec("-s", serial, *args, timeoutMillis = 30_000).stdout

        fun shell(command: String): String = adb("shell", command)

        fun logcat(): String = adb("logcat", "-d", "-v", "brief")

        /** `adb forward` entries of this device to the server mode port. */
        fun forwards(): Int = adb.exec("forward", "--list", timeoutMillis = 30_000).stdout.lines().count { it.startsWith("$serial ") && it.trim().endsWith("tcp:7347") }

        /** Runs the helper and returns its first marker line that matches [expect] (`null` after 25 s). */
        fun helper(mode: String, arg: String = "", arg2: String = "", expect: Regex): String? {
            val script = helperSource.replace("%MODE%", mode).replace("%ARG%", arg).replace("%ARG2%", arg2).replace("%MARKER%", MARKER)
            val local = FileUtil.createTempFile("aj6-jb-e3", ".js")
            try {
                local.writeText(script)
                adb("push", local.path, TMP_PATH)
            } finally {
                local.delete()
            }
            val path = place()
            adb("logcat", "-c")
            shell("am start -n $RUN_INTENT -e path $path")
            try {
                val deadline = System.currentTimeMillis() + 25_000
                while (System.currentTimeMillis() < deadline) {
                    markerLines().firstOrNull { expect.containsMatchIn(it) }?.let { return it }
                    Thread.sleep(400)
                }
                return null
            } finally {
                if (path == SHARED_PATH) shell("rm -f $SHARED_PATH")
            }
        }

        /**
         * Puts the pushed helper where `RunIntentActivity` runs it from: the host's files directory through `run-as` on a
         * debuggable host, or the shared Download folder on a release host such as the published AutoJs6 6.8.1, which
         * `run-as` refuses (deleted there as soon as the helper has answered).
         */
        private fun place(): String {
            val placed = shell("chmod 644 $TMP_PATH && run-as $PKG sh -c 'mkdir -p files && cp $TMP_PATH files/$NAME && echo $PLACED'")
            val path = if (PLACED in placed) "/data/user/0/$PKG/files/$NAME" else SHARED_PATH.also { shell("cp $TMP_PATH $it") }
            shell("rm -f $TMP_PATH")
            return path
        }

        private fun markerLines(): List<String> = logcat().lines()
            .filter { "$MARKER " in it }
            .map { it.substringAfter("$MARKER ").trim().removeSuffix("\"}}") }

        fun cleanup() {
            shell("run-as $PKG rm -f files/$NAME; rm -f $TMP_PATH $SHARED_PATH")
        }

        companion object {
            const val PKG = "org.autojs.autojs6"
            const val RUN_INTENT = "$PKG/org.autojs.autojs.external.open.RunIntentActivity"
            const val NAME = "aj6-jb-e3-helper.js"
            const val TMP_PATH = "/data/local/tmp/$NAME"
            const val SHARED_PATH = "/sdcard/Download/$NAME"
            const val PLACED = "AJ6JBE3-PLACED"
            const val MARKER = "AJ6JBE3"
        }
    }
}
