package com.cdp.codpattern.snd.mixin;

import com.cdp.codpattern.snd.client.SndSpectatorClient;
import net.minecraft.client.gui.components.spectator.SpectatorGui;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(SpectatorGui.class)
abstract class SndSpectatorGuiMixin {
    @Inject(method = {"renderHotbar", "renderTooltip"}, at = @At("HEAD"), cancellable = true)
    private void snd$hideFreeSpectatorControls(CallbackInfo callback) {
        if (SndSpectatorClient.controlled()) callback.cancel();
    }
}
