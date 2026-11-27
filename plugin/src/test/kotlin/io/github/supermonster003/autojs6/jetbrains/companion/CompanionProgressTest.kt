package io.github.supermonster003.autojs6.jetbrains.companion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * P10.1 and P10.2 without the IDE: the plugin list of `plugins --json`, the lines of `--events`, the progress they make
 * (two devices interleaved, unknown events, build) and the choices of "Make" with the list (command line 1.2.0).
 */
class CompanionProgressTest {

    private fun events(vararg lines: String): List<CompanionProgressEvent> = lines.map { CompanionReports.event(it)!! }

    private fun progressOf(vararg lines: String): CompanionProgress = CompanionProgress().also { p -> events(*lines).forEach { p.accept(it) } }

    private val pinyin = "io.github.supermonster003.autojs6.plugin.pinyin4j"
    private val ace = "io.github.supermonster003.autojs6.plugin.ace.editor"

    /* The plugin list (P10.1). */

    @Test
    fun theListIsRead() {
        val catalog = CompanionReports.catalog(
            CompanionSamples.catalog(
                CompanionSamples.catalogPlugin("pinyin4j", "Pinyin4j", abis = null, requires = null, extra = ""","future":{"a":[1,2]}"""),
                CompanionSamples.catalogPlugin("ace.editor", "Ace Editor", abis = listOf("arm64-v8a", "x86_64")),
                // No name: the command line would not list it; skipped.
                """{"packageName":"io.github.x.y","title":"No name"}""",
            ),
        )
        assertEquals(listOf("pinyin4j", "ace.editor"), catalog.plugins.map { it.name })
        val first = catalog.plugins[0]
        assertEquals(pinyin, first.packageName)
        assertEquals("Pinyin4j", first.title)
        assertEquals("About Pinyin4j", first.description)
        assertEquals("1.0.0", first.versionName)
        assertEquals(10L, first.versionCode)
        assertNull(first.requiresHostVersion)
        assertNull(first.supportedAbis)
        assertEquals(listOf(CatalogAsset(null, "pinyin4j.apk", 1000)), first.assets)
        assertEquals(listOf("arm64-v8a", "x86_64"), catalog.plugins[1].supportedAbis)
        assertEquals(6641, catalog.plugins[1].requiresHostVersion)
        assertEquals(mapOf("imagetools" to "three.maple.image"), catalog.retired)
    }

    @Test
    fun anEmptyListIsAList() {
        val empty = CompanionReports.catalog("""{"plugins": []}""")
        assertTrue(empty.plugins.isEmpty())
        assertTrue(empty.retired.isEmpty())
        // retired with values that are not names: left out.
        assertEquals(mapOf("a" to "b"), CompanionReports.catalog("""{"plugins": [], "retired": {"a": "b", "c": {"d": 1}}}""").retired)
    }

    @Test
    fun whatIsNotAListIsRefused() {
        for (text in listOf("", "not json", "[1, 2]", "{}", """{"plugins": {}}""", """{"plugins": "x"}""", "{\"plugins\": [")) {
            try {
                CompanionReports.catalog(text)
                fail("read $text")
            } catch (e: CompanionReportException) {
                assertNotNull(e.message)
            }
        }
    }

    /* The lines of --events (P10.2). */

