package app.hexamon.cobblemon.core.session

import app.hexamon.cobblemon.core.client.HexamonApiException
import app.hexamon.cobblemon.core.wire.HexamonErrorCode
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Return a delay only if the turn has time left for both the wait and a reply. */
internal class CompletionRetryPolicy(
    private val maxRetries: Int
) {
    fun delayMs(
        error: Throwable,
        attempt: Int,
        remainingMs: Long
    ): Long? {
        if (attempt >= maxRetries || remainingMs <= REPLY_HEADROOM_MS) return null
        val delay =
            when (error) {
                is HexamonApiException -> serverDelay(error) ?: return null
                is IOException, is TimeoutException -> BASE_DELAY_MS * (attempt + 1)
                else -> return null
            }
        // A large Retry-After value could overflow if we added the reply allowance to it.
        return delay.takeIf { it < remainingMs - REPLY_HEADROOM_MS }
    }

    private fun serverDelay(error: HexamonApiException): Long? =
        when (error.problem.code) {
            HexamonErrorCode.RATE_LIMITED,
            HexamonErrorCode.UNAVAILABLE,
            HexamonErrorCode.MODEL_UNAVAILABLE,
            HexamonErrorCode.CONCURRENCY_LIMIT -> {
                val seconds = error.problem.retryAfterSeconds ?: 1L
                TimeUnit.SECONDS.toMillis(seconds).coerceAtLeast(BASE_DELAY_MS)
            }
            else -> null
        }

    private companion object {
        const val BASE_DELAY_MS = 250L
        const val REPLY_HEADROOM_MS = 500L
    }
}
