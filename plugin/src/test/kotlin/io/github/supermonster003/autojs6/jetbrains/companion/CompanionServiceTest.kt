package io.github.supermonster003.autojs6.jetbrains.companion

import com.intellij.notification.Notification
import com.intellij.notification.NotificationType
import com.intellij.notification.Notifications
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.progress.util.ProgressIndicatorBase
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.util.text.StringUtil
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.xmlb.XmlSerializer
import com.intellij.openapi.util.JDOMUtil
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6AdbService
import io.github.supermonster003.autojs6.devprotocol.adb.AdbDevice
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle.message
import io.github.supermonster003.autojs6.jetbrains.settings.AutoJs6Settings
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * P9.1 - P9.6 and P10.1 / P10.2 / P10.5 in the IDE with the fake command line (T168): the runner (arguments, stderr
 * lines, password variable, version check), the flows of Inspect, Deploy to Devices and Make, one task at a time and
 * cancelling (T47, P9.6), the plugin list, the progress by device and the safe cancel of the command line 1.2.0, and
 * that the password of sealed settings (T46) reaches only the environment of the child process.
 */
class CompanionServiceTest : BasePlatformTestCase() {

    private lateinit var root: Path
    private lateinit var cli: FakeCli
    private lateinit var service: CompanionService
    private lateinit var ui: FakeUi
    private val notifications: MutableList<Notification> = CopyOnWriteArrayList()
    private var outputStart = 0

    override fun setUp() {
        super.setUp()
        root = Files.createTempDirectory("aj6-companion-test")
        cli = FakeCli(Files.createDirectories(root.resolve("cli")))
        ui = FakeUi()
        service = CompanionService.getInstance(project)
        service.ui = ui
        service.background = false
        service.testIndicator = null
        service.resolver = { cli.resolved() }
        service.adbPath = { ADB }
        service.listDevices = { listOf(AdbDevice("emulator-5554", "device", model = "sdk_gphone64_x86_64"), AdbDevice("offline-1", "offline")) }
        // The light project and its output tab live across the tests: each test reads only what it printed.
        outputStart = CompanionOutput.getInstance(project).text.length
        // Notifications of a project go out on the project's bus.
        project.messageBus.connect(testRootDisposable).subscribe(Notifications.TOPIC, object : Notifications {
            override fun notify(notification: Notification) {
                notifications += notification
            }
        })
    }

    override fun tearDown() {
        try {
            CompanionCli.getInstance().end()
            service.ui = CompanionDialogs(project)
            service.background = true
            service.testIndicator = null
            service.resolver = { CompanionCli.getInstance().resolve() }
            service.adbPath = { CompanionCli.getInstance().adbPath() }
            service.listDevices = { AutoJs6AdbService.getInstance().adb.listDevices() }
            FileUtil.delete(root)
        } catch (e: Throwable) {
            addSuppressedException(e)
        } finally {
            super.tearDown()
        }
    }

    /** The questions of the flows, answered by the test. */
    private class FakeUi : CompanionService.Ui {
        var pack: Path? = null
        var devicesSeen: List<AdbDevice>? = null
        var serials: (List<AdbDevice>) -> List<String>? = { devices -> devices.map { it.serial } }
        var choices: (Path, List<String>) -> DeployChoices? = { file, serials -> DeployChoices(file.toString(), serials) }
        var password: CharArray? = null
        var passwordAsked = 0
        var catalogSeen: MakeCatalog? = null
        var makeAsked = 0
        var make: BuildChoices? = null
        var output: Path? = null

        override fun choosePack(): Path? = pack

        override fun chooseDevices(devices: List<AdbDevice>): List<String>? {
            devicesSeen = devices
            return serials(devices)
        }

        override fun chooseDeploy(file: Path, facts: CompanionPackFacts?, report: InspectReport, serials: List<String>): DeployChoices? = choices(file, serials)

        override fun askPassword(file: Path, facts: CompanionPackFacts?): CharArray? {
            passwordAsked++
            return password
        }

        override fun chooseMake(catalog: MakeCatalog): BuildChoices? {
            makeAsked++
            catalogSeen = catalog
            return make
        }

        override fun chooseOutput(choices: BuildChoices): Path? = output
    }

    private fun result(future: java.util.concurrent.CompletableFuture<CompanionService.Result>): CompanionService.Result {
        val result = future.get(120, TimeUnit.SECONDS)
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
        return result
    }

    private val output: String get() = CompanionOutput.getInstance(project).text.substring(outputStart)

    private fun pack(name: String = "lab.aj6pack", sealed: Boolean = false): Path = CompanionSamples.pack(root.resolve(name), sealed = sealed)

    /* Runner and version (P9.1). */

    fun testRunnerReadsStdoutStderrAndTheExitStatus() {
        val wide = "caf" + 0xE9.toChar()
        cli.respond("inspect", stdout = "{\"pack\": \"$wide\"}", exit = 1, stderr = listOf("checking pack", "index: $wide"))
        val lines = ArrayList<String>()
        val run = CompanionRunner.start(cli.launcher, listOf("inspect", "a b.aj6pack", "--json"), null) { synchronized(lines) { lines += it } }.result.get(60, TimeUnit.SECONDS)
        assertEquals(1, run.exitCode)
        assertEquals(CompanionExit.CHECK_FAILED, run.exit)
        assertEquals("{\"pack\": \"$wide\"}", run.stdout)
        assertEquals(listOf("checking pack", "index: $wide"), run.stderr)
        assertEquals(run.stderr, synchronized(lines) { lines.toList() })
        val call = cli.calls.single()
        assertEquals(listOf("inspect", "a b.aj6pack", "--json"), call.args)
        assertNull(call.passwordSha256)
    }

