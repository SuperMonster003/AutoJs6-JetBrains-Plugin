package io.github.supermonster003.autojs6.jetbrains.companion

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.TimeUnit

/**
 * The real command line (1.1.0 or 1.2.0) against the reports this plugin reads (P9.3, P9.5): `inspect` of every sample
 * pack of the command line repository and a `build` that needs no network. With 1.2.0 also the plugin list and the
 * `--events` lines (P10.1, P10.2): with `AUTOJS6_COMPANION_ONLINE=1` (it reads the official index) the list is compared
 * with `plugins --json`, and a pack that lists one plugin of it is made with `--events` and passes the check with the
 * index.
 *
 * Runs only when `AUTOJS6_COMPANION_CLI` names the command line like the setting does (its package directory,
 * `dist/cli.js` or an executable); the samples are `test/fixtures/samples` of that directory, or the directory in
 * `AUTOJS6_COMPANION_SAMPLES`.
 */
class CompanionRealCliTest {

    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var launcher: CompanionLauncher
    private lateinit var samples: Path

    @Before
    fun setUp() {
        val configured = System.getenv("AUTOJS6_COMPANION_CLI").orEmpty()
        assumeTrue("AUTOJS6_COMPANION_CLI is not set", configured.isNotBlank())
        launcher = CompanionLocator.locate(configured, System.getenv("AUTOJS6_COMPANION_NODE").orEmpty())
        val cliDir = Paths.get(configured).let { if (Files.isDirectory(it)) it else it.parent.parent }
        samples = System.getenv("AUTOJS6_COMPANION_SAMPLES")?.takeIf { it.isNotBlank() }?.let { Paths.get(it) }
            ?: cliDir.resolve("test/fixtures/samples")
        assertTrue("No samples in $samples", Files.isRegularFile(samples.resolve("expected.json")))
    }

    private fun run(vararg args: String): CompanionRun = CompanionRunner.start(launcher, args.toList()).result.get(2, TimeUnit.MINUTES)

    @Test
    fun versionIsSupported() {
        val version = CompanionRunner.version(launcher)
        assertTrue(version.toString(), version >= CompanionVersion.MINIMUM)
        // 1.1.0 has neither the catalog of the official index nor the progress format: the plugin takes the degraded paths.
        if (version < CompanionVersion.CATALOG_AND_PROGRESS) {
            assertEquals(null, CompanionCapabilities.pluginCatalog(version))
            assertEquals(null, CompanionCapabilities.progressFormat(version))
        } else {
            assertNotNull(CompanionCapabilities.pluginCatalog(version))
            assertEquals(listOf("--events"), CompanionCapabilities.progressFormat(version)!!.arguments)
        }
    }

