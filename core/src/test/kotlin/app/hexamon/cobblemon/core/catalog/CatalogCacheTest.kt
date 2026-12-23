package app.hexamon.cobblemon.core.catalog

import app.hexamon.cobblemon.core.client.HexamonApiClient
import app.hexamon.cobblemon.core.client.HexamonApiException
import app.hexamon.cobblemon.core.domain.FormatInfo
import app.hexamon.cobblemon.core.domain.ModelInfo
import app.hexamon.cobblemon.core.wire.ApiProblem
import app.hexamon.cobblemon.core.wire.HexamonErrorCode
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class CatalogCacheTest {
    private val client = mockk<HexamonApiClient>()
    private val cache = CatalogCache(client, Duration.ofMinutes(5))
    private val format = FormatInfo("gen9doublesou", "Doubles", 9, false, 6)

    init {
        every { client.listModels() } returns CompletableFuture.completedFuture(emptyList())
        every { client.listFormats() } returns CompletableFuture.completedFuture(listOf(format))
    }

    @Test
    fun `already completed requests release the slot for an immediate second refresh`() {
        val first = cache.refreshNow().join()
        every { client.listFormats() } returns CompletableFuture.completedFuture(emptyList())
        val second = cache.refreshNow().join()

        assertEquals(listOf(format), first.formats)
        assertTrue(second.formats.isEmpty())
        assertSame(second, cache.current())
        verify(exactly = 2) { client.listModels() }
    }

    @Test
    fun `concurrent callers share the refresh even while the first client call is starting`() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val first = AtomicBoolean(true)
        val models = CompletableFuture<List<ModelInfo>>()
        every { client.listModels() } answers {
            if (first.getAndSet(false)) {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
            }
            models
        }
        val starter = CompletableFuture.supplyAsync { cache.refreshNow() }
        val other =
            try {
                assertTrue(entered.await(5, TimeUnit.SECONDS))
                cache.refreshNow()
            } finally {
                release.countDown()
            }
        assertSame(starter.get(5, TimeUnit.SECONDS), other)
        verify(exactly = 1) { client.listModels() }
        verify(exactly = 1) { client.listFormats() }
        models.complete(emptyList())
        assertSame(other.join(), cache.current())
    }

    @Test
    fun `immediate API failure keeps the previous snapshot and only reports safe metadata until retry`() {
        val previous = cache.refreshNow().join()
        val error =
            HexamonApiException(
                ApiProblem(
                    httpStatus = 403,
                    code = HexamonErrorCode.PERMISSION_DENIED,
                    title = "title",
                    detail = "private detail",
                    correlationId = "trace",
                    retryAfterSeconds = null,
                    violations = emptyList(),
                    problems = emptyList()
                )
            )
        every { client.listFormats() } returns CompletableFuture.failedFuture(error)
        val failed = cache.refreshNow()
        assertSame(error, assertThrows(CompletionException::class.java) { failed.join() }.cause)
        assertEquals("HTTP 403 (permission_denied)", cache.lastError())
        assertSame(previous, cache.current())

        every { client.listFormats() } returns CompletableFuture.completedFuture(emptyList())
        assertTrue(
            cache
                .refreshNow()
                .join()
                .formats
                .isEmpty()
        )
        assertNull(cache.lastError())
    }

    @Test
    fun `synchronous errors from either client method are recoverable and redacted`() {
        val error = IllegalStateException("https://example.invalid/private?token=secret")
        every { client.listModels() } throws error
        cache.triggerRefreshAsync()
        assertEquals("IllegalStateException", cache.lastError())
        assertFalse(cache.isPopulated())

        every { client.listModels() } returns CompletableFuture.completedFuture(emptyList())
        every { client.listFormats() } throws error
        val failed = cache.refreshNow()
        assertSame(error, assertThrows(CompletionException::class.java) { failed.join() }.cause)
        every { client.listFormats() } returns CompletableFuture.completedFuture(listOf(format))
        assertEquals(listOf(format), cache.refreshNow().join().formats)
        assertNull(cache.lastError())
    }

    @Test
    fun `cancelling a stale refresh prevents a late result from replacing the retry`() {
        val stale = CatalogCache(client, Duration.ZERO)
        val original = stale.refreshNow().join()
        val blocked = CompletableFuture<List<FormatInfo>>()
        every { client.listFormats() } returns blocked
        assertSame(original, stale.current())
        assertTrue(stale.refreshNow().cancel(false))
        assertNull(stale.lastError())

        every { client.listFormats() } returns CompletableFuture.completedFuture(emptyList())
        val replacement = stale.refreshNow().join()
        blocked.complete(listOf(format))
        assertSame(replacement, stale.current())
        assertNull(stale.lastError())
    }

    @Test
    fun `upstream cancellation propagates without recording an API failure`() {
        val pending = CompletableFuture<List<ModelInfo>>()
        every { client.listModels() } returns pending
        val refresh = cache.refreshNow()
        pending.cancel(false)
        assertTrue(refresh.isCancelled)
        assertNull(cache.lastError())
        every { client.listModels() } returns CompletableFuture.completedFuture(emptyList())
        assertEquals(listOf(format), cache.refreshNow().join().formats)
    }
}
