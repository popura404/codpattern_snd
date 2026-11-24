package com.cdp.codpattern.snd.gametest;

import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.app.match.runtime.termination.ForceEndCoordinator;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.app.match.service.ModeRoomInteractionService;
import com.cdp.codpattern.config.backpack.BackpackConfig;
import com.cdp.codpattern.config.backpack.BackpackConfigRepository;
import com.cdp.codpattern.config.path.ConfigPath;
import com.cdp.codpattern.snd.network.SndSpectatorNetwork.Stage;
import com.cdp.codpattern.snd.network.SndSpectatorNetwork.State;
import com.cdp.codpattern.snd.room.SndMap;
import com.cdp.codpattern.snd.storage.SndDeployment;
import com.mojang.logging.LogUtils;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import com.tacz.guns.api.event.common.GunFireEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundTeleportToEntityPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.fml.LogicalSide;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Real server ticks, real death routing and authenticated spectator inputs. */
@GameTestHolder("codpattern_snd")
@PrefixGameTestTemplate(false)
public final class SndSpectatorGameTests {
    private SndSpectatorGameTests() { }

    @GameTest(template = "empty", batch = "snd_spectator_transition", timeoutTicks = 800)
    public static void fourSecondDeathCameraRequiresRenderedBlackAcknowledgement(GameTestHelper helper) throws Exception {
        var f = new Fixture(helper);
        var s = new Script(f);
        var deaths = new State[2];
        var killedAt = new long[1];
        var cameraPosition = new Vec3[1];
        s.once(f::start);
        s.await(f::playing);
        s.once(() -> {
            f.checkBurstFire(f.red, false);
            killedAt[0] = f.now();
            f.kill(f.red);
            f.kill(f.red2);
            deaths[0] = f.state(f.red);
            deaths[1] = f.state(f.red2);
            cameraPosition[0] = f.red.position();
            f.check(deaths[0].stage() == Stage.DEATH && f.red.getCamera() == f.red,
                    "Death skipped the fixed death camera");
            f.check(deaths[0].killerName().equals(f.blue.getGameProfile().getName()), "Death lost the killer identity");
            f.check(f.map.checkGameHasPlayer(f.red) && !f.map.checkSpecHasPlayer(f.red)
                            && !f.map.isAliveParticipant(f.red.getUUID()) && f.map.isSpectatorControlled(f.red),
                    "Death must consume the round life while preserving the logical team");
            f.checkBurstFire(f.red, true);
            // Even a dishonest/early acknowledgement cannot skip the four-second server minimum.
            f.input(f.red, deaths[0], 1, 0, true);
            f.red.connection.resetPosition();
            f.red.connection.handleMovePlayer(new ServerboundMovePlayerPacket.PosRot(cameraPosition[0].x + 3,
                    cameraPosition[0].y + 2, cameraPosition[0].z + 3, 85, 35, false));
            f.check(f.red.position().distanceToSqr(cameraPosition[0]) < 1.0E-8
                            && Math.abs(f.red.getYRot() - deaths[0].yaw()) < .001
                            && Math.abs(f.red.getXRot() - deaths[0].pitch()) < .001,
                    "A dead player's movement packet escaped its fixed camera or look direction");
            f.red.connection.handleTeleportToEntityPacket(new ServerboundTeleportToEntityPacket(f.blue.getUUID()));
            f.check(f.red.getCamera() == f.red && f.red.position().distanceToSqr(cameraPosition[0]) < 1.0E-8,
                    "The vanilla spectator menu bypassed the death camera");
        });
        s.await(() -> f.now() >= killedAt[0] + 79);
        s.once(() -> f.check(f.state(f.red).stage() == Stage.DEATH && f.red.getCamera() == f.red,
                "Death camera switched before eighty complete server ticks"));
        s.await(() -> f.now() >= killedAt[0] + 82);
        s.once(() -> {
            f.check(f.state(f.red2).stage() == Stage.DEATH && f.red2.getCamera() == f.red2,
                    "Death switched without confirmation that the client rendered black");
            f.input(f.red, deaths[0], 2, 0, true);
            f.input(f.red2, deaths[1], 1, 0, true);
        });
        s.delay(1);
        s.once(() -> {
            f.followingTeammate(f.red);
            f.followingTeammate(f.red2);
            f.checkBurstFire(f.red, true);
            f.check(f.state(f.red).session().equals(deaths[0].session()), "Transition replaced its authenticated session");
        });
        s.run();
    }

