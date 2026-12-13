package com.effectgov.mixin;

import com.effectgov.EffectGov;
import org.lwjgl.opengl.GL11;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "com.mojang.blaze3d.opengl.GlStateManager")
public abstract class MixinGlTexParameter {
    @Inject(method = "_texParameter(III)V", at = @At("HEAD"), cancellable = true, require = 0)
    private static void eg$minFilter(int target, int pname, int param, CallbackInfo ci) {
        if (pname != 0x2801) return; // GL_TEXTURE_MIN_FILTER
        int p = EffectGov.cheapMip(param);
        if (p != param) { GL11.glTexParameteri(target, pname, p); ci.cancel(); }
    }
}
