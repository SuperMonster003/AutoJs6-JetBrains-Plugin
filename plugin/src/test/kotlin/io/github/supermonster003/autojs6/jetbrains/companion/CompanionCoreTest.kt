package io.github.supermonster003.autojs6.jetbrains.companion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path

/**
 * P9.1 - P9.6 and P10.5 without the IDE: versions and exit statuses of the command line, where it is found (T45, T161), the
 * arguments of every choice of the deploy and make dialogs (host `docs/companion/ide-integration.md` 3.3), the JSON of
 * its reports and the facts of a pack (T160).
 */
class CompanionCoreTest {

    @get:Rule
    val temp = TemporaryFolder()

    /* Version and exit status (P9.1). */

    @Test
    fun versionsParseAndCompare() {
        assertEquals(CompanionVersion(1, 1, 0), CompanionVersion.parse("1.1.0\n"))
        assertEquals(CompanionVersion(1, 10, 2), CompanionVersion.parse("autojs6-companion v1.10.2-beta.1"))
        assertNull(CompanionVersion.parse("no version"))
        assertNull(CompanionVersion.parse("1.2"))
        assertTrue(CompanionVersion(1, 0, 9) < CompanionVersion.MINIMUM)
        assertTrue(CompanionVersion(1, 1, 0) >= CompanionVersion.MINIMUM)
        assertTrue(CompanionVersion(1, 1, 9) < CompanionVersion.CATALOG_AND_PROGRESS)
        assertTrue(CompanionVersion(2, 0, 0) > CompanionVersion(1, 99, 99))
        assertEquals("1.1.0", CompanionVersion.MINIMUM.toString())
    }

    @Test
    fun exitStatusesOfTheCommandLine() {
        val codes = mapOf(
            0 to CompanionExit.OK, 1 to CompanionExit.CHECK_FAILED, 2 to CompanionExit.USAGE, 3 to CompanionExit.FILE,
            10 to CompanionExit.ADB_NOT_FOUND, 11 to CompanionExit.NO_DEVICE, 12 to CompanionExit.UNAUTHORIZED, 13 to CompanionExit.NOT_READY,
            14 to CompanionExit.DEVICE_SELECTION, 15 to CompanionExit.ADB_FAILED, 20 to CompanionExit.INDEX_UNAVAILABLE,
            21 to CompanionExit.DOWNLOAD_FAILED, 30 to CompanionExit.DEPLOY_FAILED, 31 to CompanionExit.DEPLOY_INCOMPLETE, 32 to CompanionExit.CANCELLED,
            70 to CompanionExit.INTERNAL, 130 to CompanionExit.INTERRUPTED,
        )
        codes.forEach { (code, exit) -> assertEquals("exit $code", exit, CompanionExit.of(code)) }
        assertEquals(CompanionExit.UNKNOWN, CompanionExit.of(-1))
        assertEquals(CompanionExit.UNKNOWN, CompanionExit.of(99))
        assertEquals(CompanionExit.values().size, codes.size + 1)
        assertEquals("companion.exit.deploy.incomplete", CompanionExit.DEPLOY_INCOMPLETE.messageKey)
        assertEquals("companion.exit.adb.not.found", CompanionExit.ADB_NOT_FOUND.messageKey)
        assertEquals("companion.exit.cancelled", CompanionExit.CANCELLED.messageKey)
        assertEquals("companion.exit.interrupted", CompanionExit.INTERRUPTED.messageKey)
    }

    /** P10.1 / P10.2: the list and the progress from 1.2.0; before, the flows keep the paths of 1.0.0. */
    @Test
    fun capabilitiesFollowTheVersion() {
        for (version in listOf(CompanionVersion(1, 1, 0), CompanionVersion(1, 1, 9))) {
            assertNull(CompanionCapabilities.pluginCatalog(version))
            assertNull(CompanionCapabilities.progressFormat(version))
        }
        for (version in listOf(CompanionVersion(1, 2, 0), CompanionVersion(1, 3, 0), CompanionVersion(2, 0, 0))) {
            assertNotNull(CompanionCapabilities.pluginCatalog(version))
            assertEquals(listOf("--events"), CompanionCapabilities.progressFormat(version)!!.arguments)
        }
        assertEquals("1.2.0", CompanionVersion.CATALOG_AND_PROGRESS.toString())
    }

