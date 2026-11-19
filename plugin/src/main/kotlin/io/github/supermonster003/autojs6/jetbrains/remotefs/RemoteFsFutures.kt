package io.github.supermonster003.autojs6.jetbrains.remotefs

import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressIndicator
import io.github.supermonster003.autojs6.devprotocol.request.CancellationFlag
import io.github.supermonster003.autojs6.devprotocol.unwrapProtocolError
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Blocking waits for device requests in background tasks (P5.2 - P5.6), with the typed protocol errors unwrapped. */
object RemoteFsFutures {

    private const val POLL_MILLIS = 50L

    /**
     * Waits for [future]. A cancel of [indicator] throws [ProcessCanceledException] at once, after asking a chunked
     * transfer to stop between two pieces ([cancel]).
     */
    fun <T> await(future: CompletableFuture<T>, indicator: ProgressIndicator?, cancel: CancellationFlag? = null): T {
        while (true) {
            try {
                return future.get(POLL_MILLIS, TimeUnit.MILLISECONDS)
            } catch (e: TimeoutException) {
                if (indicator?.isCanceled == true) {
                    cancel?.cancel()
                    throw ProcessCanceledException()
                }
            } catch (e: ExecutionException) {
                throw unwrapProtocolError(e.cause ?: e)
            }
        }
    }

    /**
     * Waits for a file transfer (P5.6). A cancel of [indicator] asks it to stop between two pieces ([cancel]) and then
     * keeps waiting for the piece in flight, so that no request is left running and the outcome is known: the transfer
     * fails with `TransferCancelledException` (which tells whether the device file may be incomplete), or completes when
     * the piece was the last one.
     */
    fun <T> awaitTransfer(future: CompletableFuture<T>, indicator: ProgressIndicator?, cancel: CancellationFlag?): T {
        while (true) {
            try {
                return future.get(POLL_MILLIS, TimeUnit.MILLISECONDS)
            } catch (e: TimeoutException) {
                if (indicator?.isCanceled == true) cancel?.cancel()
            } catch (e: ExecutionException) {
                throw unwrapProtocolError(e.cause ?: e)
            }
        }
    }
}
