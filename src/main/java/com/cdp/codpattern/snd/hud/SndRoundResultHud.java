package com.cdp.codpattern.snd.hud;

import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.client.SndBombClientInput;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.Optional;

/** The round and match results share the same HUD layer above the death camera. */
@Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, value = Dist.CLIENT)
public final class SndRoundResultHud {
    private static ModeRuntimeStateSnapshot clockSnapshot;
    private static int receivedAtTick;

    private SndRoundResultHud() {}

    public static Optional<ModeRuntimeStateSnapshot> activeResult() {
        Minecraft mc = Minecraft.getInstance();
        var state = mc.player == null || mc.level == null ? null :
                SndBombClientInput.snapshot().filter(snapshot -> "ROUND_END".equals(snapshot.phaseKey())
                        || "ENDED".equals(snapshot.phaseKey())).orElse(null);
        if (clockSnapshot != state) {
            if (state == null) SndMatchResultHud.clearRoster();
            clockSnapshot = state;
            if (state != null) receivedAtTick = mc.player.tickCount;
        }
        return Optional.ofNullable(state);
    }

    public static boolean canRender() {
        Minecraft mc = Minecraft.getInstance();
        return !mc.options.hideGui && mc.screen == null && mc.getOverlay() == null;
    }

    public static Optional<ModeRuntimeStateSnapshot> visibleResult() {
        return canRender() ? activeResult() : Optional.empty();
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void hideCombatHud(RenderGuiEvent.Pre event) {
        if (visibleResult().isPresent()) event.setCanceled(true);
    }

    static float remaining(ModeRuntimeStateSnapshot state, float partialTick) {
        float sinceSnapshot = Math.max(0F, Minecraft.getInstance().player.tickCount - receivedAtTick + partialTick);
        return Math.max(0F, state.remainingTimeTicks() - sinceSnapshot);
    }

    public static Component reasonText(ModeRuntimeStateSnapshot state) {
        String reason = SndBombClientInput.value(state, "roundReason", "");
        String detail = switch (reason) {
            case "defused", "exploded", "timeout" -> reason;
            case "elimination", "forfeit" -> {
                String winner = SndBombClientInput.value(state, "roundWinner", "");
                String attackers = SndBombClientInput.value(state, "attackers", "");
                if (winner.isEmpty() || attackers.isEmpty()) yield reason;
                String losingSide = winner.equals(attackers) ? "defenders" : "attackers";
                yield losingSide + ("elimination".equals(reason) ? "_eliminated" : "_forfeited");
            }
            default -> "";
        };
        return detail.isEmpty() ? Component.empty() : Component.translatable("hud.codpattern_snd.reason." + detail);
    }

    public static void render(ModeRuntimeStateSnapshot state, float partialTick) {
        SndMatchResultHud.render(state, partialTick);
    }
}
