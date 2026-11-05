package com.cdp.codpattern.snd.mixin;

import com.cdp.codpattern.app.refit.service.AttachmentPresetRequestService;
import com.cdp.codpattern.snd.room.SndMap;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;
import java.util.UUID;

@Mixin(value = AttachmentPresetRequestService.class, remap = false)
abstract class RefitRequestMixin {
    // The preview swaps the player's live inventory before replying to the client.
    @Inject(method = "prepare(Lnet/minecraft/server/level/ServerPlayer;Ljava/util/UUID;ILjava/lang/String;)Ljava/util/Optional;",
            at = @At("HEAD"), cancellable = true)
    private static void snd$checkRoom(ServerPlayer player, UUID session, int bag, String slot,
                                      CallbackInfoReturnable<Optional<AttachmentPresetRequestService.Result>> result) {
        if (player != null && FPSMCore.initialized()
                && FPSMCore.getInstance().getMapByPlayerWithSpec(player).orElse(null) instanceof SndMap room
                && !room.isDeploymentEditable()) {
            player.sendSystemMessage(Component.translatable("message.codpattern_snd.refit_locked"));
            result.setReturnValue(Optional.empty());
        }
    }
}