    /** T46: the password goes into the environment variable only, never into the arguments; empty means none. */
    fun testRunnerPassesThePasswordOnlyInTheEnvironment() {
        cli.respond("deploy", stdout = "{}")
        val password = "pw-" + "test-1"
        CompanionRunner.start(cli.launcher, listOf("deploy", "x"), password.toCharArray()).result.get(60, TimeUnit.SECONDS)
        CompanionRunner.start(cli.launcher, listOf("deploy", "y"), CharArray(0)).result.get(60, TimeUnit.SECONDS)
        val (withPassword, empty) = cli.calls
        assertEquals(FakeCli.sha256(password), withPassword.passwordSha256)
        assertFalse(withPassword.args.any { password in it })
        assertNull(empty.passwordSha256)
        val line = CompanionRunner.commandLine(cli.launcher, listOf("inspect"))
        assertEquals("1", line.environment["NO_COLOR"])
        assertFalse(line.environment.keys.any { it.equals(CompanionRunner.PASSWORD_ENV, ignoreCase = true) })
    }

    /**
     * T46: `GeneralCommandLine.createProcess()` writes the environment of every process it starts to the debug log, which
     * the test framework dumps on failure and users turn on in idea.log; the password reaches the child but not that log.
     */
    fun testPasswordIsNotInTheDebugLogOfTheProcessStart() {
        cli.respond("deploy", stdout = "{}")
        val password = "pw-" + "log-2"
        val log = CommandLineDebugLog()
        log.use { CompanionRunner.start(cli.launcher, listOf("deploy", "x"), password.toCharArray()).result.get(60, TimeUnit.SECONDS) }
        assertEquals(FakeCli.sha256(password), cli.calls.single().passwordSha256)
        assertTrue("the debug log of the process start was not captured: ${log.records.size} records", log.capturedAStart)
        assertFalse(log.records.any { password in it })
    }

    fun testVersionCheck() {
        assertEquals(CompanionVersion(1, 1, 0), CompanionRunner.version(cli.launcher))
        cli.respond("version", stdout = "1.0.9\n")
        val old = org.junit.Assert.assertThrows(CompanionUnavailable::class.java) { CompanionRunner.version(cli.launcher) }
        assertEquals(CompanionProblem.TOO_OLD, old.problem)
        assertEquals("1.0.9", old.detail)
        cli.respond("version", stdout = "unknown option\n")
        assertEquals(CompanionProblem.NO_VERSION, org.junit.Assert.assertThrows(CompanionUnavailable::class.java) { CompanionRunner.version(cli.launcher) }.problem)
        cli.respond("version", stdout = "1.1.0\n", exit = 2)
        assertEquals(CompanionProblem.NO_VERSION, org.junit.Assert.assertThrows(CompanionUnavailable::class.java) { CompanionRunner.version(cli.launcher) }.problem)
        val missing = CompanionLauncher(listOf(root.resolve("no-such-program.exe").toString()), CompanionSource.SETTINGS)
        assertEquals(CompanionProblem.START_FAILED, org.junit.Assert.assertThrows(CompanionUnavailable::class.java) { CompanionRunner.version(missing) }.problem)
    }

    /** Every key the code builds from names (exit statuses, permissions, problems, device statuses) is in both bundles. */
    fun testComputedBundleKeys() {
        val keys = CompanionExit.values().map { it.messageKey } +
            CompanionOptions.PERMISSION_IDS.map { "companion.permission.$it" } +
            BuildProblem.values().map { it.messageKey } +
            listOf("done", "incomplete", "failed", "planned", "cancelled", "other").map { "companion.device.status.$it" } +
            StageKind.values().map { it.key }
        for (name in listOf("AutoJs6Bundle.properties", "AutoJs6Bundle_zh_CN.properties")) {
            val properties = Properties()
            javaClass.getResourceAsStream("/messages/$name")!!.use { properties.load(it.reader(Charsets.UTF_8)) }
            keys.forEach { assertTrue("$it in $name", properties.containsKey(it)) }
        }
        assertEquals(message("companion.permission.usage_stats"), CompanionMessages.permissionLabel("usage_stats"))
        assertEquals("future_permission", CompanionMessages.permissionLabel("future_permission"))
        assertTrue(CompanionMessages.exit(31).contains("31"))
    }

    /* Inspect (P9.3). */

    fun testInspectShowsTheReportAndNotifies() {
        cli.respond("inspect", stdout = CompanionSamples.inspectWithIndex, stderr = listOf("reading the official index"))
        val file = pack()
        val result = result(service.inspect(file))
        assertEquals(CompanionService.Status.DONE, result.status)
        assertEquals(0, result.exitCode)
        assertEquals(listOf("inspect", file.toString(), "--index", "--json"), cli.calls.single().args)
        val text = output
        assertTrue(text, text.contains("> autojs6-companion inspect"))
        assertTrue(text, text.contains("reading the official index"))
        assertTrue(text, text.contains(message("companion.inspect.pack", "Phones of the lab", "valid-full.aj6pack")))
        assertTrue(text, text.contains(message("companion.inspect.plugin.latest", "1.4.0", 41)))
        assertTrue(text, text.contains(message("companion.inspect.plugin.replacement", "io.github.supermonster003.autojs6.plugin.ace")))
        assertTrue(text, text.contains(message("companion.inspect.result.pass")))
        assertEquals(NotificationType.INFORMATION, notifications.single().type)
        assertFalse("slot released", CompanionCli.getInstance().isBusy)
    }

    /** T165: exit status 20 (official index not reachable) still shows the report, with a warning. */
    fun testInspectWithoutTheIndex() {
        cli.respond("inspect", stdout = CompanionSamples.inspectIndexError, exit = 20)
        val result = result(service.inspect(pack()))
        assertEquals(CompanionService.Status.DONE, result.status)
        assertNotNull(result.inspect!!.indexError)
        assertTrue(output.contains(message("companion.inspect.index.error", result.inspect!!.indexError!!)))
        val notification = notifications.single()
        assertEquals(NotificationType.WARNING, notification.type)
        assertTrue(notification.content.contains(message("companion.notify.inspect.index")))
    }

    fun testInspectOfAPackWithProblems() {
        cli.respond("inspect", stdout = CompanionSamples.inspectFail, exit = 1)
        val result = result(service.inspect(pack()))
        assertEquals(CompanionService.Status.DONE, result.status)
        assertTrue(output.contains("BAD_ENTRY_NAME"))
        assertTrue(output.contains(message("companion.inspect.result.fail")))
        assertEquals(NotificationType.ERROR, notifications.single().type)
    }

