package app.hexamon.cobblemon.common.client

import app.hexamon.cobblemon.common.network.TrainerModel
import app.hexamon.cobblemon.common.network.TrainerSelection
import app.hexamon.cobblemon.common.network.TrainerView
import app.hexamon.cobblemon.core.domain.NpcBinding
import net.minecraft.client.gui.GuiGraphics
import app.hexamon.cobblemon.common.client.TrainerArt as Art

/** Use the same availability text on the current model and in the picker. */
internal fun TrainerModel?.caption(): String =
    when {
        this == null -> "Unavailable"
        !available -> "Offline"
        !ready -> "No formats"
        else -> descriptor
    }

/** A null [id] follows the server default, even if another row names the same model today. */
internal data class TrainerChoice(
    val id: String?,
    val title: String,
    val detail: String,
    val chosen: Boolean,
    val enabled: Boolean = true,
    val portrait: String? = null
) {
    fun draw(
        g: GuiGraphics,
        b: Box,
        hot: Boolean
    ) {
        val background =
            when {
                hot -> Art.hover
                chosen -> Art.board
                else -> Art.desk
            }
        val titleColor =
            when {
                !enabled -> Art.subtle
                chosen -> Art.accent
                else -> Art.ink
            }
        b.fill(g, background)
        if (chosen) g.fill(b.x, b.y + 1, b.x + 2, b.bottom - 1, Art.accent)
        if (portrait != null) Art.portrait(g, portrait, b.x + 6, b.y + 1, 20)

        val textX = b.x + if (portrait == null) 9 else 32
        val textWidth = b.end - textX - 9
        val titleWidth = textWidth * 3 / 5
        val detailWidth = textWidth * 2 / 5
        g.label(title, textX, b.center, titleWidth, titleColor)
        g.label(detail, textX + titleWidth, b.center, detailWidth, Art.muted, alignment = 1f)
    }
}

internal object TrainerChoices {
    fun models(
        view: TrainerView,
        draft: TrainerSelection
    ): List<TrainerChoice> =
        buildList {
            val defaultModel: TrainerModel? = view.model(TrainerSelection())
            if (defaultModel != null) {
                add(
                    TrainerChoice(
                        id = null,
                        title = "Server default",
                        detail = defaultModel.name,
                        chosen = draft.model == null,
                        enabled = defaultModel.ready,
                        portrait = defaultModel.portrait
                    )
                )
            }
            for (entry in view.models) {
                val selected = entry.id.equals(draft.model, true)
                add(TrainerChoice(entry.id, entry.name, entry.caption(), selected, entry.ready, entry.portrait))
            }
        }

    /**
     * Switching models can make the server's default format unavailable. We leave it in the list
     * so the player can see which format they would inherit. With Auto, the server looks for
     * a unique match at the start of each battle.
     */
    fun formats(
        view: TrainerView,
        draft: TrainerSelection
    ): List<TrainerChoice> =
        buildList {
            val formats = view.model(draft)?.formats.orEmpty()
            val defaultFormat: String? = view.defaults.format
            val defaultAllowed =
                defaultFormat.equals(NpcBinding.AUTO_FORMAT, true) || formats.any { it.equals(defaultFormat, true) }
            add(
                TrainerChoice(
                    id = null,
                    title = "Server default",
                    detail = view.formatName(defaultFormat),
                    chosen = draft.format == null,
                    enabled = defaultAllowed
                )
            )
            val auto = NpcBinding.AUTO_FORMAT
            add(TrainerChoice(auto, "Auto", "Unique match only", draft.format.equals(auto, true)))
            formats.forEach { id ->
                add(TrainerChoice(id, view.formatName(id), id, id.equals(draft.format, true)))
            }
        }
}
