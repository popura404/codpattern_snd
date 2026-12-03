package com.cdp.codpattern.snd.mixin;

import com.cdp.codpattern.snd.client.SndWarmupClientActions;
import com.tacz.guns.api.entity.ShootResult;
import com.tacz.guns.client.gameplay.LocalPlayerShoot;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = LocalPlayerShoot.class, remap = false)
abstract class SndShootClientMixin {
    @Shadow @Final private LocalPlayer player;

    // TaCZ can buffer a trigger pull, dry-fire or operate the bolt before posting GunShootEvent.
    @Inject(method = "shoot()Lcom/tacz/guns/api/entity/ShootResult;", at = @At("HEAD"), cancellable = true)
    private void snd$blockPreparationShot(CallbackInfoReturnable<ShootResult> result) {
        if (SndWarmupClientActions.blocked(player)) result.setReturnValue(ShootResult.FORGE_EVENT_CANCEL);
    }
}
