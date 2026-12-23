package app.hexamon.cobblemon.common.command.cqrs.queries

import app.hexamon.cobblemon.common.HexamonCobblemon
import app.hexamon.cobblemon.common.command.brigadier.SlashCommand
import app.hexamon.cobblemon.common.command.brigadier.routes.ClassInfoRoute
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.Query
import app.hexamon.cobblemon.common.command.cqrs.QueryHandler
import app.hexamon.cobblemon.common.command.cqrs.RequestContext
import app.hexamon.cobblemon.common.command.cqrs.RequiresPermission
import app.hexamon.cobblemon.common.permission.HexamonPermission
import app.hexamon.cobblemon.core.domain.NpcBinding
import net.minecraft.resources.ResourceLocation

/** Looks up the saved default for a trainer class, even if the class is currently absent from the world. */
@RequiresPermission(HexamonPermission.INFO)
@SlashCommand(
    "info class",
    ClassInfoRoute::class,
    runOnClick = true
)
internal data class ClassInfoQuery(
    val id: ResourceLocation
) : Query<NpcBinding?>

@EntryPoint
internal object ClassInfoQueryHandler : QueryHandler<ClassInfoQuery, NpcBinding?> {
    @EntryPoint
    override fun handle(
        request: ClassInfoQuery,
        context: RequestContext
    ): NpcBinding? = HexamonCobblemon.bindingService().getClassBinding(request.id)
}
