package app.hexamon.cobblemon.core.wire

import app.hexamon.cobblemon.core.domain.PolicyMode
import app.hexamon.cobblemon.core.domain.SearchMode
import app.hexamon.cobblemon.core.domain.Side
import java.util.Locale

data class OpenSessionRequestWire(
    val model: String,
    val format: String,
    val side: Side,
    val policy: PolicyMode = PolicyMode.Default,
    val search: SearchMode = SearchMode.OFF,
    val targetElo: Int = 0
)

data class CompletionSessionWire(
    val sessionId: String,
    val model: String,
    val format: String,
    val side: Side,
    val idleTimeoutSeconds: Int,
    val expiresAt: String,
    val search: SearchMode,
    val targetElo: Int,
    val creditsPerDecision: Int
)

data class CompleteRequestWire(
    val sessionId: String,
    val sequence: Int,
    val lines: List<String>,
    val topK: Int = 0,
    val idempotencyKey: String? = null
)

enum class DecisionKind {
    UNSPECIFIED,
    NONE,
    TEAM_PREVIEW,
    ACTION,
    BATTLE_ENDED;

    val isPlayable: Boolean
        get() = this == TEAM_PREVIEW || this == ACTION

    companion object {
        fun fromWire(raw: String?): DecisionKind =
            when (raw?.trim()?.uppercase(Locale.ROOT)) {
                "DECISION_NONE", "NONE" -> NONE
                "DECISION_TEAM_PREVIEW", "TEAM_PREVIEW" -> TEAM_PREVIEW
                "DECISION_ACTION", "ACTION" -> ACTION
                "DECISION_BATTLE_ENDED", "BATTLE_ENDED" -> BATTLE_ENDED
                else -> UNSPECIFIED
            }
    }
}

data class AlternativeWire(
    val choice: String,
    val probability: Double
)

data class UsageWire(
    val lines: Int,
    val decisions: Int,
    val credits: Int
)

data class CompleteResponseWire(
    val id: String,
    val sessionId: String,
    val sequence: Int,
    val decision: DecisionKind,
    val decisionDue: Boolean,
    val choice: String,
    val command: String,
    val alternatives: List<AlternativeWire>,
    val valueEstimate: Double,
    val modelDigest: String,
    val latencyMs: Int,
    val replayed: Boolean,
    val usage: UsageWire
)

/** [wireKey] matches the API's error code in `contracts/proto/hexamon/v1/errors.proto`. */
enum class HexamonErrorCode(
    val wireKey: String
) {
    INVALID_ARGUMENT("invalid_argument"),
    UNAUTHENTICATED("unauthenticated"),
    PERMISSION_DENIED("permission_denied"),
    IDENTITY_UNAVAILABLE("identity_unavailable"),
    RATE_LIMITED("rate_limited"),
    QUOTA_EXHAUSTED("quota_exhausted"),
    CONCURRENCY_LIMIT("concurrency_limit"),
    MODEL_NOT_ALLOWED("model_not_allowed"),
    MODEL_UNAVAILABLE("model_unavailable"),
    FORMAT_UNSUPPORTED("format_unsupported"),
    SEQUENCE_MISMATCH("sequence_mismatch"),
    SESSION_NOT_FOUND("session_not_found"),
    PROTOCOL_INVALID("protocol_invalid"),
    NOT_FOUND("not_found"),
    PRECONDITION_FAILED("precondition_failed"),
    UNAVAILABLE("unavailable"),
    INTERNAL("internal"),
    UNKNOWN("unknown");

    companion object {
        private val BY_KEY: Map<String, HexamonErrorCode> = entries.associateBy { it.wireKey }

        fun fromWireKey(raw: String?): HexamonErrorCode {
            if (raw.isNullOrBlank()) return UNKNOWN
            val normalized = raw.trim().lowercase(Locale.ROOT).removePrefix("error_code_")
            return BY_KEY[normalized] ?: UNKNOWN
        }
    }
}

data class FieldViolationWire(
    val field: String,
    val description: String
)

data class ApiProblem(
    val httpStatus: Int,
    val code: HexamonErrorCode,
    val title: String,
    val detail: String,
    val correlationId: String,
    val retryAfterSeconds: Long?,
    val violations: List<FieldViolationWire>,
    val problems: List<String>
)

data class RateLimitSnapshot(
    val limit: Int?,
    val remaining: Int?,
    val resetSeconds: Long?,
    val observedAtEpochMillis: Long
)
