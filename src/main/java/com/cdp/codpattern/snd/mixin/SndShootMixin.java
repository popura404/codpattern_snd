package com.cdp.codpattern.snd.mixin;

import com.cdp.codpattern.snd.event.SndWarmupActions;
import com.tacz.guns.api.entity.ShootResult;
import com.tacz.guns.entity.shooter.LivingEntityShoot;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.Supplier;

@Mixin(value = LivingEntityShoot.class, remap = false)
abstract class SndShootMixin {
    @Shadow @Final private LivingEntity shooter;

    // GunShootEvent occurs after TaCZ may move a cartridge from the magazine into the chamber.
    @Inject(method = "shoot(Ljava/util/function/Supplier;Ljava/util/function/Supplier;J)Lcom/tacz/guns/api/entity/ShootResult;",
            at = @At("HEAD"), cancellable = true)
    private void snd$prepare(Supplier<Float> pitch, Supplier<Float> yaw, long timestamp,
                             CallbackInfoReturnable<ShootResult> result) {
        if (SndWarmupActions.combatBlocked(shooter)) result.setReturnValue(ShootResult.FORGE_EVENT_CANCEL);
    }
}
