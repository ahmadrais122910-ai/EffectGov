package com.effectgov.mixin;

import com.effectgov.EffectGov;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "net.minecraft.client.renderer.entity.EntityRenderDispatcher")
public abstract class MixinEntityCull {
    @Inject(method = "shouldRender(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/culling/Frustum;DDD)Z",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void eg$cull(Entity e, Frustum f, double cx, double cy, double cz, CallbackInfoReturnable<Boolean> cir) {
        double lim = EffectGov.entityLimitSq();
        if (lim >= Double.MAX_VALUE || e instanceof Player || e.getBbWidth() >= 3.0f) return;
        double dx = e.getX() - cx, dy = e.getY() - cy, dz = e.getZ() - cz;
        if (dx * dx + dy * dy + dz * dz > lim) cir.setReturnValue(false);
    }
}
