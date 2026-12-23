package app.hexamon.cobblemon.common.command.presentation

import app.hexamon.cobblemon.common.HexamonCobblemon
import app.hexamon.cobblemon.core.catalog.BindingRules
import app.hexamon.cobblemon.core.catalog.FormatResolver
import app.hexamon.cobblemon.core.domain.ModelInfo
import app.hexamon.cobblemon.core.domain.NpcBinding
import app.hexamon.cobblemon.core.domain.SearchMode

/** Resolves a saved binding against the current defaults so chat and the editor show the same model and format. */
internal class BindingLabels {
    private val defaults = HexamonCobblemon.currentConfig().defaults
    private val catalog = HexamonCobblemon.catalogCache().current()

    fun forBinding(binding: NpcBinding): BindingLabel {
        val id = FormatResolver.resolveModelId(binding.modelId, defaults.model, catalog)
        val model = catalog.findModel(id)
        val formatId = binding.formatId ?: defaults.format
        val format =
            catalog.findFormat(formatId)?.displayName ?: if (formatId == NpcBinding.AUTO_FORMAT) "Auto" else formatId
        val search =
            if (model.selectableSearchModes().isNotEmpty()) {
                BindingRules.safeSearch(binding.searchMode ?: defaults.search, model).key
            } else {
                null
            }
        return BindingLabel(
            modelId = id,
            name = model?.displayName?.takeIf { it.isNotBlank() } ?: id.ifBlank { "Auto" },
            portrait = model?.portrait.orEmpty(),
            formatId = formatId,
            format = format,
            search = search
        )
    }
}

/** An off-only model has no search choice to offer. */
internal fun ModelInfo?.selectableSearchModes(): List<SearchMode> {
    val modes = this?.takeIf { it.isAvailable }?.searchModes.orEmpty()
    return if (modes.any { it != SearchMode.OFF }) modes else emptyList()
}

internal data class BindingLabel(
    val modelId: String,
    val name: String,
    val portrait: String,
    val formatId: String,
    val format: String,
    val search: String?
)
