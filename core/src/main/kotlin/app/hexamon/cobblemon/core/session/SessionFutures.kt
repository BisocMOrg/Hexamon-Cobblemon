package app.hexamon.cobblemon.core.session

import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException

object SessionFutures {
    /** Return a failed future even if the client throws before it can start the HTTP request. */
    internal inline fun <T> submit(call: () -> CompletableFuture<T>): CompletableFuture<T> =
        try {
            call()
        } catch (failure: Exception) {
            CompletableFuture.failedFuture(failure)
        }

    internal fun cause(failure: Throwable): Throwable =
        if (failure is CompletionException) failure.cause ?: failure else failure

    // Java's varargs API requires a spread for a dynamic set of pending HTTP operations.
    @Suppress("SpreadOperator")
    fun allOf(pending: Collection<CompletableFuture<*>>): CompletableFuture<Void> =
        CompletableFuture.allOf(*pending.toTypedArray())
}
