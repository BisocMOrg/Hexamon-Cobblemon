package app.hexamon.cobblemon.common.mixin;

import app.hexamon.cobblemon.common.HexamonCobblemon;
import com.cobblemon.mod.common.entity.npc.NPCEntity;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * A binding to a particular trainer stops that NPC from despawning. A class binding can cover
 * every trainer in the world, so we only check for a saved entry under this NPC's UUID.
 */
@Mixin(NPCEntity.class)
public abstract class NpcPersistenceMixin {
    @Inject(method = "isPersistenceRequired()Z", at = @At("RETURN"), cancellable = true)
    private void hexamon$keepBoundTrainer(CallbackInfoReturnable<Boolean> result) {
        if (result.getReturnValueZ()) return;
        NPCEntity npc = (NPCEntity) (Object) this;
        if (npc.level() instanceof ServerLevel level && level.getServer().isSameThread()
                && HexamonCobblemon.INSTANCE.bindingService().getExplicitNpcBinding(npc.getUUID()) != null) {
            result.setReturnValue(true);
        }
    }
}
