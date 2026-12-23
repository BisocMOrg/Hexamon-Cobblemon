package app.hexamon.cobblemon.common.command.cqrs.queries

import app.hexamon.cobblemon.common.HexamonCobblemon
import app.hexamon.cobblemon.common.command.brigadier.MenuGroup
import app.hexamon.cobblemon.common.command.brigadier.SlashCommand
import app.hexamon.cobblemon.common.command.brigadier.routes.ListRoute
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.Query
import app.hexamon.cobblemon.common.command.cqrs.QueryHandler
import app.hexamon.cobblemon.common.command.cqrs.RequestContext
import app.hexamon.cobblemon.common.command.cqrs.RequiresPermission
import app.hexamon.cobblemon.common.permission.HexamonPermission
import app.hexamon.cobblemon.core.domain.NpcBinding
import net.minecraft.resources.ResourceLocation
import java.util.UUID

/**
 * Includes saved bindings for trainers in unloaded chunks. Use [NpcInfoQuery] to find out which settings
 * apply to a particular live trainer.
 */
@RequiresPermission(HexamonPermission.LIST)
@SlashCommand(
    "list",
    ListRoute::class,
    label = "Bindings",
    group = MenuGroup.BROWSE,
    order = 10,
    runOnClick = true
)
internal data object BindingsQuery : Query<BindingsResult>

internal data class BindingsResult(
    val npcs: Map<UUID, NpcBinding>,
    val classes: Map<ResourceLocation, NpcBinding>
)

@EntryPoint
internal object BindingsQueryHandler : QueryHandler<BindingsQuery, BindingsResult> {
    @EntryPoint
    override fun handle(
        request: BindingsQuery,
        context: RequestContext
    ): BindingsResult {
        val service = HexamonCobblemon.bindingService()
        return BindingsResult(service.allNpcBindings(), service.allClassBindings())
    }
}
