package com.cdp.codpattern.snd.hud;

import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.app.tdm.service.TdmSettlementTiming;
import com.cdp.codpattern.client.ClientMatchState;
import com.cdp.codpattern.client.gui.GuiTextHelper;
import com.cdp.codpattern.fpsmatch.room.PlayerInfo;
import com.cdp.codpattern.snd.SndMatchRules;
import com.cdp.codpattern.snd.SndTheme;
import com.cdp.codpattern.snd.client.SndBombClientInput;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import org.lwjgl.opengl.GL11;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Round summaries and the two-page match settlement share the same team standings. */
final class SndMatchResultHud {
    private static final String LABEL = "hud.codpattern.tdm.result.column.";
    private static final int WHITE = 0xE7EFED, MUTED = 0xB6C6C8;
    private static final ResourceLocation VICTORY = ResourceLocation.fromNamespaceAndPath("codpattern", "textures/gui/settlement/victory-type.png");
    private static final ResourceLocation DEFEAT = ResourceLocation.fromNamespaceAndPath("codpattern", "textures/gui/settlement/defeat-type.png");
    private static List<Row> red = List.of(), blue = List.of();
    private static int rosterVersion;
    private static long rosterSync = -1;

    private record Row(UUID id, String name, String kills, String deaths, String compact, String ratio, String streak) {
        Row(PlayerInfo player) {
            this(player.uuid(), player.name(), Integer.toString(player.kills()), Integer.toString(player.deaths()),
                    player.kills() + "/" + player.deaths(),
                    String.format(Locale.ROOT, "%.2f", (double) player.kills() / Math.max(1, player.deaths())),
                    Integer.toString(player.maxKillStreak()));
        }
    }

    private SndMatchResultHud() {}

    static void clearRoster() {
        red = blue = List.of();
        rosterSync = -1;
    }

    private static void refreshRoster() {
        int version = ClientMatchState.rosterVersion();
        long sync = ClientMatchState.lastRosterSyncAtMs();
        if (rosterSync == sync && rosterVersion == version) return;
        var teams = ClientMatchState.teamPlayersSnapshot();
        red = teams.getOrDefault("red", List.of()).stream().map(Row::new).toList();
        blue = teams.getOrDefault("blue", List.of()).stream().map(Row::new).toList();
        rosterVersion = version;
        rosterSync = sync;
    }

    static void render(ModeRuntimeStateSnapshot state, float partialTick) {
        Minecraft mc = Minecraft.getInstance();
        boolean finalResult = "ENDED".equals(state.phaseKey());
        int duration = SndBombClientInput.number(state, finalResult ? "matchResultTicks" : "roundResultTicks",
                finalResult ? TdmSettlementTiming.TOTAL_TICKS : SndMatchRules.ROUND_RESULT_TICKS);
        float remaining = SndRoundResultHud.remaining(state, partialTick);
        float elapsed = Math.max(0F, duration - remaining);
        String team = SndBombClientInput.value(state, "team", "");
        boolean won = team.equals(SndBombClientInput.value(state, "roundWinner", ""));
        int width = mc.getWindow().getGuiScaledWidth(), height = mc.getWindow().getGuiScaledHeight();
        float reference = GuiTextHelper.referenceScale();
        float scale = Math.min(reference, Math.min(width / 320F, height / 200F));
        int w = Mth.ceil(width / scale), h = Mth.ceil(height / scale);
        GuiGraphics gui = new GuiGraphics(mc, mc.renderBuffers().bufferSource());
        gui.pose().pushPose();
        try {
            gui.pose().scale(scale, scale, 1);
            if (finalResult) {
                drawFinal(gui, mc, state, w, h, reference / scale, elapsed, won, team);
            } else {
                SndResultBackdrop.draw(gui, w, h, elapsed, won);
                drawRound(gui, mc, state, w, h, elapsed, won, team);
            }
        } finally {
            gui.pose().popPose();
        }
        gui.flush();
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
    }

