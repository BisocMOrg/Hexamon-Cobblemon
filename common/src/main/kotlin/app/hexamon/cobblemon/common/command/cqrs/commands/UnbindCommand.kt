package app.hexamon.cobblemon.common.command.cqrs.commands

import app.hexamon.cobblemon.common.HexamonCobblemon
import app.hexamon.cobblemon.common.binding.BindingTarget
import app.hexamon.cobblemon.common.binding.UnbindResult
import app.hexamon.cobblemon.common.command.brigadier.MenuGroup
import app.hexamon.cobblemon.common.command.brigadier.SlashCommand
import app.hexamon.cobblemon.common.command.brigadier.routes.UnbindRoute
import app.hexamon.cobblemon.common.command.cqrs.Command
import app.hexamon.cobblemon.common.command.cqrs.CommandHandler
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.RequestContext
import app.hexamon.cobblemon.common.command.cqrs.RequiresPermission
import app.hexamon.cobblemon.common.permission.HexamonPermission

/**
 * Removing a trainer's override can leave it using the default for its class. [UnbindResult] tells the
 * caller which settings took over.
 */
@RequiresPermission(HexamonPermission.UNBIND)
@SlashCommand(
    "unbind",
    UnbindRoute::class,
    label = "Unbind",
    group = MenuGroup.TRAINER,
    order = 30
)
internal data class UnbindCommand(
    val target: BindingTarget
) : Command<UnbindResult>

@EntryPoint
internal object UnbindCommandHandler : CommandHandler<UnbindCommand, UnbindResult> {
    @EntryPoint
    override fun handle(
        request: UnbindCommand,
        context: RequestContext
    ): UnbindResult {
        val target = request.target
        return HexamonCobblemon.bindingManager.unbind(target) ?: when (target) {
            is BindingTarget.Class -> context.reject("No binding for class ${target.id}.")
            is BindingTarget.Npc -> context.reject("${target.label} has no individual binding.")
        }
    }
}
