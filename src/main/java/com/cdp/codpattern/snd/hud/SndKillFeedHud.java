package com.cdp.codpattern.snd.hud;

import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.client.ClientMatchState;
import com.cdp.codpattern.client.gui.GuiTextHelper;
import com.cdp.codpattern.client.state.ClientMatchStateStore;
import com.cdp.codpattern.client.state.KillFeedEntry;
import com.cdp.codpattern.compat.tacz.client.TaczClientApi;
import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.SndTheme;
import com.cdp.codpattern.snd.client.SndBombClientInput;
import com.cdp.codpattern.snd.client.SndSpectatorClient;
import com.cdp.codpattern.snd.network.SndKillFeedNetwork;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import org.lwjgl.opengl.GL11;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, value = Dist.CLIENT)
public final class SndKillFeedHud {
    // A separate instance reuses the built-in six-row queue, expiry and fade without changing TDM state.
    private static final ClientMatchStateStore FEED = new ClientMatchStateStore();
    private static final Set<UUID> VICTIMS = new HashSet<>();
    private static final Map<String, String> TEAMS = new HashMap<>();
    private static ClientPacketListener connection;
    private static Round current;

    private SndKillFeedHud() { }

    @Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
            SndKillFeedNetwork.installClient(SndKillFeedHud::receive, SndKillFeedHud::clearRoom);
        }
    }

    private record Round(String room, String match, int number) {
        private boolean matches(ModeRuntimeStateSnapshot snapshot) {
            return snapshot != null && room.equals(snapshot.roomKey())
                    && match.equals(SndBombClientInput.value(snapshot, "generation", ""))
                    && number == SndBombClientInput.number(snapshot, "round", 0);
        }
    }

    private static void receive(SndKillFeedNetwork.Header header, SndKillFeedNetwork.Row row) {
        updateConnection();
        if (connection == null || !header.room().equals(ClientMatchState.roomContextName())) return;
        var round = new Round(header.room(), header.match().toString(), header.round());
        // Runtime updates are periodic. A new-round kill can precede its PLAYING snapshot.
        var snapshot = SndBombClientInput.snapshot().orElse(null);
        if (snapshot != null && superseded(round, snapshot)) return;
        if (!round.equals(current)) {
            clear();
            current = round;
        }
        if (!VICTIMS.add(header.victimId())) return;
        TEAMS.put(row.killer(), header.killerTeam());
        TEAMS.put(row.victim(), header.victimTeam());
        FEED.pushKillFeed(row.killer(), row.victim(), row.weapon(), row.blunder());
        playDeathCue(header);
    }

    private static void playDeathCue(SndKillFeedNetwork.Header header) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.player.getUUID().equals(header.victimId()) || header.viewerTeam().isEmpty()) return;
        float pitch = header.viewerTeam().equals(header.victimTeam()) ? 0.75F : 1.5F;
        // Keep match notifications at the listener, including when their spectator camera moves.
        mc.getSoundManager().play(new SimpleSoundInstance(SoundEvents.NOTE_BLOCK_PLING.get().getLocation(),
                SoundSource.PLAYERS, 1F, pitch, SoundInstance.createUnseededRandom(), false, 0,
                SoundInstance.Attenuation.NONE, 0, 0, 0, true));
    }

    private static void clearRoom(String room) {
        if (current != null && current.room.equals(room)) clear();
    }

    private static void clear() {
        current = null;
        VICTIMS.clear();
        TEAMS.clear();
        FEED.clearKillFeed();
    }

    private static void updateConnection() {
        var next = Minecraft.getInstance().getConnection();
        if (connection != next) {
            clear();
            connection = next;
        }
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        updateConnection();
        if (current == null) return;
        if (!current.room.equals(ClientMatchState.roomContextName())) {
            clear();
            return;
        }
        var snapshot = SndBombClientInput.snapshot().orElse(null);
        if (snapshot != null && ("WAITING".equals(snapshot.phaseKey()) || superseded(current, snapshot))) {
            clear();
            return;
        }
        FEED.clientTick();
    }

    private static boolean superseded(Round round, ModeRuntimeStateSnapshot snapshot) {
        String match = SndBombClientInput.value(snapshot, "generation", "");
        if (match.isEmpty()) return false;
        return !round.match.equals(match) || round.number < SndBombClientInput.number(snapshot, "round", 0);
    }

    public static List<KillFeedEntry> entries(ModeRuntimeStateSnapshot snapshot) {
        if (current == null || !current.matches(snapshot) || !current.room.equals(ClientMatchState.roomContextName())
                || connection != Minecraft.getInstance().getConnection()) return List.of();
        return switch (snapshot.phaseKey()) {
            case "PLAYING", "ROUND_RESOLVED", "ROUND_END", "ENDED" -> FEED.killFeedSnapshot();
            default -> List.of();
        };
    }

    /** x/y are the first row's top-left anchor, bottom is an exclusive layout bound in GUI units. */
    public static void render(GuiGraphics gui, ModeRuntimeStateSnapshot snapshot, int x, int y, int maxWidth, int bottom) {
        if (SndSpectatorClient.hidesHud()) return;
        List<KillFeedEntry> entries = entries(snapshot);
        if (entries.isEmpty()) return;
        float scale = GuiTextHelper.referenceScale();
        int width = (int) Math.floor(maxWidth / scale);
        int height = (int) Math.floor((bottom - y) / scale);
        if (width < 40 || height < 16) return;
        var font = Minecraft.getInstance().font;
        String viewerTeam = SndBombClientInput.value(snapshot, "team", "");
        gui.pose().pushPose();
        try {
            gui.pose().translate(x, y, 0);
            gui.pose().scale(scale, scale, 1);
            int rowHeight = Math.max(14, font.lineHeight) + 2;
            int top = 0;
            for (KillFeedEntry entry : entries) {
                if (top + rowHeight > height) break;
                drawRow(gui, font, entry, viewerTeam, top, width, rowHeight);
                top += rowHeight + 1;
            }
        } finally {
            gui.pose().popPose();
        }
    }

    private static void drawRow(GuiGraphics gui, Font font, KillFeedEntry entry, String viewerTeam, int top, int width, int height) {
        int alpha = Math.round(entry.alpha() * 255);
        ResourceLocation gunTexture = entry.weaponStack().isEmpty() ? null : TaczClientApi.getGunHudTexture(entry.weaponStack());
        String fallback = Component.translatable("hud.codpattern.tdm.kill_feed.fallback").getString();
        String right = entry.blunder() ? Component.translatable("hud.codpattern.tdm.kill_feed.blunder").getString() : entry.victimName();
        int iconWidth = entry.blunder() ? 0 : gunTexture != null ? 28
                : entry.weaponStack().isEmpty() ? Math.max(22, font.width(fallback) + 6) : 14;
        int pad = 4;
        int gap = 5;
        int budget = Math.max(0, width - pad * 2 - iconWidth - gap * (entry.blunder() ? 1 : 2));
        int leftLimit = Math.min(font.width(entry.killerName()), budget - Math.min(font.width(right), budget / 2));
        String left = GuiTextHelper.ellipsize(font, entry.killerName(), leftLimit);
        right = GuiTextHelper.ellipsize(font, right, budget - font.width(left));
        int iconX = pad + font.width(left) + gap;
        int rightX = iconX + (entry.blunder() ? 0 : iconWidth + gap);
        int end = Math.min(width, rightX + font.width(right) + pad);
        for (int i = 0; i < 18; i++) {
            int opacity = Math.round((alpha * .5f) * (1 - i / 17f));
            gui.fill(end * i / 18, top, end * (i + 1) / 18, top + height, (opacity << 24) | 0x0E131A);
        }
        int textY = top + (height - font.lineHeight) / 2;
        int killerColor = SndTheme.teamColor(TEAMS.get(entry.killerName()), viewerTeam);
        int victimColor = entry.blunder() ? 0xE39D63 : SndTheme.teamColor(TEAMS.get(entry.victimName()), viewerTeam);
        gui.drawString(font, left, pad, textY, tint(killerColor, alpha), true);
        gui.drawString(font, right, rightX, textY, tint(victimColor, alpha), true);
        if (!entry.blunder()) drawWeapon(gui, font, entry, gunTexture, fallback, iconX, top, iconWidth, height, alpha);
    }

    private static void drawWeapon(GuiGraphics gui, Font font, KillFeedEntry entry, ResourceLocation texture,
                                   String fallback, int x, int top, int width, int height, int alpha) {
        if (texture != null) {
            boolean blended = GL11.glIsEnabled(GL11.GL_BLEND);
            float[] color = RenderSystem.getShaderColor().clone();
            RenderSystem.enableBlend();
            RenderSystem.setShaderColor(1, 1, 1, entry.alpha());
            try {
                gui.blit(texture, x, top + (height - 8) / 2, 0, 0, 28, 8, 28, 8);
            } finally {
                RenderSystem.setShaderColor(color[0], color[1], color[2], color[3]);
                if (!blended) RenderSystem.disableBlend();
            }
        } else if (!entry.weaponStack().isEmpty()) {
            gui.pose().pushPose();
            gui.pose().translate(x, top + (height - 14) / 2f, 0);
            gui.pose().scale(14f / 16, 14f / 16, 1);
            gui.renderItem(entry.weaponStack(), 0, 0);
            gui.pose().popPose();
        } else {
            int y = top + (height - 9) / 2;
            gui.fill(x, y, x + width, y + 9, tint(0x6A3F38, alpha / 2));
            gui.drawString(font, fallback, x + (width - font.width(fallback)) / 2, y, tint(0xF6EDE6, alpha), false);
        }
    }

    private static int tint(int rgb, int alpha) { return rgb & 0xFFFFFF | (alpha << 24); }
}
