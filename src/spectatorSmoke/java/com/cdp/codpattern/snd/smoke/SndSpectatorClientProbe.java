package com.cdp.codpattern.snd.smoke;

import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.runtime.termination.ForceEndCoordinator;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.app.match.service.ModeRoomInteractionService;
import com.cdp.codpattern.client.ClientModeRuntimeState;
import com.cdp.codpattern.config.backpack.BackpackConfig;
import com.cdp.codpattern.config.backpack.BackpackConfigRepository;
import com.cdp.codpattern.config.path.ConfigPath;
import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.client.SndBombClientInput;
import com.cdp.codpattern.snd.client.SndBombKeys;
import com.cdp.codpattern.snd.client.SndSpectatorClient;
import com.cdp.codpattern.snd.hud.SndRoundResultHud;
import com.cdp.codpattern.snd.network.SndSpectatorNetwork.Stage;
import com.cdp.codpattern.snd.network.SndSpectatorNetwork.State;
import com.cdp.codpattern.snd.room.SndMap;
import com.cdp.codpattern.snd.storage.SndDeployment;
import com.google.gson.GsonBuilder;
import com.mojang.authlib.GameProfile;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.logging.LogUtils;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import com.phasetranscrystal.fpsmatch.core.map.SpawnSafetyValidator;
import net.minecraft.client.CameraType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.*;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.RelativeMovement;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.gui.LoadingErrorScreen;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** An actual renderer/client/network path with explicitly synthetic teammates and killer. */
@Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SndSpectatorClientProbe {
    private static final String WORLD = "snd-smoke";
    private static final String ROOM = RoomId.of(SndAddon.GAME_TYPE, "snd-ui-smoke").encode();
    private static final Map<String, Object> evidence = new LinkedHashMap<>();
    private static final List<String> events = new ArrayList<>();
    private static final List<ServerPlayer> peers = new ArrayList<>();
    private static volatile Phase phase = Phase.TITLE;
    private static long entered = System.nanoTime();
    private static int phaseTicks;
    private static CompletableFuture<Void> work;
    private static UUID realId, firstTarget, secondTarget;
    private static InputConstants.Key originalBombKey;
    private static volatile long fullBlackAt, serverFollowAt;
    private static volatile String serverError;
    private static boolean heldCaptured, earlyCaptured, lateCaptured, blackCaptured, waitingCaptured, resultSceneCaptured;
    private static final SmokeStartVote vote = new SmokeStartVote();
    private enum Phase {
        TITLE, WORLD, PREPARED, VOTE, PLAYING, PICKUP_POSITION, PICKUP, PICKUP_RELEASE, PLANT_POSITION,
        PROMPT, DEATH, FOLLOW, RIGHT_CLICK, LEFT_CLICK, LOCK_INPUT, TARGET_DIED, NO_TEAM,
        WAITING_MENU, NEXT_ROUND, CLEANUP, DONE
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void tick(TickEvent.ClientTickEvent event) {
        if (!Boolean.getBoolean("snd.spectator.smoke") || event.phase != TickEvent.Phase.END || phase == Phase.DONE) return;
        Minecraft mc = Minecraft.getInstance();
        try {
            phaseTicks++;
            require((System.nanoTime() - entered) / 1_000_000_000L < (phase == Phase.TITLE || phase == Phase.WORLD ? 210 : 40),
                    "Timed out at " + phase + " screen=" + (mc.screen == null ? "world" : mc.screen.getClass().getName()));
            require(serverError == null, serverError);
            if (mc.getOverlay() != null) return;
            require(!(mc.screen instanceof LoadingErrorScreen), "Forge loading error screen");
            mc.options.pauseOnLostFocus = false;
            mc.options.hideGui = false;
            switch (phase) {
                case TITLE -> {
                    if (mc.screen instanceof AccessibilityOnboardingScreen onboarding) onboarding.onClose();
                    else if (mc.screen instanceof TitleScreen) {
                        advance(Phase.WORLD);
                        mc.createWorldOpenFlows().loadLevel(mc.screen, WORLD);
                    }
                }
                case WORLD -> {
                    if (mc.screen instanceof BackupConfirmScreen) clickTranslation(mc.screen, "selectWorld.backupJoinSkipButton");
                    else if (mc.screen instanceof ConfirmScreen confirm && key(confirm.getTitle()).equals("selectWorld.backupQuestion.experimental"))
                        clickTranslation(confirm, "gui.proceed");
                    else if (mc.player != null && mc.level != null && mc.getSingleplayerServer() != null
                            && !(mc.screen instanceof ReceivingLevelScreen)) {
                        mc.setScreen(null);
                        GLFW.glfwFocusWindow(mc.getWindow().getWindow());
                        realId = mc.player.getUUID();
                        originalBombKey = SndBombKeys.INTERACT.getKey();
                        SndBombKeys.INTERACT.setKey(InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_G));
                        KeyMapping.resetMapping();
                        serverWork(mc, () -> prepare(mc.getSingleplayerServer()));
                        advance(Phase.PREPARED);
                    }
                }
                case PREPARED -> { if (worked()) advance(Phase.VOTE); }
                case VOTE -> {
                    if (vote.poll(mc, room(), peers, true, name -> capture(mc, name))) advance(Phase.PLAYING);
                }
                case PLAYING -> {
                    if (!playing() || !value("alive").equals("true")) return;
                    if (peers.stream().anyMatch(p -> mc.level.getEntity(p.getId()) == null)) return;
                    serverWork(mc, () -> {
                        placePeers();
                        move(real(mc), 8.5, 80, 8.5, -45, -15);
                    });
                    advance(Phase.PICKUP_POSITION);
                }
                case PICKUP_POSITION -> {
                    if (!worked() || phaseTicks < 5 || !value("bombPrompt").equals("pickup")) return;
                    SndBombKeys.INTERACT.setDown(true);
                    advance(Phase.PICKUP);
                }
                case PICKUP -> {
                    if (!value("bombCarrying").equals("true")) return;
                    SndBombKeys.INTERACT.setDown(false);
                    advance(Phase.PICKUP_RELEASE);
                }
                case PICKUP_RELEASE -> {
                    if (phaseTicks < 4) return;
                    serverWork(mc, () -> move(real(mc), 6.5, 80, 6.5, -45, -15));
                    advance(Phase.PLANT_POSITION);
                }
                case PLANT_POSITION -> {
                    if (!worked() || phaseTicks < 5 || !value("bombPrompt").equals("plant")) return;
                    require(SndBombKeys.INTERACT.getTranslatedKeyMessage().getString().equalsIgnoreCase("G"), "Rebound plant prompt key is stale");
                    evidence.put("plantPrompt", "Live server bombPrompt=plant; interaction rebound to G; no install started");
                    advance(Phase.PROMPT);
                }
                case PROMPT -> {
                    if (phaseTicks < 8) return;
                    capture(mc, "plant-prompt-G");
                    mc.options.keyAttack.setDown(true);
                    serverWork(mc, () -> kill(real(mc)));
                    advance(Phase.DEATH);
                }
                case DEATH -> {
                    if (!worked() || !SndSpectatorClient.controlled()) return;
                    var state = clientState();
                    require(!mc.options.keyAttack.isDown(), "Attack held before death remained latched in the death camera");
                    require(state.killerName().equals("SpectatorKiller"), "Wrong killer label: " + state.killerName());
                    if (state.stage() == Stage.DEATH) {
                        require(SndSpectatorClient.hidesHud(), "Death camera exposed the round HUD/countdown");
                        require(mc.options.getCameraType() == CameraType.FIRST_PERSON && mc.getCameraEntity() == mc.player,
                                "Death camera unlocked before black");
                        return;
                    }
                    if (state.stage() != Stage.FOLLOW || SndSpectatorClient.hidesHud()) return;
                    require(heldCaptured && earlyCaptured && lateCaptured && blackCaptured, "Missing rendered death-transition evidence");
                    // The FOLLOW packet can reach the client before the issuing server tick reaches END.
                    // Wait for that read-only observer rather than interpreting its still-zero timestamp as an early switch.
                    if (serverFollowAt == 0) return;
                    evidence.put("blackBeforeFollow", Map.of("fullBlackAtNanos", fullBlackAt, "serverFollowAtNanos", serverFollowAt));
                    require(fullBlackAt > 0 && serverFollowAt >= fullBlackAt, "Server switched cameras before an actual opaque frame");
                    firstTarget = following(mc);
                    advance(Phase.FOLLOW);
                }
                case FOLLOW -> {
                    if (phaseTicks < 6) return;
                    renderedFirstPerson(mc);
                    capture(mc, "follow-first-person");
                    mouse(mc, GLFW.GLFW_MOUSE_BUTTON_RIGHT);
                    advance(Phase.RIGHT_CLICK);
                }
                case RIGHT_CLICK -> {
                    if (phaseTicks < 3 || SndSpectatorClient.hidesHud() || firstTarget.equals(mc.getCameraEntity().getUUID())) return;
                    secondTarget = following(mc);
                    renderedFirstPerson(mc);
                    capture(mc, "right-click-teammate");
                    mouse(mc, GLFW.GLFW_MOUSE_BUTTON_LEFT);
                    advance(Phase.LEFT_CLICK);
                }
                case LEFT_CLICK -> {
                    if (SndSpectatorClient.hidesHud() || !firstTarget.equals(mc.getCameraEntity().getUUID())) return;
                    following(mc);
                    require(!mc.options.keyAttack.isDown(), "Spectator mouse release left the attack binding latched");
                    evidence.put("mouseCycle", "Actual MouseHandler.onPress → Forge mouse event → spectator input packet; right then left restored target");
                    KeyMapping.click(mc.options.keyTogglePerspective.getKey());
                    mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                    mc.options.keyShift.setDown(true);
                    mc.player.setShiftKeyDown(true);
                    mc.player.connection.send(new ServerboundPlayerCommandPacket(mc.player, ServerboundPlayerCommandPacket.Action.PRESS_SHIFT_KEY));
                    advance(Phase.LOCK_INPUT);
                }
                case LOCK_INPUT -> {
                    if (phaseTicks < 5) return;
                    require(firstTarget.equals(following(mc)) && !mc.player.isShiftKeyDown(), "F5/Shift escaped the first-person teammate camera");
                    renderedFirstPerson(mc);
                    evidence.put("firstPersonLock", "F5 click, third-person option and real Shift command all corrected; original teammate remains attached");
                    capture(mc, "locked-after-f5-shift");
                    serverWork(mc, () -> kill(peer(firstTarget)));
                    advance(Phase.TARGET_DIED);
                }
                case TARGET_DIED -> {
                    if (!worked() || SndSpectatorClient.hidesHud() || !secondTarget.equals(mc.getCameraEntity().getUUID())) return;
                    following(mc);
                    evidence.put("deadTargetFallback", "Automatically followed the remaining living teammate");
                    serverWork(mc, () -> kill(peer(secondTarget)));
                    advance(Phase.NO_TEAM);
                }
                case NO_TEAM -> {
                    if (!worked() || clientState() == null || clientState().stage() != Stage.WAITING || !resultSceneCaptured) return;
                    require(SndSpectatorClient.controlled() && mc.getCameraEntity() == mc.player
                            && mc.options.getCameraType() == CameraType.FIRST_PERSON, "Round result released the spectator camera");
                    evidence.put("noTeammates", "Spectator camera remains locked until the next round");
                    mc.setScreen(new ChatScreen("spectator menu check"));
                    advance(Phase.WAITING_MENU);
                }
                case WAITING_MENU -> {
                    if (phaseTicks < 3) return;
                    require(mc.screen instanceof ChatScreen, "Waiting overlay blocked the chat screen");
                    try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
                        int visible = 0;
                        int scale = (int) mc.getWindow().getGuiScale();
                        for (int y = image.getHeight() - 16 * scale; y < image.getHeight() - 2 * scale; y++)
                            for (int x = 4 * scale; x < Math.min(image.getWidth(), 150 * scale); x++)
                                if ((image.getPixelRGBA(x, y) & 0xFFFFFF) != 0) visible++;
                        require(visible > 30, "Waiting camera hid the chat input text");
                        evidence.put("menuWhileWaiting", Map.of("visibleInputPixels", visible, "draftSent", false));
                    }
                    capture(mc, "chat-while-waiting");
                    mc.setScreen(null);
                    advance(Phase.NEXT_ROUND);
                }
                case NEXT_ROUND -> {
                    if (!value("round").equals("2") || SndSpectatorClient.controlled()) return;
                    require(mc.getCameraEntity() == mc.player && !mc.player.isSpectator(), "Next round failed to restore local camera and game mode");
                    require(!mc.options.keyAttack.isDown(), "Held attack leaked from death/observation into the next round");
                    evidence.put("heldAttackCleared", "Pre-death held attack and spectator mouse releases remain released after next-round recovery");
                    evidence.put("nextRoundRestored", true);
                    capture(mc, "next-round-restored");
                    serverWork(mc, () -> cleanup(mc.getSingleplayerServer()));
                    advance(Phase.CLEANUP);
                }
                case CLEANUP -> { if (worked()) finish(mc, null); }
                default -> { }
            }
        } catch (Throwable failure) { finish(mc, failure); }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void rendered(TickEvent.RenderTickEvent event) {
        if (!Boolean.getBoolean("snd.spectator.smoke") || event.phase != TickEvent.Phase.END || phase == Phase.DONE) return;
        var mc = Minecraft.getInstance();
        try {
            State state = clientState();
            if (state == null || mc.screen != null) return;
            if (state.stage() == Stage.DEATH) {
                double elapsed = (System.nanoTime() - longField("deathStarted")) / 1_000_000_000.0;
                if (!heldCaptured && elapsed >= .6 && elapsed < 2) { capture(mc, "death-held-killer-only"); heldCaptured = true; }
                if (!earlyCaptured && elapsed >= 2.5 && elapsed < 3) { capture(mc, "death-fade-early"); earlyCaptured = true; }
                if (!lateCaptured && elapsed >= 3.6 && elapsed < 4) { capture(mc, "death-fade-late"); lateCaptured = true; }
                if (!blackCaptured && (boolean) field("blackFrameRendered")) {
                    requireOpaqueBlack(mc, "death-full-black", true);
                    fullBlackAt = System.nanoTime();
                    blackCaptured = true;
                }
            } else if (phase == Phase.NO_TEAM && state.stage() == Stage.WAITING && !resultSceneCaptured) {
                if (SndRoundResultHud.visibleResult().isPresent()) {
                    requireResultScene(mc);
                    resultSceneCaptured = true;
                } else if (playing() && !waitingCaptured) {
                    requireOpaqueBlack(mc, "no-living-teammate-black", false);
                    waitingCaptured = true;
                }
            }
        } catch (Throwable failure) { finish(mc, failure); }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void serverTick(TickEvent.ServerTickEvent event) {
        if (!Boolean.getBoolean("snd.spectator.smoke") || event.phase != TickEvent.Phase.END || realId == null
                || phase == Phase.DONE || serverFollowAt != 0) return;
        var server = Minecraft.getInstance().getSingleplayerServer();
        if (server == null || !FPSMCore.initialized()) return;
        var real = server.getPlayerList().getPlayer(realId);
        if (real == null) return;
        var map = FPSMCore.getInstance().getMapByPlayerWithSpec(real).orElse(null);
        if (map instanceof SndMap snd) snd.spectatorState(real).ifPresent(state -> {
            if (state.stage() == Stage.FOLLOW) {
                serverFollowAt = System.nanoTime();
                if (fullBlackAt == 0) serverError = "Server entered FOLLOW before the client rendered an opaque blackout";
            }
        });
    }

    private static void prepare(MinecraftServer server) {
        Path expected = resultPath().getParent().resolve("saves").resolve(WORLD).normalize();
        require(server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().equals(expected), "Refusing writes outside the copied smoke world");
        var player = server.getPlayerList().getPlayer(realId);
        require(room().deployment().problems(room()).isEmpty(), "Copied tool-deployed map is invalid");
        player.setGameMode(GameType.ADVENTURE);
        move(player, 8.5, 80, 8.5, 0, 0);
        player.setRespawnPosition(player.serverLevel().dimension(), new BlockPos(8, 80, 8), 0, true, false);
        var mateA = createPeer(server, player, "SpectatorMateA");
        var mateB = createPeer(server, player, "SpectatorMateB");
        var killer = createPeer(server, player, "SpectatorKiller");
        var all = new ArrayList<>(peers);
        all.add(player);
        for (var member : all) {
            var data = BackpackConfigRepository.loadOrCreatePlayer(member.getUUID().toString(), ConfigPath.SERVERBACKPACK.getPath(server));
            var bag = new BackpackConfig.Backpack("Spectator smoke");
            bag.setItem_MAP("primary", new BackpackConfig.Backpack.ItemData("minecraft:diamond", 1));
            data.getBackpacks_MAP().put(1, bag);
            data.setSelectedBackpack(1);
            require(ModeRoomInteractionService.joinRoom(member, ROOM, member == killer ? "blue" : "red").success(), "Probe room admission failed");
            if (member != player) require(room().roomHandle().readyPort().orElseThrow().setPlayerReady(member, true), "Probe ready failed");
        }
        BackpackConfigRepository.save();
        evidence.put("participants", "One actual Minecraft client, two synthetic teammates and one synthetic killer; not human multiplayer");
        evidence.put("worldSource", "Copied existing tool-deployed snd-ui-smoke; no deployment commands");
        evidence.put("teammates", List.of(mateA.getUUID().toString(), mateB.getUUID().toString()));
    }

    private static ServerPlayer createPeer(MinecraftServer server, ServerPlayer real, String name) {
        var peer = new ServerPlayer(server, real.serverLevel(), new GameProfile(UUID.randomUUID(), name));
        var connection = new Connection(PacketFlow.SERVERBOUND) {
            @Override public void send(Packet<?> packet) { }
            @Override public void send(Packet<?> packet, PacketSendListener listener) { }
        };
        peer.connection = new ServerGamePacketListenerImpl(server, connection, peer) {
            @Override public void teleport(double x, double y, double z, float yaw, float pitch) { peer.moveTo(x, y, z, yaw, pitch); }
            @Override public void teleport(double x, double y, double z, float yaw, float pitch, Set<RelativeMovement> flags) { peer.moveTo(x, y, z, yaw, pitch); }
        };
        peer.moveTo(8.5, 80, 8.5, 0, 0);
        peer.setGameMode(GameType.ADVENTURE);
        online(peer, true);
        real.connection.send(ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(List.of(peer)));
        real.serverLevel().addNewPlayer(peer);
        peers.add(peer);
        return peer;
    }

    private static void kill(ServerPlayer player) {
        var killer = peers.stream().filter(p -> p.getScoreboardName().equals("SpectatorKiller")).findFirst().orElseThrow();
        player.setHealth(0);
        require(MinecraftForge.EVENT_BUS.post(new LivingDeathEvent(player, player.damageSources().playerAttack(killer))), "Real death event was not cancelled by the room");
    }
    private static void placePeers() {
        safeMove(peers.get(0), 7.5, 80, 8.5, 0, 0);
        safeMove(peers.get(1), 10.5, 80, 8.5, 0, 0);
        safeMove(peers.get(2), 11.5, 80, 11.5, 180, 0);
        evidence.put("separatedPeerPositions", peers.stream().map(p -> p.getScoreboardName() + ": " + p.position()).toList());
    }
    private static void safeMove(ServerPlayer player, double x, double y, double z, float yaw, float pitch) {
        var point = new SpawnPointData(player.serverLevel().dimension(), BlockPos.containing(x, y, z), yaw, pitch);
        require(room().getMapArea().getBlockInclusiveAABB().contains(x, y, z)
                        && SndDeployment.safeGround(player.serverLevel(), point)
                        && SpawnSafetyValidator.isSafe(player.serverLevel(), player, point),
                "Synthetic peer's separated camera position is not safe: " + point.getPosition());
        move(player, x, y, z, yaw, pitch);
    }
    private static UUID following(Minecraft mc) {
        require(mc.options.getCameraType() == CameraType.FIRST_PERSON && mc.getCameraEntity() != mc.player,
                "Camera is not locked in teammate first person");
        var id = mc.getCameraEntity().getUUID();
        require(peers.stream().anyMatch(p -> p.getUUID().equals(id) && !p.getScoreboardName().equals("SpectatorKiller")), "Camera followed a non-teammate");
        return id;
    }
    private static void renderedFirstPerson(Minecraft mc) {
        following(mc);
        var camera = mc.gameRenderer.getMainCamera();
        var target = mc.getCameraEntity();
        double eyeDistance = camera.getPosition().distanceTo(target.getEyePosition());
        require(camera.isInitialized() && camera.getEntity() == target && !camera.isDetached() && eyeDistance < .25,
                "Rendered view is not the attached teammate's eyes: entity=" + camera.getEntity()
                        + " target=" + target + " detached=" + camera.isDetached() + " eyeDistance=" + eyeDistance);
        evidence.put("renderedView-" + target.getUUID(), Map.of("cameraEntity", target.getUUID().toString(),
                "detached", camera.isDetached(), "eyeDistance", eyeDistance, "cameraPosition", camera.getPosition().toString()));
    }
    private static void mouse(Minecraft mc, int button) throws Exception {
        require(mc.isWindowActive(), "Mouse input probe needs the actual window focused");
        var press = MouseHandler.class.getDeclaredMethod("onPress", long.class, int.class, int.class, int.class);
        press.setAccessible(true);
        press.invoke(mc.mouseHandler, mc.getWindow().getWindow(), button, GLFW.GLFW_PRESS, 0);
        press.invoke(mc.mouseHandler, mc.getWindow().getWindow(), button, GLFW.GLFW_RELEASE, 0);
    }
    private static void cleanup(MinecraftServer server) {
        var termination = RoomTerminationService.get(server);
        var result = termination.forceEnd(server.createCommandSourceStack(), room().roomId(), termination.generation(room().roomId()));
        require(result.outcome() == ForceEndCoordinator.Outcome.COMPLETED, "Probe force end failed");
        var real = server.getPlayerList().getPlayer(realId);
        for (var peer : List.copyOf(peers)) {
            if (room().checkGameHasPlayer(peer)) require(ModeRoomInteractionService.leaveRoom(peer).success(), "Peer leave failed");
            online(peer, false);
            peer.serverLevel().removePlayerImmediately(peer, Entity.RemovalReason.DISCARDED);
            if (real != null) real.connection.send(new ClientboundPlayerInfoRemovePacket(List.of(peer.getUUID())));
        }
        peers.clear();
        if (real != null && room().checkGameHasPlayer(real)) require(ModeRoomInteractionService.leaveRoom(real).success(), "Local leave failed");
    }
    @SuppressWarnings("unchecked")
    private static void online(ServerPlayer player, boolean present) {
        try {
            for (var field : net.minecraft.server.players.PlayerList.class.getDeclaredFields()) {
                if (Map.class.isAssignableFrom(field.getType()) && field.getGenericType().getTypeName().contains("UUID")
                        && field.getGenericType().getTypeName().contains("ServerPlayer")) {
                    field.setAccessible(true);
                    var lookup = (Map<UUID, ServerPlayer>) field.get(player.server.getPlayerList());
                    if (present) lookup.put(player.getUUID(), player); else lookup.remove(player.getUUID());
                    return;
                }
            }
        } catch (ReflectiveOperationException error) { throw new IllegalStateException(error); }
        throw new IllegalStateException("No online player lookup");
    }
    private static ServerPlayer real(Minecraft mc) { return mc.getSingleplayerServer().getPlayerList().getPlayer(realId); }
    private static ServerPlayer peer(UUID id) { return peers.stream().filter(p -> p.getUUID().equals(id)).findFirst().orElseThrow(); }
    private static SndMap room() { return (SndMap) FPSMCore.getInstance().getMapByTypeWithName(SndAddon.GAME_TYPE, "snd-ui-smoke").orElseThrow(); }
    private static void move(ServerPlayer player, double x, double y, double z, float yaw, float pitch) {
        player.teleportTo(player.serverLevel(), x, y, z, yaw, pitch);
        player.setDeltaMovement(0, 0, 0);
        player.setOnGround(true);
        player.fallDistance = 0;
    }
    private static void serverWork(Minecraft mc, Runnable task) { work = CompletableFuture.runAsync(task, mc.getSingleplayerServer()); }
    private static boolean worked() { if (work == null || !work.isDone()) return false; work.join(); return true; }
    private static String value(String key) { return ClientModeRuntimeState.snapshot(ROOM).map(s -> SndBombClientInput.value(s, key, "")).orElse(""); }
    private static boolean playing() { return ClientModeRuntimeState.snapshot(ROOM).map(s -> s.phaseKey().equals("PLAYING")).orElse(false); }
    private static Object field(String name) throws Exception {
        Field field = SndSpectatorClient.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(null); // Read-only observation; never inject production camera state.
    }
    private static State clientState() throws Exception { return (State) field("state"); }
    private static long longField(String name) throws Exception { return (long) field(name); }
    private static void requireResultScene(Minecraft mc) {
        try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            int sampled = 0, visible = 0, darkest = 255, lightest = 0;
            // Exclude the end animation's colored bars and its central card from the world samples.
            for (int y = image.getHeight() / 6; y < 5 * image.getHeight() / 6; y += 4) {
                if (y >= image.getHeight() / 4 && y < 3 * image.getHeight() / 4) continue;
                for (int x = 0; x < image.getWidth(); x += 4) {
                    int rgb = image.getPixelRGBA(x, y);
                    int brightness = Math.max(rgb & 255, Math.max((rgb >> 8) & 255, (rgb >> 16) & 255));
                    sampled++;
                    if (brightness >= 8) visible++;
                    darkest = Math.min(darkest, brightness);
                    lightest = Math.max(lightest, brightness);
                }
            }
            require(visible > sampled / 8 && lightest - darkest >= 5, "Round result still obscures the world outside the card");
            evidence.put("roundResultScene", Map.of("sampledPixels", sampled, "visiblePixels", visible,
                    "darkest", darkest, "lightest", lightest));
        }
        capture(mc, "round-result-over-scene");
    }
    private static void requireOpaqueBlack(Minecraft mc, String name, boolean keepKillerLabel) throws Exception {
        try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            Path output = resultPath().getParent().resolve("screenshots").resolve("snd-spectator-" + name + ".png");
            Files.createDirectories(output.getParent());
            image.writeToFile(output);
            int left = -1, right = -1, top = -1, bottom = -1, overlayPixels = 0;
            if (keepKillerLabel) {
                var state = clientState();
                require(state != null && state.stage() == Stage.DEATH, "Killer exception is only valid during the death camera");
                Component killer = state.killerName().isBlank()
                        ? Component.translatable("hud.codpattern_snd.killer_environment") : Component.literal(state.killerName());
                Component label = Component.translatable("hud.codpattern_snd.killer", killer);
                int guiWidth = mc.getWindow().getGuiScaledWidth(), guiHeight = mc.getWindow().getGuiScaledHeight();
                int labelWidth = mc.font.width(label), labelX = guiWidth / 2 - labelWidth / 2;
                int labelY = Math.max(16, guiHeight * 3 / 4);
                // The exception is only the exact centered killer line, plus two GUI pixels for glyph edges/shadow.
                double scaleX = image.getWidth() / (double) guiWidth, scaleY = image.getHeight() / (double) guiHeight;
                left = Math.max(0, (int) Math.floor((labelX - 2) * scaleX));
                right = Math.min(image.getWidth(), (int) Math.ceil((labelX + labelWidth + 2) * scaleX));
                top = Math.max(0, (int) Math.floor((labelY - 2) * scaleY));
                bottom = Math.min(image.getHeight(), (int) Math.ceil((labelY + mc.font.lineHeight + 2) * scaleY));
                evidence.put("killerPixelBounds", Map.of("left", left, "top", top, "right", right, "bottom", bottom,
                        "text", label.getString(), "guiScale", mc.getWindow().getGuiScale()));
            }
            for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) {
                if ((image.getPixelRGBA(x, y) & 0xFFFFFF) == 0) continue;
                if (x >= left && x < right && y >= top && y < bottom) overlayPixels++;
                else throw new IllegalStateException("Blackout left unexpected pixels visible at " + x + "," + y);
            }
            if (keepKillerLabel) {
                require(overlayPixels > 0, "Full blackout also hid the required killer label");
                evidence.put("blackBehindKiller", Map.of("nonBlackLabelPixels", overlayPixels,
                        "verification", "Every framebuffer pixel outside the measured killer-text rectangle is RGB zero"));
            } else evidence.put(name, "Every framebuffer RGB pixel equals zero");
        }
    }
    private static void capture(Minecraft mc, String name) {
        Screenshot.grab(resultPath().getParent().toFile(), "snd-spectator-" + name + ".png", mc.getMainRenderTarget(),
                message -> LogUtils.getLogger().info("SND_SPECTATOR_SMOKE {}", message.getString()));
    }
    private static void clickTranslation(Screen screen, String translation) {
        for (var child : screen.children()) if (child instanceof AbstractWidget widget && widget.active && widget.visible && key(widget.getMessage()).equals(translation)) {
            double x = widget.getX() + widget.getWidth() / 2.0, y = widget.getY() + widget.getHeight() / 2.0;
            screen.mouseClicked(x, y, 0);
            screen.mouseReleased(x, y, 0);
            return;
        }
    }
    private static String key(Component component) { return component.getContents() instanceof TranslatableContents value ? value.getKey() : ""; }
    private static void advance(Phase next) {
        events.add(phase + " -> " + next);
        phase = next;
        phaseTicks = 0;
        entered = System.nanoTime();
        LogUtils.getLogger().info("SND_SPECTATOR_SMOKE phase={}", next);
    }
    private static Path resultPath() { return Path.of(System.getProperty("snd.smoke.result", "spectator-smoke-result.json")).toAbsolutePath(); }
    private static void finish(Minecraft mc, Throwable failure) {
        if (phase == Phase.DONE) return;
        SndBombKeys.INTERACT.setDown(false);
        if (originalBombKey != null) { SndBombKeys.INTERACT.setKey(originalBombKey); KeyMapping.resetMapping(); }
        mc.options.keyShift.setDown(false);
        evidence.put("success", failure == null);
        evidence.put("lastPhase", phase.name());
        evidence.put("events", List.copyOf(events));
        if (failure != null) { evidence.put("error", failure.toString()); LogUtils.getLogger().error("SND_SPECTATOR_SMOKE failed", failure); }
        phase = Phase.DONE;
        if (!peers.isEmpty() && mc.getSingleplayerServer() != null) {
            try { CompletableFuture.runAsync(() -> cleanup(mc.getSingleplayerServer()), mc.getSingleplayerServer()).get(5, java.util.concurrent.TimeUnit.SECONDS); }
            catch (Exception error) { evidence.put("cleanupError", error.toString()); evidence.put("success", false); }
        }
        try {
            Files.createDirectories(resultPath().getParent());
            Files.writeString(resultPath(), new GsonBuilder().setPrettyPrinting().create().toJson(evidence));
        } catch (Exception error) { LogUtils.getLogger().error("Cannot save spectator smoke result", error); }
        mc.stop();
    }
    private static void require(boolean condition, String reason) { if (!condition) throw new IllegalStateException(reason); }
}
