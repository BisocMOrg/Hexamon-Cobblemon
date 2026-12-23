package app.hexamon.cobblemon.core.session

import app.hexamon.cobblemon.core.client.HexamonApiException
import app.hexamon.cobblemon.core.protocol.ChoiceParseResult
import app.hexamon.cobblemon.core.protocol.ChoiceParser
import app.hexamon.cobblemon.core.wire.CompleteResponseWire
import app.hexamon.cobblemon.core.wire.DecisionKind
import app.hexamon.cobblemon.core.wire.HexamonErrorCode
import java.io.IOException
import java.util.concurrent.TimeoutException

/**
 * The server may log a fallback reason. Use the service's error code or the exception type here,
 * since a raw response or exception message can contain sensitive data.
 */
internal object TurnResolution {
    fun decision(
        response: CompleteResponseWire,
        wallMs: Long
    ): TurnOutcome {
        if (response.decision == DecisionKind.BATTLE_ENDED) {
            return TurnOutcome.Fallback(FallbackReason.HTTP_ERROR, "Remote session reported battle ended")
        }
        val choice = response.choice.ifBlank { response.command }
        if (!response.decisionDue || choice.isBlank()) {
            return TurnOutcome.Fallback(FallbackReason.INVALID_CHOICE, "No playable decision")
        }
        return when (val parsed = ChoiceParser.parse(choice)) {
            is ChoiceParseResult.Success ->
                TurnOutcome.Decided(
                    choices = parsed.choices,
                    rawChoice = choice,
                    valueEstimate = response.valueEstimate,
                    serverLatencyMs = response.latencyMs,
                    wallLatencyMs = wallMs
                )
            is ChoiceParseResult.Failure -> TurnOutcome.Fallback(FallbackReason.INVALID_CHOICE, "Invalid choice syntax")
        }
    }

    /** An invalid key or exhausted quota affects every battle on the account. A bad format affects this one. */
    fun failure(
        error: Throwable,
        permit: CircuitBreaker.Permit
    ): TurnOutcome.Fallback =
        when (error) {
            is CircuitOpenException -> {
                permit.cancel()
                TurnOutcome.Fallback(FallbackReason.CIRCUIT_OPEN, "Circuit is open")
            }
            is HexamonApiException -> {
                val problem = error.problem
                when (problem.code) {
                    HexamonErrorCode.UNAUTHENTICATED,
                    HexamonErrorCode.QUOTA_EXHAUSTED -> permit.trip()
                    HexamonErrorCode.UNAVAILABLE,
                    HexamonErrorCode.MODEL_UNAVAILABLE,
                    HexamonErrorCode.INTERNAL -> permit.failure()
                    else -> permit.rejected()
                }
                TurnOutcome.Fallback(
                    FallbackReason.HTTP_ERROR,
                    "HTTP ${problem.httpStatus} / ${problem.code.wireKey}",
                    permanentForBattle = permanent(problem.code)
                )
            }
            is TimeoutException -> {
                permit.failure()
                TurnOutcome.Fallback(FallbackReason.TIMEOUT, "Turn deadline exceeded")
            }
            else -> {
                permit.failure()
                val reason = if (error is IOException) FallbackReason.HTTP_ERROR else FallbackReason.UNEXPECTED_ERROR
                TurnOutcome.Fallback(reason, error.javaClass.simpleName)
            }
        }

    private fun permanent(code: HexamonErrorCode): Boolean =
        when (code) {
            HexamonErrorCode.UNAUTHENTICATED,
            HexamonErrorCode.PERMISSION_DENIED,
            HexamonErrorCode.IDENTITY_UNAVAILABLE,
            HexamonErrorCode.QUOTA_EXHAUSTED,
            HexamonErrorCode.MODEL_NOT_ALLOWED,
            HexamonErrorCode.FORMAT_UNSUPPORTED,
            HexamonErrorCode.PROTOCOL_INVALID,
            HexamonErrorCode.INVALID_ARGUMENT -> true
            else -> false
        }
}

internal class CircuitOpenException : IllegalStateException("Circuit is open")
