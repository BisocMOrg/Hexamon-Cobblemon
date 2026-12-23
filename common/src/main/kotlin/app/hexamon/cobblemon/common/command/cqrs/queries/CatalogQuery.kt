package app.hexamon.cobblemon.common.command.cqrs.queries

import app.hexamon.cobblemon.common.HexamonCobblemon
import app.hexamon.cobblemon.common.command.brigadier.MenuGroup
import app.hexamon.cobblemon.common.command.brigadier.SlashCommand
import app.hexamon.cobblemon.common.command.brigadier.routes.ModelsRoute
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.Query
import app.hexamon.cobblemon.common.command.cqrs.QueryHandler
import app.hexamon.cobblemon.common.command.cqrs.RequestContext
import app.hexamon.cobblemon.common.command.cqrs.RequiresPermission
import app.hexamon.cobblemon.common.permission.HexamonPermission
import app.hexamon.cobblemon.core.domain.CatalogSnapshot

/** The first call can return an empty catalog while the server is still fetching the models. */
@RequiresPermission(HexamonPermission.MODELS)
@SlashCommand(
    "models",
    ModelsRoute::class,
    label = "Models",
    group = MenuGroup.BROWSE,
    order = 20,
    runOnClick = true
)
internal data object CatalogQuery : Query<CatalogSnapshot>

@EntryPoint
internal object CatalogQueryHandler : QueryHandler<CatalogQuery, CatalogSnapshot> {
    @EntryPoint
    override fun handle(
        request: CatalogQuery,
        context: RequestContext
    ): CatalogSnapshot = HexamonCobblemon.catalogCache().current()
}
