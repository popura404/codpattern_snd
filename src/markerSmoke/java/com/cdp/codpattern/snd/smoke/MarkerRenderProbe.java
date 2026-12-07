package com.cdp.codpattern.snd.smoke;

import com.cdp.codpattern.app.match.model.ModePlayerValue;
import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.client.ClientMatchState;
import com.cdp.codpattern.client.ClientModeRuntimeState;
import com.cdp.codpattern.snd.SndAddon;
import com.mojang.authlib.GameProfile;
import net.minecraft.client.CameraType;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.*;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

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
            "defend-planted-A", "defend-planted-B", "floor-empty", "attack-floor-sites", "defend-floor-sites",
            "attack-floor-planted-A", "defend-floor-planted-A", "attack-floor-planted-B", "defend-floor-planted-B",
            "wall-floor-labels", "wall-floor-outline", "below-floor-labels", "below-floor-outline",
            "focus-empty", "focus-pair", "depth-empty", "depth-visible", "depth-obstacles", "depth-hidden",
            "depth-wall-B", "depth-wall-ground", "depth-defend-ground", "depth-defend-carried",
            "depth-wall-player-empty", "depth-wall-player-A", "focus-zoom"};
    private static final int FLOOR_Y = 242;
    private static boolean loading, done;
    private static int scene = -1, frames, ticks, captureAfterTick, sceneFov;
    private static CompletableFuture<Void> prepare;
    private static RemotePlayer carrier;
    private static Entity sceneCamera;
    private static Vec3 cameraFeet;
    private static float cameraPitch;
    private static boolean projectionReady;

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
                        for (BlockPos block : BlockPos.betweenClosed(-2, FLOOR_Y - 1, 3, 20, FLOOR_Y - 1, 14)) {
                            // A slot under B's far edge gives the camera underneath an unobstructed view of its back face.
                            boolean slot = block.getZ() == 11 && block.getX() >= 1 && block.getX() < 5;
                            server.overworld().setBlockAndUpdate(block, (slot ? Blocks.AIR : Blocks.SMOOTH_STONE).defaultBlockState());
                        }
                        // From the side camera this wall hides all of B and part of A.
                        for (BlockPos block : BlockPos.betweenClosed(0, FLOOR_Y, 1, 11, FLOOR_Y + 7, 1)) {
                            server.overworld().setBlockAndUpdate(block, Blocks.SMOOTH_STONE.defaultBlockState());
                        }
                        for (BlockPos block : BlockPos.betweenClosed(17, 256, 32, 20, 260, 32))
                            server.overworld().setBlockAndUpdate(block, Blocks.SMOOTH_STONE.defaultBlockState());
                        // This block covers one section of A's far edge when viewed from above.
                        server.overworld().setBlockAndUpdate(new BlockPos(14, FLOOR_Y, 10), Blocks.SMOOTH_STONE.defaultBlockState());
                        var player = server.getPlayerList().getPlayer(id);
                        player.setNoGravity(true);
                        player.teleportTo(server.overworld(), 8.5, 256, 8.5, 0, -30);
                    }, server);
                } else if (scene < 0 && prepare.isDone() && Math.abs(mc.player.getY() - 256) < .5) {
                    prepare.join();
                    mc.setScreen(null);
                    mc.options.cloudStatus().set(CloudStatus.OFF);
                    mc.options.renderDistance().set(2);
                    mc.options.fovEffectScale().set(0.0);
                    mc.options.bobView().set(false);
                    mc.options.setCameraType(CameraType.FIRST_PERSON);
                    mc.options.hideGui = false;
                    var window = mc.getWindow();
                    if (window.isFullscreen()) window.setWindowed(1280, 720);
                    if (GLFW.glfwGetWindowAttrib(window.getWindow(), GLFW.GLFW_MAXIMIZED) != 0)
                        GLFW.glfwRestoreWindow(window.getWindow());
                    GLFW.glfwSetWindowSize(window.getWindow(),
                            Math.round(1280f * window.getScreenWidth() / window.getWidth()),
                            Math.round(720f * window.getScreenHeight() / window.getHeight()));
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
        boolean zoom = name.equals("focus-zoom");
        int fov = zoom ? 35 : 70;
        mc.options.fov().set(fov);
        boolean follow = name.startsWith("follow"), overhead = follow || name.startsWith("own");
        boolean floor = name.contains("floor");
        boolean wall = name.startsWith("wall-"), below = name.startsWith("below-");
        boolean depth = name.startsWith("depth-");
        var camera = follow || wall || below ? carrier : mc.player;
        mc.player.setPos(8.5, 256, 8.5);
        if (wall) carrier.moveTo(8.5, 248, -7.5, 0, 25);
        if (below) carrier.moveTo(3, 230, 8.5, 0, -90);
        if (depth) {
            // The torso covers either the right-hand label or the left-hand hint on the stone wall.
            boolean atWall = name.startsWith("depth-wall-player");
            carrier.moveTo(atWall ? 8.5 + 10. / 6 : 7, 256.35, 12.5, 180, 0);
            carrier.setOldPosAndRot();
            carrier.setInvisible(!atWall && !name.equals("depth-obstacles") && !name.equals("depth-hidden"));
        }
        float pitch = depth ? 0 : wall ? 25 : below || overhead ? -90 : floor ? 90 : -30;
        boolean viewChanged = sceneCamera != camera || pitch != cameraPitch || sceneFov != fov
                || !camera.position().equals(cameraFeet);
        captureAfterTick = ticks + (viewChanged ? 24 : 2);
        sceneFov = fov;
        projectionReady = false;
        look(camera, pitch);
        camera.setOldPosAndRot();
        sceneCamera = camera;
        cameraFeet = camera.position();
        cameraPitch = pitch;
        mc.setCameraEntity(camera);
        Vec3 eye = camera.getEyePosition();
        Vec3 forward = camera.getViewVector(1), up = camera.getUpVector(1), right = forward.cross(up);
        boolean defend = name.startsWith("defend") || name.startsWith("depth-defend");
        var values = new HashMap<String, ModePlayerValue>();
        values.put("mapDimension", ModePlayerValue.ofString(mc.level.dimension().location().toString()));
        values.put("role", ModePlayerValue.ofString(defend ? "defend" : "attack"));
        boolean swapped = name.endsWith("-swapped");
        values.put("team", ModePlayerValue.ofString(defend != swapped ? "blue" : "red"));
        values.put("round", ModePlayerValue.ofInt(swapped ? 4 : 2));
        Vec3 wallTarget = eye.add(17.5, 0, 42);
        if (depth) {
            boolean hidden = name.equals("depth-hidden");
            if (hidden || name.equals("depth-visible")) {
                // A stays on the same sightline but crosses a stone wall 24 blocks away.
                // B stays at the very same world coordinates while the foreground player appears.
                Vec3 wallRay = new Vec3(10, 0, 24);
                Vec3 playerRay = new Vec3(-1.5, -.10, 4);
                point(values, "siteA", eye.add(wallRay.scale(hidden ? 1.75 : .5)).add(0, -1.6, 0));
                point(values, "siteB", eye.add(playerRay.scale(10)).add(0, -1.6, 0));
            }
            if (name.equals("depth-wall-B")) point(values, "siteB", wallTarget.add(0, -1.6, 0));
            if (name.equals("depth-wall-player-A")) point(values, "siteA", wallTarget.add(0, -1.6, 0));
        } else if (name.equals("focus-pair") || zoom) {
            Vec3 center = eye.add(forward.scale(120)).add(0, -1.6, 0);
            if (!zoom) point(values, "siteA", center);
            // Preserve B's screen position as the narrower perspective magnifies its angular offset.
            double lateral = zoom ? 42 * Math.tan(Math.toRadians(17.5)) / Math.tan(Math.toRadians(35)) : 42;
            point(values, "siteB", center.add(right.scale(lateral)));
        } else if (floor && !name.equals("floor-empty")) {
            boolean outline = !name.endsWith("-labels");
            if (!below) floorSite(values, "siteA", 11, 6, 7, 5, outline);
            floorSite(values, "siteB", 1, 5, 4, 7, outline);
        } else if (!floor && !name.endsWith("empty") && !overhead) {
            point(values, "siteA", eye.add(forward.scale(700)).add(right.scale(-360)).add(up.scale(225)));
            point(values, "siteB", eye.add(forward.scale(850)).add(right.scale(410)).add(up.scale(270)));
        }
        // Keep the square C4 markers clear of the crosshair and the attack-strength indicator.
        Vec3 bomb = eye.add(forward.scale(660)).add(up.scale(-160));
        String state = "INACTIVE";
        if (floor && name.endsWith("-sites")) state = defend ? "UNPLANTED" : "CARRIED";
        if (name.contains("unplanted")) state = "UNPLANTED";
        if (name.contains("ground")) state = "GROUND";
        if (name.contains("carrier") || name.contains("carried")) state = "CARRIED";
        if (name.contains("-planted-")) {
            state = "PLANTED";
            values.put("bombSite", ModePlayerValue.ofString(name.substring(name.length() - 1)));
        }
        if ("GROUND".equals(state) || "CARRIED".equals(state)) {
            if (depth) bomb = wallTarget.add(0, "GROUND".equals(state) ? -1 : -2.2, 0);
            point(values, "bomb", bomb);
            values.put("bombCarrierEntityId", ModePlayerValue.ofInt(overhead ? camera.getId()
                    : name.contains("tracked") ? carrier.getId() : 1_900_002));
        }
        values.put("bombState", ModePlayerValue.ofString(state));
        values.put("bombCarrying", ModePlayerValue.ofBoolean("own-carrier".equals(name) || "attack-floor-sites".equals(name)));
        ClientModeRuntimeState.update(new ModeRuntimeStateSnapshot(ROOM, "PLAYING", 1200, List.of(), values, List.of(), index + 1));
    }

    private static void floorSite(Map<String, ModePlayerValue> values, String prefix, int x, int z, int width, int depth,
                                  boolean outline) {
        point(values, prefix, new Vec3(x + width / 2., FLOOR_Y - .5, z + depth / 2.));
        if (!outline) return;
        values.put(prefix + "Width", ModePlayerValue.ofInt(width));
        values.put(prefix + "Depth", ModePlayerValue.ofInt(depth));
        values.put(prefix + "FloorY", ModePlayerValue.ofInt(FLOOR_Y));
    }

    private static void point(Map<String, ModePlayerValue> values, String prefix, Vec3 p) {
        boolean bomb = prefix.equals("bomb");
        values.put(prefix + (bomb ? "X" : "x"), ModePlayerValue.ofDouble(p.x()));
        values.put(prefix + (bomb ? "Y" : "y"), ModePlayerValue.ofDouble(p.y()));
        values.put(prefix + (bomb ? "Z" : "z"), ModePlayerValue.ofDouble(p.z()));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void cameraAngles(ViewportEvent.ComputeCameraAngles event) {
        if (scene < 0 || done) return;
        event.setYaw(0);
        event.setPitch(cameraPitch);
        event.setRoll(0);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void cameraFov(ViewportEvent.ComputeFov event) {
        if (scene >= 0 && !done && event.usedConfiguredFov()) event.setFOV(sceneFov);
    }

    @SubscribeEvent public static void projection(RenderLevelStageEvent event) {
        if (scene < 0 || done || event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        double focalScale = 1 / Math.tan(Math.toRadians(sceneFov * .5));
        projectionReady = Math.abs(event.getProjectionMatrix().m11() - focalScale) < .001
                && event.getCamera().getPosition().distanceToSqr(sceneCamera.getEyePosition()) < .0001;
    }

    @SubscribeEvent public static void frame(TickEvent.RenderTickEvent event) {
        if (scene < 0 || done) return;
        Minecraft mc = Minecraft.getInstance();
        try {
            if (event.phase == TickEvent.Phase.START) {
                // Mouse input and interpolation run between captures. Pin both ends of every rendered frame.
                mc.mouseHandler.releaseMouse();
                KeyMapping.releaseAll();
                sceneCamera.setPos(cameraFeet);
                sceneCamera.setDeltaMovement(Vec3.ZERO);
                look(sceneCamera, cameraPitch);
                sceneCamera.setOldPosAndRot();
                return;
            }
            if (++frames < 12 || ticks < captureAfterTick || !projectionReady) return;
            if (mc.screen != null || mc.getOverlay() != null) return;
            var target = mc.getMainRenderTarget();
            if (target.width != 1280 || target.height != 720)
                throw new IllegalStateException("Expected a 1280x720 framebuffer, got " + target.width + "x" + target.height);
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
