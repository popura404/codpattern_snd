package com.cdp.codpattern.snd.mixin;

import com.cdp.codpattern.snd.client.SndPlayerMarkers;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Entity.class)
abstract class SndTeammateOutlineColorMixin {
    @Inject(method = "getTeamColor", at = @At("HEAD"), cancellable = true)
    private void snd$whiteTeammateOutline(CallbackInfoReturnable<Integer> result) {
        if (SndPlayerMarkers.hasTeammateOutline((Entity) (Object) this)) result.setReturnValue(0xFFFFFF);
    }
}
