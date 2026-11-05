package com.cdp.codpattern.snd.mixin;

import com.cdp.codpattern.core.throwable.ThrowableInventoryService;
import com.cdp.codpattern.core.throwable.ThrowableStopReason;
import com.cdp.codpattern.snd.event.SndWarmupActions;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = ThrowableInventoryService.class, remap = false)
abstract class SndThrowableMixin {
    @Inject(method = "startThrowableUse", at = @At("HEAD"), cancellable = true)
    private static void snd$start(ServerPlayer player, int slot, CallbackInfoReturnable<Boolean> result) {
        if (SndWarmupActions.combatBlocked(player)) result.setReturnValue(false);
    }

    @Inject(method = "stopThrowableUse", at = @At("HEAD"), cancellable = true)
    private static void snd$release(ServerPlayer player, ThrowableStopReason reason, CallbackInfo result) {
        if (SndWarmupActions.combatBlocked(player)) {
            player.stopUsingItem();
            ThrowableInventoryService.abortSession(player, true);
            result.cancel();
        }
    }
}
