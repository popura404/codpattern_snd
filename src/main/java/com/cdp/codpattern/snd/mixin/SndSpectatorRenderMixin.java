package com.cdp.codpattern.snd.mixin;

import com.cdp.codpattern.snd.client.SndSpectatorClient;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
abstract class SndSpectatorRenderMixin {
    @Inject(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/Minecraft;getOverlay()Lnet/minecraft/client/gui/screens/Overlay;", ordinal = 0))
    private void snd$renderDeathTransition(float partialTick, long nanoTime, boolean renderLevel, CallbackInfo callback) {
        if (renderLevel) SndSpectatorClient.render();
    }
}
