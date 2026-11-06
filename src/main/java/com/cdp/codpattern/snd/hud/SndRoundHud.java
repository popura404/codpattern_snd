package com.cdp.codpattern.snd.hud;

import com.cdp.codpattern.app.match.model.ModePlayerValue;
import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.client.extension.ModeHudReplacementPolicy;
import com.cdp.codpattern.client.gui.GuiTextHelper;
import com.cdp.codpattern.client.gui.overlay.TdmHudOverlay;
import com.cdp.codpattern.client.runtime.ModeHudReplacementPolicies;
import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.SndTheme;
import com.cdp.codpattern.snd.client.SndBombKeys;
import com.cdp.codpattern.snd.client.SndBombClientInput;
import com.cdp.codpattern.snd.client.SndSpectatorClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.Locale;
import java.util.Optional;

@Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class SndRoundHud {
    private SndRoundHud() { }

    private static final int RED = 0xFFE35A5A;
    private static final int BLUE = 0xFF66A6FF;

    @SubscribeEvent
    public static void register(RegisterGuiOverlaysEvent event) {
        ModeHudReplacementPolicies.register(new ModeHudReplacementPolicy() {
            @Override public String id() { return SndAddon.MOD_ID; }
            @Override public boolean shouldReplaceVanillaPlayerHud() { return activeSnapshot().isPresent(); }
        });
        event.registerAboveAll("round_status", (forgeGui, gui, partialTick, width, height) -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.options.hideGui || mc.screen != null || SndSpectatorClient.hidesHud()) return;
            activeSnapshot().ifPresent(snapshot -> render(gui, mc, partialTick, width, height, snapshot));
        });
    }

    private static Optional<ModeRuntimeStateSnapshot> activeSnapshot() {
        return SndBombClientInput.snapshot().filter(snapshot -> switch (snapshot.phaseKey()) {
            case "WARMUP", "PLAYING", "ROUND_END", "ENDED" -> true;
            default -> false;
        });
    }

    private static void render(GuiGraphics gui, Minecraft mc, float partialTick, int width, int height,
                               ModeRuntimeStateSnapshot snapshot) {
        Player subject = mc.getCameraEntity() instanceof Player player ? player : null;
        if (subject == mc.player && !mc.player.isSpectator()) {
            TdmHudOverlay.INSTANCE.renderSharedPlayerScreenEffects(gui, partialTick, width, height);
        }
        int feedY = renderScorePanel(gui, mc.font, width, height, snapshot);
        boolean interacting = "true".equals(value(snapshot, "interacting", "false"));
        String prompt = value(snapshot, "bombPrompt", "none");
        int feedBottom = height - 42;
        if (height < 260 && (interacting || "plant".equals(prompt))) {
            feedBottom = Math.min(feedBottom, height / 2 + 20);
        }
        SndKillFeedHud.render(gui, snapshot, 8, feedY, Math.min(240, width / 2 - 10), feedBottom);
        if (subject != null) renderPlayerStatus(gui, mc, subject, width, height, snapshot);
        SndEquipmentHud.render(gui, mc, width, height, snapshot);
        if ("PLAYING".equals(snapshot.phaseKey()) && "true".equals(value(snapshot, "alive", "false"))) {
            renderInteraction(gui, mc, width, height, snapshot);
        }
    }

    /** The two primary numbers are round wins. One ordinary kill changes only the alive count and the feed. */
    private static int renderScorePanel(GuiGraphics gui, Font font, int width, int height, ModeRuntimeStateSnapshot state) {
        int x = 8;
        boolean compact = height < 260;
        int y = compact ? 18 : height >= 500 ? 92 : 70;
        int rowWidth = Math.max(54, Math.min(120, width / 2 - 12));
        int rowHeight = compact ? 15 : 18;
        int goal = Math.max(1, SndBombClientInput.number(state, "roundsToWin", 6));
        gui.drawString(font, Component.translatable("hud.codpattern_snd.round_wins", goal),
                x, y - font.lineHeight - 3, SndTheme.LIGHT, true);
        renderScoreRow(gui, font, state, x, y, rowWidth, rowHeight, "red", goal, RED);
        renderScoreRow(gui, font, state, x, y + rowHeight + 3, rowWidth, rowHeight, "blue", goal, BLUE);

        int infoWidth = Math.max(rowWidth, Math.min(178, width / 2 - 18));
        y += 2 * rowHeight + 7;
        String bombState = value(state, "bombState", "INACTIVE");
        boolean planted = "PLANTED".equals(bombState);
        int ticks = planted ? SndBombClientInput.number(state, "fuseRemaining", state.remainingTimeTicks()) : state.remainingTimeTicks();
        int seconds = (Math.max(0, ticks) + 19) / 20;
        String timer = String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
        var phase = Component.translatable("hud.codpattern_snd.phase." +
                (planted ? "planted" : state.phaseKey().toLowerCase(Locale.ROOT)));
        var roundTitle = Component.translatable("hud.codpattern_snd.round", value(state, "round", "1"), phase);
        int timerWidth = font.width(timer);
        gui.drawString(font, GuiTextHelper.ellipsize(font, roundTitle, rowWidth - timerWidth - 10), x, y, 0xFFF2F2F2, true);
        gui.drawString(font, timer, x + rowWidth - timerWidth - 5, y, SndTheme.LIGHT, true);
        y += font.lineHeight + 3;

        if ("PLAYING".equals(state.phaseKey())) {
            y = drawLines(gui, font, bombStatus(state, bombState), x, y, infoWidth, SndTheme.ACCENT);
        } else if ("ROUND_END".equals(state.phaseKey()) || "ENDED".equals(state.phaseKey())) {
            String winner = value(state, "roundWinner", "");
            if ("red".equals(winner) || "blue".equals(winner)) {
                y = drawLines(gui, font, Component.translatable("hud.codpattern_snd.winner",
                        Component.translatable("team.codpattern_snd." + winner)), x, y, infoWidth, SndTheme.LIGHT);
            }
            String reason = value(state, "roundReason", "");
            if (!reason.isEmpty()) y = drawLines(gui, font, Component.translatable("hud.codpattern_snd.reason." + reason),
                    x, y, infoWidth, 0xFFDDDDDD);
        }
        return y + (compact ? 4 : 10);
    }

    private static int drawLines(GuiGraphics gui, Font font, Component text, int x, int y, int maxWidth, int color) {
        for (var line : font.split(text, maxWidth)) {
            gui.drawString(font, line, x, y, color, true);
            y += font.lineHeight + 1;
        }
        return y;
    }

    private static void renderScoreRow(GuiGraphics gui, Font font, ModeRuntimeStateSnapshot state, int x, int y,
                                       int width, int height, String team, int goal, int color) {
        int rgb = color & 0xFFFFFF;
        gui.fillGradient(x, y, x + width, y + height, 0x1C000000 | rgb, 0x0A000000 | rgb);
        gui.fill(x, y, x + 2, y + height, 0xB4000000 | rgb);
        int wins = SndBombClientInput.number(state, team + "Score", 0);
        String score = Integer.toString(wins);
        var label = Component.translatable("team.codpattern_snd." + team);
        if ("PLAYING".equals(state.phaseKey())) {
            label = Component.translatable("hud.codpattern_snd.team_alive", label,
                    SndBombClientInput.number(state, team + "Alive", 0));
        }
        gui.drawString(font, GuiTextHelper.ellipsize(font, label, width - font.width(score) - 16),
                x + 6, y + 1, 0xFFF2F2F2, true);
        gui.drawString(font, score, x + width - font.width(score) - 5, y + 1, -1, true);
        int barX = x + 6, barWidth = width - 12, barY = y + height - 4;
        gui.fill(barX, barY, barX + barWidth, barY + 2, 0x33FFFFFF);
        int fill = Math.round(barWidth * Math.min(1F, (float) wins / goal));
        if (fill > 0) gui.fill(barX, barY, barX + fill, barY + 2, color);
    }

    private static void renderPlayerStatus(GuiGraphics gui, Minecraft mc, Player subject, int width, int height,
                                           ModeRuntimeStateSnapshot state) {
        String team = value(state, "team", "");
        if (!"red".equals(team) && !"blue".equals(team)) return;
        int accent = "red".equals(team) ? RED : BLUE;
        Component role = Component.translatable("hud.codpattern_snd." + value(state, "role", "attack"));
        String label = Component.translatable("hud.codpattern_snd.team_role",
                Component.translatable("team.codpattern_snd." + team), role).getString();
        if (subject == mc.player) {
            TdmHudOverlay.INSTANCE.renderSharedPlayerStatusHud(gui, mc.font, width, height, label, accent);
        } else {
            // The built-in status renderer takes a LocalPlayer. FOLLOW uses the selected teammate's synced health.
            int x = 8, barWidth = Math.min(148, width / 2 - 16);
            if (barWidth < 36) return;
            int textY = height - 16 - mc.font.lineHeight, barY = textY - 5;
            gui.fill(x - 1, barY - 1, x + barWidth + 1, barY + 3, 0x99000000);
            gui.fill(x, barY, x + barWidth, barY + 2, -1);
            float ratio = Mth.clamp(subject.getHealth() / Math.max(1F, subject.getMaxHealth()), 0, 1);
            gui.fill(x, barY, x + Math.round(barWidth * ratio), barY + 2, 0xFFE53935);
            String watching = Component.translatable("hud.codpattern_snd.spectating").getString();
            gui.drawString(mc.font, watching, x, textY, accent, true);
            int offset = mc.font.width(watching) + 5;
            gui.drawString(mc.font, GuiTextHelper.ellipsize(mc.font, subject.getScoreboardName(), barWidth - offset),
                    x + offset, textY, 0xFFF4F4F4, true);
        }
    }

    private static Component bombStatus(ModeRuntimeStateSnapshot snapshot, String state) {
        if ("CARRIED".equals(state)) {
            return "true".equals(value(snapshot, "bombCarrying", "false"))
                    ? Component.translatable("hud.codpattern_snd.bomb.carrying")
                    : Component.translatable("hud.codpattern_snd.bomb.carrier", value(snapshot, "bombCarrierName", ""));
        }
        return Component.translatable("hud.codpattern_snd.bomb." + state.toLowerCase(Locale.ROOT),
                value(snapshot, "bombSite", ""));
    }

    private static void renderInteraction(GuiGraphics gui, Minecraft minecraft, int width, int height,
                                           ModeRuntimeStateSnapshot snapshot) {
        String action = value(snapshot, "action", "NONE");
        var font = minecraft.font;
        var key = SndBombKeys.INTERACT.getTranslatedKeyMessage();
        if (("PLANT".equals(action) || "DEFUSE".equals(action))
                && "true".equals(value(snapshot, "interacting", "false"))) {
            int total = Math.max(1, SndBombClientInput.number(snapshot, "actionTotal", 1));
            int progress = Math.max(0, Math.min(total, SndBombClientInput.number(snapshot, "actionProgress", 0)));
            int barWidth = Math.min(190, width - 24);
            int x = (width - barWidth) / 2;
            int y = Math.max(64, height / 2 + 28);
            Component text = Component.translatable("hud.codpattern_snd.action." + action.toLowerCase(Locale.ROOT), key,
                    String.format(Locale.ROOT, "%.1f", Math.max(0, total - progress) / 20.0));
            gui.fill(x - 6, y - 5, x + barWidth + 6, y + 23, 0xDD221A16);
            gui.drawCenteredString(font, text, width / 2, y, SndTheme.LIGHT);
            gui.fill(x, y + 13, x + barWidth, y + 18, SndTheme.DARK);
            gui.fill(x, y + 13, x + (int)((long)barWidth * progress / total), y + 18, SndTheme.ACCENT);
            return;
        }
        String prompt = value(snapshot, "bombPrompt", "none");
        if (prompt.equals("pickup") || prompt.equals("plant") || prompt.equals("defuse")) {
            Component text = Component.translatable("hud.codpattern_snd.prompt." + prompt,
                    key.copy().withStyle(style -> style.withColor(SndTheme.ACCENT & 0xFFFFFF)));
            var lines = font.split(text, Math.max(1, width - 24));
            int textWidth = lines.stream().mapToInt(font::width).max().orElse(0);
            // The carrier sees planting eligibility beside the aiming area, where the progress bar appears.
            int y = Math.max(64, prompt.equals("plant") ? height / 2 + 28 : height - 80);
            gui.fill((width - textWidth) / 2 - 5, y - 4, (width + textWidth) / 2 + 5,
                    y + lines.size() * font.lineHeight + 3, 0xCC221A16);
            for (int i = 0; i < lines.size(); i++)
                gui.drawCenteredString(font, lines.get(i), width / 2, y + i * font.lineHeight, SndTheme.LIGHT);
        }
    }

    private static String value(ModeRuntimeStateSnapshot snapshot, String key, String fallback) {
        ModePlayerValue value = snapshot.playerValues().get(key);
        return value == null ? fallback : value.value();
    }
}