    @GameTest(template = "empty", batch = "snd_spectator_targets", timeoutTicks = 900)
    public static void cyclingStaysOnLivingTeammatesAndRejectsStaleRequests(GameTestHelper helper) throws Exception {
        var f = new Fixture(helper);
        var s = new Script(f);
        var death = new State[1];
        var first = new ServerPlayer[1];
        var removed = new ServerPlayer[1];
        s.once(f::start);
        s.await(f::playing);
        s.once(() -> { f.kill(f.red); death[0] = f.state(f.red); });
        s.delay(81);
        s.once(() -> f.input(f.red, death[0], 1, 0, true));
        s.delay(1);
        s.once(() -> {
            first[0] = f.followingTeammate(f.red);
            f.input(f.red, death[0], 2, 1, false);
            var second = f.followingTeammate(f.red);
            f.check(second != first[0], "Right click did not advance to another living teammate");
            f.input(f.red, death[0], 3, -1, false);
            f.check(f.followingTeammate(f.red) == first[0], "Left click did not reverse teammate selection");
            f.input(f.red, death[0], 3, 1, false);
            f.check(f.red.getCamera() == first[0], "A duplicate input sequence changed the camera");
            f.map.spectatorInput(f.red, death[0].generation(), death[0].round(), UUID.randomUUID(), 100, 1, false);
            f.map.spectatorInput(f.red, UUID.randomUUID(), death[0].round(), death[0].session(), 101, 1, false);
            f.map.spectatorInput(f.red, death[0].generation(), death[0].round() + 1, death[0].session(), 102, 1, false);
            f.input(f.red, death[0], 103, 0, false);
            f.input(f.red, death[0], 104, 2, false);
            f.check(f.red.getCamera() == first[0], "Malformed or stale spectator input changed the target");
            f.input(f.red, death[0], 4, 1, false);
            f.check(f.followingTeammate(f.red) != first[0], "Rejected input poisoned the valid sequence stream");
            // Traverse a complete cycle; no enemy or eliminated player can enter it.
            for (long sequence = 5; sequence <= 7; sequence++) {
                f.input(f.red, death[0], sequence, 1, false);
                f.followingTeammate(f.red);
            }
            removed[0] = f.followingTeammate(f.red);
            f.kill(removed[0]);
        });
        s.delay(1);
        s.once(() -> {
            var replacement = f.followingTeammate(f.red);
            f.check(replacement != removed[0], "Camera stayed attached to a dead teammate");
            removed[0] = replacement;
            f.leave(replacement);
        });
        s.delay(1);
        s.once(() -> {
            var replacement = f.followingTeammate(f.red);
            f.check(replacement != removed[0], "Camera stayed attached to a departed teammate");
            f.kill(replacement);
        });
        s.delay(1);
        s.once(() -> {
            f.check(f.state(f.red).stage() == Stage.WAITING && f.red.getCamera() == f.red
                            && f.map.isSpectatorControlled(f.red),
                    "No surviving teammate must keep the player controlled behind black");
            f.checkBurstFire(f.red, true);
            f.input(f.red, death[0], 8, 1, false);
            f.check(f.state(f.red).stage() == Stage.WAITING && f.red.getCamera() == f.red,
                    "Empty-team cycling exposed a free or enemy camera");
        });
        s.await(() -> f.map.isPreparing() && f.map.currentRound() == 2);
        s.once(() -> {
            f.check(f.map.spectatorState(f.red).isEmpty() && !f.map.isSpectatorControlled(f.red)
                            && !f.red.isSpectator() && f.red.getCamera() == f.red,
                    "Next-round preparation did not restore the player's ordinary first-person control");
            f.input(f.red, death[0], 9, 1, false);
            f.check(!f.map.isSpectatorControlled(f.red), "Previous-round input recreated a spectator session");
            f.checkBurstFire(f.red, true);
        });
        s.await(f::playing);
        s.once(() -> f.checkBurstFire(f.red, false));
        s.run();
    }

