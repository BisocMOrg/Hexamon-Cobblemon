package app.hexamon.cobblemon.common.command.brigadier.suggestions

import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.core.catalog.FormatResolver
import app.hexamon.cobblemon.core.domain.CatalogSnapshot
import com.mojang.brigadier.context.CommandContext
import net.minecraft.commands.CommandSourceStack

@EntryPoint
internal object ModelSuggestions : CatalogSuggestions() {
    override fun options(
        context: CommandContext<CommandSourceStack>,
        catalog: CatalogSnapshot
    ) = catalog.suggestedModels()
}

internal fun CatalogSnapshot.suggestedModels(): List<String> =
    models.filter { FormatResolver.supportedFormats(it, this).isNotEmpty() }.map { it.id }