    /* Locator (T45, T161). The Windows rules check names only, so they run on every OS. */

    private fun file(path: Path, text: String = ""): Path = path.also { Files.createDirectories(it.parent); Files.writeString(it, text) }

    private fun problem(block: () -> Unit): CompanionUnavailable {
        try {
            block()
        } catch (e: CompanionUnavailable) {
            return e
        }
        fail("no CompanionUnavailable")
        throw AssertionError()
    }

    @Test
    fun pathIsSearchedWhenNothingIsSet() {
        val root = temp.root.toPath()
        val bin = file(root.resolve("npm/autojs6-companion.cmd")).parent
        val pathEnv = listOf(root.resolve("missing").toString(), "", "\"$bin\"").joinToString(";")
        val launcher = CompanionLocator.locate("", "", pathEnv, windows = true)
        assertEquals(listOf(bin.resolve("autojs6-companion.cmd").toString()), launcher.command)
        assertEquals(CompanionSource.PATH, launcher.source)
        assertEquals(CompanionProblem.NOT_FOUND, problem { CompanionLocator.locate(" ", "", root.resolve("missing").toString(), windows = true) }.problem)
        assertEquals(CompanionProblem.NOT_FOUND, problem { CompanionLocator.locate("", "", null, windows = true) }.problem)
    }

    @Test
    fun theSettingComesFirst() {
        val root = temp.root.toPath()
        val inPath = file(root.resolve("path/autojs6-companion.cmd")).parent
        val configured = file(root.resolve("own/autojs6-companion.exe"))
        val launcher = CompanionLocator.locate(configured.toString(), "", inPath.toString(), windows = true)
        assertEquals(listOf(configured.toString()), launcher.command)
        assertEquals(CompanionSource.SETTINGS, launcher.source)
        // The bin directory of npm: its executable.
        assertEquals(listOf(inPath.resolve("autojs6-companion.cmd").toString()), CompanionLocator.locate(inPath.toString(), "", "", windows = true).command)
    }

    @Test
    fun packageDirectoriesAndScriptsRunWithNode() {
        val root = temp.root.toPath()
        val pkg = root.resolve("autojs6-companion")
        val script = file(pkg.resolve("dist/cli.js"))
        val node = file(root.resolve("node/node.exe"))
        val nodeInPath = file(root.resolve("path/node.cmd"))
        // The setting "Node.js" (T161).
        assertEquals(listOf(node.toString(), script.toString()), CompanionLocator.locate(pkg.toString(), node.toString(), "", windows = true).command)
        // node from PATH, for the package directory and for the script itself.
        assertEquals(listOf(nodeInPath.toString(), script.toString()), CompanionLocator.locate(pkg.toString(), "", nodeInPath.parent.toString(), windows = true).command)
        assertEquals(listOf(nodeInPath.toString(), script.toString()), CompanionLocator.locate(script.toString(), " ", nodeInPath.parent.toString(), windows = true).command)
        assertEquals(CompanionProblem.NODE_MISSING, problem { CompanionLocator.locate(pkg.toString(), "", "", windows = true) }.problem)
        val missingNode = problem { CompanionLocator.locate(pkg.toString(), root.resolve("none.exe").toString(), "", windows = true) }
        assertEquals(CompanionProblem.NODE_MISSING, missingNode.problem)
        assertEquals(root.resolve("none.exe").toString(), missingNode.detail)
        val notExecutable = file(root.resolve("node/node.txt"))
        assertEquals(CompanionProblem.NOT_EXECUTABLE, problem { CompanionLocator.locate(pkg.toString(), notExecutable.toString(), "", windows = true) }.problem)
    }

