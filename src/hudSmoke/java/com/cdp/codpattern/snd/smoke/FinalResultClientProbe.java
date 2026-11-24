package com.cdp.codpattern.snd.smoke;

import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.client.ClientMatchState;
import com.cdp.codpattern.snd.client.SndBombClientInput;
import com.cdp.codpattern.snd.client.SndSpectatorClient;
import com.cdp.codpattern.snd.room.SndMap;
import com.cdp.codpattern.snd.storage.SndDeployment;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Full-team standings from a real vote and three real rounds, including a blue viewer's final death blackout. */
final class FinalResultClientProbe {
    private record Sample(String name, int tick) {}
    private static final List<Sample> ROUND = List.of(new Sample("first", 0), new Sample("entering", 4),
            new Sample("half-second", 10), new Sample("one-second", 20), new Sample("stable", 40), new Sample("last", 113));
    private static final List<Sample> MATCH = List.of(new Sample("first", 0), new Sample("entering", 4),
            new Sample("before-outcome", 8), new Sample("half-second", 10), new Sample("after-outcome", 15),
            new Sample("one-second", 20), new Sample("before-standings", 125), new Sample("switch-to-standings", 130),
            new Sample("after-standings", 135), new Sample("stable", 187), new Sample("last", 243));
    private List<Sample> stages = List.of();
    private int playedRound, sampledRound, capturedStages;
    private float firstFrameTick;
    private int lobbyFrameAfterTick;
    private boolean waitingForBlackout, sawWaitingFrame, recoveryChecked;

    boolean tick(Minecraft mc, SndMap room, List<ServerPlayer> peers, Map<String, Object> evidence) {
        var state = SndBombClientInput.snapshot().orElse(null);
        if (state == null) return false;
        if (state.phaseKey().equals("WAITING") && sampledRound == 3 && capturedStages == stages.size() && !recoveryChecked) {
            recoveryChecked = true;
            lobbyFrameAfterTick = mc.player.tickCount + 12;
            SndHudProbe.server(mc, () -> {
                var player = mc.getSingleplayerServer().getPlayerList().getPlayer(mc.player.getUUID());
                var termination = RoomTerminationService.get(player.server);
                require(room.checkGameHasPlayer(player) && player.getCamera() == player && !player.isSpectator()
                                && room.matchGeneration() == null && !termination.hasLease(room.roomId()),
                        "Normal match end did not restore the player's retained lobby");
                room.matchEndTeleportPoint().ifPresent(end -> require(end.getPosition().equals(player.blockPosition()),
                        "Player did not reach the configured end position: " + player.position()));
                evidence.put("returnedToLobby", true);
                // All peers originally joined at the same position. Keep the local player's actual return point.
                positionPeers(room, peers);
                player.lookAt(EntityAnchorArgument.Anchor.EYES, new Vec3(6.5, 81, 10.5));
            });
            return false;
        }
        if (sawWaitingFrame) return recoveryChecked;
        if (!state.phaseKey().equals("PLAYING")) return false;
        int round = SndBombClientInput.number(state, "round", 0);
        if (round <= playedRound) return false;
        if (playedRound > 0) require(sampledRound == playedRound && capturedStages == stages.size(),
                "Missed result frames for round " + playedRound);
        require(round == playedRound + 1 && round <= 3 && SndBombClientInput.number(state, "roundsToWin", 0) == 2,
                "Final result fixture requires first to two wins");
        int red = SndBombClientInput.number(state, "redScore", -1);
        int blue = SndBombClientInput.number(state, "blueScore", -1);
        require(red == (round == 3 ? 1 : 0) && blue == (round > 1 ? 1 : 0), "Unexpected score in round " + round);
        playedRound = round;
        boolean localIsRed = SndBombClientInput.value(state, "team", "").equals("red");
        boolean localWinsRound = localIsRed == (round > 1);
        waitingForBlackout = !localWinsRound && round == 3;
        boolean delayTeammate = waitingForBlackout;
        SndHudProbe.server(mc, () -> {
            var local = mc.getSingleplayerServer().getPlayerList().getPlayer(mc.player.getUUID());
            // The deployed fixture has one spawn per team. Keep other players away from the local camera.
            stand(room, local, 8, 6, 0);
            positionPeers(room, peers);
            local.lookAt(EntityAnchorArgument.Anchor.EYES, new Vec3(8.5, 80.5, 10.5));
            String losingTeam = round == 1 ? "red" : "blue";
            ServerPlayer killer = localWinsRound ? local : peers.get(1);
            if (!localWinsRound) SndHudProbe.eliminate(local, killer);
            for (var peer : peers) {
                if (room.getMapTeams().getTeamByPlayer(peer).orElseThrow().name.equals(losingTeam)
                        && !(delayTeammate && peer == peers.get(0))) SndHudProbe.eliminate(peer, killer);
            }
        });
        return false;
    }