    @GameTest(template = "empty", batch = "snd_spectator_cleanup", timeoutTicks = 700)
    public static void leavingRejoiningAndEndingClearEverySpectatorSession(GameTestHelper helper) throws Exception {
        var f = new Fixture(helper);
        var s = new Script(f);
        var old = new State[1];
        var rejoined = new State[1];
        s.once(f::start);
        s.await(f::playing);
        s.once(() -> {
            f.kill(f.red);
            old[0] = f.state(f.red);
            f.leave(f.red);
            f.check(!f.map.isSpectatorControlled(f.red) && f.map.spectatorState(f.red).isEmpty()
                            && f.red.getCamera() == f.red && !f.red.isSpectator(),
                    "Leaving during the death fade retained camera restrictions");
            f.join(f.red, "red");
            rejoined[0] = f.state(f.red);
            f.check(rejoined[0].stage() == Stage.WAITING && !old[0].session().equals(rejoined[0].session())
                            && !f.map.isAliveParticipant(f.red.getUUID()),
                    "Rejoining restored a consumed life or reused the previous transition session");
            f.input(f.red, old[0], 99, 0, true);
            f.check(f.state(f.red).stage() == Stage.WAITING && f.red.getCamera() == f.red,
                    "Old-session black acknowledgement unlocked a rejoined player");
            f.input(f.red, rejoined[0], 1, 0, true);
        });
        s.delay(1);
        s.once(() -> {
            f.followingTeammate(f.red);
            f.forceEnd();
            for (var player : f.players) {
                f.check(f.map.spectatorState(player).isEmpty() && !f.map.isSpectatorControlled(player)
                                && player.getCamera() == player && !player.isSpectator(),
                        "Ending left a stale camera session for " + player.getScoreboardName());
            }
            f.start();
        });
        s.await(f::playing);
        s.once(() -> {
            f.kill(f.red);
            var current = f.state(f.red);
            f.check(!current.generation().equals(old[0].generation()), "Fresh match reused the old generation");
            f.input(f.red, old[0], 100, 0, true);
            f.input(f.red, rejoined[0], 100, 1, false);
            f.check(f.state(f.red).equals(current) && f.red.getCamera() == f.red,
                    "Previous-match messages mutated a fresh death sequence");
            f.forceEnd();
            f.check(f.map.spectatorState(f.red).isEmpty() && !f.map.isSpectatorControlled(f.red)
                            && !f.red.isSpectator(), "Force end during the death camera failed to restore the player");
        });
        s.run();
    }

    private interface Step { boolean tick(); }

    private static final class Script {
        final Fixture f;
        final List<Step> steps = new ArrayList<>();
        int index;
        Script(Fixture f) { this.f = f; }
        void once(Runnable action) { steps.add(() -> { action.run(); return true; }); }
        void await(BooleanSupplier predicate) { steps.add(predicate::getAsBoolean); }
        void delay(int ticks) {
            long[] until = {-1};
            steps.add(() -> { if (until[0] < 0) until[0] = f.now() + ticks; return f.now() >= until[0]; });
        }
        void run() {
            f.helper.onEachTick(() -> {
                if (f.closed) return;
                try {
                    while (index < steps.size() && steps.get(index).tick()) index++;
                    if (index == steps.size()) { f.cleanup(); f.helper.succeed(); }
                } catch (RuntimeException | Error failure) {
                    LogUtils.getLogger().error("S&D spectator test failed at step {} with {}", index, f.snapshot(f.red), failure);
                    f.cleanup();
                    throw failure;
                }
            });
        }
    }

    private static final class Fixture {
        final GameTestHelper helper;
        final SndMap map;
        final RoomTerminationService termination;
        final ServerPlayer red, red2, red3, red4, blue, blue2;
        final List<ServerPlayer> players;
        final BlockPos home;
        boolean closed;