    fun testInspectThatWritesNoReport() {
        cli.respond("inspect", stdout = null, exit = 3, stderr = listOf("error: cannot read lab.aj6pack"))
        val result = result(service.inspect(pack()))
        assertEquals(CompanionService.Status.FAILED, result.status)
        assertEquals(3, result.exitCode)
        assertTrue(output.contains("error: cannot read lab.aj6pack"))
        assertTrue(output.contains(CompanionMessages.exit(3)))
        assertEquals(NotificationType.ERROR, notifications.single().type)
    }

    fun testMissingCommandLine() {
        service.resolver = { throw CompanionUnavailable(CompanionProblem.TOO_OLD, "1.0.0") }
        val result = result(service.inspect(pack()))
        assertEquals(CompanionService.Status.UNAVAILABLE, result.status)
        assertTrue(cli.calls.isEmpty())
        val notification = notifications.single()
        assertEquals(NotificationType.ERROR, notification.type)
        assertTrue(notification.content.contains("1.0.0"))
        assertFalse(CompanionCli.getInstance().isBusy)
    }

    /* Deploy (P9.4). */

    private fun deployResponses(deploy: String, exit: Int = 0) {
        cli.respond("inspect", stdout = CompanionSamples.inspectPass)
        cli.respond("deploy", stdout = deploy, exit = exit, stderr = listOf("emulator-5554: installing plugins"))
    }

    fun testDeployChecksThePackThenDeploys() {
        deployResponses(CompanionSamples.deployDone)
        val file = pack()
        val result = result(service.deploy(file))
        assertEquals(CompanionService.Status.DONE, result.status)
        val (inspect, deploy) = cli.calls
        assertEquals(listOf("inspect", file.toString(), "--json"), inspect.args)
        assertEquals(listOf("deploy", file.toString(), "-s", "emulator-5554", "--adb", ADB, "--json"), deploy.args)
        // Only online devices are offered.
        assertEquals(listOf("emulator-5554"), ui.devicesSeen!!.map { it.serial })
        assertEquals(0, ui.passwordAsked)
        val text = output
        assertTrue(text, text.contains("emulator-5554: installing plugins"))
        assertTrue(text, text.contains("AutoJs6: KEPT"))
        assertTrue(text, text.contains(message("companion.permission.accessibility_service") + ": ON_DEVICE (Turn it on in the permission wizard)"))
        assertTrue(text, text.contains("note of emulator-5554"))
        assertEquals(NotificationType.INFORMATION, notifications.single().type)
    }

    /** P9.4: a pack that does not pass stops at its summary; nothing is deployed. */
    fun testDeployStopsWhenTheCheckFails() {
        cli.respond("inspect", stdout = CompanionSamples.inspectFail, exit = 1)
        val result = result(service.deploy(pack()))
        assertEquals(CompanionService.Status.FAILED, result.status)
        assertEquals(listOf("inspect"), cli.calls.map { it.key })
        assertNull(ui.devicesSeen)
        assertEquals(NotificationType.ERROR, notifications.single().type)
    }

    fun testDeployNeedsAdbAndADevice() {
        service.adbPath = { null }
        assertEquals(CompanionService.Status.NO_ADB, result(service.deploy(pack())).status)
        service.adbPath = { ADB }
        service.listDevices = { listOf(AdbDevice("x", "unauthorized")) }
        cli.respond("inspect", stdout = CompanionSamples.inspectPass)
        assertEquals(CompanionService.Status.NO_DEVICE, result(service.deploy(pack())).status)
        ui.serials = { null }
        service.listDevices = { listOf(AdbDevice("emulator-5554", "device")) }
        assertEquals(CompanionService.Status.CANCELLED, result(service.deploy(pack())).status)
        ui.pack = null
        assertEquals(CompanionService.Status.CANCELLED, result(service.deploy(null)).status)
        assertFalse(cli.calls.any { it.key == "deploy" })
        assertFalse(CompanionCli.getInstance().isBusy)
    }

    /** T46: a real deploy of sealed settings asks the password; it reaches only the child's environment and is zeroed. */
    fun testPasswordOfSealedSettings() {
        deployResponses(CompanionSamples.deployDone)
        val password = "lab-" + "secret-42"
        val typed = password.toCharArray()
        ui.password = typed
        val result = result(service.deploy(pack(sealed = true)))
        assertEquals(CompanionService.Status.DONE, result.status)
        assertEquals(1, ui.passwordAsked)
        assertTrue("password zeroed", typed.all { it.code == 0 })
        val (inspect, deploy) = cli.calls
        assertNull(inspect.passwordSha256)
        assertEquals(FakeCli.sha256(password), deploy.passwordSha256)
        assertFalse(cli.calls.flatMap { it.args }.any { password in it })
        assertFalse(output.contains(password))
        assertFalse(notifications.any { password in it.content })
        val settings = JDOMUtil.write(XmlSerializer.serialize(AutoJs6Settings.getInstance().state))
        assertFalse(settings.contains(password))
    }

    /** T46: a dry run never asks the password or passes one; an empty password deploys without the sealed part. */
    fun testDryRunAndEmptyPassword() {
        deployResponses(CompanionSamples.deployDry)
        ui.choices = { file, serials -> DeployChoices(file.toString(), serials, dryRun = true) }
        val dry = result(service.deploy(pack(sealed = true)))
        assertEquals(CompanionService.Status.DONE, dry.status)
        assertTrue(dry.deploy!!.dryRun)
        assertEquals(0, ui.passwordAsked)
        assertTrue("--dry-run" in cli.calls.last().args)
        assertNull(cli.calls.last().passwordSha256)
        assertTrue(output.contains(message("companion.deploy.summary.dry", 1, 1, 0)))

        deployResponses(CompanionSamples.deployDone)
        ui.choices = { file, serials -> DeployChoices(file.toString(), serials) }
        ui.password = CharArray(0)
        assertEquals(CompanionService.Status.DONE, result(service.deploy(pack(sealed = true))).status)
        assertEquals(1, ui.passwordAsked)
        assertNull(cli.calls.last().passwordSha256)

        // Cancelling the password dialog cancels the deploy.
        ui.password = null
        val before = cli.calls.size
        assertEquals(CompanionService.Status.CANCELLED, result(service.deploy(pack(sealed = true))).status)
        assertEquals(listOf("inspect"), cli.calls.drop(before).map { it.key })
        assertFalse(CompanionCli.getInstance().isBusy)
    }

