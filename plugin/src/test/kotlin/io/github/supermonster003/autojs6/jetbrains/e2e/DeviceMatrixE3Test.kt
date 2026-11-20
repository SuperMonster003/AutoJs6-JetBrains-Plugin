package io.github.supermonster003.autojs6.jetbrains.e2e

import com.intellij.openapi.progress.util.ProgressIndicatorBase
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import io.github.supermonster003.autojs6.devprotocol.adb.Adb
import io.github.supermonster003.autojs6.devprotocol.command.ScriptCommand
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionTarget
import io.github.supermonster003.autojs6.devprotocol.connection.ConnectionType
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceManagerListener
import io.github.supermonster003.autojs6.devprotocol.connection.DisconnectReason
import io.github.supermonster003.autojs6.devprotocol.connection.Endpoint
import io.github.supermonster003.autojs6.devprotocol.discovery.DiscoveredDevice
import io.github.supermonster003.autojs6.devprotocol.message.ByeReason
import io.github.supermonster003.autojs6.devprotocol.net.InterfaceKind
import io.github.supermonster003.autojs6.devprotocol.net.LocalInterfaces
import io.github.supermonster003.autojs6.devprotocol.request.DeviceRequests
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6AdbService
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6ConnectionStore
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6DeviceService
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6PairingService
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6TargetDeviceService
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.freePort
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.waitUntil
import io.github.supermonster003.autojs6.jetbrains.connection.ConnectionTestSupport.withSettings
import io.github.supermonster003.autojs6.jetbrains.connection.LanDiscovery
import io.github.supermonster003.autojs6.jetbrains.log.AutoJs6LogService
import io.github.supermonster003.autojs6.jetbrains.project.AutoJs6ProjectPull
import io.github.supermonster003.autojs6.jetbrains.project.AutoJs6ProjectService
import io.github.supermonster003.autojs6.jetbrains.project.AutoJs6Projects
import io.github.supermonster003.autojs6.jetbrains.remotefs.DeviceFilesService
import io.github.supermonster003.autojs6.jetbrains.remotefs.RemoteFileRef
import io.github.supermonster003.autojs6.jetbrains.remotefs.ops.UploadPlan
import io.github.supermonster003.autojs6.jetbrains.run.RunTestCase
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * The device matrix of P8.2 (E3): every connection mode against every feature group on one device, then the extras.
 * Runs only when `AUTOJS6_E3_SERIAL` names the device; `AUTOJS6_E3_REPORT` (optional) receives one line per check
 * (PASS / FAIL, SKIP for what the environment cannot do, INFO for observations).
 *
 *     AUTOJS6_E3_SERIAL=<serial> [AUTOJS6_E3_SERIAL2=<second serial>] AUTOJS6_E3_REPORT=<file> \
 *         ./gradlew :plugin:test --tests "*DeviceMatrixE3Test*" --rerun --no-configuration-cache
 *
 * Modes (`AUTOJS6_E3_MODES`, default all): `SERVER_LAN` (the IDE connects over the LAN, with mDNS discovery of the same
 * device), `SERVER_ADB` (the IDE connects through `adb forward`), `CLIENT_LAN` (the device connects to the IDE's address)
 * and `CLIENT_QR` (the same with the one-time token a QR code scan carries, unknown devices confirmed). On an emulator the
 * LAN is the emulator's network: `adb emu redir` for server mode, the host alias 10.0.2.2 for client mode, no discovery.
 * When a phone cannot reach the IDE's address (an inbound firewall), client mode falls back to `adb reverse` (SKIP line).
 *
 * Feature groups per mode: run and log (the run action's service, the log tab), save (keepRelativePath off), project
 * (save, a change on the device, pull) and device files (the services of the "Device files" view: new folder, 1.5 MiB
 * upload, download, rename, delete). Then an explicit disconnect, which must not be followed by a reconnect.
 *
 * Extras (`AUTOJS6_E3_EXTRAS`, default `heartbeat,display`, plus `dual` when a second serial is given): heartbeat loss
 * and the reconnect after it (the host process stopped with SIGSTOP while connected through ADB: a heartbeat timeout; a
 * phone also: Wi-Fi off and on while connected over the LAN, where Android may reset the socket instead, so any detected
 * loss counts); logs of a looping script across a rotation, a night mode switch and
 * an app language switch (AutoJs6 in front); two devices and the target device of the toolbar (one selected, all, the
 * selected one leaves).
 *
 * The host needs no tap: the helper script of `RealDeviceE3Test` is started through `RunIntentActivity`, copied into the
 * host's files with `run-as` (debuggable host) or `su` (a release host on an emulator). The device is left as found:
 * server mode, discovery and client flags, Wi-Fi, rotation, night mode, app language; temporary files are deleted.
 * Device ids and tokens are not printed.
 */
class DeviceMatrixE3Test : RunTestCase() {

    private val serial: String? = env("AUTOJS6_E3_SERIAL")
    private val serial2: String? = env("AUTOJS6_E3_SERIAL2")
    private val modes: List<String> = env("AUTOJS6_E3_MODES")?.split(',')?.map { it.trim().uppercase() } ?: MODES
    private val extras: Set<String> = (env("AUTOJS6_E3_EXTRAS")?.split(',')?.map { it.trim().lowercase() } ?: listOf("heartbeat", "display")).toSet() +
        (if (serial2 != null) setOf("dual") else emptySet())
    private val results = ArrayList<String>()
    private val tag = "aj6m" + UUID.randomUUID().toString().replace("-", "").take(8)
    private val detached = CopyOnWriteArrayList<Pair<String, DisconnectReason>>()

    private lateinit var device: MatrixDevice
    private lateinit var devices: AutoJs6DeviceService
    private lateinit var files: DeviceFilesService
    private var wd = ""

    private val logs: AutoJs6LogService get() = AutoJs6LogService.getInstance(project)
    private val projects: AutoJs6ProjectService get() = AutoJs6ProjectService.getInstance(project)
    private val pull: AutoJs6ProjectPull get() = AutoJs6ProjectPull.getInstance(project)

    private fun check(name: String, ok: Boolean, detail: String? = null) {
        results.add((if (ok) "PASS " else "FAIL ") + name + (detail?.let { " | $it" } ?: ""))
    }

    private fun skip(name: String, why: String) {
        results.add("SKIP $name | $why")
    }

    private fun info(name: String, detail: String) {
        results.add("INFO $name | $detail")
    }

    /** Runs one part; an unexpected error fails it (and the next part still runs). */
    private fun part(name: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            check("$name: no unexpected error", false, e.toString().lines().first().take(300))
        }
    }

    fun testDeviceMatrix() {
        val serial = serial ?: return
        // The hello of a real IDE carries the plugin version; hosts with P7.1 refuse "unknown" in client mode (T188).
        AutoJs6DeviceService.testClientVersion = System.getProperty("autojs6.pluginVersion")
        val adbService = AutoJs6AdbService.getInstance()
        val found = adbService.detect()
        check("adb detected", found != null, found?.let { "${it.source}, ${it.version}" })
        device = MatrixDevice(serial, adbService.adb)
        val second = serial2?.let { MatrixDevice(it, adbService.adb) }
        val store = AutoJs6ConnectionStore.getInstance()
        store.load().forEach { store.forget(it) }
        val savedPull = pull.chooseChanges
        val savedBackground = projects.background to pull.background
        projects.background = false
        pull.background = false
        pull.chooseChanges = { _, _, plan -> plan.changes }
        val states = LinkedHashMap<MatrixDevice, String>()
        val display = device.display()
        val wifiOn = device.wifiOn()
        var deviceId: String? = null
        var ready = true
        try {
            for (d in listOfNotNull(device, second)) {
                d.prepare()
                d.launchHost()
                Thread.sleep(2_000)
                val before = d.helper("state", expect = Regex("^state "))
                check("${d.label}: host helper script runs (${d.access})", before != null, before)
                if (before == null) {
                    ready = false
                    break
                }
                states[d] = before
                if (before.contains(" server=true")) d.helper("server-stop", "false", expect = Regex("^server-stop"))
                val started = d.helper("server-start", "true", expect = Regex("^(server-start|error)"))
                check("${d.label}: server mode on with LAN discovery", started?.contains("listening=true") == true, started)
            }
            if (ready) withDevices({ restoreOnStartup = false; keepRelativePath = false }) { service, port ->
                devices = service
                devices.manager.addListener(object : DeviceManagerListener {
                    override fun onDetached(connection: DeviceConnection, reason: DisconnectReason) {
                        detached.add(connection.deviceId to reason)
                    }
                })
                files = DeviceFilesService(devices, tempDir().resolve("copies"))
                Disposer.register(testRootDisposable, files)
                for (mode in modes) {
                    val connection = connect(mode, port) ?: continue
                    deviceId = connection.deviceId
                    if (wd.isEmpty()) wd = get(DeviceRequests(connection).roots()).workingDir
                    part("[$mode] run and log") { runChecks(mode, connection) }
                    part("[$mode] save") { saveChecks(mode, connection) }
                    part("[$mode] project") { projectChecks(mode, connection) }
                    part("[$mode] device files") { fileChecks(mode, connection) }
                    part("[$mode] explicit disconnect") { disconnectChecks(mode, connection) }
                    if (mode == "CLIENT_QR") deviceId?.let { store.untrust(listOf(it)) }
                }
                if ("heartbeat" in extras) part("heartbeat") { heartbeatChecks(port) }
                if ("display" in extras) part("display") { displayChecks() }
                if ("dual" in extras && second != null) part("two devices") { dualChecks(second) }
            }
        } finally {
            pull.chooseChanges = savedPull
            projects.background = savedBackground.first
            pull.background = savedBackground.second
            if (wifiOn && !device.wifiOn()) {
                device.shell("svc wifi enable")
                pollFor(30_000) { device.wlanAddress() }
            }
            device.restoreDisplay(display)
            for ((d, before) in states) {
                d.removeReverse()
                d.helper("client-stop", expect = Regex("^client-stop"))
                d.helper("client-normally", flag(before, "clientNormally"), expect = Regex("^client-normally"))
                d.helper("server-stop", flag(before, "normally"), flag(before, "discovery"), expect = Regex("^server-stop"))
                if (before.contains(" server=true")) d.helper("server-start", flag(before, "discovery"), expect = Regex("^(server-start|error)"))
                val after = d.helper("state", expect = Regex("^state "))
                check("${d.label}: left as found (server mode, discovery, client flags)", after == before.replace(" client=true", " client=false"), after)
            }
            check("left as found (Wi-Fi, rotation, night mode, app language)", device.wifiOn() == wifiOn && device.display() == display,
                "Wi-Fi ${device.wifiOn()}, ${device.display()}")
            if (wd.startsWith("/")) {
                device.shell("rm -rf $wd/$tag*")
                val left = device.shell("ls -d $wd/$tag* 2>/dev/null").trim()
                check("temporary files on the device deleted", left.isEmpty(), left.ifEmpty { "none left" })
            }
            listOfNotNull(device, second).forEach { it.cleanup() }
            deviceId?.let { store.untrust(listOf(it)) }
            store.load().forEach { store.forget(it) }
            AutoJs6DeviceService.testClientVersion = null
        }
        finish()
    }

    /* Connection modes. */

    private fun connect(mode: String, port: Int): DeviceConnection? = when (mode) {
        "SERVER_LAN" -> serverLan()
        "SERVER_ADB" -> awaitAttached(devices.connect(ConnectionTarget.adb(device.serial))).also {
            check("[SERVER_ADB] attached", it?.isAttached == true, it?.let { c -> describe(c) })
        }
        "CLIENT_LAN" -> clientMode(mode, port, token = false)
        "CLIENT_QR" -> clientMode(mode, port, token = true)
        else -> null.also { check("mode $mode known", false) }
    }

    private fun serverLan(): DeviceConnection? {
        val endpoint = if (device.isEmulator) {
            val hostPort = freePort()
            device.redirect(hostPort)
            skip("[SERVER_LAN] LAN discovery (mDNS)", "emulator: multicast does not leave the emulator's network")
            Endpoint("127.0.0.1", hostPort)
        } else {
            val ip = device.wlanAddress()
            if (ip == null) {
                check("[SERVER_LAN] device has a Wi-Fi address", false, "no wlan0 address")
                return null
            }
            val discovered = CopyOnWriteArrayList<DiscoveredDevice>()
            val discovery = LanDiscovery { list -> discovered.clear(); discovered.addAll(list) }
            discovery.start()
            val hit = try {
                pollFor(20_000) { discovered.firstOrNull { it.host == ip } }
            } finally {
                discovery.stop()
            }
            check("[SERVER_LAN] LAN discovery (mDNS) finds the device", hit != null,
                hit?.let { "AutoJs6 ${it.version}, protocol ${it.protocolVersion}, port ${it.port}" } ?: "${discovered.size} other(s)")
            Endpoint(hit?.host ?: ip, hit?.port ?: 7347)
        }
        val connection = awaitAttached(devices.connect(ConnectionTarget(ConnectionType.SERVER_LAN, endpoint)))
        check("[SERVER_LAN] attached" + if (device.isEmulator) " (emulator redirect)" else "", connection?.isAttached == true, connection?.let { describe(it) })
        return connection
    }

    private fun clientMode(mode: String, port: Int, token: Boolean): DeviceConnection? {
        val pairing = AutoJs6PairingService.getInstance()
        val store = AutoJs6ConnectionStore.getInstance()
        fun attached(timeout: Long): DeviceConnection? = pollFor(timeout) { devices.connections.firstOrNull { it.type == ConnectionType.CLIENT_LAN && it.isAttached } }
        fun start(address: String): DeviceConnection? {
            val issued = if (token) pairing.tokens.issue() else ""
            val reply = device.helper("client", "$address:$port", issued, expect = Regex("^(client started|error)"))
            if (reply != "client started") {
                check("[$mode] client mode started", false, reply)
                return null
            }
            return attached(20_000)
        }
        var address = if (device.isEmulator) "10.0.2.2" else ideAddress()
        var via = if (device.isEmulator) "emulator host alias" else "LAN address of the IDE"
        if (address == null) {
            skip("[$mode] LAN address of the IDE", "no address in the subnet of the device; adb reverse instead")
        }
        val connect: () -> DeviceConnection? = {
            var connection = address?.let { start(it) }
            if (connection == null && !device.isEmulator && address != null) {
                skip("[$mode] the device reaches the IDE over the LAN", "no connection within 20 s (inbound firewall of the PC?); adb reverse instead")
            }
            if (connection == null && !device.isEmulator) {
                device.helper("client-stop", expect = Regex("^client-stop"))
                device.reverse(port)
                address = "127.0.0.1"
                via = "adb reverse"
                connection = start("127.0.0.1")
            }
            connection
        }
        val connection = if (token) {
            var result: DeviceConnection? = null
            withSettings({ confirmUnknownDevices = true }) {
                devices.connections.forEach { store.untrust(listOf(it.deviceId)) }
                store.load().forEach { store.forget(it) }
                result = connect()
                val trusted = result?.let { store.isTrusted(it.deviceId) } == true
                check("[$mode] attached with the one-time token, no question, then trusted ($via)",
                    result != null && pairing.pending().isEmpty() && trusted, result?.let { describe(it) } ?: clientDiagnosis())
            }
            result
        } else {
            connect().also { check("[$mode] attached ($via)", it != null, it?.let { c -> describe(c) } ?: clientDiagnosis()) }
        }
        return connection
    }

    /** Why a client mode connection did not attach: the device's client state, the IDE's connections and questions, adb reverse. */
    private fun clientDiagnosis(): String {
        val state = device.helper("state", expect = Regex("^state "))
        val connections = devices.connections.joinToString { "${it.type} attached=${it.isAttached}" }
        return "device $state; IDE connections [$connections], questions ${AutoJs6PairingService.getInstance().pending().size}; " +
            "adb reverse [${device.adb("reverse", "--list").trim().lines().joinToString { it.substringAfter(' ') }}]"
    }

    /** The IDE's address in the subnet of the phone's Wi-Fi address (first three octets), else a default wireless one. */
    private fun ideAddress(): String? {
        val phone = device.wlanAddress() ?: return null
        val prefix = phone.substringBeforeLast('.') + "."
        val list = LocalInterfaces.list().filter { !it.address.contains(':') }
        return list.firstOrNull { it.address.startsWith(prefix) }?.address
            ?: list.firstOrNull { it.isDefault && it.kind != InterfaceKind.VIRTUAL }?.address
    }

    /* Feature groups. */

    private fun runChecks(mode: String, connection: DeviceConnection) {
        val label = mode.lowercase()
        val file = myFixture.addFileToProject("m/$tag/run-$label.js", "for (var i = 1; i <= 3; i++) console.log('$tag $label run ' + i);").virtualFile
        val sent = runService.sendScripts(ScriptCommand.RUN, listOf(file), listOf(connection))
        val got = pollFor(20_000) { numbers(connection, "$label run").takeIf { it.size >= 3 } }
        check("[$mode] run: sent, the log tab shows the script's lines in order", sent == listOf(connection) && got == listOf(1, 2, 3), "lines ${numbers(connection, "$label run")}")
    }

    private fun saveChecks(mode: String, connection: DeviceConnection) {
        val name = "$tag-save-${mode.lowercase()}.js"
        val text = "console.log('$tag saved $mode');"
        val file = myFixture.addFileToProject("m/$tag/sub/$name", text).virtualFile
        val requests = DeviceRequests(connection)
        runService.sendScripts(ScriptCommand.SAVE, listOf(file), listOf(connection))
        val arrived = pollFor(15_000) { get(requests.stat("$wd/$name")).takeIf { it.exists } }
        val content = arrived?.let { String(get(requests.readFile("$wd/$name"))) }
        check("[$mode] save: the file arrives in the working directory with the editor text", content == text, content?.take(80) ?: "not found")
        get(requests.delete("$wd/$name"))
    }

    private fun projectChecks(mode: String, connection: DeviceConnection) {
        val name = "$tag-proj-${mode.lowercase()}"
        val dir = tempDir().resolve(name)
        write(dir, "project.json", """{"name": "$name", "main": "main.js", "versionName": "1.0.0", "versionCode": 1}""")
        write(dir, "main.js", "console.log('$tag project $mode');\n")
        write(dir, "lib/a.js", "module.exports = 'a1';\n")
        val target = AutoJs6Projects.resolve(refresh(dir))
        var saved: AutoJs6ProjectService.Outcome? = null
        projects.saveProject(target, listOf(connection)) { saved = it }
        pollFor(30_000) { saved }
        val requests = DeviceRequests(connection)
        val remote = "$wd/$name"
        val expected = mapOf("project.json" to md5(dir.resolve("project.json")), "main.js" to md5(dir.resolve("main.js")), "lib/a.js" to md5(dir.resolve("lib/a.js")))
        val same = pollFor(20_000) { remoteMd5(requests, remote).takeIf { it == expected } }
        check("[$mode] project: save sends the project, device files equal the local ones (md5)", saved?.error == null && same != null,
            saved?.error?.toString() ?: remoteMd5(requests, remote).keys.sorted().joinToString())

        get(requests.write("$remote/lib/a.js", "module.exports = 'device $tag';\n".toByteArray()))
        get(requests.write("$remote/lib/new.js", "module.exports = 'new $tag';\n".toByteArray()))
        var pulled: AutoJs6ProjectPull.Outcome? = null
        pull.pull(AutoJs6Projects.resolve(refresh(dir)), connection) { pulled = it }
        pollFor(60_000) { pulled }
        val a = Files.readString(dir.resolve("lib/a.js"))
        val added = dir.resolve("lib/new.js").takeIf { Files.isRegularFile(it) }?.let { Files.readString(it) }
        check("[$mode] project: pull brings the device's change and new file", pulled?.error == null && a == "module.exports = 'device $tag';\n" && added == "module.exports = 'new $tag';\n",
            "pulled ${pulled?.pulled}, error ${pulled?.error}")
        get(requests.delete(remote, recursive = true), 60)
    }

    private fun fileChecks(mode: String, connection: DeviceConnection) {
        val id = connection.deviceId
        val name = "$tag-fs-${mode.lowercase()}"
        val dir = files.ops.createDirectory(id, wd, name)
        val local = tempDir()
        val content = Random(mode.hashCode()).nextBytes(1_572_864)
        val big = Files.write(local.resolve("big.bin"), content)
        val up = files.transfers.upload(id, UploadPlan.of(listOf(big), dir), ProgressIndicatorBase())
        val requests = DeviceRequests(connection)
        val listed = get(requests.list(dir, hash = true)).entries.firstOrNull { it.name == "big.bin" }
        check("[$mode] device files: new folder, 1.5 MiB upload arrives intact (md5)", up.failures.isEmpty() && listed?.md5 == md5(content),
            "${up.files} file(s), ${up.bytes} bytes, failures ${up.failures}")
        val down = local.resolve("down")
        val plan = files.transfers.planDownload(id, listOf(RemoteFileRef(id, "$dir/big.bin", false, size = content.size.toLong())), down, ProgressIndicatorBase())
        val got = files.transfers.download(id, plan, ProgressIndicatorBase())
        val downloaded = down.resolve("big.bin").takeIf { Files.isRegularFile(it) }?.let { md5(Files.readAllBytes(it)) }
        check("[$mode] device files: download equals the upload (md5)", got.failures.isEmpty() && downloaded == md5(content), "failures ${got.failures}")
        val renamed = files.ops.rename(RemoteFileRef(id, "$dir/big.bin", false), "big2.bin")
        check("[$mode] device files: rename", get(requests.stat(renamed)).exists && !get(requests.stat("$dir/big.bin")).exists, renamed.substringAfterLast('/'))
        val failures = files.ops.delete(listOf(RemoteFileRef(id, dir, true)))
        check("[$mode] device files: delete the folder", failures.isEmpty() && !get(requests.stat(dir)).exists, failures.values.joinToString { it.toString() })
    }

    private fun disconnectChecks(mode: String, connection: DeviceConnection) {
        val type = connection.type
        connection.disconnect(ByeReason.USER)
        waitUntil("the $mode connection to close", 10_000) { devices.connections.none { it.type == type } }
        Thread.sleep(15_000)
        check("[$mode] explicit disconnect: no reconnect within 15 s", devices.connections.none { it.type == type } && !devices.manager.isReconnecting,
            "${devices.connections.size} connection(s), reconnecting ${devices.manager.isReconnecting}")
        if (type == ConnectionType.SERVER_LAN && device.isEmulator) device.removeRedirects()
        if (type == ConnectionType.CLIENT_LAN) {
            device.helper("client-stop", expect = Regex("^client-stop"))
            device.removeReverse()
        }
    }

    /* Extras. */

    /**
     * Heartbeat: the host process stopped (SIGSTOP) while connected through ADB, so the IDE sees no answer to its pings
     * (no close) and must report a heartbeat timeout; then continued. A phone also: Wi-Fi off while connected over the
     * LAN, then on again. Android resets the sockets of a network that goes away, so there the IDE may see a reset
     * instead of a missing pong; it only has to notice the loss and reconnect (the reason is recorded).
     */
    private fun heartbeatChecks(port: Int) {
        heartbeatRound(port, wifi = false)
        if (!device.isEmulator && device.wlanAddress() != null) heartbeatRound(port, wifi = true)
    }

    private fun heartbeatRound(port: Int, wifi: Boolean) {
        val connection = (if (wifi) serverLan() else connect("SERVER_ADB", port)) ?: return
        val name = if (wifi) "connection loss (Wi-Fi off while connected over the LAN)" else "heartbeat (host stopped while connected through ADB)"
        detached.clear()
        val id = connection.deviceId
        val pid = device.hostPid()
        if (wifi) device.shell("svc wifi disable") else device.signal("STOP", pid)
        val started = System.currentTimeMillis()
        val lost = pollFor(45_000) { detached.firstOrNull { it.first == id } }
        val seconds = (System.currentTimeMillis() - started) / 1000
        val reconnecting = pollFor(5_000) { devices.manager.isReconnecting.takeIf { it } } == true
        if (wifi) {
            check("$name: the IDE detects the loss (heartbeat timeout or a reset) and starts reconnecting", lost != null && reconnecting,
                "reason ${lost?.second}, after $seconds s, reconnecting $reconnecting")
        } else {
            check("$name: the IDE detects the loss (heartbeat timeout) and starts reconnecting",
                lost?.second == DisconnectReason.HeartbeatTimeout && reconnecting,
                "reason ${lost?.second}, after $seconds s, reconnecting $reconnecting")
        }
        if (wifi) device.shell("svc wifi enable") else device.signal("CONT", pid)
        val back = pollFor(90_000) { devices.connections.firstOrNull { it.deviceId == id && it.isAttached } }
        check("$name: reconnected after the device is back", back != null, back?.let { describe(it) } ?: "reconnect sessions ${devices.manager.reconnectSessions.size}")
        if (back != null) {
            runChecks(if (wifi) "WIFI" else "HEARTBEAT", back)
            back.disconnect(ByeReason.USER)
            waitUntil("the reconnected connection to close", 10_000) { devices.connections.none { it.deviceId == id } }
        }
        devices.manager.cancelReconnect()
        if (device.isEmulator) device.removeRedirects()
    }

    /** Logs of a looping script across a rotation, a night mode switch and an app language switch (AutoJs6 in front). */
    private fun displayChecks() {
        val connection = awaitAttached(devices.connect(ConnectionTarget.adb(device.serial))) ?: return check("display: attached through ADB", false)
        val file = myFixture.addFileToProject("m/$tag/loop.js", "var n = 0;\nsetInterval(function () { console.log('$tag loop ' + (++n)); }, 50);\n").virtualFile
        runService.sendScripts(ScriptCommand.RUN, listOf(file), listOf(connection))
        check("display: looping script logs", pollFor(20_000) { numbers(connection, "loop").size.takeIf { it >= 10 } } != null)
        device.launchHost()
        Thread.sleep(1_500)
        fun step(name: String, change: () -> Unit, back: () -> Unit) {
            val before = numbers(connection, "loop").size
            change()
            Thread.sleep(3_000)
            back()
            Thread.sleep(3_000)
            val after = numbers(connection, "loop")
            val continuous = after == (1..after.size).toList()
            check("display: logs continue across $name, no gap", after.size >= before + 40 && continuous, "$before -> ${after.size} lines, no gap: $continuous")
        }
        step("a rotation", { device.shell("settings put system accelerometer_rotation 0; settings put system user_rotation 1") }, { device.shell("settings put system user_rotation 0") })
        val night = device.night()
        step("a night mode switch", { device.shell("cmd uimode night ${if (night == "yes") "no" else "yes"}") }, { device.shell("cmd uimode night $night") })
        val locales = device.appLocales()
        if (locales == null) {
            skip("display: app language switch", "cmd locale set-app-locales needs Android 13")
        } else {
            val other = if (locales.startsWith("zh")) "en-US" else "zh-CN"
            step("an app language switch ($other and back)", { device.setAppLocales(other) }, { device.setAppLocales(locales) })
        }
        runService.stopAll(listOf(connection))
        connection.disconnect(ByeReason.USER)
        waitUntil("the display connection to close", 10_000) { devices.connections.isEmpty() }
    }

    /** Two devices through ADB and the target device of the toolbar (D15). */
    private fun dualChecks(other: MatrixDevice) {
        val first = awaitAttached(devices.connect(ConnectionTarget.adb(device.serial)))
        val second = awaitAttached(devices.connect(ConnectionTarget.adb(other.serial)))
        check("two devices: both attached", first != null && second != null && devices.connections.size == 2,
            listOfNotNull(first, second).joinToString { describe(it) })
        if (first == null || second == null) return
        val target = AutoJs6TargetDeviceService.getInstance(project)
        target.watch(devices, testRootDisposable)
        try {
            fun run(label: String): String {
                val file = myFixture.addFileToProject("m/$tag/dual-$label.js", "console.log('$tag $label 1');").virtualFile
                runService.sendScripts(ScriptCommand.RUN, listOf(file), target.targets(devices.connections))
                return label
            }
            fun ran(connection: DeviceConnection, label: String, timeout: Long): Boolean = pollFor(timeout) { numbers(connection, label).firstOrNull() } != null

            target.select(first)
            val one = run("one")
            check("two devices: one selected, only it runs", target.targets(devices.connections) == listOf(first) && ran(first, one, 15_000) && !ran(second, one, 3_000))
            target.select(null)
            val all = run("all")
            check("two devices: all devices, both run", target.targets(devices.connections).toSet() == setOf(first, second) && ran(first, all, 15_000) && ran(second, all, 15_000))
            target.select(second)
            second.disconnect(ByeReason.USER)
            waitUntil("the second device to close", 10_000) { devices.connections.size == 1 }
            // The connection list changes before the listeners hear of the detach, so the reset may come a moment later.
            val reset = pollFor(5_000) { (target.selectedDeviceId == null).takeIf { it } }
            check("two devices: the selected device leaves, target back to all devices", reset == true && target.targets(devices.connections) == listOf(first),
                "selected ${if (target.selectedDeviceId == null) "all devices" else if (target.selectedDeviceId == second.deviceId) "the device that left" else "another"}")
        } finally {
            target.select(null)
            devices.manager.disconnectAll()
            waitUntil("both devices to close", 10_000) { devices.connections.isEmpty() }
        }
    }

    /* Helpers. */

    private fun numbers(connection: DeviceConnection, label: String): List<Int> {
        val pattern = Regex("$tag $label (\\d+)")
        return logs.channel(connection.deviceId)?.snapshot().orEmpty().filterNot { it.system }.mapNotNull { pattern.find(it.text)?.groupValues?.get(1)?.toInt() }
    }

    private fun remoteMd5(requests: DeviceRequests, remote: String): Map<String, String?> {
        val result = HashMap<String, String?>()
        fun visit(dir: String, prefix: String) {
            val listing = try {
                get(requests.list(dir, hash = true))
            } catch (e: Exception) {
                return
            }
            for (entry in listing.entries) {
                if (entry.isDirectory) visit(entry.path, "$prefix${entry.name}/") else result["$prefix${entry.name}"] = entry.md5
            }
        }
        visit(remote, "")
        return result
    }

    private fun write(dir: Path, relative: String, text: String) {
        val file = dir.resolve(relative)
        Files.createDirectories(file.parent)
        Files.writeString(file, text)
    }

    private fun refresh(dir: Path): VirtualFile =
        LocalFileSystem.getInstance().refreshAndFindFileByNioFile(dir)!!.also { it.refresh(false, true) }

    private fun md5(path: Path): String = md5(Files.readAllBytes(path))

    private fun md5(bytes: ByteArray): String = MessageDigest.getInstance("MD5").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun <T> get(future: CompletableFuture<T>, seconds: Long = 30): T = future.get(seconds, TimeUnit.SECONDS)

    private fun flag(state: String, name: String): String = Regex(" $name=(\\w+)").find(state)?.groupValues?.get(1) ?: "true"

    private fun describe(connection: DeviceConnection): String {
        val hello = connection.device
        return "${connection.deviceName}, AutoJs6 ${hello?.appVersion} (${hello?.appVersionCode}), protocol ${hello?.protocolVersion}, " +
            "script.lifecycle ${connection.supportsScriptLifecycle}"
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
        env("AUTOJS6_E3_REPORT")?.let { File(it).writeText(results.joinToString("\n", postfix = "\n")) }
        val failed = results.filter { it.startsWith("FAIL") }
        assertTrue("E3 failures:\n" + failed.joinToString("\n"), failed.isEmpty())
    }

    /**
     * The device side: adb as the plugin runs it, the helper script of `RealDeviceE3Test` (copied with `run-as`, or `su`
     * on an emulator whose host is not debuggable), Wi-Fi, display and app language settings.
     */
    private class MatrixDevice(val serial: String, private val adb: Adb) {
        private val helperSource = MatrixDevice::class.java.getResource("/e3/aj6-jb-e3-helper.js")!!.readText()
        private val redirects = ArrayList<Int>()
        private val reverses = ArrayList<Int>()

        val isEmulator: Boolean = serial.startsWith("emulator-")
        val label: String = if (isEmulator) "emulator" else "device"

        /** `run-as` (debuggable host) or `su` (emulator, release host). */
        var access: String = "run-as"
            private set

        data class Display(val autoRotate: String, val rotation: String, val night: String, val locales: String?)

        fun adb(vararg args: String): String = adb.exec("-s", serial, *args, timeoutMillis = 30_000).stdout

        fun shell(command: String): String = adb("shell", command)

        fun prepare() {
            if (!shell("run-as $PKG id").contains("uid=")) access = "su"
        }

        /** Runs [command] as the host's user (`run-as`) or as root (`su`), in the host's data directory. */
        private fun asHost(command: String): String =
            if (access == "run-as") shell("run-as $PKG sh -c '$command'") else shell("su 0 sh -c 'cd /data/data/$PKG && $command'")

        fun wlanAddress(): String? = Regex("inet (\\d+\\.\\d+\\.\\d+\\.\\d+)").find(shell("ip -4 addr show wlan0"))?.groupValues?.get(1)

        fun wifiOn(): Boolean = shell("settings get global wifi_on").trim() != "0"

        fun hostPid(): String = shell("pidof $PKG").trim().split(Regex("\\s+")).first()

        fun signal(name: String, pid: String) {
            if (access == "run-as") shell("run-as $PKG kill -$name $pid") else shell("su 0 kill -$name $pid")
        }

        fun redirect(hostPort: Int) {
            adb("emu", "redir", "add", "tcp:$hostPort:7347")
            redirects.add(hostPort)
        }

        fun removeRedirects() {
            redirects.forEach { adb("emu", "redir", "del", "tcp:$it") }
            redirects.clear()
        }

        fun reverse(port: Int) {
            adb("reverse", "tcp:$port", "tcp:$port")
            reverses.add(port)
        }

        fun removeReverse() {
            reverses.forEach { adb("reverse", "--remove", "tcp:$it") }
            reverses.clear()
            removeRedirects()
        }

        fun night(): String = Regex("Night mode: (\\w+)").find(shell("cmd uimode night"))?.groupValues?.get(1) ?: "no"

        /** The app languages of AutoJs6 (`""` for the system language), or `null` before Android 13. */
        fun appLocales(): String? {
            val out = shell("cmd locale get-app-locales $PKG --user 0 2>&1")
            return Regex("are \\[(.*)]").find(out)?.groupValues?.get(1)?.trim()
        }

        fun setAppLocales(locales: String) {
            shell("cmd locale set-app-locales $PKG --user 0 --locales '$locales'")
        }

        fun display(): Display = Display(
            shell("settings get system accelerometer_rotation").trim(),
            shell("settings get system user_rotation").trim(),
            night(),
            appLocales(),
        )

        fun restoreDisplay(display: Display) {
            shell("settings put system user_rotation ${display.rotation}; settings put system accelerometer_rotation ${display.autoRotate}")
            if (night() != display.night) shell("cmd uimode night ${display.night}")
            if (display.locales != null && appLocales() != display.locales) setAppLocales(display.locales)
        }

        /** Starts the launcher activity of AutoJs6 (a debug host also declares the launcher of LeakCanary, which monkey may pick). */
        fun launchHost() {
            val component = shell("cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER $PKG")
                .lines().map { it.trim() }.firstOrNull { it.startsWith("$PKG/") && !it.contains("leakcanary") }
            if (component != null) shell("am start -n $component") else shell("monkey -p $PKG -c android.intent.category.LAUNCHER 1")
        }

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
            shell("chmod 644 $TMP_PATH")
            asHost("mkdir -p files && cp $TMP_PATH files/$NAME" + if (access == "su") " && chown -R \$(stat -c %u:%g .) files && restorecon -R files" else "")
            shell("rm -f $TMP_PATH")
            adb("logcat", "-c")
            shell("am start -n $RUN_INTENT -e path /data/user/0/$PKG/files/$NAME")
            val deadline = System.currentTimeMillis() + 25_000
            while (System.currentTimeMillis() < deadline) {
                markerLines().firstOrNull { expect.containsMatchIn(it) }?.let { return it }
                Thread.sleep(400)
            }
            return null
        }

        private fun markerLines(): List<String> = adb("logcat", "-d", "-v", "brief").lines()
            .filter { "$MARKER " in it }
            .map { it.substringAfter("$MARKER ").trim().removeSuffix("\"}}") }

        fun cleanup() {
            removeReverse()
            asHost("rm -f files/$NAME")
            shell("rm -f $TMP_PATH")
        }

        companion object {
            const val PKG = "org.autojs.autojs6"
            const val RUN_INTENT = "$PKG/org.autojs.autojs.external.open.RunIntentActivity"
            const val NAME = "aj6-jb-e3-helper.js"
            const val TMP_PATH = "/data/local/tmp/$NAME"
            const val MARKER = "AJ6JBE3"
        }
    }

    companion object {
        private val MODES = listOf("SERVER_LAN", "SERVER_ADB", "CLIENT_LAN", "CLIENT_QR")

        private fun env(name: String): String? = System.getenv(name)?.trim()?.takeIf { it.isNotEmpty() }
    }
}
