package app.hexamon.cobblemon.common.command.brigadier.suggestions

import app.hexamon.cobblemon.common.command.brigadier.routes.BindingArguments
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.presentation.selectableSearchModes
import app.hexamon.cobblemon.core.domain.CatalogSnapshot
import app.hexamon.cobblemon.core.domain.NpcBinding
import com.mojang.brigadier.context.CommandContext
import net.minecraft.commands.CommandSourceStack

@EntryPoint
internal object SearchSuggestions : CatalogSuggestions() {
    override fun options(
        context: CommandContext<CommandSourceStack>,
        catalog: CatalogSnapshot
    ) = catalog.suggestedSearchModes(BindingArguments.selection(context))
}

/** The player may have typed an unknown format by hand. Check it before suggesting a search mode. */
internal fun CatalogSnapshot.suggestedSearchModes(selection: NpcBinding): List<String> {
    val id = selection.modelId ?: return emptyList()
    if (suggestedFormats(id).none { it.equals(selection.formatId, ignoreCase = true) }) return emptyList()
    return findModel(id).selectableSearchModes().map { it.key }
}
