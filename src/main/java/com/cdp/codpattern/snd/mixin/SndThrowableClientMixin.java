package com.cdp.codpattern.snd.mixin;

import com.cdp.codpattern.event.client.ThrowableClientInputHandler;
import com.cdp.codpattern.snd.client.SndWarmupClientActions;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = ThrowableClientInputHandler.class, remap = false)
abstract class SndThrowableClientMixin {
    @Inject(method = "canStartThrowableInput", at = @At("HEAD"), cancellable = true)
    private static void snd$prepare(LocalPlayer player, CallbackInfoReturnable<Boolean> result) {
        if (SndWarmupClientActions.combatBlocked(player)) result.setReturnValue(false);
    }
}
