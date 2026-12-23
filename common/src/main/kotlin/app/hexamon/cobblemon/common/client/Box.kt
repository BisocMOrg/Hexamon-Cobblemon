package app.hexamon.cobblemon.common.client

import net.minecraft.client.gui.GuiGraphics

/** [center] is the y coordinate we use to align labels with their buttons. */
internal data class Box(
    val x: Int,
    val y: Int,
    val w: Int,
    val h: Int
) {
    val end: Int get() = x + w
    val bottom: Int get() = y + h
    val center: Int get() = y + h / 2

    fun fill(
        g: GuiGraphics,
        color: Int
    ): Unit = g.fill(x, y, end, bottom, color)

    fun outline(
        g: GuiGraphics,
        color: Int
    ): Unit = g.renderOutline(x, y, w, h, color)
}
