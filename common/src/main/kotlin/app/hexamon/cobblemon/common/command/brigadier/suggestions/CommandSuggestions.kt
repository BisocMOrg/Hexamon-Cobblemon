package app.hexamon.cobblemon.common.command.brigadier.suggestions

import com.mojang.brigadier.suggestion.SuggestionProvider
import net.minecraft.commands.CommandSourceStack

/** Implement this for arguments that get their Tab suggestions from the server. */
internal interface CommandSuggestions : SuggestionProvider<CommandSourceStack>