        Fixture(GameTestHelper helper) throws Exception {
            this.helper = helper;
            var level = helper.getLevel();
            check(level.getServer() instanceof GameTestServer, "Use an isolated GameTest server");
            home = helper.absolutePos(new BlockPos(0, 2, 0));
            // Seal the arena against world-generation fluids, as in the existing integration fixtures.
            for (int x = -3; x <= 14; x++) for (int z = -3; z <= 14; z++) {
                level.setBlockAndUpdate(home.offset(x, 4, z), Blocks.SEA_LANTERN.defaultBlockState());
                if (x == -3 || x == 14 || z == -3 || z == 14)
                    for (int y = -1; y <= 4; y++) level.setBlockAndUpdate(home.offset(x, y, z), Blocks.STONE.defaultBlockState());
            }
            for (int x = -2; x <= 13; x++) for (int z = -2; z <= 13; z++) {
                var feet = home.offset(x, 0, z);
                level.setBlockAndUpdate(feet.below(), Blocks.STONE.defaultBlockState());
                for (int y = 0; y <= 3; y++) level.setBlockAndUpdate(feet.above(y), Blocks.AIR.defaultBlockState());
            }
            map = new SndMap(level, "snd-spectator-" + UUID.randomUUID().toString().substring(0, 8),
                    new AreaData(home.offset(-2, -1, -2), home.offset(13, 3, 13)));
            level.getEntitiesOfClass(Mob.class, map.getMapArea().getBlockInclusiveAABB()).forEach(Entity::discard);
            map.replaceDeployment(new SndDeployment(List.of(point(home.offset(2, 0, 3))), List.of(point(home.offset(11, 0, 3))),
                    Optional.of(point(home.offset(5, 0, 3))),
                    Optional.of(new AreaData(home.offset(2, 0, 7), home.offset(4, 2, 9))),
                    Optional.of(new AreaData(home.offset(9, 0, 7), home.offset(11, 2, 9))), Optional.of(point(home.offset(6, 0, 11)))));
            FPSMCore.getInstance().registerMap(map.getGameType(), map);
            termination = RoomTerminationService.get(level.getServer());
            red = player("spec-red"); red2 = player("spec-red2"); red3 = player("spec-red3"); red4 = player("spec-red4");
            blue = player("spec-blue"); blue2 = player("spec-blue2");
            players = List.of(red, red2, red3, red4, blue, blue2);
            for (var player : players) {
                online(player, true);
                level.addNewPlayer(player);
                var data = BackpackConfigRepository.loadOrCreatePlayer(player.getUUID().toString(), ConfigPath.SERVERBACKPACK.getPath(player.server));
                var bag = new BackpackConfig.Backpack("spectator test");
                bag.setItem_MAP("primary", BackpackConfig.itemDataP2);
                data.getBackpacks_MAP().put(1, bag);
                data.setSelectedBackpack(1);
                join(player, player == blue || player == blue2 ? "blue" : "red");
            }
            BackpackConfigRepository.save();
            check(map.deployment().problems(map).isEmpty(), "Spectator fixture must be playable");
        }