    /** Exit status 30: the report shows each device, the step, the hint and the upgrade hint for AutoJs6 before 6.8.1 (T166). */
    fun testDeployWithAFailedDevice() {
        deployResponses(CompanionSamples.deployFailed, exit = 30)
        val result = result(service.deploy(pack()))
        assertEquals(CompanionService.Status.DONE, result.status)
        assertEquals(30, result.exitCode)
        assertEquals(1, result.deploy!!.summary.failed)
        val text = output
        assertTrue(text, text.contains(message("companion.deploy.error", "host", "AutoJs6 6.8.0 cannot import companion packs")))
        assertTrue(text, text.contains(message("companion.deploy.hint", "Update AutoJs6 to 6.8.1 or later")))
        assertTrue(text, text.contains(message("companion.deploy.host.upgrade")))
        assertTrue(text, text.contains(message("companion.deploy.summary", 2, 1, 0, 1, "23.5")))
        assertEquals(NotificationType.ERROR, notifications.single().type)
    }

    /** Exit status 31: items left undone. */
    fun testDeployIncomplete() {
        deployResponses(CompanionSamples.deployIncomplete, exit = 31)
        val result = result(service.deploy(pack()))
        assertEquals(CompanionService.Status.DONE, result.status)
        assertTrue(output.contains(message("companion.deploy.undone", "permission usage_stats, file a.js")))
        assertEquals(NotificationType.WARNING, notifications.single().type)
    }

    /** F15: the settings and files the device reported are in the summary, like the command line's own summary. */
    fun testDeployShowsSettingsAndFiles() {
        deployResponses(CompanionSamples.deploySealed)
        result(service.deploy(pack()))
        val text = output
        val settings = listOf(
            message("companion.deploy.settings.result", "DONE", 3, 1),
            message("companion.deploy.settings.left.out", "developer, credentials, mcp.server"),
            message("companion.deploy.settings.not.in.pack", "wizards"),
            message("companion.deploy.settings.password.none"),
            message("companion.deploy.settings.undo"),
        ).joinToString("; ")
        assertTrue(text, text.contains(settings))
        assertTrue(text, text.contains(message("companion.deploy.files.result", "WRITTEN 1, OVERWRITTEN 1") + message("companion.deploy.files.trashed", 1)))
    }

    /** Statuses without a report (12 unauthorized ...) show the explanation of the exit status. */
    fun testDeployWithoutAReport() {
        deployResponses("", exit = 12)
        val result = result(service.deploy(pack()))
        assertEquals(CompanionService.Status.FAILED, result.status)
        assertEquals(12, result.exitCode)
        assertTrue(output.contains(CompanionMessages.exit(12)))
        assertTrue(notifications.single().content.contains("12"))
    }

    /* One task at a time and cancelling (T47, P9.6). */

    fun testOneTaskAtATime() {
        assertTrue(CompanionCli.getInstance().tryBegin())
        val result = result(service.inspect(pack()))
        assertEquals(CompanionService.Status.BUSY, result.status)
        assertTrue(cli.calls.isEmpty())
        assertEquals(NotificationType.WARNING, notifications.single().type)
        CompanionCli.getInstance().end()
    }

    /**
     * P9.6 on the command line 1.1.0: cancelling only stops waiting. The command line runs to its end, its result is still
     * shown, and the slot stays taken until then, so a second task is refused meanwhile.
     */
    fun testCancellingStopsWaitingOnly() {
        cli.respond("inspect", stdout = CompanionSamples.inspectPass)
        cli.hold("inspect")
        val indicator = ProgressIndicatorBase()
        service.testIndicator = indicator
        val file = pack()
        val launched = ApplicationManager.getApplication().executeOnPooledThread<java.util.concurrent.CompletableFuture<CompanionService.Result>> { service.inspect(file) }
        cli.awaitStarted("inspect")
        assertTrue(indicator.isIndeterminate)
        indicator.cancel()
        val done = launched.get(60, TimeUnit.SECONDS)
        assertFalse("still running", done.isDone)
        assertTrue(CompanionCli.getInstance().isBusy)
        assertTrue(output.contains(message("companion.cancel.note")))
        service.testIndicator = null
        assertEquals(CompanionService.Status.BUSY, service.make().get(10, TimeUnit.SECONDS).status)
        assertEquals(0, ui.makeAsked)

        cli.release("inspect")
        val result = result(done)
        assertEquals(CompanionService.Status.DONE, result.status)
        assertTrue(result.detached)
        assertNotNull(result.inspect)
        assertTrue(output.contains(message("companion.inspect.result.pass")))
        assertFalse(CompanionCli.getInstance().isBusy)
    }

    /* Make (P9.5 on the command line 1.1.0). */

    fun testMakeWithPluginNamesTypedByHand() {
        val made = pack("made.aj6pack")
        cli.respond("build", stdout = CompanionSamples.build(root.resolve("out/new.aj6pack").toString()), stderr = listOf("downloading pinyin4j"), pack = made)
        cli.respond("inspect", stdout = CompanionSamples.inspectWithIndex)
        ui.make = BuildChoices(plugins = listOf("pinyin4j"), name = "Lab")
        val target = Files.createDirectories(root.resolve("out")).resolve("new.aj6pack")
        ui.output = target
        val result = result(service.make())
        assertEquals(CompanionService.Status.DONE, result.status)
        assertEquals(1, ui.makeAsked)
        assertEquals("no plugin list before 1.2.0", MakeCatalog.OLD_CLI, ui.catalogSeen)
        val (build, inspect) = cli.calls
        assertEquals(listOf("build", target.toString(), "--plugin", "pinyin4j", "--abi", "arm64-v8a", "--name", "Lab", "--json"), build.args)
        assertEquals(listOf("inspect", target.toString(), "--index", "--json"), inspect.args)
        assertTrue(Files.exists(target))
        assertNotNull(result.build)
        assertNotNull(result.inspect)
        val text = output
        assertTrue(text, text.contains("downloading pinyin4j"))
        assertTrue(text, text.contains("SHA-256 ab12"))
        assertTrue(text, text.contains(message("companion.make.plugin", "Pinyin4j", "io.github.supermonster003.autojs6.plugin.pinyin4j", "1.4.0", message("companion.inspect.plugin.embedded"))))

        // T169: the save dialog asked before replacing the file, so the command line gets --force.
        assertEquals(CompanionService.Status.DONE, result(service.make()).status)
        assertTrue("--force" in cli.calls[2].args)

        ui.output = null
        assertEquals(CompanionService.Status.CANCELLED, result(service.make()).status)
        ui.make = null
        assertEquals(CompanionService.Status.CANCELLED, result(service.make()).status)
        assertEquals(4, cli.calls.size)
    }

