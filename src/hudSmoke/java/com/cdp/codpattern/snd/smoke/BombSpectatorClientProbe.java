package com.cdp.codpattern.snd.smoke;

import com.cdp.codpattern.app.match.service.ModeRoomInteractionService;
import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.client.SndBombClientInput;
import com.cdp.codpattern.snd.client.SndSpectatorClient;
import com.cdp.codpattern.snd.network.SndSpectatorNetwork.Stage;
import com.cdp.codpattern.snd.network.SndSpectatorNetwork.State;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.List;
import java.util.Map;

/** Real planted-objective render and spectator transitions, viewed by the eliminated attacker. */
@Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, value = Dist.CLIENT)
public final class BombSpectatorClientProbe {
    private enum Step { START, PLANTING, FOLLOW, BOMB, FUSE, RESET, UNPLANTED, EXIT }
    private static Step step = Step.START;
    private static int[] beforeDevice;
    private static int devicePixels;
    private static int bombFrames;
    private static boolean cleanWarmup;

    private BombSpectatorClientProbe() {}

    static boolean tick(Minecraft mc, List<ServerPlayer> peers, Map<String, Object> evidence) {
        var state = SndBombClientInput.snapshot().orElse(null);
        if (state == null) return false;
        String bomb = SndBombClientInput.value(state, "bombState", "");
        switch (step) {
            case START -> {
                if (!state.phaseKey().equals("PLAYING")) return false;
                require(SndBombClientInput.value(state, "role", "").equals("attack"), "Use a red viewer in this fixture");
                SndHudProbe.server(mc, () -> {
                    var local = mc.getSingleplayerServer().getPlayerList().getPlayer(mc.player.getUUID());
                    SndHudProbe.move(local, 6.5, 6.5, -30);
                    SndHudProbe.move(peers.get(1), 8.5, 6.5, 25);
                    SndHudProbe.move(peers.get(2), 6.5, 10.5, -120);
                    SndHudProbe.beginPlant(peers.get(0));
                });
                step = Step.PLANTING;
            }
            case PLANTING -> {
                if (!bomb.equals("PLANTED")) return false;
                SndHudProbe.server(mc, () -> SndHudProbe.eliminate(
                        mc.getSingleplayerServer().getPlayerList().getPlayer(mc.player.getUUID()), peers.get(1)));
                step = Step.FOLLOW;
            }
            case FOLLOW -> {
                if (SndSpectatorClient.hidesHud() || mc.getCameraEntity() == null
                        || mc.getCameraEntity().getId() != peers.get(0).getId()) return false;
                evidence.put("livingTeammateFollowedAfterPlant", true);
                SndHudProbe.server(mc, () -> SndHudProbe.eliminate(peers.get(0), peers.get(1)));
                step = Step.BOMB;
            }
            case FUSE -> {
                if (!state.phaseKey().equals("ROUND_END") || SndSpectatorClient.watchingBomb()) return false;
                require(SndBombClientInput.value(state, "roundReason", "").equals("exploded"), "Expected the fuse to expire");
                evidence.put("resolved", "exploded");
                step = Step.RESET;
            }
            case RESET -> {
                if (state.phaseKey().equals("WARMUP") && SndBombClientInput.number(state, "round", 0) == 2
                        && !SndSpectatorClient.controlled() && mc.getCameraEntity() == mc.player) cleanWarmup = true;
                if (!state.phaseKey().equals("PLAYING")) return false;
                require(cleanWarmup && bomb.equals("GROUND") && !SndSpectatorClient.controlled(),
                        "Second round did not restore the player and reset the objective");
                evidence.put("secondRoundReleasedCamera", true);
                SndHudProbe.server(mc, () -> {
                    // Leave just the attackers in the room. Its normal solo action clock keeps running after both die.
                    require(ModeRoomInteractionService.leaveRoom(peers.get(1)).success()
                            && ModeRoomInteractionService.leaveRoom(peers.get(2)).success(), "Defender leave failed");
                    SndHudProbe.eliminate(mc.getSingleplayerServer().getPlayerList().getPlayer(mc.player.getUUID()), null);
                    SndHudProbe.eliminate(peers.get(0), null);
                });
                step = Step.UNPLANTED;
            }
            case EXIT -> { return true; }
            default -> { }
        }
        return false;
    }

