package com.cdp.codpattern.snd.smoke;

import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.network.match.LeaveRoomPacket;
import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.app.match.service.ModeRoomInteractionService;
import com.cdp.codpattern.client.ClientMatchState;
import com.cdp.codpattern.client.ClientModeRuntimeState;
import com.cdp.codpattern.compat.tacz.TaczGatewayProvider;
import com.cdp.codpattern.config.backpack.BackpackConfig;
import com.cdp.codpattern.config.backpack.BackpackConfigRepository;
import com.cdp.codpattern.config.path.ConfigPath;
import com.cdp.codpattern.core.throwable.ThrowableInventoryService;
import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.client.SndBombClientInput;
import com.cdp.codpattern.snd.client.SndSpectatorClient;
import com.cdp.codpattern.snd.hud.SndKillFeedHud;
import com.cdp.codpattern.snd.hud.SndRoundResultHud;
import com.cdp.codpattern.snd.room.SndBomb;
import com.cdp.codpattern.snd.room.SndMap;
import com.google.gson.GsonBuilder;
import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.tacz.guns.api.item.IGun;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.*;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.RelativeMovement;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.sound.PlaySoundSourceEvent;
import net.minecraftforge.client.gui.LoadingErrorScreen;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

/** Drives one deployed room through the same network, kit, death and rendering paths as normal play. */
@Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SndHudProbe {
    private static final String WORLD = "snd-smoke";
    private static final String ROOM = RoomId.of(SndAddon.GAME_TYPE, "snd-ui-smoke").encode();
    private static final String OWN_TEAM = System.getProperty("snd.hud.team", "red");
    private static final String ENEMY_TEAM = OWN_TEAM.equals("red") ? "blue" : "red";
    private static final boolean SMALL_GUN = Boolean.getBoolean("snd.hud.smallGunCard");
    private static final boolean STOCK_GUN = Boolean.getBoolean("snd.hud.stockGun");
    private static final boolean ROUND_SUMMARY = Boolean.getBoolean("snd.hud.roundSummary");
    private static final boolean FINAL_RESULT = Boolean.getBoolean("snd.hud.finalResult");
    private static final boolean BOMB_SPECTATOR = Boolean.getBoolean("snd.hud.bombSpectator");
    private static final boolean OPENING = Boolean.getBoolean("snd.hud.opening");
    private static final boolean COMBAT = Boolean.getBoolean("snd.hud.combat");
    private static final SmokeStartVote startVote = new SmokeStartVote();
    private static final OpeningClientProbe opening = new OpeningClientProbe();
    private static final FinalResultClientProbe finalResult = new FinalResultClientProbe();
    private static final Map<String, Object> evidence = new LinkedHashMap<>();
    private static final List<ServerPlayer> peers = new ArrayList<>();
    private enum Phase { TITLE, WORLD, LOBBY_COVER, START_VOTE, OPENING_FLOW, COMBAT_CHECK, KIT, LIVE, FIRST_KILL, SETTLED, NARROW, SECONDARY, RESULT, SECOND_ROUND,
        DEATH, FOLLOW, THIRD_ROUND, PLANTING, PLANTED, NO_ATTACKERS, SUMMARY_PLAY, SUMMARY_BLACKOUT, SUMMARY_RESULT, FINAL_RESULT, BOMB_SPECTATOR, EXIT, DONE }
    private static volatile Phase phase = Phase.TITLE;
    private static volatile Map<String, Object> serverView = Map.of();
    private static long entered = System.nanoTime();
    private static int ticks;
    private static int narrowFrames;
    private static Viewport lastNarrow;
    private static int followedFrames;
    private static int liveStockPosts;
    private static int followStockPosts;
    private static int unobscuredGunFrames;
    private static int firstKillFrames;
    private static boolean firstKillTick;
    private static long pulseCapturedAt;
    private static int warmupFrames;
    private static final int PLANTED_PULSE_FRAMES = 20;
    private static final List<Double> plantedPulseTicks = new ArrayList<>();
    private static int initialScale;
    private static int summaryRound = 1;
    private static final List<Integer> summarySeconds = new ArrayList<>();
    private static long summaryBlackFrameTime;
    private static int animationFrames;
    private static long animationStarted, lastAnimationFrame;
    private static boolean animationComplete;
    private record StartedTone(String asset, boolean playing, boolean relative, SoundInstance.Attenuation attenuation,
                               SoundSource source, float volume, float pitch) {}
    private static final List<StartedTone> deathTones = new CopyOnWriteArrayList<>();
    private static ServerPlayer planter;
    private static long plantSequence;
    private static UUID realId;
    private static CompletableFuture<Void> pending;
    private record Viewport(int framebufferWidth, int framebufferHeight, int windowWidth, int windowHeight,
                            double guiScale, int guiWidth, int guiHeight) {
        static Viewport read(Minecraft mc) {
            var window = mc.getWindow();
            return new Viewport(window.getWidth(), window.getHeight(), window.getScreenWidth(), window.getScreenHeight(),
                    window.getGuiScale(), window.getGuiScaledWidth(), window.getGuiScaledHeight());
        }
        Map<String, Object> dimensions() {
            return Map.of("framebuffer", List.of(framebufferWidth, framebufferHeight), "window", List.of(windowWidth, windowHeight),
                    "gui", List.of(guiWidth, guiHeight), "guiScale", guiScale);
        }
    }

    private SndHudProbe() { }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void tick(TickEvent.ClientTickEvent event) {
        if (!Boolean.getBoolean("snd.hud.smoke") || event.phase != TickEvent.Phase.END || phase == Phase.DONE) return;
        Minecraft mc = Minecraft.getInstance();
        try {
            if ((COMBAT || FINAL_RESULT || ROUND_SUMMARY) && mc.player != null && mc.screen instanceof PauseScreen)
                mc.setScreen(null);
            ticks++;
            int timeout = phase.ordinal() <= Phase.WORLD.ordinal() ? 210 :
                    phase == Phase.OPENING_FLOW || phase == Phase.COMBAT_CHECK || phase == Phase.FINAL_RESULT
                            || phase == Phase.BOMB_SPECTATOR ? 90 : 40;
            check(System.nanoTime() - entered < TimeUnit.SECONDS.toNanos(timeout),
                    "Timed out at " + phase + " phase=" + roomPhase() + " score=" + score()
                            + " counts=" + (mc.player == null ? "-" : counts(mc.player)) + " target=" + value("equipmentTarget"));
            if (pending != null) {
                if (!pending.isDone()) return;
                pending.join();
                pending = null;
            }
            if (mc.getOverlay() != null) return;
            check(!(mc.screen instanceof LoadingErrorScreen), "Forge mod loading failed");
            mc.options.pauseOnLostFocus = false;
            mc.options.hideGui = false;
            switch (phase) {
                case TITLE -> {
                    if (mc.screen instanceof AccessibilityOnboardingScreen onboarding) onboarding.onClose();
                    else if (mc.screen instanceof TitleScreen) {
                        if (ROUND_SUMMARY) {
                            mc.options.getSoundSourceOptionInstance(SoundSource.MASTER).set(1D);
                            mc.options.getSoundSourceOptionInstance(SoundSource.PLAYERS).set(1D);
                        }
                        initialScale = mc.options.guiScale().get();
                        setScale(mc, 2);
                        next(Phase.WORLD);
                        mc.createWorldOpenFlows().loadLevel(mc.screen, WORLD);
                    }
                }
                case WORLD -> {
                    if (mc.screen instanceof BackupConfirmScreen) click(mc.screen, "selectWorld.backupJoinSkipButton");
                    else if (mc.screen instanceof ConfirmScreen) click(mc.screen, "gui.proceed");
                    else if (mc.player != null && mc.level != null && mc.getSingleplayerServer() != null
                            && !(mc.screen instanceof ReceivingLevelScreen)) {
                        mc.setScreen(null);
                        check(ModList.get().isLoaded("lrtactical"), "Install LR Tactical in this isolated smoke world");
                        realId = mc.player.getUUID();
                        if (ROUND_SUMMARY) {
                            mc.setScreen(new SndLobbyCoverProbe());
                            next(Phase.LOBBY_COVER);
                        } else {
                            server(mc, () -> setup(mc.getSingleplayerServer()));
                            next(Phase.START_VOTE);
                        }
                    }
                }
                case LOBBY_COVER -> {
                    if (!(mc.screen instanceof SndLobbyCoverProbe lobby) || !lobby.coverRendered()) return;
                    evidence.put("lobbyCover", lobby.evidence(mc));
                    capture(mc, "lobby-cover");
                    lobby.onClose();
                    server(mc, () -> setup(mc.getSingleplayerServer()));
                    next(Phase.START_VOTE);
                }
                case START_VOTE -> {
                    if (startVote.poll(mc, room(), peers, true, name -> capture(mc, name))) {
                        evidence.put("voteParticipants", peers.size() + 1);
                        next(COMBAT ? Phase.COMBAT_CHECK : OPENING ? Phase.OPENING_FLOW : FINAL_RESULT ? Phase.FINAL_RESULT
                                : BOMB_SPECTATOR ? Phase.BOMB_SPECTATOR : ROUND_SUMMARY ? Phase.SUMMARY_PLAY : Phase.KIT);
                    }
                }
                case BOMB_SPECTATOR -> {
                    if (BombSpectatorClientProbe.tick(mc, peers, evidence)) leave();
                }
                case FINAL_RESULT -> {
                    if (finalResult.tick(mc, room(), peers, evidence)) leave();
                }
                case OPENING_FLOW -> {
                    if (opening.tick(mc, room(), peers, name -> capture(mc, name), evidence)) leave();
                }
                case KIT -> {
                    // The copied world may have saved the sidearm slot from a previous HUD run.
                    if (mc.player.getInventory().selected != 0) {
                        mc.player.getInventory().selected = 0;
                        mc.player.connection.send(new ServerboundSetCarriedItemPacket(0));
                    }
                    if (!roomPhase().equals("PLAYING") || !value("alive").equals("true")
                            || !gunId(mc.player).equals("tacz:ak47") || !counts(mc.player).equals(List.of(2, 3))) return;
                    check(score().equals("0:0"), "Initial score");
                    server(mc, () -> {
                        move(real(mc), 6.5, 6.5, 0);
                        real(mc).setHealth(14);
                        move(peers.get(0), 10.5, 8.5, -45);
                        move(peers.get(1), 7.5, 9.5, 170);
                        move(peers.get(2), 9.5, 10.5, 170);
                        if (STOCK_GUN) {
                            // A different magazine and reserve make the observed player's HUD identifiable.
                            var stack = peers.get(0).getMainHandItem();
                            IGun.getIGunOrNull(stack).setCurrentAmmoCount(stack, 11);
                            var gateway = TaczGatewayProvider.gateway();
                            gateway.setReserveAmmo(stack, 73, gateway.resolveMaxReserveAmmo(stack));
                        }
                    });
                    next(Phase.LIVE);
                }
                case LIVE -> {
                    if (ticks < 12) return;
                    if ((SMALL_GUN || STOCK_GUN) && unobscuredGunFrames < 3) return;
                    if (!(mc.level.getEntity(peers.get(0).getId()) instanceof Player mate)
                            || !gunId(mate).equals("tacz:m4a1")) return;
                    recordRemaining("openingIcons", 2, 2);
                    evidence.put("trackedTeammateGunBeforeDeath", hand(mate));
                    check(mc.player.getHealth() < mc.player.getMaxHealth(), "Expected a partially filled live health HUD");
                    evidence.put("localKit", Map.of("gun", gunId(mc.player), "health", mc.player.getHealth(), "slotCounts", counts(mc.player)));
                    if (STOCK_GUN) {
                        if (liveStockPosts < 3) return;
                        Viewport viewport = Viewport.read(mc);
                        check(viewport.framebufferWidth() == 640 && viewport.framebufferHeight() == 480
                                && viewport.guiWidth() == 320 && viewport.guiHeight() == 240 && viewport.guiScale() == 2,
                                "Expected a real 640x480 framebuffer at GUI scale 2: " + viewport);
                        evidence.put("stockOwner", Map.of("viewport", viewport.dimensions(), "hand", hand(mc.player),
                                "stockOverlayFrames", liveStockPosts, "unobscuredFrames", unobscuredGunFrames,
                                "slotCounts", counts(mc.player)));
                        capture(mc, "stock-live");
                        server(mc, () -> eliminate(real(mc), peers.get(1)));
                        next(Phase.DEATH);
                        return;
                    }
                    if (SMALL_GUN) {
                        Viewport viewport = Viewport.read(mc);
                        check(viewport.framebufferWidth() == 854 && viewport.framebufferHeight() == 480
                                && viewport.guiWidth() == 427 && viewport.guiHeight() == 240 && viewport.guiScale() == 2,
                                "Expected a real 854x480 framebuffer at GUI scale 2: " + viewport);
                        evidence.put("smallGunCard", Map.of("viewport", viewport.dimensions(), "hand", hand(mc.player),
                                "unobscuredFrames", unobscuredGunFrames));
                        capture(mc, "small-gun-card");
                        leave();
                        return;
                    }
                    capture(mc, "live-0-0");
                    server(mc, () -> {
                        // Exercise the actual owner inventory sync packet after a slot count changes.
                        var reduced = ThrowableInventoryService.getDisplayStack(real(mc), 0).copyWithCount(1);
                        ThrowableInventoryService.seedThrowableSlot(real(mc), 0, reduced);
                        ThrowableInventoryService.sync(real(mc));
                        eliminate(peers.get(1), real(mc));
                        eliminate(peers.get(1), real(mc)); // duplicate death notification must not duplicate the feed
                    });
                    next(Phase.FIRST_KILL);
                }
                case FIRST_KILL -> {
                    firstKillTick = value(ENEMY_TEAM + "Alive").equals("1");
                    if (pulseCapturedAt == 0 || !counts(mc.player).equals(List.of(1, 3))) return;
                    check(roomPhase().equals("PLAYING") && score().equals("0:0"), "A single elimination incorrectly scored a round");
                    recordRemaining("eliminationPulse", 2, 1);
                    var entries = SndKillFeedHud.entries(snapshot());
                    check(entries.size() == 1 && entries.get(0).killerName().equals(mc.player.getScoreboardName())
                            && entries.get(0).victimName().equals("HudEnemyA")
                            && IGun.getIGunOrNull(entries.get(0).weaponStack()) != null, "Expected exactly one genuine gun kill in this room");
                    evidence.put("singleElimination", Map.of("score", score(), "feedRows", entries.size(), "victim", entries.get(0).victimName(),
                            "slotCounts", counts(mc.player)));
                    next(Phase.SETTLED);
                }
                case SETTLED -> {
                    // Keep the camera and GUI scale unchanged for a direct comparison with the pulse.
                    if (System.nanoTime() - pulseCapturedAt < TimeUnit.MILLISECONDS.toNanos(1400) || ticks < 25) return;
                    recordRemaining("settledIcons", 2, 1);
                    capture(mc, "remaining-2v1-icons");
                    narrowFrames = 0;
                    lastNarrow = null;
                    next(Phase.NARROW);
                }
                case NARROW -> {
                    Viewport current = Viewport.read(mc);
                    if (narrowFrames < 3 || !current.equals(lastNarrow)) return;
                    check(current.guiWidth() >= 320 && current.guiWidth() <= 430, "Narrow layout not exercised: " + current);
                    evidence.put("narrowViewport", List.of(current.guiWidth(), current.guiHeight()));
                    evidence.put("narrowRender", Map.of("viewport", current.dimensions(), "stableRenderedFrames", narrowFrames));
                    capture(mc, "narrow-feed-and-equipment");
                    setScale(mc, 2);
                    mc.player.getInventory().selected = 1;
                    mc.player.connection.send(new ServerboundSetCarriedItemPacket(1));
                    server(mc, () -> {
                        ThrowableInventoryService.seedThrowableSlot(real(mc), 0, ItemStack.EMPTY);
                        ThrowableInventoryService.sync(real(mc));
                    });
                    next(Phase.SECONDARY);
                }
                case SECONDARY -> {
                    if (ticks < 8 || !gunId(mc.player).equals("tacz:deagle") || !counts(mc.player).equals(List.of(0, 3))) return;
                    evidence.put("changedWeaponAndCount", Map.of("gun", gunId(mc.player), "slotCounts", counts(mc.player)));
                    capture(mc, "secondary-empty-throwable");
                    server(mc, () -> eliminate(peers.get(2), null));
                    next(Phase.RESULT);
                }
                case RESULT -> {
                    if (ticks < 10 || !roomPhase().equals("ROUND_END") || !score().equals(ownRoundWin())) return;
                    var entries = SndKillFeedHud.entries(snapshot());
                    check(entries.stream().anyMatch(row -> row.blunder() && row.killerName().equals("HudEnemyB")),
                            "The round-ending environmental death lost its broadcast");
                    evidence.put("roundWin", Map.of("score", score(), "round", value("round"), "blunder", "HudEnemyB"));
                    capture(mc, "round-won");
                    next(Phase.SECOND_ROUND);
                }
                case SECOND_ROUND -> {
                    if (roomPhase().equals("WARMUP") && value("round").equals("2") && ++warmupFrames == 4)
                        capture(mc, "warmup-after-one-win");
                    if (!roomPhase().equals("PLAYING") || !value("round").equals("2") || ticks < 8) return;
                    check(warmupFrames >= 4, "Missed next-round warmup HUD");
                    check(SndKillFeedHud.entries(snapshot()).isEmpty(), "The new round inherited an old kill feed");
                    recordRemaining("nextRoundReset", 2, 2);
                    server(mc, () -> eliminate(real(mc), peers.get(1)));
                    next(Phase.DEATH);
                }
                case DEATH -> {
                    if (ticks < 8 || !SndSpectatorClient.controlled() || !SndSpectatorClient.hidesHud()) return;
                    capture(mc, "death-killer-only");
                    next(Phase.FOLLOW);
                }
                case FOLLOW -> {
                    if (STOCK_GUN && unobscuredGunFrames < 3) return;
                    if (followedFrames < 4 || SndSpectatorClient.hidesHud() || !(mc.getCameraEntity() instanceof Player target)
                            || !target.getUUID().equals(peers.get(0).getUUID()) || !gunId(target).equals("tacz:m4a1")
                            || !value("equipmentTarget").equals(target.getUUID().toString())) return;
                    check(value("throwable0Count").equals("4") && value("throwable1Count").equals("1"),
                            "Expected followed teammate's two dedicated throwable slots");
                    check(score().equals(STOCK_GUN ? "0:0" : ownRoundWin()), "Spectator lost the round wins");
                    recordRemaining("followIcons", 1, 2);
                    check(hand(target).equals(serverView.get("teammateHand")),
                            "Tracked teammate gun ID, magazine, reserve or fire mode differs from the server");
                    evidence.put("followServerView", serverView);
                    evidence.put("followClientView", clientView(mc));
                    evidence.put("teammateKit", Map.of("target", target.getUUID(), "gun", gunId(target),
                            "slotCounts", List.of(value("throwable0Count"), value("throwable1Count")), "score", score()));
                    if (STOCK_GUN) {
                        var weapon = hand(target);
                        check(weapon.get("magazine").equals(11) && weapon.get("reserve").equals(73),
                                "Missing tracked teammate's distinct 11/73 ammunition");
                        check(followStockPosts == 0, "TaCZ painted the local gun over the spectator HUD");
                        evidence.put("stockFollow", Map.of("hand", weapon, "stockOverlayFrames", followStockPosts,
                                "firstPersonFrames", followedFrames, "unobscuredFrames", unobscuredGunFrames,
                                "slotCounts", List.of(value("throwable0Count"), value("throwable1Count"))));
                        capture(mc, "stock-follow");
                        leave();
                        return;
                    }
                    capture(mc, "follow-teammate-equipment");
                    if (OWN_TEAM.equals("blue")) {
                        server(mc, () -> eliminate(peers.get(0), peers.get(1)));
                        next(Phase.THIRD_ROUND);
                    } else leave();
                }
                case THIRD_ROUND -> {
                    if (!roomPhase().equals("PLAYING") || !value("round").equals("3") || !value("alive").equals("true")
                            || SndSpectatorClient.controlled()) return;
                    check(value("role").equals("defend"), "Expected to observe the planted bomb as a living defender");
                    server(mc, () -> {
                        // This deployed arena has one spawn per team. Give each waiting player
                        // a separate, safe position before holding the five-second plant.
                        move(real(mc), 6.5, 6.5, 0);
                        move(peers.get(0), 10.5, 8.5, 0);
                        move(peers.get(2), 6.5, 8.5, 0);
                        beginPlant(peers.get(1));
                    });
                    next(Phase.PLANTING);
                }
                case PLANTING -> {
                    if (value("bombState").equals("PLANTED")) next(Phase.PLANTED);
                }
                case PLANTED -> {
                    if (plantedPulseTicks.size() < PLANTED_PULSE_FRAMES) return;
                    check(value("bombState").equals("PLANTED"), "Bomb expired during C4 pulse sampling");
                    evidence.put("plantedPulseTicks", List.copyOf(plantedPulseTicks));
                    recordRemaining("plantedIcons", 2, 2);
                    capture(mc, "planted-2v2");
                    server(mc, () -> {
                        eliminate(peers.get(0), peers.get(1));
                        eliminate(peers.get(1), real(mc));
                        eliminate(peers.get(2), real(mc));
                    });
                    next(Phase.NO_ATTACKERS);
                }
                case NO_ATTACKERS -> {
                    if (ticks < 32 || System.nanoTime() - entered < TimeUnit.MILLISECONDS.toNanos(1600)) return;
                    check(roomPhase().equals("PLAYING") && value("bombState").equals("PLANTED")
                            && SndBombClientInput.number(snapshot(), "fuseRemaining", 0) > 0, "Wiped attackers interrupted the planted bomb");
                    recordRemaining("plantedWithoutAttackers", 1, 0);
                    capture(mc, "planted-no-attackers");
                    leave();
                }
                case SUMMARY_PLAY -> {
                    if (!roomPhase().equals("PLAYING") || !value("round").equals(Integer.toString(summaryRound))
                            || !value("alive").equals("true") || SndSpectatorClient.controlled()) return;
                    if (summaryRound == 4) {
                        check(value("attackers").equals("blue") && !value("role").equals(evidence.get("openingRole")),
                                "Round four did not switch sides as announced");
                        evidence.put("round4Role", value("role"));
                        leave();
                        return;
                    }
                    if (summaryRound == 1) evidence.put("openingRole", value("role"));
                    if (summaryRound == 3 && animationFrames == 0) return; // Keep a real combat frame before the result.
                    deathTones.clear();
                    server(mc, () -> {
                        if (summaryRound == 2) {
                            eliminate(real(mc), peers.get(1));
                        } else {
                            if (summaryRound == 1) {
                                var enemy = peers.get(1);
                                boolean hit = enemy.hurt(enemy.damageSources().playerAttack(real(mc)), 100F);
                                check(hit && enemy.isSpectator() && !room().isAliveParticipant(enemy.getUUID()),
                                        "Lethal enemy damage did not eliminate its target through the room");
                                evidence.put("lethalEnemyHit", true);
                            } else eliminate(peers.get(1), real(mc));
                            if (summaryRound == 1) eliminate(peers.get(1), real(mc)); // Duplicate death must be silent.
                            eliminate(peers.get(2), null); // The cue belongs to every listener, irrespective of the killer.
                        }
                    });
                    summarySeconds.clear();
                    next(summaryRound == 2 ? Phase.SUMMARY_BLACKOUT : Phase.SUMMARY_RESULT);
                }
                case SUMMARY_RESULT -> {
                    // Capture from completed frames below. The referee alone ends the result and starts the next round.
                    if (!value("round").equals(Integer.toString(summaryRound + 1))) return;
                    check(summarySeconds.equals(List.of(3, 2, 1)), "Unexpected result countdown in round "
                            + summaryRound + ": " + summarySeconds);
                    var tones = List.copyOf(deathTones);
                    var pitches = tones.stream().map(StartedTone::pitch).toList();
                    var expected = summaryRound == 2 ? List.of(0.75F) : List.of(1.5F, 1.5F);
                    evidence.put("round" + summaryRound + "DeathPitches", pitches);
                    evidence.put("round" + summaryRound + "DeathAudio", tones);
                    float masterVolume = mc.options.getSoundSourceVolume(SoundSource.MASTER);
                    float playersVolume = mc.options.getSoundSourceVolume(SoundSource.PLAYERS);
                    evidence.put("audioSliders", Map.of("master", masterVolume, "players", playersVolume));
                    check(masterVolume > 0 && playersVolume > 0, "Death cue audio is muted");
                    check(pitches.equals(expected), "Round " + summaryRound + " death tones: expected " + expected + ", got " + pitches);
                    for (var tone : tones) {
                        check(tone.playing() && tone.relative() && tone.attenuation() == SoundInstance.Attenuation.NONE
                                        && tone.source() == SoundSource.PLAYERS && tone.volume() == 1F
                                        && tone.asset().equals("minecraft:sounds/note/pling.ogg"),
                                "Expected decoded player cue playing at full volume without distance attenuation: " + tone);
                    }
                    evidence.put("round" + summaryRound + "Countdown", List.copyOf(summarySeconds));
                    summaryRound++;
                    next(Phase.SUMMARY_PLAY);
                }
                case EXIT -> {
                    if (ticks < 12 || ROOM.equals(ClientMatchState.roomContextName()) || SndSpectatorClient.controlled()) return;
                    capture(mc, "after-exit");
                    evidence.put("exited", true);
                    finish(mc, null);
                }
                default -> { }
            }
        } catch (Throwable error) { finish(mc, error); }
    }

    @SubscribeEvent
    public static void stockGunDrawn(RenderGuiOverlayEvent.Post event) {
        if (!STOCK_GUN || !event.getOverlay().id().toString().equals("tacz:tac_gun_hud_overlay")) return;
        if (phase == Phase.LIVE) liveStockPosts++;
        if (phase == Phase.FOLLOW && !SndSpectatorClient.hidesHud()) followStockPosts++;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void deathToneStarted(PlaySoundSourceEvent event) {
        if (!ROUND_SUMMARY || (phase != Phase.SUMMARY_BLACKOUT && phase != Phase.SUMMARY_RESULT)) return;
        SoundInstance sound = event.getSound();
        if (!sound.getLocation().toString().equals("minecraft:block.note_block.pling")) return;
        // Opening uses the same instrument at pitch 1, volume 0.9 and a world position.
        if (!sound.isRelative() && sound.getPitch() == 1F && sound.getVolume() == 0.9F) return;
        // This callback runs on the audio thread just after the decoded buffer is bound and Channel.play() is called.
        deathTones.add(new StartedTone(sound.getSound().getPath().toString(), event.getChannel().playing(),
                sound.isRelative(), sound.getAttenuation(), sound.getSource(), sound.getVolume(), sound.getPitch()));
    }

    @SubscribeEvent
    public static void rendered(TickEvent.RenderTickEvent event) {
        if (phase == Phase.BOMB_SPECTATOR && event.phase == TickEvent.Phase.END) {
            var mc = Minecraft.getInstance();
            try { BombSpectatorClientProbe.frame(mc, evidence); }
            catch (Exception error) { finish(mc, error); }
            return;
        }
        if (phase == Phase.FINAL_RESULT && event.phase == TickEvent.Phase.END) {
            var mc = Minecraft.getInstance();
            try { finalResult.frame(mc, peers, evidence); }
            catch (Exception error) { finish(mc, error); }
            return;
        }
        if (phase == Phase.PLANTED && event.phase == TickEvent.Phase.END && ticks >= 8
                && plantedPulseTicks.size() < PLANTED_PULSE_FRAMES) {
            var mc = Minecraft.getInstance();
            if (mc.screen == null && mc.getOverlay() == null && value("bombState").equals("PLANTED")) {
                double frameTick = mc.level.getGameTime() + (double)event.renderTickTime;
                int frame = plantedPulseTicks.size();
                if (frame == 0 || frameTick >= plantedPulseTicks.get(frame - 1) + 3.5) {
                    capture(mc, "planted-pulse-%02d".formatted(frame));
                    plantedPulseTicks.add(frameTick);
                }
            }
        }
        if (phase == Phase.OPENING_FLOW && event.phase == TickEvent.Phase.END) {
            var mc = Minecraft.getInstance();
            try { opening.frame(mc, name -> capture(mc, name), evidence); }
            catch (Throwable failure) { finish(mc, failure); }
        }
        if (ROUND_SUMMARY && event.phase == TickEvent.Phase.END && !animationComplete && summaryRound >= 3) {
            var mc = Minecraft.getInstance();
            if (mc.screen == null && mc.getOverlay() == null) {
                try { captureSummaryAnimation(mc); } catch (Exception error) { finish(mc, error); return; }
            }
        }
        if (phase == Phase.SUMMARY_BLACKOUT && event.phase == TickEvent.Phase.END) {
            var mc = Minecraft.getInstance();
            if (mc.screen != null || mc.getOverlay() != null || !roomPhase().equals("PLAYING")
                    || !SndSpectatorClient.hidesHud() || pending != null) return;
            try {
                var blackFrame = SndSpectatorClient.class.getDeclaredField("blackFrameRendered");
                blackFrame.setAccessible(true);
                if (!blackFrame.getBoolean(null)) return;
                check(deathTones.isEmpty(), "The local player's own death played a death tone");
                evidence.put("selfDeathToneCount", deathTones.size());
                recordSummaryScene(mc, "r2-before-result-black", false);
                summaryBlackFrameTime = System.nanoTime();
                // End the round only after an opaque death frame, before its next client tick can request FOLLOW.
                server(mc, () -> eliminate(peers.get(0), peers.get(1)));
                next(Phase.SUMMARY_RESULT);
            } catch (Throwable error) { finish(mc, error); }
            return;
        }
        if (phase == Phase.SUMMARY_RESULT && event.phase == TickEvent.Phase.END) {
            var mc = Minecraft.getInstance();
            if (mc.screen != null || mc.getOverlay() != null || !roomPhase().equals("ROUND_END")
                    || !value("round").equals(Integer.toString(summaryRound))) return;
            try {
                boolean won = summaryRound != 2;
                check(value("team").equals(OWN_TEAM) && value("roundWinner").equals(won ? OWN_TEAM : ENEMY_TEAM),
                        "Wrong viewer or winner for round " + summaryRound);
                check(value("switchSidesNextRound").equals(Boolean.toString(summaryRound == 3)), "Wrong side-switch notice");
                check(value("alive").equals(Boolean.toString(won)), "Expected to be eliminated only for the losing result");
                int seconds = (snapshot().remainingTimeTicks() + 19) / 20;
                if (!summarySeconds.contains(seconds)) {
                    String reason = checkResultReason(snapshot(), value("roundWinner").equals("red")
                            ? "defenders_eliminated" : "attackers_eliminated");
                    evidence.put("round" + summaryRound + "Reason", reason);
                    String name = "result-r" + summaryRound + (won ? "-won-" : "-lost-dead-") + seconds;
                    if (won) {
                        capture(mc, name);
                    } else {
                        check(summaryBlackFrameTime != 0, "Missing pre-result blackout");
                        if (summarySeconds.isEmpty()) evidence.put("blackToFirstResultMs",
                                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - summaryBlackFrameTime));
                        recordSummaryScene(mc, name, true);
                    }
                    summarySeconds.add(seconds);
                }
            } catch (Throwable error) { finish(mc, error); }
            return;
        }
        // At these window sizes even a short system message paints over the right-hand HUD.
        if (((SMALL_GUN || STOCK_GUN) && phase == Phase.LIVE) || (STOCK_GUN && phase == Phase.FOLLOW)) {
            var mc = Minecraft.getInstance();
            if (mc.screen != null || mc.getOverlay() != null || SndSpectatorClient.hidesHud()) unobscuredGunFrames = 0;
            else if (event.phase == TickEvent.Phase.START) mc.gui.getChat().clearMessages(false);
            else unobscuredGunFrames++;
        }
        if (phase == Phase.FIRST_KILL && firstKillTick && event.phase == TickEvent.Phase.END && pulseCapturedAt == 0) {
            var mc = Minecraft.getInstance();
            if (mc.screen == null && mc.getOverlay() == null && ++firstKillFrames == 2) {
                capture(mc, "remaining-2v1-pulse");
                pulseCapturedAt = System.nanoTime();
            }
        }
        if (phase == Phase.NARROW) {
            Minecraft mc = Minecraft.getInstance();
            if (event.phase == TickEvent.Phase.START) {
                // Test the actual scaled viewport independently of the OS window chrome. A window shorter
                // than 720 px makes vanilla reject option scale 3 even when its width is near 1280 px.
                var window = mc.getWindow();
                double scale = Math.max(1, Math.ceil(window.getWidth() / 430.0));
                if (Math.ceil(window.getWidth() / scale) < 320) scale = window.getWidth() / 427.0;
                window.setGuiScale(scale);
            } else {
                Viewport frame = Viewport.read(mc);
                if (mc.screen == null && mc.getOverlay() == null && frame.guiWidth() >= 320 && frame.guiWidth() <= 430)
                    narrowFrames = frame.equals(lastNarrow) ? narrowFrames + 1 : 1;
                else narrowFrames = 0;
                lastNarrow = frame;
            }
            return;
        }
        if (phase != Phase.FOLLOW || event.phase != TickEvent.Phase.END || SndSpectatorClient.hidesHud()) return;
        var mc = Minecraft.getInstance();
        var camera = mc.gameRenderer.getMainCamera();
        if (mc.player != null && mc.getCameraEntity() != mc.player && camera.isInitialized()
                && camera.getEntity() == mc.getCameraEntity() && !camera.isDetached()) followedFrames++;
    }

    @SubscribeEvent
    public static void syntheticPlayerTick(TickEvent.ServerTickEvent event) {
        if (!Boolean.getBoolean("snd.hud.smoke") || event.phase != TickEvent.Phase.END || phase == Phase.DONE || peers.isEmpty()) return;
        // These synthetic players have no network manager. Vanilla's real connection tick calls doTick(),
        // which detects equipment changes and broadcasts them to tracking clients using vanilla packets.
        for (ServerPlayer p : peers) if (!p.isRemoved()) p.doTick();
        if (planter != null) {
            if (!room().isBombInteracting(planter.getUUID())) {
                plantInput(SndBomb.Input.RELEASE);
                planter = null;
            } else if (planter.server.getTickCount() % 4 == 0) plantInput(SndBomb.Input.HOLD);
        }
        var real = peers.get(0).server.getPlayerList().getPlayer(realId);
        if (real == null) return;
        var details = new LinkedHashMap<String, Object>();
        var mate = peers.get(0);
        details.put("serverTick", real.server.getTickCount());
        details.put("teammateId", mate.getId());
        details.put("teammateUuid", mate.getUUID().toString());
        details.put("teammateSlot", mate.getInventory().selected);
        details.put("teammateHand", hand(mate));
        details.put("teammatePrimary", gunId(mate.getInventory().getItem(0)));
        details.put("teammateThrowables", counts(mate));
        details.put("serverCamera", real.getCamera().getUUID().toString());
        details.put("serverSpectatorSession", room().spectatorState(real).map(Object::toString).orElse("none"));
        serverView = Map.copyOf(details);
    }

    private static Map<String, Object> clientView(Minecraft mc) {
        var details = new LinkedHashMap<String, Object>();
        details.put("controlled", SndSpectatorClient.controlled());
        details.put("hudHidden", SndSpectatorClient.hidesHud());
        var camera = mc.getCameraEntity();
        details.put("camera", camera == null ? "none" : camera.getUUID().toString());
        if (camera instanceof Player p) details.put("cameraHand", hand(p));
        if (mc.level != null && !peers.isEmpty() && mc.level.getEntity(peers.get(0).getId()) instanceof Player p) {
            details.put("trackedTeammate", p.getUUID().toString());
            details.put("trackedHand", hand(p));
        }
        details.put("snapshotTarget", value("equipmentTarget"));
        details.put("snapshotSlots", List.of(value("throwable0Count"), value("throwable1Count")));
        return details;
    }

    private static Map<String, Object> hand(Player p) {
        var stack = p.getMainHandItem();
        var gun = IGun.getIGunOrNull(stack);
        return gun == null ? Map.of("gun", "", "stack", stack.toString())
                : Map.of("gun", gunId(stack), "magazine", gun.getCurrentAmmoCount(stack),
                "reserve", TaczGatewayProvider.gateway().resolveReserveAmmo(stack), "mode", String.valueOf(gun.getFireMode(stack)));
    }

    private static void setup(MinecraftServer server) {
        Path expected = resultPath().getParent().resolve("saves").resolve(WORLD).normalize();
        check(server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().equals(expected), "Refusing to edit outside copied test world");
        var local = server.getPlayerList().getPlayer(realId);
        check(Set.of("red", "blue").contains(OWN_TEAM), "Expected -PhudSmokeTeam=red or blue");
        check(room().deployment().problems(room()).isEmpty(), "Invalid deployed arena");
        local.setGameMode(GameType.ADVENTURE);
        move(local, 8.5, 8.5, 0);
        local.setRespawnPosition(local.serverLevel().dimension(), new BlockPos(8, 80, 8), 0, true, false);
        var mate = peer(local, "HudTeammate");
        var enemyA = peer(local, "HudEnemyA");
        var enemyB = peer(local, "HudEnemyB");
        for (var p : List.of(local, mate, enemyA, enemyB)) {
            var data = BackpackConfigRepository.loadOrCreatePlayer(p.getUUID().toString(), ConfigPath.SERVERBACKPACK.getPath(server));
            var kit = new BackpackConfig.Backpack("HUD smoke");
            kit.setItem_MAP("primary", p == mate || (COMBAT && p == enemyA) ? BackpackConfig.itemDataP3 : BackpackConfig.itemDataP2);
            kit.setItem_MAP("secondary", BackpackConfig.itemDataS2);
            kit.setItem_MAP("tactical", throwable("m67", p == mate ? 4 : 2));
            kit.setItem_MAP("lethal", throwable("smoke_grenade", p == mate ? 1 : 3));
            data.getBackpacks_MAP().put(1, kit);
            if (OPENING && p == local) {
                var second = new BackpackConfig.Backpack("Opening test / M4");
                second.setItem_MAP("primary", BackpackConfig.itemDataP3);
                data.getBackpacks_MAP().put(2, second);
            }
            data.setSelectedBackpack(1);
            check(ModeRoomInteractionService.joinRoom(p, ROOM, p == enemyA || p == enemyB ? ENEMY_TEAM : OWN_TEAM).success(), "Join failed");
            if (p != local) check(room().roomHandle().readyPort().orElseThrow().setPlayerReady(p, true), "Ready failed");
        }
        BackpackConfigRepository.save();
        evidence.put("participants", "One actual Minecraft client and three synthetic server players, two per side");
        evidence.put("equipmentSource", "Normal round backpack distribution, LR Tactical 0.3.0, owner slot synchronization");
    }

    private static BackpackConfig.Backpack.ItemData throwable(String id, int count) {
        return new BackpackConfig.Backpack.ItemData("lrtactical:throwable", count, "{ThrowableId:\"lrtactical:" + id + "\"}");
    }

    private static ServerPlayer peer(ServerPlayer local, String name) {
        var p = new ServerPlayer(local.server, local.serverLevel(), new GameProfile(UUID.randomUUID(), name));
        var connection = new Connection(PacketFlow.SERVERBOUND) {
            @Override public void send(Packet<?> packet) { }
            @Override public void send(Packet<?> packet, PacketSendListener listener) { }
        };
        p.connection = new ServerGamePacketListenerImpl(local.server, connection, p) {
            @Override public void teleport(double x, double y, double z, float yaw, float pitch) { p.moveTo(x, y, z, yaw, pitch); }
            @Override public void teleport(double x, double y, double z, float yaw, float pitch, Set<RelativeMovement> flags) { p.moveTo(x, y, z, yaw, pitch); }
        };
        p.moveTo(8.5, 80, 8.5, 0, 0);
        p.setGameMode(GameType.ADVENTURE);
        online(p, true);
        local.connection.send(ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(List.of(p)));
        local.serverLevel().addNewPlayer(p);
        peers.add(p);
        return p;
    }

    @SuppressWarnings("unchecked")
    private static void online(ServerPlayer player, boolean add) {
        try {
            for (var field : net.minecraft.server.players.PlayerList.class.getDeclaredFields()) {
                if (Map.class.isAssignableFrom(field.getType()) && field.getGenericType().getTypeName().contains("UUID")
                        && field.getGenericType().getTypeName().contains("ServerPlayer")) {
                    field.setAccessible(true);
                    var players = (Map<UUID, ServerPlayer>) field.get(player.server.getPlayerList());
                    if (add) players.put(player.getUUID(), player); else players.remove(player.getUUID());
                    return;
                }
            }
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        throw new IllegalStateException("Missing online player lookup");
    }

    static void eliminate(ServerPlayer victim, ServerPlayer killer) {
        victim.setHealth(0);
        check(MinecraftForge.EVENT_BUS.post(new LivingDeathEvent(victim, killer == null ? victim.damageSources().fall()
                : victim.damageSources().playerAttack(killer))), "Death did not route through the room");
    }

    static void beginPlant(ServerPlayer attacker) {
        planter = attacker;
        // Both points are part of the same deployed smoke world used by the first-person C4 probe.
        move(attacker, 8.5, 8.5, 0);
        plantInput(SndBomb.Input.PRESS);
        plantInput(SndBomb.Input.RELEASE);
        move(attacker, 9.5, 9.5, 0);
        plantInput(SndBomb.Input.PRESS);
        check(room().isBombInteracting(attacker.getUUID()), "The synthetic attacker could not start planting at B");
    }

    private static void plantInput(SndBomb.Input input) {
        var map = room();
        map.bombInput(planter, map.matchGeneration(), map.currentRound(), ++plantSequence, input);
    }

    private static void leave() {
        ModNetworkChannel.sendToServer(new LeaveRoomPacket());
        next(Phase.EXIT);
    }

    static boolean waitingForCombatCheck() { return phase == Phase.COMBAT_CHECK; }
    static List<ServerPlayer> combatPeers() { return List.copyOf(peers); }
    static void completedCombatCheck(Map<String, Object> results, Throwable failure) {
        evidence.put("combatCheck", results);
        if (failure == null) leave(); else finish(Minecraft.getInstance(), failure);
    }

    private static void cleanup(MinecraftServer server) {
        var termination = RoomTerminationService.get(server);
        var generation = termination.generation(room().roomId());
        if (generation != null) termination.forceEnd(server.createCommandSourceStack(), room().roomId(), generation);
        var local = server.getPlayerList().getPlayer(realId);
        for (var p : peers) {
            if (room().checkGameHasPlayer(p)) check(ModeRoomInteractionService.leaveRoom(p).success(), "Peer leave failed");
            online(p, false);
            p.serverLevel().removePlayerImmediately(p, Entity.RemovalReason.DISCARDED);
            if (local != null) local.connection.send(new ClientboundPlayerInfoRemovePacket(List.of(p.getUUID())));
        }
        peers.clear();
        if (local != null && room().checkGameHasPlayer(local)) check(ModeRoomInteractionService.leaveRoom(local).success(), "Local leave failed");
    }

    private static String gunId(Player p) {
        return gunId(p.getMainHandItem());
    }
    private static String gunId(ItemStack gun) {
        var item = IGun.getIGunOrNull(gun);
        return item == null ? "" : item.getGunId(gun).toString();
    }
    private static List<Integer> counts(Player p) { return List.of(ThrowableInventoryService.getDisplayStack(p, 0).getCount(), ThrowableInventoryService.getDisplayStack(p, 1).getCount()); }
    private static SndMap room() { return (SndMap) FPSMCore.getInstance().getMapByTypeWithName(SndAddon.GAME_TYPE, "snd-ui-smoke").orElseThrow(); }
    private static ServerPlayer real(Minecraft mc) { return mc.getSingleplayerServer().getPlayerList().getPlayer(realId); }
    static void server(Minecraft mc, Runnable action) { pending = CompletableFuture.runAsync(action, mc.getSingleplayerServer()); }
    static void move(ServerPlayer p, double x, double z, float yaw) { p.teleportTo(p.serverLevel(), x, 80, z, yaw, 0); p.setDeltaMovement(0, 0, 0); p.setOnGround(true); }
    private static ModeRuntimeStateSnapshot snapshot() { return ClientModeRuntimeState.snapshot(ROOM).orElse(null); }
    private static String value(String key) { var s = snapshot(); return s == null ? "" : SndBombClientInput.value(s, key, ""); }
    private static String roomPhase() { var s = snapshot(); return s == null ? "" : s.phaseKey(); }
    private static String score() { return value("redScore") + ":" + value("blueScore"); }
    private static String ownRoundWin() { return OWN_TEAM.equals("red") ? "1:0" : "0:1"; }
    private static void recordRemaining(String key, int ownAlive, int enemyAlive) {
        check(value("team").equals(OWN_TEAM), "Wrong viewer faction at " + key);
        check(value(OWN_TEAM + "Total").equals("2") && value(ENEMY_TEAM + "Total").equals("2"), "Round slots changed at " + key);
        check(value(OWN_TEAM + "Alive").equals(String.valueOf(ownAlive)) && value(ENEMY_TEAM + "Alive").equals(String.valueOf(enemyAlive)),
                "Unexpected remaining players at " + key + ": own=" + value(OWN_TEAM + "Alive")
                        + ", enemy=" + value(ENEMY_TEAM + "Alive") + ", feed=" + SndKillFeedHud.entries(snapshot()));
        evidence.put(key, Map.of("viewerFaction", OWN_TEAM, "ownAlive", ownAlive, "enemyAlive", enemyAlive, "slotsPerTeam", 2));
    }
    private static void setScale(Minecraft mc, int scale) { mc.options.guiScale().set(scale); mc.resizeDisplay(); }
    private static Path resultPath() { return Path.of(System.getProperty("snd.hud.result")).toAbsolutePath().normalize(); }
    static String checkResultReason(ModeRuntimeStateSnapshot state, String suffix) {
        var label = SndRoundResultHud.reasonText(state);
        String key = "hud.codpattern_snd.reason." + suffix;
        check(label.getContents() instanceof TranslatableContents text && text.getKey().equals(key)
                        && !label.getString().equals(key), "Incorrect or untranslated result reason: " + label);
        return label.getString();
    }
    private static void captureSummaryAnimation(Minecraft mc) throws Exception {
        long now = System.nanoTime();
        String stage;
        if (value("round").equals("3") && roomPhase().equals("PLAYING") && animationFrames == 0) {
            stage = "before";
            animationStarted = now;
        } else if (value("round").equals("3") && roomPhase().equals("ROUND_END") && (animationFrames == 1
                || now - lastAnimationFrame >= TimeUnit.MILLISECONDS.toNanos(160))) {
            stage = "result";
        } else if (value("round").equals("4") && animationFrames > 1) {
            stage = "after";
            animationComplete = true;
        } else return;
        long elapsed = TimeUnit.NANOSECONDS.toMillis(now - animationStarted);
        Path dir = resultPath().getParent().resolve("animation");
        Files.createDirectories(dir);
        try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            image.writeToFile(dir.resolve("%03d-%05dms-%s.png".formatted(animationFrames, elapsed, stage)));
        }
        animationFrames++;
        lastAnimationFrame = now;
        if (animationComplete) evidence.put("animation", Map.of("frames", animationFrames, "elapsedMs", elapsed));
    }
    static void recordSummaryScene(Minecraft mc, String name, boolean visible) throws Exception {
        recordSummaryScene(mc, name, visible, null);
    }

    static void recordSummaryScene(Minecraft mc, String name, boolean visible, Integer expectedAccent) throws Exception {
        try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            Path path = resultPath().getParent().resolve("screenshots/snd-hud-" + name + ".png");
            Files.createDirectories(path.getParent());
            image.writeToFile(path);
            int width = image.getWidth(), height = image.getHeight(), samples = 0, lit = 0;
            if (expectedAccent != null) {
                // The captured frame may still be fading when the server snapshot crosses the page midpoint.
                boolean found = false;
                for (int y = 0; y < height / 8; y++) {
                    if (nearAccent(image.getPixelRGBA(width / 6, y), expectedAccent)
                            && nearAccent(image.getPixelRGBA(width * 5 / 6, y), expectedAccent)) {
                        found = true;
                        break;
                    }
                }
                check(found, "Missing viewer-relative winner color on " + name);
            }
            var colors = new HashSet<Integer>();
            // Sample the world above and below the result card, away from the killer label and the outer trim.
            for (int y = height / 5; y < 9 * height / 10; y += 4) {
                if (y > height * 3 / 10 && y < height * 4 / 5) continue;
                for (int x = width / 8; x < width * 7 / 8; x += 4) {
                    int rgb = image.getPixelRGBA(x, y) & 0xFFFFFF;
                    samples++;
                    colors.add(rgb);
                    if (rgb != 0) lit++;
                }
            }
            evidence.put(name, Map.of("worldSamples", samples, "nonBlack", lit, "distinctColors", colors.size()));
            check(visible ? lit > samples / 3 && colors.size() > 8 : lit == 0,
                    "Unexpected world pixels at " + name + ": " + lit + "/" + samples + ", colors=" + colors.size());
        }
    }
    private static boolean nearAccent(int abgr, int argb) {
        return Math.abs((abgr & 255) - ((argb >>> 16) & 255)) <= 30
                && Math.abs(((abgr >>> 8) & 255) - ((argb >>> 8) & 255)) <= 30
                && Math.abs(((abgr >>> 16) & 255) - (argb & 255)) <= 30;
    }
    private static void capture(Minecraft mc, String label) {
        Screenshot.grab(resultPath().getParent().toFile(), "snd-hud-" + label + ".png", mc.getMainRenderTarget(), msg ->
                LogUtils.getLogger().info("SND_HUD_SMOKE {}", msg.getString()));
    }
    private static void next(Phase next) { phase = next; ticks = 0; unobscuredGunFrames = 0; entered = System.nanoTime(); LogUtils.getLogger().info("SND_HUD_SMOKE phase={}", next); }
    private static void check(boolean ok, String message) { if (!ok) throw new IllegalStateException(message); }
    private static void click(Screen s, String key) {
        for (var child : s.children()) if (child instanceof AbstractWidget w && w.active && w.visible
                && w.getMessage().getContents() instanceof TranslatableContents t && t.getKey().equals(key)) {
            double x = w.getX() + w.getWidth() / 2.0, y = w.getY() + w.getHeight() / 2.0;
            s.mouseClicked(x, y, 0); s.mouseReleased(x, y, 0); return;
        }
    }
    private static void finish(Minecraft mc, Throwable failure) {
        if (phase == Phase.DONE) return;
        evidence.put("lastPhase", phase.name());
        if (lastNarrow != null) evidence.put("lastNarrowRender", Map.of("viewport", lastNarrow.dimensions(), "stableRenderedFrames", narrowFrames));
        evidence.put("lastServerView", serverView);
        evidence.put("lastClientView", clientView(mc));
        phase = Phase.DONE;
        if (failure != null) {
            evidence.put("error", failure.toString());
            LogUtils.getLogger().error("SND_HUD_SMOKE failed", failure);
        }
        try {
            if (!peers.isEmpty() && mc.getSingleplayerServer() != null)
                CompletableFuture.runAsync(() -> cleanup(mc.getSingleplayerServer()), mc.getSingleplayerServer()).get(5, TimeUnit.SECONDS);
        } catch (Exception e) { evidence.put("cleanupError", e.toString()); }
        evidence.put("success", failure == null && !evidence.containsKey("cleanupError"));
        try {
            Files.createDirectories(resultPath().getParent());
            Files.writeString(resultPath(), new GsonBuilder().setPrettyPrinting().create().toJson(evidence));
        } catch (Exception e) { LogUtils.getLogger().error("Could not write HUD probe result", e); }
        setScale(mc, initialScale);
        mc.stop();
    }
}
