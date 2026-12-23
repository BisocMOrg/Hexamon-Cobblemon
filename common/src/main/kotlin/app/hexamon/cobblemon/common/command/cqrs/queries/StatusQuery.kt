package app.hexamon.cobblemon.common.command.cqrs.queries

import app.hexamon.cobblemon.common.HexamonCobblemon
import app.hexamon.cobblemon.common.HexamonStatusSummary
import app.hexamon.cobblemon.common.command.brigadier.MenuGroup
import app.hexamon.cobblemon.common.command.brigadier.SlashCommand
import app.hexamon.cobblemon.common.command.brigadier.routes.StatusRoute
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.Query
import app.hexamon.cobblemon.common.command.cqrs.QueryHandler
import app.hexamon.cobblemon.common.command.cqrs.RequestContext
import app.hexamon.cobblemon.common.command.cqrs.RequiresPermission
import app.hexamon.cobblemon.common.permission.HexamonPermission

@RequiresPermission(HexamonPermission.STATUS)
@SlashCommand(
    "status",
    StatusRoute::class,
    label = "Status",
    group = MenuGroup.BROWSE,
    order = 30,
    runOnClick = true
)
internal data object StatusQuery : Query<HexamonStatusSummary>

@EntryPoint
internal object StatusQueryHandler : QueryHandler<StatusQuery, HexamonStatusSummary> {
    @EntryPoint
    override fun handle(
        request: StatusQuery,
        context: RequestContext
    ): HexamonStatusSummary = HexamonCobblemon.statusSummary()
}