    @Test
    fun wrongSettingsAreReported() {
        val root = temp.root.toPath()
        val missing = problem { CompanionLocator.locate(root.resolve("nothing").toString(), "", "", windows = true) }
        assertEquals(CompanionProblem.CONFIGURED_MISSING, missing.problem)
        assertEquals(root.resolve("nothing").toString(), missing.detail)
        val emptyDir = Files.createDirectories(root.resolve("empty"))
        val noEntry = problem { CompanionLocator.locate(emptyDir.toString(), "", "", windows = true) }
        assertEquals(CompanionProblem.CONFIGURED_MISSING, noEntry.problem)
        assertEquals(emptyDir.resolve(CompanionLocator.PACKAGE_ENTRY).toString(), noEntry.detail)
        val text = file(root.resolve("readme.txt"))
        assertEquals(CompanionProblem.NOT_EXECUTABLE, problem { CompanionLocator.locate(text.toString(), "", "", windows = true) }.problem)
        assertEquals(CompanionProblem.CONFIGURED_MISSING, problem { CompanionLocator.locate("bad\u0000path", "", "", windows = true) }.problem)
    }

    /* Deploy arguments (P9.4, the first table of 3.3). */

    private val pack = "C:/packs/lab.aj6pack"

    @Test
    fun deployDefaultsPassOnlyTheDevicesAndAdb() {
        assertEquals(
            listOf("deploy", pack, "-s", "A", "-s", "B", "--adb", "C:/sdk/adb.exe", "--json"),
            CompanionOptions.deployArgs(DeployChoices(pack, listOf("A", "B")), "C:/sdk/adb.exe"),
        )
        assertEquals(listOf("deploy", pack, "-s", "A", "--json"), CompanionOptions.deployArgs(DeployChoices(pack, listOf("A")), " "))
    }

    @Test
    fun deployRows() {
        fun args(c: DeployChoices) = CompanionOptions.deployArgs(c, null).drop(4).dropLast(1)
        val base = DeployChoices(pack, listOf("A"))
        assertEquals(listOf("--dry-run"), args(base.copy(dryRun = true)))
        assertEquals(listOf("--latest"), args(base.copy(pluginSource = PluginSource.LATEST)))
        assertEquals(listOf("--offline"), args(base.copy(pluginSource = PluginSource.OFFLINE)))
        // A part left out takes no option of that part.
        assertEquals(listOf("--no-plugins"), args(base.copy(plugins = false, pluginSource = PluginSource.LATEST)))
        assertEquals(listOf("--no-settings"), args(base.copy(settings = false, categories = listOf("editor"), pluginSettings = emptyList())))
        assertEquals(listOf("--categories", "editor,network"), args(base.copy(categories = listOf("editor", "network"))))
        assertEquals(emptyList<String>(), args(base.copy(categories = emptyList())))
        assertEquals(listOf("--no-plugin-settings"), args(base.copy(pluginSettings = emptyList())))
        assertEquals(listOf("--plugin-settings", "a.b,c.d"), args(base.copy(pluginSettings = listOf("a.b", "c.d"))))
        assertEquals(listOf("--no-permissions"), args(base.copy(permissions = false)))
        assertEquals(listOf("--no-files"), args(base.copy(files = false, filePolicy = FileChoice.OVERWRITE)))
        assertEquals(listOf("--files", "skip"), args(base.copy(filePolicy = FileChoice.SKIP)))
        assertEquals(listOf("--files", "overwrite"), args(base.copy(filePolicy = FileChoice.OVERWRITE)))
        assertEquals(listOf("--host-apk", "D:/a b/autojs6.apk"), args(base.copy(hostApk = "D:/a b/autojs6.apk")))
        assertEquals(
            listOf("--dry-run", "--host-apk", "h.apk", "--offline", "--categories", "x", "--plugin-settings", "p", "--no-permissions", "--files", "skip"),
            args(base.copy(dryRun = true, hostApk = "h.apk", pluginSource = PluginSource.OFFLINE, categories = listOf("x"), pluginSettings = listOf("p"), permissions = false, filePolicy = FileChoice.SKIP)),
        )
    }

