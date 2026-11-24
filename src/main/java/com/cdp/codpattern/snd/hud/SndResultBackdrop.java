package com.cdp.codpattern.snd.hud;

import com.cdp.codpattern.snd.SndAddon;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

/** The studio wash and rim use the same textures as CodPattern's settlement screen. */
final class SndResultBackdrop {
    private static final ResourceLocation WASH = ResourceLocation.fromNamespaceAndPath("codpattern", "textures/gui/backpack/studio_wash.png");
    private static final ResourceLocation RIM = ResourceLocation.fromNamespaceAndPath("codpattern", "textures/gui/settlement/rim.png");
    private static final ResourceLocation SCULK = ResourceLocation.fromNamespaceAndPath(SndAddon.MOD_ID, "dynamic/result_sculk");
    private static SculkMask mask;

    private SndResultBackdrop() {}

    static void draw(GuiGraphics gui, int width, int height, float elapsedTicks, boolean won) {
        draw(gui, width, height, elapsedTicks, won, 0, 0, 0, 0);
    }

    static void draw(GuiGraphics gui, int width, int height, float elapsedTicks, boolean won,
                     int titleX, int titleY, int titleWidth, int titleHeight) {
        if (width <= 0 || height <= 0 || elapsedTicks <= 0) return;
        Minecraft mc = Minecraft.getInstance();
        boolean reducedMotion = mc.options.hideLightningFlash().get();
        float intro = Mth.clamp(elapsedTicks / 10F, 0F, 1F);
        float fade = intro * intro * (3 - 2 * intro);

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        try {
            gui.setColor(1, 1, 1, fade);
            gui.blit(WASH, 0, 0, width, height, 0F, 0F, 192, 108, 192, 108);
            tint(gui, won ? 0x3A8CD4 : 0xB8302A, fade);
            gui.blit(RIM, 0, 0, width, height, 0F, 0F, 256, 144, 256, 144);

            int x = Math.round(SculkMask.WIDTH * titleX / (float) width);
            int y = Math.round(SculkMask.HEIGHT * titleY / (float) height);
            int w = Math.round(SculkMask.WIDTH * titleWidth / (float) width);
            int h = Math.round(SculkMask.HEIGHT * titleHeight / (float) height);
            if (mask == null || !mask.matches(x, y, w, h) || mask.texture.getPixels() == null) {
                mask = new SculkMask(x, y, w, h);
            }
            mask.update(reducedMotion ? SculkMask.STEPS : Math.round(intro * SculkMask.STEPS));
            tint(gui, won ? 0x85B1BC : 0xB88D8A, fade);
            gui.blit(SCULK, 0, 0, width, height, 0F, 0F,
                    SculkMask.WIDTH, SculkMask.HEIGHT, SculkMask.WIDTH, SculkMask.HEIGHT);
        } finally {
            gui.setColor(1, 1, 1, 1);
        }

        // A single low-contrast pulse during the last part of the entrance.
        float pulse = Math.max(0, 1 - Math.abs(elapsedTicks - 7.5F) / 2.5F);
        if (!reducedMotion && pulse > 0) {
            int ink = won ? 0xBFE7F5 : 0xF6C5BC;
            gui.fillGradient(0, 0, width, height, Math.round(pulse * pulse * (3 - 2 * pulse) * 17) << 24 | ink, ink);
        }
    }

    private static void tint(GuiGraphics gui, int rgb, float opacity) {
        gui.setColor((rgb >> 16 & 255) / 255F, (rgb >> 8 & 255) / 255F, (rgb & 255) / 255F, opacity);
    }

    /** Bake the branching paths once. Only the first ten ticks need texture updates. */
    private static final class SculkMask {
        private static final int WIDTH = 272, HEIGHT = 154, STEPS = 30;
        private final DynamicTexture texture = new DynamicTexture(WIDTH, HEIGHT, true);
        private final byte[] birth = new byte[WIDTH * HEIGHT];
        private final byte[] opacity = new byte[WIDTH * HEIGHT];
        private final int titleX, titleY, titleW, titleH;
        private int lastStep = -1;

