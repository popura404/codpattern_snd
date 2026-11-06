package com.cdp.codpattern.snd.smoke;

import com.cdp.codpattern.app.match.model.ModePlayerValue;
import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.client.ClientMatchState;
import com.cdp.codpattern.client.ClientModeRuntimeState;
import com.cdp.codpattern.snd.SndAddon;
import com.mojang.authlib.GameProfile;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.*;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Fixture snapshots isolate the renderer; the server-side disclosure rules are checked by GameTests. */
@Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, value = Dist.CLIENT)
public final class MarkerRenderProbe {
    private static final String ROOM = SndAddon.GAME_TYPE + "|marker-render";
    private static final String[] SCENES = {"empty", "attack-sites", "defend-sites", "attack-ground",
            "defend-unplanted", "defend-ground-injected", "defend-carried-injected", "attack-far-carrier",
            "attack-tracked-carrier", "own-empty", "own-carrier", "follow-empty", "follow-carrier",
            "attack-sites-swapped", "defend-sites-swapped", "attack-planted-A", "attack-planted-B",
            "defend-planted-A", "defend-planted-B"};
    private static boolean loading, done;
    private static int scene = -1, frames, ticks;
    private static CompletableFuture<Void> prepare;
    private static RemotePlayer carrier;

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (System.getProperty("snd.marker.dir") == null || done || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        try {
            if (++ticks > 3600) throw new IllegalStateException("Marker probe timed out at scene " + scene);
            if (mc.getOverlay() != null) return;
            mc.options.pauseOnLostFocus = false;
            if (mc.screen instanceof AccessibilityOnboardingScreen menu) menu.onClose();
            else if (mc.screen instanceof TitleScreen && !loading) {
                loading = true;
                mc.createWorldOpenFlows().loadLevel(mc.screen, "snd-smoke");
            } else if (mc.screen instanceof BackupConfirmScreen) click(mc, "selectWorld.backupJoinSkipButton");
            else if (mc.screen instanceof ConfirmScreen) click(mc, "gui.proceed");
            else if (mc.getSingleplayerServer() != null && mc.player != null && mc.level != null
                    && !(mc.screen instanceof ReceivingLevelScreen)) {
                if (C4CountdownProbe.ENABLED) {
                    if (C4CountdownProbe.tick(mc, ROOM)) finish(mc, null);
                    return;
                }
                if (prepare == null) {
                    var server = mc.getSingleplayerServer();
                    var id = mc.player.getUUID();
                    prepare = CompletableFuture.runAsync(() -> {
                        server.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, server);
                        server.overworld().setDayTime(3000);
                        server.overworld().setWeatherParameters(100000, 0, false, false);
                        var player = server.getPlayerList().getPlayer(id);
                        player.setNoGravity(true);
                        player.teleportTo(server.overworld(), 8.5, 256, 8.5, 0, -30);
                    }, server);
                } else if (scene < 0 && prepare.isDone() && Math.abs(mc.player.getY() - 256) < .5) {
                    prepare.join();
                    mc.setScreen(null);
                    mc.options.cloudStatus().set(CloudStatus.OFF);
                    mc.options.renderDistance().set(2);
                    mc.options.hideGui = false;
                    mc.player.setNoGravity(true);
                    mc.player.setDeltaMovement(Vec3.ZERO);
                    carrier = new RemotePlayer(mc.level, new GameProfile(UUID.randomUUID(), "ProbeCarrier"));
                    carrier.setId(1_900_001);
                    carrier.setNoGravity(true);
                    carrier.noPhysics = true;
                    carrier.setInvisible(true);
                    carrier.moveTo(8.5, 264, 18.5, 0, -90);
                    mc.level.addPlayer(carrier.getId(), carrier);
                    ClientMatchState.setRoomContext(ROOM);
                    setScene(mc, 0);
                }
            }
        } catch (Throwable error) { finish(mc, error); }
    }

    private static void look(Entity camera, float pitch) {
        camera.setYRot(0); camera.yRotO = 0;
        camera.setXRot(pitch); camera.xRotO = pitch;
    }

    private static void setScene(Minecraft mc, int index) {
        scene = index;
        frames = 0;
        String name = SCENES[index];
        boolean follow = name.startsWith("follow"), overhead = follow || name.startsWith("own");
        var camera = follow ? carrier : mc.player;
        look(camera, overhead ? -90 : -30);
        mc.setCameraEntity(camera);
        Vec3 eye = camera.getEyePosition();
        Vec3 forward = camera.getViewVector(1), up = camera.getUpVector(1), right = forward.cross(up);
        boolean defend = name.startsWith("defend");
        var values = new HashMap<String, ModePlayerValue>();
        values.put("mapDimension", ModePlayerValue.ofString(mc.level.dimension().location().toString()));
        values.put("role", ModePlayerValue.ofString(defend ? "defend" : "attack"));
        boolean swapped = name.endsWith("-swapped");
        values.put("team", ModePlayerValue.ofString(defend != swapped ? "blue" : "red"));
        values.put("round", ModePlayerValue.ofInt(swapped ? 4 : 2));
        if (!"empty".equals(name) && !overhead) {
            point(values, "siteA", eye.add(forward.scale(700)).add(right.scale(-360)).add(up.scale(225)));
            point(values, "siteB", eye.add(forward.scale(850)).add(right.scale(410)).add(up.scale(270)));
        }
        // Keep the square C4 markers clear of the crosshair and the attack-strength indicator.
        Vec3 bomb = eye.add(forward.scale(660)).add(up.scale(-160));
        String state = "INACTIVE";
        if (name.contains("unplanted")) state = "UNPLANTED";
        if (name.contains("ground")) state = "GROUND";
        if (name.contains("carrier") || name.contains("carried")) state = "CARRIED";
        if (name.contains("-planted-")) {
            state = "PLANTED";
            values.put("bombSite", ModePlayerValue.ofString(name.substring(name.length() - 1)));
        }
        if ("GROUND".equals(state) || "CARRIED".equals(state)) {
            point(values, "bomb", bomb);
            values.put("bombCarrierEntityId", ModePlayerValue.ofInt(overhead ? camera.getId()
                    : name.contains("tracked") ? carrier.getId() : 1_900_002));
        }
        values.put("bombState", ModePlayerValue.ofString(state));
        values.put("bombCarrying", ModePlayerValue.ofBoolean("own-carrier".equals(name)));
        ClientModeRuntimeState.update(new ModeRuntimeStateSnapshot(ROOM, "PLAYING", 1200, List.of(), values, List.of(), index + 1));
    }

    private static void point(Map<String, ModePlayerValue> values, String prefix, Vec3 p) {
        boolean bomb = prefix.equals("bomb");
        values.put(prefix + (bomb ? "X" : "x"), ModePlayerValue.ofDouble(p.x()));
        values.put(prefix + (bomb ? "Y" : "y"), ModePlayerValue.ofDouble(p.y()));
        values.put(prefix + (bomb ? "Z" : "z"), ModePlayerValue.ofDouble(p.z()));
    }

    @SubscribeEvent public static void frame(TickEvent.RenderTickEvent event) {
        if (scene < 0 || done || event.phase != TickEvent.Phase.END || ++frames < 12) return;
        Minecraft mc = Minecraft.getInstance();
        try {
            if (mc.screen != null || mc.getOverlay() != null) return;
            var dir = Path.of(System.getProperty("snd.marker.dir"), "screenshots");
            Files.createDirectories(dir);
            try (var shot = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
                shot.writeToFile(dir.resolve(SCENES[scene] + ".png").toFile());
            }
            if (scene + 1 == SCENES.length) finish(mc, null);
            else setScene(mc, scene + 1);
        } catch (Throwable error) { finish(mc, error); }
    }

    private static void click(Minecraft mc, String key) {
        for (var child : mc.screen.children()) if (child instanceof AbstractWidget w && w.active && w.visible
                && w.getMessage().getContents() instanceof TranslatableContents text && key.equals(text.getKey())) {
            w.mouseClicked(w.getX() + w.getWidth() / 2., w.getY() + w.getHeight() / 2., 0);
            return;
        }
    }

    private static void finish(Minecraft mc, Throwable error) {
        done = true;
        if (error != null) error.printStackTrace();
        String file = C4CountdownProbe.ENABLED ? "countdown-result.txt" : "capture-result.txt";
        String success = C4CountdownProbe.ENABLED ? C4CountdownProbe.summary()
                : "Captured " + SCENES.length + " real frames with controlled recipient snapshots.";
        try { Files.writeString(Path.of(System.getProperty("snd.marker.dir"), file), error == null ? success : error.toString()); }
        catch (Exception failure) { failure.printStackTrace(); }
        if (mc.player != null) mc.setCameraEntity(mc.player);
        ClientModeRuntimeState.clear(ROOM);
        ClientMatchState.clearRoomContext();
        mc.stop();
    }
}
