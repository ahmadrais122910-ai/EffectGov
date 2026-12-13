package com.effectgov.mixin;

import com.effectgov.EffectGov;
import net.minecraft.client.particle.Particle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "net.minecraft.client.particle.ParticleEngine")
public abstract class MixinParticleBudget {
    @Inject(method = "add(Lnet/minecraft/client/particle/Particle;)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void eg$add(Particle p, CallbackInfo ci) {
        if (p != null && !EffectGov.allow(p.getClass())) ci.cancel();
    }
}
