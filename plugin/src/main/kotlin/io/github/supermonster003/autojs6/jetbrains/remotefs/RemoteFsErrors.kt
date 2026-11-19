package io.github.supermonster003.autojs6.jetbrains.remotefs

import io.github.supermonster003.autojs6.devprotocol.ConnectionClosedException
import io.github.supermonster003.autojs6.devprotocol.NotConnectedException
import io.github.supermonster003.autojs6.devprotocol.RemoteAccessDeniedException
import io.github.supermonster003.autojs6.devprotocol.RemoteAlreadyExistsException
import io.github.supermonster003.autojs6.devprotocol.RemoteIsADirectoryException
import io.github.supermonster003.autojs6.devprotocol.RemoteNotADirectoryException
import io.github.supermonster003.autojs6.devprotocol.RemoteNotFoundException
import io.github.supermonster003.autojs6.devprotocol.RemoteRequestException
import io.github.supermonster003.autojs6.devprotocol.RequestTimeoutException
import io.github.supermonster003.autojs6.devprotocol.TransferCancelledException
import io.github.supermonster003.autojs6.devprotocol.UnsupportedFeatureException
import io.github.supermonster003.autojs6.devprotocol.unwrapProtocolError
import io.github.supermonster003.autojs6.jetbrains.AutoJs6Bundle

/**
 * Texts for the errors of device file operations (P5.3, T68): the `fs.*` phrases of AutoJs6 (`Not found`,
 * `Already exists`, `Is a directory`, `Not a directory`, `Access denied`) get a hint in the language of the plugin, followed
 * by the device's own message.
 */
object RemoteFsErrors {

    fun describe(error: Throwable): String = when (val e = unwrapProtocolError(error)) {
        is RemoteNotFoundException -> AutoJs6Bundle.message("remotefs.error.not.found", e.error)
        is RemoteAlreadyExistsException -> AutoJs6Bundle.message("remotefs.error.already.exists", e.error)
        is RemoteIsADirectoryException -> AutoJs6Bundle.message("remotefs.error.is.directory", e.error)
        is RemoteNotADirectoryException -> AutoJs6Bundle.message("remotefs.error.not.directory", e.error)
        is RemoteAccessDeniedException -> AutoJs6Bundle.message("remotefs.error.access.denied", e.error)
        is RemoteRequestException -> AutoJs6Bundle.message("remotefs.error.device", e.error)
        is NotConnectedException -> AutoJs6Bundle.message("remotefs.error.not.connected")
        is ConnectionClosedException -> AutoJs6Bundle.message("remotefs.error.closed")
        is RequestTimeoutException -> AutoJs6Bundle.message("remotefs.error.timeout", e.method, (e.timeoutMillis + 999) / 1000)
        is UnsupportedFeatureException -> AutoJs6Bundle.message("remotefs.error.unsupported", e.feature)
        is TransferCancelledException -> when {
            !e.upload -> AutoJs6Bundle.message("remotefs.error.cancelled.download", e.path)
            e.deviceFileMayBeIncomplete -> AutoJs6Bundle.message("remotefs.error.cancelled.incomplete", e.path)
            else -> AutoJs6Bundle.message("remotefs.error.cancelled.upload", e.path)
        }
        else -> e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
    }
}
