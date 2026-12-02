package com.cdp.codpattern.snd.room;

import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.network.match.ModeRuntimeStatePacket;
import com.cdp.codpattern.app.match.ModeRoomBackedMap;
import com.cdp.codpattern.app.match.ModeRoomHandle;
import com.cdp.codpattern.app.match.editor.ModeEndTeleportSupport;
import com.cdp.codpattern.app.match.model.JoinRoomRequest;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.model.result.ModeOperationResult;
import com.cdp.codpattern.app.match.port.ModeRoomEvictionPort;
import com.cdp.codpattern.app.match.runtime.termination.ForceEndContext;
import com.cdp.codpattern.app.match.runtime.termination.ModeForceEndHandler;
import com.cdp.codpattern.app.match.runtime.termination.PlayerRecoveryExecutor;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.fpsmatch.room.CodTdmRoomManager;
import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.network.SndSpectatorNetwork;
import com.cdp.codpattern.snd.storage.SndDeployment;
import com.mojang.logging.LogUtils;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;
import com.phasetranscrystal.fpsmatch.core.map.EndTeleportMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.scores.Team;
import org.slf4j.Logger;

import java.util.Optional;
import java.util.OptionalLong;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public final class SndMap extends BaseMap implements ModeRoomBackedMap, EndTeleportMap<SndMap>,
        ModeRoomEvictionPort, ModeForceEndHandler {
    public static final int TEAM_LIMIT = 6;
    private static final String RESTORE_INVULNERABLE_ABILITY = "codpattern_snd:invulnerable_ability";
    private static final Logger LOGGER = LogUtils.getLogger();
    private final RoomId roomId;
    private final SndRoom room;
    private final ModeRoomHandle handle;
    private SndDeployment deployment = SndDeployment.EMPTY;
    private UUID deploymentVersion = UUID.randomUUID();
    final SndRounds rounds;

    public SndMap(ServerLevel level, String mapName, AreaData area) {
        super(level, mapName, area, SndAddon.GAME_TYPE);
        roomId = RoomId.of(getGameType(), mapName);
        addTeam("red", TEAM_LIMIT).getPlayerTeam().setNameTagVisibility(Team.Visibility.HIDE_FOR_OTHER_TEAMS);
        addTeam("blue", TEAM_LIMIT).getPlayerTeam().setNameTagVisibility(Team.Visibility.HIDE_FOR_OTHER_TEAMS);
        rounds = new SndRounds(this);
        room = new SndRoom(this);
        handle = ModeRoomHandle.builder(roomId, room, room)
                .withTeam(room).withRoster(room.roster).withReady(rounds).withVote(rounds.vote).withRespawnPolicy(rounds)
                .withTick(rounds).withCombatEvents(rounds).withKitDistribution(rounds).withRuntimeState(rounds)
                .withMapEdit(ModeEndTeleportSupport.editor(this::matchEndTeleportPoint, this::setMatchEndTeleportPoint))
                .build();
    }

    @Override public String getGameType() { return SndAddon.GAME_TYPE; }
    @Override public SndMap getMap() { return this; }
    @Override public ModeRoomHandle roomHandle() { return handle; }
    public RoomId roomId() { return roomId; }
    public SndDeployment deployment() { return deployment; }
    public UUID deploymentVersion() { return deploymentVersion; }
    public boolean isPreparing() { return rounds.preparing(); }
    public boolean isRoundResolved() { return rounds.roundResolved(); }
    public boolean isActiveCombat() { return rounds.activeCombat(); }
    public boolean isAliveParticipant(UUID id) { return rounds.canFight(id); }
    public boolean canReceiveDamage(ServerPlayer victim, ServerPlayer attacker) { return rounds.canReceiveDamage(victim, attacker); }
    public boolean isAttacker(ServerPlayer player) { return rounds.isAttacker(player); }
    public UUID matchGeneration() { return rounds.matchGeneration(); }
    public int currentRound() { return rounds.currentRound(); }
    public OptionalLong activeStartVoteId() { return rounds.vote.activeId(); }
    void syncRuntimeState(ServerPlayer viewer) {
        ModNetworkChannel.sendToPlayer(new ModeRuntimeStatePacket(rounds.runtimeStateSnapshot(viewer)), viewer);
    }
    public boolean isBombInteracting(UUID player) { return rounds.bomb.interacting(player); }
    public boolean isBombMovementBlocked(ServerPlayer player) { return rounds.bomb.movementBlocked(player); }
    public boolean isSpectatorControlled(ServerPlayer player) { return rounds.spectators.controlled(player); }
    public Optional<SndSpectatorNetwork.State> spectatorState(ServerPlayer player) { return rounds.spectators.state(player); }
    public void enforceSpectatorCamera(ServerPlayer player) {
        if (player != null && getServerLevel().getServer().isSameThread()) rounds.spectators.enforce(player);
    }
    public void spectatorInput(ServerPlayer player, UUID generation, int round, UUID session, long sequence,
                               int direction, boolean blackoutReady) {
        if (player != null && getServerLevel().getServer().isSameThread())
            rounds.spectators.input(player, generation, round, session, sequence, direction, blackoutReady);
    }
    public void bombInput(ServerPlayer player, UUID generation, int round, long sequence, SndBomb.Input input) {
        if (player != null && getServerLevel().getServer().isSameThread())
            rounds.bomb.input(player, generation, round, sequence, input);
    }
    public boolean isDeploymentEditable() { return rounds.waiting() && !recoveryBlocked(); }
    public void replaceDeployment(SndDeployment value) {
        Objects.requireNonNull(value);
        if (value.equals(deployment)) return;
        if (!rounds.waiting()) throw new IllegalStateException("Deployment is locked during a match");
        deployment = value;
        deploymentVersion = UUID.randomUUID();
        rounds.clearReady();
    }
    public Optional<SpawnPointData> matchEndTeleportPoint() { return deployment.endPoint(); }
    @Override public void setMatchEndTeleportPoint(SpawnPointData point) {
        replaceDeployment(deployment.withEndPoint(Optional.ofNullable(point)));
    }

    RoomTerminationService termination() {
        return RoomTerminationService.get(getServerLevel().getServer());
    }

    @Override public ModeForceEndHandler forceEndHandler() { return this; }

    @Override
    public ModeOperationResult<Void> stop(ForceEndContext context) {
        isStart = false;
        rounds.stop();
        return ModeOperationResult.success(null);
    }

    @Override
    public ModeOperationResult<Void> cleanup(ForceEndContext context) {
        // Force End restores players and keeps the roster. Only the deletion coordinator evicts it.
        CodTdmRoomManager.getInstance().markRoomListDirty();
        return ModeOperationResult.success(null);
    }

    @Override
    public Set<UUID> deletionMembers() {
        return Set.copyOf(getMapTeams().getJoinedPlayersWithSpec());
    }

    @Override
    public void evictRecoveredMember(UUID playerId) {
        if (!getMapTeams().removePlayer(playerId)) return;
        rounds.removeMember(playerId);
        CodTdmRoomManager.getInstance().markRoomListDirty();
        syncToClient();
    }

    @Override public void join(ServerPlayer player) { room.join(player, JoinRoomRequest.autoTeam()); }
    @Override public void join(String team, ServerPlayer player) { room.join(player, JoinRoomRequest.team(team)); }
    @Override public void joinSpec(ServerPlayer player) { room.join(player, JoinRoomRequest.spectatorOnly()); }

    void admit(String team, ServerPlayer player) {
        super.join(team, player);
        // The core captures Entity.Invulnerable but not a custom ability that survives entering Adventure.
        if (checkGameHasPlayer(player) && player.getAbilities().invulnerable)
            termination().registerCustom(player, RESTORE_INVULNERABLE_ABILITY, "true");
    }
    public static void registerPlayerRecovery() {
        PlayerRecoveryExecutor.register(RESTORE_INVULNERABLE_ABILITY, (player, saved) -> {
            player.getAbilities().invulnerable = Boolean.parseBoolean(saved);
            player.onUpdateAbilities();
        });
    }

    @Override
    public void leave(ServerPlayer player) {
        if (player == null || (!checkGameHasPlayer(player) && !checkSpecHasPlayer(player))) return;
        UUID generation = termination().generation(roomId);
        rounds.beforeLeave(player);
        super.leave(player);
        rounds.removeMember(player.getUUID());
        CodTdmRoomManager.getInstance().markRoomListDirty();
        if (getMapTeams().getJoinedPlayersWithSpec().isEmpty()) {
            termination().finish(this, generation, "ROOM_EMPTY");
        }
        syncToClient();
    }

    @Override
    public void onPlayerLoggedOut(ServerPlayer player) {
        try {
            leave(player);
        } catch (IllegalStateException failure) {
            // Core retries pending player recovery on login; keep the team entry until recovery succeeds.
            logLeaveFailure(player, failure);
        }
    }

    void logLeaveFailure(ServerPlayer player, IllegalStateException failure) {
        LOGGER.warn("Could not finish leaving S&D room {} for {}", roomId.encode(), player.getUUID(), failure);
    }

    @Override public void syncToClient() { room.roster.sync(); }
    @Override public void startGame() { rounds.vote.startApprovedMatch(); }
    @Override public boolean victoryGoal() { return false; }
    @Override public void victory() { }
    @Override public void resetGame() { termination().finishNormally(this); }
}
