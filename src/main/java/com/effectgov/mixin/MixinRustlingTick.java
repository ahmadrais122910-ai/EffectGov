package com.effectgov.mixin;

import com.effectgov.EffectGov;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "com.pockyl.rustling_leaves.client.LeafManager")
public abstract class MixinRustlingTick {
    @Inject(method = "onClientTick()V", at = @At("HEAD"), cancellable = true, require = 0)
    private static void eg$tick(CallbackInfo ci) {
        if (EffectGov.skipLeafTick()) ci.cancel();
    }
}
