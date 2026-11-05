package com.cdp.codpattern.snd.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

/** A real preview item; objective ownership remains entirely in the room. */
public final class SndC4ItemRenderer extends BlockEntityWithoutLevelRenderer {
    public SndC4ItemRenderer() {
        super(Minecraft.getInstance().getBlockEntityRenderDispatcher(), Minecraft.getInstance().getEntityModels());
    }

    @Override
    public void renderByItem(ItemStack stack, ItemDisplayContext context, PoseStack pose, MultiBufferSource buffers,
                             int light, int overlay) {
        pose.pushPose();
        pose.translate(.5, .35, .5);
        if (context == ItemDisplayContext.GUI) {
            pose.mulPose(Axis.XP.rotationDegrees(25));
            pose.mulPose(Axis.YP.rotationDegrees(-35));
            pose.scale(.42f, .42f, .42f);
        } else if (context.firstPerson()) {
            // Vanilla already offsets the hand down and sideways; keep the case above the hotbar.
            float side = context == ItemDisplayContext.FIRST_PERSON_LEFT_HAND ? -1 : 1;
            pose.translate(-side * .18, .48, -.25);
            pose.mulPose(Axis.XP.rotationDegrees(20));
            pose.scale(.30f, .30f, .30f);
        } else {
            pose.scale(.25f, .25f, .25f);
        }
        SndC4Renderer.renderStatic(pose, buffers, light, false);
        pose.popPose();
    }
}
