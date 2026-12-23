package app.hexamon.cobblemon.common.command.brigadier.routes

import app.hexamon.cobblemon.common.command.chat.ChatOutput
import app.hexamon.cobblemon.common.command.chat.showBindings
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.queries.BindingsQuery
import app.hexamon.cobblemon.common.command.cqrs.queries.BindingsResult

@EntryPoint
internal object ListRoute : PagedRoute<BindingsQuery, BindingsResult>(BindingsQuery, ChatOutput::showBindings)
