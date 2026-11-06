package com.cdp.codpattern.snd.client;

import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.SndTheme;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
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
        if (mc.player == null || mc.level == null || mc.options.hideGui || SndSpectatorClient.hidesHud() || SndSpectatorClient.watchingBomb()
                || !event.getCamera().isInitialized()) return;
        var snapshot = SndBombClientInput.snapshot().orElse(null);
        if (snapshot == null || !(snapshot.phaseKey().equals("PLAYING") || snapshot.phaseKey().equals("WARMUP"))
                || !mc.level.dimension().location().toString().equals(SndBombClientInput.value(snapshot, "mapDimension", ""))) return;
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableDepthTest();
        RenderSystem.disableCull();
        try {
            boolean attacking = "attack".equals(SndBombClientInput.value(snapshot, "role", ""));
            String siteLabel = "hud.codpattern_snd.marker." + (attacking ? "attack_site" : "defend_site");
            marker(event, position(snapshot, "siteA"), Component.translatable(siteLabel, "A"), 1.6, SndTheme.LIGHT);
            marker(event, position(snapshot, "siteB"), Component.translatable(siteLabel, "B"), 1.6, SndTheme.LIGHT);
            String state = SndBombClientInput.value(snapshot, "bombState", "");
            if (attacking && "GROUND".equals(state)) {
                marker(event, position(snapshot, "bomb"), Component.translatable("hud.codpattern_snd.marker.ground"), 1, SndTheme.ACCENT);
            } else if (attacking && "CARRIED".equals(state) && !"true".equals(SndBombClientInput.value(snapshot, "bombCarrying", ""))) {
                var id = SndBombClientInput.number(snapshot, "bombCarrierEntityId", -1);
                var carrier = id < 0 ? null : mc.level.getEntity(id);
                if (carrier == null || carrier != event.getCamera().getEntity()) {
                    var position = carrier == null ? position(snapshot, "bomb") : carrier.getPosition(event.getPartialTick());
                    marker(event, position, Component.translatable("hud.codpattern_snd.marker.carried"),
                            carrier == null ? 2.2 : carrier.getBbHeight() + .4, 0xFF92DFCB);
                }
            }
            mc.renderBuffers().bufferSource().endBatch();
        } finally {
            RenderSystem.enableCull();
            RenderSystem.enableDepthTest();
            RenderSystem.disableBlend();
        }
    }

    private static void marker(RenderLevelStageEvent event, Vec3 point,
                               Component label, double offset, int color) {
        if (point == null) return;
        Minecraft mc = Minecraft.getInstance();
        Vec3 relative = point.add(0, offset, 0).subtract(event.getCamera().getPosition());
        double distance = relative.length();
        if (distance < .2) return;
        var look = event.getCamera().getLookVector();
        Vec3 forward = new Vec3(look.x(), look.y(), look.z());
        double depth = relative.dot(forward);
        if (depth <= 0) return;
        var pose = event.getPoseStack();
        pose.pushPose();
        try {
            // Draw along the same sightline inside the camera's far plane. The distance label
            // still uses the real target, including objectives beyond entity/chunk tracking.
            double projection = Math.min(1, 12 / distance);
            pose.translate(relative.x * projection, relative.y * projection, relative.z * projection);
            pose.mulPose(mc.getEntityRenderDispatcher().cameraOrientation());
            // Perspective uses forward depth, so nearby labels retain the same readable screen size.
            float scale = (float)(depth * projection * .0036);
            pose.scale(-scale, -scale, scale);
            var buffer = mc.renderBuffers().bufferSource();
            Component meters = Component.translatable("hud.codpattern_snd.marker.meters", Math.round(distance));
            // Flush a single translucent plate before the two text lines. Batching Font's
            // per-line background with see-through glyphs can paint it over the lettering.
            var plate = RenderType.textBackgroundSeeThrough();
            var quad = buffer.getBuffer(plate);
            var matrix = pose.last().pose();
            float edge = Math.max(mc.font.width(label), mc.font.width(meters)) / 2f + 3;
            float top = -mc.font.lineHeight - 2, bottom = mc.font.lineHeight + 2;
            quad.vertex(matrix, -edge, top, 0).color(24, 21, 19, 158).uv2(LightTexture.FULL_BRIGHT).endVertex();
            quad.vertex(matrix, -edge, bottom, 0).color(24, 21, 19, 158).uv2(LightTexture.FULL_BRIGHT).endVertex();
            quad.vertex(matrix, edge, bottom, 0).color(24, 21, 19, 158).uv2(LightTexture.FULL_BRIGHT).endVertex();
            quad.vertex(matrix, edge, top, 0).color(24, 21, 19, 158).uv2(LightTexture.FULL_BRIGHT).endVertex();
            buffer.endBatch(plate);
            mc.font.drawInBatch(label, -mc.font.width(label) / 2f, -mc.font.lineHeight, 0xEB000000 | (color & 0xFFFFFF),
                    false, matrix, buffer, Font.DisplayMode.SEE_THROUGH, 0, LightTexture.FULL_BRIGHT);
            mc.font.drawInBatch(meters, -mc.font.width(meters) / 2f, 1, 0xDCFFF7EB, false, matrix, buffer,
                    Font.DisplayMode.SEE_THROUGH, 0, LightTexture.FULL_BRIGHT);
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
