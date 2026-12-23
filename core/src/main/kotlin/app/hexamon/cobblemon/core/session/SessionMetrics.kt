package app.hexamon.cobblemon.core.session

import java.util.EnumMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

enum class FallbackReason(
    val label: String
) {
    NO_API_KEY("no_api_key"),
    CIRCUIT_OPEN("circuit_open"),
    UNSUPPORTED_BATTLE_TYPE("unsupported_battle_type"),
    NO_COMPATIBLE_FORMAT("no_compatible_format"),
    TIMEOUT("timeout"),
    HTTP_ERROR("http_error"),
    INVALID_CHOICE("invalid_choice"),
    UNEXPECTED_ERROR("unexpected_error")
}

data class MetricsSnapshot(
    val activeSessions: Int,
    val peakSessions: Int,
    val totalDecisions: Long,
    val totalReplays: Long,
    val totalFallbacks: Long,
    val fallbacksByReason: Map<FallbackReason, Long>,
    val latencyP50Ms: Long,
    val latencyP95Ms: Long
)

/** The counters in `/hexamon status` accumulate over time. Latency uses only the most recent decisions. */
class SessionMetrics {
    private val active = AtomicInteger(0)
    private val peak = AtomicInteger(0)
    private val decisions = AtomicLong(0)
    private val replays = AtomicLong(0)
    private val fallbacks = AtomicLong(0)
    private val fallbacksByReason =
        EnumMap<FallbackReason, AtomicLong>(FallbackReason::class.java).apply {
            FallbackReason.entries.forEach { put(it, AtomicLong(0)) }
        }

    private val latencyRing = LongArray(LATENCY_WINDOW_SIZE)
    private var latencyWriteIdx: Int = 0
    private var latencyCount: Int = 0

    fun onSessionOpened() {
        val current = active.incrementAndGet()
        peak.accumulateAndGet(current, ::maxOf)
    }

    fun onSessionClosed() {
        active.updateAndGet { prev -> if (prev > 0) prev - 1 else 0 }
    }

    fun recordDecision(wallLatencyMs: Long) {
        decisions.incrementAndGet()
        synchronized(latencyRing) {
            latencyRing[latencyWriteIdx] = wallLatencyMs.coerceAtLeast(0L)
            latencyWriteIdx = (latencyWriteIdx + 1) % LATENCY_WINDOW_SIZE
            if (latencyCount < LATENCY_WINDOW_SIZE) {
                latencyCount += 1
            }
        }
    }

    fun recordReplay() {
        replays.incrementAndGet()
    }

    fun recordFallback(reason: FallbackReason) {
        fallbacks.incrementAndGet()
        fallbacksByReason[reason]?.incrementAndGet()
    }

    fun snapshot(): MetricsSnapshot {
        val sortedLatencies =
            synchronized(latencyRing) {
                latencyRing.copyOf(latencyCount).apply { sort() }
            }
        val p50 = percentile(sortedLatencies, 0.50)
        val p95 = percentile(sortedLatencies, 0.95)
        val byReason = FallbackReason.entries.associateWith { fallbacksByReason[it]?.get() ?: 0L }
        return MetricsSnapshot(
            activeSessions = active.get(),
            peakSessions = peak.get(),
            totalDecisions = decisions.get(),
            totalReplays = replays.get(),
            totalFallbacks = fallbacks.get(),
            fallbacksByReason = byReason,
            latencyP50Ms = p50,
            latencyP95Ms = p95
        )
    }

    private fun percentile(
        sorted: LongArray,
        quantile: Double
    ): Long {
        if (sorted.isEmpty()) return 0L
        val idx = ((sorted.size - 1) * quantile).toInt().coerceIn(0, sorted.lastIndex)
        return sorted[idx]
    }

    companion object {
        private const val LATENCY_WINDOW_SIZE: Int = 100
    }
}