    /** P10.1 / P10.2 with the real command line 1.2.0 and the official index (network). */
    @Test
    fun pluginListAndEvents() {
        val version = CompanionRunner.version(launcher)
        assumeTrue("command line $version is older than 1.2.0", version >= CompanionVersion.CATALOG_AND_PROGRESS)
        assumeTrue("AUTOJS6_COMPANION_ONLINE is not 1", System.getenv("AUTOJS6_COMPANION_ONLINE") == "1")
        val cli = CompanionCli.Resolved(launcher, version)
        val catalog = CompanionCapabilities.pluginCatalog(version)!!.list(cli)
        // The same entries as the raw list: none dropped (entries without name or package name would be).
        val raw = JsonParser.parseString(run("plugins", "--json").stdout).asJsonObject
        assertEquals(raw.getAsJsonArray("plugins").size(), catalog.plugins.size)
        assertTrue(catalog.plugins.size.toString(), catalog.plugins.size >= 20)
        assertEquals(catalog.plugins.size, catalog.plugins.map { it.name }.distinct().size)
        assertTrue(catalog.plugins.all { it.packageName.isNotEmpty() && it.versionCode > 0 })
        val ordered = CompanionOptions.catalogOrder(catalog.plugins)
        assertEquals(catalog.plugins.size, ordered.size)

        // A pack that only lists one plugin of the list, made with --events: start first, result last, the stages between.
        val plugin = catalog.plugins.firstOrNull { it.name == "pinyin4j" } ?: catalog.plugins.first()
        val output = temp.root.toPath().resolve("listed.aj6pack").toString()
        val choices = BuildChoices(plugins = listOf(plugin.name), manifestOnly = true, name = "Listed")
        val format = CompanionCapabilities.progressFormat(version)!!
        val run = run(*CompanionOptions.buildArgs(choices, output, force = false, format = format.arguments).toTypedArray())
        assertEquals(run.stderr.toString(), 0, run.exitCode)
        val events = run.stdout.lines().filter { it.isNotBlank() }.map { line -> format.parse(line) ?: throw AssertionError("not an event: $line") }
        assertEquals(CompanionProgressEvent.TYPE_START, events.first().type)
        assertEquals(CompanionProgressEvent.TYPE_RESULT, events.last().type)
        assertEquals(1, events.count { it.terminal })
        val progress = CompanionProgress()
        events.forEach { progress.accept(it) }
        assertEquals(0, progress.ignored)
        val stages = events.mapNotNull { CompanionProgress.stageOf(it)?.kind }
        assertTrue(stages.toString(), StageKind.FOUND in stages && StageKind.WRITING in stages)
        val report = CompanionReports.build(progress.toRun(run).stdout)
        assertEquals(1, report.plugins.size)
        assertEquals(plugin.packageName, report.plugins.single().packageName)
        assertFalse(report.plugins.single().embedded)
        // The automatic check of "Make" (inspect with the official index) passes.
        val inspect = run(*CompanionOptions.inspectArgs(output, index = true).toTypedArray())
        assertEquals(inspect.stderr.toString(), 0, inspect.exitCode)
        assertTrue(CompanionReports.inspect(inspect.stdout).structurePassed)
    }

    @Test
    fun inspectOfEverySample() {
        val expected = JsonParser.parseString(Files.readString(samples.resolve("expected.json"))).asJsonObject.getAsJsonArray("samples")
        assertTrue(expected.size() >= 20)
        for (element in expected) {
            val sample = element.asJsonObject
            val file = samples.resolve(sample.get("file").asString)
            val expect = sample.get("expect").asString
            val run = run("inspect", file.toString(), "--json")
            val report = CompanionReports.inspect(run.stdout)
            val problems = report.problems.map { it.code }
            if (expect == "PASS") {
                assertEquals("$file: ${run.stderr}", CompanionExit.OK, CompanionExit.of(run.exitCode))
                assertTrue("$file: $problems", problems.isEmpty())
                assertTrue(report.structurePassed)
            } else {
                assertEquals("$file: ${run.stderr}", CompanionExit.CHECK_FAILED, CompanionExit.of(run.exitCode))
                assertTrue("$file: $problems", expect in problems)
                assertFalse(report.structurePassed)
            }
        }
    }

    @Test
    fun buildWithoutNetwork() {
        val output = temp.root.toPath().resolve("smoke.aj6pack").toString()
        val choices = BuildChoices(plugins = emptyList(), permissions = PermissionChoice.Ids(listOf("usage_stats", "accessibility_service")), name = "Smoke")
        assertEquals(null, CompanionOptions.checkBuild(choices))
        val run = run(*CompanionOptions.buildArgs(choices, output, force = false).toTypedArray())
        assertEquals(run.stderr.toString(), 0, run.exitCode)
        val report = CompanionReports.build(run.stdout)
        assertEquals(Paths.get(output).toRealPath(), Paths.get(report.path).toRealPath())
        assertEquals("Smoke", report.name)
        assertEquals("6.8.1", report.hostVersionName)
        // A second build into the same file needs --force (the save dialog asked, T169).
        val again = run(*CompanionOptions.buildArgs(choices, output, force = false).toTypedArray())
        assertEquals(CompanionExit.FILE, CompanionExit.of(again.exitCode))
        assertTrue(again.stderr.joinToString(" | "), again.stderr.any { "--force" in it })
        assertEquals(0, run(*CompanionOptions.buildArgs(choices, output, force = true).toTypedArray()).exitCode)
        val inspect = CompanionReports.inspect(run("inspect", output, "--json").stdout)
        assertTrue(inspect.structurePassed)
        assertTrue(inspect.permissions >= 1)
    }
}
