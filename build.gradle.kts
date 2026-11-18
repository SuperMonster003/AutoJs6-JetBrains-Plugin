// Root project: only declares the plugins once so that both modules share one class loader.
plugins {
    id("org.jetbrains.kotlin.jvm") apply false
    id("org.jetbrains.intellij.platform") apply false
}
