package app.hexamon.cobblemon.common.client

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.components.Button
import net.minecraft.network.chat.Component

/** Minecraft handles clicks, keyboard focus and narration. [paint] changes how the button looks. */
internal class StageButton(
    title: String,
    private val area: Box,
    private val paint: (GuiGraphics, Box, Boolean) -> Unit,
    action: () -> Unit
) : Button(area.x, area.y, area.w, area.h, Component.literal(title), OnPress { action() }, DEFAULT_NARRATION) {
    override fun renderWidget(
        g: GuiGraphics,
        mouseX: Int,
        mouseY: Int,
        partialTick: Float
    ) {
        paint(g, area, active && isHoveredOrFocused)
        if (isFocused && Minecraft.getInstance().lastInputType.isKeyboard) area.outline(g, TrainerArt.ink)
    }
}
