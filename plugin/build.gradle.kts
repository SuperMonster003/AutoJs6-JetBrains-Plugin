import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.intellij.platform.gradle.models.ProductRelease
import org.jetbrains.kotlin.gradle.dsl.JvmDefaultMode
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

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
    pluginVerification {
        ides {
            when (verifyMatrix) {
                // Before publishing (P8.1): the newest release of every major version since since-build.
                "full" -> select {
                    types = listOf(IntelliJPlatformType.IntellijIdeaUltimate, IntelliJPlatformType.IntellijIdea)
                    channels = listOf(ProductRelease.Channel.RELEASE)
                    sinceBuild = sinceBuildProperty
                }
                // Daily (P0.2): the lowest supported release (the compile target) and the newest release.
                "daily" -> {
                    current()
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
        types = listOf(IntelliJPlatformType.IntellijIdeaUltimate, IntelliJPlatformType.IntellijIdea)
        channels = listOf(ProductRelease.Channel.RELEASE)
        sinceBuild = sinceBuildProperty
    }

    test {
        systemProperty("autojs6.resourcesDir", layout.projectDirectory.dir("src/main/resources").asFile.absolutePath)
        systemProperty("autojs6.pluginVersion", project.version.toString())
    }
}
