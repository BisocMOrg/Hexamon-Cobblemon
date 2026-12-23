package app.hexamon.cobblemon.common.command.cqrs.commands

import app.hexamon.cobblemon.common.battle.TrainerSeries
import app.hexamon.cobblemon.common.command.brigadier.MenuGroup
import app.hexamon.cobblemon.common.command.brigadier.SlashCommand
import app.hexamon.cobblemon.common.command.brigadier.routes.CancelSeriesRoute
import app.hexamon.cobblemon.common.command.cqrs.Command
import app.hexamon.cobblemon.common.command.cqrs.CommandHandler
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.RequestContext
import app.hexamon.cobblemon.common.command.cqrs.RequiresPermission
import app.hexamon.cobblemon.common.permission.HexamonPermission

/** Cancelling the series clears its score. The current battle can still finish. */
@RequiresPermission(HexamonPermission.INFO, playersOnly = true)
@SlashCommand(
    "series cancel",
    CancelSeriesRoute::class,
    label = "Cancel series",
    group = MenuGroup.SERIES,
    order = 30
)
internal data object CancelSeriesCommand : Command<Unit>

@EntryPoint
internal object CancelSeriesCommandHandler : CommandHandler<CancelSeriesCommand, Unit> {
    @EntryPoint
    override fun handle(
        request: CancelSeriesCommand,
        context: RequestContext
    ) {
        if (!TrainerSeries.cancel(context.player())) context.reject("No series.")
    }
}