    private static void drawRound(GuiGraphics gui, Minecraft mc, ModeRuntimeStateSnapshot state, int w, int h,
                                  float elapsed, boolean won, String team) {
        int alpha = fadeIn(elapsed, 1, 9);
        if (alpha < 4) return;
        String key = won ? "hud.codpattern_snd.round_victory" : "hud.codpattern_snd.round_defeat";
        String title = ChatFormatting.BOLD + Component.translatable(key).getString();
        float titleScale = Math.min(Mth.clamp(h / 99F, 2.6F, 4.4F), (w - 20F) / Math.max(1, mc.font.width(title)));
        int titleY = Math.round(h * .15F);
        centered(gui, mc.font, title, w / 2F, titleY, titleScale, color(won ? 0xCAEEFF : 0xFBD4CD, alpha));
        String reason = SndRoundResultHud.reasonText(state).getString();
        centered(gui, mc.font, reason, w / 2F, titleY + Math.round(9 * titleScale) + 4, 1F, color(MUTED, alpha));
        standings(gui, mc, state, w, h, team, false, fadeIn(elapsed, 19, 8), fadeIn(elapsed, 23, 9));
        if (Boolean.parseBoolean(SndBombClientInput.value(state, "switchSidesNextRound", "false"))) {
            String notice = Component.translatable("hud.codpattern_snd.switch_sides").getString();
            centered(gui, mc.font, notice, w / 2F, h - 16, 1F, color(MUTED, alpha));
        }
    }

    private static void drawFinal(GuiGraphics gui, Minecraft mc, ModeRuntimeStateSnapshot state, int w, int h,
                                  float reference, float elapsed, boolean won, String team) {
        // Match the core renderer's glyph dimensions in its reference GUI, including on small windows.
        int refW = Math.round(w / reference), refH = Math.round(h / reference);
        int glyphW = won ? 88 : 89, glyphH = won ? 40 : 41;
        int refTitleWidth = Math.round(refW < 315 ? Mth.clamp(refW * .54F, 77F, 132.5F)
                : Mth.clamp(Math.min(refW * .40F, refH * .56F), 85F, 295F));
        int titleWidth = Math.round(refTitleWidth * reference);
        int titleHeight = Math.round(Math.round(refTitleWidth * glyphH / (float) glyphW) * reference);
        int gap = Math.round(Mth.clamp(refH * .03F, 8.5F, 17.5F) * reference);
        int titleX = (w - titleWidth) / 2;
        int titleY = Math.round((h * 1.014F - titleHeight - gap - mc.font.lineHeight * reference) / 2);
        SndResultBackdrop.draw(gui, w, h, elapsed, won, titleX, titleY, titleWidth, titleHeight);

        int intro = TdmSettlementTiming.BACKDROP_TICKS;
        int switchAt = intro + TdmSettlementTiming.RESULT_TICKS;
        if (elapsed < switchAt) {
            int alpha = Math.min(fadeIn(elapsed, intro, 3), fadeIn(switchAt - elapsed, 0, 3));
            if (alpha < 4) return;
            int ink = won ? 0xD5FCFF : 0xFFE7D7;
            gui.setColor((ink >> 16 & 255) / 255F, (ink >> 8 & 255) / 255F, (ink & 255) / 255F, alpha / 255F);
            gui.blit(won ? VICTORY : DEFEAT, titleX, titleY, titleWidth, titleHeight,
                    0F, 0F, glyphW, glyphH, glyphW, glyphH);
            gui.setColor(1, 1, 1, 1);
            centered(gui, mc.font, SndRoundResultHud.reasonText(state).getString(), w / 2F,
                    titleY + titleHeight + gap, reference, color(MUTED, alpha));
        } else {
            int alpha = fadeIn(elapsed, switchAt, 4);
            if (alpha >= 4) standings(gui, mc, state, w, h, team, true, alpha, alpha);
        }
    }