    fun testMakeThatFails() {
        cli.respond("build", stdout = null, exit = 1, stderr = listOf("error: pinyin5j is not in the official index"))
        ui.make = BuildChoices(plugins = listOf("pinyin5j"))
        ui.output = root.resolve("bad.aj6pack")
        val result = result(service.make())
        assertEquals(CompanionService.Status.FAILED, result.status)
        assertEquals(listOf("build"), cli.calls.map { it.key })
        assertTrue(output.contains("error: pinyin5j is not in the official index"))
        assertTrue(output.contains(CompanionMessages.exit(1)))
    }

    /* The command line 1.2.0: plugin list (P10.1), progress by device (P10.2), safe cancel (P10.5). */

    /** The texts and fractions a task set, in order. */
    private class RecordingIndicator : ProgressIndicatorBase() {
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

    /** Waits on the EDT (the flows ask their questions there) until [condition] holds. */
    private fun waitUntil(what: String, timeoutMillis: Long = 60_000, condition: () -> Boolean) {
        val until = System.currentTimeMillis() + timeoutMillis
        while (!condition()) {
            if (System.currentTimeMillis() > until) throw AssertionError("timed out waiting for $what; output:\n$output")
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
            Thread.sleep(20)
        }
    }

    /** Runs [flow] on a pooled thread (the test cancels it from here) and returns its future. */
    private fun launch(flow: () -> java.util.concurrent.CompletableFuture<CompanionService.Result>): java.util.concurrent.Future<java.util.concurrent.CompletableFuture<CompanionService.Result>> =
        ApplicationManager.getApplication().executeOnPooledThread<java.util.concurrent.CompletableFuture<CompanionService.Result>> { flow() }

    private fun finish(launched: java.util.concurrent.Future<java.util.concurrent.CompletableFuture<CompanionService.Result>>): CompanionService.Result {
        waitUntil("the flow") { launched.isDone }
        val future = launched.get()
        waitUntil("the result") { future.isDone }
        return result(future)
    }

    private val twoDevices = listOf(AdbDevice("emulator-5554", "device"), AdbDevice("emulator-5556", "device"))

    private val pinyinPackage = "io.github.supermonster003.autojs6.plugin.pinyin4j"

    private fun twoDone(cancelled: Int? = null) = CompanionSamples.deploy(
        listOf(CompanionSamples.device("emulator-5554", "done"), CompanionSamples.device("emulator-5556", "done")),
        done = 2, incomplete = 0, failed = 0, cancelled = cancelled,
    )

    private fun use1_2_0() {
        service.resolver = { cli.resolved("1.2.0") }
        service.listDevices = { twoDevices }
    }

    private fun containsInOrder(texts: List<String>, vararg expected: String): Boolean {
        var at = 0
        for (text in texts) if (at < expected.size && text == expected[at]) at++
        return at == expected.size
    }

    /** P10.2: deploy with `--events`; the bar follows the devices that have ended, the text the latest stage. */
    fun testDeployProgressFollowsTheDevices() {
        use1_2_0()
        cli.respond("inspect", stdout = CompanionSamples.inspectPass)
        cli.events(
            "deploy",
            listOf(
                CompanionSamples.start("deploy", "emulator-5554", "emulator-5556"),
                CompanionSamples.deviceEvent("emulator-5554", "started"),
                CompanionSamples.deviceEvent("emulator-5556", "started"),
                CompanionSamples.installEvent("emulator-5554", pinyinPackage),
                CompanionSamples.downloadEvent("emulator-5556", "io.github.supermonster003.autojs6.plugin.ace.editor", 40),
                """{"type": "future", "serial": "emulator-5556"}""",
                "not an event",
                CompanionSamples.deviceEvent("emulator-5554", "done"),
                CompanionSamples.inboxEvent("emulator-5556", 2048),
                CompanionSamples.taskEvent("emulator-5556", "RUNNING", "settings"),
                CompanionSamples.deviceEvent("emulator-5556", "done"),
                CompanionSamples.result(0, twoDone()),
            ),
        )
        val indicator = RecordingIndicator()
        service.testIndicator = indicator
        val file = pack()
        val result = result(service.deploy(file))
        assertEquals(CompanionService.Status.DONE, result.status)
        assertEquals(2, result.deploy!!.summary.done)
        assertFalse(result.cancelRequested)
        val deploy = cli.calls.last()
        assertEquals(listOf("deploy", file.toString(), "-s", "emulator-5554", "-s", "emulator-5556", "--adb", ADB, "--events"), deploy.args)
        assertEquals(listOf(0.0, 0.5, 1.0), indicator.fractions.distinct())
        assertFalse(indicator.isIndeterminate)
        assertTrue(indicator.texts.toString(), containsInOrder(indicator.texts, message("companion.progress.devices", 0, 2), message("companion.progress.devices", 1, 2), message("companion.progress.devices", 2, 2)))
        assertTrue(
            indicator.texts2.toString(),
            containsInOrder(
                indicator.texts2,
                "emulator-5554: " + message("companion.progress.preparing"),
                "emulator-5554: " + message("companion.progress.installing", "pinyin4j"),
                "emulator-5556: " + message("companion.progress.downloading", "ace.editor", "40"),
                "emulator-5554: " + message("companion.progress.done"),
                "emulator-5556: " + message("companion.progress.sending", "2.0 KB"),
                "emulator-5556: " + message("companion.progress.applying", "settings"),
                "emulator-5556: " + message("companion.progress.done"),
            ),
        )
        assertTrue("no cancel written", cli.stdin("deploy").isEmpty())
        assertTrue(output.contains(message("companion.deploy.summary", 2, 2, 0, 0, "23.5")))
        assertEquals(NotificationType.INFORMATION, notifications.single().type)
        assertFalse(CompanionCli.getInstance().isBusy)
    }

