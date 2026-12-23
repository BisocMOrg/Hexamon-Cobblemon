package app.hexamon.cobblemon.common.client

import net.minecraft.client.gui.GuiGraphics
import app.hexamon.cobblemon.common.client.TrainerArt as Art

/** [TrainerScreen] passes the same label and bounds to these painters and to the clickable [StageButton]. */
internal object TrainerControls {
    fun drawPicker(
        graphics: GuiGraphics,
        area: Box,
        value: String,
        enabled: Boolean,
        hovered: Boolean,
        isModel: Boolean
    ) {
        if (!isModel) {
            area.fill(graphics, if (hovered) Art.hover else Art.desk)
            area.outline(graphics, if (hovered) Art.ink else Art.edge)
        }

        val inset = if (isModel) 0 else 7
        val font = if (isModel && area.w >= 118) Art.display else Art.ui
        val color = if (hovered) Art.accent else Art.ink
        val textWidth = area.w - inset - 14 // Reserve the right edge for the dropdown arrow.
        graphics.label(value, area.x + inset, area.center, textWidth, color, font)
        if (enabled) drawArrow(graphics, area, color)
    }

    private fun drawArrow(
        graphics: GuiGraphics,
        area: Box,
        color: Int
    ) {
        for (row in 0..3) {
            val y = area.center - 1 + row
            val left = area.end - 11 + row
            val right = area.end - 5 - row
            graphics.fill(left, y, left + 2, y + 1, color)
            graphics.fill(right, y, right + 2, y + 1, color)
        }
    }

    fun drawSearchChoice(
        graphics: GuiGraphics,
        area: Box,
        label: String,
        selected: Boolean,
        hovered: Boolean
    ) {
        val background =
            when {
                selected -> Art.ink
                hovered -> Art.hover
                else -> Art.hall
            }
        val foreground = if (selected) Art.desk else Art.muted
        area.fill(graphics, background)
        graphics.label(label, area.x, area.center, area.w, foreground, alignment = 0.5f)
    }

    fun drawAction(
        graphics: GuiGraphics,
        area: Box,
        label: String,
        primary: Boolean,
        enabled: Boolean,
        hovered: Boolean
    ) {
        val background =
            when {
                !enabled -> Art.line
                primary && hovered -> Art.redHover
                primary -> Art.red
                hovered -> Art.hover
                else -> Art.board
            }
        val foreground = if (enabled) Art.ink else Art.subtle
        area.fill(graphics, background)
        if (!primary) area.outline(graphics, if (hovered) Art.muted else Art.line)
        graphics.label(label, area.x + 4, area.center, area.w - 8, foreground, alignment = 0.5f)
    }
}
