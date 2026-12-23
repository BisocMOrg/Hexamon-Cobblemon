package app.hexamon.cobblemon.common.binding

import com.cobblemon.mod.common.entity.npc.NPCEntity
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.SectionPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.util.Mth
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Pose
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import kotlin.math.atan2

/**
 * Tries to place the player in front of the trainer. If that spot is blocked, [findSpot] checks nearby
 * blocks with a clear line of sight.
 */
internal object TrainerTravel {
    /** Returns null on arrival or a player-facing reason when the visit cannot be completed. */
    fun visit(
        player: ServerPlayer,
        npc: NPCEntity
    ): String? {
        // Decline teleporting if the player is dead or sleeping.
        if (!player.isAlive || player.isSleeping) return "You cannot teleport right now."

        // NPC in a different saved world or out of bounds.
        val level = npc.level() as? ServerLevel ?: return "Trainer is unavailable."
        if (!npc.isAlive || !level.worldBorder.isWithinBounds(npc.boundingBox)) return "Trainer is out of bounds."

        val destination = findSpot(level, player, npc) ?: return "No safe spot near this trainer."
        val look = npc.eyePosition.subtract(standingEyes(player, destination))
        val yaw = Mth.wrapDegrees(Math.toDegrees(atan2(-look.x, look.z)).toFloat())
        val pitch = Math.toDegrees(atan2(-look.y, look.horizontalDistance())).toFloat()

        // Teleport the player, and force them to look in the direction of the trainer when they teleport.
        player.teleportTo(level, destination.x, destination.y, destination.z, yaw, pitch)
        if (player.serverLevel() !== level || player.distanceToSqr(destination) > 1.0e-6) return "Teleport cancelled."
        player.setYHeadRot(yaw)
        player.deltaMovement = Vec3.ZERO
        player.resetFallDistance()
        return null
    }

    private fun findSpot(
        level: ServerLevel,
        player: ServerPlayer,
        npc: NPCEntity
    ): Vec3? {
        val origin = npc.blockPosition()
        val front = origin.relative(npc.direction, 2)
        val columns =
            BlockPos
                .betweenClosed(origin.offset(-2, 0, -2), origin.offset(2, 0, 2))
                .map { it.immutable() }
                .filter { it != origin }
                .sortedBy { it.distSqr(front) }
        for (dy in listOf(0, 1, -1)) {
            for (column in columns) {
                val feet = Vec3.atBottomCenterOf(column.above(dy))
                val box = player.getDimensions(Pose.STANDING).makeBoundingBox(feet)
                if (!loaded(level, box.minmax(npc.boundingBox)) || !safe(level, box, player)) continue
                val eyes = standingEyes(player, feet)
                val ray = ClipContext(eyes, npc.eyePosition, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)
                if (level.clip(ray).type == HitResult.Type.MISS) return feet
            }
        }
        return null
    }

    private fun standingEyes(
        player: ServerPlayer,
        feet: Vec3
    ): Vec3 = feet.add(0.0, player.getEyeHeight(Pose.STANDING).toDouble(), 0.0)

    // The line of sight can cross a chunk boundary even when the trainer and landing spot are close.
    // Check the whole area here and use the teleport overload that doesn't add a POST_TELEPORT ticket.
    private fun loaded(
        level: ServerLevel,
        area: AABB
    ): Boolean {
        val xs = SectionPos.blockToSectionCoord(area.minX)..SectionPos.blockToSectionCoord(area.maxX)
        val zs = SectionPos.blockToSectionCoord(area.minZ)..SectionPos.blockToSectionCoord(area.maxZ)
        return xs.all { x -> zs.all { z -> level.chunkSource.getChunkNow(x, z) != null } }
    }

    private fun safe(
        level: ServerLevel,
        box: AABB,
        player: ServerPlayer
    ): Boolean {
        val floor = BlockPos.containing(box.minX, box.minY, box.minZ).below()
        val top = BlockPos.containing(box.maxX, box.maxY, box.maxZ)
        if (!level.isInWorldBounds(floor) || !level.isInWorldBounds(top)) return false
        if (!level.worldBorder.isWithinBounds(box) || !level.noCollision(player, box)) return false
        if (level.getEntities(player, box) { it is LivingEntity && it.isAlive && !it.isSpectator }.isNotEmpty()) {
            return false
        }
        return BlockPos.betweenClosed(floor, top).all { pos ->
            val state = level.getBlockState(pos)
            when {
                !state.fluidState.isEmpty || EntityType.PLAYER.isBlockDangerous(state) -> false
                pos.y == floor.y -> state.isFaceSturdy(level, pos, Direction.UP)
                else -> state.isAir || state.`is`(Blocks.SHORT_GRASS) || state.`is`(Blocks.TALL_GRASS)
            }
        }
    }
}
