package app.hexamon.cobblemon.common.command.brigadier.suggestions

import app.hexamon.cobblemon.common.HexamonCobblemon
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.core.domain.CatalogSnapshot
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.SharedSuggestionProvider

/** A player can have permission to bind a trainer without being allowed to list the catalog. */
internal abstract class CatalogSuggestions : CommandSuggestions {
    @EntryPoint
    final override fun getSuggestions(
        context: CommandContext<CommandSourceStack>,
        builder: SuggestionsBuilder
    ) = SharedSuggestionProvider.suggest(options(context, HexamonCobblemon.catalogCache().current()), builder)

    protected abstract fun options(
        context: CommandContext<CommandSourceStack>,
        catalog: CatalogSnapshot
    ): List<String>
}