    @Test
    fun eventsAreRead() {
        val start = CompanionReports.event(CompanionSamples.start("deploy", "emulator-5554", "emulator-5556"))!!
        assertEquals(CompanionProgressEvent.TYPE_START, start.type)
        assertEquals(listOf("emulator-5554", "emulator-5556"), start.serials)
        val download = CompanionReports.event(CompanionSamples.downloadEvent(null, pinyin, 40))!!
        assertNull(download.serial)
        assertEquals(40, download.percent)
        assertEquals(pinyin, download.packageName)
        assertEquals(4096L, CompanionReports.event(CompanionSamples.inboxEvent("emulator-5554", 4096))!!.bytes)
        val task = CompanionReports.event(CompanionSamples.taskEvent("emulator-5554", "RUNNING", "settings"))!!
        assertEquals("RUNNING", task.state)
        assertEquals("settings", task.phase)
        assertEquals(12, CompanionReports.event(CompanionSamples.writeEvent(12))!!.entries)
        val result = CompanionReports.event(CompanionSamples.result(0, CompanionSamples.deployDone))!!
        assertTrue(result.terminal)
        assertEquals(0, result.exitCode)
        val report = CompanionReports.deploy(result.report!!)
        assertEquals(DeploySummary(1, 1, 0, 0, 0), report.summary)
        assertEquals(listOf("emulator-5554"), report.devices.map { it.serial })
        val error = CompanionReports.event(CompanionSamples.error(32, "cancelled; the pack was not written"))!!
        assertTrue(error.terminal)
        assertEquals(32, error.exitCode)
        assertEquals("cancelled; the pack was not written", error.message)
        assertNull(error.report)
        // A type the plugin does not know is still an event (the progress ignores it).
        assertEquals("future", CompanionReports.event("""{"type": "future", "serial": "x", "extra": [1]}""")!!.type)
    }

    @Test
    fun linesThatAreNotEventsAreSkipped() {
        for (line in listOf("", "   ", "warning: something", "[1, 2]", "{}", """{"type": ""}""", """{"type": null}""", "{\"type\": \"device\"", "{not json}")) {
            assertNull(line, CompanionReports.event(line))
        }
    }

    /* The progress (P10.2, like the VSCode extension 1.3.0). */

    @Test
    fun twoDevicesInterleaved() {
        val p = CompanionProgress()
        val lines = listOf(
            CompanionSamples.start("deploy", "emulator-5554", "emulator-5556"),
            CompanionSamples.deviceEvent("emulator-5554", "started"),
            CompanionSamples.deviceEvent("emulator-5556", "started"),
            CompanionSamples.installEvent("emulator-5554", pinyin),
            CompanionSamples.downloadEvent("emulator-5556", ace, 40),
            CompanionSamples.inboxEvent("emulator-5554", 4096),
            CompanionSamples.taskEvent("emulator-5554", "RUNNING", "settings"),
            CompanionSamples.deviceEvent("emulator-5554", "done"),
            CompanionSamples.downloadEvent("emulator-5556", ace, 140),
            CompanionSamples.deviceEvent("emulator-5556", "failed"),
        )
        val views = lines.map { line ->
            assertTrue(line, p.accept(CompanionReports.event(line)!!))
            p.view()
        }
        assertEquals(ProgressView(2, 0, null, null), views[0])
        assertNull(ProgressView(0, 0, null, null).fraction)
        assertEquals(0.0, views[0].fraction!!, 0.0)
        assertEquals(ProgressView(2, 0, "emulator-5554", ProgressStage(StageKind.PREPARING)), views[1])
        assertEquals(ProgressStage(StageKind.INSTALLING, "pinyin4j"), views[3].stage)
        assertEquals(ProgressView(2, 0, "emulator-5556", ProgressStage(StageKind.DOWNLOADING, "ace.editor", number = 40)), views[4])
        assertEquals(ProgressStage(StageKind.SENDING, number = 4096), views[5].stage)
        assertEquals(ProgressStage(StageKind.APPLYING, "settings"), views[6].stage)
        assertEquals(ProgressView(2, 1, "emulator-5554", ProgressStage(StageKind.DONE)), views[7])
        assertEquals(0.5, views[7].fraction!!, 0.0)
        // Percentages out of range are clamped.
        assertEquals(100L, views[8].stage!!.number)
        assertEquals(1, views[8].ended)
        assertEquals(ProgressView(2, 2, "emulator-5556", ProgressStage(StageKind.FAILED)), views[9])
        assertEquals(1.0, views[9].fraction!!, 0.0)
        assertEquals(0, p.ignored)
        assertNull(p.terminal)
    }