        SpawnPointData point(BlockPos pos) { return new SpawnPointData(helper.getLevel().dimension(), pos, 0, 0); }
        ServerPlayer player(String name) { return SndRoomGameTests.player(helper, name, new ArrayList<>()); }
        long now() { return helper.getLevel().getServer().overworld().getGameTime(); }
        void check(boolean value, String reason) { helper.assertTrue(value, reason); }
        ModeRuntimeStateSnapshot snapshot(ServerPlayer player) { return map.roomHandle().runtimeStatePort().orElseThrow().runtimeStateSnapshot(player); }
        boolean playing() { return snapshot(red).phaseKey().equals("PLAYING"); }
        State state(ServerPlayer player) { return map.spectatorState(player).orElseThrow(() -> new IllegalStateException("No spectator state for " + player.getScoreboardName())); }
        void input(ServerPlayer player, State state, long sequence, int direction, boolean black) {
            map.spectatorInput(player, state.generation(), state.round(), state.session(), sequence, direction, black);
        }
        void start() {
            for (var player : players) if (map.checkGameHasPlayer(player))
                check(map.roomHandle().readyPort().orElseThrow().setPlayerReady(player, true), "Ready failed");
            SndTestRules.withSettings(Map.of("FIRST_WARMUP", 1, "WARMUP", 1, "ACTION", 60, "WINS", 6),
                    () -> SndTestRules.unanimousStart(map, players));
            check(map.isPreparing(), "Spectator fixture did not start");
        }
        void kill(ServerPlayer player) {
            player.setHealth(0);
            var event = new LivingDeathEvent(player, player.damageSources().playerAttack(blue));
            MinecraftForge.EVENT_BUS.post(event);
            check(event.isCanceled() && player.isSpectator() && player.getHealth() == player.getMaxHealth(),
                    "Death did not pass through the normal room's cancellation route");
        }
        void checkBurstFire(ServerPlayer player, boolean blocked) {
            // TaCZ's queued burst bypasses shoot() for subsequent shots and posts this event per shot.
            for (int shot = 0; shot < 3; shot++) {
                var event = new GunFireEvent(player, player.getMainHandItem(), LogicalSide.SERVER);
                boolean canceled = MinecraftForge.EVENT_BUS.post(event);
                check(canceled == blocked && event.isCanceled() == blocked,
                        "Scheduled burst shot " + shot + " has wrong cancellation in " + snapshot(player).phaseKey()
                                + " with spectator state " + map.spectatorState(player));
            }
        }
        ServerPlayer followingTeammate(ServerPlayer player) {
            var state = state(player);
            check(state.stage() == Stage.FOLLOW && player.getCamera() instanceof ServerPlayer && player.getCamera() != player,
                    "Expected an attached teammate camera, got " + state);
            var target = (ServerPlayer) player.getCamera();
            check(map.isAliveParticipant(target.getUUID()) && target != blue && target != blue2
                            && state.targetId() == target.getId(), "Camera target is not a living teammate");
            return target;
        }
        void join(ServerPlayer player, String team) { check(ModeRoomInteractionService.joinRoom(player, map.roomId().encode(), team).success(), "Join failed"); }
        void leave(ServerPlayer player) { check(ModeRoomInteractionService.leaveRoom(player).success(), "Leave failed"); }
        void forceEnd() {
            var result = termination.forceEnd(helper.getLevel().getServer().createCommandSourceStack(), map.roomId(), termination.generation(map.roomId()));
            check(result.outcome() == ForceEndCoordinator.Outcome.COMPLETED, "Force end failed: " + result);
        }
        void cleanup() {
            if (closed) return;
            closed = true;
            try { forceEnd(); } catch (RuntimeException error) { LogUtils.getLogger().warn("Spectator test cleanup termination failed", error); }
            for (var player : players) {
                try { if (map.checkGameHasPlayer(player)) map.leave(player); } catch (RuntimeException ignored) { }
                try { online(player, false); } catch (Exception error) { throw new IllegalStateException(error); }
                player.serverLevel().removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
            }
            FPSMCore.getInstance().unregisterMap(map);
            map.getMapTeams().retireCreatedScoreboardTeams();
        }
    }

    @SuppressWarnings("unchecked")
    private static void online(ServerPlayer player, boolean present) throws IllegalAccessException {
        for (var field : net.minecraft.server.players.PlayerList.class.getDeclaredFields()) {
            if (Map.class.isAssignableFrom(field.getType()) && field.getGenericType().getTypeName().contains("UUID")
                    && field.getGenericType().getTypeName().contains("ServerPlayer")) {
                field.setAccessible(true);
                var online = (Map<UUID, ServerPlayer>) field.get(player.server.getPlayerList());
                if (present) online.put(player.getUUID(), player); else online.remove(player.getUUID());
                return;
            }
        }
        throw new IllegalStateException("Online player lookup missing");
    }
}
