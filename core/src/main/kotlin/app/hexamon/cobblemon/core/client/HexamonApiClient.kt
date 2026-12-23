package app.hexamon.cobblemon.core.client

import app.hexamon.cobblemon.core.domain.FormatInfo
import app.hexamon.cobblemon.core.domain.ModelInfo
import app.hexamon.cobblemon.core.wire.ApiProblem
import app.hexamon.cobblemon.core.wire.CompleteRequestWire
import app.hexamon.cobblemon.core.wire.CompleteResponseWire
import app.hexamon.cobblemon.core.wire.CompletionSessionWire
import app.hexamon.cobblemon.core.wire.OpenSessionRequestWire
import app.hexamon.cobblemon.core.wire.RateLimitSnapshot
import java.util.concurrent.CompletableFuture

/** When a request fails, use [problem] for the HTTP status, error code and any retry delay. */
class HexamonApiException(
    val problem: ApiProblem
) : RuntimeException(
        buildString {
            append("Hexamon API error ")
            append(problem.httpStatus)
            append(" (")
            append(problem.code.wireKey)
            append(")")
            if (problem.detail.isNotBlank()) {
                append(": ")
                append(problem.detail)
            }
            if (problem.correlationId.isNotBlank()) {
                append(" [correlation_id=")
                append(problem.correlationId)
                append("]")
            }
        }
    )

/** Catalog lookups work without an API key. Opening, using and closing a battle session require one. */
interface HexamonApiClient {
    fun listModels(): CompletableFuture<List<ModelInfo>>

    fun listFormats(): CompletableFuture<List<FormatInfo>>

    fun openSession(request: OpenSessionRequestWire): CompletableFuture<CompletionSessionWire>

    fun complete(request: CompleteRequestWire): CompletableFuture<CompleteResponseWire>

    fun closeSession(sessionId: String): CompletableFuture<Unit>

    fun lastRateLimit(): RateLimitSnapshot?
}
