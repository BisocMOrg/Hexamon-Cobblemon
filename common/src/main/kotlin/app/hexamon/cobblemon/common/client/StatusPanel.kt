package app.hexamon.cobblemon.common.client

import app.hexamon.cobblemon.common.network.TrainerAction
import app.hexamon.cobblemon.common.network.TrainerRow
import net.minecraft.client.gui.GuiGraphics
import app.hexamon.cobblemon.common.client.TrainerArt as Art

private const val STATUS_ROW_HEIGHT = 21

/** Leaving this tab open doesn't poll the server. Click Refresh to get new readings. */
internal fun TrainerScreen.drawStatusPanel(box: Box) {
    val refreshArea = Box(box.end - 69, box.y + 36, 58, 20)
    simple(refreshArea, "Refresh", enabled = !waiting) { submit(TrainerAction.REFRESH) }
    val readings = view.status.orEmpty().take(6)
    paint { g ->
        readings.forEachIndexed { index, row ->
            val top = box.y + 60 + index * STATUS_ROW_HEIGHT
            g.drawReading(Box(box.x + 11, top, box.w - 22, STATUS_ROW_HEIGHT), row)
        }
    }
}

private fun GuiGraphics.drawReading(
    area: Box,
    row: TrainerRow
) {
    val valueColor =
        when (row.value) {
            "Missing", "OPEN", "HALF_OPEN" -> Art.warning
            else -> Art.muted
        }
    val labelWidth = area.w / 3
    fill(area.x, area.y, area.end, area.y + 1, Art.line)
    label(row.label, area.x, area.center, labelWidth)
    label(row.value, area.x + labelWidth, area.center, labelWidth * 2, valueColor, alignment = 1f)
}
