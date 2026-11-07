package com.cdp.codpattern.snd.smoke;

import com.cdp.codpattern.client.gui.refit.BackPackSelectButton;
import com.cdp.codpattern.client.gui.screen.BackpackMenuScreen;
import com.cdp.codpattern.config.backpack.BackpackConfigRepository;
import com.cdp.codpattern.snd.client.SndBombClientInput;
import com.cdp.codpattern.snd.client.SndWarmupClientActions;
import com.cdp.codpattern.snd.room.SndBomb;
import com.cdp.codpattern.snd.room.SndMap;
import com.tacz.guns.api.item.IGun;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.player.Input;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** A normal vote, one first-round deployment, a real backpack change, and a second ordinary warmup. */
final class OpeningClientProbe {
    private final List<String> transitions = new ArrayList<>();
    private boolean blackFrame, escSent, selected, secondWarmupFrame;
    private int groundFrames, escortFrames, firstPlayingTick;
    private boolean capturedTitle;
    private boolean placed, picked, endedRound;
    private CompletableFuture<?> job;
    private UUID generation;

    boolean tick(Minecraft mc, SndMap room, List<ServerPlayer> peers, Consumer<String> capture,
                 Map<String, Object> evidence) {
        if (job != null) {
            if (!job.isDone()) return false;
            job.join();
            job = null;
        }
        var state = SndBombClientInput.snapshot().orElse(null);
        if (state == null) return false;
        String phase = state.phaseKey();
        int round = SndBombClientInput.number(state, "round", 0);
        if (phase.equals("WAITING")) return false;
        String key = phase + "/" + round;
        if (transitions.isEmpty() || !transitions.get(transitions.size() - 1).equals(key)) {
            transitions.add(key);
            if (phase.equals("COUNTDOWN") || phase.equals("WARMUP")) {
                var input = new Input();
                input.up = true;
                input.forwardImpulse = 1;
                MinecraftForge.EVENT_BUS.post(new MovementInputUpdateEvent(mc.player, input));
                boolean canWalk = phase.equals("COUNTDOWN");
                require(input.up == canWalk && input.forwardImpulse == (canWalk ? 1 : 0),
                        "Incorrect forward input in " + key);
                require(SndWarmupClientActions.combatBlocked(mc.player), "Combat input was enabled in " + key);
            }
        }
        if (key.equals("WARMUP/1") && blackFrame && !selected) {
            if (!escSent) {
                mc.keyboardHandler.keyPress(mc.getWindow().getWindow(), GLFW.GLFW_KEY_ESCAPE, 0, GLFW.GLFW_PRESS, 0);
                mc.keyboardHandler.keyPress(mc.getWindow().getWindow(), GLFW.GLFW_KEY_ESCAPE, 0, GLFW.GLFW_RELEASE, 0);
                escSent = true;
            } else if (mc.screen instanceof PauseScreen pause) {
                if (!SmokeStartVote.click(pause, "screen.codpattern.backpack.manage_button"))
                    throw new IllegalStateException("Esc paused the game without the backpack entry");
            } else if (mc.screen instanceof BackpackMenuScreen menu) {
                for (var child : menu.children()) if (child instanceof BackPackSelectButton bag
                        && bag.active && bag.visible && bag.getBAGSERIAL() == 2) {
                    double x = bag.getX() + bag.getWidth() / 2.0, y = bag.getY() + bag.getHeight() / 2.0;
                    capture.accept("first-warmup-backpack-options");
                    require(menu.mouseClicked(x, y, 0), "Clicking the M4 backpack failed");
                    menu.mouseReleased(x, y, 0);
                    selected = true;
                    break;
                }
            }
        } else if (key.equals("PLAYING/1") && !placed) {
            require(selected, "Lost the chance to select a backpack during first warmup");
            var gun = IGun.getIGunOrNull(mc.player.getMainHandItem());
            if (gun == null || !gun.getGunId(mc.player.getMainHandItem()).toString().equals("tacz:m4a1")) return false;
            var server = mc.getSingleplayerServer();
            var id = mc.player.getUUID();
            job = CompletableFuture.runAsync(() -> {
                require(BackpackConfigRepository.getOrCreatePlayerData(id.toString()).getSelectedBackpack() == 2,
                        "Server did not apply the first-warmup backpack selection");
                generation = room.matchGeneration();
                var player = server.getPlayerList().getPlayer(id);
                player.teleportTo(player.serverLevel(), 7, 80, 5.5, 6, 7);
                peers.get(0).teleportTo(player.serverLevel(), 10.5, 80, 8.5, 0, 0);
                peers.get(1).teleportTo(player.serverLevel(), 5.5, 80, 5.2, 0, 0);
                peers.get(2).teleportTo(player.serverLevel(), 10.5, 80, 5.2, 0, 0);
            }, server);
            evidence.put("firstRoundGun", "tacz:m4a1 from backpack 2");
            firstPlayingTick = mc.player.tickCount;
            placed = true;
        } else if (key.equals("PLAYING/1") && groundFrames >= 8 && !picked) {
            var mate = peers.get(0);
            job = CompletableFuture.runAsync(() -> {
                mate.teleportTo(mate.serverLevel(), 8.5, 80, 8.5, 0, 0);
                room.bombInput(mate, generation, 1, 1, SndBomb.Input.PRESS);
                mate.teleportTo(mate.serverLevel(), 7.5, 80, 11.5, 0, 0);
            }, mc.getSingleplayerServer());
            picked = true;
        } else if (key.equals("PLAYING/1") && escortFrames >= 8 && !endedRound) {
            job = CompletableFuture.runAsync(() -> {
                for (var enemy : peers.subList(1, 3)) {
                    enemy.setHealth(0);
                    require(MinecraftForge.EVENT_BUS.post(new LivingDeathEvent(enemy, enemy.damageSources().fall())),
                            "Elimination did not route through the room");
                }
            }, mc.getSingleplayerServer());
            endedRound = true;
        } else if (key.equals("PLAYING/2")) {
            require(transitions.equals(List.of("COUNTDOWN/0", "WARMUP/1", "PLAYING/1", "ROUND_RESOLVED/1", "ROUND_END/1", "WARMUP/2", "PLAYING/2")),
                    "Unexpected opening or round sequence: " + transitions);
            require(secondWarmupFrame, "No ordinary second-round warmup frame");
            require(generation != null && generation.equals(room.matchGeneration()), "Match started a second time");
            evidence.put("openingPhases", List.copyOf(transitions));
            return true;
        }
        return false;
    }