    /** T46: the password is asked only for a real deploy of sealed settings with a password slot. */
    @Test
    fun passwordIsAskedOnlyWhenNeeded() {
        fun facts(sealed: Boolean, slot: Boolean) = CompanionPackFacts("n", "", "", false, emptyList(), 0, CompanionPackFacts.Settings(emptyList(), emptyList(), sealed, slot), 0, 0, null)
        val c = DeployChoices(pack, listOf("A"))
        assertTrue(CompanionOptions.needsPassword(c, facts(sealed = true, slot = true)))
        assertFalse(CompanionOptions.needsPassword(c.copy(dryRun = true), facts(sealed = true, slot = true)))
        assertFalse(CompanionOptions.needsPassword(c.copy(settings = false), facts(sealed = true, slot = true)))
        assertFalse(CompanionOptions.needsPassword(c, facts(sealed = true, slot = false)))
        assertFalse(CompanionOptions.needsPassword(c, facts(sealed = false, slot = false)))
        assertFalse(CompanionOptions.needsPassword(c, null))
        assertFalse(CompanionOptions.needsPassword(c, facts(sealed = false, slot = false).copy(settings = null)))
    }

    /* Make (P9.5, the second table of 3.3). */

    @Test
    fun buildRows() {
        val out = "C:/packs/new.aj6pack"
        val base = BuildChoices(plugins = listOf("pinyin4j", "ace.editor@393"))
        assertEquals(listOf("build", out, "--plugin", "pinyin4j,ace.editor@393", "--abi", "arm64-v8a", "--json"), CompanionOptions.buildArgs(base, out, force = false))
        assertEquals(listOf("build", out, "--plugin", "pinyin4j,ace.editor@393", "--manifest-only", "--force", "--json"), CompanionOptions.buildArgs(base.copy(manifestOnly = true), out, force = true))
        fun args(c: BuildChoices) = CompanionOptions.buildArgs(c, out, force = false).drop(2).dropLast(1)
        val empty = BuildChoices(plugins = emptyList(), abis = listOf("x86_64", "arm64-v8a"))
        assertEquals(listOf("--abi", "x86_64,arm64-v8a", "--settings", "s.aj6settings"), args(empty.copy(settings = "s.aj6settings")))
        assertEquals(listOf("--abi", "x86_64,arm64-v8a", "--permissions", "usage_stats,shizuku"), args(empty.copy(permissions = PermissionChoice.Ids(listOf("usage_stats", "shizuku")))))
        assertEquals(listOf("--abi", "x86_64,arm64-v8a"), args(empty.copy(permissions = PermissionChoice.Ids(emptyList()))))
        assertEquals(listOf("--abi", "x86_64,arm64-v8a", "--permissions", "old.aj6pack"), args(empty.copy(permissions = PermissionChoice.FromFile("old.aj6pack"))))
        assertEquals(listOf("--abi", "x86_64,arm64-v8a", "--files-dir", "D:/files", "--files", "skip"), args(empty.copy(filesDir = "D:/files")))
        assertEquals(listOf("--abi", "x86_64,arm64-v8a", "--files-dir", "D:/files", "--files", "overwrite"), args(empty.copy(filesDir = "D:/files", filePolicy = FileChoice.OVERWRITE)))
        assertEquals(listOf("--abi", "x86_64,arm64-v8a", "--host-apk", "h.apk", "--name", "Lab phones"), args(empty.copy(hostApk = "h.apk", name = "  Lab phones ")))
    }

