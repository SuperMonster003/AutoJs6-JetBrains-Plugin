import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.component.ProjectComponentIdentifier
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

// Pure JVM library for the AutoJs6 development protocol (T1): frames, handshake, heartbeat, requests,
// project sync. It must not depend on the IntelliJ Platform so that its tests run without an IDE.
plugins {
    id("org.jetbrains.kotlin.jvm")
    `java-library`
    // The in-process fake AutoJs6 (P1.2, T25) lives in src/testFixtures so that the plugin's tests can reuse it (T62).
    `java-test-fixtures`
}

group = providers.gradleProperty("pluginGroup").get()
version = providers.gradleProperty("pluginVersion").get()

base {
    archivesName = "autojs6-devprotocol"
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        // The IDE provides the Kotlin stdlib at runtime; 2024.2 bundles 1.9.24.
        apiVersion = KotlinVersion.KOTLIN_1_9
        languageVersion = KotlinVersion.KOTLIN_2_1
    }
}

dependencies {
    // Only the JDK, the Kotlin stdlib and Gson, all provided by the IDE at runtime (T1).
    compileOnly(libs.kotlin.stdlib.platform)
    compileOnly(libs.gson)

    // Provided by the consumer's test classpath (the IDE in plugin tests), so they do not leak in twice.
    testFixturesCompileOnly(libs.kotlin.stdlib.platform)
    testFixturesCompileOnly(libs.gson)

    testImplementation(libs.kotlin.stdlib.platform)
    testImplementation(libs.gson)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
}

// Build-script assertion (P0.1): protocol stays independent of the IntelliJ Platform.
// - No IntelliJ Platform Gradle plugin applied to this module.
// - compileClasspath only contains the allowed modules; runtimeClasspath is empty, so the plugin
//   distribution gets nothing besides this module's own jar.
// - No source file imports com.intellij.* or other platform packages.
check(!pluginManager.hasPlugin("org.jetbrains.intellij.platform") && !pluginManager.hasPlugin("org.jetbrains.intellij.platform.module")) {
    "protocol must not apply the IntelliJ Platform Gradle plugin (T1)"
}

fun Configuration.componentIds(): Provider<List<String>> =
    incoming.artifacts.resolvedArtifacts.map { artifacts ->
        artifacts.map { artifact ->
            when (val id = artifact.id.componentIdentifier) {
                is ModuleComponentIdentifier -> "${id.group}:${id.module}"
                is ProjectComponentIdentifier -> "project ${id.projectPath}"
                else -> id.displayName
            }
        }.distinct().sorted()
    }

val verifyPlatformIndependence = tasks.register("verifyPlatformIndependence") {
    group = "verification"
    description = "Asserts that the protocol module does not depend on the IntelliJ Platform (T1)."
    val compileModules = configurations.compileClasspath.flatMap { it.componentIds() }
    val runtimeModules = configurations.runtimeClasspath.flatMap { it.componentIds() }
    val sources = fileTree("src/main") { include("**/*.kt", "**/*.java") }
    inputs.property("compileModules", compileModules)
    inputs.property("runtimeModules", runtimeModules)
    inputs.files(sources).withPropertyName("sources")
    // Local values only: the configuration cache cannot serialize references to the script object.
    val allowedCompileModules = setOf(
        "org.jetbrains.kotlin:kotlin-stdlib",
        "org.jetbrains:annotations",
        "com.google.code.gson:gson",
    )
    val forbiddenImport = Regex("""^\s*import\s+(com\.intellij|com\.jetbrains|org\.jetbrains\.intellij|kotlinx\.coroutines)\.""", RegexOption.MULTILINE)
    doLast {
        val unexpected = compileModules.get().filterNot { it in allowedCompileModules }
        check(unexpected.isEmpty()) { "protocol compileClasspath has modules outside the allow list: $unexpected" }
        val runtime = runtimeModules.get()
        check(runtime.isEmpty()) { "protocol runtimeClasspath must be empty (everything is provided by the IDE): $runtime" }
        val offenders = sources.files.filter { forbiddenImport.containsMatchIn(it.readText()) }.map { it.name }
        check(offenders.isEmpty()) { "protocol sources import IntelliJ Platform or coroutines packages: $offenders" }
        println("PROTOCOL_INDEPENDENT compile=${compileModules.get().size} runtime=0 sources=${sources.files.size}")
    }
}

tasks.check {
    dependsOn(verifyPlatformIndependence)
}
