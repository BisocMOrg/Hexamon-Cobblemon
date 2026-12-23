package app.hexamon.cobblemon.common.command.cqrs.queries

import app.hexamon.cobblemon.common.command.brigadier.CommandCatalog
import app.hexamon.cobblemon.common.command.brigadier.CommandRegistration
import app.hexamon.cobblemon.common.command.brigadier.SlashCommand
import app.hexamon.cobblemon.common.command.brigadier.routes.HelpRoute
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.Query
import app.hexamon.cobblemon.common.command.cqrs.QueryHandler
import app.hexamon.cobblemon.common.command.cqrs.RequestContext
import app.hexamon.cobblemon.common.command.cqrs.RequiresAnyPermission

@RequiresAnyPermission
@SlashCommand("help", HelpRoute::class, runOnClick = true)
internal data class HelpQuery(
    val catalog: CommandCatalog
) : Query<List<CommandRegistration>>

@EntryPoint
internal object HelpQueryHandler : QueryHandler<HelpQuery, List<CommandRegistration>> {
    @EntryPoint
    override fun handle(
        request: HelpQuery,
        context: RequestContext
    ) = request.catalog.visibleMenu(context.source.isPlayer, context::allowed)
}
