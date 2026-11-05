package com.cdp.codpattern.snd.client.render;

import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.logging.LogUtils;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Runtime geometry retains mesh faces; animation is baked from the original Bezier curves. */
final class SndC4Model {
    static final ResourceLocation RESOURCE = ResourceLocation.fromNamespaceAndPath("codpattern_snd", "models/c4/aegis.json");
    private static final RenderType[] MATERIALS = {
            RenderType.entityCutoutNoCull(ResourceLocation.fromNamespaceAndPath("codpattern_snd", "textures/item/aegis_0.png")),
            RenderType.entityCutoutNoCull(ResourceLocation.fromNamespaceAndPath("codpattern_snd", "textures/item/aegis_1.png"))};
    private static SndC4Model cached;
    private static boolean failed;
    private final List<Bone> bones = new ArrayList<>();
    private final int fps;
    private final int frames;
    private Matrix4f idleViewInverse;
    private Matrix3f idleViewNormalInverse;

    private static final class Bone {
        String name;
        int parent;
        boolean arm;
        float[] pivot, rotation, animation;
        List<float[]> faces = new ArrayList<>();
        List<Integer> children = new ArrayList<>();
    }

    private SndC4Model() throws Exception {
        var resource = Minecraft.getInstance().getResourceManager().getResourceOrThrow(RESOURCE);
        try (var reader = new InputStreamReader(resource.open(), StandardCharsets.UTF_8)) {
            var json = JsonParser.parseReader(reader).getAsJsonObject();
            if (json.get("format").getAsInt() != 1) throw new IllegalArgumentException("Unsupported C4 resource format");
            fps = json.get("fps").getAsInt();
            frames = json.get("frameCount").getAsInt();
            for (var entry : json.getAsJsonArray("bones")) {
                var data = entry.getAsJsonObject();
                var bone = new Bone();
                bone.name = data.get("name").getAsString();
                bone.parent = data.get("parent").getAsInt();
                bone.arm = data.get("arm").getAsBoolean();
                bone.pivot = array(data.getAsJsonArray("pivot"));
                bone.rotation = array(data.getAsJsonArray("rotation"));
                bone.animation = array(data.getAsJsonArray("animation"));
                for (var face : data.getAsJsonArray("faces")) bone.faces.add(array(face.getAsJsonArray()));
                int index = bones.size();
                bones.add(bone);
                if (bone.parent >= 0) bones.get(bone.parent).children.add(index);
            }
        }
        prepareIdleView();
    }

    private void prepareIdleView() {
        int view = -1;
        for (int i = 0; i < bones.size(); i++) {
            if (!bones.get(i).name.equals("idle_view")) continue;
            if (view >= 0) {
                LogUtils.getLogger().warn("AEGIS C4 has multiple idle_view groups; using legacy first-person placement");
                return;
            }
            view = i;
        }
        if (view < 0) return;
        List<Integer> path = new ArrayList<>();
        for (int index = view; index >= 0; index = bones.get(index).parent) path.add(index);
        PoseStack placement = new PoseStack();
        for (int i = path.size() - 1; i >= 0; i--) {
            Bone bone = bones.get(path.get(i));
            float[] parent = bone.parent < 0 ? new float[3] : bones.get(bone.parent).pivot;
            placement.translate((bone.pivot[0] - parent[0]) / 16f,
                    (bone.pivot[1] - parent[1]) / 16f,
                    (bone.pivot[2] - parent[2]) / 16f);
            placement.mulPose(Axis.ZP.rotationDegrees(bone.rotation[2]));
            placement.mulPose(Axis.YP.rotationDegrees(bone.rotation[1]));
            placement.mulPose(Axis.XP.rotationDegrees(bone.rotation[0]));
        }
        // Only the authored static placement is inverted. Root and hand animation
        // remain in the draw pass, rather than being canceled by the view transform.
        idleViewInverse = new Matrix4f(placement.last().pose()).invert();
        idleViewNormalInverse = new Matrix3f(placement.last().normal()).invert();
    }

