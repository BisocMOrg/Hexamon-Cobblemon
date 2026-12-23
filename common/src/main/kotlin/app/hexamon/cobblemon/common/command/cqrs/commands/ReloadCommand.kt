package app.hexamon.cobblemon.common.command.cqrs.commands

import app.hexamon.cobblemon.common.HexamonCobblemon
import app.hexamon.cobblemon.common.command.brigadier.MenuGroup
import app.hexamon.cobblemon.common.command.brigadier.SlashCommand
import app.hexamon.cobblemon.common.command.brigadier.routes.ReloadRoute
import app.hexamon.cobblemon.common.command.cqrs.Command
import app.hexamon.cobblemon.common.command.cqrs.CommandHandler
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.RequestContext
import app.hexamon.cobblemon.common.command.cqrs.RequiresPermission
import app.hexamon.cobblemon.common.permission.HexamonPermission

/** Reloads server settings when no session is active and returns configuration warnings for the operator. */
@RequiresPermission(HexamonPermission.ADMIN)
@SlashCommand(
    "reload",
    ReloadRoute::class,
    label = "Reload",
    group = MenuGroup.ADMIN,
    order = 10
)
internal data object ReloadCommand : Command<List<String>>

@EntryPoint
internal object ReloadCommandHandler : CommandHandler<ReloadCommand, List<String>> {
    @EntryPoint
    override fun handle(
        request: ReloadCommand,
        context: RequestContext
    ): List<String> {
        val warnings = HexamonCobblemon.reload()
        return warnings ?: context.reject("Wait for active Hexamon battles to finish, then run /hexamon reload.")
    }
}
