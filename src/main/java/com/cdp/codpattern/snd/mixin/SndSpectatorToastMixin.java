package com.cdp.codpattern.snd.mixin;

import com.cdp.codpattern.snd.client.SndSpectatorClient;
import com.cdp.codpattern.snd.hud.SndRoundResultHud;
import net.minecraft.client.gui.components.toasts.ToastComponent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ToastComponent.class)
abstract class SndSpectatorToastMixin {
    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void snd$keepDeathScreenClear(CallbackInfo callback) {
        if (SndSpectatorClient.hidesHud() || SndSpectatorClient.watchingBomb()
                || SndRoundResultHud.visibleResult().isPresent()) callback.cancel();
    }
}