    private static void positionPeers(SndMap room, List<ServerPlayer> peers) {
        stand(room, peers.get(0), 10, 6, 35);
        stand(room, peers.get(1), 6, 10, -140);
        stand(room, peers.get(2), 9, 10, 160);
        int next = 3;
        for (var pos : BlockPos.betweenClosed(5, 80, 7, 11, 80, 11)) {
            if (next == peers.size()) break;
            if (pos.equals(peers.get(1).blockPosition()) || pos.equals(peers.get(2).blockPosition())) continue;
            var player = peers.get(next);
            var spot = new SpawnPointData(player.serverLevel().dimension(), pos.immutable(), 180, 0);
            if (!SndDeployment.safeGround(player.serverLevel(), spot) || !room.teleportToPoint(player, spot)) continue;
            player.setDeltaMovement(Vec3.ZERO);
            next++;
        }
        require(next == peers.size(), "Insufficient safe fixture positions for the full teams");
    }

    private static void stand(SndMap room, ServerPlayer player, int x, int z, float yaw) {
        var spot = new SpawnPointData(player.serverLevel().dimension(), new BlockPos(x, 80, z), yaw, 0);
        require(room.teleportToPoint(player, spot), "Unsafe fixture position " + spot.getPosition());
        player.setDeltaMovement(Vec3.ZERO);
    }

    void frame(Minecraft mc, List<ServerPlayer> peers, Map<String, Object> evidence) throws Exception {
        if (mc.screen != null || mc.getOverlay() != null || mc.player == null) return;
        var state = SndBombClientInput.snapshot().orElse(null);
        if (state == null) return;
        if (waitingForBlackout && state.phaseKey().equals("PLAYING") && SndSpectatorClient.hidesHud()) {
            var blackFrame = SndSpectatorClient.class.getDeclaredField("blackFrameRendered");
            blackFrame.setAccessible(true);
            if (!blackFrame.getBoolean(null)) return;
            SndHudProbe.recordSummaryScene(mc, "final-before-defeat-black", false);
            waitingForBlackout = false;
            SndHudProbe.server(mc, () -> SndHudProbe.eliminate(peers.get(0), peers.get(1)));
        } else if (state.phaseKey().equals("ROUND_END") || state.phaseKey().equals("ENDED")) {
            captureResult(mc, peers, evidence, state);
        } else if (state.phaseKey().equals("WAITING") && playedRound == 3 && !sawWaitingFrame) {
            require(sampledRound == 3 && capturedStages == stages.size(), "Missing final result frames");
            if (!recoveryChecked || mc.player.tickCount < lobbyFrameAfterTick
                    || mc.getCameraEntity() != mc.player || SndSpectatorClient.controlled()) return;
            SndHudProbe.recordSummaryScene(mc, "final-returned-to-lobby", true);
            sawWaitingFrame = true;
        }
    }

