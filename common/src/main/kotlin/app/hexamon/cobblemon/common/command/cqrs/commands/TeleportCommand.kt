package app.hexamon.cobblemon.common.command.cqrs.commands

import app.hexamon.cobblemon.common.binding.NpcTargetResolver
import app.hexamon.cobblemon.common.binding.TrainerTravel
import app.hexamon.cobblemon.common.command.cqrs.Command
import app.hexamon.cobblemon.common.command.cqrs.CommandHandler
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.RequestContext
import app.hexamon.cobblemon.common.command.cqrs.RequiresPermission
import app.hexamon.cobblemon.common.command.cqrs.queries.ExplicitBindingQuery
import app.hexamon.cobblemon.common.permission.HexamonPermission
import java.util.UUID

/**
 * The trainer may have moved since the player opened the list. We look up its current position when they
 * confirm.
 */
@RequiresPermission(HexamonPermission.TELEPORT, playersOnly = true)
internal data class TeleportCommand(
    val uuid: UUID
) : Command<String>

@EntryPoint
internal object TeleportCommandHandler : CommandHandler<TeleportCommand, String> {
    @EntryPoint
    override fun handle(
        request: TeleportCommand,
        context: RequestContext
    ): String {
        val player = context.player()
        context.send(ExplicitBindingQuery(request.uuid)) ?: context.reject("Binding no longer exists.")
        val npc =
            NpcTargetResolver.findLoaded(player, request.uuid)
                ?: context.reject("Trainer not found. Load the area and refresh.")
        TrainerTravel.visit(player, npc)?.let { context.reject(it) }
        return npc.name.string
    }
}
