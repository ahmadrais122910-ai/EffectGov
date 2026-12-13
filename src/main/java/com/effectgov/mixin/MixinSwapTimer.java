package com.effectgov.mixin;

import com.effectgov.EffectGov;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Mengukur lama swap buffer (menunggu GPU/vsync) untuk mendeteksi GPU-bound. */
@Mixin(targets = "com.mojang.blaze3d.platform.Window")
public abstract class MixinSwapTimer {
    @Inject(method = "updateDisplay", at = @At("HEAD"), require = 0)
    private void eg$swapBegin(CallbackInfo ci) { EffectGov.swapBegin(); }

    @Inject(method = "updateDisplay", at = @At("RETURN"), require = 0)
    private void eg$swapEnd(CallbackInfo ci) { EffectGov.swapEnd(); }
}
