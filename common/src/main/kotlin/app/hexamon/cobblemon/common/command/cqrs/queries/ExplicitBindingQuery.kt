package app.hexamon.cobblemon.common.command.cqrs.queries

import app.hexamon.cobblemon.common.HexamonCobblemon
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.Query
import app.hexamon.cobblemon.common.command.cqrs.QueryHandler
import app.hexamon.cobblemon.common.command.cqrs.RequestContext
import app.hexamon.cobblemon.common.command.cqrs.RequiresPermission
import app.hexamon.cobblemon.common.permission.HexamonPermission
import app.hexamon.cobblemon.core.domain.NpcBinding
import java.util.UUID

/**
 * Looks up the trainer by UUID even if its chunk is unloaded. Returns null for a trainer that only inherits
 * a class default.
 */
@RequiresPermission(HexamonPermission.LIST)
internal data class ExplicitBindingQuery(
    val uuid: UUID
) : Query<NpcBinding?>

@EntryPoint
internal object ExplicitBindingQueryHandler : QueryHandler<ExplicitBindingQuery, NpcBinding?> {
    @EntryPoint
    override fun handle(
        request: ExplicitBindingQuery,
        context: RequestContext
    ): NpcBinding? = HexamonCobblemon.bindingService().getExplicitNpcBinding(request.uuid)
}
