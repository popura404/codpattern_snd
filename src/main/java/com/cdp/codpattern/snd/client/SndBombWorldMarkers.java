package com.cdp.codpattern.snd.client;

import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.SndTheme;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;

/** Objective markers use only the recipient-specific coordinates supplied by the server. */
@Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SndBombWorldMarkers {
    private static final float HALF_SIZE = 16, INNER_EDGE = 15.2f;
    private static final float FLOOR_STRIPE_WIDTH = .14f;
    // Opaque terrain state uses LEQUAL, writes depth, and culls the underside of the upward-wound strips.
    private static final RenderType FLOOR_OUTLINE = RenderType.create("codpattern_snd_site_floor",
            DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS, 512, false, false,
            RenderType.CompositeState.builder()
                    .setShaderState(new RenderStateShard.ShaderStateShard(GameRenderer::getPositionColorShader))
                    .createCompositeState(false));

    private enum Action {
        ATTACK("attack_site", SndTheme.HOSTILE), DEFEND("defend_site", SndTheme.FRIENDLY),
        DEFUSE("defuse_site", SndTheme.HOSTILE), PICK_UP("ground", SndTheme.FRIENDLY),
        PROTECT("carried", SndTheme.FRIENDLY);

        final Component label;
        final int color;

        Action(String key, int color) {
            this.label = Component.translatable("hud.codpattern_snd.marker." + key);
            this.color = color;
        }
    }

    private SndBombWorldMarkers() { }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        boolean drawFloor = event.getStage() == RenderLevelStageEvent.Stage.AFTER_CUTOUT_BLOCKS;
        if (!drawFloor && event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.options.hideGui || SndSpectatorClient.hidesHud() || SndSpectatorClient.watchingBomb()
                || !event.getCamera().isInitialized()) return;
        var snapshot = SndBombClientInput.snapshot().orElse(null);
        if (snapshot == null || !(snapshot.phaseKey().equals("PLAYING") || snapshot.phaseKey().equals("WARMUP"))
                || !mc.level.dimension().location().toString().equals(SndBombClientInput.value(snapshot, "mapDimension", ""))) return;
        boolean attacking = "attack".equals(SndBombClientInput.value(snapshot, "role", ""));
        String state = SndBombClientInput.value(snapshot, "bombState", "");
        boolean planted = "PLANTED".equals(state);
        String target = SndBombClientInput.value(snapshot, "bombSite", "");
        Vec3 siteA = !planted || "A".equals(target) ? SndBombClientInput.position(snapshot, "siteA") : null;
        Vec3 siteB = !planted || "B".equals(target) ? SndBombClientInput.position(snapshot, "siteB") : null;
        Action action = attacking ? Action.ATTACK : Action.DEFEND;
        if (planted) action = attacking ? Action.DEFEND : Action.DEFUSE;
        if (drawFloor) {
            floorOutline(event, snapshot, "siteA", siteA, action.color);
            floorOutline(event, snapshot, "siteB", siteB, action.color);
            mc.renderBuffers().bufferSource().endBatch(FLOOR_OUTLINE);
            return;
        }
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableDepthTest();
        RenderSystem.disableCull();
        try {
            marker(event, siteA, 1.6, "A", action);
            marker(event, siteB, 1.6, "B", action);
            if (attacking && "GROUND".equals(state)) {
                marker(event, SndBombClientInput.position(snapshot, "bomb"), 1, "C4", Action.PICK_UP);
            } else if (attacking && "CARRIED".equals(state) && !"true".equals(SndBombClientInput.value(snapshot, "bombCarrying", ""))) {
                var id = SndBombClientInput.number(snapshot, "bombCarrierEntityId", -1);
                var carrier = id < 0 ? null : mc.level.getEntity(id);
                if (carrier == null || carrier != event.getCamera().getEntity()) {
                    var position = carrier == null ? SndBombClientInput.position(snapshot, "bomb") : carrier.getPosition(event.getPartialTick());
                    marker(event, position, carrier == null ? 2.2 : carrier.getBbHeight() + .4, "C4", Action.PROTECT);
                }
            }
            mc.renderBuffers().bufferSource().endBatch();
        } finally {
            RenderSystem.enableCull();
            RenderSystem.enableDepthTest();
            RenderSystem.disableBlend();
        }
    }

    private static void floorOutline(RenderLevelStageEvent event, ModeRuntimeStateSnapshot snapshot, String site,
                                     Vec3 center, int color) {
        if (center == null) return;
        int width = SndBombClientInput.number(snapshot, site + "Width", 0);
        int depth = SndBombClientInput.number(snapshot, site + "Depth", 0);
        int floorY = SndBombClientInput.number(snapshot, site + "FloorY", Integer.MIN_VALUE);
        if (width <= 0 || depth <= 0 || floorY == Integer.MIN_VALUE) return;

        Vec3 camera = event.getCamera().getPosition();
        var matrix = new Matrix4f(event.getPoseStack().last().pose())
                .translate((float)(center.x - camera.x), (float)(floorY + .012 - camera.y), (float)(center.z - camera.z));
        var quad = Minecraft.getInstance().renderBuffers().bufferSource().getBuffer(FLOOR_OUTLINE);
        float x = width * .5f, z = depth * .5f;
        float innerX = x - FLOOR_STRIPE_WIDTH, innerZ = z - FLOOR_STRIPE_WIDTH;
        floorStrip(quad, matrix, -x, -z, x, -innerZ, color);
        floorStrip(quad, matrix, -x, innerZ, x, z, color);
        floorStrip(quad, matrix, -x, -innerZ, -innerX, innerZ, color);
        floorStrip(quad, matrix, innerX, -innerZ, x, innerZ, color);
    }

    private static void floorStrip(VertexConsumer quad, Matrix4f matrix, float minX, float minZ, float maxX,
                                   float maxZ, int color) {
        quad.vertex(matrix, minX, 0, minZ).color(color).endVertex();
        quad.vertex(matrix, minX, 0, maxZ).color(color).endVertex();
        quad.vertex(matrix, maxX, 0, maxZ).color(color).endVertex();
        quad.vertex(matrix, maxX, 0, minZ).color(color).endVertex();
    }

    private static void marker(RenderLevelStageEvent event, Vec3 point, double offset, String title, Action action) {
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
            // Project distant objectives inside the far plane on their original sightline.
            double projection = Math.min(1, 12 / distance);
            pose.translate(relative.x * projection, relative.y * projection, relative.z * projection);
            pose.mulPose(mc.getEntityRenderDispatcher().cameraOrientation());
            // Perspective uses forward depth, so nearby labels retain the same readable screen size.
            float scale = (float)(depth * projection * .0030);
            pose.scale(-scale, -scale, scale);
            var buffer = mc.renderBuffers().bufferSource();
            // Flush the see-through plate before the glyphs so the fill stays behind both lines.
            var plate = RenderType.textBackgroundSeeThrough();
            var quad = buffer.getBuffer(plate);
            var matrix = pose.last().pose();
            rect(quad, matrix, -INNER_EDGE, -INNER_EDGE, INNER_EDGE, INNER_EDGE, 0x70101720);
            int outline = 0xCE000000 | (action.color & 0xFFFFFF);
            rect(quad, matrix, -HALF_SIZE, -HALF_SIZE, HALF_SIZE, -INNER_EDGE, outline);
            rect(quad, matrix, -HALF_SIZE, INNER_EDGE, HALF_SIZE, HALF_SIZE, outline);
            rect(quad, matrix, -HALF_SIZE, -INNER_EDGE, -INNER_EDGE, INNER_EDGE, outline);
            rect(quad, matrix, INNER_EDGE, -INNER_EDGE, HALF_SIZE, INNER_EDGE, outline);
            buffer.endBatch(plate);
            line(mc, matrix, Component.literal(title), -11.6f, 1.9f, 0xF2F6F8FB);
            line(mc, matrix, action.label, 4.2f, 1.08f, 0xF6000000 | (action.color & 0xFFFFFF));
        } finally { pose.popPose(); }
    }

    private static void rect(VertexConsumer quad, Matrix4f matrix, float left, float top, float right, float bottom,
                             int color) {
        quad.vertex(matrix, left, top, 0).color(color).uv2(LightTexture.FULL_BRIGHT).endVertex();
        quad.vertex(matrix, left, bottom, 0).color(color).uv2(LightTexture.FULL_BRIGHT).endVertex();
        quad.vertex(matrix, right, bottom, 0).color(color).uv2(LightTexture.FULL_BRIGHT).endVertex();
        quad.vertex(matrix, right, top, 0).color(color).uv2(LightTexture.FULL_BRIGHT).endVertex();
    }

    private static void line(Minecraft mc, Matrix4f matrix, Component text, float top, float scale, int color) {
        int width = mc.font.width(text);
        if (width == 0) return;
        float fit = Math.min(scale, (HALF_SIZE * 2 - 4) / width);
        var transform = new Matrix4f(matrix).translate(0, top, 0).scale(fit);
        mc.font.drawInBatch(text, -width / 2f, 0, color, false, transform, mc.renderBuffers().bufferSource(),
                Font.DisplayMode.SEE_THROUGH, 0, LightTexture.FULL_BRIGHT);
    }
}
