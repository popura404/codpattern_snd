package com.cdp.codpattern.snd.client;

import com.cdp.codpattern.client.extension.StartVotePresentationRule;
import com.cdp.codpattern.client.runtime.StartVotePresentationRules;
import com.cdp.codpattern.snd.SndAddon;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

@Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class SndStartVotePresentation {
    private static final Tooltip READY_FIRST = Tooltip.create(Component.translatable("hud.codpattern_snd.vote_ready_first"));

    private SndStartVotePresentation() {}

    @SubscribeEvent
    public static void setup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> StartVotePresentationRules.register(SndAddon.GAME_TYPE, SndStartVotePresentation::evaluate));
    }

    private static StartVotePresentationRule.Result evaluate(StartVotePresentationRule.Context context) {
        var snapshot = SndBombClientInput.snapshot().orElse(null);
        if (snapshot == null || !context.roomKey().equals(snapshot.roomKey())) {
            return StartVotePresentationRule.Result.UNCHANGED;
        }
        boolean ready = "true".equals(SndBombClientInput.value(snapshot, "canStartVote", "false"));
        return StartVotePresentationRule.Result.withTooltip(ready,
                !ready && "WAITING".equals(snapshot.phaseKey()) ? READY_FIRST : null);
    }
}
