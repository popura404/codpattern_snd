package com.cdp.codpattern.snd.hud;

import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.runtime.MatchOpeningTiming;
import com.cdp.codpattern.app.tdm.service.PhaseStateMachine;
import com.cdp.codpattern.client.gui.GuiTextHelper;
import com.cdp.codpattern.client.gui.screen.ModeRoomScreen;
import com.cdp.codpattern.client.gui.screen.ModeSelectScreen;
import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.client.SndBombClientInput;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.opengl.GL11;

import java.util.Locale;

/** The built-in deployment timeline, driven by this room's clock and drawn behind menus. */
@Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, value = Dist.CLIENT)
public final class SndOpeningHud {
    private static ModeRuntimeStateSnapshot synced;
    private static int syncedAtTick;
    private static boolean wasOpening;

    private SndOpeningHud() { }

    private static ModeRuntimeStateSnapshot opening() {
        Minecraft mc = Minecraft.getInstance();
        var state = mc.player == null || mc.level == null ? null : SndBombClientInput.snapshot().filter(s ->
                "COUNTDOWN".equals(s.phaseKey()) || ("WARMUP".equals(s.phaseKey()) && SndBombClientInput.number(s, "round", 0) == 1))
                .orElse(null);
        if (state != synced) {
            synced = state;
            if (state != null) syncedAtTick = mc.player.tickCount;
        }
        return state;
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        boolean nowOpening = opening() != null;
        Minecraft mc = Minecraft.getInstance();
        if (nowOpening && !wasOpening && (mc.screen instanceof ModeRoomScreen || mc.screen instanceof ModeSelectScreen)) {
            // The room screen releases its room-list subscription from onClose.
            if (mc.screen instanceof ModeRoomScreen room) room.onClose();
            mc.setScreen(null);
        }
        wasOpening = nowOpening;
    }

    private static float remaining(ModeRuntimeStateSnapshot state, float partialTick) {
        float sinceUpdate = Math.max(0F, Minecraft.getInstance().player.tickCount - syncedAtTick + partialTick);
        return Math.max(0F, state.remainingTimeTicks() - sinceUpdate);
    }

    private record Fade(float black, float info) { }

    private static Fade fade(ModeRuntimeStateSnapshot state, float left) {
        if ("COUNTDOWN".equals(state.phaseKey()))
            return new Fade(smooth(1F - left / PhaseStateMachine.PREPARE_BLACKOUT_FADE_IN_TICKS), 0F);
        int duration = Math.max(1, SndBombClientInput.number(state, "firstWarmupTicks", MatchOpeningTiming.afterTeleportTicks()));
        // Short custom preparations still uncover the world before combat opens.
        float hold = PhaseStateMachine.PREPARE_BLACKOUT_HOLD_TICKS, out = PhaseStateMachine.PREPARE_BLACKOUT_FADE_OUT_TICKS;
        float scale = Math.min(1F, duration / (hold + out));
        float elapsed = Math.max(0F, duration - left);
        float black = smooth(((hold + out) * scale - elapsed) / (out * scale));
        return new Fade(black, black * smooth(elapsed / (50F * scale)));
    }

    private static float smooth(float value) {
        float t = Mth.clamp(value, 0F, 1F);
        return t * t * (3F - 2F * t);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void hideHudDuringBlackout(RenderGuiEvent.Pre event) {
        var state = opening();
        if (state != null && Minecraft.getInstance().screen == null && fade(state, remaining(state, 0)).black() > 0)
            event.setCanceled(true);
    }

    public static boolean render(float partialTick) {
        var state = opening();
        if (state == null) return false;
        Minecraft mc = Minecraft.getInstance();
        if (mc.getOverlay() != null) return true;
        float left = remaining(state, partialTick);
        Fade fade = fade(state, left);
        boolean showText = !mc.options.hideGui && mc.screen == null;
        if (!showText && fade.black() <= 0F) return true;
        int width = mc.getWindow().getGuiScaledWidth(), height = mc.getWindow().getGuiScaledHeight();
        GuiGraphics gui = new GuiGraphics(mc, mc.renderBuffers().bufferSource());
        if (fade.black() > 0F) gui.fill(0, 0, width, height, Math.round(255 * fade.black()) << 24);
        if (showText) {
            int seconds = Math.max(1, Mth.ceil(left / 20F));
            if ("COUNTDOWN".equals(state.phaseKey())) {
                var text = Component.translatable("hud.codpattern.tdm.actionbar.countdown", seconds);
                int x = (width - mc.font.width(text)) / 2, y = height - 68;
                gui.fill(x - 4, y - 4, x + mc.font.width(text) + 4, y + mc.font.lineHeight + 4, 0x55000000);
                gui.drawString(mc.font, text, x, y, -1, true);
            } else {
                int y = height / 2 - Math.round(mc.font.lineHeight * 4.9F / 2);
                scaledText(gui, mc.font, Integer.toString(seconds), width / 2, y, 4.9F, 0xFFFFE28A, true);
                gui.drawCenteredString(mc.font, Component.translatable("hud.codpattern_snd.choose_backpack",
                        Component.translatable("screen.codpattern.backpack.manage_button")), width / 2, height / 2 + 30, -1);
                int alpha = Math.round(255 * fade.info());
                if (alpha >= 4) mapInfo(gui, mc, state, width, height, alpha);
            }
        }
        gui.flush();
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        return true;
    }

    private static void mapInfo(GuiGraphics gui, Minecraft mc, ModeRuntimeStateSnapshot state, int width, int height, int alpha) {
        String map = RoomId.decode(state.roomKey()).mapName();
        // Leave the middle lane for the warmup countdown, even with long map names.
        int maxWidth = Math.max(1, (width / 2 - 36) / 2);
        int y = height - 90, color = alpha << 24 | 0xFFFFFF;
        scaledText(gui, mc.font, GuiTextHelper.ellipsize(mc.font, Component.translatable("mode.codpattern_snd.name"), maxWidth),
                20, y, 2F, color, false);
        scaledText(gui, mc.font, GuiTextHelper.ellipsize(mc.font, map, maxWidth), 20, y + 28, 2F, color, false);
        long day = Math.floorMod(mc.level.getDayTime() + 6000L, 24000L);
        gui.drawString(mc.font, String.format(Locale.ROOT, "%02d:%02d", day / 1000, day % 1000 * 60 / 1000),
                20, y + 56, alpha << 24 | 0xEAEAEA, true);
    }

    private static void scaledText(GuiGraphics gui, Font font, String text, int x, int y, float scale,
                                   int color, boolean center) {
        gui.pose().pushPose();
        gui.pose().translate(x, y, 0);
        gui.pose().scale(scale, scale, 1);
        gui.drawString(font, text, center ? -font.width(text) / 2 : 0, 0, color, true);
        gui.pose().popPose();
    }
}
