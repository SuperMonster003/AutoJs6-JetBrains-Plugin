package io.github.supermonster003.autojs6.jetbrains.companion

import com.intellij.notification.Notification
import com.intellij.notification.NotificationType
import com.intellij.notification.Notifications
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.progress.util.ProgressIndicatorBase
import com.intellij.openapi.util.io.FileUtil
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
 * P9.1 - P9.6 in the IDE with the fake command line (T168): the runner (arguments, stderr lines, password variable,
 * version check), the flows of Inspect, Deploy to Devices and Make, one task at a time and cancelling (T47, P9.6), and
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
        var catalogSeen: List<CatalogPlugin>? = listOf()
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

        override fun chooseMake(catalog: List<CatalogPlugin>?): BuildChoices? {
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
            listOf("done", "incomplete", "failed", "planned", "other").map { "companion.device.status.$it" }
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
        assertNull("no plugin list before 1.2.0", ui.catalogSeen)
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
