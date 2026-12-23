package app.hexamon.cobblemon.common.command.brigadier

import app.hexamon.cobblemon.common.command.CommandModule
import app.hexamon.cobblemon.common.command.HexamonCommand
import app.hexamon.cobblemon.common.command.brigadier.suggestions.CommandSuggestions
import app.hexamon.cobblemon.common.command.chat.CommandFeedback
import app.hexamon.cobblemon.common.command.chat.showMenu
import app.hexamon.cobblemon.common.command.cqrs.RequestContext
import app.hexamon.cobblemon.common.command.cqrs.RequestErrors
import app.hexamon.cobblemon.common.command.cqrs.queries.HelpQuery
import app.hexamon.cobblemon.common.command.editor.TrainerUi
import app.hexamon.cobblemon.common.permission.HexamonPermission
import app.hexamon.cobblemon.common.platform.HexamonPlatform
import com.mojang.brigadier.Command
import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.suggestion.SuggestionProvider
import com.mojang.brigadier.suggestion.Suggestions
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands.literal

/**
 * Builds the `/hexamon` tree from the registered paths. For `/hexamon series status`, Brigadier has to get
 * past `series` before checking `status`. We show the parent if the sender can use any of its children.
 */
internal class BrigadierAdapter(
    private val platform: HexamonPlatform,
    private val module: CommandModule
) {
    fun register(commands: CommandDispatcher<CommandSourceStack>) {
        val root =
            literal(HexamonCommand.ROOT)
                .requires { source -> HexamonPermission.entries.any { platform.hasPermission(source, it) } }
                .executes(
                    execute(HexamonCommand.ROOT) { input ->
                        if (!input.source.isPlayer || !TrainerUi.open(input.context)) {
                            input.chat.showMenu(input.context.send(HelpQuery(input.catalog)))
                        }
                    }
                )
        attachChildren(root, module.catalog.entries, depth = 0)
        commands.register(root)
    }

    private fun attachChildren(
        parent: LiteralArgumentBuilder<CommandSourceStack>,
        entries: List<CommandRegistration>,
        depth: Int
    ) {
        for ((word, branch) in entries.groupBy { it.words[depth] }) {
            check(parent.arguments.none { it.name == word }) { "Command path conflicts with argument '$word'" }
            val node =
                literal(word).requires { source ->
                    branch.any { entry -> entry.access.allows(source.isPlayer) { platform.hasPermission(source, it) } }
                }
            val leaf = branch.singleOrNull { it.words.size == depth + 1 }
            leaf?.route?.configure(node, this)
            attachChildren(node, branch.filter { it.words.size > depth + 1 }, depth + 1)
            parent.then(node)
        }
    }

    /**
     * A missing provider fails registration. If the lookup itself fails while the player is typing, Tab
     * returns no suggestions.
     */
    fun suggestions(type: Class<out CommandSuggestions>): SuggestionProvider<CommandSourceStack> {
        val provider = module.suggestions(type)
        return SuggestionProvider { input, builder ->
            RequestErrors.guardFuture(type.simpleName, Suggestions::empty) {
                provider.getSuggestions(input, builder)
            }
        }
    }

    /**
     * Brigadier still reports syntax errors with the cursor position. Other failures go through
     * [RequestErrors].
     */
    fun execute(
        operation: String,
        action: (CommandInput) -> Unit
    ): Command<CommandSourceStack> =
        Command { parsed ->
            RequestErrors.guard(operation, { CommandFeedback.fail(parsed.source, it) }) {
                val context = RequestContext(parsed.source, platform, module.dispatcher)
                action(CommandInput(context, parsed, module.catalog))
                Command.SINGLE_SUCCESS
            }
        }
}
