package app.hexamon.cobblemon.common.command.brigadier.routes

import app.hexamon.cobblemon.common.command.chat.ChatOutput
import app.hexamon.cobblemon.common.command.chat.showModels
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.queries.CatalogQuery
import app.hexamon.cobblemon.core.domain.CatalogSnapshot

@EntryPoint
internal object ModelsRoute : PagedRoute<CatalogQuery, CatalogSnapshot>(CatalogQuery, ChatOutput::showModels)
