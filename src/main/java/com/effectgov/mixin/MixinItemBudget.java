package com.effectgov.mixin;

import com.effectgov.EffectGov;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Prioritas 500 agar jalan sebelum ItemPhysic Lite (default 1000) yang juga meng-cancel submit. */
@Mixin(targets = "net.minecraft.client.renderer.entity.ItemEntityRenderer", priority = 500)
public abstract class MixinItemBudget {
    @Inject(method = "submit(Lnet/minecraft/client/renderer/entity/state/ItemEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void eg$item(CallbackInfo ci) {
        if (!EffectGov.allowItem()) ci.cancel();
    }
}
