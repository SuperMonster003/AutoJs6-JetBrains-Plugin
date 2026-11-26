package io.github.supermonster003.autojs6.jetbrains.debug

import com.intellij.openapi.util.Key

/**
 * The LSP4IJ side of debugging, registered as a project service by `autojs6-lsp4ij.xml` (loaded only with LSP4IJ).
 * Code of the main configuration reaches LSP4IJ through this interface, after [Lsp4ijSupport.state] said READY.
 */
interface AutoJs6DebugBridge {

    /** Starts [spec] with the Debug executor through an `AutoJs6 Debug` configuration (EDT). */
    fun start(spec: DebugSpec)

    companion object {
        /** The resolved session of an execution environment; set before the run, read by the LSP4IJ descriptor. */
        @JvmField
        val SPEC_KEY: Key<DebugSpec> = Key.create("autojs6.debug.spec")
    }
}
