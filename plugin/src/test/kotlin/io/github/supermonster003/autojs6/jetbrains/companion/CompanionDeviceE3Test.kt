package io.github.supermonster003.autojs6.jetbrains.companion

import com.intellij.notification.Notification
import com.intellij.notification.Notifications
import com.intellij.openapi.application.PathManager
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.supermonster003.autojs6.devprotocol.adb.AdbDevice
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6AdbService
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * E3 of P9.6 on a device: the real command line through [CompanionService], as the actions of the Tools menu run it.
 * Inspect with the official index, a dry run, a real deploy of a pack with sealed settings and its password, the same
 * deploy again (everything skipped or unchanged), then the password is looked for in what the IDE printed and logged,
 * in the notifications and in the logcat of the device: it must be in none of them.
 *
 * Runs only when `AUTOJS6_TEST_COMPANION_SERIAL` names the device. Also needed: `AUTOJS6_COMPANION_CLI` (the command line
 * 1.1.0 or later, like the setting), `AUTOJS6_TEST_COMPANION_PACK` (a pack exported by AutoJs6 6.8.1 or later with sealed
 * settings and a password slot) and `AUTOJS6_TEST_COMPANION_PASSWORD_FILE` (its password, first line); optional:
 * `AUTOJS6_TEST_COMPANION_HOST_APK` (passed as `--host-apk`), `AUTOJS6_TEST_COMPANION_REPORT` (the PASS / FAIL lines are written there).
 * Nothing is tapped on the device, and the password is never printed.
 *
 * [testMakeInspectAndOldHost] (P8.2, the command line 1.1.0): a pack made through the Tools menu flow and inspected right
 * after, then deployed to an AutoJs6 without the unattended entry (6.8.0), which must stop with the upgrade hint and
 * change nothing; optionally the same pack with a newer AutoJs6 as `--host-apk`. Runs only when
 * `AUTOJS6_TEST_COMPANION_OLD_HOST_SERIAL` names that device; also needs `AUTOJS6_COMPANION_CLI`; optional:
 * `AUTOJS6_TEST_COMPANION_UPGRADE_APK`. Both tests append their lines to `AUTOJS6_TEST_COMPANION_REPORT`.
 */
class CompanionDeviceE3Test : BasePlatformTestCase() {

    private val serial: String? = System.getenv("AUTOJS6_TEST_COMPANION_SERIAL")?.trim()?.takeIf { it.isNotEmpty() }
    private val results = ArrayList<String>()
    private val notifications: MutableList<Notification> = CopyOnWriteArrayList()
    private lateinit var service: CompanionService

    override fun tearDown() {
        try {
            CompanionCli.getInstance().end()
            service.ui = CompanionDialogs(project)
            service.background = true
            service.resolver = { CompanionCli.getInstance().resolve() }
        } catch (e: Throwable) {
            addSuppressedException(e)
        } finally {
            super.tearDown()
        }
    }

    override fun setUp() {
        super.setUp()
        service = CompanionService.getInstance(project)
        project.messageBus.connect(testRootDisposable).subscribe(Notifications.TOPIC, object : Notifications {
            override fun notify(notification: Notification) {
                notifications += notification
            }
        })
    }

    fun testInspectDryRunDeployAndDeployAgain() {
        val serial = serial ?: return
        val pack = Paths.get(required("AUTOJS6_TEST_COMPANION_PACK"))
        val password = Files.readAllLines(Paths.get(required("AUTOJS6_TEST_COMPANION_PASSWORD_FILE")), StandardCharsets.UTF_8).first().trim()
        val hostApk = System.getenv("AUTOJS6_TEST_COMPANION_HOST_APK")?.takeIf { it.isNotBlank() }
        // The debug log of every process start (command and environment), which the test framework dumps on failure.
        val debugLog = CommandLineDebugLog()
        try {
            debugLog.use { run(serial, pack, password, hostApk) }
            check("debug-log-has-no-password", debugLog.capturedAStart && debugLog.records.none { it.contains(password) },
                "${debugLog.records.size} records, ${debugLog.records.count { "NO_COLOR" in it }} process starts")
        } finally {
            report("deploy with sealed settings")
        }
        assertNoFailures()
    }