    static void frame(Minecraft mc, Map<String, Object> evidence) throws Exception {
        var state = SndBombClientInput.snapshot().orElse(null);
        if (state == null || mc.screen != null || mc.getOverlay() != null || !state.phaseKey().equals("PLAYING")) return;
        if (step == Step.UNPLANTED) {
            var field = SndSpectatorClient.class.getDeclaredField("state");
            field.setAccessible(true);
            var spectator = (State) field.get(null);
            if (spectator == null || spectator.stage() != Stage.WAITING) return;
            require(SndBombClientInput.value(state, "bombState", "").equals("GROUND") && SndSpectatorClient.hidesHud()
                            && !SndSpectatorClient.watchingBomb(), "No planted objective must leave this spectator behind black");
            SndHudProbe.recordSummaryScene(mc, "spectator-no-bomb-black", false);
            step = Step.EXIT;
        } else if (step == Step.BOMB && devicePixels > 0 && SndSpectatorClient.watchingBomb()) {
            var camera = mc.gameRenderer.getMainCamera();
            Vec3 target = new Vec3(Double.parseDouble(SndBombClientInput.value(state, "bombX", "")),
                    Double.parseDouble(SndBombClientInput.value(state, "bombY", "")) + .35,
                    Double.parseDouble(SndBombClientInput.value(state, "bombZ", "")));
            Vec3 toDevice = target.subtract(camera.getPosition());
            var look = camera.getLookVector();
            double alignment = toDevice.normalize().dot(new Vec3(look.x(), look.y(), look.z()));
            if (alignment < .96 || camera.getEntity() != mc.player || SndSpectatorClient.hidesHud() || ++bombFrames < 3) return;
            require(mc.level.clip(new ClipContext(camera.getPosition(), target, ClipContext.Block.COLLIDER,
                            ClipContext.Fluid.NONE, mc.player)).getType() == HitResult.Type.MISS, "C4 is behind a wall");
            int fuse = SndBombClientInput.number(state, "fuseRemaining", 0);
            require(fuse > 0 && mc.player.isSpectator() && !SndSpectatorClient.hidesHud()
                            && SndBombClientInput.number(state, "redAlive", -1) == 0, "Expected active objective view");
            int armedHudPixels = armedHudPixels(mc);
            require(armedHudPixels >= 16, "Missing orange planted C4 in the center of the survivor HUD");
            evidence.put("visibleC4", Map.of("viewAlignment", alignment, "distance", toDevice.length(),
                    "devicePixels", devicePixels, "armedHudPixels", armedHudPixels, "fuseTicks", fuse));
            SndHudProbe.recordSummaryScene(mc, "spectator-planted-device", true);
            step = Step.FUSE;
        }
    }

    private static int armedHudPixels(Minecraft mc) {
        try (var frame = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            int cx = frame.getWidth() / 2, cy = Math.round(frame.getHeight() * .22F), count = 0;
            for (int y = cy - 16; y <= cy + 16; y++) for (int x = cx - 21; x <= cx + 21; x++) {
                int rgb = frame.getPixelRGBA(x, y);
                int red = rgb & 255, green = rgb >> 8 & 255, blue = rgb >> 16 & 255;
                if (red >= 187 && red <= 244 && Math.abs(green - red * 173F / 243F) < 2
                        && Math.abs(blue - red * 93F / 243F) < 2) count++;
            }
            return count;
        }
    }

    // The planted model is drawn at AFTER_ENTITIES. Compare the center patch of the *same* live frame
    // immediately before and after that stage so a bright sky or the HUD alone cannot satisfy the test.
    private static boolean sample(RenderLevelStageEvent event) {
        return step == Step.BOMB && SndSpectatorClient.watchingBomb() && devicePixels == 0
                && event.getStage() == RenderLevelStageEvent.Stage.AFTER_ENTITIES;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void beforeDevice(RenderLevelStageEvent event) {
        if (sample(event)) beforeDevice = centerPatch();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void afterDevice(RenderLevelStageEvent event) {
        if (!sample(event) || beforeDevice == null) return;
        int[] rendered = centerPatch();
        int changed = 0;
        for (int i = 0; i < rendered.length; i++) if (rendered[i] != beforeDevice[i]) changed++;
        if (changed >= 25) devicePixels = changed;
        beforeDevice = null;
    }

    private static int[] centerPatch() {
        try (var frame = Screenshot.takeScreenshot(Minecraft.getInstance().getMainRenderTarget())) {
            int[] rgb = new int[128 * 128];
            for (int y = 0; y < 128; y++) for (int x = 0; x < 128; x++) {
                rgb[y * 128 + x] = frame.getPixelRGBA(frame.getWidth() / 2 - 64 + x, frame.getHeight() / 2 - 64 + y) & 0xFFFFFF;
            }
            return rgb;
        }
    }

    private static void require(boolean ok, String message) { if (!ok) throw new IllegalStateException(message); }
}