    @Test
    fun everyEndOfADeviceCounts() {
        for ((status, kind) in listOf("done" to StageKind.DONE, "incomplete" to StageKind.INCOMPLETE, "failed" to StageKind.FAILED, "planned" to StageKind.PLANNED, "cancelled" to StageKind.CANCELLED)) {
            val p = progressOf(CompanionSamples.start("deploy", "A"), CompanionSamples.deviceEvent("A", status))
            assertEquals(status, ProgressView(1, 1, "A", ProgressStage(kind)), p.view())
        }
        // The same device ending twice counts once.
        val twice = progressOf(CompanionSamples.start("deploy", "A", "B"), CompanionSamples.deviceEvent("A", "done"), CompanionSamples.deviceEvent("A", "done"))
        assertEquals(1, twice.view().ended)
    }

    @Test
    fun unknownEventsChangeNothing() {
        val p = progressOf(CompanionSamples.start("deploy", "A", "B"), CompanionSamples.installEvent("A", pinyin))
        val before = p.view()
        for (line in listOf(
            """{"type": "future", "serial": "A"}""",
            CompanionSamples.deviceEvent("B", "rebooting"),
            """{"type": "install", "serial": "A"}""",
            """{"type": "resolve", "serial": null}""",
        )) {
            assertFalse(line, p.accept(CompanionReports.event(line)!!))
        }
        assertEquals(before, p.view())
        assertEquals(4, p.ignored)
        assertFalse(p.cancelSeen)
        assertNull(p.terminal)
    }

    /** A device that is not in the start line (or before it) does not change the fraction of the chosen ones. */
    @Test
    fun devicesOutsideTheStartLine() {
        val p = progressOf(CompanionSamples.start("deploy", "A", "B"), CompanionSamples.deviceEvent("C", "done"))
        assertEquals(0, p.view().ended)
        assertEquals("C", p.view().serial)
        // Before the start line (deploy ending before the devices are chosen): ended devices with no total.
        val early = progressOf(CompanionSamples.deviceEvent("A", "failed"))
        assertEquals(ProgressView(0, 1, "A", ProgressStage(StageKind.FAILED)), early.view())
        assertNull(early.view().fraction)
    }

    @Test
    fun buildHasThreeStages() {
        val p = CompanionProgress()
        val stages = listOf(
            CompanionSamples.start("build"),
            CompanionSamples.resolveEvent(pinyin, "1.4.0"),
            CompanionSamples.downloadEvent(null, pinyin, 60),
            CompanionSamples.writeEvent(12),
            CompanionSamples.checkEvent(12),
        ).map { line ->
            p.accept(CompanionReports.event(line)!!)
            p.view()
        }
        assertNull("indeterminate", stages[0].fraction)
        assertEquals(ProgressView(0, 0, null, ProgressStage(StageKind.FOUND, "pinyin4j", "1.4.0")), stages[1])
        assertEquals(ProgressStage(StageKind.DOWNLOADING, "pinyin4j", number = 60), stages[2].stage)
        assertEquals(ProgressStage(StageKind.WRITING, number = 12), stages[3].stage)
        assertEquals(ProgressView(0, 0, null, ProgressStage(StageKind.CHECKING)), stages[4])
        assertTrue(stages.all { it.fraction == null })
    }

    /** P10.5: the cancel event and the last line; the run handed on has the report of `result` as its stdout. */
    @Test
    fun cancelAndTheLastLine() {
        val p = progressOf(CompanionSamples.start("deploy", "A"), CompanionSamples.CANCEL_EVENT)
        assertTrue(p.cancelSeen)
        assertEquals(0, p.ignored)
        val stderr = listOf("A: cancelled")
        assertEquals("", p.toRun(CompanionRun(32, "ignored", stderr)).stdout)
        p.accept(CompanionReports.event(CompanionSamples.result(32, CompanionSamples.deployCancelled))!!)
        val run = p.toRun(CompanionRun(32, "", stderr))
        assertEquals(32, run.exitCode)
        assertEquals(CompanionExit.CANCELLED, run.exit)
        assertEquals(stderr, run.stderr)
        assertEquals(1, CompanionReports.deploy(run.stdout).summary.cancelled)

        val failed = progressOf(CompanionSamples.start("build"), CompanionSamples.error(32, "cancelled; the pack was not written"))
        assertEquals(32, failed.terminal!!.exitCode)
        assertEquals("", failed.toRun(CompanionRun(32, "", emptyList())).stdout)
    }