    private static void standings(GuiGraphics gui, Minecraft mc, ModeRuntimeStateSnapshot state, int w, int h,
                                  String team, boolean finalPage, int scoreAlpha, int boardAlpha) {
        int margin = Mth.clamp(w / 22, 6, 40), gap = Mth.clamp(w / 48, 6, 16);
        int boardWidth = (Math.min(660, w - margin * 2) - gap) / 2;
        int boardX = (w - boardWidth * 2 - gap) / 2;
        float scoreScale = Mth.clamp(h / 95F, 2.5F, 4.5F);
        int scoreY = Math.round(h * .335F), boardY = Math.round(h * .49F);
        int boardHeight = h - boardY - 25;
        if (boardAlpha >= 4) refreshRoster();
        if (finalPage) {
            scoreScale = Mth.clamp(h / 55F, 3.6F, 7.5F);
            int scoreBand = Math.round(8 * scoreScale) + Mth.clamp(h / 16, 9, 25);
            int participants = Math.max(1, Math.max(red.size(), blue.size()));
            int fullHeight = boardWidth < 195 ? 14 + participants * 16 : 17 + participants * 21;
            boardHeight = Math.min(fullHeight, h - scoreBand - 22);
            scoreY = (h - scoreBand - boardHeight) / 2;
            boardY = scoreY + scoreBand;
        }
        String left = "blue".equals(team) ? "blue" : "red";
        String right = "red".equals(left) ? "blue" : "red";
        if (scoreAlpha >= 4) score(gui, mc.font, state, team, left, right, w / 2, scoreY, boardWidth, scoreScale, scoreAlpha);
        if (boardAlpha >= 4) boards(gui, mc, boardX, boardY, boardWidth, gap, boardHeight, "red".equals(left), team, boardAlpha);
    }

    private static int fadeIn(float elapsed, float startTick, float ticks) {
        float t = Mth.clamp((elapsed - startTick) / ticks, 0, 1);
        return Math.round(255 * t * t * (3 - 2 * t));
    }

    private static void score(GuiGraphics gui, Font font, ModeRuntimeStateSnapshot state, String viewer,
                              String left, String right, int mid, int y, int boardWidth, float scale, int alpha) {
        int gap = Math.round(4 * scale);
        int textY = y + Math.round(4 * scale) - 4;
        for (String side : List.of(left, right)) {
            int sign = side.equals(left) ? -1 : 1;
            String value = SndBombClientInput.value(state, side + "Score", "0");
            float half = font.width(value) * scale / 2;
            int ink = color(SndTheme.teamColor(side, viewer), alpha);
            centered(gui, font, value, mid + sign * (gap + half), y, scale, ink);
            String name = Component.translatable("team.codpattern_snd." + side).getString();
            float nameX = mid + sign * Math.max(boardWidth * .50F, gap + 2 * half + 6 + font.width(name) / 2F);
            centered(gui, font, name, nameX, textY, 1F, ink);
        }
        int dot = Math.max(2, Math.round(scale * .7F));
        for (int i = 1; i <= 2; i++) {
            int dotY = y + Math.round(i * 8 * scale / 3);
            gui.fill(mid - dot / 2, dotY, mid - dot / 2 + dot, dotY + dot, color(MUTED, alpha));
        }
    }

    private static void boards(GuiGraphics gui, Minecraft mc, int x, int y, int width, int gap,
                               int height, boolean redLeft, String viewer, int alpha) {
        int count = Math.max(1, Math.max(red.size(), blue.size()));
        int header = width < 195 ? 14 : 17;
        int row = Mth.clamp((height - header) / count, 12, width < 195 ? 16 : 21);
        // A match can have more than six participants per side after substitutions.
        float scale = Math.min(1F, height / (float) (header + count * row));
        gui.pose().pushPose();
        gui.pose().translate(x, y, 0);
        gui.pose().scale(scale, scale, 1);
        int wide = Math.round(width / scale);
        board(gui, mc, 0, wide, header, row, redLeft ? red : blue,
                SndTheme.teamColor(redLeft ? "red" : "blue", viewer), alpha);
        board(gui, mc, Math.round((width + gap) / scale), wide, header, row, redLeft ? blue : red,
                SndTheme.teamColor(redLeft ? "blue" : "red", viewer), alpha);
        gui.pose().popPose();
    }