    private static float[] array(com.google.gson.JsonArray json) {
        float[] result = new float[json.size()];
        for (int i = 0; i < result.length; i++) result[i] = json.get(i).getAsFloat();
        return result;
    }

    static void invalidate() { cached = null; failed = false; }

    private static SndC4Model model() {
        if (failed) return null;
        if (cached == null) {
            try { cached = new SndC4Model(); }
            catch (Exception error) {
                failed = true;
                LogUtils.getLogger().error("Cannot load AEGIS C4 model", error);
                return null;
            }
        }
        return cached;
    }

    static boolean hasFirstPersonView() {
        SndC4Model model = model();
        return model != null && model.idleViewInverse != null;
    }

    static void applyFirstPersonView(PoseStack pose) {
        SndC4Model model = model();
        if (model == null || model.idleViewInverse == null) return;
        pose.mulPoseMatrix(model.idleViewInverse);
        // PoseStack.mulPoseMatrix does not update the normal matrix.
        pose.last().normal().mul(model.idleViewNormalInverse);
    }

    static void render(PoseStack pose, MultiBufferSource buffers, int light, float seconds, boolean arms, boolean animateRoot) {
        if (model() == null) return;
        float frame = Mth.clamp(seconds * cached.fps, 0, cached.frames - 1);
        // Custom render types share BufferSource's fallback builder. Finish each material
        // before requesting the next; cached consumers cannot outlive a material switch.
        for (int material = 0; material < MATERIALS.length; material++) {
            VertexConsumer buffer = buffers.getBuffer(MATERIALS[material]);
            for (int i = 0; i < cached.bones.size(); i++) if (cached.bones.get(i).parent < 0)
                cached.draw(i, pose, buffer, light, frame, arms, animateRoot, material);
        }
    }

    private void draw(int index, PoseStack pose, VertexConsumer buffer, int light, float frame,
                      boolean arms, boolean animateRoot, int material) {
        Bone bone = bones.get(index);
        if (bone.arm && !arms) return;
        boolean animated = bone.animation.length > 0 && (animateRoot || bone.parent >= 0);
        float[] parent = bone.parent < 0 ? new float[3] : bones.get(bone.parent).pivot;
        pose.pushPose();
        pose.translate((bone.pivot[0] - parent[0] + value(bone, frame, 0, animated)) / 16f,
                (bone.pivot[1] - parent[1] + value(bone, frame, 1, animated)) / 16f,
                (bone.pivot[2] - parent[2] + value(bone, frame, 2, animated)) / 16f);
        pose.mulPose(Axis.ZP.rotationDegrees(bone.rotation[2] + value(bone, frame, 5, animated)));
        pose.mulPose(Axis.YP.rotationDegrees(bone.rotation[1] + value(bone, frame, 4, animated)));
        pose.mulPose(Axis.XP.rotationDegrees(bone.rotation[0] + value(bone, frame, 3, animated)));
        pose.scale(value(bone, frame, 6, animated), value(bone, frame, 7, animated), value(bone, frame, 8, animated));
        var matrix = pose.last();
        int packedLight = bone.name.endsWith("_on") ? LightTexture.FULL_BRIGHT : light;
        for (float[] face : bone.faces) {
            if ((int)face[0] != material) continue;
            for (int v = 0; v < 4; v++) {
                int p = 4 + v * 5;
                buffer.vertex(matrix.pose(), face[p], face[p+1], face[p+2]).color(255,255,255,255)
                        .uv(face[p+3], face[p+4]).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(packedLight)
                        .normal(matrix.normal(), face[1], face[2], face[3]).endVertex();
            }
        }
        for (int child : bone.children) draw(child, pose, buffer, light, frame, arms, animateRoot, material);
        pose.popPose();
    }

    private float value(Bone bone, float frame, int component, boolean animated) {
        if (!animated) return component >= 6 ? 1 : 0;
        int a = (int)frame, b = Math.min(frames - 1, a + 1);
        // LED visibility switches are stepped, rather than interpolating a flash between states.
        if (bone.name.startsWith("led_") && component >= 6) return bone.animation[a*9+component];
        return Mth.lerp(frame - a, bone.animation[a*9+component], bone.animation[b*9+component]);
    }
}
