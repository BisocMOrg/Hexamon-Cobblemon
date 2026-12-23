package app.hexamon.cobblemon.common.client

import app.hexamon.cobblemon.common.HexamonCobblemon
import com.mojang.blaze3d.systems.RenderSystem
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation

/** Colors, fonts and textures shared by the trainer editor and its pickers. */
internal object TrainerArt {
    val ink: Int = 0xFFF2F2EF.toInt()
    val muted: Int = 0xFFB5B8C0.toInt()
    val subtle: Int = 0xFF989DA7.toInt()

    val desk: Int = 0xFF111317.toInt()
    val hall: Int = 0xFF08090B.toInt()
    val board: Int = 0xFF171A21.toInt()
    val line: Int = 0xFF282C36.toInt()
    val edge: Int = 0xFF626978.toInt()
    val hover: Int = 0xFF292F3A.toInt()
    const val SHADOW: Int = 0x54000000

    val trainerTint: Int = 0xFF1C2630.toInt()
    val modelTint: Int = 0xFF291B22.toInt()

    val red: Int = 0xFFC9282E.toInt()
    val redHover: Int = 0xFFE1373D.toInt()
    val accent: Int = 0xFFF2645E.toInt()
    val warning: Int = 0xFFF5904C.toInt()

    val display: ResourceLocation = resource("display")
    val readout: ResourceLocation = resource("readout")
    val ui: ResourceLocation = resource("ui")

    private val textures: Map<String, ResourceLocation> =
        listOf(
            "emblem",
            "weave",
            "braid",
            "balance",
            "fan",
            "fold",
            "focus",
            "tandem",
            "scatter"
        ).associateWith { resource("textures/gui/$it.png") }

    private fun resource(path: String): ResourceLocation =
        ResourceLocation.fromNamespaceAndPath(HexamonCobblemon.MOD_ID, path)

    fun drawFrame(
        graphics: GuiGraphics,
        frame: Box
    ) {
        graphics.fill(frame.x - 2, frame.y + 3, frame.end + 2, frame.bottom + 3, SHADOW)
        frame.fill(graphics, desk)
        graphics.fill(frame.x, frame.y + 30, frame.end, frame.y + 31, line)

        portrait(graphics, "emblem", frame.x + 8, frame.y + 4, 22)
        graphics.label("HEXAMON", frame.x + 32, frame.y + 15, 73, face = display)
        fillSlanted(graphics, frame.x + 101, frame.y + 17, 3, 3, accent)
    }

    /** A server may list a newer model before this client has its artwork. Use the emblem in that case. */
    fun portrait(
        g: GuiGraphics,
        key: String,
        x: Int,
        y: Int,
        size: Int
    ) {
        val texture: ResourceLocation = textures[key] ?: textures.getValue("emblem")
        RenderSystem.enableBlend()
        g.blit(texture, x, y, size, size, 0f, 0f, 1, 1, 1, 1)
        RenderSystem.disableBlend()
    }

    /** The badge and divider shift one pixel left for every seven pixels down. */
    const val VERTICAL_PIXELS_PER_STEP: Int = 7

    fun fillSlanted(
        g: GuiGraphics,
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        color: Int
    ) {
        for (dy in 0 until height) {
            val start = x + (height / 2 - dy) / VERTICAL_PIXELS_PER_STEP
            g.fill(start, y + dy, start + width, y + dy + 1, color)
        }
    }
}

/** Fit the label and its ellipsis in [face] before aligning the text that remains. */
internal fun GuiGraphics.label(
    text: String,
    x: Int,
    center: Int,
    width: Int,
    color: Int = TrainerArt.ink,
    face: ResourceLocation = TrainerArt.ui,
    alignment: Float = 0f
) {
    if (width <= 0) return
    val font = Minecraft.getInstance().font

    fun styled(value: String): Component = Component.literal(value).withStyle { it.withFont(face) }
    val full = styled(text)
    val visible: Component =
        if (font.width(full) > width) {
            val cropped = font.substrByWidth(full, (width - font.width(styled("…"))).coerceAtLeast(0))
            styled(cropped.string + "…")
        } else {
            full
        }
    val offset = ((width - font.width(visible)) * alignment).toInt()

    // The fonts have different ascents, so the same baseline would leave the labels uneven.
    val baseline =
        when (face) {
            TrainerArt.display -> 5
            TrainerArt.readout -> 3
            else -> 4
        }
    drawString(font, visible, x + offset, center + baseline - 7, color, false)
}
