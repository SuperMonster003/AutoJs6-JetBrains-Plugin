package io.github.supermonster003.autojs6.devprotocol

import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.connection.DisconnectReason
import io.github.supermonster003.autojs6.devprotocol.connection.RejectKind
import java.util.concurrent.CompletionException
import java.util.concurrent.ExecutionException

/**
 * Base of the typed errors of the protocol module. Futures returned by this module fail with these (possibly wrapped
 * in [CompletionException] / [ExecutionException]; see [unwrapProtocolError]).
 */
open class DevProtocolException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/* Connecting and listening. */

/** The socket could not be opened (refused, unreachable, unknown host). */
open class DeviceConnectException(val target: String, message: String, cause: Throwable? = null) :
    DevProtocolException(message, cause)

class ConnectTimeoutException(target: String, val timeoutMillis: Long) :
    DeviceConnectException(target, "Connection to $target timed out after $timeoutMillis ms")

/** The hello was rejected by this side (device too old, pairing denied). */
class HandshakeRejectedException(val kind: RejectKind, message: String) : DevProtocolException(message)

/** The connection ended before the operation finished (or before the hello was exchanged). */
class ConnectionClosedException(val reason: DisconnectReason?, message: String = "Connection closed: ${reason?.description ?: "unknown"}") :
    DevProtocolException(message)

class NotConnectedException(device: String) : DevProtocolException("Device not connected ($device)")

class AlreadyConnectedException(val existing: DeviceConnection) : DevProtocolException("Device $existing is already connected")

class AlreadyConnectingException(val targetKey: String) : DevProtocolException("Already connecting to $targetKey")

/** The listening port is taken by another process (another IDE, the VSCode extension). */
class PortInUseException(val port: Int, cause: Throwable? = null) : DevProtocolException("Port $port is already in use", cause)

/** Listening failed for another reason (no permission, invalid address). */
class ListenException(val port: Int, cause: Throwable) : DevProtocolException("Cannot listen on port $port: ${cause.message}", cause)

/* Requests. */

class RequestTimeoutException(val method: String, val timeoutMillis: Long) :
    DevProtocolException("Request \"$method\" timed out after $timeoutMillis ms")

/** The device declares no such capability (for example `fs.chunked`). */
class UnsupportedFeatureException(val feature: String) : DevProtocolException("The device does not support \"$feature\"")

/**
 * The device answered `ok: false`. [error] is the device's message; the `fs.*` phrases of protocol.md section 6 map to
 * the subclasses below.
 */
open class RemoteRequestException(val method: String, val error: String) : DevProtocolException(error)

class RemoteNotFoundException(method: String, error: String) : RemoteRequestException(method, error)
class RemoteAlreadyExistsException(method: String, error: String) : RemoteRequestException(method, error)
class RemoteIsADirectoryException(method: String, error: String) : RemoteRequestException(method, error)
class RemoteNotADirectoryException(method: String, error: String) : RemoteRequestException(method, error)
class RemoteAccessDeniedException(method: String, error: String) : RemoteRequestException(method, error)

/**
 * A chunked transfer was cancelled. [upload] tells a write from a read; after a write cancelled between two pieces
 * the file on the device may be incomplete ([deviceFileMayBeIncomplete]).
 */
class TransferCancelledException(val path: String, val upload: Boolean, val deviceFileMayBeIncomplete: Boolean) :
    DevProtocolException(
        when {
            !upload -> "Reading $path was cancelled"
            deviceFileMayBeIncomplete -> "Writing $path was cancelled (the file on the device may be incomplete)"
            else -> "Writing $path was cancelled"
        },
    )

object RemoteErrors {

    /**
     * Maps a device error to a typed exception. AutoJs6 starts `fs.*` errors with an English phrase
     * (`Not found: /sdcard/x`); only the start is compared, so a path that contains a phrase does not change the type.
     */
    fun map(method: String, error: String?): RemoteRequestException {
        val message = error?.trim().takeUnless { it.isNullOrEmpty() } ?: "request \"$method\" failed"
        return when {
            message.startsWith("Not found", ignoreCase = true) -> RemoteNotFoundException(method, message)
            message.startsWith("Already exists", ignoreCase = true) -> RemoteAlreadyExistsException(method, message)
            message.startsWith("Is a directory", ignoreCase = true) -> RemoteIsADirectoryException(method, message)
            message.startsWith("Not a directory", ignoreCase = true) -> RemoteNotADirectoryException(method, message)
            message.startsWith("Access denied", ignoreCase = true) -> RemoteAccessDeniedException(method, message)
            else -> RemoteRequestException(method, message)
        }
    }
}

/** Strips [CompletionException] / [ExecutionException] wrappers added by `CompletableFuture`. */
fun unwrapProtocolError(error: Throwable): Throwable {
    var current = error
    while ((current is CompletionException || current is ExecutionException) && current.cause != null) {
        current = current.cause!!
    }
    return current
}
