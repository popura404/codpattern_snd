package com.cdp.codpattern.snd.hud;

import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.client.gui.GuiTextHelper;
import com.cdp.codpattern.compat.tacz.TaczGatewayProvider;
import com.cdp.codpattern.compat.tacz.client.TaczClientApi;
import com.cdp.codpattern.config.weaponfilter.WeaponFilterClientCache;
import com.cdp.codpattern.core.throwable.ThrowableInventoryService;
import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.client.SndBombClientInput;
import com.cdp.codpattern.snd.client.SndSpectatorClient;
import com.cdp.codpattern.snd.room.SndObservedEquipment;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.gun.FireMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.opengl.GL11;

import java.util.Arrays;
import java.util.UUID;

/** The zombie HUD's gun-card layout, with a neutral finish and the two S&D throwable slots. */
@Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class SndEquipmentHud {
    private static final ResourceLocation TACZ_HUD = ResourceLocation.fromNamespaceAndPath("tacz", "tac_gun_hud_overlay");
    private static final ResourceLocation SEMI = modeTexture("semi"), AUTO = modeTexture("auto"), BURST = modeTexture("burst");
    // Same reference canvas and anchors as the CDPZ weapon panel.
    private static final float UNIT = 240f / 586f, WIDTH = 246, HEIGHT = 156 * UNIT, MARGIN = 12;
    private static final float IMAGE_RIGHT = 384 * UNIT, IMAGE_WIDTH = IMAGE_RIGHT * .94f, IMAGE_HEIGHT = 128 * UNIT * .94f;
    private static final float IMAGE_Y = 77 * UNIT - IMAGE_HEIGHT / 2;
    private static final float AMMO_LEFT = 386.88f * UNIT, AMMO_RIGHT = 546.003f * UNIT + 6;
    private static final float ICON_SIZE = 43 * UNIT, DIGIT_GAP = 6 * 25.2f * UNIT / 7;
    private static final float RESERVE_LEFT = AMMO_RIGHT - 4 * DIGIT_GAP;
    private static final float ICON_X = RESERVE_LEFT - DIGIT_GAP - ICON_SIZE;
    private static final float THROW_ICON = 20, COUNT_SCALE = .9f;
    // The top of the stock TaCZ panel, in GUI units from the bottom.
    private static final int STOCK_GUN_TOP = 44;
    private static final int TEXT = 0xF2FFFFFF, LOW_AMMO = 0xF2FF7373;
    private static UUID iconOwner;
    private static String iconGeneration = "";
    private static int iconRound;
    private static final ItemStack[] lastIcons = new ItemStack[ThrowableInventoryService.SLOT_COUNT];
    private static final ItemStack[] observedSlots = new ItemStack[ThrowableInventoryService.SLOT_COUNT];
    private static ModeRuntimeStateSnapshot decodedSnapshot;

    private SndEquipmentHud() { }

    public static void render(GuiGraphics gui, Minecraft mc, int width, int height, ModeRuntimeStateSnapshot snapshot) {
        Player subject = subject(mc, snapshot);
        if (subject == null) return;
        ItemStack hand = subject.getMainHandItem();
        IGun gun = IGun.getIGunOrNull(hand);
        int current = gun == null ? 0 : Math.max(0, gun.getCurrentAmmoCount(hand));
        int reserve = gun == null ? 0 : Math.max(0, TaczClientApi.resolveReserveAmmo(hand));
        String magazineText = ammoText(current, 3), reserveText = ammoText(reserve, 4);
        Card card = layout(mc.font, width, height, magazineText.length(), reserveText.length());
        if (card == null) return;

        float[] color = RenderSystem.getShaderColor().clone();
        boolean blended = GL11.glIsEnabled(GL11.GL_BLEND);
        gui.flush();
        gui.pose().pushPose();
        try {
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShaderColor(1, 1, 1, 1);
            float throwableBottom = height - MARGIN;
            if (gun != null && card.readable()) {
                gui.pose().pushPose();
                try {
                    gui.pose().translate(card.left(), card.top(), 0);
                    gui.pose().scale(card.scale(), card.scale(), 1);
                    renderGun(gui, mc.font, card, hand, gun, current, magazineText, reserveText);
                } finally {
                    gui.pose().popPose();
                }
                throwableBottom = card.top();
            } else if (gun != null) {
                // TaCZ draws the local fallback. FOLLOW needs the observed player's gun and ammo.
                throwableBottom = height - STOCK_GUN_TOP;
                if (subject != mc.player) renderObservedFallback(gui, mc.font, hand, current, reserve, width, height);
            }
            gui.pose().translate(width - MARGIN, throwableBottom, 0);
            float slotScale = card.readable() ? card.scale() : GuiTextHelper.referenceScale() * .6f;
            gui.pose().scale(slotScale, slotScale, 1);
            renderThrowables(gui, mc, snapshot, subject);
        } finally {
            gui.flush();
            gui.pose().popPose();
            RenderSystem.setShaderColor(color[0], color[1], color[2], color[3]);
            if (blended) RenderSystem.enableBlend(); else RenderSystem.disableBlend();
        }
    }

    private static Player subject(Minecraft mc, ModeRuntimeStateSnapshot snapshot) {
        if (mc.player == null || mc.level == null || mc.options.hideGui || mc.screen != null
                || !matchPhase(snapshot.phaseKey()) || SndSpectatorClient.hidesHud()) return null;
        if (SndSpectatorClient.controlled())
            return mc.getCameraEntity() instanceof Player p && p != mc.player && p.isAlive() && !p.isSpectator() ? p : null;
        boolean eligible = !"PLAYING".equals(snapshot.phaseKey()) || "true".equals(SndBombClientInput.value(snapshot, "alive", "false"));
        return mc.getCameraEntity() == mc.player && !mc.player.isSpectator() && eligible ? mc.player : null;
    }

    private static boolean matchPhase(String phase) {
        return switch (phase) {
            case "WARMUP", "PLAYING", "ROUND_RESOLVED", "ROUND_END", "ENDED" -> true;
            default -> false;
        };
    }

    @SubscribeEvent
    public static void replaceTaCZ(RenderGuiOverlayEvent.Pre event) {
        if (!TACZ_HUD.equals(event.getOverlay().id())) return;
        Minecraft mc = Minecraft.getInstance();
        var snapshot = SndBombClientInput.snapshot().orElse(null);
        if (snapshot == null || !matchPhase(snapshot.phaseKey())) return;
        // TaCZ's original panel reads the local player, even when a teammate owns the camera.
        if (SndSpectatorClient.controlled()) { event.setCanceled(true); return; }
        Player subject = subject(mc, snapshot);
        if (subject == null) return;
        ItemStack hand = subject.getMainHandItem();
        IGun gun = IGun.getIGunOrNull(hand);
        if (gun == null) return;
        Card card = layout(mc.font, mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight(),
                ammoText(gun.getCurrentAmmoCount(hand), 3).length(), ammoText(TaczClientApi.resolveReserveAmmo(hand), 4).length());
        if (card != null && card.readable()) event.setCanceled(true);
    }

    private record Card(float left, float top, float scale, float magazineScale, float reserveScale, float reserveY,
                        boolean readable) { }

    private static Card layout(Font font, int screenWidth, int screenHeight, int currentDigits, int reserveDigits) {
        float reference = GuiTextHelper.referenceScale();
        // Match ZombiesWeaponPanelLayout, including its fallback when the reserve digits cannot be read.
        float availableWidth = Math.min(screenWidth - 2 * MARGIN, screenWidth * .30f);
        float availableHeight = Math.min(screenHeight - 2 * MARGIN, screenHeight * .20f);
        float scale = Math.min(reference, Math.min(availableWidth / WIDTH, availableHeight / HEIGHT));
        float glyphHeight = font.lineHeight - 2f;
        if (!Float.isFinite(scale) || scale <= 0 || glyphHeight <= 0) return null;
        int advance = 1;
        for (char digit = '0'; digit <= '9'; digit++) advance = Math.max(advance, font.width(String.valueOf(digit)));
        float small = 25.2f * UNIT / glyphHeight;
        float large = small * (8f / 3f);
        float fit = Math.min(1, Math.min((AMMO_RIGHT - AMMO_LEFT) / (Math.max(3, currentDigits) * advance * large),
                (AMMO_RIGHT - RESERVE_LEFT) / (Math.max(4, reserveDigits) * advance * small)));
        large *= fit;
        small *= fit;
        boolean readable = scale >= reference * .45f && glyphHeight * small * scale * 2f / reference >= 6f;
        return new Card(screenWidth - MARGIN - WIDTH * scale, screenHeight - MARGIN - HEIGHT * scale, scale,
                large, small, 117.4f * UNIT - glyphHeight * small / 2, readable);
    }

    private static void renderGun(GuiGraphics gui, Font font, Card card, ItemStack stack, IGun gun,
                                  int current, String magazine, String reserve) {
        VertexConsumer vertices = gui.bufferSource().getBuffer(RenderType.gui());
        var pose = gui.pose().last().pose();
        vertices.vertex(pose, 0, 0, 0).color(21, 24, 28, 128).endVertex();
        vertices.vertex(pose, 0, HEIGHT, 0).color(21, 24, 28, 128).endVertex();
        vertices.vertex(pose, WIDTH, HEIGHT, 0).color(21, 24, 28, 0).endVertex();
        vertices.vertex(pose, WIDTH, 0, 0).color(21, 24, 28, 0).endVertex();
        gui.flush();
        ResourceLocation image = TaczClientApi.getGunHudTexture(stack);
        if (image == null) item(gui, stack, IMAGE_RIGHT - IMAGE_HEIGHT, IMAGE_Y, IMAGE_HEIGHT);
        else texture(gui, image, IMAGE_RIGHT - IMAGE_WIDTH, IMAGE_Y, IMAGE_WIDTH, IMAGE_HEIGHT);
        int capacity = TaczGatewayProvider.gateway().resolveMagazineAmmo(stack);
        int color = capacity > 0 && current <= Math.max(1, Math.round(capacity * .25f)) ? LOW_AMMO : TEXT;
        ammoNumber(gui, font, magazine, AMMO_RIGHT - (font.width(magazine) - 1) * card.magazineScale(),
                29.8f * UNIT, card.magazineScale(), color);
        ammoNumber(gui, font, reserve, AMMO_RIGHT - (font.width(reserve) - 1) * card.reserveScale(),
                card.reserveY(), card.reserveScale(), TEXT);
        gui.flush();
        FireMode mode = gun.getFireMode(stack);
        texture(gui, mode == FireMode.AUTO ? AUTO : mode == FireMode.BURST ? BURST : SEMI,
                ICON_X, 95.9f * UNIT, ICON_SIZE, ICON_SIZE);
        gui.fill(0, 0, Math.round(5 * UNIT), Math.round(HEIGHT), 0xCCD9D9D9);
        gui.flush();
    }

    private static void renderObservedFallback(GuiGraphics gui, Font font, ItemStack hand, int current, int reserve,
                                               int width, int height) {
        int y = height - STOCK_GUN_TOP;
        ResourceLocation image = TaczClientApi.getGunHudTexture(hand);
        if (image != null) texture(gui, image, width - 117, y, 39, 13);
        else item(gui, hand, width - 91, y, 13);
        String ammo = current + " / " + reserve;
        gui.drawString(font, ammo, width - (int)MARGIN - font.width(ammo), y + 3, TEXT, true);
    }

    private static void renderThrowables(GuiGraphics gui, Minecraft mc, ModeRuntimeStateSnapshot snapshot, Player subject) {
        var filter = WeaponFilterClientCache.get();
        if (filter != null && !filter.isThrowablesEnabled()) return;
        boolean observed = subject != mc.player;
        if (observed && !SndObservedEquipment.matches(snapshot, subject.getUUID())) return;
        String generation = SndBombClientInput.value(snapshot, "generation", "");
        int round = SndBombClientInput.number(snapshot, "round", 0);
        if (!subject.getUUID().equals(iconOwner) || !generation.equals(iconGeneration) || round != iconRound) {
            iconOwner = subject.getUUID(); iconGeneration = generation; iconRound = round;
            Arrays.fill(lastIcons, ItemStack.EMPTY);
            decodedSnapshot = null;
        }
        if (observed && decodedSnapshot != snapshot) {
            for (int slot = 0; slot < observedSlots.length; slot++) observedSlots[slot] = SndObservedEquipment.throwable(snapshot, slot);
            decodedSnapshot = snapshot;
        }
        float right = 0, y = -THROW_ICON - 3;
        for (int slot = lastIcons.length - 1; slot >= 0; slot--) {
            ItemStack stack = observed ? observedSlots[slot] : ThrowableInventoryService.getDisplayStack(subject, slot);
            if (!stack.isEmpty() && !ItemStack.isSameItemSameTags(lastIcons[slot], stack))
                lastIcons[slot] = stack.copyWithCount(1);
            // Keep a previously equipped icon with a zero after its last throwable was used.
            if (lastIcons[slot].isEmpty()) continue;
            int count = stack.getCount();
            String remaining = Integer.toString(count);
            float countWidth = mc.font.width(remaining) * COUNT_SCALE;
            float x = right - countWidth - 2 - THROW_ICON;
            item(gui, lastIcons[slot], x, y, THROW_ICON);
            text(gui, mc.font, remaining, right - countWidth, y + (THROW_ICON - (mc.font.lineHeight - 2) * COUNT_SCALE) / 2,
                    COUNT_SCALE, count == 0 ? 0xFFC1C3C6 : TEXT, true);
            right = x - 6;
        }
    }

    private static String ammoText(int count, int digits) {
        String number = Integer.toString(Math.max(0, count));
        return "0".repeat(Math.max(0, digits - number.length())) + number;
    }

    private static void item(GuiGraphics gui, ItemStack stack, float x, float y, float size) {
        gui.pose().pushPose();
        try {
            gui.pose().translate(x, y, 0);
            gui.pose().scale(size / 16, size / 16, 1);
            gui.renderItem(stack, 0, 0);
        } finally { gui.pose().popPose(); }
    }

    private static void texture(GuiGraphics gui, ResourceLocation texture, float x, float y, float width, float height) {
        gui.pose().pushPose();
        try {
            gui.pose().translate(x, y, 0);
            gui.pose().scale(width, height, 1);
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShaderColor(1, 1, 1, 1);
            gui.blit(texture, 0, 0, 0, 0, 1, 1, 1, 1);
        } finally { gui.pose().popPose(); }
    }

    private static void text(GuiGraphics gui, Font font, String text, float x, float y, float scale, int color,
                             boolean shadow) {
        gui.pose().pushPose();
        try {
            gui.pose().translate(x, y, 0);
            gui.pose().scale(scale, scale, 1);
            gui.drawString(font, text, 0, 0, color, shadow);
        } finally { gui.pose().popPose(); }
    }

    private static void ammoNumber(GuiGraphics gui, Font font, String number, float x, float y, float scale, int color) {
        // Offset in card space, before applying the font scale, for the same thin shadow on both numbers.
        text(gui, font, number, x + .5f, y + .5f, scale, 0x60000000, false);
        text(gui, font, number, x, y, scale, color, false);
    }

    private static ResourceLocation modeTexture(String mode) {
        return ResourceLocation.fromNamespaceAndPath("tacz", "textures/hud/fire_mode_" + mode + ".png");
    }
}
