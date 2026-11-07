package com.cdp.codpattern.snd.hud;

import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.app.tdm.service.PhaseStateMachine;
import com.cdp.codpattern.client.ClientMatchState;
import com.cdp.codpattern.client.gui.GuiTextHelper;
import com.cdp.codpattern.fpsmatch.room.PlayerInfo;
import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.SndTheme;
import com.cdp.codpattern.snd.client.SndBombClientInput;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.authlib.GameProfile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.opengl.GL11;

import java.util.Comparator;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** The final score, the best player on each side, and both teams' match records. */
@Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, value = Dist.CLIENT)
public final class SndMatchResultHud {
    private static final int PAGES = PhaseStateMachine.END_SUMMARY_PAGE_COUNT;
    private static final int WHITE = 0xF3F3F3, MUTED = 0xC4CBD4, GOLD = SndTheme.LIGHT;
    private static final RemotePlayer[] podiumModels = new RemotePlayer[2];
    private static final Comparator<PlayerInfo> RANK = Comparator.comparingDouble(SndMatchResultHud::kd).reversed()
            .thenComparing(Comparator.comparingInt(PlayerInfo::kills).reversed())
            .thenComparing(Comparator.comparingInt(PlayerInfo::maxKillStreak).reversed())
            .thenComparingInt(PlayerInfo::deaths).thenComparing(PlayerInfo::name, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(PlayerInfo::uuid);

    private SndMatchResultHud() { }

    static void clearModels() { Arrays.fill(podiumModels, null); }

    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) { clearModels(); }

    private static float pageTime(ModeRuntimeStateSnapshot state, float partialTick) {
        int total = Math.max(1, SndBombClientInput.number(state, "matchResultTicks", PhaseStateMachine.END_PHASE_TOTAL_TICKS));
        return Mth.clamp(1F - SndRoundResultHud.remaining(state, partialTick) / total, 0F, 1F) * PAGES;
    }

    public static int pageIndex(ModeRuntimeStateSnapshot state, float partialTick) {
        return Math.min(PAGES - 1, (int) pageTime(state, partialTick));
    }

    static void render(ModeRuntimeStateSnapshot state, float partialTick) {
        Minecraft mc = Minecraft.getInstance();
        int page = pageIndex(state, partialTick);
        float progress = pageTime(state, partialTick) - page;
        int duration = SndBombClientInput.number(state, "matchResultTicks", PhaseStateMachine.END_PHASE_TOTAL_TICKS);
        float fade = Math.min(0.25F, 12F * PAGES / Math.max(1, duration));
        float t = Mth.clamp(Math.min(progress, 1F - progress) / fade, 0F, 1F);
        int alpha = Math.round(255F * t * t * (3F - 2F * t));
        if (alpha < 4) return;

        int width = mc.getWindow().getGuiScaledWidth(), height = mc.getWindow().getGuiScaledHeight();
        GuiGraphics gui = new GuiGraphics(mc, mc.renderBuffers().bufferSource());
        float scale = Math.min(1F, Math.min(width / 360F, height / 235F));
        gui.pose().pushPose();
        try {
            gui.pose().scale(scale, scale, 1);
            width = Mth.ceil(width / scale);
            height = Mth.ceil(height / scale);
            int center = width / 2, band = Math.min(36, height / 10);
            String winner = SndBombClientInput.value(state, "roundWinner", "");
            String viewerTeam = SndBombClientInput.value(state, "team", "");
            int accent = SndTheme.teamColor(winner, viewerTeam);
            gui.fill(0, 0, width, height, color(0, alpha * 3 / 7));
            gui.fill(0, 0, width, band, color(0x101722, alpha));
            gui.fill(0, band - 2, width, band, color(accent, alpha));
            gui.fill(0, height - band, width, height, color(0x101722, alpha));
            centerText(gui, mc.font, Component.translatable("mode.codpattern_snd.name"), center, (band - 9) / 2, WHITE, alpha);
            centerText(gui, mc.font, Component.translatable("hud.codpattern.tdm.result.page_index", page + 1, PAGES),
                    center, height - (band + 9) / 2, MUTED, alpha);
            if (page == 0) {
                scorePage(gui, mc.font, state, winner, viewerTeam, width, height, alpha);
            } else {
                var teams = ClientMatchState.teamPlayersSnapshot();
                var red = teams.getOrDefault("red", List.of()).stream().sorted(RANK).toList();
                var blue = teams.getOrDefault("blue", List.of()).stream().sorted(RANK).toList();
                int panelW = Math.min(660, width - 32);
                int displayRows = Mth.clamp(Math.max(red.size(), blue.size()), 2, 6);
                int panelH = Math.min(page == 1 ? 204 : 55 + displayRows * 26, height - 2 * band - 12);
                int x = (width - panelW) / 2, y = (height - panelH) / 2;
                panel(gui, x, y, panelW, panelH, accent, alpha);
                centerText(gui, mc.font, Component.translatable(page == 1 ? "hud.codpattern.tdm.result.page.mvp_svp"
                        : "hud.codpattern.tdm.result.page.roster"), center, y + 9, WHITE, alpha);
                int colW = (panelW - 28) / 2, colH = panelH - 34;
                if (page == 1) {
                    boolean redWon = "red".equals(winner);
                    spotlight(gui, mc, x + 10, y + 23, colW, colH, winner, viewerTeam, redWon ? red : blue, true, alpha);
                    spotlight(gui, mc, x + 18 + colW, y + 23, colW, colH, redWon ? "blue" : "red", viewerTeam,
                            redWon ? blue : red, false, alpha);
                } else {
                    roster(gui, mc, x + 10, y + 23, colW, colH, "red", viewerTeam, red, progress, alpha);
                    roster(gui, mc, x + 18 + colW, y + 23, colW, colH, "blue", viewerTeam, blue, progress, alpha);
                }
            }
        } finally {
            gui.pose().popPose();
        }
        gui.flush();
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
    }

