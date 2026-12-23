package app.hexamon.cobblemon.common.command.cqrs.commands

import app.hexamon.cobblemon.common.HexamonCobblemon
import app.hexamon.cobblemon.common.binding.BindingTarget
import app.hexamon.cobblemon.common.command.brigadier.MenuGroup
import app.hexamon.cobblemon.common.command.brigadier.SlashCommand
import app.hexamon.cobblemon.common.command.brigadier.routes.BindRoute
import app.hexamon.cobblemon.common.command.cqrs.Command
import app.hexamon.cobblemon.common.command.cqrs.CommandHandler
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.RequestContext
import app.hexamon.cobblemon.common.command.cqrs.RequiresPermission
import app.hexamon.cobblemon.common.permission.HexamonPermission
import app.hexamon.cobblemon.core.catalog.BindingRules
import app.hexamon.cobblemon.core.domain.NpcBinding
import com.cobblemon.mod.common.api.npc.NPCClasses

/** Omitted settings keep following the server defaults, even if an operator changes them later. */
@RequiresPermission(HexamonPermission.BIND)
@SlashCommand(
    "bind",
    BindRoute::class,
    label = "Bind",
    group = MenuGroup.TRAINER,
    order = 20
)
internal data class BindCommand(
    val target: BindingTarget,
    val binding: NpcBinding
) : Command<NpcBinding>

@EntryPoint
internal object BindCommandHandler : CommandHandler<BindCommand, NpcBinding> {
    @EntryPoint
    override fun handle(
        request: BindCommand,
        context: RequestContext
    ): NpcBinding {
        val (target, binding) = request
        if (target is BindingTarget.Class && NPCClasses.getByIdentifier(target.id) == null) {
            context.reject("Unknown trainer class ${target.id}.")
        }
        if (binding.modelId?.isBlank() == true || binding.formatId?.isBlank() == true) {
            context.reject("Invalid selection.")
        }
        // A player with bind access can use a model ID even if they can't run /hexamon models.
        val defaults = HexamonCobblemon.currentConfig().defaults
        val catalog = HexamonCobblemon.catalogCache().current()
        BindingRules.problem(binding, defaults, catalog)?.let { context.reject(it) }
        return HexamonCobblemon.bindingManager.bind(target, binding, context.source.textName)
            ?: context.reject("Couldn't save the binding. World data is unavailable.")
    }
}
