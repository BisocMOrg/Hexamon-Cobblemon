package app.hexamon.cobblemon.common.binding

import com.cobblemon.mod.common.entity.npc.NPCEntity
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.projectile.ProjectileUtil
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.HitResult
import java.util.UUID

object NpcTargetResolver {
    /**
     * Looks in each dimension's loaded chunks. A null result doesn't tell us whether the NPC has despawned
     * or the chunk is simply unloaded.
     */
    fun findLoaded(
        player: ServerPlayer,
        uuid: UUID
    ): NPCEntity? {
        for (level in player.serverLevel().server.allLevels) {
            val npc = level.getEntity(uuid) as? NPCEntity ?: continue
            if (npc.isAlive && !npc.isSpectator) return npc
        }
        return null
    }

    /** Select the first trainer in reach along the player's sight line, stopping at the first block. */
    fun findLookedAtNpc(
        player: ServerPlayer,
        reachBlocks: Double
    ): NPCEntity? {
        val eyePos = player.getEyePosition(1.0f)
        val lookVec = player.getViewVector(1.0f)
        val maxEnd = eyePos.add(lookVec.scale(reachBlocks))

        val blockHit =
            player.level().clip(
                ClipContext(
                    eyePos,
                    maxEnd,
                    ClipContext.Block.OUTLINE,
                    ClipContext.Fluid.NONE,
                    player
                )
            )
        val effectiveEnd = if (blockHit.type != HitResult.Type.MISS) blockHit.location else maxEnd
        val maxDistSq = eyePos.distanceToSqr(effectiveEnd)

        val searchBox =
            player.boundingBox
                .expandTowards(lookVec.scale(reachBlocks))
                .inflate(1.0, 1.0, 1.0)

        val hit =
            ProjectileUtil.getEntityHitResult(
                player,
                eyePos,
                effectiveEnd,
                searchBox,
                { entity -> entity is NPCEntity && !entity.isSpectator && entity.isAlive },
                maxDistSq
            )
        return hit?.entity as? NPCEntity
    }
}
