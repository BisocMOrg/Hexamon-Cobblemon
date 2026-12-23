package app.hexamon.cobblemon.common.command.cqrs.queries

import app.hexamon.cobblemon.common.HexamonCobblemon
import app.hexamon.cobblemon.common.binding.ResolvedNpcBinding
import app.hexamon.cobblemon.common.command.brigadier.MenuGroup
import app.hexamon.cobblemon.common.command.brigadier.SlashCommand
import app.hexamon.cobblemon.common.command.brigadier.routes.InfoRoute
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.Query
import app.hexamon.cobblemon.common.command.cqrs.QueryHandler
import app.hexamon.cobblemon.common.command.cqrs.RequestContext
import app.hexamon.cobblemon.common.command.cqrs.RequiresPermission
import app.hexamon.cobblemon.common.permission.HexamonPermission
import com.cobblemon.mod.common.entity.npc.NPCEntity

/** Which binding applies to [npc]? A null result means Cobblemon handles its decisions. */
@RequiresPermission(HexamonPermission.INFO)
@SlashCommand(
    "info",
    InfoRoute::class,
    label = "Inspect",
    group = MenuGroup.TRAINER,
    order = 10,
    runOnClick = true
)
internal data class NpcInfoQuery(
    val npc: NPCEntity
) : Query<ResolvedNpcBinding?>

@EntryPoint
internal object NpcInfoQueryHandler : QueryHandler<NpcInfoQuery, ResolvedNpcBinding?> {
    @EntryPoint
    override fun handle(
        request: NpcInfoQuery,
        context: RequestContext
    ): ResolvedNpcBinding? = HexamonCobblemon.bindingService().resolveForNpc(request.npc)
}
