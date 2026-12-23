package app.hexamon.cobblemon.common.command.brigadier.routes

import app.hexamon.cobblemon.common.binding.UnbindResult
import app.hexamon.cobblemon.common.command.brigadier.BrigadierAdapter
import app.hexamon.cobblemon.common.command.chat.CommandFeedback
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.commands.UnbindCommand
import com.mojang.brigadier.builder.ArgumentBuilder
import net.minecraft.commands.CommandSourceStack

@EntryPoint
internal object UnbindRoute : TargetRoute<UnbindCommand, UnbindResult>() {
    override fun configureTarget(
        parent: ArgumentBuilder<CommandSourceStack, *>,
        adapter: BrigadierAdapter,
        target: TrainerArgument
    ) {
        val unbind =
            action(adapter, { input ->
                UnbindCommand(target.bindingTarget(input.context, input.parsed))
            }) { request, result ->
                CommandFeedback.confirm(source, message(result, request.target.label))
            }
        parent.executes(unbind)
    }

    private fun message(
        result: UnbindResult,
        label: String
    ): String =
        when (result) {
            UnbindResult.CLASS_REMOVED -> "Unbound class · $label"
            UnbindResult.NPC_UNLOADED -> "$label · NPC override removed"
            UnbindResult.CLASS_RESTORED -> "$label · Class binding restored"
            UnbindResult.COBBLEMON_AI -> "$label · Cobblemon AI"
        }
}
