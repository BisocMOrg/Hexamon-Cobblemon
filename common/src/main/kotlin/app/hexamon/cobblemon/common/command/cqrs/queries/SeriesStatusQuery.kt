package app.hexamon.cobblemon.common.command.cqrs.queries

import app.hexamon.cobblemon.common.battle.SeriesStanding
import app.hexamon.cobblemon.common.battle.TrainerSeries
import app.hexamon.cobblemon.common.command.brigadier.MenuGroup
import app.hexamon.cobblemon.common.command.brigadier.SlashCommand
import app.hexamon.cobblemon.common.command.brigadier.routes.SeriesStatusRoute
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.Query
import app.hexamon.cobblemon.common.command.cqrs.QueryHandler
import app.hexamon.cobblemon.common.command.cqrs.RequestContext
import app.hexamon.cobblemon.common.command.cqrs.RequiresPermission
import app.hexamon.cobblemon.common.permission.HexamonPermission

/** The final score stays available until the player clears the series, starts another one or disconnects. */
@RequiresPermission(HexamonPermission.INFO, playersOnly = true)
@SlashCommand(
    "series status",
    SeriesStatusRoute::class,
    label = "Score",
    group = MenuGroup.SERIES,
    order = 20,
    runOnClick = true
)
internal data object SeriesStatusQuery : Query<SeriesStanding>

@EntryPoint
internal object SeriesStatusQueryHandler : QueryHandler<SeriesStatusQuery, SeriesStanding> {
    @EntryPoint
    override fun handle(
        request: SeriesStatusQuery,
        context: RequestContext
    ): SeriesStanding = TrainerSeries.status(context.player()) ?: context.reject("No series.")
}