    void frame(Minecraft mc, Consumer<String> capture, Map<String, Object> evidence) {
        if (mc.screen != null || mc.getOverlay() != null) return;
        var state = SndBombClientInput.snapshot().orElse(null);
        if (state == null) return;
        int round = SndBombClientInput.number(state, "round", 0);
        int seconds = (Math.max(0, state.remainingTimeTicks()) + 19) / 20;
        if ("COUNTDOWN".equals(state.phaseKey()) && (seconds == 8 || seconds == 2)) {
            if (evidence.putIfAbsent("startCountdown" + seconds, true) == null) capture.accept("start-countdown-" + seconds);
        } else if ("WARMUP".equals(state.phaseKey()) && round == 1 && !blackFrame) {
            if (visibleEdges(mc) > .02) return;
            capture.accept("first-warmup-black-countdown");
            evidence.put("blackWarmupSeconds", seconds);
            blackFrame = true;
        } else if ("WARMUP".equals(state.phaseKey()) && round == 2 && !secondWarmupFrame) {
            if (visibleEdges(mc) < .4) return;
            capture.accept("second-warmup-normal");
            secondWarmupFrame = true;
        } else if ("PLAYING".equals(state.phaseKey()) && placed && mc.player.getZ() < 6 && round == 1) {
            int age = mc.player.tickCount - firstPlayingTick;
            if (!capturedTitle && age >= 10) {
                capture.accept("first-round-objective-title");
                capturedTitle = true;
            }
            if (age < 72) return; // Let the match-opening title leave before recording the objective markers.
            String bomb = SndBombClientInput.value(state, "bombState", "");
            if (bomb.equals("GROUND") && groundFrames < 8 && ++groundFrames == 8) {
                double a = Double.parseDouble(SndBombClientInput.value(state, "siteAz", "0"));
                double b = Double.parseDouble(SndBombClientInput.value(state, "siteBz", "0"));
                require(a - mc.player.getZ() > 150 && b - mc.player.getZ() > 150, "Fixture did not exercise distant objectives");
                evidence.put("objectiveZ", List.of(a, b));
                capture.accept("attack-sites-ground-bomb");
            }
            if (bomb.equals("CARRIED") && SndBombClientInput.number(state, "bombCarrierEntityId", -1) >= 0
                    && escortFrames < 8 && ++escortFrames == 8) capture.accept("attack-sites-protect-carrier");
        }
    }

    private double visibleEdges(Minecraft mc) {
        try (var frame = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            int w = frame.getWidth(), h = frame.getHeight(), lit = 0, count = 0;
            for (int y = h / 5; y < 3 * h / 5; y += 12) for (int x = w / 8; x < w / 3; x += 12) {
                count++;
                if ((frame.getPixelRGBA(x, y) & 0xFFFFFF) != 0) lit++;
            }
            return (double) lit / count;
        }
    }
    private static void require(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }
}
