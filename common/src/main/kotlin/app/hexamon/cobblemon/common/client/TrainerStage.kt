package app.hexamon.cobblemon.common.client

import app.hexamon.cobblemon.common.network.TrainerModel
import app.hexamon.cobblemon.common.network.TrainerSelection
import app.hexamon.cobblemon.common.network.TrainerTarget
import app.hexamon.cobblemon.common.network.TrainerView
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.screens.inventory.InventoryScreen
import net.minecraft.client.renderer.RenderType
import net.minecraft.world.entity.LivingEntity
import app.hexamon.cobblemon.common.client.TrainerArt as Art

/**
 * [TrainerScreen] rebuilds the layout when the player picks a model. The trainer can move
 * while the screen is open, so we look up the live portrait again on each draw.
 */
internal class TrainerStage(
    frame: Box,
    view: TrainerView,
    draft: TrainerSelection
) {
    private val trainer: TrainerTarget? = view.target
    private val emptyMessage: String = view.notice.ifEmpty { "Look at a trainer and run /hexamon." }
    private val modelHeading: String = if (draft.model == null) "AI MODEL  /  DEFAULT" else "AI MODEL"

    /** A saved model can disappear from the catalog between visits. */
    val model: TrainerModel? = view.model(draft)
    val layout: TrainerLayout = TrainerLayout(frame, model?.modes.orEmpty())

    fun draw(
        graphics: GuiGraphics,
        mouseX: Int,
        mouseY: Int
    ) {
        val target = trainer
        if (target == null) {
            val frame = layout.frame
            graphics.label(emptyMessage, frame.x + 10, frame.y + 108, frame.w - 20, Art.muted, alignment = 0.5f)
            return
        }

        drawBackdrop(graphics)
        drawLinkBadge(graphics)
        drawTrainer(graphics, target, mouseX, mouseY)
        drawModel(graphics)
        drawSettings(graphics)
    }

    private fun drawTrainer(
        graphics: GuiGraphics,
        target: TrainerTarget,
        mouseX: Int,
        mouseY: Int
    ) {
        drawTrainerPortrait(graphics, target, mouseX, mouseY)

        val x = layout.trainerTextX
        val width = layout.trainerTextWidth
        graphics.label("TRAINER", x, layout.headingY, width, Art.muted, Art.readout)
        graphics.label(target.name, x, layout.nameY, width, face = Art.display)
        graphics.label(target.source, x, layout.captionY, width, Art.muted)
    }

    /** The name between these labels is a button. [TrainerScreen] adds it over this background. */
    private fun drawModel(graphics: GuiGraphics) {
        val field = layout.modelField
        val captionColor = if (model?.ready == true) Art.muted else Art.warning
        graphics.label(modelHeading, field.x, layout.headingY, field.w, Art.muted, Art.readout)
        graphics.label(model.caption(), field.x, layout.captionY, field.w, captionColor)

        val portrait = layout.modelPortrait
        Art.portrait(graphics, model?.portrait.orEmpty(), portrait.x, portrait.y, portrait.w)
    }

    private fun drawSettings(graphics: GuiGraphics) {
        val strip = layout.settings
        graphics.fill(strip.x, layout.portraits.bottom, strip.end, strip.y, Art.red)
        strip.fill(graphics, Art.board)
        graphics.fill(strip.x, strip.bottom, strip.end, strip.bottom + 1, Art.line)

        val y = layout.settingsHeadingY
        val width = layout.settingsHeadingWidth
        graphics.label("BATTLE FORMAT", layout.formatField.x, y, width, Art.muted, Art.readout)

        val split = layout.searchDividerX ?: return
        graphics.fill(split, strip.y, split + 1, strip.bottom, Art.line)
        graphics.label("LOOKAHEAD SEARCH", split + 10, y, width, Art.muted, Art.readout)
    }

    /** The two gradients share the divider's edges so no gap shows through at the slant. */
    private fun drawBackdrop(graphics: GuiGraphics) {
        val band = layout.portraits
        val top = band.y.toFloat()
        val bottom = band.bottom.toFloat()
        val pose = graphics.pose().last().pose()
        val vertices = graphics.bufferSource().getBuffer(RenderType.gui())

        fun gradient(
            leftTop: Float,
            leftBottom: Float,
            rightTop: Float,
            rightBottom: Float,
            topColor: Int,
            bottomColor: Int
        ) {
            vertices.addVertex(pose, leftTop, top, 0f).setColor(topColor)
            vertices.addVertex(pose, leftBottom, bottom, 0f).setColor(bottomColor)
            vertices.addVertex(pose, rightBottom, bottom, 0f).setColor(bottomColor)
            vertices.addVertex(pose, rightTop, top, 0f).setColor(topColor)
        }

        val offset = band.h * 0.5f / Art.VERTICAL_PIXELS_PER_STEP
        val dividerTop = layout.dividerX + offset - 0.5f
        val dividerBottom = layout.dividerX - offset - 0.5f
        val left = band.x.toFloat()
        val right = band.end.toFloat()

        gradient(left, left, dividerTop, dividerBottom, Art.trainerTint, Art.hall)
        gradient(dividerTop, dividerBottom, dividerTop + 1f, dividerBottom + 1f, Art.edge, Art.edge)
        gradient(dividerTop + 1f, dividerBottom + 1f, right, right, Art.modelTint, Art.hall)
        graphics.flush()
    }

    private fun drawLinkBadge(graphics: GuiGraphics) {
        val x = layout.dividerX
        val y = layout.portraits.center
        Art.fillSlanted(graphics, x - 10, y - 8, 20, 16, Art.red)
        graphics.renderOutline(x - 6, y - 3, 6, 6, Art.ink)
        graphics.renderOutline(x + 1, y - 3, 6, 6, Art.ink)
        graphics.fill(x - 3, y - 1, x + 4, y + 1, Art.ink)
    }

    /**
     * If the NPC moves out of tracking range, we show the emblem. Minecraft can reuse its
     * numeric ID for a different entity, so check the UUID before drawing a portrait.
     */
    private fun drawTrainerPortrait(
        graphics: GuiGraphics,
        target: TrainerTarget,
        mouseX: Int,
        mouseY: Int
    ) {
        val bounds = layout.trainerPortrait
        val entity: LivingEntity? = Minecraft.getInstance().level?.getEntity(target.id) as? LivingEntity
        if (entity == null || entity.stringUUID != target.uuid) {
            val emblemY = bounds.center - bounds.w / 2 + 4
            Art.portrait(graphics, "emblem", bounds.x + 4, emblemY, bounds.w - 8)
            return
        }

        // Limit the head turn when the mouse moves across to the model picker.
        val scale = (78f / entity.bbHeight.coerceAtLeast(0.5f)).toInt().coerceIn(15, 75)
        val lookX = ((mouseX - bounds.x - bounds.w / 2) * 0.12f).coerceIn(-18f, 20f)
        val lookY = ((mouseY - bounds.center) * 0.08f).coerceIn(-8f, 10f)
        InventoryScreen.renderEntityInInventoryFollowsMouse(
            graphics,
            bounds.x,
            bounds.y,
            bounds.end,
            bounds.bottom,
            scale,
            0f,
            bounds.x + bounds.w / 2f + lookX,
            bounds.center + lookY,
            entity
        )
    }
}