    private static void scorePage(GuiGraphics gui, Font font, ModeRuntimeStateSnapshot state, String winner, String viewerTeam,
                                  int width, int height, int alpha) {
        int w = Math.min(500, width - 36), h = 138;
        int center = width / 2, top = (height - h) / 2;
        int winnerColor = SndTheme.teamColor(winner, viewerTeam);
        panel(gui, center - w / 2, top, w, h, winnerColor, alpha);
        boolean won = winner.equals(viewerTeam);
        scaled(gui, font, Component.translatable(won ? "hud.codpattern_snd.match_victory" : "hud.codpattern_snd.match_defeat"),
                center, top + 12, 2.05F, winnerColor, alpha);
        Component reason = SndRoundResultHud.reasonText(state);
        if (!reason.getString().isEmpty()) {
            centerText(gui, font, Component.translatable("hud.codpattern_snd.final_round_reason", reason),
                    center, top + 38, WHITE, alpha);
        }
        centerText(gui, font, Component.translatable("hud.codpattern_snd.final_score"), center, top + 59, GOLD, alpha);
        for (String team : List.of("red", "blue")) {
            int column = center + ("red".equals(team) ? -1 : 1) * (w / 4);
            centerText(gui, font, teamLabel(team), column, top + 75, SndTheme.teamColor(team, viewerTeam), alpha);
            scaled(gui, font, Component.literal(SndBombClientInput.value(state, team + "Score", "0")), column,
                    top + 94, 2F, WHITE, alpha);
        }
    }

    private static void spotlight(GuiGraphics gui, Minecraft mc, int x, int y, int w, int h, String team, String viewerTeam,
                                  List<PlayerInfo> players, boolean mvp, int alpha) {
        int mid = x + w / 2, accent = SndTheme.teamColor(team, viewerTeam);
        gui.fillGradient(x, y, x + w, y + h, color(0x202D3D, alpha), color(0x101720, alpha));
        gui.fill(x, y, x + 2, y + h, color(accent, alpha));
        centerText(gui, mc.font, Component.translatable(mvp ? "hud.codpattern.tdm.result.mvp" : "hud.codpattern.tdm.result.svp"),
                mid, y + 7, GOLD, alpha);
        if (players.isEmpty()) {
            empty(gui, mc.font, mid, y + h / 2, alpha);
            return;
        }
        PlayerInfo best = players.get(0);
        int baseline = y + h - 52;
        gui.fill(mid - w / 4, baseline, mid + w / 4, baseline + 2, color(accent, alpha * 2 / 3));
        int stageHeight = baseline - (y + 21);
        var entity = mc.level.getPlayerByUUID(best.uuid());
        if (entity == null || entity.isInvisible() || entity.isSpectator()) {
            // A defeated player usually has a spectator body. Show their skin on a display-only model.
            int slot = mvp ? 0 : 1;
            RemotePlayer model = podiumModels[slot];
            if (model == null || model.level() != mc.level || !model.getUUID().equals(best.uuid())) {
                var profile = new GameProfile(best.uuid(), best.name());
                podiumModels[slot] = model = new RemotePlayer(mc.level, profile) {
                    @Override public boolean isSpectator() { return false; }
                    @Override public boolean isModelPartShown(PlayerModelPart part) { return true; }
                };
            }
            entity = model;
        }
        InventoryScreen.renderEntityInInventoryFollowsMouse(gui, mid, baseline, Math.min(52, stageHeight / 2),
                mvp ? 14F : -14F, -8F, entity);
        centerText(gui, mc.font, Component.literal(GuiTextHelper.ellipsize(mc.font, best.name(), w - 12)),
                mid, baseline + 5, WHITE, alpha);
        centerText(gui, mc.font, teamLabel(team), mid, baseline + 17, accent, alpha);
        centerText(gui, mc.font, kdLine(best), mid, baseline + 29, GOLD, alpha);
        centerText(gui, mc.font, Component.translatable("hud.codpattern.tdm.result.streak_line", best.maxKillStreak()),
                mid, baseline + 40, MUTED, alpha);
    }

