package com.cdp.codpattern.snd.hud;

import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.SndTheme;
import com.cdp.codpattern.snd.client.SndBombClientInput;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.opengl.GL11;

import java.util.Optional;

/** The round and match results share the same HUD layer above the death camera. */
@Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, value = Dist.CLIENT)
public final class SndRoundResultHud {
    private static final int FADE_TICKS = 12;
    private static ModeRuntimeStateSnapshot clockSnapshot;
    private static int receivedAtTick;

    private SndRoundResultHud() {}

    public static Optional<ModeRuntimeStateSnapshot> activeResult() {
        Minecraft mc = Minecraft.getInstance();
        var state = mc.player == null || mc.level == null ? null :
                SndBombClientInput.snapshot().filter(snapshot -> "ROUND_END".equals(snapshot.phaseKey())
                        || "ENDED".equals(snapshot.phaseKey())).orElse(null);
        if (clockSnapshot != state) {
            if (clockSnapshot != null && "ENDED".equals(clockSnapshot.phaseKey()) && state == null)
                SndMatchResultHud.clearModels();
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
        if ("ENDED".equals(state.phaseKey())) {
            SndMatchResultHud.render(state, partialTick);
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        int duration = Math.max(1, SndBombClientInput.number(state, "roundResultTicks", state.remainingTimeTicks() + FADE_TICKS));
        float remaining = Math.min(duration, remaining(state, partialTick));
        float fadeTicks = Math.min(FADE_TICKS, duration / 3F);
        float fade = Mth.clamp(Math.min(duration - remaining, remaining) / fadeTicks, 0F, 1F);
        int alpha = Math.round(255F * fade * fade * (3F - 2F * fade));
        // Minecraft fonts interpret alpha below 4 as fully opaque.
        if (alpha < 4) return;

        GuiGraphics gui = new GuiGraphics(mc, mc.renderBuffers().bufferSource());
        int width = mc.getWindow().getGuiScaledWidth(), height = mc.getWindow().getGuiScaledHeight();
        int center = width / 2;
        String winner = SndBombClientInput.value(state, "roundWinner", "");
        String viewerTeam = SndBombClientInput.value(state, "team", "");
        boolean won = winner.equals(viewerTeam);
        int winnerColor = SndTheme.teamColor(winner, viewerTeam);
        boolean switching = Boolean.parseBoolean(SndBombClientInput.value(state, "switchSidesNextRound", "false"));
        int bandHeight = Math.min(36, height / 6);
        int cardWidth = Math.min(500, width - 36);
        int left = center - cardWidth / 2, right = left + cardWidth;
        int cardHeight = Math.min(switching ? 110 : 92, height - 2 * bandHeight - 12);
        int top = (height - cardHeight) / 2;

        gui.fill(0, 0, width, height, (alpha * 3 / 7) << 24);
        int bandColor = withAlpha(SndTheme.DARK, alpha);
        gui.fill(0, 0, width, bandHeight, bandColor);
        gui.fill(0, height - bandHeight, width, height, bandColor);
        gui.fillGradient(left, top, right, top + cardHeight,
                withAlpha(0x10141C, alpha * 4 / 5), withAlpha(0x1A202A, alpha * 4 / 5));
        gui.fill(left, top + cardHeight - 3, right, top + cardHeight, withAlpha(winnerColor, alpha));
        gui.pose().pushPose();
        int titleY = height / 2 - (switching ? 27 : 19);
        gui.pose().translate(center, titleY, 0);
        gui.pose().scale(2.05F, 2.05F, 1F);
        gui.drawCenteredString(mc.font, Component.translatable(won ? "hud.codpattern_snd.round_victory"
                : "hud.codpattern_snd.round_defeat"), 0, 0, withAlpha(winnerColor, alpha));
        gui.pose().popPose();
        gui.drawCenteredString(mc.font, reasonText(state), center, titleY + 27, withAlpha(0xF3F3F3, alpha));
        if (switching) gui.drawCenteredString(mc.font, Component.translatable("hud.codpattern_snd.switch_sides"),
                center, titleY + 45, withAlpha(SndTheme.LIGHT, alpha));
        int seconds = Mth.ceil(remaining / 20F);
        gui.drawCenteredString(mc.font, Component.translatable("hud.codpattern_snd.next_round_in", seconds), center,
                height - (bandHeight + mc.font.lineHeight) / 2, withAlpha(0xF5F5F5, alpha));
        gui.flush();
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
    }

    private static int withAlpha(int color, int alpha) {
        return (alpha << 24) | (color & 0xFFFFFF);
    }
}
