package app.hexamon.cobblemon.common.command.chat

import app.hexamon.cobblemon.common.HexamonStatusSummary
import app.hexamon.cobblemon.common.command.chat.ChatText.CRITICAL
import app.hexamon.cobblemon.common.command.chat.ChatText.INK
import app.hexamon.cobblemon.common.command.chat.ChatText.MUTED
import app.hexamon.cobblemon.common.command.chat.ChatText.heading
import app.hexamon.cobblemon.common.command.chat.ChatText.text
import app.hexamon.cobblemon.common.command.cqrs.queries.StatusQuery
import app.hexamon.cobblemon.core.session.CircuitBreakerState
import app.hexamon.cobblemon.core.session.MetricsSnapshot
import java.time.Duration
import java.time.Instant

/**
 * A failed refresh can leave the previous catalog available. Show both the counts and the warning in that
 * case.
 */
internal fun ChatOutput.showStatus(
    status: HexamonStatusSummary,
    catalogRefreshFailed: Boolean
) {
    val key = if (status.apiKeyConfigured) "configured" else "missing"
    val capture = if (status.captureEnabled) "on" else "off"
    val server = "v${status.modVersion} / ${status.loaderName} / ${status.origin}"
    val diagnostic = "API key $key  /  Breaker ${status.breakerState}  /  Capture $capture"
    line(heading("Status"), detail = "$server\n$diagnostic")
    statusIssue(status, catalogRefreshFailed)?.let { line(text(it, CRITICAL)) }
    if (status.droppedCaptures > 0 || status.failedCaptures > 0) {
        line(text("Capture  ${status.droppedCaptures} dropped  /  ${status.failedCaptures} failed", CRITICAL))
    }
    showBattleMetrics(status.metrics)

    val catalog = "Catalog   ${status.catalogModelCount} models  /  ${status.catalogFormatCount} formats"
    val age =
        if (status.catalogFetchedAt == Instant.EPOCH) {
            "Waiting for first refresh"
        } else {
            "Updated ${Duration.between(status.catalogFetchedAt, Instant.now()).seconds}s ago"
        }
    line(text(catalog, MUTED), detail = age)
    status.rateLimit?.let { rate ->
        val quota = "Quota   ${rate.remaining ?: "?"} / ${rate.limit ?: "?"} remaining"
        line(text(quota, MUTED), detail = "Reset interval  ${rate.resetSeconds ?: "?"}s")
    }
    if (interactive) links(link("Refresh", destination(StatusQuery::class.java)), menu())
}

/** The first matching issue is the one we show above the counters. */
private fun statusIssue(
    status: HexamonStatusSummary,
    catalogRefreshFailed: Boolean
): String? =
    when {
        !status.apiKeyConfigured -> "Missing API key"
        status.breakerState == CircuitBreakerState.OPEN -> "Requests paused"
        status.breakerState == CircuitBreakerState.HALF_OPEN -> "Retrying"
        status.catalogFetchedAt == Instant.EPOCH -> "Catalog pending"
        catalogRefreshFailed -> "Using cached catalog"
        status.catalogModelCount == 0 -> "Empty catalog"
        else -> null
    }

private fun ChatOutput.showBattleMetrics(metrics: MetricsSnapshot) {
    val counts =
        text("Sessions  ", MUTED)
            .append(text(metrics.activeSessions.toString()))
            .append(text("    Decisions  ", MUTED))
            .append(text(metrics.totalDecisions.toString()))
    line(counts, detail = "Peak ${metrics.peakSessions}  /  Replays ${metrics.totalReplays}")

    val fallbacks = metrics.totalFallbacks
    val reasons =
        metrics.fallbacksByReason.entries
            .filter { it.value > 0 }
            .joinToString("\n") { "${it.key.label.replace('_', ' ')}  ${it.value}" }
    val fallbackCount = text(fallbacks.toString(), if (fallbacks > 0) CRITICAL else INK)
    line(text("Fallbacks  ", MUTED).append(fallbackCount), detail = reasons)

    val latency =
        if (metrics.totalDecisions == 0L) {
            "No decisions yet"
        } else {
            "p50 ${metrics.latencyP50Ms} ms  /  p95 ${metrics.latencyP95Ms} ms"
        }
    line(text("Latency  ", MUTED).append(text(latency)))
}
