package com.cdp.codpattern.snd.hud;

import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.client.gui.GuiTextHelper;
import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.SndTheme;
import com.cdp.codpattern.snd.client.SndBombClientInput;
import com.cdp.codpattern.snd.room.SndMap;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Players remaining this round. Slot zero is nearest the center on either side. */
@Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, value = Dist.CLIENT)
public final class SndSurvivorHud {
    private static final ResourceLocation ICONS = ResourceLocation.fromNamespaceAndPath(SndAddon.MOD_ID, "textures/gui/survivors.png");
    private static final int STEP = 19, INNER = 25, FLASH_MS = 1000;
    private static final int TILE = 16, ATLAS_WIDTH = 5 * TILE;
    private static final int C4_PULSE_TICKS = 28;
    private static ClientPacketListener connection;
    private static Round round;
    private static int redAlive, blueAlive;
    private static long flashUntil;

    private record Round(String room, String match, int number) {
        static Round of(ModeRuntimeStateSnapshot state) {
            return new Round(state.roomKey(), SndBombClientInput.value(state, "generation", ""),
                    SndBombClientInput.number(state, "round", 0));
        }
    }
    private SndSurvivorHud() {}

    private static boolean showsSurvivors(ModeRuntimeStateSnapshot state) {
        return "PLAYING".equals(state.phaseKey()) || "ROUND_RESOLVED".equals(state.phaseKey());
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        var state = mc.level == null ? null : SndBombClientInput.snapshot().orElse(null);
        if (state == null || !showsSurvivors(state)) {
            round = null;
            connection = null;
            flashUntil = 0;
            return;
        }
        Round next = Round.of(state);
        int red = SndBombClientInput.number(state, "redAlive", 0);
        int blue = SndBombClientInput.number(state, "blueAlive", 0);
        // Track changes even during the death camera: an old loss must not flash when FOLLOW opens.
        if (connection != mc.getConnection() || !next.equals(round)) flashUntil = 0;
        else if (red != redAlive || blue != blueAlive) flashUntil = Util.getMillis() + FLASH_MS;
        connection = mc.getConnection();
        round = next;
        redAlive = red;
        blueAlive = blue;
    }

    static void render(GuiGraphics gui, Font font, int width, int height, ModeRuntimeStateSnapshot state, float partialTick) {
        if (!showsSurvivors(state) || round == null || !round.equals(Round.of(state))) return;
        String team = SndBombClientInput.value(state, "team", "");
        if (!"red".equals(team) && !"blue".equals(team)) return;
        int redSlots = Mth.clamp(SndBombClientInput.number(state, "redTotal", 0), 0, SndMap.TEAM_LIMIT);
        int blueSlots = Mth.clamp(SndBombClientInput.number(state, "blueTotal", 0), 0, SndMap.TEAM_LIMIT);
        if (redSlots + blueSlots == 0) return;
        boolean homeRed = team.equals("red");
        float scale = GuiTextHelper.referenceScale();
        // Keep the lane around the center quarter clear of the side HUD, including six-a-side.
        int extent = INNER + (Math.max(redSlots, blueSlots) - 1) * STEP + 8;
        scale = Math.min(scale, width * .25f / extent);
        gui.pose().pushPose();
        try {
            gui.pose().translate(width / 2, Math.round(height * .22f), 0);
            gui.pose().scale(scale, scale, 1);
            drawSide(gui, true, homeRed ? redSlots : blueSlots, homeRed ? redAlive : blueAlive);
            drawSide(gui, false, homeRed ? blueSlots : redSlots, homeRed ? blueAlive : redAlive);
            boolean planted = "PLANTED".equals(SndBombClientInput.value(state, "bombState", ""));
            if (planted) drawPlantedC4(gui, partialTick);
            else drawIcon(gui, 0, 3);
            long remaining = flashUntil - Util.getMillis();
            if (remaining > 0) {
                int alpha = Math.min(255, (int)(255 * remaining / 350));
                if (alpha >= 8) drawCount(gui, font, homeRed, alpha);
            }
        } finally {
            gui.pose().popPose();
        }
    }

    private static void drawSide(GuiGraphics gui, boolean friendly, int total, int alive) {
        for (int i = 0; i < total; i++) {
            int x = (friendly ? -1 : 1) * (INNER + i * STEP);
            int sprite = i >= alive ? 2 : friendly ? 1 : 0;
            drawIcon(gui, x, sprite);
        }
    }

    private static void drawIcon(GuiGraphics gui, int x, int sprite) {
        gui.blit(ICONS, x - TILE / 2, -TILE / 2, sprite * TILE, 0, TILE, TILE, ATLAS_WIDTH, TILE);
    }

    private static void drawPlantedC4(GuiGraphics gui, float partialTick) {
        float ticks = Minecraft.getInstance().level.getGameTime() % C4_PULSE_TICKS + partialTick;
        float pulse = 0.5F - 0.5F * Mth.cos(Mth.TWO_PI * ticks / C4_PULSE_TICKS);
        float scale = Mth.lerp(pulse, 1F, 1.24F);
        float light = Mth.lerp(pulse, 0.78F, 1F);
        gui.pose().pushPose();
        try {
            gui.pose().scale(scale, scale, 1);
            gui.setColor(light, light, light, 1);
            drawIcon(gui, 0, 4);
        } finally {
            gui.setColor(1, 1, 1, 1);
            gui.pose().popPose();
        }
    }

    private static void drawCount(GuiGraphics gui, Font font, boolean homeRed, int alpha) {
        String home = Integer.toString(homeRed ? redAlive : blueAlive);
        String away = Integer.toString(homeRed ? blueAlive : redAlive);
        int opacity = alpha << 24;
        int v = font.width("V"), gap = 4, y = 11;
        int left = -v / 2 - gap - font.width(home), right = v - v / 2 + gap;
        gui.fill(left - 4, y - 2, right + font.width(away) + 4, y + font.lineHeight + 1,
                (alpha * 145 / 255 << 24) | 0x101822);
        gui.drawString(font, home, left, y, opacity | (SndTheme.FRIENDLY & 0xFFFFFF), true);
        gui.drawString(font, "V", -v / 2, y, opacity | 0xF4F4F2, true);
        gui.drawString(font, away, right, y, opacity | (SndTheme.HOSTILE & 0xFFFFFF), true);
    }
}
