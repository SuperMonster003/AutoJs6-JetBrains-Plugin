import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.intellij.platform.gradle.models.ProductRelease
import org.jetbrains.kotlin.gradle.dsl.JvmDefaultMode
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Base64

// IntelliJ Platform plugin (T1, T2): bundles the protocol module, hard-depends on the platform only (T3).
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.intellij.platform")
}

group = providers.gradleProperty("pluginGroup").get()
version = providers.gradleProperty("pluginVersion").get()

base {
    archivesName = rootProject.name
}

// 3-Probe P9.2 (Q33 A): the lowest LSP4IJ release the debugger works with; the descriptor checks it at run time as well
// (debug.Lsp4ijSupport.MIN_VERSION).
val lsp4ijVersion: String = providers.gradleProperty("lsp4ijVersion").getOrElse("0.30.0")

kotlin {
    jvmToolchain(21)
    compilerOptions {
        // 2024.2 bundles Kotlin stdlib 1.9.24; never call newer stdlib API (T2).
        apiVersion = KotlinVersion.KOTLIN_1_9
        languageVersion = KotlinVersion.KOTLIN_2_1
        // T70: no DefaultImpls bridges for platform interfaces with default methods. With the Kotlin 2.3 default
        // (-jvm-default=enable) every Kotlin ToolWindowFactory gets bridges that Plugin Verifier reports as
        // internal API usages on 2024.2 (ToolWindowFactory.manage / getIcon / getAnchor).
        jvmDefault = JvmDefaultMode.NO_COMPATIBILITY
    }
}

dependencies {
    implementation(project(":protocol"))
    // T14: QR codes (P2.6) and mDNS discovery (P2.5). slf4j is provided by the IDE (lib/util-8.jar) and must not be bundled.
    implementation(libs.zxing.core)
    implementation(libs.jmdns) {
        exclude(group = "org.slf4j")
    }

    testImplementation(testFixtures(project(":protocol")))

    testImplementation(libs.junit4)
    testImplementation(libs.opentest4j)

    intellijPlatform {
        create(providers.gradleProperty("platformType"), providers.gradleProperty("platformVersion"))
        // P6.4: compile against the optional JavaScript dependency (autojs6-javascript.xml).
        bundledPlugin("JavaScript")
        // 3-Probe P9.2 (Q33 A): debugging through the optional LSP4IJ dependency (autojs6-lsp4ij.xml), compiled and tested
        // against the lowest supported release; -Plsp4ijVersion=<version> runs the tests with another release.
        plugin("com.redhat.devtools.lsp4ij", lsp4ijVersion)
        // The JavaScript breakpoints that LSP4IJ forwards (3-Probe P9.2 item 3) come from the JavaScript Debugger plugin.
        bundledPlugin("JavaScriptDebugger")
        testFramework(TestFrameworkType.Platform)
    }
}

