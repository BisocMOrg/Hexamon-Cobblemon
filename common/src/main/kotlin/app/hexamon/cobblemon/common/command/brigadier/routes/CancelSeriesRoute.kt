package app.hexamon.cobblemon.common.command.brigadier.routes

import app.hexamon.cobblemon.common.battle.announceSeries
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.commands.CancelSeriesCommand

@EntryPoint
internal object CancelSeriesRoute : SimpleRoute<CancelSeriesCommand, Unit>(
    { CancelSeriesCommand },
    { _, _ -> context.player().announceSeries("Series cleared.") }
)
