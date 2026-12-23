package app.hexamon.cobblemon.common.command.chat

import app.hexamon.cobblemon.common.HexamonCobblemon
import app.hexamon.cobblemon.common.command.brigadier.routes.TrainerArgument.Companion.entityTarget
import app.hexamon.cobblemon.common.command.chat.ChatText.CRITICAL
import app.hexamon.cobblemon.common.command.chat.ChatText.MUTED
import app.hexamon.cobblemon.common.command.chat.ChatText.text
import app.hexamon.cobblemon.common.command.cqrs.commands.BindCommand
import app.hexamon.cobblemon.common.command.cqrs.queries.CatalogQuery
import app.hexamon.cobblemon.common.command.presentation.selectableSearchModes
import app.hexamon.cobblemon.core.catalog.FormatResolver
import app.hexamon.cobblemon.core.domain.CatalogSnapshot
import app.hexamon.cobblemon.core.domain.ModelInfo
import java.time.Instant

/**
 * Lists every model, including offline ones. If the player can bind the trainer they're looking at, they can
 * click a compatible model to fill in the command.
 */
internal fun ChatOutput.showModels(
    snapshot: CatalogSnapshot,
    page: Int
) {
    if (snapshot.fetchedAt == Instant.EPOCH) {
        val failed = HexamonCobblemon.catalogCache().lastError() != null
        val reason = if (failed) "Catalog refresh failed." else "Loading the catalog."
        context.reject("$reason Try /hexamon models again.")
    }
    val bind = destination(BindCommand::class.java)
    val target = if (visible(bind)) targetedNpc() else null
    showPage("Models", destination(CatalogQuery::class.java), page, snapshot.models) { model ->
        val formats = FormatResolver.supportedFormats(model, snapshot)
        val state = if (model.isAvailable) model.descriptor.ifBlank { "Available" } else model.status.name.lowercase()
        val name = label(model.displayName.ifBlank { model.id })
        val detail = modelDetails(model, formats.size)
        // Omitting the last argument would inherit the server's search setting, which can cost extra credits.
        val bindLink =
            if (target != null && model.isAvailable && formats.isNotEmpty()) {
                link(
                    name,
                    bind,
                    arguments = "${entityTarget(target.uuid)} ${model.id} auto off",
                    detail = "$detail\nTrainer  ${target.name.string}"
                )
            } else {
                null
            }
        entryRow(bindLink ?: text(name), state, detail, color = if (model.isAvailable) MUTED else CRITICAL)
    }
}

private fun modelDetails(
    model: ModelInfo,
    formatCount: Int
): String =
    buildList {
        add(model.id)
        if (model.summary.isNotBlank()) add(model.summary)
        add("$formatCount formats")
        val modes = model.selectableSearchModes()
        if (modes.isNotEmpty()) add("Search  " + modes.joinToString(" / ") { it.key })
    }.joinToString("\n")
