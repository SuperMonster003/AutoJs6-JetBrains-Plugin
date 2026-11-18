import org.jetbrains.intellij.platform.gradle.extensions.intellijPlatform

rootProject.name = "autojs6-jetbrains-plugin"

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
    plugins {
        // Kotlin 2.3.x on purpose (T41): 2024.2 bundles Kotlin stdlib 1.9.24, so both modules compile with
        // apiVersion 1.9, which Kotlin 2.4 no longer supports. Move to 2.4+ only together with since-build 243+.
        id("org.jetbrains.kotlin.jvm") version "2.3.21"
    }
}

plugins {
    // Also puts org.jetbrains.intellij.platform (same version) on the build classpath.
    id("org.jetbrains.intellij.platform.settings") version "2.20.1"
}

@Suppress("UnstableApiUsage")
dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenCentral()
        intellijPlatform {
            defaultRepositories()
        }
    }
}

// protocol: pure JVM library (JDK + Gson only), no IntelliJ Platform (T1).
// plugin: the IntelliJ Platform plugin that bundles protocol.
include("protocol", "plugin")
