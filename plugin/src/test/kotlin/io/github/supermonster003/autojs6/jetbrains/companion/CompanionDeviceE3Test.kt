package io.github.supermonster003.autojs6.jetbrains.companion

import com.intellij.notification.Notification
import com.intellij.notification.Notifications
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.progress.util.ProgressIndicatorBase
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.supermonster003.autojs6.devprotocol.adb.AdbDevice
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle.message
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6AdbService
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Future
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
 *
 * [testListMakeTwoDevicesAndSafeCancel] (P10.3 and P10.5, the command line 1.2.0): make with the plugin list (listed
 * only, then embedded), each inspected right after; a make cancelled while it runs (no pack is written); a deploy to two
 * devices with the progress of each device; a deploy cancelled while AutoJs6 installs (the step that ran is complete,
 * the later ones did not start) and the deploy again, which completes it. Runs only when
 * `AUTOJS6_TEST_COMPANION_P10_SERIAL` names two devices (comma separated; emulators are fine). The cancel runs on the
 * first, so AutoJs6 and Pinyin4j are uninstalled there first: name an emulator or a test device there. On the second,
 * a real device (not `emulator-*`) keeps its AutoJs6 (6.8.1 or later, its data stays) and gets back its state at the
 * end (Pinyin4j, the file of the pack, the two permissions of the pack); an emulator there is uninstalled like the
 * first. The devices may have different ABIs (the packs are made for all of them). Also needs `AUTOJS6_COMPANION_CLI`
 * (1.2.0 or later) and `AUTOJS6_TEST_COMPANION_HOST_APK` (AutoJs6 6.8.1 or later for the ABIs of the devices, a
 * universal one when they differ, passed as `--host-apk`). Set
 * `AUTOJS6_COMPANION_CACHE` to an empty directory, so that the cancelled make downloads (the command line reuses its
 * package store otherwise).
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
            service.testIndicator = null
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

    fun testListMakeTwoDevicesAndSafeCancel() {
        val serials = System.getenv("AUTOJS6_TEST_COMPANION_P10_SERIAL")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: return
        assertEquals("AUTOJS6_TEST_COMPANION_P10_SERIAL names two devices", 2, serials.distinct().size)
        val hostApk = required("AUTOJS6_TEST_COMPANION_HOST_APK")
        val work = Files.createTempDirectory("aj6-e3-p10")
        try {
            listMakeTwoDevicesAndCancel(serials, hostApk, work)
        } finally {
            service.testIndicator = null
            work.toFile().deleteRecursively()
            report("plugin list, progress of each device and safe cancel")
        }
        assertNoFailures()
    }

    private fun listMakeTwoDevicesAndCancel(serials: List<String>, hostApk: String, work: Path) {
        val launcher = CompanionLocator.locate(required("AUTOJS6_COMPANION_CLI"), System.getenv("AUTOJS6_COMPANION_NODE").orEmpty())
        val version = CompanionRunner.version(launcher)
        check("command-line", version >= CompanionVersion.CATALOG_AND_PROGRESS,
            "$version, plugin list ${CompanionCapabilities.pluginCatalog(version) != null}, progress ${CompanionCapabilities.progressFormat(version) != null}")
        if (version < CompanionVersion.CATALOG_AND_PROGRESS) return
        val devices = serials.map { Device(it) }
        val (a, b) = devices
        val ui = E3Ui(serials.toSet(), "")
        service.ui = ui
        service.background = false
        service.resolver = { CompanionCli.Resolved(launcher, version) }
        val output = CompanionOutput.getInstance(project)
        val abis = devices.map { it.shell("getprop ro.product.cpu.abi").trim() }
        // Fresh devices: no AutoJs6, no Pinyin4j, no file of the pack. A real device in the second place keeps its AutoJs6
        // (and its data); what the test adds there is taken back in the end (restore).
        val keepHost = !b.serial.startsWith("emulator-")
        val restoreB = if (keepHost) restorer(b) else null
        if (keepHost && !b.installed(HOST).contains("versionCode:")) {
            check("second-device-host", false, "${b.serial} is a real device without AutoJs6; install AutoJs6 6.8.1 or later there first")
            return
        }
        try {
            fresh(a)
            fresh(b, keepHost)
            info("before", devices.zip(abis).joinToString("; ") { (d, abi) -> "${d.serial}: Android ${d.shell("getprop ro.build.version.release").trim()}, abi $abi, ${d.installed(HOST)}, ${d.installed(PINYIN)}" } +
                if (keepHost) " (${b.serial} keeps its AutoJs6)" else "")
            twoDevices(serials, devices, abis.distinct(), hostApk, work, ui, output)
        } finally {
            restoreB?.let { info("restore ${b.serial}", it()) }
        }
    }

    private fun twoDevices(serials: List<String>, devices: List<Device>, abis: List<String>, hostApk: String, work: Path, ui: E3Ui, output: CompanionOutput) {
        val (a, b) = devices
        val files = Files.createDirectories(work.resolve("files"))
        Files.writeString(files.resolve(FILE_NAME), "AutoJs6 JetBrains plugin E3 (P10)\n")

        // Make with the list (P10.1 / P10.3): Pinyin4j checked in the list as the dialog does, listed only, then embedded.
        fun fromList(manifestOnly: Boolean, name: String): (MakeCatalog) -> BuildChoices? = { offered ->
            offered.catalog?.plugins?.firstOrNull { it.packageName == PINYIN }?.let { checked ->
                BuildChoices(
                    plugins = CompanionOptions.pluginsOf(listOf(checked), emptyList()),
                    manifestOnly = manifestOnly,
                    abis = abis,
                    permissions = PermissionChoice.Ids(listOf("post_notifications")),
                    filesDir = files.toString(),
                    name = name,
                )
            }
        }
        val listed = work.resolve("e3-list-listed.aj6pack")
        ui.makeFrom = fromList(manifestOnly = true, name = "e3-list-listed")
        ui.output = listed
        val made = result(service.make())
        val offer = ui.catalogSeen
        check("plugin-list", offer?.failure == null && offer?.catalog?.plugins?.any { it.packageName == PINYIN } == true,
            "${offer?.catalog?.plugins?.size} plugins, ${offer?.catalog?.retired?.size} retired names, failure ${offer?.failure}")
        checkMade("make-listed", made, listed, embedded = false)

        // A make cancelled while it runs (P10.5): the progress shows it stopping, no pack is written.
        val cancelledTarget = work.resolve("e3-list-cancelled.aj6pack")
        ui.makeFrom = fromList(manifestOnly = false, name = "e3-list-cancelled")
        ui.output = cancelledTarget
        val makeIndicator = E3Indicator()
        service.testIndicator = makeIndicator
        val outputStart = output.text.length
        val makeLaunched = launch { service.make() }
        val makeStarted = waitFor(120_000) { makeIndicator.texts2.isNotEmpty() || makeLaunched.isDone }
        makeIndicator.cancel()
        val makeCancelled = finish(makeLaunched)
        service.testIndicator = null
        val makePrinted = output.text.substring(outputStart)
        val leftovers = Files.list(work).use { list -> list.map { it.fileName.toString() }.toList() }.filter { it != "files" && it != listed.fileName.toString() }
        check("make-cancel", makeStarted && makeCancelled.status == CompanionService.Status.CANCELLED && makeCancelled.cancelRequested && makeCancelled.exitCode == 32 &&
            !Files.exists(cancelledTarget) && leftovers.isEmpty(),
            "first stage \"${makeIndicator.texts2.firstOrNull()}\", status ${makeCancelled.status}, exit ${makeCancelled.exitCode}, cancel sent ${makeCancelled.cancelRequested}, " +
                "pack written ${Files.exists(cancelledTarget)}, other files $leftovers")
        check("make-cancel-shown", makeIndicator.texts.any { it == message("companion.progress.cancelling.make", cancelledTarget.fileName.toString()) } &&
            makePrinted.contains(message("companion.cancel.requested.make")) && makePrinted.contains(message("companion.make.cancelled", cancelledTarget.fileName.toString())),
            "progress texts ${makeIndicator.texts.distinct().size}, cancel line printed ${makePrinted.contains(message("companion.cancel.requested.make"))}")
        System.getenv("AUTOJS6_COMPANION_CACHE")?.takeIf { it.isNotBlank() }?.let { cache ->
            val parts = File(cache).walkTopDown().filter { it.isFile && it.name.endsWith(".part") }.toList()
            check("make-cancel-no-partial-download", parts.isEmpty(), "${parts.size} partial downloads in the package store")
        }

        val embedded = work.resolve("e3-list-embedded.aj6pack")
        ui.makeFrom = fromList(manifestOnly = false, name = "e3-list-embedded")
        ui.output = embedded
        checkMade("make-embedded", result(service.make()), embedded, embedded = true)
        if (!Files.isRegularFile(embedded)) return

        // Deploy to both devices (P10.2 / P10.3): the devices that ended, and the stage of each device. AutoJs6 is installed
        // first and its unattended entry waited for: the command line calls the entry right after installing AutoJs6, and on
        // a slow emulator the first start of AutoJs6 outlasts the publish timeout of a content provider ("Could not find
        // provider", the device fails with "no unattended entry"; about 28 s on the API 33 emulator of 2026-11-27). That is
        // between the command line and AutoJs6, not the plugin; the cancel below still installs AutoJs6 itself.
        devices.forEach { d -> info("entry ${d.serial}", "AutoJs6 installed and its entry answered in ${hostReady(d, hostApk)} s") }
        ui.serials = serials.toSet()
        ui.choices = DeployChoices(embedded.toString(), serials, hostApk = hostApk)
        val both = E3Indicator()
        service.testIndicator = both
        val started = System.currentTimeMillis()
        val deployed = result(service.deploy(embedded))
        service.testIndicator = null
        val reports = deployed.deploy?.devices.orEmpty()
        check("deploy-two", deployed.status == CompanionService.Status.DONE && deployed.exitCode == 0 && reports.size == 2 && reports.all { it.status == "done" },
            "exit ${deployed.exitCode} in ${(System.currentTimeMillis() - started) / 1000} s, ${deployed.deploy?.summary}, " +
                reports.joinToString { "${it.serial}: ${it.status} host ${it.host?.outcome} plugins ${it.plugins.joinToString { p -> p.outcome }} error ${it.error?.step} ${it.error?.message}" })
        val ended = (0..2).map { message("companion.progress.devices", it, 2) }
        check("progress-devices-ended", containsInOrder(both.texts, ended) && containsInOrder(both.fractions.distinct(), listOf(0.0, 0.5, 1.0)) && !both.isIndeterminate,
            "texts ${both.texts.distinct()}, fractions ${both.fractions.distinct()}")
        for (d in devices) {
            val stages = both.texts2.filter { it.startsWith("${d.serial}: ") }.map { it.removePrefix("${d.serial}: ") }.distinct()
            check("progress-stages ${d.serial}", stages.any { it.startsWith(prefixOf("companion.progress.installing")) } &&
                stages.any { it.startsWith(prefixOf("companion.progress.sending")) || it.startsWith(prefixOf("companion.progress.applying")) } &&
                stages.lastOrNull() == message("companion.progress.done"),
                stages.joinToString(" | "))
            check("deploy-two-installed ${d.serial}", d.installed(HOST).contains("versionCode:") && d.installed(PINYIN).contains("versionCode:") && d.find(FILE_NAME).isNotEmpty(),
                "${d.installed(HOST)}, ${d.installed(PINYIN)}, file ${d.find(FILE_NAME).firstOrNull()?.removePrefix("/storage/emulated/0/") ?: "not found"}")
        }
        val switches = both.texts2.map { it.substringBefore(": ") }.filter { it in serials }.zipWithNext().count { (x, y) -> x != y }
        info("progress-interleaved", "the stage line switched between the devices $switches times (${both.texts2.size} stage lines)")

        // Deploy cancelled on the first device while AutoJs6 installs (P10.5): the install that ran is complete, the plugin, the
        // permission and the files are not there; the deploy again completes it. The second device is not touched (its state
        // is compared with the one before, so a failure of the deploy above on it does not count here).
        val otherBefore = snapshot(b)
        fresh(a)
        ui.serials = setOf(a.serial)
        ui.choices = DeployChoices(embedded.toString(), listOf(a.serial), hostApk = hostApk)
        val cancelIndicator = E3Indicator()
        service.testIndicator = cancelIndicator
        val deployStart = output.text.length
        val launched = launch { service.deploy(embedded) }
        val installing = waitFor(180_000) { launched.isDone || cancelIndicator.texts2.any { it.startsWith("${a.serial}: ${prefixOf("companion.progress.installing")}") } }
        cancelIndicator.cancel()
        val cancelled = finish(launched)
        service.testIndicator = null
        val one = cancelled.deploy?.devices?.singleOrNull()
        val deployPrinted = output.text.substring(deployStart)
        check("deploy-cancel", installing && cancelled.status == CompanionService.Status.CANCELLED && cancelled.cancelRequested && cancelled.exitCode == 32 &&
            one?.status == "cancelled" && cancelled.deploy?.summary?.cancelled == 1,
            "stage at cancel \"${cancelIndicator.texts2.lastOrNull { it.contains(prefixOf("companion.progress.installing")) }}\", status ${cancelled.status}, exit ${cancelled.exitCode}, " +
                "device ${one?.status}, host ${one?.host?.outcome}, plugins ${one?.plugins?.joinToString { it.outcome }}, undone ${one?.undone}, ${cancelled.deploy?.summary}")
        check("deploy-cancel-shown", cancelIndicator.texts.any { it == message("companion.progress.cancelling.deploy", embedded.fileName.toString()) } &&
            cancelIndicator.texts2.contains("${a.serial}: ${message("companion.progress.cancelled")}") &&
            deployPrinted.contains(message("companion.cancel.requested.deploy")) && deployPrinted.contains(message("companion.deploy.cancelled.title")),
            "texts ${cancelIndicator.texts.distinct()}, last stage ${cancelIndicator.texts2.lastOrNull()}")
        // Nothing half done: AutoJs6 installed completely (its step had started), what the report left undone is not on the device.
        val hostAfter = a.installed(HOST)
        val pinyinAfter = a.installed(PINYIN)
        val fileAfter = a.find(FILE_NAME)
        val hostReported = one?.host?.outcome == "INSTALLED"
        val pinyinReported = one?.plugins?.any { it.outcome == "INSTALLED" } == true
        check("deploy-cancel-no-half-state", hostReported == hostAfter.contains("versionCode:") && pinyinReported == pinyinAfter.contains("versionCode:") &&
            hostReported && (one?.undone?.isNotEmpty() == true) && (pinyinReported || fileAfter.isEmpty()) && a.shell("pm path $HOST").trim().startsWith("package:"),
            "$hostAfter, $pinyinAfter, file ${fileAfter.firstOrNull()?.removePrefix("/storage/emulated/0/") ?: "not there"}, task ${taskState(a)}")
        val otherAfter = snapshot(b)
        check("deploy-cancel-other-device-untouched", otherAfter == otherBefore, "${b.serial}: $otherAfter" + if (otherAfter == otherBefore) "" else " (before: $otherBefore)")

        // The deploy again (after the entry of the AutoJs6 installed by the cancelled deploy answers, see above).
        info("entry ${a.serial}", "the entry of the AutoJs6 installed before the cancel answered in ${hostReady(a, hostApk)} s")
        val again = result(service.deploy(embedded))
        val second = again.deploy?.devices?.singleOrNull()
        check("deploy-after-cancel", again.status == CompanionService.Status.DONE && again.exitCode == 0 && second?.status == "done" && !again.cancelRequested &&
            a.installed(HOST).contains("versionCode:") && a.installed(PINYIN).contains("versionCode:") && a.find(FILE_NAME).isNotEmpty(),
            "exit ${again.exitCode}, device ${second?.status}, error ${second?.error?.step} ${second?.error?.message}, host ${second?.host?.outcome}, plugins ${second?.plugins?.joinToString { "${it.name.substringAfterLast('.')} ${it.outcome}" }}, " +
                "grants ${second?.grants?.joinToString { "${it.name} ${it.outcome}" }}, file ${a.find(FILE_NAME).isNotEmpty()}")
        devices.forEach { d -> d.find(FILE_NAME).forEach { d.shell("rm -f '$it'") } }
    }

    private fun checkMade(name: String, made: CompanionService.Result, target: Path, embedded: Boolean) {
        val build = made.build
        val inspect = made.inspect
        check(name, made.status == CompanionService.Status.DONE && made.exitCode == 0 && build != null && Files.isRegularFile(target) &&
            build.plugins.any { it.packageName == PINYIN && it.embedded == embedded } && build.permissions == 1 && build.files == 1,
            "exit ${made.exitCode}, ${build?.bytes} bytes, plugins ${build?.plugins?.map { "${it.packageName.substringAfterLast('.')} ${it.versionCode} embedded ${it.embedded}" }}, " +
                "permissions ${build?.permissions}, files ${build?.files}")
        check("$name-then-inspect", inspect != null && inspect.structurePassed && inspect.problems.isEmpty(),
            "structure ${inspect?.structurePassed}, problems ${inspect?.problems?.map { it.code }}, warnings ${inspect?.warnings?.map { it.code }}, index error ${inspect?.indexError != null}")
    }

    /** No AutoJs6 (unless [keepHost]), no Pinyin4j and no file of the test packs on [device]. */
    private fun fresh(device: Device, keepHost: Boolean = false) {
        device.shell("pm uninstall $PINYIN")
        if (!keepHost) device.shell("pm uninstall $HOST")
        device.find(FILE_NAME).forEach { device.shell("rm -f '$it'") }
    }

    /**
     * Records what the deploys change on a real [device] that keeps its AutoJs6: Pinyin4j, the file of the packs, the
     * notification permission and all files access of AutoJs6. The function returned puts them back and tells what it did.
     */
    private fun restorer(device: Device): () -> String {
        val pinyin = device.installed(PINYIN).contains("versionCode:")
        val notifications = device.shell("dumpsys package $HOST").lineSequence().any { it.contains("android.permission.POST_NOTIFICATIONS: granted=true") }
        val allFiles = device.shell("appops get $HOST MANAGE_EXTERNAL_STORAGE").lineSequence().firstOrNull { it.startsWith("MANAGE_EXTERNAL_STORAGE:") }
            ?.substringAfter(':')?.substringBefore(';')?.trim()
        return {
            val done = mutableListOf<String>()
            device.find(FILE_NAME).forEach { device.shell("rm -f '$it'"); done += "removed ${it.removePrefix("/storage/emulated/0/")}" }
            if (!pinyin && device.installed(PINYIN).contains("versionCode:")) { device.shell("pm uninstall $PINYIN"); done += "uninstalled Pinyin4j" }
            val grantedNow = device.shell("dumpsys package $HOST").lineSequence().any { it.contains("android.permission.POST_NOTIFICATIONS: granted=true") }
            if (!notifications && grantedNow) { device.shell("pm revoke $HOST android.permission.POST_NOTIFICATIONS"); done += "revoked the notification permission" }
            val allFilesNow = device.shell("appops get $HOST MANAGE_EXTERNAL_STORAGE").lineSequence().firstOrNull { it.startsWith("MANAGE_EXTERNAL_STORAGE:") }
                ?.substringAfter(':')?.substringBefore(';')?.trim()
            if (allFiles != null && allFilesNow != allFiles) { device.shell("appops set $HOST MANAGE_EXTERNAL_STORAGE $allFiles"); done += "all files access back to $allFiles" }
            "Pinyin4j before ${if (pinyin) "installed" else "not installed"}, notifications granted before $notifications, all files access before $allFiles; " +
                done.ifEmpty { listOf("nothing to put back") }.joinToString()
        }
    }

    /** AutoJs6, Pinyin4j and the file of the test packs on [device], to compare before and after. */
    private fun snapshot(device: Device): String =
        "${device.installed(HOST)}, ${device.installed(PINYIN)}, file ${device.find(FILE_NAME).firstOrNull()?.removePrefix("/storage/emulated/0/") ?: "not there"}"

    /** Installs [hostApk] when AutoJs6 is missing, then waits until its unattended entry answers; the seconds waited. */
    private fun hostReady(device: Device, hostApk: String): Long {
        if (!device.installed(HOST).contains("versionCode:")) device.adb("install", "-r", hostApk, timeoutMillis = 300_000)
        val started = System.currentTimeMillis()
        while (!device.shell("content call --uri content://$ENTRY_AUTHORITY --method status").contains("\"contract\"")) {
            if (System.currentTimeMillis() - started > 180_000) break
            Thread.sleep(2_000)
        }
        return (System.currentTimeMillis() - started) / 1000
    }

    /** The state of the latest task of the unattended entry, or `none` (contract v1, `status`). */
    private fun taskState(device: Device): String {
        val status = device.shell("content call --uri content://$ENTRY_AUTHORITY --method status")
        return Regex("\"state\"\\s*:\\s*\"(\\w+)\"").find(status)?.groupValues?.get(1) ?: "none"
    }

    /** The text of [key] before its first placeholder. */
    private fun prefixOf(key: String): String = message(key, "@@", "@@").substringBefore("@@")

    private fun <T> containsInOrder(items: List<T>, expected: List<T>): Boolean {
        var at = 0
        for (item in items) if (at < expected.size && item == expected[at]) at++
        return at == expected.size
    }

    private fun launch(flow: () -> CompletableFuture<CompanionService.Result>): Future<CompletableFuture<CompanionService.Result>> =
        ApplicationManager.getApplication().executeOnPooledThread<CompletableFuture<CompanionService.Result>> { flow() }

    private fun finish(launched: Future<CompletableFuture<CompanionService.Result>>): CompanionService.Result {
        if (!waitFor(10 * 60_000L) { launched.isDone && launched.get().isDone }) throw AssertionError("the task did not end in 10 minutes")
        return result(launched.get())
    }

    /** Waits on the EDT (the flows ask their questions there) until [condition] holds; false after [timeoutMillis]. */
    private fun waitFor(timeoutMillis: Long, condition: () -> Boolean): Boolean {
        val until = System.currentTimeMillis() + timeoutMillis
        while (!condition()) {
            if (System.currentTimeMillis() > until) return false
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
            Thread.sleep(20)
        }
        return true
    }

    private class E3Indicator : ProgressIndicatorBase() {
        val texts: MutableList<String> = CopyOnWriteArrayList()
        val texts2: MutableList<String> = CopyOnWriteArrayList()
        val fractions: MutableList<Double> = CopyOnWriteArrayList()

        override fun setText(text: String?) {
            super.setText(text)
            text?.let { texts += it }
        }

        override fun setText2(text: String?) {
            super.setText2(text)
            text?.let { texts2 += it }
        }

        override fun setFraction(fraction: Double) {
            super.setFraction(fraction)
            fractions += fraction
        }
    }

    private fun makeAndOldHost(serial: String, upgrade: String?, work: Path) {
        val launcher = CompanionLocator.locate(required("AUTOJS6_COMPANION_CLI"), System.getenv("AUTOJS6_COMPANION_NODE").orEmpty())
        val version = CompanionRunner.version(launcher)
        check("command-line", version >= CompanionVersion.MINIMUM, "$version, plugin list ${CompanionCapabilities.pluginCatalog(version) != null}")
        val device = Device(serial)
        val ui = E3Ui(setOf(serial), "")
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
        val ui = E3Ui(setOf(serial), password)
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

    private class E3Ui(var serials: Set<String>, private val password: String) : CompanionService.Ui {
        var choices: DeployChoices? = null
        var make: BuildChoices? = null

        /** Makes the choices from what "Make" offers (the plugin list of the command line 1.2.0); before [make]. */
        var makeFrom: ((MakeCatalog) -> BuildChoices?)? = null
        var catalogSeen: MakeCatalog? = null
        var output: Path? = null
        var asked = 0
        var devicesSeen: List<AdbDevice> = emptyList()

        override fun choosePack(): Path? = null

        override fun chooseDevices(devices: List<AdbDevice>): List<String> {
            devicesSeen = devices
            return devices.filter { it.serial in serials }.map { it.serial }
        }

        override fun chooseDeploy(file: Path, facts: CompanionPackFacts?, report: InspectReport, serials: List<String>): DeployChoices? =
            choices?.copy(pack = file.toString(), serials = serials)

        override fun askPassword(file: Path, facts: CompanionPackFacts?): CharArray {
            asked++
            return password.toCharArray()
        }

        override fun chooseMake(catalog: MakeCatalog): BuildChoices? {
            catalogSeen = catalog
            return makeFrom?.invoke(catalog) ?: make
        }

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
