package app.hexamon.cobblemon.common.command.brigadier.routes

import app.hexamon.cobblemon.common.battle.SeriesStanding
import app.hexamon.cobblemon.common.battle.announceSeries
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.commands.StartSeriesCommand

@EntryPoint
internal object StartSeriesRoute : SimpleRoute<StartSeriesCommand, SeriesStanding>(
    { StartSeriesCommand(TrainerArgument.CROSSHAIR.npc(it.context, it.parsed)) },
    { _, standing -> context.player().announceSeries("${standing.summary()}. Challenge this trainer to play.") }
)
