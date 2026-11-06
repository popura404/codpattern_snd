package com.cdp.codpattern.snd.mixin;

import com.cdp.codpattern.client.gui.screen.ModeRoomScreen;
import com.cdp.codpattern.snd.client.SndBombClientInput;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ModeRoomScreen.class, remap = false)
abstract class SndRoomVoteButtonMixin {
    @Shadow private Button voteStartButton;
    private static final Tooltip SND_READY_FIRST = Tooltip.create(Component.translatable("hud.codpattern_snd.vote_ready_first"));

    @Inject(method = "updateButtonStates", at = @At("TAIL"))
    private void snd$requireReadyPlayers(CallbackInfo ci) {
        if (voteStartButton == null || !voteStartButton.visible) return;
        var state = SndBombClientInput.snapshot().orElse(null);
        if (state == null) return;
        boolean ready = "true".equals(SndBombClientInput.value(state, "canStartVote", "false"));
        voteStartButton.active &= ready;
        voteStartButton.setTooltip(!ready && "WAITING".equals(state.phaseKey()) ? SND_READY_FIRST : null);
    }
}
