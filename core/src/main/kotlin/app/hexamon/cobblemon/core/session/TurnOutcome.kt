package app.hexamon.cobblemon.core.session

import app.hexamon.cobblemon.core.protocol.ParsedSlotChoice
import java.util.concurrent.CompletableFuture

enum class SessionPhase {
    IDLE,
    OPENING,
    READY,
    WAITING_FOR_DECISION,
    FALLEN_BACK,
    CLOSING,
    CLOSED
}

/** A parsed choice still needs Cobblemon's legality check. A fallback asks the local AI to choose instead. */
sealed interface TurnOutcome {
    data class Decided(
        val choices: List<ParsedSlotChoice>,
        val rawChoice: String,
        val valueEstimate: Double,
        val serverLatencyMs: Int,
        val wallLatencyMs: Long
    ) : TurnOutcome

    data class Fallback(
        val reason: FallbackReason,
        val detail: String,
        val permanentForBattle: Boolean = false
    ) : TurnOutcome
}

data class TurnDispatch(
    val generation: Long,
    val future: CompletableFuture<TurnOutcome>
)