    private static void board(GuiGraphics gui, Minecraft mc, int x, int width, int headerH, int rowH,
                              List<Row> players, int accent, int alpha) {
        Font font = mc.font;
        boolean compact = width < 195;
        int columns = compact ? 3 : 4;
        int statW = Math.min(compact ? 30 : 43, Math.round(width * (compact ? .183F : .145F)));
        int stats = x + width - columns * statW - 2;
        int nameX = x + 5;
        gui.fill(x, 0, x + width, headerH, color(0x1B292F, alpha * 9 / 10));
        gui.fill(x, 0, x + width, 1, color(accent, alpha * 3 / 4));
        int labelY = (headerH - 8) / 2 + 1;
        gui.drawString(font, Component.translatable(LABEL + "players"), nameX, labelY, color(MUTED, alpha), false);
        int col = 0;
        if (compact) {
            cell(gui, font, Component.translatable(LABEL + "kills_deaths").getString(), stats, col++, statW, labelY, color(MUTED, alpha));
        } else {
            cell(gui, font, Component.translatable(LABEL + "kills").getString(), stats, col++, statW, labelY, color(MUTED, alpha));
            cell(gui, font, Component.translatable(LABEL + "deaths").getString(), stats, col++, statW, labelY, color(MUTED, alpha));
        }
        cell(gui, font, compact ? Component.translatable("hud.codpattern_snd.ratio").getString() : "K/D",
                stats, col++, statW, labelY, color(MUTED, alpha));
        cell(gui, font, Component.translatable(LABEL + "streak").getString(), stats, col, statW, labelY, color(MUTED, alpha));
        if (players.isEmpty()) {
            centered(gui, font, Component.translatable("hud.codpattern.tdm.result.no_player").getString(),
                    x + width / 2F, headerH + 4, 1, color(MUTED, alpha));
        }
        for (int i = 0; i < players.size(); i++) {
            Row p = players.get(i);
            int top = headerH + i * rowH, textY = top + (rowH - 8) / 2;
            boolean local = p.id().equals(mc.player.getUUID());
            gui.fill(x, top, x + width, top + rowH - 1, local ? color(accent, alpha / 4)
                    : color(0x10191E, alpha * 4 / 5));
            if (local) gui.fill(x, top, x + 2, top + rowH - 1, color(accent, alpha));
            drawName(gui, font, p.name(), nameX, top, stats - nameX - 3, rowH, color(local ? 0xFFFFFF : WHITE, alpha));
            col = 0;
            if (compact) {
                cell(gui, font, p.compact(), stats, col++, statW, textY, color(WHITE, alpha));
            } else {
                cell(gui, font, p.kills(), stats, col++, statW, textY, color(WHITE, alpha));
                cell(gui, font, p.deaths(), stats, col++, statW, textY, color(WHITE, alpha));
            }
            cell(gui, font, p.ratio(), stats, col++, statW, textY, color(WHITE, alpha));
            cell(gui, font, p.streak(), stats, col, statW, textY, color(WHITE, alpha));
        }
    }

    private static void drawName(GuiGraphics gui, Font font, String name, int x, int top, int width, int height, int ink) {
        int pixels = Math.max(1, font.width(name));
        float scale = Mth.clamp((float) width / pixels, .75F, 1F);
        gui.pose().pushPose();
        gui.pose().translate(x, top + height / 2F, 0);
        gui.pose().scale(scale, scale, 1F);
        if (pixels * scale <= width + .01F) {
            gui.drawString(font, name, 0, -4, ink, false);
        } else {
            // Keep similar names distinguishable at compact widths.
            int lineWidth = (int) (width / scale);
            String first = font.plainSubstrByWidth(name, Math.min(lineWidth, (pixels + 1) / 2 + 3));
            gui.drawString(font, first, 0, -8, ink, false);
            gui.drawString(font, GuiTextHelper.ellipsize(font, name.substring(first.length()), lineWidth), 0, 0, ink, false);
        }
        gui.pose().popPose();
    }

    private static void cell(GuiGraphics gui, Font font, String text, int start, int column, int width, int y, int ink) {
        float scale = Math.min(1F, (width - 2F) / Math.max(1, font.width(text)));
        centered(gui, font, text, start + (column + .5F) * width, y + (1 - scale) * 4, scale, ink);
    }

    private static void centered(GuiGraphics gui, Font font, String text, float x, float y, float scale,
                                 int ink) {
        gui.pose().pushPose();
        gui.pose().translate(x, y, 0);
        gui.pose().scale(scale, scale, 1);
        gui.drawString(font, text, -font.width(text) / 2, 0, ink, false);
        gui.pose().popPose();
    }

    private static int color(int rgb, int alpha) {
        return (rgb & 0xFFFFFF) | alpha << 24;
    }
}
