package com.cdp.codpattern.snd.mixin;

import com.cdp.codpattern.snd.client.SndBombClientInput;
import com.tacz.guns.client.input.FireSelectKey;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = FireSelectKey.class, remap = false)
abstract class SndBombFireSelectMixin {
    // TaCZ handles raw keyboard and mouse events for fire select, whose default is also G.
    @Inject(method = "doFireSelectLogic", at = @At("HEAD"), cancellable = true)
    private static void snd$preferBombDrop(CallbackInfo callback) {
        if (SndBombClientInput.usesDropKey(FireSelectKey.FIRE_SELECT_KEY.getKey())) callback.cancel();
    }
}