    @Test
    fun makeChoicesAreChecked() {
        assertEquals(BuildProblem.EMPTY, CompanionOptions.checkBuild(BuildChoices(plugins = emptyList())))
        assertEquals(BuildProblem.EMPTY, CompanionOptions.checkBuild(BuildChoices(plugins = emptyList(), permissions = PermissionChoice.Ids(emptyList()))))
        assertNull(CompanionOptions.checkBuild(BuildChoices(plugins = emptyList(), permissions = PermissionChoice.Ids(listOf("shizuku")))))
        assertNull(CompanionOptions.checkBuild(BuildChoices(plugins = emptyList(), settings = "s.aj6settings")))
        assertEquals(BuildProblem.PLUGIN_SPEC, CompanionOptions.checkBuild(BuildChoices(plugins = listOf("ok.name", "bad name"))))
        assertEquals(BuildProblem.PLUGIN_SPEC, CompanionOptions.checkBuild(BuildChoices(plugins = listOf("x@1.0"))))
        assertEquals(BuildProblem.NO_ABI, CompanionOptions.checkBuild(BuildChoices(plugins = listOf("x"), abis = emptyList())))
        assertNull(CompanionOptions.checkBuild(BuildChoices(plugins = listOf("x"), abis = emptyList(), manifestOnly = true)))
        // 256 bytes of UTF-8 at most: 85 three-byte characters fit, 86 do not.
        val wide = 0x4E2D.toChar()
        assertNull(CompanionOptions.checkBuild(BuildChoices(plugins = listOf("x"), name = wide.toString().repeat(85))))
        assertEquals(BuildProblem.NAME, CompanionOptions.checkBuild(BuildChoices(plugins = listOf("x"), name = wide.toString().repeat(86))))
        assertEquals(BuildProblem.NAME, CompanionOptions.checkBuild(BuildChoices(plugins = listOf("x"), name = "two\nlines")))
        assertTrue(CompanionOptions.isValidName("a".repeat(256)))
        assertFalse(CompanionOptions.isValidName("a".repeat(257)))
    }

    /** T167: plugin names typed by hand. */
    @Test
    fun pluginSpecsTypedByHand() {
        assertEquals(listOf("pinyin4j", "ace.editor@393", "three.stone@latest"), CompanionOptions.parsePluginSpecs(" pinyin4j, ace.editor@393\nthree.stone@latest\t pinyin4j ,, "))
        assertEquals(emptyList<String>(), CompanionOptions.parsePluginSpecs(" ,\n "))
        assertTrue(CompanionOptions.isPluginSpec("io.github.supermonster003.autojs6.plugin.pinyin4j@41"))
        assertFalse(CompanionOptions.isPluginSpec("1abc"))
        assertFalse(CompanionOptions.isPluginSpec("a..b"))
        assertFalse(CompanionOptions.isPluginSpec("a@"))
        assertFalse(CompanionOptions.isPluginSpec("a@12345678901"))
    }

    /* Reports (JSON of 1.1.0). */

    @Test
    fun inspectReportOfThePassingSample() {
        val report = CompanionReports.inspect(CompanionSamples.inspectPass)
        assertEquals("valid-full.aj6pack", report.pack)
        assertEquals(4152L, report.bytes)
        assertEquals(7, report.entries)
        assertEquals(1, report.formatVersion)
        assertEquals(3, report.plugins.size)
        assertEquals(listOf(true, true, false), report.plugins.map { it.embedded })
        assertEquals(393L, report.plugins[1].versionCode)
        assertEquals(InspectedSettings(2, 0, false, false, 778), report.settings)
        assertEquals(2, report.permissions)
        assertEquals(2, report.files)
        assertTrue(report.structurePassed)
        assertTrue(report.problems.isEmpty())
        assertEquals(3, report.packages.size)
        assertEquals("host", report.packages[0].kind)
        // The samples are not signed: deploy refuses unverifiable packages.
        assertEquals(3, report.unofficial.size)
        assertNull(report.indexNotes)
        assertNull(report.indexError)
    }

