package com.cdp.codpattern.snd.client;

import com.cdp.codpattern.snd.deploy.SndDeployNetwork;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

import java.util.UUID;

/** Project a click in the uncovered world alongside the deployment panel, like the built-in map creator. */
final class SndDeployPicker {
    private SndDeployPicker() { }

    static boolean pick(UUID session, double mouseX, double mouseY, int button) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.screen == null
                || (button != GLFW.GLFW_MOUSE_BUTTON_LEFT && button != GLFW.GLFW_MOUSE_BUTTON_RIGHT)) return false;
        var camera = mc.gameRenderer.getMainCamera();
        int width = mc.screen.width, height = mc.screen.height;
        double tan = Math.tan(Math.toRadians(mc.options.fov().get()) * 0.5);
        double right = (2 * mouseX - width) / height * tan;
        double up = (height - 2 * mouseY) / height * tan;
        Vec3 ray = new Vec3(camera.getLookVector()).subtract(new Vec3(camera.getLeftVector()).scale(right))
                .add(new Vec3(camera.getUpVector()).scale(up)).normalize();
        Vec3 eye = camera.getPosition();
        var hit = mc.level.clip(new ClipContext(eye, eye.add(ray.scale(mc.player.getBlockReach())),
                ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, mc.player));
        if (hit.getType() != HitResult.Type.BLOCK) return false;
        SndDeployNetwork.pick(session, button == GLFW.GLFW_MOUSE_BUTTON_RIGHT, hit.getBlockPos(), hit.getLocation());
        return true;
    }
}