    fun testMakeInspectAndOldHost() {
        val serial = System.getenv("AUTOJS6_TEST_COMPANION_OLD_HOST_SERIAL")?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val upgrade = System.getenv("AUTOJS6_TEST_COMPANION_UPGRADE_APK")?.takeIf { it.isNotBlank() }
        val work = Files.createTempDirectory("aj6-e3-make")
        try {
            makeAndOldHost(serial, upgrade, work)
        } finally {
            work.toFile().deleteRecursively()
            report("make, inspect and the old host")
        }
        assertNoFailures()
    }

    private fun makeAndOldHost(serial: String, upgrade: String?, work: Path) {
        val launcher = CompanionLocator.locate(required("AUTOJS6_COMPANION_CLI"), System.getenv("AUTOJS6_COMPANION_NODE").orEmpty())
        val version = CompanionRunner.version(launcher)
        check("command-line", version >= CompanionVersion.MINIMUM, "$version, plugin list ${CompanionCapabilities.pluginCatalog(version) != null}")
        val device = Device(serial)
        val ui = E3Ui(serial, "")
        service.ui = ui
        service.background = false
        service.resolver = { CompanionCli.Resolved(launcher, version) }
        val abi = device.shell("getprop ro.product.cpu.abi").trim()
        val provider = device.shell("dumpsys package providers").contains(ENTRY_AUTHORITY)
        info("before", "${device.installed(HOST)}, ${device.installed(PINYIN)}, abi $abi, unattended entry $provider")

        // Make (P9.5 with the command line 1.1.0: the plugin typed by name), then the automatic inspect.
        val files = Files.createDirectories(work.resolve("files"))
        Files.writeString(files.resolve(FILE_NAME), "AutoJs6 JetBrains plugin E3\n")
        val target = work.resolve("e3-make.aj6pack")
        ui.make = BuildChoices(
            plugins = listOf("pinyin4j"),
            abis = listOf(abi),
            permissions = PermissionChoice.Ids(listOf("post_notifications", "display_over_other_apps")),
            filesDir = files.toString(),
            name = "e3-make",
        )
        ui.output = target
        val made = result(service.make())
        val build = made.build
        val inspect = made.inspect
        check("make", made.status == CompanionService.Status.DONE && made.exitCode == 0 && build != null && Files.isRegularFile(target) &&
            build.plugins.any { it.packageName == PINYIN && it.embedded } && build.permissions == 2 && build.files == 1 && !build.hostEmbedded,
            "exit ${made.exitCode}, ${build?.bytes} bytes, plugins ${build?.plugins?.map { "${it.packageName.substringAfterLast('.')} ${it.versionCode} embedded ${it.embedded}" }}, " +
                "permissions ${build?.permissions}, files ${build?.files}, host embedded ${build?.hostEmbedded}, notes ${build?.notes?.size}")
        check("make-then-inspect", inspect != null && inspect.structurePassed && inspect.problems.isEmpty() && inspect.permissions == 2 && inspect.files == 1,
            "structure ${inspect?.structurePassed}, problems ${inspect?.problems?.map { it.code }}, warnings ${inspect?.warnings?.map { it.code }}, index error ${inspect?.indexError != null}")
        if (build == null || !Files.isRegularFile(target)) return

        // The AutoJs6 on the device has no unattended entry (6.8.0): the dry run tells it, the deploy stops before any change.
        val before = device.installed(HOST) + ", " + device.installed(PINYIN)
        for (dryRun in listOf(true, false)) {
            val name = if (dryRun) "old-host-dry-run" else "old-host-deploy"
            ui.choices = DeployChoices(target.toString(), listOf(serial), dryRun = dryRun)
            val deployed = result(service.deploy(target))
            val one = deployed.deploy?.devices?.singleOrNull()
            val hint = one?.error?.hint.orEmpty()
            check(name, !provider && deployed.exitCode == 30 && one?.status == "failed" && one.error?.step == "host" && hint.contains("6.8.1") && hint.contains("--host-apk") && ui.asked == 0,
                "exit ${deployed.exitCode}, device ${one?.status}, step ${one?.error?.step}, message \"${one?.error?.message?.replace(serial, "<serial>")}\", hint \"$hint\"")
            check("$name-changes-nothing", device.installed(HOST) + ", " + device.installed(PINYIN) == before && device.find(FILE_NAME).isEmpty(), before)
        }
        val notice = notifications.lastOrNull()
        info("old-host-notification", "${notice?.type}: ${notice?.content?.replace(serial, "<serial>")?.take(200)}")

        // With a newer AutoJs6 as --host-apk: AutoJs6 upgraded, then the plugin, the permissions and the files.
        if (upgrade == null) return
        ui.choices = DeployChoices(target.toString(), listOf(serial), hostApk = upgrade)
        val upgraded = result(service.deploy(target))
        val one = upgraded.deploy?.devices?.singleOrNull()
        check("upgrade-deploy", upgraded.exitCode == 0 && one?.status == "done" && one.host?.outcome == "INSTALLED" && one.plugins.any { it.outcome == "INSTALLED" },
            "exit ${upgraded.exitCode}, device ${one?.status}, host ${one?.host?.outcome}, plugins ${one?.plugins?.joinToString { "${it.name.substringAfterLast('.')} ${it.outcome}" }}, " +
                "grants ${one?.grants?.joinToString { "${it.name} ${it.outcome}" }}, error ${one?.error?.step}")
        val arrived = device.find(FILE_NAME)
        check("upgrade-installed", device.installed(HOST) != before.substringBefore(", ") && device.installed(PINYIN).contains("versionCode:") && arrived.isNotEmpty(),
            "${device.installed(HOST)}, ${device.installed(PINYIN)}, file ${arrived.firstOrNull()?.removePrefix("/storage/emulated/0/") ?: "not found"}")
        arrived.forEach { device.shell("rm -f '$it'") }
    }

