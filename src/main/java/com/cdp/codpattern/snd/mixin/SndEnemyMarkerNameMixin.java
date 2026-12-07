package com.cdp.codpattern.snd.mixin;

import com.cdp.codpattern.client.ClientMatchState;
import com.cdp.codpattern.client.render.CombatMarkerWorldRenderer;
import com.cdp.codpattern.snd.SndAddon;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(value = CombatMarkerWorldRenderer.class, remap = false)
abstract class SndEnemyMarkerNameMixin {
    // The main mod's player marker owns the geometry. S&D hides the opponent's identity.
    @ModifyArg(method = "renderEnemyPlayerMarker", index = 8, at = @At(value = "INVOKE",
            target = "Lcom/cdp/codpattern/client/render/CombatMarkerWorldRenderer;renderEnemyMarker(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource$BufferSource;Lnet/minecraft/client/gui/Font;Lnet/minecraft/client/Minecraft;Lnet/minecraft/world/phys/Vec3;FFFLjava/lang/String;II)V"))
    private static String snd$enemyLabel(String name) {
        String room = ClientMatchState.roomContextName();
        return room != null && room.startsWith(SndAddon.GAME_TYPE + "|") ? "" : name;
    }
}