        SculkMask(int x, int y, int w, int h) {
            titleX = x;
            titleY = y;
            titleW = w;
            titleH = h;
            // The small round heading is fixed. Match verdicts grow from the edges of the centered glyph.
            branch(w == 0 ? 119 : x + w * .18, w == 0 ? 28 : y + h * .03, 69, 10, -.14, 2.0, 0, 23, 19, true);
            branch(w == 0 ? 116 : x + w * .03, w == 0 ? 31 : y + h * .36, 18, 64, -.19, 2.4, 0, 26, 37, true);
            branch(w == 0 ? 121 : x + w * .24, w == 0 ? 34 : y + h * .92, 42,134,  .21, 2.2, 2, 24, 73, true);
            branch(w == 0 ? 151 : x + w * .72, w == 0 ? 27 : y + h * .03,211, 16,  .21, 1.9, 0, 24, 97, true);
            branch(w == 0 ? 156 : x + w * .97, w == 0 ? 31 : y + h * .54,249, 45,  .13, 2.3, 0, 26, 53, true);
            branch(w == 0 ? 153 : x + w * .89, w == 0 ? 34 : y + h * .94,225,124, -.24, 2.4, 1, 25, 31, true);
            Minecraft.getInstance().getTextureManager().register(SCULK, texture);
        }

        boolean matches(int x, int y, int w, int h) {
            return x == titleX && y == titleY && w == titleW && h == titleH;
        }

        private void branch(double x, double y, double endX, double endY, double bend, double radius,
                            double start, double duration, int seed, boolean fork) {
            double dx = endX - x, dy = endY - y, length = Math.hypot(dx, dy);
            double nx = -dy / length, ny = dx / length;
            int samples = (int) Math.ceil(length);
            int forkAt = samples / 5;
            int side = (seed & 2) == 0 ? 1 : -1;
            for (int i = 0; i <= samples; i++) {
                double t = (double) i / samples;
                double offset = Math.sin(Math.PI * t) * (bend * length + 2.2 * Math.sin(15 * t + seed));
                double cx = x + dx * t + nx * offset, cy = y + dy * t + ny * offset;
                double time = start + duration * t;
                double size = radius * (1 - .63 * t) * (1 + .21 * Math.sin(23 * t + seed));
                stamp(cx, cy, size, time, seed);
                if (fork && i == forkAt && t < .85) {
                    double reach = (.11 + .04 * noise(i, seed)) * (1 - .45 * t);
                    double spread = side * length * (.12 + .08 * noise(seed, i)) * (1 - .4 * t);
                    branch(cx, cy, cx + dx * reach + nx * spread, cy + dy * reach + ny * spread,
                            -.13 * side, size * .68, time, .21 * duration, seed + i, false);
                    side = -side;
                    forkAt += Math.max(1, (int) (samples * (.15 + .06 * noise(i, seed))));
                }
            }
        }

        private void stamp(double cx, double cy, double radius, double time, int seed) {
            double tip = Mth.clamp((time - 15) / 11, 0, 1);
            int reach = (int) Math.ceil(radius * 1.5);
            int firstX = Math.max(0, (int) cx - reach), lastX = Math.min(WIDTH - 1, (int) cx + reach);
            int firstY = Math.max(0, (int) cy - reach), lastY = Math.min(HEIGHT - 1, (int) cy + reach);
            for (int y = firstY; y <= lastY; y++) {
                for (int x = firstX; x <= lastX; x++) {
                    double grain = noise(x + seed, y), cluster = noise((x >> 1) + seed, y >> 1);
                    double distance = Math.hypot(x - cx, y - cy) / radius;
                    double edge = Mth.clamp(1 - distance / (.85 + .60 * cluster + .12 * grain), 0, 1);
                    if (edge <= 0 || grain + .4 * cluster < .10 + .32 * tip) continue;
                    int index = y * WIDTH + x;
                    int arrival = (int) Math.round(time + distance + grain);
                    if (opacity[index] == 0 || arrival < birth[index]) birth[index] = (byte) arrival;
                    int ink = (int) Math.round((29 + 27 * cluster + 4 * grain)
                            * edge * (2 - edge) * (1 - .78 * tip));
                    opacity[index] = (byte) Math.max(opacity[index], ink);
                }
            }
        }

        private static double noise(int x, int y) {
            int n = x * 0x1f123bb5 ^ y * 0x05491333;
            n = (n ^ (n >>> 15)) * 0x2c1b3c6d;
            return Integer.toUnsignedLong(n ^ (n >>> 12)) / 4294967296.0;
        }

        void update(int step) {
            if (step == lastStep) return;
            NativeImage image = texture.getPixels();
            for (int i = 0; i < opacity.length; i++) {
                if (opacity[i] == 0) continue;
                int alpha = opacity[i] * Mth.clamp(step - birth[i], 0, 3) / 3;
                image.setPixelRGBA(i % WIDTH, i / WIDTH, alpha << 24 | 0xFFFFFF);
            }
            texture.upload();
            // Soften the mask's low-resolution texels without filtering the HUD text.
            texture.setFilter(true, false);
            lastStep = step;
        }
    }
}
