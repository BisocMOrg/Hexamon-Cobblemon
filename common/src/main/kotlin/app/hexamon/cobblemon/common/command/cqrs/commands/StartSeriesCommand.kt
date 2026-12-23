package app.hexamon.cobblemon.common.command.cqrs.commands

import app.hexamon.cobblemon.common.battle.SeriesStanding
import app.hexamon.cobblemon.common.battle.TrainerSeries
import app.hexamon.cobblemon.common.command.brigadier.MenuGroup
import app.hexamon.cobblemon.common.command.brigadier.SlashCommand
import app.hexamon.cobblemon.common.command.brigadier.routes.StartSeriesRoute
import app.hexamon.cobblemon.common.command.cqrs.Command
import app.hexamon.cobblemon.common.command.cqrs.CommandHandler
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.RequestContext
import app.hexamon.cobblemon.common.command.cqrs.RequiresPermission
import app.hexamon.cobblemon.common.command.cqrs.queries.SeriesStatusQuery
import app.hexamon.cobblemon.common.permission.HexamonPermission
import com.cobblemon.mod.common.entity.npc.NPCEntity

/** Sets up the scorecard. The player still has to challenge [npc] to start the first game. */
@RequiresPermission(HexamonPermission.INFO, playersOnly = true)
@SlashCommand(
    "series start",
    StartSeriesRoute::class,
    label = "Best of three",
    group = MenuGroup.SERIES,
    order = 10
)
internal data class StartSeriesCommand(
    val npc: NPCEntity
) : Command<SeriesStanding>

@EntryPoint
internal object StartSeriesCommandHandler : CommandHandler<StartSeriesCommand, SeriesStanding> {
    @EntryPoint
    override fun handle(
        request: StartSeriesCommand,
        context: RequestContext
    ): SeriesStanding {
        TrainerSeries.start(context.player(), request.npc)?.let { context.reject(it) }
        return context.send(SeriesStatusQuery)
    }
}
