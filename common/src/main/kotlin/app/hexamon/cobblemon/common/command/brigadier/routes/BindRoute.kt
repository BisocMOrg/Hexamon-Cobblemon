package app.hexamon.cobblemon.common.command.brigadier.routes

import app.hexamon.cobblemon.common.binding.BindingTarget
import app.hexamon.cobblemon.common.command.brigadier.BrigadierAdapter
import app.hexamon.cobblemon.common.command.brigadier.suggestions.FormatSuggestions
import app.hexamon.cobblemon.common.command.brigadier.suggestions.ModelSuggestions
import app.hexamon.cobblemon.common.command.brigadier.suggestions.SearchSuggestions
import app.hexamon.cobblemon.common.command.chat.CommandFeedback
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.RequestContext
import app.hexamon.cobblemon.common.command.cqrs.commands.BindCommand
import app.hexamon.cobblemon.core.domain.NpcBinding
import app.hexamon.cobblemon.core.domain.SearchMode
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.arguments.StringArgumentType.getString
import com.mojang.brigadier.builder.ArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands.argument

@EntryPoint
internal object BindRoute : TargetRoute<BindCommand, NpcBinding>() {
    override fun configureTarget(
        parent: ArgumentBuilder<CommandSourceStack, *>,
        adapter: BrigadierAdapter,
        target: TrainerArgument
    ) {
        fun bind(read: (RequestContext, CommandContext<CommandSourceStack>) -> NpcBinding) =
            action(adapter, { input ->
                val binding = read(input.context, input.parsed)
                BindCommand(target.bindingTarget(input.context, input.parsed), binding)
            }) { request, saved ->
                val selected = request.target
                val label = if (selected is BindingTarget.Class) "class ${selected.id}" else selected.label
                CommandFeedback.confirmBound(source, label, saved)
            }

        // `/hexamon bind` works on its own. Each extra argument overrides one more server default.
        val search =
            argument(BindingArguments.SEARCH, StringArgumentType.word())
                .suggests(adapter.suggestions(SearchSuggestions::class.java))
                .executes(
                    bind { context, parsed ->
                        val mode =
                            SearchMode.fromWireOrKey(getString(parsed, BindingArguments.SEARCH))
                                ?: context.reject("Choose a supported search mode with Tab.")
                        BindingArguments.selection(parsed).copy(searchMode = mode)
                    }
                )

        val format =
            argument(BindingArguments.FORMAT, StringArgumentType.word())
                .suggests(adapter.suggestions(FormatSuggestions::class.java))
                .executes(bind { _, parsed -> BindingArguments.selection(parsed) })
                .then(search)

        val model =
            argument(BindingArguments.MODEL, StringArgumentType.word())
                .suggests(adapter.suggestions(ModelSuggestions::class.java))
                .executes(bind { _, parsed -> NpcBinding(modelId = BindingArguments.modelId(parsed)) })
                .then(format)

        parent.executes(bind { _, _ -> NpcBinding() })
        parent.then(model)
    }
}