    private fun report(title: String) {
        System.getenv("AUTOJS6_TEST_COMPANION_REPORT")?.takeIf { it.isNotBlank() }?.let { File(it).appendText("## $title\n" + results.joinToString("\n", postfix = "\n")) }
    }

    private fun assertNoFailures() {
        val failed = results.filter { it.startsWith("FAIL") }
        assertTrue("E3 failures:\n" + failed.joinToString("\n"), failed.isEmpty())
    }

    private fun run(serial: String, pack: Path, password: String, hostApk: String?) {
        val launcher = CompanionLocator.locate(required("AUTOJS6_COMPANION_CLI"), System.getenv("AUTOJS6_COMPANION_NODE").orEmpty())
        val version = CompanionRunner.version(launcher)
        check("command-line", version >= CompanionVersion.MINIMUM, "$version, catalog ${CompanionCapabilities.pluginCatalog(version) != null}, progress ${CompanionCapabilities.progressFormat(version) != null}")
        val adbService = AutoJs6AdbService.getInstance()
        val adb = adbService.detect()
        check("adb", adb != null, adb?.let { "${it.source}, ${it.version}" })
        val device = Device(serial)
        val ui = E3Ui(serial, password)
        service.ui = ui
        service.background = false
        service.resolver = { CompanionCli.Resolved(launcher, version) }
        val output = CompanionOutput.getInstance(project)
        val outputStart = output.text.length
        device.shell("logcat -c")
        info("before", "${device.installed(HOST)}, ${device.installed(PINYIN)}")

        // The pack: sealed settings with a password slot, so that a real deploy asks for the password.
        val facts = CompanionPackFacts.read(pack)
        val sealed = facts?.settings
        check("pack", sealed != null && sealed.sealed && sealed.passwordSlot,
            "${Files.size(pack)} bytes, ${facts?.plugins?.size} plugins (${facts?.embeddedPlugins} embedded), settings ${sealed?.categories?.size} categories, sealed ${sealed?.sealed}, password slot ${sealed?.passwordSlot}, ${facts?.permissions} permissions, ${facts?.files} files")

        // Inspect with the official index (P9.3): exit status 0, or 20 when the index cannot be read (T165).
        val inspected = result(service.inspect(pack))
        val report = inspected.inspect
        check("inspect", inspected.status == CompanionService.Status.DONE && (inspected.exitCode == 0 || inspected.exitCode == 20) && report != null && report.structurePassed && report.problems.isEmpty(),
            "exit ${inspected.exitCode}, structure ${report?.structurePassed}, problems ${report?.problems?.map { it.code }}, warnings ${report?.warnings?.map { it.code }}, index notes ${report?.indexNotes?.size}, index error ${report?.indexError != null}")

        // A dry run (P9.4): every item planned, no password asked (T46), nothing changed.
        ui.choices = DeployChoices(pack.toString(), listOf(serial), dryRun = true, hostApk = hostApk)
        val beforeDry = device.installed(HOST) + ", " + device.installed(PINYIN)
        val dry = result(service.deploy(pack))
        val dryDevice = dry.deploy?.devices?.singleOrNull()
        check("dry-run", dry.status == CompanionService.Status.DONE && dry.exitCode == 0 && dry.deploy?.dryRun == true && dryDevice?.status == "planned" && ui.asked == 0,
            "exit ${dry.exitCode}, ${dry.deploy?.summary}, device ${dryDevice?.status}, password asked ${ui.asked}")
        check("dry-run-changes-nothing", device.installed(HOST) + ", " + device.installed(PINYIN) == beforeDry, beforeDry)
        check("devices-listed", ui.devicesSeen.any { it.serial == serial && it.isOnline }, "${ui.devicesSeen.size} devices online or not")

        // The real deploy with the password of the sealed settings.
        ui.choices = DeployChoices(pack.toString(), listOf(serial), hostApk = hostApk)
        val first = deploy("deploy", ui, device, expectAsked = 1)
        check("deploy-host", first?.host?.outcome in setOf("INSTALLED", "SKIPPED", "KEPT"), "${first?.host?.outcome}, ${device.installed(HOST)}")
        check("deploy-plugins", first != null && first.plugins.isNotEmpty() && first.plugins.all { it.outcome == "INSTALLED" || it.outcome == "SKIPPED" },
            first?.plugins?.joinToString { "${it.name.substringAfterLast('.')} ${it.outcome}" })
        check("deploy-installed", device.installed(HOST).contains("versionCode:") && device.installed(PINYIN).contains("versionCode:"), "${device.installed(HOST)}, ${device.installed(PINYIN)}")

        // Again: AutoJs6 and the plugins skipped, the settings imported again with the password, the files unchanged.
        val again = deploy("deploy-again", ui, device, expectAsked = 2)
        check("again-skipped", again?.host?.outcome in setOf("SKIPPED", "KEPT") && again != null && again.plugins.all { it.outcome == "SKIPPED" },
            "host ${again?.host?.outcome}, plugins ${again?.plugins?.joinToString { "${it.name.substringAfterLast('.')} ${it.outcome}" }}")

        // The password is in none of: the output tab, the notifications, the logs of the IDE, the logcat of the device.
        val printed = output.text.substring(outputStart)
        check("output-has-no-password", !printed.contains(password), "${printed.length} characters, ${printed.lines().count { it.startsWith("> ") }} commands")
        check("command-has-no-password", printed.lines().filter { it.startsWith("> ") }.none { it.contains(password) || it.contains("--password") }, "the password goes through AUTOJS6_COMPANION_PASSWORD only")
        val noticed = notifications.joinToString("\n") { it.title + "\n" + it.content }
        check("notifications-have-no-password", !noticed.contains(password), "${notifications.size} notifications")
        val logs = PathManager.getLogPath().let { File(it) }.walkTopDown().filter { it.isFile && it.length() < 256L * 1024 * 1024 }.toList()
        val logChars = logs.sumOf { it.readText(StandardCharsets.UTF_8).also { text -> check("log-has-no-password ${it.name}", !text.contains(password), "${text.length} characters") }.length }
        info("ide-logs", "${logs.size} files, $logChars characters searched in ${PathManager.getLogPath()}")
        val logcat = device.adb("logcat", "-d", timeoutMillis = 180_000)
        check("logcat-has-no-password", logcat.isNotEmpty() && !logcat.contains(password), "${logcat.length} characters")
    }

