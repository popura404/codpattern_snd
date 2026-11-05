package com.cdp.codpattern.snd.hud;

import com.cdp.codpattern.app.match.model.ModePlayerValue;
import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.client.ClientMatchState;
import com.cdp.codpattern.client.ClientModeRuntimeState;
import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.SndTheme;
import com.cdp.codpattern.snd.client.SndBombKeys;
import com.cdp.codpattern.snd.client.SndBombClientInput;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.Locale;

@Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class SndRoundHud {
    private SndRoundHud() { }

    @SubscribeEvent
    public static void register(RegisterGuiOverlaysEvent event) {
        event.registerAboveAll("round_status", (gui, graphics, partialTick, width, height) -> {
            Minecraft minecraft = Minecraft.getInstance();
            String room = ClientMatchState.roomContextName();
            if (minecraft.player == null || minecraft.options.hideGui || minecraft.screen != null
                    || room == null || !room.startsWith(SndAddon.GAME_TYPE + "|")) return;
            ClientModeRuntimeState.snapshot(room)
                    .filter(snapshot -> !snapshot.phaseKey().equals("WAITING") && !snapshot.phaseKey().isBlank())
                    .ifPresent(snapshot -> render(graphics, minecraft, width, height, snapshot));
        });
    }

    private static void render(GuiGraphics gui, Minecraft minecraft, int width, int height, ModeRuntimeStateSnapshot snapshot) {
        var font = minecraft.font;
        String bombState = value(snapshot, "bombState", "INACTIVE");
        var title = Component.translatable("hud.codpattern_snd.round", value(snapshot, "round", "1"),
                Component.translatable("hud.codpattern_snd.phase." + (bombState.equals("PLANTED") ? "planted"
                        : snapshot.phaseKey().toLowerCase(Locale.ROOT))));
        int timer = "PLANTED".equals(bombState)
                ? SndBombClientInput.number(snapshot, "fuseRemaining", snapshot.remainingTimeTicks())
                : snapshot.remainingTimeTicks();
        int seconds = (Math.max(0, timer) + 19) / 20;
        String clock = String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
        boolean live = "PLAYING".equals(snapshot.phaseKey());
        var role = live && "false".equals(value(snapshot, "alive", "true"))
                ? Component.translatable("hud.codpattern_snd.spectating")
                : Component.translatable("hud.codpattern_snd." + value(snapshot, "role", "attack"));
        String winner = value(snapshot, "roundWinner", "");
        if (("ROUND_END".equals(snapshot.phaseKey()) || "ENDED".equals(snapshot.phaseKey()))
                && (winner.equals("red") || winner.equals("blue"))) {
            role = Component.translatable("hud.codpattern_snd.winner", Component.translatable("team.codpattern_snd." + winner));
        }
        var detail = Component.translatable("hud.codpattern_snd.score",
                value(snapshot, "redScore", "0"), value(snapshot, "blueScore", "0"), role);
        var remaining = Component.translatable("hud.codpattern_snd.survivors",
                value(snapshot, "redAlive", "0"), value(snapshot, "blueAlive", "0"));
        Component bomb = bombStatus(snapshot, bombState);
        String reason = value(snapshot, "roundReason", "");
        boolean showReason = !reason.isEmpty() && (snapshot.phaseKey().equals("ROUND_END") || snapshot.phaseKey().equals("ENDED"));
        Component reasonText = Component.translatable("hud.codpattern_snd.reason." + reason);
        int contentWidth = Math.max(font.width(detail), live ? font.width(remaining) : 0);
        if (live) contentWidth = Math.max(contentWidth, font.width(bomb));
        if (showReason) contentWidth = Math.max(contentWidth, font.width(reasonText));
        int panelWidth = Math.min(width - 8, Math.max(font.width(title) + font.width(clock) + 22, contentWidth + 16));
        int x = (width - panelWidth) / 2;
        gui.fill(x, 4, x + panelWidth, live ? 58 : showReason ? 44 : 32, 0xD5221A16);
        gui.fill(x, 4, x + panelWidth, 6, SndTheme.ACCENT);
        gui.drawString(font, title, x + 6, 8, SndTheme.LIGHT);
        gui.drawString(font, clock, x + panelWidth - font.width(clock) - 6, 8, 0xFFFFFFFF);
        gui.drawCenteredString(font, detail, width / 2, 20, 0xFFF5EAE1);
        if (showReason) gui.drawCenteredString(font, reasonText, width / 2, 32, SndTheme.LIGHT);
        if (live) {
            gui.drawCenteredString(font, remaining, width / 2, 32, SndTheme.LIGHT);
            gui.drawCenteredString(font, bomb, width / 2, 44, SndTheme.ACCENT);
            if ("true".equals(value(snapshot, "alive", "false"))) renderInteraction(gui, minecraft, width, height, snapshot);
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
