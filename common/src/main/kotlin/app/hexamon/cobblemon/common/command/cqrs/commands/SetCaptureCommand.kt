package app.hexamon.cobblemon.common.command.cqrs.commands

import app.hexamon.cobblemon.common.HexamonCobblemon
import app.hexamon.cobblemon.common.command.brigadier.MenuGroup
import app.hexamon.cobblemon.common.command.brigadier.SlashCommand
import app.hexamon.cobblemon.common.command.brigadier.routes.DisableCaptureRoute
import app.hexamon.cobblemon.common.command.brigadier.routes.EnableCaptureRoute
import app.hexamon.cobblemon.common.command.cqrs.Command
import app.hexamon.cobblemon.common.command.cqrs.CommandHandler
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.RequestContext
import app.hexamon.cobblemon.common.command.cqrs.RequiresPermission
import app.hexamon.cobblemon.common.permission.HexamonPermission

/** Toggles server-side battle transcripts until the next configuration reload or restart. */
@RequiresPermission(HexamonPermission.ADMIN)
@SlashCommand(
    "capture on",
    EnableCaptureRoute::class,
    label = "Capture on",
    group = MenuGroup.ADMIN,
    order = 20
)
@SlashCommand(
    "capture off",
    DisableCaptureRoute::class,
    label = "Capture off",
    group = MenuGroup.ADMIN,
    order = 30
)
internal data class SetCaptureCommand(
    val enabled: Boolean
) : Command<Unit>

@EntryPoint
internal object SetCaptureCommandHandler : CommandHandler<SetCaptureCommand, Unit> {
    @EntryPoint
    override fun handle(
        request: SetCaptureCommand,
        context: RequestContext
    ) {
        HexamonCobblemon.setCaptureEnabled(request.enabled)
    }
}