    /** Deploys with the choices of [ui]; checks the result and the settings of the task on the device. */
    private fun deploy(name: String, ui: E3Ui, device: Device, expectAsked: Int): DeviceReport? {
        val started = System.currentTimeMillis()
        val result = result(service.deploy(Paths.get(ui.choices!!.pack)))
        val one = result.deploy?.devices?.singleOrNull()
        check(name, result.status == CompanionService.Status.DONE && result.exitCode == 0 && one?.status == "done" && ui.asked == expectAsked,
            "exit ${result.exitCode} in ${(System.currentTimeMillis() - started) / 1000} s, ${result.deploy?.summary}, device ${one?.status}, error ${one?.error?.step}, undone ${one?.undone}, password asked ${ui.asked}")
        // The task of the unattended entry (contract v1, `status` of the latest task): the password file reached the host
        // and no sealed part stayed locked. `password` is "used" when the password opened the sealed parts and "unused"
        // when the key of the device did (a pack exported on this device), as the host's own check accepts both.
        val status = device.shell("content call --uri content://org.autojs.autojs6.companion --method status")
        val settings = Regex("\"settings\"\\s*:\\s*\\{[^}]*?\"state\"\\s*:\\s*\"(\\w+)\"").find(status)?.groupValues?.get(1)
        val used = Regex("\"password\"\\s*:\\s*\"(\\w+)\"").find(status)?.groupValues?.get(1)
        val locked = Regex("\"locked\"\\s*:\\s*\\[([^\\]]*)]").find(status)?.groupValues?.get(1)
        val passwordFile = Regex("\"passwordFile\"\\s*:\\s*(true|false)").find(status)?.groupValues?.get(1)
        check("$name-settings", settings == "DONE" && used in setOf("used", "unused") && passwordFile == "true" && locked.isNullOrBlank(),
            "settings $settings, password $used, password file $passwordFile, locked [${locked.orEmpty()}]")
        return one
    }

