package io.github.supermonster003.autojs6.jetbrains.debug

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.supermonster003.autojs6.devprotocol.debug.DebugProblem
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle

/**
 * 3-Probe N1: the failures where the phone answers but 3-Probe Debugger does not listen (`activation_required`, every
 * channel failed) say that a new install has to be opened once, and how; the failures with a clear other cause (switched
 * off, not installed, waiting for authorization, versions, no channel) do not. Runs in `test` and `testWithoutLsp4ij`.
 */
class DebugMessagesTest : BasePlatformTestCase() {

    fun testOnlyTheNotListeningFailuresAskToOpenANewInstallOnce() {
        val hint = AutoJs6Bundle.message("debug.problem.first.open")
        assertTrue(hint, hint.contains("3-Probe Debugger") && hint.contains("AutoJs6"))

        val withHint = listOf(
            DebugProblem.PluginUnavailable("activation_required", "1.1.0"),
            DebugProblem.Unreachable(listOf("adb: Connection refused", "lan: handshake failed")),
        )
        for (problem in withHint) {
            val text = DebugMessages.problem(problem, "Pixel")
            assertTrue(text, text.endsWith(" $hint"))
            assertTrue(text, text.contains("Pixel"))
            assertTrue(problem.englishText("Pixel"), problem.englishText("Pixel").endsWith(DebugProblem.FIRST_OPEN))
        }
        assertEquals(
            AutoJs6Bundle.message("debug.problem.unreachable", "Pixel", "adb: Connection refused; lan: handshake failed") + " " + hint,
            DebugMessages.problem(withHint[1], "Pixel"),
        )

        val withoutHint = listOf(
            DebugProblem.NoRemoteDebugging,
            DebugProblem.PluginUnavailable("not_installed", null),
            DebugProblem.PluginUnavailable("plugin_disabled", "1.1.0"),
            DebugProblem.PluginUnavailable("application_disabled", "1.1.0"),
            DebugProblem.PluginUnavailable("authorization_required", "1.1.0"),
            DebugProblem.PluginUnavailable("incompatible", "1.0.0"),
            DebugProblem.PluginUnavailable("something_new", null),
            DebugProblem.HostTooOld("6.7.0"),
            DebugProblem.StartFailed("port in use"),
            DebugProblem.NoChannel(DebugProblem.NoChannel.Kind.NO_TUNNEL),
            DebugProblem.NoChannel(DebugProblem.NoChannel.Kind.NO_DIRECT_ROUTE),
            DebugProblem.NoChannel(DebugProblem.NoChannel.Kind.NO_WAY),
        )
        for (problem in withoutHint) {
            val text = DebugMessages.problem(problem, "Pixel")
            assertFalse(text, text.contains(hint))
            assertFalse(problem.englishText("Pixel"), problem.englishText("Pixel").contains(DebugProblem.FIRST_OPEN))
        }
    }
}
