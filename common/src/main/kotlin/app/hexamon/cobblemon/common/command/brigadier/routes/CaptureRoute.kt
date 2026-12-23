package app.hexamon.cobblemon.common.command.brigadier.routes

import app.hexamon.cobblemon.common.command.chat.CommandFeedback
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.commands.SetCaptureCommand

internal abstract class CaptureRoute(
    enabled: Boolean
) : SimpleRoute<SetCaptureCommand, Unit>(
        { SetCaptureCommand(enabled) },
        { request, _ ->
            val state = if (request.enabled) "enabled" else "disabled"
            CommandFeedback.confirm(source, "Transcript capture $state.")
        }
    )

@EntryPoint
internal object EnableCaptureRoute : CaptureRoute(true)

@EntryPoint
internal object DisableCaptureRoute : CaptureRoute(false)
