package com.cdp.codpattern.snd.smoke;

import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.client.ClientMatchState;
import com.cdp.codpattern.fpsmatch.room.PlayerInfo;
import com.cdp.codpattern.snd.SndTheme;
import com.cdp.codpattern.snd.client.SndBombClientInput;
import com.cdp.codpattern.snd.client.SndSpectatorClient;
import com.cdp.codpattern.snd.hud.SndMatchResultHud;
import com.cdp.codpattern.snd.room.SndMap;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A normal vote and three real rounds. Red wins 2:1; the blue viewer enters the final from a black death frame. */
final class FinalResultClientProbe {
    private static final List<String> PAGES = List.of("outcome", "mvp-svp", "standings");
    private int playedRound, capturedPages;
    private int lobbyFrameAfterTick;
    private boolean waitingForBlackout, sawWaitingFrame, recoveryChecked;

    boolean tick(Minecraft mc, SndMap room, List<ServerPlayer> peers, Map<String, Object> evidence) {
        var state = SndBombClientInput.snapshot().orElse(null);
        if (state == null) return false;
        if (state.phaseKey().equals("WAITING") && capturedPages == PAGES.size() && !recoveryChecked) {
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
            // The deployed fixture has one spawn per team. Face the arena with four distinct standing positions.
            stand(room, local, 8, 6, 0);
            positionPeers(room, peers);
            local.lookAt(EntityAnchorArgument.Anchor.EYES, new Vec3(8.5, 80.5, 10.5));
            List<ServerPlayer> losers = localWinsRound ? peers.subList(1, 3) : List.of(local, peers.get(0));
            ServerPlayer killer = localWinsRound ? local : peers.get(1);
            SndHudProbe.eliminate(losers.get(0), killer);
            if (!delayTeammate) SndHudProbe.eliminate(losers.get(1), killer);
        });
        return false;
    }

    private static void positionPeers(SndMap room, List<ServerPlayer> peers) {
        stand(room, peers.get(0), 10, 6, 35);
        stand(room, peers.get(1), 6, 10, -140);
        stand(room, peers.get(2), 9, 10, 160);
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
        } else if (state.phaseKey().equals("ENDED")) {
            int page = SndMatchResultHud.pageIndex(state, mc.getFrameTime());
            int duration = SndBombClientInput.number(state, "matchResultTicks", 0);
            require(duration > 0, "Missing final presentation duration");
            // Sample around the middle of each page, after its fade-in.
            if (page != capturedPages || 6L * (duration - state.remainingTimeTicks()) < (2L * page + 1) * duration) return;
            require(SndBombClientInput.value(state, "roundWinner", "").equals("red")
                            && SndBombClientInput.number(state, "redScore", -1) == 2
                            && SndBombClientInput.number(state, "blueScore", -1) == 1,
                    "Expected red to win 2:1");
            if (page == 0) {
                boolean won = SndBombClientInput.value(state, "team", "").equals("red");
                require(duration == (won ? 300 : 100), "Unexpected finish duration in the two fixture profiles: " + duration);
                evidence.put("matchResultTicks", duration);
                evidence.put("finalScore", Map.of("red", 2, "blue", 1));
                evidence.put("viewerResult", won ? "victory" : "defeat");
                evidence.put("finalRoundReason", SndHudProbe.checkResultReason(state, "defenders_eliminated"));
            }
            if (page == 1) checkStandings(mc, peers, state, evidence);
            evidence.put(PAGES.get(page) + "RemainingTicks", state.remainingTimeTicks());
            int expectedAccent = "red".equals(SndBombClientInput.value(state, "team", ""))
                    ? SndTheme.FRIENDLY : SndTheme.HOSTILE;
            SndHudProbe.recordSummaryScene(mc, "final-" + PAGES.get(page), true, expectedAccent);
            capturedPages++;
        } else if (state.phaseKey().equals("WAITING") && playedRound == 3 && !sawWaitingFrame) {
            require(capturedPages == PAGES.size(), "Missing final result pages: observed " + capturedPages);
            if (!recoveryChecked || mc.player.tickCount < lobbyFrameAfterTick
                    || mc.getCameraEntity() != mc.player || SndSpectatorClient.controlled()) return;
            SndHudProbe.recordSummaryScene(mc, "final-returned-to-lobby", true);
            sawWaitingFrame = true;
        }
    }

    private void checkStandings(Minecraft mc, List<ServerPlayer> peers, ModeRuntimeStateSnapshot state,
                                Map<String, Object> evidence) {
        boolean redViewer = SndBombClientInput.value(state, "team", "").equals("red");
        String local = mc.player.getGameProfile().getName();
        var roster = ClientMatchState.teamPlayersSnapshot();
        var scores = new LinkedHashMap<String, Object>();
        for (String team : List.of("red", "blue")) {
            boolean red = team.equals("red");
            boolean own = red == redViewer;
            String leader = own ? local : peers.get(1).getGameProfile().getName();
            String teammate = peers.get(own ? 0 : 2).getGameProfile().getName();
            var rows = roster.getOrDefault(team, List.of());
            require(rows.size() == 2, "Missing players in final standings for " + team);
            PlayerInfo first = rows.get(0), second = rows.get(1);
            require(first.name().equals(leader) && first.kills() == (red ? 4 : 2) && first.deaths() == (red ? 1 : 2)
                            && second.name().equals(teammate) && second.kills() == 0 && second.deaths() == first.deaths(),
                    "Unexpected final standings for " + team + ": " + rows);
            scores.put(team, rows.stream().map(p -> Map.of("name", p.name(), "kills", p.kills(), "deaths", p.deaths(),
                    "maxKillStreak", p.maxKillStreak())).toList());
            evidence.put(red ? "expectedMvp" : "expectedSvp", leader);
        }
        evidence.put("finalStandings", scores);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
