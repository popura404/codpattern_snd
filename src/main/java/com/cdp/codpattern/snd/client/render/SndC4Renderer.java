package com.cdp.codpattern.snd.client.render;

import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.c4.SndC4Content;
import com.cdp.codpattern.snd.c4.SndC4Entity;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class SndC4Renderer {
    public static final float ANIMATION_LENGTH = 4.9f;
    private SndC4Renderer() { }

    @SubscribeEvent
    public static void entities(EntityRenderersEvent.RegisterRenderers event) {
        // The authoritative entity never tracks clients; its public projection uses room snapshots.
        event.registerEntityRenderer(SndC4Content.C4_ENTITY.get(), context -> new EntityRenderer<SndC4Entity>(context) {
            @Override public ResourceLocation getTextureLocation(SndC4Entity entity) {
                return ResourceLocation.fromNamespaceAndPath(SndAddon.MOD_ID, "textures/item/aegis_0.png");
            }
        });
    }

    @SubscribeEvent
    public static void reload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) manager -> SndC4Model.invalidate());
    }

    public static void renderStatic(PoseStack pose, MultiBufferSource buffers, int packedLight, boolean opened) {
        SndC4Model.render(pose, buffers, packedLight, opened ? ANIMATION_LENGTH : 0, false, false);
    }

    public static void renderFirstPerson(PoseStack pose, MultiBufferSource buffers, int packedLight,
                                         float animationSeconds, float visibility, boolean defusing) {
        if (visibility <= 0) return;
        pose.pushPose();
        float exit = 1 - Mth.clamp(visibility, 0, 1);
        if (SndC4Model.hasFirstPersonView()) {
            // Withdrawal stays in view space; the model's idle_view supplies
            // its static framing without changing the authored action animation.
            pose.translate(0, -exit * .9, exit * .1);
            pose.mulPose(Axis.XP.rotationDegrees(exit * 24));
            pose.scale(.40f, .40f, .40f);
            SndC4Model.applyFirstPersonView(pose);
        } else {
            // Resource packs authored before idle_view keep their previous placement.
            pose.translate(0, -.48 - exit * .9, -1.80 + exit * .1);
            pose.mulPose(Axis.XP.rotationDegrees(22 + exit * 24));
            pose.scale(.40f, .40f, .40f);
        }
        SndC4Model.render(pose, buffers, packedLight, animationSeconds, true, true);
        pose.popPose();
    }
}
