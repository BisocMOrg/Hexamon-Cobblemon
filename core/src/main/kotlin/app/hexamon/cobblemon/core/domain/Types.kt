package app.hexamon.cobblemon.core.domain

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant

/** Printing a configuration that contains this key shows a redacted placeholder. */
class SecretString private constructor(
    private val raw: String
) {
    fun isEmpty(): Boolean = raw.isEmpty()

    fun isNotEmpty(): Boolean = raw.isNotEmpty()

    fun hasExpectedKeyPrefix(): Boolean = raw.startsWith(EXPECTED_API_KEY_PREFIX)

    /** Only the HTTP client needs the raw key to build the Authorization header. */
    fun exposeForAuthHeader(): String = raw

    override fun toString(): String = REDACTED

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SecretString) return false
        return MessageDigest.isEqual(
            raw.toByteArray(StandardCharsets.UTF_8),
            other.raw.toByteArray(StandardCharsets.UTF_8)
        )
    }

    override fun hashCode(): Int = REDACTED.hashCode()

    companion object {
        const val REDACTED: String = "<redacted>"
        const val EXPECTED_API_KEY_PREFIX: String = "hxm_live_"

        val EMPTY: SecretString = SecretString("")

        fun of(value: String?): SecretString {
            val trimmed = value?.trim().orEmpty()
            return if (trimmed.isEmpty()) EMPTY else SecretString(trimmed)
        }
    }
}

enum class Side(
    val showdownId: String,
    val protoEnumName: String
) {
    P1("p1", "SIDE_P1"),
    P2("p2", "SIDE_P2");

    companion object {
        fun fromShowdownId(id: String): Side? =
            when (id.trim().lowercase()) {
                "p1" -> P1
                "p2" -> P2
                else -> null
            }

        fun fromProtoOrKey(raw: String?): Side? =
            when (raw?.trim()?.uppercase()) {
                "P1", "SIDE_P1" -> P1
                "P2", "SIDE_P2" -> P2
                else -> null
            }
    }
}

enum class SearchMode(
    val key: String,
    val protoEnumName: String
) {
    OFF("off", "SEARCH_MODE_OFF"),
    LIGHT("light", "SEARCH_MODE_LIGHT"),
    FULL("full", "SEARCH_MODE_FULL");

    companion object {
        fun fromWireOrKey(raw: String?): SearchMode? =
            when (raw?.trim()?.uppercase()) {
                "OFF", "SEARCH_MODE_OFF" -> OFF
                "LIGHT", "SEARCH_MODE_LIGHT" -> LIGHT
                "FULL", "SEARCH_MODE_FULL" -> FULL
                else -> null
            }
    }
}

sealed interface PolicyMode {
    data object Default : PolicyMode

    data object Greedy : PolicyMode

    data class Sampled(
        val temperature: Double
    ) : PolicyMode {
        init {
            require(temperature.isFinite() && temperature > 0.0 && temperature <= MAX_TEMPERATURE) {
                "Sampled temperature must be in (0.0, $MAX_TEMPERATURE], got $temperature"
            }
        }
    }

    companion object {
        const val MAX_TEMPERATURE: Double = 2.0
    }
}

enum class ModelStatus {
    AVAILABLE,
    OFFLINE,
    UNKNOWN;

    companion object {
        fun fromWire(raw: String?): ModelStatus =
            when (raw?.trim()?.uppercase()) {
                "AVAILABLE", "MODEL_STATUS_AVAILABLE" -> AVAILABLE
                "OFFLINE", "MODEL_STATUS_OFFLINE" -> OFFLINE
                else -> UNKNOWN
            }
    }
}

/**
 * Some battle mechanics have different names in Showdown and Cobblemon. For example, a
 * `terastallize` choice needs the `terastal` ID when we submit it to Cobblemon.
 */
enum class BattleGimmick(
    val showdownKeyword: String,
    val cobblemonId: String
) {
    MEGA("mega", "mega"),
    ULTRA("ultra", "ultra"),
    ZMOVE("zmove", "zmove"),
    DYNAMAX("dynamax", "max"),
    TERASTALLIZE("terastallize", "terastal");

    companion object {
        fun fromShowdownToken(token: String): BattleGimmick? =
            when (token.trim().lowercase()) {
                "mega" -> MEGA
                "ultra" -> ULTRA
                "zmove" -> ZMOVE
                "dynamax", "max" -> DYNAMAX
                "terastallize", "terastal" -> TERASTALLIZE
                else -> null
            }
    }
}

data class ModelInfo(
    val id: String,
    val displayName: String,
    val descriptor: String,
    val summary: String,
    val status: ModelStatus,
    val tier: String,
    val formatIds: List<String>,
    val searchModes: List<SearchMode>,
    val defaultPolicy: PolicyMode,
    val portrait: String = ""
) {
    val isAvailable: Boolean get() = status == ModelStatus.AVAILABLE

    fun findFormatId(requested: String): String? = formatIds.firstOrNull { it.equals(requested, ignoreCase = true) }
}

data class FormatInfo(
    val id: String,
    val displayName: String,
    val generation: Int,
    val openTeamSheets: Boolean,
    val bring: Int
)

data class CatalogSnapshot(
    val models: List<ModelInfo>,
    val formats: List<FormatInfo>,
    val fetchedAt: Instant
) {
    fun findModel(id: String): ModelInfo? = models.firstOrNull { it.id.equals(id, ignoreCase = true) }

    fun findFormat(id: String): FormatInfo? = formats.firstOrNull { it.id.equals(id, ignoreCase = true) }

    fun availableModels(): List<ModelInfo> = models.filter { it.isAvailable }

    companion object {
        val EMPTY: CatalogSnapshot =
            CatalogSnapshot(
                models = emptyList(),
                formats = emptyList(),
                fetchedAt = Instant.EPOCH
            )
    }
}

data class NpcBinding(
    val modelId: String? = null,
    val formatId: String? = null,
    val searchMode: SearchMode? = null,
    val policyMode: PolicyMode? = null,
    val targetElo: Int? = null,
    val boundAtEpochMillis: Long = 0L,
    val boundByName: String = "",
    val lastKnownNpcLabel: String = ""
) {
    init {
        if (targetElo != null) {
            require(targetElo == 0 || targetElo in MIN_TARGET_ELO..MAX_TARGET_ELO) {
                "targetElo must be 0 (full strength) or in $MIN_TARGET_ELO..$MAX_TARGET_ELO, got $targetElo"
            }
        }
    }

    companion object {
        const val MIN_TARGET_ELO: Int = 400
        const val MAX_TARGET_ELO: Int = 3000
        const val AUTO_FORMAT: String = "auto"
    }
}

data class ResolvedSessionSpec(
    val modelId: String,
    val formatId: String,
    val side: Side,
    val policy: PolicyMode,
    val search: SearchMode,
    val targetElo: Int
)

data class BattleDescriptor(
    val battleId: String,
    val generation: Int,
    val slotsPerActor: Int,
    val actorsPerSide: Int,
    val adjustLevel: Int,
    val teamSize: Int,
    val ruleSet: Set<String>,
    val ourSide: Side,
    val formatMod: String = "cobblemon",
    val opponentTeamSize: Int? = null
) {
    val isSupportedSeatGeometry: Boolean
        get() = actorsPerSide == 1 && slotsPerActor in 1..2

    val isSingles: Boolean
        get() = slotsPerActor == 1
}