    /** P10.1: with 1.2.0 "Make" gets the list, the checked plugins go into one --plugin, and the stages show (P10.2). */
    fun testMakeWithTheList() {
        use1_2_0()
        cli.respond(
            "plugins",
            stdout = CompanionSamples.catalog(CompanionSamples.catalogPlugin("pinyin4j", "Pinyin4j"), CompanionSamples.catalogPlugin("ace.editor", "Ace Editor")),
        )
        val target = Files.createDirectories(root.resolve("out")).resolve("new.aj6pack")
        cli.events(
            "build",
            listOf(
                CompanionSamples.start("build"),
                CompanionSamples.resolveEvent(pinyinPackage, "1.4.0"),
                CompanionSamples.downloadEvent(null, pinyinPackage, 50),
                CompanionSamples.writeEvent(5),
                CompanionSamples.checkEvent(5),
                CompanionSamples.result(0, CompanionSamples.build(target.toString())),
            ),
        )
        Files.copy(pack("made.aj6pack"), cli.dir.resolve("build.pack"))
        cli.respond("inspect", stdout = CompanionSamples.inspectWithIndex)
        ui.make = BuildChoices(plugins = listOf("pinyin4j", "ace.editor"))
        ui.output = target
        val indicator = RecordingIndicator()
        service.testIndicator = indicator
        val result = result(service.make())
        assertEquals(CompanionService.Status.DONE, result.status)
        val offered = ui.catalogSeen!!
        assertNull(offered.failure)
        assertEquals(listOf("pinyin4j", "ace.editor"), offered.catalog!!.plugins.map { it.name })
        assertEquals(mapOf("imagetools" to "three.maple.image"), offered.catalog!!.retired)
        val (plugins, build, inspect) = cli.calls
        assertEquals(listOf("plugins", "--json"), plugins.args)
        assertEquals(listOf("build", target.toString(), "--plugin", "pinyin4j,ace.editor", "--abi", "arm64-v8a", "--events"), build.args)
        assertEquals(listOf("inspect", target.toString(), "--index", "--json"), inspect.args)
        assertNotNull(result.build)
        assertNotNull(result.inspect)
        assertTrue(Files.exists(target))
        // Build has no devices: the bar stays indeterminate, the text shows the stage.
        assertTrue(indicator.fractions.isEmpty())
        assertTrue(
            indicator.texts2.toString(),
            containsInOrder(
                indicator.texts2,
                message("companion.progress.found", "pinyin4j", "1.4.0"),
                message("companion.progress.downloading", "pinyin4j", "50"),
                message("companion.progress.writing", "5"),
                message("companion.progress.checking"),
            ),
        )
        assertTrue(output.contains("SHA-256 ab12"))
    }

    /** P10.1: a list that cannot be read falls back to the names typed by hand, and says why. */
    fun testMakeWhenTheListCannotBeRead() {
        use1_2_0()
        cli.respond("plugins", stdout = null, exit = 20, stderr = listOf("", "error: fetch failed: offline", " "))
        ui.make = null
        assertEquals(CompanionService.Status.CANCELLED, result(service.make()).status)
        assertEquals(MakeCatalog(null, "error: fetch failed: offline"), ui.catalogSeen)
        assertTrue(output.contains(message("companion.make.plugins.failed", "error: fetch failed: offline")))

        cli.respond("plugins", stdout = "not json")
        result(service.make())
        assertNull(ui.catalogSeen!!.catalog)
        assertNotNull(ui.catalogSeen!!.failure)
        assertEquals(listOf("plugins", "plugins"), cli.calls.map { it.key })
        assertFalse(CompanionCli.getInstance().isBusy)
    }

    /** Deploys to two devices with 1.2.0 and cancels at the `#hold` after the first install; [cancelLines] end it. */
    private fun startAndCancelDeploy(cancelLines: List<String>, cancelExit: Int, file: Path = pack()):
        Pair<java.util.concurrent.Future<java.util.concurrent.CompletableFuture<CompanionService.Result>>, RecordingIndicator> {
        use1_2_0()
        cli.respond("inspect", stdout = CompanionSamples.inspectPass)
        cli.events(
            "deploy",
            listOf(
                CompanionSamples.start("deploy", "emulator-5554", "emulator-5556"),
                CompanionSamples.deviceEvent("emulator-5554", "started"),
                CompanionSamples.deviceEvent("emulator-5556", "started"),
                CompanionSamples.installEvent("emulator-5554", pinyinPackage),
                "#hold",
            ),
            cancelLines = cancelLines,
            cancelExit = cancelExit,
        )
        val indicator = RecordingIndicator()
        service.testIndicator = indicator
        val launched = launch { service.deploy(file) }
        val installing = "emulator-5554: " + message("companion.progress.installing", "pinyin4j")
        waitUntil("the first install") { indicator.texts2.contains(installing) }
        indicator.cancel()
        waitUntil("the cancel line") { cli.stdin("deploy").isNotEmpty() }
        return launched to indicator
    }

