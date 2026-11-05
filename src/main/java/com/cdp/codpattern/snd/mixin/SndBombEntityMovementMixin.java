package com.cdp.codpattern.snd.mixin;

import com.cdp.codpattern.snd.event.SndWarmupActions;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Reject server physics displacement before it moves an active bomb operator. */
@Mixin(Entity.class)
abstract class SndBombEntityMovementMixin {
    @Inject(method = "move", at = @At("HEAD"), cancellable = true)
    private void snd$blockBombPhysics(MoverType type, Vec3 movement, CallbackInfo callback) {
        if ((Object) this instanceof ServerPlayer player && player.server.isSameThread()
                && SndWarmupActions.bombMovementBlocked(player)) {
            player.setDeltaMovement(Vec3.ZERO);
            callback.cancel();
        }
    }
}
