package com.effectgov.mixin;

import com.effectgov.EffectGov;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Saat tier berat, partikel tidak lagi menghitung tabrakan blok (mahal di CPU mobile). */
@Mixin(targets = "net.minecraft.client.particle.Particle")
public abstract class MixinParticlePhysics {
    @Shadow protected boolean hasPhysics;

    @Inject(method = "move(DDD)V", at = @At("HEAD"), require = 0)
    private void eg$move(double dx, double dy, double dz, CallbackInfo ci) {
        if (this.hasPhysics && EffectGov.skipParticlePhysics()) this.hasPhysics = false;
    }
}