    /**
     * P10.5 (Q101, T216): cancelling writes `cancel` once and keeps waiting for the last line; the device under way
     * finishes, the other is shown as cancelled, and the slot is held until the command line has ended.
     */
    fun testSafeCancelOfADeploy() {
        val (launched, indicator) = startAndCancelDeploy(
            listOf(
                CompanionSamples.CANCEL_EVENT,
                CompanionSamples.deviceEvent("emulator-5554", "done"),
                CompanionSamples.deviceEvent("emulator-5556", "cancelled"),
                "#wait finish",
                CompanionSamples.result(32, CompanionSamples.deployCancelled),
            ),
            CompanionExit.CANCELLED.code,
        )
        val cancelling = message("companion.progress.cancelling.deploy", "lab.aj6pack")
        waitUntil("the cancelled device") { indicator.texts2.contains("emulator-5556: " + message("companion.progress.cancelled")) }
        assertEquals(cancelling, indicator.text)
        assertEquals(1.0, indicator.fraction, 0.0)
        assertFalse("still waiting for the last line", launched.isDone)
        assertTrue(CompanionCli.getInstance().isBusy)
        assertTrue(output.contains(message("companion.cancel.requested.deploy")))
        assertFalse("not detached", output.contains(message("companion.cancel.note")))
        assertEquals(CompanionService.Status.BUSY, service.make().get(10, TimeUnit.SECONDS).status)
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
        assertEquals(StringUtil.escapeXmlEntities(message("companion.notify.busy")), notifications.single().content)
        notifications.clear()

        cli.signal("deploy", "finish")
        val result = finish(launched)
        assertEquals(CompanionService.Status.CANCELLED, result.status)
        assertEquals(32, result.exitCode)
        assertTrue(result.cancelRequested)
        assertFalse(result.detached)
        assertEquals(1, result.deploy!!.summary.cancelled)
        assertEquals("written once", listOf("cancel"), cli.stdin("deploy"))
        val text = output
        val items = listOf(
            message("companion.deploy.cancelled.plugin", "pinyin4j"),
            message("companion.deploy.cancelled.permission", message("companion.permission.usage_stats")),
            message("companion.deploy.cancelled.apply"),
        ).joinToString("; ")
        assertTrue(text, text.contains(message("companion.deploy.cancelled.title")))
        assertTrue(text, text.contains("emulator-5556: $items"))
        assertTrue(text, text.contains(message("companion.deploy.summary.cancelled", 2, 1, 1, 0, 0, "23.5")))
        assertFalse(text, text.contains(message("companion.deploy.cancel.late")))
        val notification = notifications.single()
        assertEquals(NotificationType.WARNING, notification.type)
        assertTrue(notification.content.contains(StringUtil.escapeXmlEntities(message("companion.notify.deploy.cancelled", 1, 1, 0, 0, "23.5"))))
        assertFalse(CompanionCli.getInstance().isBusy)
    }

    /** P10.5: after the cancel, a failed device still makes exit status 30 (an error), with the cancelled one listed. */
    fun testSafeCancelWithAFailedDevice() {
        val (launched, _) = startAndCancelDeploy(
            listOf(
                CompanionSamples.CANCEL_EVENT,
                CompanionSamples.deviceEvent("emulator-5554", "failed"),
                CompanionSamples.deviceEvent("emulator-5556", "cancelled"),
                CompanionSamples.result(30, CompanionSamples.deployCancelledAndFailed),
            ),
            CompanionExit.DEPLOY_FAILED.code,
        )
        val result = finish(launched)
        assertEquals(CompanionService.Status.DONE, result.status)
        assertEquals(30, result.exitCode)
        assertTrue(result.cancelRequested)
        assertEquals(1, result.deploy!!.summary.failed)
        assertTrue(output.contains("emulator-5556: " + message("companion.deploy.cancelled.device")))
        val notification = notifications.single()
        assertEquals(NotificationType.ERROR, notification.type)
        assertTrue(notification.content.contains(StringUtil.escapeXmlEntities(message("companion.notify.deploy.cancelled", 0, 1, 0, 1, "23.5"))))
    }

    /** P10.5: a cancel that came after the last steps had begun leaves nothing out (exit status 0 or 31); the output says so. */
    fun testSafeCancelThatCameTooLate() {
        val (launched, _) = startAndCancelDeploy(
            listOf(CompanionSamples.CANCEL_EVENT, CompanionSamples.deviceEvent("emulator-5554", "done"), CompanionSamples.deviceEvent("emulator-5556", "done"), CompanionSamples.result(0, twoDone(cancelled = 0))),
            CompanionExit.OK.code,
        )
        val result = finish(launched)
        assertEquals(CompanionService.Status.DONE, result.status)
        assertEquals(0, result.exitCode)
        assertTrue(result.cancelRequested)
        assertTrue(output.contains(message("companion.deploy.cancel.late")))
        assertEquals(NotificationType.INFORMATION, notifications.single().type)
    }

    fun testSafeCancelEndingIncomplete() {
        val incomplete = CompanionSamples.deploy(
            listOf(CompanionSamples.device("emulator-5554", "done"), CompanionSamples.device("emulator-5556", "incomplete", undone = """["permission usage_stats"]""")),
            done = 1, incomplete = 1, failed = 0, exitCode = 31, cancelled = 0,
        )
        val (launched, _) = startAndCancelDeploy(listOf(CompanionSamples.CANCEL_EVENT, CompanionSamples.result(31, incomplete)), CompanionExit.DEPLOY_INCOMPLETE.code)
        val result = finish(launched)
        assertEquals(CompanionService.Status.DONE, result.status)
        assertEquals(31, result.exitCode)
        assertTrue(output.contains(message("companion.deploy.cancel.late")))
        assertEquals(NotificationType.WARNING, notifications.single().type)
    }

    /** Makes with 1.2.0 and cancels at the `#hold` after the plugin was found; [cancelLines] end it. */
    private fun startAndCancelMake(target: Path, cancelLines: List<String>, cancelExit: Int, beforeHold: String):
        Pair<java.util.concurrent.Future<java.util.concurrent.CompletableFuture<CompanionService.Result>>, RecordingIndicator> {
        use1_2_0()
        cli.respond("plugins", stdout = CompanionSamples.catalog(CompanionSamples.catalogPlugin("pinyin4j", "Pinyin4j")))
        cli.events("build", listOf(CompanionSamples.start("build"), beforeHold, "#hold"), cancelLines = cancelLines, cancelExit = cancelExit)
        ui.make = BuildChoices(plugins = listOf("pinyin4j"))
        ui.output = target
        val indicator = RecordingIndicator()
        service.testIndicator = indicator
        val launched = launch { service.make() }
        val stage = CompanionProgress.stageOf(CompanionReports.event(beforeHold)!!)!!
        waitUntil("the first stage") { indicator.texts2.contains(CompanionMessages.stage(stage)) }
        assertTrue(indicator.isIndeterminate)
        indicator.cancel()
        waitUntil("the cancel line") { cli.stdin("build").isNotEmpty() }
        return launched to indicator
    }

