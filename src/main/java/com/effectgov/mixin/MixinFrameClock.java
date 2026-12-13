package com.effectgov.mixin;

import com.effectgov.EffectGov;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "net.minecraft.client.Minecraft")
public abstract class MixinFrameClock {
    @Inject(method = "runTick(Z)V", at = @At("HEAD"), require = 0)
    private void eg$frame(boolean render, CallbackInfo ci) {
        EffectGov.frame();
    }
}