    private void captureResult(Minecraft mc, List<ServerPlayer> peers, Map<String, Object> evidence,
                               ModeRuntimeStateSnapshot state) throws Exception {
        boolean finalResult = state.phaseKey().equals("ENDED");
        int round = SndBombClientInput.number(state, "round", 0);
        String name = finalResult ? "final" : "round-" + round;
        int duration = SndBombClientInput.number(state, finalResult ? "matchResultTicks" : "roundResultTicks", 0);
        float now = mc.player.tickCount + mc.getFrameTime();
        if (round != sampledRound) {
            require(round == playedRound && finalResult == (round == 3), "Unexpected result phase or round");
            require(duration == (finalResult ? 250 : 120), "Wrong result duration for " + name + ": " + duration);
            stages = finalResult ? MATCH : ROUND;
            sampledRound = round;
            firstFrameTick = now;
            capturedStages = 0;
        }
        if (capturedStages == stages.size()) return;
        float elapsed = now - firstFrameTick;
        var sample = stages.get(capturedStages);
        if (elapsed < sample.tick() && (!sample.name().equals("last") || state.remainingTimeTicks() > 6)) return;
        if (sample.name().equals("stable")) {
            if (Boolean.getBoolean("snd.hud.smallResult"))
                require(mc.getWindow().getGuiScaledWidth() == 320 && mc.getWindow().getGuiScaledHeight() == 240,
                        "Small result fixture did not reach GUI 320 x 240");
            int redScore = round - 1, blueScore = 1;
            String winner = round == 1 ? "blue" : "red";
            require(SndBombClientInput.value(state, "roundWinner", "").equals(winner)
                            && SndBombClientInput.number(state, "redScore", -1) == redScore
                            && SndBombClientInput.number(state, "blueScore", -1) == blueScore, "Incorrect result score");
            String reason = SndHudProbe.checkResultReason(state, redScore == 0 ? "attackers_eliminated" : "defenders_eliminated");
            evidence.put(name + "Result", Map.of("reason", reason, "red", redScore, "blue", blueScore, "winner", winner,
                    "viewerTeam", SndBombClientInput.value(state, "team", ""), "durationTicks", duration,
                    "guiWidth", mc.getWindow().getGuiScaledWidth(), "guiHeight", mc.getWindow().getGuiScaledHeight()));
            checkStandings(mc, peers, state, evidence, name, redScore, blueScore);
        }
        String label = name + "-" + sample.name();
        SndHudProbe.recordSummaryScene(mc, label, true);
        evidence.put(label + "ElapsedTicks", elapsed);
        evidence.put(label + "SnapshotRemainingTicks", state.remainingTimeTicks());
        capturedStages++;
    }

    private void checkStandings(Minecraft mc, List<ServerPlayer> peers, ModeRuntimeStateSnapshot state,
                                Map<String, Object> evidence, String scene, int redScore, int blueScore) {
        boolean redViewer = SndBombClientInput.value(state, "team", "").equals("red");
        String local = mc.player.getGameProfile().getName();
        var roster = ClientMatchState.teamPlayersSnapshot();
        var scores = new LinkedHashMap<String, Object>();
        for (String team : List.of("red", "blue")) {
            boolean red = team.equals("red");
            boolean own = red == redViewer;
            String leader = own ? local : peers.get(1).getGameProfile().getName();
            var rows = roster.getOrDefault(team, List.of());
            require(rows.size() == SndMap.TEAM_LIMIT && rows.stream().map(p -> p.uuid()).distinct().count() == rows.size(),
                    "Missing players in " + scene + " standings for " + team);
            for (var row : rows) {
                int kills = row.name().equals(leader) ? SndMap.TEAM_LIMIT * (red ? redScore : blueScore) : 0;
                require(row.kills() == kills && row.deaths() == (red ? blueScore : redScore),
                        "Incorrect cumulative stats on " + scene + " for " + row);
            }
            scores.put(team, rows.stream().map(p -> Map.of("name", p.name(), "kills", p.kills(), "deaths", p.deaths(),
                    "maxKillStreak", p.maxKillStreak())).toList());
        }
        evidence.put(scene + "Standings", scores);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
