package io.github.supermonster003.autojs6.jetbrains.companion

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
 * The real command line 1.1.0 against the reports this plugin reads (P9.3, P9.5): `inspect` of every sample pack of the
 * command line repository and a `build` that needs no network.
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
        }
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
