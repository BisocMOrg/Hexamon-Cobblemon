package app.hexamon.cobblemon.core.capture

import java.time.Instant

/** Copy the lines visible to this seat so a queued write doesn't keep the live battle or its players in memory. */
class CapturedTurn(
    val battleId: String,
    val seat: String,
    val sequence: Int,
    normalizedLines: List<String>,
    val returnedChoice: String?,
    val latencyMs: Long,
    val recordedAt: Instant = Instant.now()
) {
    val lines: List<String> = normalizedLines.toList()
}

/** [write] may block on disk, so [TranscriptCaptureQueue] calls it on its worker thread. */
fun interface TranscriptSink {
    fun write(turn: CapturedTurn)
}
