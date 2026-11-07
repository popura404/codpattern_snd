package com.cdp.codpattern.snd.mixin;

import com.cdp.codpattern.snd.client.SndPlayerMarkers;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Minecraft.class)
abstract class SndTeammateOutlineMixin {
    @Inject(method = "shouldEntityAppearGlowing", at = @At("HEAD"), cancellable = true)
    private void snd$outlineTeammate(Entity entity, CallbackInfoReturnable<Boolean> result) {
        if (SndPlayerMarkers.hasTeammateOutline(entity)) result.setReturnValue(true);
    }
}
