package app.hexamon.cobblemon.core.catalog

import app.hexamon.cobblemon.core.config.DefaultsConfig
import app.hexamon.cobblemon.core.domain.CatalogSnapshot
import app.hexamon.cobblemon.core.domain.ModelInfo
import app.hexamon.cobblemon.core.domain.NpcBinding
import app.hexamon.cobblemon.core.domain.SearchMode

/** Chat and the editor apply the same server defaults before checking a proposed binding. */
object BindingRules {
    fun problem(
        binding: NpcBinding,
        defaults: DefaultsConfig,
        catalog: CatalogSnapshot
    ): String? {
        val search = binding.searchMode ?: defaults.search
        val format = FormatResolver.fixedFormatId(binding.formatId, defaults.format)
        if (format != null) FormatCompatibility.invalidId(format)?.let { return it.message }
        // Until the catalog loads, we can save a binding with search off but can't verify a paid mode.
        if (catalog == CatalogSnapshot.EMPTY) {
            return if (search == SearchMode.OFF) null else "Wait for the catalog to verify search '${search.key}'."
        }

        val modelId = FormatResolver.resolveModelId(binding.modelId, defaults.model, catalog)
        if (modelId.isBlank()) return "No Hexamon models are available."
        val model = catalog.findModel(modelId) ?: return "Unknown model '$modelId'. Check /hexamon models."
        val entry = format?.let(catalog::findFormat)
        return when {
            !model.isAvailable -> "${model.displayName} is currently offline."
            format != null && model.findFormatId(format) == null ->
                "${model.displayName} does not support format '$format'. Try auto."
            safeSearch(search, model) != search ->
                "${model.displayName} does not support search '${search.key}'. Try off."
            entry != null -> FormatCompatibility.unsupported(entry)?.message
            format != null -> FormatRejection.INCOMPLETE_FORMAT.message
            FormatResolver.supportedFormats(model, catalog).isEmpty() ->
                "${model.displayName} has no compatible formats."
            else -> null
        }
    }

    /** A model can lose a search mode after a binding is saved. Fall back to standard play if that happens. */
    fun safeSearch(
        requested: SearchMode,
        model: ModelInfo?
    ): SearchMode =
        if (model != null && model.isAvailable && requested in model.searchModes) requested else SearchMode.OFF
}
