package com.cdp.codpattern.snd.mixin;

import com.cdp.codpattern.snd.client.SndSpectatorClient;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MouseHandler.class)
abstract class SndSpectatorMouseMixin {
    @Shadow private double accumulatedDX;
    @Shadow private double accumulatedDY;
    @Inject(method = "turnPlayer", at = @At("HEAD"), cancellable = true)
    private void snd$lockSpectatorLook(CallbackInfo callback) {
        if (!SndSpectatorClient.controlled()) return;
        accumulatedDX = accumulatedDY = 0;
        SndSpectatorClient.enforceCamera();
        callback.cancel();
    }
}
