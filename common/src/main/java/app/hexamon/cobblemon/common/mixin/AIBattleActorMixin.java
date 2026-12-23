package app.hexamon.cobblemon.common.mixin;

import com.cobblemon.mod.common.api.battles.model.actor.AIBattleActor;
import app.hexamon.cobblemon.common.HexamonCobblemon;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Cobblemon asks for a move here. If Hexamon takes the turn, we cancel the original call.
 * If the request times out, the coordinator calls back into Cobblemon to pick a move locally.
 */
@Mixin(value = AIBattleActor.class, remap = false)
public abstract class AIBattleActorMixin {
    @Inject(method = "onChoiceRequested", at = @At("HEAD"), cancellable = true, remap = false)
    private void hexamon$onChoiceRequested(CallbackInfo ci) {
        AIBattleActor self = (AIBattleActor) (Object) this;
        if (HexamonCobblemon.interceptChoiceRequest(self)) {
            ci.cancel();
        }
    }
}
