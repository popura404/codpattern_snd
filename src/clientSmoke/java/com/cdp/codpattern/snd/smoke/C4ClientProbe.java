package com.cdp.codpattern.snd.smoke;

import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.runtime.termination.ForceEndCoordinator;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.app.match.service.ModeRoomInteractionService;
import com.cdp.codpattern.client.ClientMatchState;
import com.cdp.codpattern.client.ClientModeRuntimeState;
import com.cdp.codpattern.client.gui.screen.ModeRoomScreen;
import com.cdp.codpattern.client.gui.screen.match.ModeRoomListRenderer;
import com.cdp.codpattern.client.network.ModeRoomClientPackets;
import com.cdp.codpattern.config.backpack.BackpackConfig;
import com.cdp.codpattern.config.backpack.BackpackConfigRepository;
import com.cdp.codpattern.config.path.ConfigPath;
import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.hud.SndRoundResultHud;
import com.cdp.codpattern.snd.SndMatchRules;
import com.cdp.codpattern.snd.c4.SndC4Content;
import com.cdp.codpattern.snd.c4.SndC4Entity;
import com.cdp.codpattern.snd.client.SndBombFirstPerson;
import com.cdp.codpattern.snd.client.SndBombClientInput;
import com.cdp.codpattern.snd.client.SndBombKeys;
import com.cdp.codpattern.snd.client.SndWarmupClientActions;
import com.cdp.codpattern.snd.room.SndBomb;
import com.cdp.codpattern.snd.room.SndMap;
import com.google.gson.GsonBuilder;
import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator;
import com.tacz.guns.api.entity.ShootResult;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.FireMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.*;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.RelativeMovement;
import net.minecraft.world.level.GameType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.sound.PlaySoundSourceEvent;
import net.minecraftforge.client.gui.LoadingErrorScreen;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.fml.common.Mod;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/** Isolated real-client integration probe; the second player is explicitly synthetic. */
@Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class C4ClientProbe {
    private static final String WORLD = "snd-smoke";
    private static final String MAP = "snd-ui-smoke";
    private static final String ROOM = RoomId.of(SndAddon.GAME_TYPE, MAP).encode();
    private static final List<String> events = new ArrayList<>();
    private static final Map<String, Object> evidence = new LinkedHashMap<>();
    private static final Map<BlockPos, BlockState> arenaBefore = new LinkedHashMap<>();
    private static Phase phase = Phase.TITLE;
    private static long entered = System.nanoTime();
    private static int phaseTicks;
    private static boolean interactHeld;
    private static String screenName = "";
    private static CompletableFuture<Void> work;
    private static CompletableFuture<String> teamWork;
    private static ServerPlayer opponent;
    private static int match = 1;
    private static int lastFuse;
    private static long peerSequence;
    private static boolean peerHolding;
    private static int peerHeartbeat;
    private static String firstGeneration;
    private static SmokeStartVote vote;
    private static int missingVoteDialogTicks;
    private static ItemStack previewOriginal;
    private static int previewSelected;
    private static boolean plantMiddleCaptured, plantLateCaptured, cancelExitCaptured, defuseMiddleCaptured;
    private record View(float yaw, float pitch) { }
    private static View beforePlantCompletion, beforeDefuseCompletion;
    private static int plantViewChecks, defuseViewChecks, defusePresentationChecks;
    private static final List<String> peerDiagnostics = new CopyOnWriteArrayList<>();
    private static final AtomicInteger plantAlerts = new AtomicInteger();
    private static final List<SoundInstance> defuseStarts = new CopyOnWriteArrayList<>();
    private static volatile int alertsWhilePeerPlanting = -1;

    @SubscribeEvent
    public static void soundStarted(PlaySoundSourceEvent event) {
        if (!event.getChannel().playing()) return;
        var sound = event.getSound();
        switch (sound.getLocation().toString()) {
            case "codpattern_snd:c4.plant_alert" -> plantAlerts.incrementAndGet();
            case "codpattern_snd:c4.defuse_start" -> defuseStarts.add(sound);
        }
    }

    private enum Phase {
        TITLE, WORLD, FIXTURE, PREVIEW_HELD, PREVIEW_GUI, PREVIEW_RESTORE, GROUND_LOOK, SELECT, JOIN, CHECK_JOIN, TEAM, CHECK_TEAM, OPPONENT, READY, VOTE,
        PLAYING, PICKUP_POSITION, PICKUP, PICKUP_RELEASE, PLANT_POSITION, PLANT_PARTIAL,
        PLANT_CANCEL, PLANT_COMPLETE, PLANTED, KILL_ATTACKER, WATCH_FUSE, EXPLODED, EXPLOSION_RESULT,
        RESET, RESET_WAIT, PEER_PLANT, DEFUSE_POSITION, DEFUSE, DEFUSED, DEFUSE_RESULT, CLEANUP, LEAVE, CHECK_LEAVE, DONE
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onTick(TickEvent.ClientTickEvent event) {
        if (!Boolean.getBoolean("snd.c4.smoke") || phase == Phase.DONE) return;
        Minecraft mc = Minecraft.getInstance();
        // The fixture supplies the keyboard input even when the desktop is focused on another window.
        mc.setWindowActive(true);
        if (mc.screen instanceof PauseScreen) mc.setScreen(null);
        SndBombKeys.INTERACT.setDown(interactHeld);
        // Only the probe's F intents drive this fixture; the visible client must not accept stray combat/movement input.
        for (var key : List.of(mc.options.keyAttack, mc.options.keyUse, mc.options.keyUp, mc.options.keyDown,
                mc.options.keyLeft, mc.options.keyRight, mc.options.keyJump, mc.options.keyShift, mc.options.keySprint)) {
            key.setDown(false);
            while (key.consumeClick()) { }
        }
        if (event.phase != TickEvent.Phase.END) return;
        try {
            phaseTicks++;
            String screen = mc.screen == null ? "world" : mc.screen.getClass().getName();
            if (!screen.equals(screenName)) {
                screenName = screen;
                LogUtils.getLogger().info("SND_C4_CLIENT_SMOKE screen={} phase={}", screen, phase);
            }
            int seconds = phase == Phase.TITLE || phase == Phase.WORLD ? 210 : 45;
            require((System.nanoTime() - entered) / 1_000_000_000L <= seconds,
                    "Timed out at " + phase + " screen=" + screen + " snapshot=" + snapshot() + " focus=" + mc.isWindowActive());
            if (mc.getOverlay() != null) return;
            require(!(mc.screen instanceof LoadingErrorScreen), "Forge mod loading screen");
            mc.options.pauseOnLostFocus = false;
            mc.options.hideGui = false;
            mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
            switch (phase) {
                case TITLE -> {
                    if (mc.screen instanceof AccessibilityOnboardingScreen onboarding) onboarding.onClose();
                    else if (mc.screen instanceof TitleScreen) {
                        require(WORLD.equals(System.getProperty("snd.smoke.world", WORLD)), "Unexpected smoke world");
                        mc.options.getSoundSourceOptionInstance(SoundSource.MASTER).set(1D);
                        mc.options.getSoundSourceOptionInstance(SoundSource.PLAYERS).set(1D);
                        mc.options.getSoundSourceOptionInstance(SoundSource.BLOCKS).set(1D);
                        advance(Phase.WORLD);
                        mc.createWorldOpenFlows().loadLevel(mc.screen, WORLD);
                    }
                }
                case WORLD -> {
                    if (mc.screen instanceof BackupConfirmScreen) clickTranslation(mc.screen, "selectWorld.backupJoinSkipButton");
                    else if (mc.screen instanceof ConfirmScreen confirm
                            && key(confirm.getTitle()).equals("selectWorld.backupQuestion.experimental")) clickTranslation(confirm, "gui.proceed");
                    else if (mc.player != null && mc.level != null && mc.getSingleplayerServer() != null
                            && !(mc.screen instanceof ReceivingLevelScreen)) {
                        serverWork(mc, () -> prepare(mc.getSingleplayerServer(), mc.player.getUUID()));
                        advance(Phase.FIXTURE);
                    }
                }
                case FIXTURE -> {
                    if (!worked()) return;
                    advance(Phase.PREVIEW_HELD);
                }
                case PREVIEW_HELD -> {
                    if (phaseTicks < 12 || !mc.player.getMainHandItem().is(SndC4Content.C4.get())) return;
                    require(SndBombFirstPerson.currentPose(0).visibility() == 0, "Preview item activated a room animation");
                    screenshot(mc, "preview-held");
                    evidence.put("previewHeld", mc.player.getMainHandItem().toString());
                    mc.setScreen(new InventoryScreen(mc.player));
                    advance(Phase.PREVIEW_GUI);
                }
                case PREVIEW_GUI -> {
                    if (phaseTicks < 8 || !(mc.screen instanceof InventoryScreen)) return;
                    screenshot(mc, "preview-inventory");
                    mc.setScreen(null);
                    serverWork(mc, () -> restorePreview(mc.getSingleplayerServer(), mc.player.getUUID()));
                    advance(Phase.PREVIEW_RESTORE);
                }
                case PREVIEW_RESTORE -> {
                    if (!worked() || phaseTicks < 4) return;
                    require(!mc.player.getMainHandItem().is(SndC4Content.C4.get()), "Preview cleanup kept the synthetic item");
                    mc.setScreen(new ModeRoomScreen(SndAddon.GAME_TYPE, null));
                    advance(Phase.SELECT);
                }
                case SELECT -> {
                    var panel = (ModeRoomScreen) mc.screen;
                    var hit = rendered(panel).roomHitboxes().stream().filter(box -> box.roomName().equals(ROOM)).findFirst();
                    if (hit.isEmpty()) return;
                    click(panel, hit.get().x() + 3, hit.get().y() + hit.get().height() / 2.0);
                    advance(Phase.JOIN);
                }
                case JOIN -> { if (clickAction(mc, ModeRoomListRenderer.ActionType.JOIN)) advance(Phase.CHECK_JOIN); }
                case CHECK_JOIN -> {
                    if (!ROOM.equals(ClientMatchState.roomContextName())) return;
                    if (!List.of("red", "blue").contains(rosterTeam(mc.player.getUUID()))) return;
                    advance(Phase.TEAM);
                }
                case TEAM -> {
                    String wanted = match == 1 ? "red" : "blue";
                    if (wanted.equals(rosterTeam(mc.player.getUUID()))) advance(Phase.CHECK_TEAM);
                    else if (clickTranslation(mc.screen, wanted.equals("red") ? "screen.codpattern.room.join_kortac"
                            : "screen.codpattern.room.join_specgru")) advance(Phase.CHECK_TEAM);
                }
                case CHECK_TEAM -> {
                    String wanted = match == 1 ? "red" : "blue";
                    if (!wanted.equals(rosterTeam(mc.player.getUUID())) || !teamConfirmed(mc, wanted)) return;
                    evidence.put("match" + match + "ClientTeam", wanted);
                    serverWork(mc, () -> readyOpponent(mc.getSingleplayerServer(), mc.player.getUUID()));
                    advance(Phase.OPPONENT);
                }
                case OPPONENT -> {
                    if (!worked()) return;
                    advance(Phase.READY);
                }
                case READY -> {
                    if (!clickTranslation(mc.screen, "screen.codpattern.room.ready")) return;
                    evidence.put("match" + match + "Ready", "Real room Ready button; opposing player is a synthetic ServerPlayer");
                    vote = new SmokeStartVote();
                    missingVoteDialogTicks = 0;
                    advance(Phase.VOTE);
                }
                case VOTE -> {
                    if (match == 2 && snapshot() != null && "START_VOTE".equals(snapshot().phaseKey())
                            && !(mc.screen instanceof ConfirmScreen)) {
                        // The first match exercises the consent dialog. After recycling the room,
                        // consent to the live vote even if the lobby has already dismissed its modal.
                        if (++missingVoteDialogTicks == 20) {
                            long id = Long.parseLong(value("startVoteId"));
                            require(id != 0, "Missing active vote ID");
                            ModeRoomClientPackets.respondToVote(id, true);
                            if (mc.screen instanceof ModeRoomScreen lobby) lobby.onClose();
                            serverWork(mc, () -> ModeRoomInteractionService.submitVoteResponse(opponent, id, true));
                            evidence.put("match2VoteConsent", "Client vote-response packet for active vote " + id);
                            advance(Phase.PLAYING);
                            return;
                        }
                    } else {
                        missingVoteDialogTicks = 0;
                    }
                    if (vote.poll(mc, room(), List.of(opponent), false, name -> screenshot(mc, "match" + match + "-" + name)))
                        advance(Phase.PLAYING);
                }
                case PLAYING -> {
                    if (!worked() || snapshot() == null) return;
                    String phaseKey = snapshot().phaseKey();
                    if (phaseKey.equals("COUNTDOWN") || phaseKey.equals("WARMUP")) {
                        var shot = IClientPlayerGunOperator.fromLocalPlayer(mc.player).shoot();
                        require(shot == ShootResult.FORGE_EVENT_CANCEL, "Local trigger accepted during " + phaseKey);
                        evidence.put("match" + match + "FireBlocked" + phaseKey, true);
                        return;
                    }
                    if (!playing() || !value("alive").equals("true")) return;
                    require(evidence.containsKey("match" + match + "FireBlockedCOUNTDOWN")
                                    && evidence.containsKey("match" + match + "FireBlockedWARMUP")
                                    && !SndWarmupClientActions.blocked(mc.player), "Missed an opening fire lock or combat unlock");
                    require(value("round").equals("1") && number("redAlive") == 1 && number("blueAlive") == 1,
                            "Invalid first round: " + snapshot());
                    save("match" + match + "Playing");
                    if (match == 1) {
                        firstGeneration = value("generation");
                        teleport(mc, 8.5, 80, 5.5, 0, 28);
                        advance(Phase.GROUND_LOOK);
                    } else {
                        require(!value("generation").equals(firstGeneration), "New match reused generation");
                        require(value("bombState").equals("UNPLANTED") && !snapshot().playerValues().containsKey("bombX")
                                && !snapshot().playerValues().containsKey("bombCarrierName"), "Defender received private unplanted target");
                        requireNoNativeC4(mc);
                        screenshot(mc, "defender-unplanted-private");
                        require(plantAlerts.get() == 0, "The attacking client heard its own plant alert");
                        evidence.put("attackerPlantAlerts", plantAlerts.get());
                        serverWork(mc, C4ClientProbe::beginPeerPlant);
                        advance(Phase.PEER_PLANT);
                    }
                }
                case GROUND_LOOK -> {
                    if (!worked() || phaseTicks < 12 || !value("bombState").equals("GROUND")) return;
                    requireNoNativeC4(mc);
                    save("groundSceneSnapshot");
                    screenshot(mc, "ground-world");
                    teleport(mc, 8.5, 80, 8.5, -45, -15);
                    advance(Phase.PICKUP_POSITION);
                }
                case PICKUP_POSITION -> {
                    if (!worked() || phaseTicks < 6 || !value("bombPrompt").equals("pickup")) return;
                    hold(true);
                    advance(Phase.PICKUP);
                }
                case PICKUP -> {
                    if (!value("bombCarrying").equals("true")) return;
                    save("clientNetworkPickup");
                    hold(false);
                    advance(Phase.PICKUP_RELEASE);
                }
                case PICKUP_RELEASE -> {
                    if (phaseTicks < 6) return;
                    require(value("action").equals("NONE"), "Picking up also started installation");
                    requireMovementUnlocked(mc, "pickupAcknowledged");
                    require(evidence.containsKey("pending-PICKUPMovement"), "Pickup PRESS was not observed under the pending movement lock");
                    require(IGun.getIGunOrNull(mc.player.getMainHandItem()) != null, "Probe did not receive its real TaCZ backpack gun");
                    require(SndBombFirstPerson.currentPose(0).visibility() == 0, "Idle carrier replaced the ordinary backpack weapon");
                    requireNoNativeC4(mc);
                    screenshot(mc, "carrier-keeps-backpack");
                    teleport(mc, 6.5, 80, 6.5, -45, -15);
                    advance(Phase.PLANT_POSITION);
                }
                case PLANT_POSITION -> {
                    if (!worked() || phaseTicks < 6 || !value("bombPrompt").equals("plant")) return;
                    hold(true);
                    advance(Phase.PLANT_PARTIAL);
                }
                case PLANT_PARTIAL -> {
                    if (!value("action").equals("PLANT") || number("actionProgress") < 20) return;
                    require(number("actionProgress") < number("actionTotal") && value("interacting").equals("true"), "Missing active plant readout");
                    requireMovementLocked(mc, "plantActive");
                    requirePose("PLANT");
                    save("clientNetworkPlantProgress");
                    screenshot(mc, "plant-progress");
                    hold(false);
                    requireMovementLocked(mc, "plantReleaseRequested");
                    advance(Phase.PLANT_CANCEL);
                }
                case PLANT_CANCEL -> {
                    if (value("interacting").equals("true")) requireMovementLocked(mc, "plantReleaseAwaitingServer");
                    if (!cancelExitCaptured && phaseTicks >= 3 && SndBombFirstPerson.currentPose(0).visibility() > 0) {
                        screenshot(mc, "plant-cancel-exit");
                        evidence.put("cancelExitPose", SndBombFirstPerson.currentPose(0).toString());
                        cancelExitCaptured = true;
                    }
                    if (phaseTicks < 18 || !value("action").equals("NONE") || SndBombFirstPerson.currentPose(0).visibility() > 0) return;
                    require(value("bombCarrying").equals("true") && number("actionProgress") == 0,
                            "RELEASE did not cancel and reset installation: " + snapshot());
                    requireMovementUnlocked(mc, "plantReleaseAcknowledged");
                    screenshot(mc, "plant-cancel-restored");
                    save("clientNetworkPlantReleased");
                    hold(true);
                    advance(Phase.PLANT_COMPLETE);
                }
                case PLANT_COMPLETE -> {
                    if (!plantMiddleCaptured && value("action").equals("PLANT") && number("actionProgress") >= 50) {
                        requirePose("PLANT");
                        screenshot(mc, "plant-middle");
                        plantMiddleCaptured = true;
                    }
                    if (!plantLateCaptured && value("action").equals("PLANT") && number("actionProgress") >= 80) {
                        requirePose("PLANT");
                        beforePlantCompletion = captureView(mc);
                        evidence.put("plantViewBeforeCompletion", beforePlantCompletion);
                        screenshot(mc, "plant-late");
                        plantLateCaptured = true;
                    }
                    if (!value("bombState").equals("PLANTED")) return;
                    require(plantMiddleCaptured && plantLateCaptured, "Plant finished without middle/late animation samples");
                    hold(false);
                    save("clientNetworkPlantedA");
                    require(value("bombSite").equals("A") && number("fuseRemaining") > 0, "A plant missing fuse");
                    requireViewUnchanged(mc, beforePlantCompletion, "plant completion");
                    advance(Phase.PLANTED);
                }
                case PLANTED -> {
                    requireViewUnchanged(mc, beforePlantCompletion, "plant completed tick " + phaseTicks);
                    plantViewChecks++;
                    if (phaseTicks < 12) return;
                    evidence.put("plantViewAfterCompletion", Map.of("before", beforePlantCompletion,
                            "after", captureView(mc), "checkedClientTicks", plantViewChecks, "testTeleportAfterCompletion", false));
                    requireMovementUnlocked(mc, "plantCompleted");
                    requireNoNativeC4(mc);
                    require(SndBombFirstPerson.currentPose(0).visibility() == 0, "Successful plant did not restore the ordinary hand");
                    screenshot(mc, "plant-completed-unchanged-view");
                    serverWork(mc, () -> killClient(mc.getSingleplayerServer(), mc.player.getUUID()));
                    advance(Phase.KILL_ATTACKER);
                }
                case KILL_ATTACKER -> {
                    if (!worked() || !value("alive").equals("false")) return;
                    require(playing() && value("bombState").equals("PLANTED") && number("redAlive") == 0
                            && number("blueAlive") == 1 && number("redScore") == 0 && number("blueScore") == 0,
                            "Attacker death prematurely settled planted round " + snapshot());
                    save("allAttackersDeadBombStillLive");
                    lastFuse = number("fuseRemaining");
                    advance(Phase.WATCH_FUSE);
                }
                case WATCH_FUSE -> {
                    if (phaseTicks < 20) return;
                    require(playing() && value("bombState").equals("PLANTED") && number("fuseRemaining") < lastFuse,
                            "Fuse stopped after all attackers died: " + snapshot());
                    save("spectatorFuseContinues");
                    screenshot(mc, "spectator-fuse");
                    advance(Phase.EXPLODED);
                }
                case EXPLODED -> {
                    if (!snapshot().phaseKey().equals("ROUND_END")) return;
                    require(key(SndRoundResultHud.reasonText(snapshot())).equals("hud.codpattern_snd.reason.exploded")
                                    && number("redScore") == 1 && number("blueScore") == 0,
                            "Explosion did not award red exactly one round: " + snapshot());
                    save("explosionRedWin");
                    advance(Phase.EXPLOSION_RESULT);
                }
                case EXPLOSION_RESULT -> {
                    if (phaseTicks < 6) return;
                    screenshot(mc, "explosion-result");
                    serverWork(mc, () -> { assertArenaUnchanged(); forceEnd(mc.getSingleplayerServer()); });
                    advance(Phase.RESET);
                }
                case RESET -> {
                    if (!worked() || snapshot() == null || !snapshot().phaseKey().equals("WAITING")) return;
                    evidence.put("explosionBlockSafety", "All 196 arena blocks, including the planted floor, are unchanged");
                    match = 2;
                    mc.setScreen(new ModeRoomScreen(SndAddon.GAME_TYPE, null));
                    advance(Phase.RESET_WAIT);
                }
                case RESET_WAIT -> {
                    if (phaseTicks < 10) return;
                    advance(Phase.TEAM);
                }
                case PEER_PLANT -> {
                    if (!worked() || !value("bombState").equals("PLANTED")) return;
                    require(alertsWhilePeerPlanting == 0, "Expected silence during the server's plant operation");
                    if (plantAlerts.get() == 0) return; // The audio thread starts the decoded sound asynchronously.
                    require(plantAlerts.get() == 1, "Expected exactly one defender alert after the plant completed");
                    evidence.put("defenderAlertsWhilePlanting", alertsWhilePeerPlanting);
                    evidence.put("defenderAlertsAfterPlant", plantAlerts.get());
                    require(value("bombSite").equals("B"), "Synthetic fixture did not plant B");
                    save("defenderReceivesPlantedB");
                    var server = mc.getSingleplayerServer();
                    var id = mc.player.getUUID();
                    serverWork(mc, () -> {
                        move(opponent, 10.5, 80, 5.5, 180, 0);
                        move(server.getPlayerList().getPlayer(id), 9.5, 80, 10.5, 180, 50);
                    });
                    advance(Phase.DEFUSE_POSITION);
                }
                case DEFUSE_POSITION -> {
                    if (!worked() || phaseTicks < 6 || !value("bombPrompt").equals("defuse")) return;
                    screenshot(mc, "planted-b-defender");
                    require(defuseStarts.isEmpty(), "C4 played its defuse sound before defusal began");
                    hold(true);
                    advance(Phase.DEFUSE);
                }
                case DEFUSE -> {
                    requireNoDefuseAnimation(mc);
                    if (!value("action").equals("DEFUSE") || number("actionProgress") < 20) return;
                    require(value("interacting").equals("true") && number("actionProgress") < number("actionTotal"), "Missing defuse progress");
                    if (defuseStarts.isEmpty()) return;
                    require(defuseStarts.size() == 1, "Expected a single defuse start sound");
                    var sound = defuseStarts.get(0);
                    var bomb = SndBombClientInput.position(snapshot(), "bomb");
                    require(bomb != null && bomb.distanceToSqr(sound.getX(), sound.getY(), sound.getZ()) < .000001
                                    && !sound.isRelative() && sound.getAttenuation() == SoundInstance.Attenuation.LINEAR
                                    && sound.getSound().getAttenuationDistance() == 25 && Math.abs(sound.getVolume() - .8F) < .001F,
                            "Expected the defuse sound at the planted C4 with volume 0.8 and range 25");
                    evidence.put("defuseStartAudio", Map.of("position", List.of(sound.getX(), sound.getY(), sound.getZ()),
                            "volume", sound.getVolume(), "range", sound.getSound().getAttenuationDistance(),
                            "actionProgress", number("actionProgress")));
                    requireMovementLocked(mc, "defuseActive");
                    save("clientNetworkDefuseProgress");
                    screenshot(mc, "defuse-progress");
                    advance(Phase.DEFUSED);
                }
                case DEFUSED -> {
                    requireNoDefuseAnimation(mc);
                    if (!defuseMiddleCaptured && value("action").equals("DEFUSE") && number("actionProgress") >= 60) {
                        screenshot(mc, "defuse-middle");
                        defuseMiddleCaptured = true;
                    }
                    if (beforeDefuseCompletion == null && value("action").equals("DEFUSE") && number("actionProgress") >= 80) {
                        beforeDefuseCompletion = captureView(mc);
                        evidence.put("defuseViewBeforeCompletion", beforeDefuseCompletion);
                    }
                    if (!snapshot().phaseKey().equals("ROUND_END")) return;
                    require(defuseMiddleCaptured, "Defuse finished without a middle HUD sample");
                    requireViewUnchanged(mc, beforeDefuseCompletion, "defuse completion");
                    hold(false);
                    require(key(SndRoundResultHud.reasonText(snapshot())).equals("hud.codpattern_snd.reason.defused")
                                    && number("redScore") == 0 && number("blueScore") == 1,
                            "Defuse did not award blue exactly one round: " + snapshot());
                    save("clientNetworkDefuseBlueWin");
                    advance(Phase.DEFUSE_RESULT);
                }
                case DEFUSE_RESULT -> {
                    requireNoDefuseAnimation(mc);
                    requireViewUnchanged(mc, beforeDefuseCompletion, "defuse completed tick " + phaseTicks);
                    defuseViewChecks++;
                    if (phaseTicks < 12) return;
                    evidence.put("defuseViewAfterCompletion", Map.of("before", beforeDefuseCompletion,
                            "after", captureView(mc), "checkedClientTicks", defuseViewChecks, "testTeleportAfterCompletion", false));
                    evidence.put("defusePresentationChecks", defusePresentationChecks);
                    require(plantAlerts.get() == 1, "Unexpected extra plant alert during defusal");
                    require(defuseStarts.size() == 1, "Defuse sound repeated before or at completion");
                    evidence.put("defenderPlantAlerts", plantAlerts.get());
                    requireMovementUnlocked(mc, "defuseCompleted");
                    require(SndBombFirstPerson.currentPose(0).visibility() == 0, "Successful defuse left the C4 hands visible");
                    screenshot(mc, "defuse-result");
                    serverWork(mc, () -> cleanupOpponent(mc.getSingleplayerServer(), mc.player.getUUID()));
                    advance(Phase.CLEANUP);
                }
                case CLEANUP -> {
                    if (!worked() || snapshot() == null || !snapshot().phaseKey().equals("WAITING")) return;
                    mc.setScreen(new ModeRoomScreen(SndAddon.GAME_TYPE, null));
                    advance(Phase.LEAVE);
                }
                case LEAVE -> { if (clickAction(mc, ModeRoomListRenderer.ActionType.LEAVE)) advance(Phase.CHECK_LEAVE); }
                case CHECK_LEAVE -> {
                    String context = ClientMatchState.roomContextName();
                    if (context != null && !context.isBlank()) return;
                    if (!rosterTeam(mc.player.getUUID()).isEmpty() || !teamConfirmed(mc, "")) return;
                    requireNoNativeC4(mc);
                    require(SndBombFirstPerson.currentPose(0).visibility() == 0, "Leaving the room retained the C4 animation");
                    for (String stage : List.of("PICKUP", "PLANT_PARTIAL", "PLANT_COMPLETE", "DEFUSE"))
                        require(evidence.containsKey("pending-" + stage + "Movement"), "Missing movement pre-lock evidence at " + stage);
                    evidence.put("cleanup", "Both games force-ended to WAITING; synthetic peer removed; real client left through lobby UI; both rosters empty");
                    finish(mc, null);
                }
                case DONE -> { }
            }
        } catch (Throwable error) {
            LogUtils.getLogger().error("SND_C4_CLIENT_SMOKE failed at " + phase, error);
            finish(mc, error);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void observePendingMovement(TickEvent.ClientTickEvent event) {
        if (!Boolean.getBoolean("snd.c4.smoke") || event.phase != TickEvent.Phase.END || phase == Phase.DONE) return;
        Minecraft mc = Minecraft.getInstance();
        try {
            // Production input sends PRESS at normal priority, after this probe's key intent.
            // Inspect before the next client tick can process the server acknowledgment.
            if (mc.player != null && SndBombClientInput.movementPending()) {
                requireMovementLocked(mc, "pending-" + phase);
            }
        } catch (Throwable error) {
            LogUtils.getLogger().error("SND_C4_CLIENT_SMOKE pending movement check failed at " + phase, error);
            finish(mc, error);
        }
    }

    @SubscribeEvent
    public static void peerHeartbeat(TickEvent.ServerTickEvent event) {
        if (!Boolean.getBoolean("snd.c4.smoke") || event.phase != TickEvent.Phase.END || !peerHolding || opponent == null) return;
        var map = room();
        var state = map.roomHandle().runtimeStatePort().orElseThrow().runtimeStateSnapshot(opponent);
        if (!SndBombClientInput.value(state, "action", "NONE").equals("PLANT")) {
            peerInput(SndBomb.Input.RELEASE);
            peerHolding = false;
        } else {
            // Sample while the authoritative operation is in progress, independently of client snapshot delivery.
            alertsWhilePeerPlanting = plantAlerts.get();
            if (++peerHeartbeat >= 4) {
                peerHeartbeat = 0;
                peerInput(SndBomb.Input.HOLD);
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void observePeer(TickEvent.ServerTickEvent event) {
        if (!Boolean.getBoolean("snd.c4.smoke") || event.phase != TickEvent.Phase.END || opponent == null || phase == Phase.DONE) return;
        long tick = opponent.serverLevel().getGameTime();
        if (tick % 10 != 0) return;
        var state = room().roomHandle().runtimeStatePort().orElseThrow().runtimeStateSnapshot(opponent);
        peerDiagnostics.add("tick=" + tick + " phase=" + phase + " health=" + opponent.getHealth() + " pos=" + opponent.position()
                + " mode=" + opponent.gameMode.getGameModeForPlayer() + " roomPhase=" + state.phaseKey()
                + " action=" + SndBombClientInput.value(state, "action", "") + " bomb=" + SndBombClientInput.value(state, "bombState", "")
                + " reason=" + SndBombClientInput.value(state, "roundReason", ""));
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void observePeerDeath(LivingDeathEvent event) {
        if (!Boolean.getBoolean("snd.c4.smoke") || event.getEntity() != opponent) return;
        peerDiagnostics.add("PEER DEATH source=" + event.getSource().getMsgId() + " cause=" + event.getSource().getEntity()
                + " pos=" + opponent.position() + " health=" + opponent.getHealth());
    }

    private static void prepare(MinecraftServer server, UUID id) {
        var actual = server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
        require(actual.equals(resultPath().getParent().resolve("saves").resolve(WORLD).toAbsolutePath().normalize()),
                "Refusing fixture writes outside copied bomb-ui world: " + actual);
        var player = server.getPlayerList().getPlayer(id);
        require(player != null, "Integrated local player missing");
        var map = room();
        require(map.deployment().problems(map).isEmpty(), "Cold-loaded tool deployment is invalid");
        evidence.put("coldLoadedToolDeployment", map.deployment().toString());
        evidence.put("participants", "One actual Minecraft client plus one synthetic server player; not a human multiplayer test");
        evidence.put("inputPath", "Local pickup/plant/cancel/defuse use SndBombKeys.INTERACT.setDown and production client tick -> SimpleChannel -> SndMap.bombInput");
        var rules = SndMatchRules.current();
        require(rules.firstWarmupTicks() == 300 && rules.plantTicks() == 100 && rules.defuseTicks() == 100 && rules.fuseTicks() == 400,
                "Wrong isolated probe timings " + rules);
        evidence.put("isolatedRules", rules.toString());
        var gun = GunItemBuilder.create().setId(new ResourceLocation("tacz:ak47")).setFireMode(FireMode.AUTO)
                .setAmmoCount(7).setAmmoInBarrel(true).build();
        require(IGun.getIGunOrNull(gun) != null, "TaCZ AK47 fixture could not be built");
        var data = BackpackConfigRepository.loadOrCreatePlayer(player.getUUID().toString(), ConfigPath.SERVERBACKPACK.getPath(server));
        var bag = new BackpackConfig.Backpack("C4 actual-gun render probe");
        bag.setItem_MAP("primary", new BackpackConfig.Backpack.ItemData(gun.getItem().builtInRegistryHolder().key().location().toString(),
                1, gun.getTag().toString(), null));
        data.getBackpacks_MAP().put(1, bag);
        data.setSelectedBackpack(1);
        BackpackConfigRepository.save();
        evidence.put("backpackRenderFixture", "Real TaCZ AK47 issued through backpack 1; C4 actions must suppress its hand renderer and restore it afterward");
        for (BlockPos p : BlockPos.betweenClosed(5, 79, 5, 11, 82, 11)) arenaBefore.put(p.immutable(), player.serverLevel().getBlockState(p));
        move(player, 8.5, 80, 8.5, -45, -15);
        require(player.serverLevel().getFluidState(player.blockPosition()).isEmpty()
                && player.serverLevel().noCollision(player), "Original safe landing is no longer usable");
        player.setRespawnPosition(player.serverLevel().dimension(), new BlockPos(8, 80, 8), 0, true, false);
        player.setAirSupply(player.getMaxAirSupply());
        previewOriginal = player.getInventory().getItem(0).copy();
        previewSelected = player.getInventory().selected;
        player.getInventory().setItem(0, new ItemStack(SndC4Content.C4.get()));
        player.getInventory().selected = 0;
        player.inventoryMenu.broadcastChanges();
        player.connection.send(new ClientboundSetCarriedItemPacket(0));
    }

    private static void restorePreview(MinecraftServer server, UUID id) {
        if (previewOriginal == null) return;
        var player = server.getPlayerList().getPlayer(id);
        require(player != null, "Local player missing during preview cleanup");
        player.getInventory().setItem(0, previewOriginal);
        player.getInventory().selected = previewSelected;
        player.inventoryMenu.broadcastChanges();
        player.connection.send(new ClientboundSetCarriedItemPacket(previewSelected));
        previewOriginal = null;
    }

    private static void requirePose(String action) {
        require(IGun.getIGunOrNull(Minecraft.getInstance().player.getMainHandItem()) != null,
                "C4 presentation replaced the actual backpack gun inventory");
        var pose = SndBombFirstPerson.currentPose(0);
        require(pose.phase().name().equals("ACTIVE") && pose.action().name().equals(action) && pose.visibility() > 0,
                "Missing first-person " + action + " animation: " + pose);
        evidence.put(action + "PoseAt" + number("actionProgress"), pose.toString());
    }

    private static void requireNoDefuseAnimation(Minecraft mc) {
        require(IGun.getIGunOrNull(mc.player.getMainHandItem()) != null, "Defuse replaced the ordinary AK backpack item");
        var pose = SndBombFirstPerson.currentPose(0);
        require(pose.phase().name().equals("HIDDEN") && !pose.overridesHands() && pose.visibility() == 0,
                "Defuse unexpectedly played or retained C4 hands: " + pose);
        defusePresentationChecks++;
    }

    private static View captureView(Minecraft mc) { return new View(mc.player.getYRot(), mc.player.getXRot()); }

    private static void requireViewUnchanged(Minecraft mc, View before, String stage) {
        require(before != null, "No pre-completion view recorded for " + stage);
        var after = captureView(mc);
        require(Math.abs(net.minecraft.util.Mth.wrapDegrees(after.yaw() - before.yaw())) < .01f
                        && Math.abs(after.pitch() - before.pitch()) < .01f,
                "Completion changed the player's view at " + stage + ": before=" + before + " after=" + after);
    }

    private static void requireMovementLocked(Minecraft mc, String stage) {
        var player = mc.player;
        require(SndWarmupClientActions.movementBlocked(player), "Movement was not locked at " + stage);
        Vec3 before = player.position();
        player.setDeltaMovement(.25, .25, 0);
        player.move(MoverType.SELF, new Vec3(.25, 0, 0));
        require(player.position().equals(before) && player.getDeltaMovement().equals(Vec3.ZERO),
                "Horizontal displacement reached the local player at " + stage);
        player.move(MoverType.SELF, new Vec3(0, .25, 0));
        require(player.position().equals(before), "Vertical displacement reached the local player at " + stage);
        float yaw = player.getYRot(), pitch = player.getXRot(), oldYaw = player.yRotO, oldPitch = player.xRotO;
        try {
            player.turn(10, 5);
            require(player.getYRot() != yaw && player.getXRot() != pitch,
                    "The movement lock also froze the camera at " + stage);
        } finally {
            // Preserve both current and interpolated view for the existing render captures.
            player.setYRot(yaw);
            player.setXRot(pitch);
            player.yRotO = oldYaw;
            player.xRotO = oldPitch;
        }
        evidence.put(stage + "Movement", "Movement predicate true; actual horizontal/vertical Entity.move calls changed no coordinates; velocity cleared; camera turn remained available");
    }

    private static void requireMovementUnlocked(Minecraft mc, String stage) {
        require(!SndBombClientInput.movementPending() && !SndWarmupClientActions.movementBlocked(mc.player),
                "Movement stayed locked after server acknowledgment at " + stage);
        evidence.put(stage + "Movement", "Pending PRESS and authoritative movement locks are both released");
    }

    private static void requireNoNativeC4(Minecraft mc) {
        int count = 0;
        for (var entity : mc.level.entitiesForRendering()) if (entity instanceof SndC4Entity) count++;
        require(count == 0, "Server-only C4 entity bypassed recipient-filtered snapshots");
        evidence.put("nativeC4Tracking", "No native C4 entity was sent to the actual client; scene uses recipient snapshot");
    }

    private static SndMap room() {
        return (SndMap) FPSMCore.getInstance().getMapByTypeWithName(SndAddon.GAME_TYPE, MAP).orElseThrow();
    }

    private static void readyOpponent(MinecraftServer server, UUID realId) {
        var real = server.getPlayerList().getPlayer(realId);
        require(real != null, "Local player missing before ready");
        if (opponent == null) {
            var peer = new ServerPlayer(server, real.serverLevel(), new GameProfile(UUID.randomUUID(), "SndBombPeer"));
            opponent = peer;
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
            var joined = ModeRoomInteractionService.joinRoom(peer, ROOM, "blue");
            require(joined.success(), "Synthetic opponent failed to join " + joined);
        } else {
            ModeRoomInteractionService.selectTeamInRoom(opponent, ROOM, "red");
            require(room().getMapTeams().getTeamByPlayer(opponent).map(t -> t.name).orElse("").equals("red"),
                    "Synthetic player failed to switch to red");
        }
        require(room().roomHandle().readyPort().orElseThrow().setPlayerReady(opponent, true), "Synthetic opponent cannot ready");
    }

    private static void beginPeerPlant() {
        move(opponent, 8.5, 80, 8.5, 0, 0);
        peerInput(SndBomb.Input.PRESS);
        peerInput(SndBomb.Input.RELEASE);
        var state = room().roomHandle().runtimeStatePort().orElseThrow().runtimeStateSnapshot(opponent);
        require(SndBombClientInput.value(state, "bombCarrying", "false").equals("true"), "Synthetic fixture could not pick up");
        move(opponent, 9.5, 80, 9.5, 0, 0);
        peerInput(SndBomb.Input.PRESS);
        var planting = room().roomHandle().runtimeStatePort().orElseThrow().runtimeStateSnapshot(opponent);
        require(SndBombClientInput.value(planting, "action", "NONE").equals("PLANT"), "Synthetic peer did not start a valid plant: " + planting);
        peerHeartbeat = 0;
        peerHolding = true;
    }

    private static void peerInput(SndBomb.Input input) {
        var map = room();
        map.bombInput(opponent, map.matchGeneration(), map.currentRound(), ++peerSequence, input);
    }

    private static void killClient(MinecraftServer server, UUID id) {
        var real = server.getPlayerList().getPlayer(id);
        real.setHealth(0);
        require(MinecraftForge.EVENT_BUS.post(new LivingDeathEvent(real, real.damageSources().playerAttack(opponent))),
                "Production death event did not route to round spectator transition");
    }

    private static void assertArenaUnchanged() {
        var level = opponent.serverLevel();
        for (var e : arenaBefore.entrySet()) require(level.getBlockState(e.getKey()).equals(e.getValue()),
                "Explosion modified arena block " + e.getKey());
    }

    private static void forceEnd(MinecraftServer server) {
        peerHolding = false;
        var termination = RoomTerminationService.get(server);
        var result = termination.forceEnd(server.createCommandSourceStack(), room().roomId(), termination.generation(room().roomId()));
        require(result.outcome() == ForceEndCoordinator.Outcome.COMPLETED, "Probe force-end failed " + result);
    }

    private static void cleanupOpponent(MinecraftServer server, UUID realId) {
        forceEnd(server);
        if (opponent == null) return;
        if (room().checkGameHasPlayer(opponent)) require(ModeRoomInteractionService.leaveRoom(opponent).success(), "Peer could not leave");
        online(opponent, false);
        opponent.serverLevel().removePlayerImmediately(opponent, Entity.RemovalReason.DISCARDED);
        var real = server.getPlayerList().getPlayer(realId);
        if (real != null) real.connection.send(new ClientboundPlayerInfoRemovePacket(List.of(opponent.getUUID())));
        opponent = null;
    }

    @SuppressWarnings("unchecked")
    private static void online(ServerPlayer player, boolean present) {
        try {
            for (var field : net.minecraft.server.players.PlayerList.class.getDeclaredFields()) {
                if (Map.class.isAssignableFrom(field.getType()) && field.getGenericType().getTypeName().contains("UUID")
                        && field.getGenericType().getTypeName().contains("ServerPlayer")) {
                    field.setAccessible(true);
                    var players = (Map<UUID, ServerPlayer>) field.get(player.server.getPlayerList());
                    if (present) players.put(player.getUUID(), player); else players.remove(player.getUUID());
                    return;
                }
            }
        } catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
        throw new IllegalStateException("PlayerList lookup unavailable");
    }

    private static void move(ServerPlayer player, double x, double y, double z, float yaw, float pitch) {
        player.teleportTo(player.serverLevel(), x, y, z, yaw, pitch);
        player.setDeltaMovement(0, 0, 0);
        player.setOnGround(true);
        player.fallDistance = 0;
    }

    private static void teleport(Minecraft mc, double x, double y, double z, float yaw, float pitch) {
        var server = mc.getSingleplayerServer();
        var id = mc.player.getUUID();
        serverWork(mc, () -> move(server.getPlayerList().getPlayer(id), x, y, z, yaw, pitch));
    }

    private static void serverWork(Minecraft mc, Runnable task) { work = CompletableFuture.runAsync(task, mc.getSingleplayerServer()); }
    private static boolean worked() { if (!work.isDone()) return false; work.join(); return true; }
    private static ModeRuntimeStateSnapshot snapshot() { return ClientModeRuntimeState.snapshot(ROOM).orElse(null); }
    private static String value(String key) { return snapshot() == null ? "" : SndBombClientInput.value(snapshot(), key, ""); }
    private static int number(String key) { return snapshot() == null ? 0 : SndBombClientInput.number(snapshot(), key, 0); }
    private static boolean playing() { return snapshot() != null && snapshot().phaseKey().equals("PLAYING"); }
    private static void save(String name) { evidence.put(name, snapshot().toString()); }
    private static void hold(boolean down) {
        interactHeld = down;
        SndBombKeys.INTERACT.setDown(down);
        events.add("client F=" + down + " at " + phase);
    }

    private static String rosterTeam(UUID id) {
        return ClientMatchState.teamPlayersSnapshot().entrySet().stream()
                .filter(entry -> entry.getValue().stream().anyMatch(info -> id.equals(info.uuid())))
                .map(Map.Entry::getKey).findFirst().orElse("");
    }
    private static boolean teamConfirmed(Minecraft mc, String expected) {
        if (teamWork == null) {
            var server = mc.getSingleplayerServer();
            var id = mc.player.getUUID();
            teamWork = CompletableFuture.supplyAsync(() -> room().getMapTeams().getTeamByPlayer(server.getPlayerList().getPlayer(id))
                    .map(t -> t.name).orElse(""), server);
        }
        if (!teamWork.isDone()) return false;
        String team = teamWork.join();
        teamWork = null;
        return team.equals(expected);
    }
    private static ModeRoomListRenderer.RenderResult rendered(ModeRoomScreen screen) throws Exception {
        var field = ModeRoomScreen.class.getDeclaredField("roomListRenderResult");
        field.setAccessible(true);
        return (ModeRoomListRenderer.RenderResult) field.get(screen);
    }
    private static boolean clickAction(Minecraft mc, ModeRoomListRenderer.ActionType wanted) throws Exception {
        var screen = (ModeRoomScreen) mc.screen;
        for (var hit : rendered(screen).actionHitboxes()) if (hit.enabled() && hit.roomName().equals(ROOM) && hit.type() == wanted) {
            click(screen, hit.x() + hit.width() / 2.0, hit.y() + hit.height() / 2.0);
            return true;
        }
        return false;
    }
    private static boolean clickTranslation(Screen screen, String translatedKey) {
        if (screen == null) return false;
        for (var child : screen.children()) if (child instanceof AbstractWidget w && w.active && w.visible && key(w.getMessage()).equals(translatedKey)) {
            click(screen, w.getX() + w.getWidth() / 2.0, w.getY() + w.getHeight() / 2.0);
            return true;
        }
        return false;
    }
    private static String key(Component text) { return text.getContents() instanceof TranslatableContents tr ? tr.getKey() : ""; }
    private static void click(Screen screen, double x, double y) {
        require(screen.mouseClicked(x, y, 0), "Room screen rejected click " + x + "," + y);
        screen.mouseReleased(x, y, 0);
    }
    private static void advance(Phase next) {
        events.add(phase + " -> " + next);
        LogUtils.getLogger().info("SND_C4_CLIENT_SMOKE phase={}", next);
        phase = next;
        phaseTicks = 0;
        entered = System.nanoTime();
    }
    private static Path resultPath() { return Path.of(System.getProperty("snd.smoke.result", "snd-bomb-smoke-result.json")).toAbsolutePath(); }
    private static void screenshot(Minecraft mc, String name) {
        if (Boolean.getBoolean("snd.smoke.screenshots")) Screenshot.grab(resultPath().getParent().toFile(), "snd-c4-" + name + ".png",
                mc.getMainRenderTarget(), message -> LogUtils.getLogger().info("SND_C4_CLIENT_SMOKE {}", message.getString()));
    }
    private static void finish(Minecraft mc, Throwable failure) {
        hold(false);
        if (previewOriginal != null && mc.getSingleplayerServer() != null && mc.player != null) {
            try { CompletableFuture.runAsync(() -> restorePreview(mc.getSingleplayerServer(), mc.player.getUUID()), mc.getSingleplayerServer()).get(5, java.util.concurrent.TimeUnit.SECONDS); }
            catch (Exception cleanupFailure) { if (failure == null) failure = cleanupFailure; }
        }
        if (opponent != null && mc.getSingleplayerServer() != null && mc.player != null) {
            var server = mc.getSingleplayerServer();
            var id = mc.player.getUUID();
            try { CompletableFuture.runAsync(() -> cleanupOpponent(server, id), server).get(5, java.util.concurrent.TimeUnit.SECONDS); }
            catch (Exception cleanupFailure) {
                evidence.put("cleanupError", cleanupFailure.toString());
                if (failure == null) failure = cleanupFailure;
            }
        }
        evidence.put("success", failure == null);
        evidence.put("lastPhase", phase.name());
        evidence.put("screen", screenName);
        evidence.put("events", List.copyOf(events));
        evidence.put("peerDiagnostics", List.copyOf(peerDiagnostics));
        if (failure != null) evidence.put("error", failure.toString());
        phase = Phase.DONE;
        try {
            Files.createDirectories(resultPath().getParent());
            Files.writeString(resultPath(), new GsonBuilder().setPrettyPrinting().create().toJson(evidence));
        } catch (Exception error) { LogUtils.getLogger().error("Could not save SND bomb evidence", error); }
        LogUtils.getLogger().info("SND_C4_CLIENT_SMOKE result={}", evidence);
        mc.stop();
    }
    private static void require(boolean condition, String detail) { if (!condition) throw new IllegalStateException(detail); }
}
