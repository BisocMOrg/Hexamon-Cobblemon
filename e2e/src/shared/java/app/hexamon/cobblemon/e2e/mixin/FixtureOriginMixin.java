package app.hexamon.cobblemon.e2e.mixin;

import app.hexamon.cobblemon.core.config.ApiConfig;
import app.hexamon.cobblemon.e2e.FixtureEndpoint;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The first catalog request can run before the test gets a server tick. */
@Mixin(value = ApiConfig.class, remap = false)
public abstract class FixtureOriginMixin {
    @Inject(method = "getOrigin()Ljava/lang/String;", at = @At("HEAD"), cancellable = true, require = 1)
    private void hexamonFixtureOrigin(CallbackInfoReturnable<String> result) {
        result.setReturnValue(FixtureEndpoint.origin());
    }
}
