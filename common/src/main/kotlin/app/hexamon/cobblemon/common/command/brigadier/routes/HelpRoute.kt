package app.hexamon.cobblemon.common.command.brigadier.routes

import app.hexamon.cobblemon.common.command.brigadier.CommandRegistration
import app.hexamon.cobblemon.common.command.chat.showMenu
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.queries.HelpQuery

/** `/hexamon help` opens chat even when the player has the graphical editor installed. */
@EntryPoint
internal object HelpRoute : SimpleRoute<HelpQuery, List<CommandRegistration>>(
    { HelpQuery(it.catalog) },
    { _, menu -> chat.showMenu(menu) }
)
