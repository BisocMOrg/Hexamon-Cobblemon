package app.hexamon.cobblemon.common.command.brigadier.routes

import app.hexamon.cobblemon.common.binding.ResolvedNpcBinding
import app.hexamon.cobblemon.common.command.brigadier.BrigadierAdapter
import app.hexamon.cobblemon.common.command.chat.showTrainer
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.queries.NpcInfoQuery
import com.mojang.brigadier.builder.ArgumentBuilder
import net.minecraft.commands.CommandSourceStack

@EntryPoint
internal object InfoRoute : TargetRoute<NpcInfoQuery, ResolvedNpcBinding?>(includeClass = false) {
    override fun configureTarget(
        parent: ArgumentBuilder<CommandSourceStack, *>,
        adapter: BrigadierAdapter,
        target: TrainerArgument
    ) {
        parent.executes(
            action(adapter, { NpcInfoQuery(target.npc(it.context, it.parsed)) }) { request, result ->
                chat.showTrainer(request.npc, result)
            }
        )
    }
}
