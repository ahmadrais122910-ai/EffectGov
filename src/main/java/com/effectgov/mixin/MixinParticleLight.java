package com.effectgov.mixin;

import com.effectgov.EffectGov;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Cache cahaya partikel beberapa frame: menghemat lookup light engine per-partikel per-frame. */
@Mixin(targets = "net.minecraft.client.particle.Particle")
public abstract class MixinParticleLight {
    @Unique private int eg$light;
    @Unique private long eg$frame = -1L;

    @Inject(method = "getLightCoords(F)I", at = @At("HEAD"), cancellable = true, require = 0)
    private void eg$head(float partialTick, CallbackInfoReturnable<Integer> cir) {
        EffectGov.cLightCalls++;
        int n = EffectGov.lightCacheFrames();
        if (n > 0 && eg$frame >= 0 && EffectGov.frames() - eg$frame < n) {
            EffectGov.cLightHit++;
            cir.setReturnValue(eg$light);
        }
    }

    @Inject(method = "getLightCoords(F)I", at = @At("RETURN"), require = 0)
    private void eg$ret(float partialTick, CallbackInfoReturnable<Integer> cir) {
        eg$light = cir.getReturnValue();
        eg$frame = EffectGov.frames();
    }
}
