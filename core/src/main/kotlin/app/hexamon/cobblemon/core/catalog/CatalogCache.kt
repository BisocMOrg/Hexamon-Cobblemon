package app.hexamon.cobblemon.core.catalog

import app.hexamon.cobblemon.core.client.HexamonApiClient
import app.hexamon.cobblemon.core.client.HexamonApiException
import app.hexamon.cobblemon.core.domain.CatalogSnapshot
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Tab completion, binding checks and battle setup share one catalog. We replace the snapshot
 * only when both the model list and the format list have arrived.
 */
class CatalogCache(
    private val client: HexamonApiClient,
    private val refreshTtl: Duration,
    private val clock: Clock = Clock.systemUTC()
) {
    private val snapshotRef: AtomicReference<CatalogSnapshot> = AtomicReference(CatalogSnapshot.EMPTY)
    private val inFlightRef: AtomicReference<CompletableFuture<CatalogSnapshot>?> = AtomicReference(null)
    private val lastErrorRef: AtomicReference<String?> = AtomicReference(null)

    /** If a refresh is due, start it in the background. Return the last snapshot or [CatalogSnapshot.EMPTY]. */
    fun current(): CatalogSnapshot {
        val snap = snapshotRef.get()
        if (isStale(snap)) {
            triggerRefreshAsync()
        }
        return snap
    }

    /** The last failure stays visible until a refresh gets through, while cancellation leaves it unchanged. */
    fun lastError(): String? = lastErrorRef.get()

    fun isPopulated(): Boolean = snapshotRef.get().fetchedAt != Instant.EPOCH

    fun isStale(snapshot: CatalogSnapshot = snapshotRef.get()): Boolean {
        if (snapshot.fetchedAt == Instant.EPOCH) return true
        return Duration.between(snapshot.fetchedAt, clock.instant()) >= refreshTtl
    }

    /** Concurrent callers share the same future. Cancelling it cancels the refresh for all of them. */
    fun refreshNow(): CompletableFuture<CatalogSnapshot> {
        inFlightRef.get()?.let { return it }
        val refresh = Refresh()
        // Either client call can finish immediately, so the shared future must be in place first.
        inFlightRef.compareAndExchange(null, refresh)?.let { return it }
        try {
            client
                .listModels()
                .thenCombine(client.listFormats()) { models, formats ->
                    CatalogSnapshot(models, formats, clock.instant())
                }.whenComplete { snapshot, error -> refresh.finish(snapshot, error) }
        } catch (error: Exception) {
            refresh.finish(null, error)
        }
        return refresh
    }

    fun triggerRefreshAsync() {
        refreshNow()
    }

    private inner class Refresh : CompletableFuture<CatalogSnapshot>() {
        // Cancelling a refresh doesn't stop its HTTP calls. They can return after we've already retried.
        private val settled = AtomicBoolean()

        override fun cancel(mayInterruptIfRunning: Boolean): Boolean =
            finish(null, CancellationException()) || isCancelled

        fun finish(
            snapshot: CatalogSnapshot?,
            error: Throwable?
        ): Boolean {
            if (!settled.compareAndSet(false, true)) return false
            val cause = (error as? CompletionException)?.cause ?: error
            if (cause == null) {
                val fresh = checkNotNull(snapshot)
                snapshotRef.set(fresh)
                lastErrorRef.set(null)
                LOGGER.info(
                    "Refreshed Hexamon catalog: {} models ({} available), {} formats",
                    fresh.models.size,
                    fresh.availableModels().size,
                    fresh.formats.size
                )
            } else if (cause !is CancellationException) {
                val reason = safeReason(cause)
                lastErrorRef.set(reason)
                LOGGER.warn("Failed to refresh Hexamon catalog: {}", reason)
            }
            // Release the slot first so a completion callback can start a retry.
            inFlightRef.compareAndSet(this, null)
            return if (cause == null) complete(snapshot) else completeExceptionally(cause)
        }
    }

    private fun safeReason(error: Throwable): String =
        when (error) {
            is HexamonApiException -> "HTTP ${error.problem.httpStatus} (${error.problem.code.wireKey})"
            else -> error.javaClass.simpleName.ifBlank { "Catalog refresh failed" }
        }

    companion object {
        private val LOGGER = LoggerFactory.getLogger(CatalogCache::class.java)
    }
}