    @Test
    fun inspectReportsWithProblemsAndIndex() {
        val failed = CompanionReports.inspect(CompanionSamples.inspectFail)
        assertFalse(failed.structurePassed)
        assertEquals(listOf("BAD_ENTRY_NAME"), failed.problems.map { it.code })
        val unreachable = CompanionReports.inspect(CompanionSamples.inspectIndexError)
        assertEquals(emptyList<IndexNote>(), unreachable.indexNotes)
        assertTrue(unreachable.indexError!!.startsWith("fetch failed"))
        val notes = CompanionReports.inspect(CompanionSamples.inspectWithIndex).indexNotes!!
        assertEquals(IndexNote("io.github.supermonster003.autojs6.plugin.pinyin4j", 41, "1.4.0", null), notes[0])
        assertEquals("io.github.supermonster003.autojs6.plugin.ace", notes[1].replacement)
        assertNull(notes[1].latestVersionCode)
    }

    @Test
    fun deployReports() {
        val done = CompanionReports.deploy(CompanionSamples.deployDone)
        assertFalse(done.dryRun)
        assertEquals("lab.aj6pack", done.packFile)
        assertEquals("Phones of the lab", done.packName)
        assertEquals(DeploySummary(1, 1, 0, 0, 0), done.summary)
        val device = done.devices.single()
        assertEquals("emulator-5554", device.serial)
        assertEquals(35, device.sdk)
        assertEquals("done", device.status)
        assertEquals(Outcome("AutoJs6", "KEPT", null, null), device.host)
        assertEquals(listOf("INSTALLED"), device.plugins.map { it.outcome })
        assertEquals(listOf("usage_stats", "accessibility_service"), device.grants.map { it.name })
        assertEquals("Turn it on in the permission wizard", device.grants[1].message)
        assertEquals(listOf("note of emulator-5554"), device.notes)
        assertEquals(0, done.exitCode)

        val failed = CompanionReports.deploy(CompanionSamples.deployFailed)
        assertEquals(30, failed.exitCode)
        assertEquals(StepError("host", "AutoJs6 6.8.0 cannot import companion packs", "Update AutoJs6 to 6.8.1 or later"), failed.devices[1].error)
        // grants null (a device that stopped before): no grants.
        assertTrue(failed.devices[1].grants.isEmpty())
        assertEquals(listOf("permission usage_stats", "file a.js"), CompanionReports.deploy(CompanionSamples.deployIncomplete).devices.single().undone)
        assertTrue(CompanionReports.deploy(CompanionSamples.deployDry).dryRun)
        // No task result (dry run, or stopped before the task): no settings and no files.
        assertNull(device.settings)
        assertTrue(device.files.isEmpty())

        // F15: the settings and files the device reported.
        val sealed = CompanionReports.deploy(CompanionSamples.deploySealed).devices.single()
        val settings = sealed.settings!!
        assertEquals("DONE", settings.state)
        assertEquals(listOf("appearance", "general", "connection"), settings.categories)
        assertEquals(listOf("developer", "credentials"), settings.leftOut)
        assertEquals(listOf("io.github.supermonster003.autojs6.plugin.mcp.server"), settings.leftOutPlugins)
        assertEquals(listOf("wizards"), settings.ignoredCategories)
        assertEquals("none", settings.password)
        assertTrue(settings.undoAvailable)
        assertEquals(listOf(FileResult("a.js", "WRITTEN", false), FileResult("b.js", "OVERWRITTEN", true)), sealed.files)

        // P10.5: exit status 32, the cancelled device and its items; summary.cancelled only after a cancel.
        val cancelled = CompanionReports.deploy(CompanionSamples.deployCancelled)
        assertEquals(32, cancelled.exitCode)
        assertEquals(DeploySummary(2, 1, 0, 0, 0, cancelled = 1), cancelled.summary)
        assertEquals("cancelled", cancelled.devices[1].status)
        assertEquals(listOf("plugin pinyin4j: CANCELLED", "permission usage_stats: CANCELLED", "apply: CANCELLED"), cancelled.devices[1].undone)
        assertEquals(1, CompanionReports.deploy(CompanionSamples.deployCancelledAndFailed).summary.cancelled)
        assertEquals(0, CompanionReports.deploy(CompanionSamples.deployCancelTooLate).summary.cancelled)
        assertEquals(0, done.summary.cancelled)
    }

