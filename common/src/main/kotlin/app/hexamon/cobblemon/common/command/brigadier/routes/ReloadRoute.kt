package app.hexamon.cobblemon.common.command.brigadier.routes

import app.hexamon.cobblemon.common.command.chat.CommandFeedback
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.commands.ReloadCommand

@EntryPoint
internal object ReloadRoute : SimpleRoute<ReloadCommand, List<String>>(
    { ReloadCommand },
    { _, warnings ->
        CommandFeedback.confirm(source, "Config reloaded. Refreshing the catalog.")
        warnings.forEach { CommandFeedback.warn(source, it) }
    }
)