// change-notes come from the English changelog (T27): .changelog/lang_en.json -> HTML.
// Everything stays inside the lambda so that the configuration cache can serialize it.
val changeNotesHtml: Provider<String> = providers
    .fileContents(rootProject.layout.projectDirectory.file(".changelog/lang_en.json"))
    .asText
    .map { text ->
        @Suppress("UNCHECKED_CAST")
        val root = groovy.json.JsonSlurper().parseText(text) as Map<String, Any?>
        @Suppress("UNCHECKED_CAST")
        val labels = root.getValue("labels") as Map<String, String>
        @Suppress("UNCHECKED_CAST")
        val releases = root.getValue("\$data") as Map<String, Map<String, Any?>>
        val escape = { value: String -> value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;") }
        val inline = { value: String ->
            escape(value)
                .replace(Regex("`([^`]+)`"), "<code>$1</code>")
                .replace(Regex("""\[([^\]]+)]\((https?://[^)\s]+)\)"""), "<a href=\"$2\">$1</a>")
        }
        buildString {
            for ((version, release) in releases) {
                append("<h3>").append(escape(version)).append(" (").append(release["released_date"]).append(")</h3>\n<ul>\n")
                @Suppress("UNCHECKED_CAST")
                for (item in release.getValue("entries") as List<Map<String, String>>) {
                    val heading = item["heading"]
                    if (heading != null) {
                        append("</ul>\n<h4>").append(inline(heading)).append("</h4>\n<ul>\n")
                    } else {
                        val label = labels[item.getValue("category")] ?: error("Unknown changelog category: ${item["category"]}")
                        append("<li><b>").append(escape(label)).append("</b> ").append(inline(item.getValue("text"))).append("</li>\n")
                    }
                }
                append("</ul>\n")
            }
        }.replace("<ul>\n</ul>\n", "")
    }

val verifyMatrix = providers.gradleProperty("verifyMatrix").getOrElse("daily")
val sinceBuildProperty = providers.gradleProperty("pluginSinceBuild")
// Optional narrowing of the full matrix to a range of major versions (P8.1, T187), e.g. -PverifySince=262 -PverifyUntil=263.*:
// release.yml verifies the majors in groups, one runner each, because every IDE takes 5 - 6 GB there.
val verifySince = providers.gradleProperty("verifySince")
val verifyUntil = providers.gradleProperty("verifyUntil")
// Plugin Verifier's own cache (extracted plugins, temporary files) defaults to ~/.pluginVerifier, about 15 GB for the 8 IDEs
// of the full matrix; it lives in the build directory instead, or in -PpluginVerifierHome=<dir> (T187).
val pluginVerifierHome = providers.gradleProperty("pluginVerifierHome")
// 3-Probe P9.4: the optional dependencies of debugging. -PverifyOptional=with (default): Plugin Verifier resolves LSP4IJ
// from Marketplace, and the IDEs (IntelliJ IDEA Ultimate up to 2025.2, the unified IntelliJ IDEA from 2025.3) bundle
// JavaScript and the JavaScript Debugger. -PverifyOptional=without: the verifier runs offline with a cache of its own
// (`<home>-without`), so LSP4IJ is not resolved, and up to 2025.2 IntelliJ IDEA Community (no JavaScript, no JavaScript
// Debugger) takes the place of Ultimate; every IntelliJ IDEA from 2025.3 bundles JavaScript. The JavaScript Debugger is
// reached by reflection only (NodeInspectorAttach).
val verifyOptional = providers.gradleProperty("verifyOptional").getOrElse("with")
val verifyWithoutOptional = when (verifyOptional) {
    "with" -> false
    "without" -> true
    else -> error("verifyOptional must be with or without, got $verifyOptional")
}
val verifyTypes = listOf(
    if (verifyWithoutOptional) IntelliJPlatformType.IntellijIdeaCommunity else IntelliJPlatformType.IntellijIdeaUltimate,
    IntelliJPlatformType.IntellijIdea,
)
// The full matrix without the optional dependencies, as (type, since-build, until-build): IntelliJ IDEA Community up to
// 2025.2 (252), the unified IntelliJ IDEA from 2025.3 (253). The unified type also matches the older Ultimate releases,
// so its range starts at 253; otherwise a group of two major versions would verify four IDEs on one runner (T187).
val lastCommunityMajor = 252
val verifyRangesWithoutOptional: List<Triple<IntelliJPlatformType, String, String?>> = run {
    val since = verifySince.orElse(sinceBuildProperty).get()
    val until = verifyUntil.orNull
    val sinceMajor = checkNotNull(since.substringBefore('.').toIntOrNull()) { "verifySince must start with a major version, got $since" }
    val untilMajor = until?.substringBefore('.')?.toIntOrNull()
    buildList {
        if (sinceMajor <= lastCommunityMajor) {
            val communityUntil = if (untilMajor == null || untilMajor > lastCommunityMajor) "$lastCommunityMajor.*" else until
            add(Triple(IntelliJPlatformType.IntellijIdeaCommunity, since, communityUntil))
        }
        if (untilMajor == null || untilMajor > lastCommunityMajor) {
            add(Triple(IntelliJPlatformType.IntellijIdea, if (sinceMajor > lastCommunityMajor) since else "${lastCommunityMajor + 1}", until))
        }
    }
}

intellijPlatform {
    // Sandbox and distribution name: autojs6-jetbrains-plugin-<version>.zip (ROADMAP section 4).
    projectName = rootProject.name
    pluginConfiguration {
        version = providers.gradleProperty("pluginVersion")
        changeNotes = changeNotesHtml
        ideaVersion {
            sinceBuild = sinceBuildProperty
            // No until-build (D4): every release is verified against all major versions instead.
            untilBuild = provider { null }
        }
    }
    // P8.5 (D12): release.yml signs and publishes with these environment variables (docs/releasing.md); nothing is
    // read from files, so local builds without them are unaffected (only signPlugin / publishPlugin need them).
    signing {
        certificateChain = providers.environmentVariable("CERTIFICATE_CHAIN")
        privateKey = providers.environmentVariable("PRIVATE_KEY")
        password = providers.environmentVariable("PRIVATE_KEY_PASSWORD")
    }
    publishing {
        token = providers.environmentVariable("PUBLISH_TOKEN")
    }
    pluginVerification {
        ides {
            when (verifyMatrix) {
                // Before publishing (P8.1): the newest release of every major version since since-build.
                "full" -> if (verifyWithoutOptional) {
                    verifyRangesWithoutOptional.forEach { (type, since, until) ->
                        select {
                            types = listOf(type)
                            channels = listOf(ProductRelease.Channel.RELEASE)
                            sinceBuild = since
                            untilBuild = provider { until }
                        }
                    }
                } else {
                    select {
                        types = verifyTypes
                        channels = listOf(ProductRelease.Channel.RELEASE)
                        sinceBuild = verifySince.orElse(sinceBuildProperty)
                        untilBuild = verifyUntil
                    }
                }
                // Daily (P0.2): the lowest supported release (the compile target) and the newest release.
                "daily" -> {
                    if (verifyWithoutOptional) {
                        create(IntelliJPlatformType.IntellijIdeaCommunity, providers.gradleProperty("platformVersion"))
                    } else {
                        current()
                    }
                    latest {
                        types = listOf(IntelliJPlatformType.IntellijIdea)
                        channels = listOf(ProductRelease.Channel.RELEASE)
                    }
                }
                else -> error("verifyMatrix must be daily or full, got $verifyMatrix")
            }
        }
    }
}

tasks {
    printProductsReleases {
        // Lists the "full" matrix without downloading anything: ./gradlew :plugin:printProductsReleases
        channels = listOf(ProductRelease.Channel.RELEASE)
        // Without the optional dependencies one task can list only one range: exact for every group of the workflows
        // (each lies on one side of 2025.3); an ungrouped list also shows the Ultimate releases before 2025.3, which
        // verifyPlugin skips there.
        val single = verifyRangesWithoutOptional.singleOrNull()
        if (verifyWithoutOptional && single != null) {
            types = listOf(single.first)
            sinceBuild = single.second
            untilBuild = provider { single.third }
        } else {
            types = verifyTypes
            sinceBuild = verifySince.orElse(sinceBuildProperty)
            untilBuild = verifyUntil
        }
    }

    verifyPlugin {
        offline = verifyWithoutOptional
        // Offline, the verifier still resolves the plugins in its cache, so `without` gets a cache of its own: with the
        // one of a `with` run it verified against the cached LSP4IJ. On CI every job starts with an empty build directory.
        val verifierHome = pluginVerifierHome.orNull ?: layout.buildDirectory.dir("pluginVerifier").get().asFile.absolutePath
        systemProperty("plugin.verifier.home.dir", if (verifyWithoutOptional) "$verifierHome-without" else verifierHome)
    }

    // IntelliJ Platform Gradle Plugin 2.20.1 builds the input path of verifyPluginSignature from the project name and
    // version, not from the output of signPlugin, so there is no task dependency: in release.yml the check ran first
    // (NO-SOURCE) and Gradle 9 failed the build. Taking signPlugin's output declares the dependency.
    verifyPluginSignature {
        inputArchiveFile = signPlugin.flatMap { it.signedArchiveFile }
    }

    test {
        systemProperty("autojs6.resourcesDir", layout.projectDirectory.dir("src/main/resources").asFile.absolutePath)
        systemProperty("autojs6.pluginVersion", project.version.toString())
        // The *WithoutJavaScriptTest and *WithoutLsp4ijTest classes run only in testWithoutJavaScript / testWithoutLsp4ij (below).
        filter {
            excludeTestsMatching("*WithoutJavaScriptTest")
            excludeTestsMatching("*WithoutLsp4ijTest")
        }
    }

    check {
        dependsOn("testWithoutJavaScript", "testWithoutLsp4ij")
    }
}

// T3, P6.4: the test IDE of `test` loads all bundled plugins of IntelliJ IDEA Ultimate, JavaScript included.
// `testWithoutJavaScript` runs the *WithoutJavaScriptTest classes in the same IDE with the JavaScript plugin disabled,
// like IDEs without JavaScript support (IntelliJ IDEA Community, Android Studio).
intellijPlatformTesting {
    testIde {
        register("testWithoutJavaScript") {
            plugins {
                disablePlugin("JavaScript")
            }
            testFramework(TestFrameworkType.Platform)
            task {
                systemProperty("autojs6.resourcesDir", layout.projectDirectory.dir("src/main/resources").asFile.absolutePath)
                systemProperty("autojs6.pluginVersion", project.version.toString())
                // The device helper script of the E3 tests is a test resource (see testWithoutLsp4ij).
                dependsOn("processTestResources")
                classpath += files(sourceSets.test.get().output.resourcesDir)
                filter { includeTestsMatching("*WithoutJavaScriptTest") }
            }
        }
        // 3-Probe P9.2 (Q33 A): LSP4IJ is optional. `testWithoutLsp4ij` runs the tests with it disabled: all of them except
        // the debug tests that need it (test package `debug.lsp4ij`) and *WithoutJavaScriptTest, so the plugin loads and
        // works as before; the *WithoutLsp4ijTest classes check that debugging asks for LSP4IJ instead.
        register("testWithoutLsp4ij") {
            plugins {
                disablePlugin("com.redhat.devtools.lsp4ij")
            }
            testFramework(TestFrameworkType.Platform)
            task {
                systemProperty("autojs6.resourcesDir", layout.projectDirectory.dir("src/main/resources").asFile.absolutePath)
                systemProperty("autojs6.pluginVersion", project.version.toString())
                // A custom test task gets the test classes but not the test resources (the companion samples).
                dependsOn("processTestResources")
                classpath += files(sourceSets.test.get().output.resourcesDir)
                filter {
                    excludeTestsMatching("io.github.supermonster003.autojs6.jetbrains.debug.lsp4ij.*")
                    excludeTestsMatching("*WithoutJavaScriptTest")
                }
            }
        }
    }
}

// P6.4 (D17, Q89): the declaration files bundled with the plugin. The version and integrity in gradle.properties pin
// the npm release; the tarball is downloaded once into the Gradle user home, checked, and packed as a resource that
// the plugin unpacks into the IDE system directory on first use.
@CacheableTask
abstract class DownloadDeclarations : DefaultTask() {
    @get:Input
    abstract val packageVersion: Property<String>

    @get:Input
    abstract val integrity: Property<String>

    @get:Internal
    abstract val cacheDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun download() {
        val version = packageVersion.get()
        val expected = integrity.get()
        val cached = cacheDir.get().asFile.resolve("autojs6-dts-$version.tgz")
        if (!cached.isFile || integrityOf(cached) != expected) {
            cached.parentFile.mkdirs()
            val part = cached.resolveSibling("${cached.name}.part")
            val url = "https://registry.npmjs.org/@sm003/autojs6-dts/-/autojs6-dts-$version.tgz"
            logger.lifecycle("Downloading $url")
            val connection = URI(url).toURL().openConnection() as HttpURLConnection
            connection.connectTimeout = 30_000
            connection.readTimeout = 120_000
            try {
                connection.inputStream.use { input -> part.outputStream().use { input.copyTo(it) } }
            } finally {
                connection.disconnect()
            }
            val actual = integrityOf(part)
            if (actual != expected) {
                part.delete()
                throw GradleException("@sm003/autojs6-dts $version: integrity $actual, expected $expected (autojs6DtsIntegrity in gradle.properties)")
            }
            Files.move(part.toPath(), cached.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        val out = outputDir.get().asFile
        out.deleteRecursively()
        val dir = out.resolve("declarations").apply { mkdirs() }
        cached.copyTo(dir.resolve("autojs6-dts.tgz"), overwrite = true)
        dir.resolve("autojs6-dts.properties").writeText(
            buildString {
                appendLine("version=$version")
                appendLine("integrity=$expected")
            },
        )
    }

    private fun integrityOf(file: File): String {
        val digest = MessageDigest.getInstance("SHA-512")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return "sha512-" + Base64.getEncoder().encodeToString(digest.digest())
    }
}

// Moves autojs6DtsVersion / autojs6DtsIntegrity in gradle.properties to the newest npm release (Q89):
// ./gradlew :plugin:updateDeclarations
abstract class UpdateDeclarations : DefaultTask() {
    @get:Internal
    abstract val propertiesFile: RegularFileProperty

    @TaskAction
    fun update() {
        val connection = URI("https://registry.npmjs.org/@sm003/autojs6-dts/latest").toURL().openConnection() as HttpURLConnection
        connection.connectTimeout = 30_000
        connection.readTimeout = 60_000
        connection.setRequestProperty("Accept", "application/json")
        val text = try {
            connection.inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
        } finally {
            connection.disconnect()
        }
        @Suppress("UNCHECKED_CAST")
        val root = groovy.json.JsonSlurper().parseText(text) as Map<String, Any?>
        val version = root["version"] as? String ?: throw GradleException("No version in $text")
        @Suppress("UNCHECKED_CAST")
        val integrity = (root["dist"] as? Map<String, Any?>)?.get("integrity") as? String ?: throw GradleException("No dist.integrity in $text")
        if (!Regex("""\d+\.\d+\.\d+(-[0-9A-Za-z.]+)?""").matches(version)) throw GradleException("Unexpected version $version")
        if (!integrity.startsWith("sha512-")) throw GradleException("Unexpected integrity $integrity")
        val file = propertiesFile.get().asFile
        val lines = file.readLines().map { line ->
            when {
                line.startsWith("autojs6DtsVersion ") || line.startsWith("autojs6DtsVersion=") -> "autojs6DtsVersion = $version"
                line.startsWith("autojs6DtsIntegrity ") || line.startsWith("autojs6DtsIntegrity=") -> "autojs6DtsIntegrity = $integrity"
                else -> line
            }
        }
        file.writeText(buildString { lines.forEach { appendLine(it) } })
        logger.lifecycle("@sm003/autojs6-dts $version ($integrity) -> ${file.name}")
    }
}

val downloadDeclarations = tasks.register<DownloadDeclarations>("downloadDeclarations") {
    group = "autojs6"
    description = "Downloads the pinned @sm003/autojs6-dts release that the plugin bundles (P6.4)."
    packageVersion = providers.gradleProperty("autojs6DtsVersion")
    integrity = providers.gradleProperty("autojs6DtsIntegrity")
    cacheDir = File(gradle.gradleUserHomeDir, "caches/autojs6-dts")
    outputDir = layout.buildDirectory.dir("generated/declarations")
}

tasks.register<UpdateDeclarations>("updateDeclarations") {
    group = "autojs6"
    description = "Moves the bundled @sm003/autojs6-dts release in gradle.properties to the newest one on npm (Q89)."
    propertiesFile = rootProject.layout.projectDirectory.file("gradle.properties")
}

sourceSets {
    main {
        resources.srcDir(downloadDeclarations.flatMap { it.outputDir })
    }
}

// E4 UI automation (T189, jb-e4-guide): drives real IDE windows with the IDE Starter and Driver frameworks. It installs the
// built distribution (buildPlugin's zip) into IDEs unpacked outside the repository, so it is not part of `check` or `build`:
//   BUILD_GATE_LOCAL=1 build_gate.sh ./gradlew :plugin:uiTest -Pe4.ide=<IDE home> [--tests ...]
// Needs a desktop session (it opens IDE windows). See docs/e4-automation.md.
val uiTestSourceSet: SourceSet = sourceSets.create("uiTest")
val starterVersion = providers.gradleProperty("e4.starterVersion").getOrElse("263.7307.200")

// The probe (src/uiProbe): a test-only helper plugin installed next to the AutoJs6 plugin. It reads and operates the
// IDE's Swing components from inside the IDE, so the tests need no mouse or keyboard robot. Compiled like the main code
// (against 2024.2, apiVersion 1.9) because it runs in every IDE of the smoke list.
val uiProbeSourceSet: SourceSet = sourceSets.create("uiProbe") {
    compileClasspath += sourceSets.main.get().output + sourceSets.main.get().compileClasspath
}
val uiProbeJar = tasks.register<Jar>("uiProbeJar") {
    archiveBaseName = "autojs6-e4-probe"
    destinationDirectory = layout.buildDirectory.dir("e4/probe-jar")
    // The IntelliJ Platform Gradle Plugin puts the patched descriptor of the AutoJs6 plugin into every processResources
    // output: take the probe's own descriptor from the sources instead.
    from(uiProbeSourceSet.output) { exclude("META-INF/plugin.xml") }
    from(layout.projectDirectory.file("src/uiProbe/resources/META-INF/plugin.xml")) { into("META-INF") }
}
val uiProbePlugin = tasks.register<Sync>("uiProbePlugin") {
    from(uiProbeJar) { into("autojs6-e4-probe/lib") }
    into(layout.buildDirectory.dir("e4/probe"))
}

dependencies {
    // Declared as plain Maven dependencies (with their POM dependencies, such as the IntelliJ fork of kotlinx.coroutines):
    // testFramework(TestFrameworkType.Starter) adds the jars without them.
    for (module in listOf(
        "com.jetbrains.intellij.tools:ide-starter-squashed",
        "com.jetbrains.intellij.tools:ide-starter-junit5",
        "com.jetbrains.intellij.tools:ide-starter-driver",
        "com.jetbrains.intellij.driver:driver-client",
        "com.jetbrains.intellij.driver:driver-sdk",
        "com.jetbrains.intellij.driver:driver-model",
    )) {
        uiTestSourceSet.implementationConfigurationName("$module:$starterVersion")
    }
    uiTestSourceSet.implementationConfigurationName(kotlin("stdlib"))
    uiTestSourceSet.implementationConfigurationName(platform(libs.junit.bom))
    uiTestSourceSet.implementationConfigurationName(libs.junit.jupiter)
    uiTestSourceSet.implementationConfigurationName(libs.gson)
    uiTestSourceSet.implementationConfigurationName("org.kodein.di:kodein-di-jvm:7.26.1")
    uiTestSourceSet.runtimeOnlyConfigurationName(libs.junit.platform.launcher)
}

// The Starter brings JUnit 6 with the vintage engine, which refuses the JUnit 4 that other dependencies bring; the UI tests are
// JUnit Jupiter only.
configurations.named(uiTestSourceSet.runtimeClasspathConfigurationName) {
    exclude(group = "org.junit.vintage")
}

kotlin.target.compilations.named("uiTest") {
    compileTaskProvider.configure {
        compilerOptions {
            // Test code only: runs in the test JVM, not in the IDE, so the 2024.2 stdlib limit (T2, T41) does not apply.
            apiVersion = KotlinVersion.KOTLIN_2_3
            languageVersion = KotlinVersion.KOTLIN_2_3
        }
    }
}

val uiTest = tasks.register<Test>("uiTest") {
    group = "verification"
    description = "E4 UI automation in real IDE windows (Starter + Driver), with the built plugin zip installed from disk."
    testClassesDirs = uiTestSourceSet.output.classesDirs
    classpath = uiTestSourceSet.runtimeClasspath
    useJUnitPlatform()
    // Starter and Driver 263 are Java 25 class files: the test JVM is a JBR 25 (-Pe4.java, default the JBR of the unpacked
    // IntelliJ IDEA 2026.3 below e4.root); the IDEs under test run with their own JBR.
    val e4Root = providers.gradleProperty("e4.root").getOrElse("E:/.cache/jb-e4-guide")
    executable = providers.gradleProperty("e4.java").getOrElse("$e4Root/ides/IU-263.7307.200/jbr/bin/java.exe")
    val zip = tasks.named<Zip>("buildPlugin").flatMap { it.archiveFile }
    inputs.file(zip)
    systemProperty("e4.pluginZip", zip.get().asFile.absolutePath)
    val probeDir = uiProbePlugin.map { it.destinationDir.resolve("autojs6-e4-probe") }
    inputs.files(uiProbePlugin)
    systemProperty("e4.probeDir", probeDir.get().absolutePath)
    systemProperty("e4.resourcesDir", layout.projectDirectory.dir("src/main/resources").asFile.absolutePath)
    // Starter's Allure listener writes its results next to the build otherwise (plugin/allure-results).
    systemProperty("allure.results.directory", "$e4Root/allure-results")
    providers.gradlePropertiesPrefixedBy("e4.").get().forEach { (key, value) -> systemProperty(key, value) }
    outputs.upToDateWhen { false }
    // Every test starts and closes its own IDE; nothing runs in parallel.
    maxParallelForks = 1
    testLogging { events("passed", "skipped", "failed"); showStandardStreams = true }
}
