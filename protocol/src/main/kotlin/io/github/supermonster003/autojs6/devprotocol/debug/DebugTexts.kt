package io.github.supermonster003.autojs6.devprotocol.debug

/**
 * Texts of the debug relay that reach the person (debug console, failed responses). The plugin passes localized texts;
 * [ENGLISH] is the wording of the VSCode extension (`debugAdapter.ts`).
 */
interface DebugTexts {
    /** A `close` frame from AutoJs6 (protocol.md 11.2). */
    fun tunnelClosed(errorCode: String?, errorMessage: String?): String

    fun developmentConnectionClosed(reason: String): String

    /** Printed when the upstream ends while the session is still running. */
    fun connectionEnded(reason: String): String

    /** The error of requests answered locally because the upstream is gone. */
    fun connectionClosed(): String

    /** The TCP connection to 3-Probe Debugger ended from the other side. */
    fun peerClosed(): String

    companion object {
        val ENGLISH: DebugTexts = object : DebugTexts {
            override fun tunnelClosed(errorCode: String?, errorMessage: String?): String = when (errorCode) {
                null -> errorMessage ?: "the tunnel closed"
                DapTunnel.Close.NOT_RUNNING -> "the debug service of 3-Probe Debugger is not running (not_running)"
                DapTunnel.Close.NOT_SUPPORTED -> "this AutoJs6 build has no remote debugging (not_supported)"
                DapTunnel.Close.MESSAGE_TOO_LARGE -> "a DAP message was larger than 16 MiB (message_too_large)"
                DapTunnel.Close.TOO_MANY_SESSIONS -> "3-Probe Debugger has no free session (too_many_sessions)"
                DapTunnel.Close.HOST_DIED, DapTunnel.Close.HOST_SHUTDOWN -> "AutoJs6 went away ($errorCode)"
                else -> if (errorMessage != null) "$errorMessage ($errorCode)" else errorCode
            }

            override fun developmentConnectionClosed(reason: String): String = "the development connection closed ($reason)"

            override fun connectionEnded(reason: String): String = "AutoJs6: the connection to 3-Probe Debugger ended: $reason\n"

            override fun connectionClosed(): String = "the connection to 3-Probe Debugger closed"

            override fun peerClosed(): String = "the connection closed"
        }
    }
}
