package app.hexamon.cobblemon.common.command.brigadier.routes

import app.hexamon.cobblemon.common.HexamonCobblemon
import app.hexamon.cobblemon.common.HexamonStatusSummary
import app.hexamon.cobblemon.common.command.chat.showStatus
import app.hexamon.cobblemon.common.command.cqrs.EntryPoint
import app.hexamon.cobblemon.common.command.cqrs.queries.StatusQuery

@EntryPoint
internal object StatusRoute : SimpleRoute<StatusQuery, HexamonStatusSummary>(
    { StatusQuery },
    { _, status -> chat.showStatus(status, HexamonCobblemon.catalogCache().lastError() != null) }
)