    private static void roster(GuiGraphics gui, Minecraft mc, int x, int y, int w, int h, String team, String viewerTeam,
                               List<PlayerInfo> players, float progress, int alpha) {
        int accent = SndTheme.teamColor(team, viewerTeam);
        gui.fill(x, y, x + w, y + h, color(0x101923, alpha));
        gui.fill(x, y, x + 2, y + 15, color(accent, alpha));
        gui.drawString(mc.font, Component.translatable("hud.codpattern.tdm.result.team_roster", teamLabel(team), players.size()),
                x + 6, y + 3, color(accent, alpha), false);
        if (players.isEmpty()) {
            empty(gui, mc.font, x + w / 2, y + h / 2, alpha);
            return;
        }
        int capacity = Math.max(1, (h - 17) / 20);
        int sections = (players.size() + capacity - 1) / capacity;
        int section = Math.min(sections - 1, (int) (progress * sections));
        int offset = section * capacity;
        int rows = Math.min(capacity, players.size() - offset);
        int rowH = Math.min(26, (h - 17) / rows);
        for (int i = 0; i < rows; i++) {
            PlayerInfo player = players.get(offset + i);
            float reveal = Mth.clamp((progress * sections - section - 0.025F * i) / 0.12F, 0F, 1F);
            int rowAlpha = Math.round(alpha * reveal);
            if (rowAlpha < 4) continue;
            int row = y + 17 + i * rowH + Math.round(4 * (1F - reveal));
            gui.fill(x + 2, row, x + w - 2, row + rowH - 1, color(0x1A2533, rowAlpha));
            face(gui, mc, player, x + 5, row + (rowH - 14) / 2, 14, rowAlpha);
            String streak = Component.translatable("hud.codpattern.tdm.result.row_streak", player.maxKillStreak()).getString();
            int statX = x + w - 5 - mc.font.width(streak);
            String name = GuiTextHelper.ellipsize(mc.font, player.name(), statX - x - 29);
            gui.drawString(mc.font, name, x + 23, row + 1, color(WHITE, rowAlpha), false);
            gui.drawString(mc.font, streak, statX, row + 1, color(MUTED, rowAlpha), false);
            gui.drawString(mc.font, kdLine(player), x + 23, row + 10, color(GOLD, rowAlpha), false);
        }
    }

    private static void panel(GuiGraphics gui, int x, int y, int w, int h, int accent, int a) {
        gui.fillGradient(x, y, x + w, y + h, color(0x101720, a * 9 / 10), color(0x192331, a * 9 / 10));
        gui.fill(x, y + h - 3, x + w, y + h, color(accent, a));
    }

    private static void face(GuiGraphics gui, Minecraft mc, PlayerInfo player, int x, int y, int size, int alpha) {
        var info = mc.getConnection().getPlayerInfo(player.uuid());
        var skin = info == null ? DefaultPlayerSkin.getDefaultSkin(player.uuid()) : info.getSkinLocation();
        RenderSystem.setShaderColor(1, 1, 1, alpha / 255F);
        try {
            PlayerFaceRenderer.draw(gui, skin, x, y, size);
        } finally {
            RenderSystem.setShaderColor(1, 1, 1, 1);
        }
    }

    private static void empty(GuiGraphics gui, Font font, int x, int y, int alpha) {
        centerText(gui, font, Component.translatable("hud.codpattern.tdm.result.no_player"), x, y, MUTED, alpha);
    }

    private static double kd(PlayerInfo player) { return (double) player.kills() / Math.max(1, player.deaths()); }
    private static Component kdLine(PlayerInfo player) {
        return Component.translatable("hud.codpattern.tdm.result.kd_line", String.format(Locale.ROOT, "%.2f", kd(player)),
                player.kills(), player.deaths());
    }
    private static Component teamLabel(String team) { return Component.translatable("team.codpattern_snd." + team); }
    private static int color(int rgb, int alpha) { return (alpha << 24) | (rgb & 0xFFFFFF); }

    private static void scaled(GuiGraphics gui, Font font, Component text, int x, int y, float scale, int rgb, int alpha) {
        gui.pose().pushPose();
        gui.pose().translate(x, y, 0);
        gui.pose().scale(scale, scale, 1F);
        centerText(gui, font, text, 0, 0, rgb, alpha);
        gui.pose().popPose();
    }
    private static void centerText(GuiGraphics gui, Font font, Component text, int x, int y, int rgb, int alpha) {
        gui.drawCenteredString(font, text, x, y, color(rgb, alpha));
    }
}
