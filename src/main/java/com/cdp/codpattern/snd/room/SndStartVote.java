package com.cdp.codpattern.snd.room;

import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.app.match.port.VoteControlPort;
import com.cdp.codpattern.app.match.runtime.RoomStartCoordinator;
import com.cdp.codpattern.app.match.runtime.vote.RoomVoteEngine;
import com.cdp.codpattern.app.match.runtime.vote.RoomVoteEngine.FailureReason;
import com.cdp.codpattern.network.match.VoteDialogPacket;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

/** A room's whole ready roster must explicitly accept the same start vote, including its initiator. */
final class SndStartVote implements VoteControlPort, RoomVoteEngine.Policy<String>, RoomVoteEngine.Listener<String> {
    // The packet has no room key. Keep our IDs distinct across rooms and away from core's counters starting at one.
    private static final AtomicLong WIRE_SEQUENCE = new AtomicLong(1L << 40);
    private final SndMap map;
    private final SndRounds rounds;
    private final RoomVoteEngine<String> engine = new RoomVoteEngine<>(this, this);
    private record Vote(long engineId, long wireId, Set<UUID> members, RoomStartCoordinator.Request start) { }
    private Vote active;
    private Vote approved;

    SndStartVote(SndMap map, SndRounds rounds) {
        this.map = map;
        this.rounds = rounds;
    }

    OptionalLong activeId() { return active == null ? OptionalLong.empty() : OptionalLong.of(active.wireId()); }

    @Override public boolean initiateStartVote(UUID initiator) {
        if (initiator == null) return false;
        if (active == null && rounds.startProblem(rounds.members()) == null
                && map.checkGameHasPlayer(initiator) && !rounds.validStartDeployment()) return false;
        return engine.initiate("START", initiator);
    }
    @Override public boolean initiateEndVote(UUID initiator) { return false; }

    @Override public boolean submitVoteResponse(UUID playerId, long voteId, boolean accepted) {
        if (active == null || voteId != active.wireId()) {
            notifyPlayer(playerId, "message.codpattern.game.vote_expired");
            return false;
        }
        return engine.submit(playerId, active.engineId(), accepted);
    }

    @Override public RoomVoteEngine.StartDecision prepareStart(String kind, UUID initiator, boolean active) {
        var members = rounds.members();
        var voters = ids(members);
        if (initiator == null || !voters.contains(initiator)) return RoomVoteEngine.StartDecision.rejected(FailureReason.INITIATOR_NOT_MEMBER);
        if (active) return RoomVoteEngine.StartDecision.rejected(FailureReason.VOTE_IN_PROGRESS);
        FailureReason problem = rounds.startProblem(members);
        return problem == null ? RoomVoteEngine.StartDecision.accepted(voters) : RoomVoteEngine.StartDecision.rejected(problem);
    }
    @Override public int requiredVotes(String kind, int members) { return members; }
    @Override public int timeoutTicks(String kind) { return 15 * 20; }
    @Override public RoomVoteEngine.MemberDeparturePolicy memberDeparturePolicy(String kind) {
        return RoomVoteEngine.MemberDeparturePolicy.FAIL_ACTIVE_VOTE;
    }
    @Override public Optional<FailureReason> activeFailure(String kind, Set<UUID> voters) {
        var members = rounds.members();
        if (!voters.equals(ids(members))) return Optional.of(FailureReason.MEMBER_LEFT);
        return Optional.ofNullable(rounds.startProblem(members));
    }

    @Override public void onStartRejected(String kind, UUID initiator, FailureReason reason) {
        notifyPlayer(initiator, switch (reason) {
            case VOTE_IN_PROGRESS -> "message.codpattern.game.vote_in_progress";
            case PLAYERS_NOT_READY -> "message.codpattern.vote.players_not_ready";
            case NOT_WAITING -> "message.codpattern.game.already_started";
            default -> "message.codpattern.room.not_in_room";
        });
    }
    @Override public void onResponseRejected(UUID playerId, long voteId, FailureReason reason) {
        notifyPlayer(playerId, reason == FailureReason.ALREADY_VOTED
                ? "message.codpattern.game.already_voted" : "message.codpattern.game.vote_expired");
    }

    @Override public void onStarted(RoomVoteEngine.Snapshot<String> vote) {
        var service = map.termination();
        var generation = service.begin(map.roomId(), vote.members(), map.matchEndTeleportPoint().orElse(null));
        var request = service.starts().request(map.roomId(), generation).orElseThrow();
        active = new Vote(vote.voteId(), WIRE_SEQUENCE.incrementAndGet(), vote.members(), request);
        var voters = rounds.members();
        var initiator = map.getServerLevel().getServer().getPlayerList().getPlayer(vote.initiator());
        var dialog = new VoteDialogPacket(map.getMapName(), active.wireId(), vote.kind(), initiator.getScoreboardName(),
                vote.requiredVotes(), vote.totalMembers());
        // Core closes stale dialogs on snapshots outside START_VOTE. Publish that phase first.
        voters.forEach(map::syncRuntimeState);
        rounds.broadcast("message.codpattern.game.vote_initiated_start", initiator.getDisplayName());
        voters.forEach(p -> ModNetworkChannel.sendToPlayer(dialog, p));
    }
    @Override public void onProgress(RoomVoteEngine.Snapshot<String> vote) {
        rounds.broadcast("message.codpattern.game.vote_progress_start", vote.accepted().size(), vote.rejected().size(),
                vote.totalMembers(), vote.requiredVotes());
    }
    @Override public void onPassed(RoomVoteEngine.Snapshot<String> vote) {
        if (active == null || active.engineId() != vote.voteId()) return;
        approved = active;
        active = null;
        map.startGame();
    }
    // FPSMatch's public startGame entry only consumes a one-use authorization from the vote engine.
    void startApprovedMatch() {
        if (approved == null) return;
        var passed = approved;
        approved = null;
        map.termination().starts().confirm(passed.start(),
                () -> rounds.beginCountdown(passed.members(), passed.start().generation()));
    }
    @Override public void onFailed(RoomVoteEngine.Snapshot<String> vote, FailureReason reason) {
        if (active == null || active.engineId() != vote.voteId()) return;
        resolved(reason == FailureReason.TIMEOUT ? "message.codpattern.game.vote_timeout_start" : "message.codpattern.game.vote_failed");
    }
    void cancel() {
        if (active == null) return;
        engine.clear();
        resolved("message.codpattern.game.vote_failed");
    }
    void memberLeft(UUID id) { engine.memberDeparted(id); }
    void tick() { engine.tick(); }

    private void resolved(String key) {
        map.termination().starts().cancel(active.start());
        active = null;
        rounds.broadcast(key);
        rounds.members().forEach(map::syncRuntimeState);
    }
    private void notifyPlayer(UUID id, String key) {
        if (id == null) return;
        var player = map.getServerLevel().getServer().getPlayerList().getPlayer(id);
        if (player != null) player.sendSystemMessage(Component.translatable(key));
    }
    static Set<UUID> ids(List<ServerPlayer> members) {
        return members.stream().map(ServerPlayer::getUUID).collect(Collectors.toUnmodifiableSet());
    }
}