    /** P10.5: a make cancelled before the pack was written ends with the error line of exit status 32; no file, no inspect. */
    fun testSafeCancelOfAMake() {
        val target = Files.createDirectories(root.resolve("out")).resolve("new.aj6pack")
        val (launched, indicator) = startAndCancelMake(
            target,
            listOf(CompanionSamples.CANCEL_EVENT, "#wait finish", CompanionSamples.error(32, "cancelled; the pack was not written")),
            CompanionExit.CANCELLED.code,
            CompanionSamples.resolveEvent(pinyinPackage, "1.4.0"),
        )
        waitUntil("the cancelling text") { indicator.text == message("companion.progress.cancelling.make", "new.aj6pack") }
        assertFalse(launched.isDone)
        assertTrue(CompanionCli.getInstance().isBusy)
        assertTrue(output.contains(message("companion.cancel.requested.make")))

        cli.signal("build", "finish")
        val result = finish(launched)
        assertEquals(CompanionService.Status.CANCELLED, result.status)
        assertEquals(32, result.exitCode)
        assertTrue(result.cancelRequested)
        assertNull(result.build)
        assertEquals(listOf("cancel"), cli.stdin("build"))
        assertEquals(listOf("plugins", "build"), cli.calls.map { it.key })
        assertFalse(Files.exists(target))
        assertTrue(output.contains(message("companion.make.cancelled", "new.aj6pack")))
        assertFalse(output.contains(CompanionMessages.exit(32)))
        assertEquals(NotificationType.INFORMATION, notifications.single().type)
        assertFalse(CompanionCli.getInstance().isBusy)
    }

    /** P10.5: a cancel that came while the pack was being written: it is written (exit status 0) and not inspected. */
    fun testSafeCancelOfAMakeThatCameTooLate() {
        val target = Files.createDirectories(root.resolve("out")).resolve("new.aj6pack")
        Files.copy(pack("made.aj6pack"), cli.dir.resolve("build.pack"))
        val (launched, _) = startAndCancelMake(
            target,
            listOf(CompanionSamples.CANCEL_EVENT, CompanionSamples.checkEvent(5), CompanionSamples.result(0, CompanionSamples.build(target.toString()))),
            CompanionExit.OK.code,
            CompanionSamples.writeEvent(5),
        )
        val result = finish(launched)
        assertEquals(CompanionService.Status.DONE, result.status)
        assertTrue(result.cancelRequested)
        assertNotNull(result.build)
        assertNull("not inspected", result.inspect)
        assertEquals(listOf("plugins", "build"), cli.calls.map { it.key })
        assertTrue(Files.exists(target))
        assertTrue(output.contains(message("companion.make.cancel.late")))
        assertTrue(notifications.single().content.contains(StringUtil.escapeXmlEntities(message("companion.notify.make.written", "new.aj6pack"))))
    }

    /** P10.5: before 1.2.0 a deploy keeps the behavior of 1.0.0 (P9.6): `--json`, and cancelling only stops waiting. */
    fun testOldCommandLineDeployCancelOnlyStopsWaiting() {
        service.listDevices = { twoDevices }
        cli.respond("inspect", stdout = CompanionSamples.inspectPass)
        cli.respond("deploy", stdout = twoDone())
        cli.hold("deploy")
        val indicator = RecordingIndicator()
        service.testIndicator = indicator
        val file = pack()
        val launched = launch { service.deploy(file) }
        waitUntil("deploy") { Files.exists(cli.dir.resolve("deploy.started")) }
        indicator.cancel()
        waitUntil("the flow to stop waiting") { launched.isDone }
        assertFalse(launched.get().isDone)
        assertTrue(output.contains(message("companion.cancel.note")))
        assertFalse(output.contains(message("companion.cancel.requested.deploy")))
        assertTrue(CompanionCli.getInstance().isBusy)
        cli.release("deploy")
        val result = finish(launched)
        assertTrue(result.detached)
        assertFalse(result.cancelRequested)
        assertEquals(CompanionService.Status.DONE, result.status)
        assertEquals("--json", cli.calls.last().args.last())
        assertTrue(cli.stdin("deploy").isEmpty())
        assertTrue(indicator.fractions.isEmpty())
        assertFalse(CompanionCli.getInstance().isBusy)
    }

    /** T46 with `--events`: the password still goes only into the environment; the standard input never carries it. */
    fun testPasswordWithEvents() {
        use1_2_0()
        service.listDevices = { listOf(AdbDevice("emulator-5554", "device")) }
        cli.respond("inspect", stdout = CompanionSamples.inspectPass)
        cli.events("deploy", listOf(CompanionSamples.start("deploy", "emulator-5554"), CompanionSamples.deviceEvent("emulator-5554", "done"), CompanionSamples.result(0, CompanionSamples.deployDone)))
        val password = "events-" + "secret-7"
        val typed = password.toCharArray()
        ui.password = typed
        val result = result(service.deploy(pack(sealed = true)))
        assertEquals(CompanionService.Status.DONE, result.status)
        assertTrue("password zeroed", typed.all { it.code == 0 })
        val deploy = cli.calls.last()
        assertEquals(FakeCli.sha256(password), deploy.passwordSha256)
        assertTrue("--events" in deploy.args)
        assertFalse(cli.calls.flatMap { it.args }.any { password in it })
        assertFalse(cli.stdin("deploy").any { password in it })
        assertFalse(output.contains(password))
        assertFalse(notifications.any { password in it.content })
    }

    /* Settings (T161). */

    fun testNodeSettingIsKept() {
        val state = AutoJs6Settings.SettingsState().apply {
            companionPath = "C:/npm/node_modules/autojs6-companion"
            companionNodePath = "C:/Program Files/nodejs/node.exe"
        }
        val copy = XmlSerializer.deserialize(XmlSerializer.serialize(state), AutoJs6Settings.SettingsState::class.java)
        assertEquals("C:/Program Files/nodejs/node.exe", copy.companionNodePath)
        assertEquals(state, copy)
        assertEquals("", AutoJs6Settings.SettingsState().companionNodePath)
    }

    private companion object {
        const val ADB = "C:/sdk/platform-tools/adb.exe"
    }
}
