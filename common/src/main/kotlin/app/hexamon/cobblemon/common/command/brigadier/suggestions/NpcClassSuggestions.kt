package app.hexamon.cobblemon.common.command.brigadier.suggestions

import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import com.cobblemon.mod.common.api.npc.NPCClasses
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.SharedSuggestionProvider

@EntryPoint
internal object NpcClassSuggestions : CommandSuggestions {
    @EntryPoint
    override fun getSuggestions(
        context: CommandContext<CommandSourceStack>,
        builder: SuggestionsBuilder
    ) = SharedSuggestionProvider.suggestResource(NPCClasses.classes.map { it.id }, builder)
}
