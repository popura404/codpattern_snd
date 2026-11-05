package com.cdp.codpattern.snd.client.render;

import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.client.SndBombClientInput;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Render the scene projection only from the recipient-filtered objective snapshot. */
@Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, value = Dist.CLIENT)
public final class SndC4WorldRenderer {
    private SndC4WorldRenderer() { }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        var snapshot = SndBombClientInput.snapshot().orElse(null);
        if (snapshot == null || !"PLAYING".equals(snapshot.phaseKey())
                || !mc.level.dimension().location().toString().equals(SndBombClientInput.value(snapshot, "mapDimension", ""))) return;
        String state = SndBombClientInput.value(snapshot, "bombState", "INACTIVE");
        if (!state.equals("GROUND") && !state.equals("PLANTED")) return;
        try {
            Vec3 position = new Vec3(Double.parseDouble(SndBombClientInput.value(snapshot, "bombX", "")),
                    Double.parseDouble(SndBombClientInput.value(snapshot, "bombY", "")),
                    Double.parseDouble(SndBombClientInput.value(snapshot, "bombZ", "")));
            if (!Double.isFinite(position.x) || !Double.isFinite(position.y) || !Double.isFinite(position.z)) return;
            Vec3 relative = position.subtract(event.getCamera().getPosition());
            if (relative.lengthSqr() > 128 * 128) return;
            var pose = event.getPoseStack();
            pose.pushPose();
            pose.translate(relative.x, relative.y + .015, relative.z);
            pose.scale(.35f, .35f, .35f);
            SndC4Renderer.renderStatic(pose, mc.renderBuffers().bufferSource(),
                    LevelRenderer.getLightColor(mc.level, BlockPos.containing(position)), state.equals("PLANTED"));
            pose.popPose();
            mc.renderBuffers().bufferSource().endBatch();
        } catch (NumberFormatException incompleteSnapshot) { /* Hidden coordinates are intentionally absent. */ }
    }
}