    @Test
    fun shortNames() {
        assertEquals("pinyin4j", CompanionProgress.shortName(pinyin))
        assertEquals("AutoJs6", CompanionProgress.shortName(CompanionProgress.HOST_PACKAGE))
        assertEquals("com.example.other", CompanionProgress.shortName("com.example.other"))
        assertEquals("companion.progress.downloading", StageKind.DOWNLOADING.key)
    }

    /* "Make" with the list (P10.1). */

    private fun plugin(name: String, title: String, description: String = "") =
        CatalogPlugin(name, "io.github.supermonster003.autojs6.plugin.$name", title, description, "1.0.0", 10, 6641, null, emptyList())

    @Test
    fun theListIsOrderedAndFiltered() {
        val plugins = listOf(plugin("zeta", "zeta tools"), plugin("ace.editor", "Ace Editor", "Code editor"), plugin("nameless", ""), plugin("mlkit", "ML Kit"))
        assertEquals(listOf("ace.editor", "mlkit", "nameless", "zeta"), CompanionOptions.catalogOrder(plugins).map { it.name })
        val ace = plugins[1]
        assertTrue(CompanionOptions.matchesFilter(ace, ""))
        assertTrue(CompanionOptions.matchesFilter(ace, "  "))
        assertTrue(CompanionOptions.matchesFilter(ace, " ace "))
        assertTrue(CompanionOptions.matchesFilter(ace, "EDITOR"))
        assertTrue(CompanionOptions.matchesFilter(ace, "plugin.ace"))
        assertTrue(CompanionOptions.matchesFilter(ace, "code"))
        assertFalse(CompanionOptions.matchesFilter(ace, "kit"))
    }

    @Test
    fun checkedAndTypedPlugins() {
        val ace = plugin("ace.editor", "Ace Editor")
        val pinyin = plugin("pinyin4j", "Pinyin4j")
        assertEquals(listOf("ace.editor", "pinyin4j", "three.stone@latest"), CompanionOptions.pluginsOf(listOf(ace, pinyin), listOf("three.stone@latest")))
        assertEquals(emptyList<String>(), CompanionOptions.pluginsOf(emptyList(), emptyList()))
        // The same plugin checked and typed: the command line refuses it (exit code 2), so the dialog asks first.
        assertEquals("ace.editor@393", CompanionOptions.typedTwice(listOf(ace), listOf("other", "ace.editor@393")))
        assertEquals(ace.packageName, CompanionOptions.typedTwice(listOf(ace), listOf(ace.packageName)))
        assertEquals("imagetools", CompanionOptions.typedTwice(listOf(plugin("three.maple.image", "Image")), listOf("imagetools"), mapOf("imagetools" to "three.maple.image")))
        assertNull(CompanionOptions.typedTwice(listOf(ace), listOf("pinyin4j", "ace")))
        assertNull(CompanionOptions.typedTwice(emptyList(), listOf("ace.editor")))
        // Checked and typed go into one --plugin; with 1.2.0 the output is --events.
        val choices = BuildChoices(plugins = CompanionOptions.pluginsOf(listOf(ace, pinyin), listOf("x@12")))
        assertEquals(
            listOf("build", "out.aj6pack", "--plugin", "ace.editor,pinyin4j,x@12", "--abi", "arm64-v8a", "--events"),
            CompanionOptions.buildArgs(choices, "out.aj6pack", force = false, format = listOf("--events")),
        )
        assertEquals(
            listOf("deploy", "p.aj6pack", "-s", "A", "--events"),
            CompanionOptions.deployArgs(DeployChoices("p.aj6pack", listOf("A")), null, listOf("--events")),
        )
    }
}
