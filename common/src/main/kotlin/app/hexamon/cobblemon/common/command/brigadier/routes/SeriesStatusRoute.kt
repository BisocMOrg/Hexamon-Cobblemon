package app.hexamon.cobblemon.common.command.brigadier.routes

import app.hexamon.cobblemon.common.battle.SeriesStanding
import app.hexamon.cobblemon.common.battle.announceSeries
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.queries.SeriesStatusQuery

@EntryPoint
internal object SeriesStatusRoute : SimpleRoute<SeriesStatusQuery, SeriesStanding>(
    { SeriesStatusQuery },
    { _, standing -> context.player().announceSeries(standing.summary()) }
)
