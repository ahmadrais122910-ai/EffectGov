package com.effectgov.mixin;

import com.effectgov.EffectGov;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "net.minecraft.client.multiplayer.ClientLevel")
public abstract class MixinAnimateTick {
    @Inject(method = "animateTick(III)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void eg$anim(int x, int y, int z, CallbackInfo ci) {
        if (EffectGov.animateSkip()) ci.cancel();
    }
}
