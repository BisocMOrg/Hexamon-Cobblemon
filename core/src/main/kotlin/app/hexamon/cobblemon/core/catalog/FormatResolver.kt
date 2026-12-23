package app.hexamon.cobblemon.core.catalog

import app.hexamon.cobblemon.core.domain.BattleDescriptor
import app.hexamon.cobblemon.core.domain.CatalogSnapshot
import app.hexamon.cobblemon.core.domain.FormatInfo
import app.hexamon.cobblemon.core.domain.ModelInfo
import app.hexamon.cobblemon.core.domain.NpcBinding

/** Operators can see these reasons when a battle falls back to local AI. Keep team details private. */
enum class FormatRejection(
    val message: String
) {
    NO_CATALOG("The model and format catalog has not loaded."),
    MODEL_UNAVAILABLE("The selected model is missing or offline."),
    FORMAT_NOT_ADVERTISED("The selected model does not advertise this format."),
    INCOMPLETE_FORMAT("A matching catalog entry with valid generation and bring count is required."),
    UNSUPPORTED_GEOMETRY("The completion API requires doubles with one trainer per side."),
    GENERATION_MISMATCH("The selected format and battle generation differ."),
    TEAM_SIZE_MISMATCH("The parties or picked team size are incompatible with this format."),
    OPEN_TEAM_SHEETS("Cobblemon does not provide open team sheets to the completion session."),
    UNSUPPORTED_SERIES("Use a separate single-game format for each game of a series."),
    RULE_CONFLICT("The battle's declared rules conflict with the selected format."),
    AMBIGUOUS_FORMAT("Several formats match. Set a format on the trainer or in the server defaults."),
    NO_COMPATIBLE_FORMAT("No advertised format matches these battle rules.")
}

/** Exactly one of [formatId] and [reason] is present. */
class FormatResolution private constructor(
    val formatId: String?,
    val reason: FormatRejection?
) {
    internal constructor(format: FormatInfo) : this(format.id, null)

    internal constructor(rejection: FormatRejection) : this(null, rejection)
}

/** The editor lists formats a model supports. Once a battle starts, its rules narrow the choice further. */
object FormatResolver {
    /** If neither the trainer nor the server specifies a model, use the first available one or return an empty ID. */
    fun resolveModelId(
        requestedModelId: String?,
        defaultModelId: String,
        catalog: CatalogSnapshot
    ): String {
        val selected = requestedModelId?.trim().orEmpty().ifEmpty { defaultModelId.trim() }
        if (selected.isEmpty()) {
            return catalog.models
                .firstOrNull { it.isAvailable }
                ?.id
                .orEmpty()
        }
        return catalog.findModel(selected)?.id ?: selected
    }

    /** A missing choice inherits the configured format. An explicit "auto" selects per battle. */
    internal fun fixedFormatId(
        requestedFormatId: String?,
        defaultFormatId: String
    ): String? {
        val selected = requestedFormatId?.trim().orEmpty().ifEmpty { defaultFormatId.trim() }
        return selected.takeUnless { it.isEmpty() || it.equals(NpcBinding.AUTO_FORMAT, ignoreCase = true) }
    }

    /** Only offer formats the model advertises and the server can validate from the current catalog. */
    fun supportedFormats(
        model: ModelInfo,
        catalog: CatalogSnapshot
    ): List<FormatInfo> =
        if (model.isAvailable) {
            advertised(model, catalog).filter { FormatCompatibility.unsupported(it) == null }
        } else {
            emptyList()
        }

    /** A null ID means the battle needs local AI. [resolveFormat] gives the reason. */
    fun resolveFormatId(
        requestedFormatId: String?,
        defaultFormatId: String,
        modelId: String,
        battle: BattleDescriptor,
        catalog: CatalogSnapshot
    ): String? = resolveFormat(requestedFormatId, defaultFormatId, modelId, battle, catalog).formatId

    /** Check a fixed selection against both teams or require a unique compatible match for Auto. */
    fun resolveFormat(
        requestedFormatId: String?,
        defaultFormatId: String,
        modelId: String,
        battle: BattleDescriptor,
        catalog: CatalogSnapshot
    ): FormatResolution {
        if (catalog == CatalogSnapshot.EMPTY) return FormatResolution(FormatRejection.NO_CATALOG)
        val model = catalog.findModel(modelId)
        if (model == null || !model.isAvailable) return FormatResolution(FormatRejection.MODEL_UNAVAILABLE)
        val rules = FormatCompatibility(battle)
        rules.battleProblem()?.let { return FormatResolution(it) }

        val fixed = fixedFormatId(requestedFormatId, defaultFormatId)
        return if (fixed == null) {
            automatic(rules, advertised(model, catalog))
        } else {
            explicit(rules, model, fixed, catalog)
        }
    }

    private fun explicit(
        rules: FormatCompatibility,
        model: ModelInfo,
        fixed: String,
        catalog: CatalogSnapshot
    ): FormatResolution {
        FormatCompatibility.invalidId(fixed)?.let { return FormatResolution(it) }
        val id = model.findFormatId(fixed) ?: return FormatResolution(FormatRejection.FORMAT_NOT_ADVERTISED)
        val format = catalog.findFormat(id) ?: return FormatResolution(FormatRejection.INCOMPLETE_FORMAT)
        return rules.problem(format)?.let(::FormatResolution) ?: FormatResolution(format)
    }

    private fun advertised(
        model: ModelInfo,
        catalog: CatalogSnapshot
    ): List<FormatInfo> = model.formatIds.mapNotNull(catalog::findFormat).distinctBy { it.id }

    private fun automatic(
        rules: FormatCompatibility,
        formats: List<FormatInfo>
    ): FormatResolution {
        if (formats.isEmpty()) return FormatResolution(FormatRejection.INCOMPLETE_FORMAT)
        val byReason = formats.groupBy(rules::problem)
        val matches = byReason[null].orEmpty()
        return when (matches.size) {
            0 -> FormatResolution(byReason.keys.singleOrNull() ?: FormatRejection.NO_COMPATIBLE_FORMAT)
            1 -> FormatResolution(matches.single())
            else -> FormatResolution(FormatRejection.AMBIGUOUS_FORMAT)
        }
    }
}
