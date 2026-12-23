package app.hexamon.cobblemon.common.command.brigadier.suggestions

import app.hexamon.cobblemon.common.command.brigadier.routes.BindingArguments
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.core.catalog.FormatResolver
import app.hexamon.cobblemon.core.domain.CatalogSnapshot
import app.hexamon.cobblemon.core.domain.NpcBinding
import com.mojang.brigadier.context.CommandContext
import net.minecraft.commands.CommandSourceStack

@EntryPoint
internal object FormatSuggestions : CatalogSuggestions() {
    override fun options(
        context: CommandContext<CommandSourceStack>,
        catalog: CatalogSnapshot
    ) = catalog.suggestedFormats(BindingArguments.modelId(context))
}

/** If none of the model's formats work here, Auto has nothing to choose from either. */
internal fun CatalogSnapshot.suggestedFormats(modelId: String): List<String> {
    val model = findModel(modelId) ?: return emptyList()
    val supported = FormatResolver.supportedFormats(model, this)
    if (supported.isEmpty()) return emptyList()
    return listOf(NpcBinding.AUTO_FORMAT) + supported.map { it.id }
}
