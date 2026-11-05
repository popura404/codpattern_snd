package com.cdp.codpattern.snd.mixin;

import com.cdp.codpattern.snd.client.SndWarmupClientActions;
import com.cdp.codpattern.snd.client.SndSpectatorClient;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keep local physics prediction still until the server releases the movement lock. */
@Mixin(Entity.class)
abstract class SndBombClientMovementMixin {
    @Inject(method = "move", at = @At("HEAD"), cancellable = true)
    private void snd$blockLocalBombPhysics(MoverType type, Vec3 movement, CallbackInfo callback) {
        Entity entity = (Entity) (Object) this;
        if (SndWarmupClientActions.movementBlocked(entity)
                || entity == Minecraft.getInstance().player && SndSpectatorClient.controlled()) {
            entity.setDeltaMovement(Vec3.ZERO);
            callback.cancel();
        }
    }
}