    @Test
    fun buildReport() {
        val report = CompanionReports.build(CompanionSamples.build("C:/packs/new.aj6pack"))
        assertEquals("new.aj6pack", report.file)
        assertEquals("C:/packs/new.aj6pack", report.path)
        assertEquals("ab12", report.sha256)
        assertEquals("6.8.1", report.hostVersionName)
        assertFalse(report.hostEmbedded)
        assertEquals("Pinyin4j", report.plugins.single().title)
        assertTrue(report.plugins.single().latest)
        assertNull(report.settingsCategories)
        assertEquals(2, report.permissions)
        assertNull(report.files)
        assertEquals(listOf("a note"), report.notes)
    }

    /** Later versions only add fields; missing ones read as empty, and what is not a report is refused. */
    @Test
    fun reportsAreLenientButNotBlind() {
        val minimal = CompanionReports.inspect("""{"pack": "x.aj6pack", "structure": "PASS", "future": {"a": 1}}""")
        assertEquals(0, minimal.plugins.size)
        assertNull(minimal.settings)
        assertTrue(minimal.structurePassed)
        assertEquals(DeploySummary(0, 0, 0, 0, 0), CompanionReports.deploy("{}").summary)
        for (text in listOf("", "not json", "[1, 2]", "\"text\"")) {
            try {
                CompanionReports.inspect(text)
                fail("read $text")
            } catch (e: CompanionReportException) {
                assertNotNull(e.message)
            }
        }
        try {
            CompanionReports.build("{}")
            fail("build without pack")
        } catch (e: CompanionReportException) {
            assertNotNull(e.message)
        }
    }

    /* Pack facts (T160). */

    @Test
    fun packFacts() {
        val facts = CompanionPackFacts.read(CompanionSamples.pack(temp.root.toPath().resolve("lab.aj6pack"), sealed = true))!!
        assertEquals("Phones of the lab", facts.name)
        assertEquals("2026-11-15T10:00:00Z", facts.createdAt)
        assertEquals("6.8.1", facts.hostVersionName)
        assertFalse(facts.hostEmbedded)
        assertEquals(listOf("io.github.supermonster003.autojs6.plugin.ace.editor", "io.github.supermonster003.autojs6.plugin.pinyin4j"), facts.plugins)
        assertEquals(1, facts.embeddedPlugins)
        assertEquals(CompanionPackFacts.Settings(listOf("editor", "network"), listOf("io.github.supermonster003.autojs6.plugin.ace.editor"), sealed = true, passwordSlot = true), facts.settings)
        assertEquals(3, facts.permissions)
        assertEquals(1, facts.files)
        assertEquals("overwrite", facts.policyHint)
        val plain = CompanionPackFacts.read(CompanionSamples.pack(temp.root.toPath().resolve("plain.aj6pack"), settings = false))!!
        assertNull(plain.settings)
    }

    @Test
    fun unreadablePacksHaveNoFacts() {
        val root = temp.root.toPath()
        assertNull(CompanionPackFacts.read(file(root.resolve("text.aj6pack"), "not a zip")))
        assertNull(CompanionPackFacts.read(root.resolve("missing.aj6pack")))
        assertNull(CompanionPackFacts.read(CompanionSamples.pack(root.resolve("bad-json.aj6pack"), manifest = "{not json")))
        assertNull(CompanionPackFacts.read(CompanionSamples.pack(root.resolve("huge.aj6pack"), manifest = "{\"name\": \"" + "x".repeat(1024 * 1024) + "\"}")))
        // A manifest that is JSON but has none of the parts: empty facts.
        val bare = CompanionPackFacts.read(CompanionSamples.pack(root.resolve("bare.aj6pack"), manifest = "{}", settings = false))!!
        assertEquals("", bare.name)
        assertEquals(emptyList<String>(), bare.plugins)
        assertNull(bare.policyHint)
    }
}