    private fun result(future: CompletableFuture<CompanionService.Result>): CompanionService.Result {
        val result = future.get(10, TimeUnit.MINUTES)
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
        return result
    }

    private fun required(name: String): String = System.getenv(name)?.takeIf { it.isNotBlank() } ?: throw AssertionError("$name is not set")

    private fun check(name: String, ok: Boolean, detail: Any?) {
        results += "${if (ok) "PASS" else "FAIL"} $name: ${detail ?: ""}"
    }

    private fun info(name: String, detail: String) {
        results += "INFO $name: $detail"
    }

    private class E3Ui(private val serial: String, private val password: String) : CompanionService.Ui {
        var choices: DeployChoices? = null
        var make: BuildChoices? = null
        var output: Path? = null
        var asked = 0
        var devicesSeen: List<AdbDevice> = emptyList()

        override fun choosePack(): Path? = null

        override fun chooseDevices(devices: List<AdbDevice>): List<String> {
            devicesSeen = devices
            return devices.filter { it.serial == serial }.map { it.serial }
        }

        override fun chooseDeploy(file: Path, facts: CompanionPackFacts?, report: InspectReport, serials: List<String>): DeployChoices? =
            choices?.copy(pack = file.toString(), serials = serials)

        override fun askPassword(file: Path, facts: CompanionPackFacts?): CharArray {
            asked++
            return password.toCharArray()
        }

        override fun chooseMake(catalog: List<CatalogPlugin>?): BuildChoices? = make

        override fun chooseOutput(choices: BuildChoices): Path? = output
    }

    private class Device(val serial: String) {
        private val adb = AutoJs6AdbService.getInstance().adb

        fun adb(vararg args: String, timeoutMillis: Long = 60_000): String = adb.exec("-s", serial, *args, timeoutMillis = timeoutMillis).stdout

        fun shell(command: String): String = adb("shell", command)

        /** `package:<name> versionCode:<n>`, or `<name> not installed`. */
        fun installed(name: String): String =
            shell("pm list packages --show-versioncode $name").lines().map { it.trim() }.firstOrNull { it.startsWith("package:$name ") } ?: "$name not installed"

        /** Files named [name] in the shared storage (where the files of a pack go). */
        fun find(name: String): List<String> =
            shell("find /storage/emulated/0/ -maxdepth 5 -type f -name '$name' 2>/dev/null").lines().map { it.trim() }.filter { it.isNotEmpty() }
    }

    private companion object {
        const val HOST = "org.autojs.autojs6"
        const val PINYIN = "io.github.supermonster003.autojs6.plugin.pinyin4j"
        const val ENTRY_AUTHORITY = "org.autojs.autojs6.companion"
        const val FILE_NAME = "aj6-jb-e3-make.txt"
    }
}
