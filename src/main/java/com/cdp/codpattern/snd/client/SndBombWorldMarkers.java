package com.cdp.codpattern.snd.client;

import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.SndTheme;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Objective labels use only the recipient-specific coordinates supplied by the server. */
@Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SndBombWorldMarkers {
    private SndBombWorldMarkers() { }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.options.hideGui || SndSpectatorClient.hidesHud()
                || !event.getCamera().isInitialized()) return;
        var snapshot = SndBombClientInput.snapshot().orElse(null);
        if (snapshot == null || !(snapshot.phaseKey().equals("PLAYING") || snapshot.phaseKey().equals("WARMUP"))
                || !mc.level.dimension().location().toString().equals(SndBombClientInput.value(snapshot, "mapDimension", ""))) return;
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableDepthTest();
        RenderSystem.disableCull();
        try {
            String state = SndBombClientInput.value(snapshot, "bombState", "INACTIVE");
            if (!state.equals("PLANTED")) {
                marker(event, snapshot, "siteA", Component.translatable("hud.codpattern_snd.marker.site", "A"), 1.6, SndTheme.LIGHT);
                marker(event, snapshot, "siteB", Component.translatable("hud.codpattern_snd.marker.site", "B"), 1.6, SndTheme.LIGHT);
            }
            if (state.equals("GROUND") || state.equals("PLANTED") || state.equals("CARRIED")) {
                // Do not cover the local player's crosshair with their own carried-bomb label.
                if (!state.equals("CARRIED") || !SndBombClientInput.value(snapshot, "bombCarrying", "false").equals("true")) {
                    Component label = Component.translatable("hud.codpattern_snd.marker." + state.toLowerCase(java.util.Locale.ROOT),
                            SndBombClientInput.value(snapshot, "bombSite", ""));
                    marker(event, snapshot, "bomb", label, state.equals("CARRIED") ? 2.2 : .8, SndTheme.ACCENT);
                }
            }
            mc.renderBuffers().bufferSource().endBatch();
        } finally {
            RenderSystem.enableCull();
            RenderSystem.enableDepthTest();
            RenderSystem.disableBlend();
        }
    }

    private static void marker(RenderLevelStageEvent event, ModeRuntimeStateSnapshot snapshot, String prefix,
                               Component label, double offset, int color) {
        Vec3 point = position(snapshot, prefix);
        if (point == null) return;
        Minecraft mc = Minecraft.getInstance();
        Vec3 relative = point.add(0, offset, 0).subtract(event.getCamera().getPosition());
        double distance = relative.length();
        if (distance < .2 || distance > 512) return;
        var look = event.getCamera().getLookVector();
        Vec3 forward = new Vec3(look.x(), look.y(), look.z());
        double depth = relative.dot(forward);
        if (depth <= 0) return;
        var pose = event.getPoseStack();
        pose.pushPose();
        try {
            pose.translate(relative.x, relative.y, relative.z);
            pose.mulPose(mc.getEntityRenderDispatcher().cameraOrientation());
            // Perspective uses forward depth, so nearby labels retain the same readable screen size.
            float scale = (float)Math.min(.25, depth * .0025);
            pose.scale(-scale, -scale, scale);
            Component text = Component.translatable("hud.codpattern_snd.marker.distance", label, Math.round(distance));
            mc.font.drawInBatch(text, -mc.font.width(text) / 2f, 0, color, false, pose.last().pose(),
                    mc.renderBuffers().bufferSource(), Font.DisplayMode.SEE_THROUGH, 0x99221A16, LightTexture.FULL_BRIGHT);
        } finally { pose.popPose(); }
    }

    private static Vec3 position(ModeRuntimeStateSnapshot state, String prefix) {
        // Site coordinates use siteAx/siteAy/siteAz; bomb coordinates use bombX/bombY/bombZ.
        String x = prefix.equals("bomb") ? "X" : "x";
        String y = prefix.equals("bomb") ? "Y" : "y";
        String z = prefix.equals("bomb") ? "Z" : "z";
        try {
            double px = Double.parseDouble(SndBombClientInput.value(state, prefix + x, ""));
            double py = Double.parseDouble(SndBombClientInput.value(state, prefix + y, ""));
            double pz = Double.parseDouble(SndBombClientInput.value(state, prefix + z, ""));
            return Double.isFinite(px) && Double.isFinite(py) && Double.isFinite(pz) ? new Vec3(px, py, pz) : null;
        } catch (NumberFormatException missing) { return null; }
    }
}
