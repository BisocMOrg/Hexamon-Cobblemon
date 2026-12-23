package app.hexamon.cobblemon.common.command.brigadier.routes

import app.hexamon.cobblemon.common.command.brigadier.BrigadierAdapter
import app.hexamon.cobblemon.common.command.chat.showTrainerClass
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.queries.ClassInfoQuery
import app.hexamon.cobblemon.core.domain.NpcBinding
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import net.minecraft.commands.CommandSourceStack

@EntryPoint
internal object ClassInfoRoute : BrigadierRoute<ClassInfoQuery, NpcBinding?>() {
    @EntryPoint
    override fun configure(
        node: LiteralArgumentBuilder<CommandSourceStack>,
        adapter: BrigadierAdapter
    ) {
        val inspect =
            action(adapter, { ClassInfoQuery(TrainerArgument.classId(it.parsed)) }) { request, result ->
                chat.showTrainerClass(request.id, result)
            }
        node.then(classArgument(adapter).executes(inspect))
    }
}
