package com.cdp.codpattern.snd.room;

import com.cdp.codpattern.app.backpack.service.BackpackDistributor;
import com.cdp.codpattern.app.match.model.*;
import com.cdp.codpattern.app.match.port.*;
import com.cdp.codpattern.app.match.runtime.MatchOpeningTiming;
import com.cdp.codpattern.app.match.runtime.ready.DefaultReadyStateService;
import com.cdp.codpattern.app.match.runtime.vote.RoomVoteEngine.FailureReason;
import com.cdp.codpattern.app.tdm.service.CombatRegenService;
import com.cdp.codpattern.app.tdm.service.WarmupMovementLockService;
import com.cdp.codpattern.config.backpack.BackpackConfigRepository;
import com.cdp.codpattern.config.path.ConfigPath;
import com.cdp.codpattern.config.tdm.CodTdmConfig;
import com.cdp.codpattern.config.weaponfilter.WeaponFilterConfigRepository;
import com.cdp.codpattern.core.refit.AttachmentEditSessionManager;
import com.cdp.codpattern.core.throwable.ThrowableInventoryService;
import com.cdp.codpattern.fpsmatch.room.CodTdmRoomManager;
import com.cdp.codpattern.snd.SndMatchRules;
import com.cdp.codpattern.snd.c4.SndC4Content;
import com.cdp.codpattern.snd.network.SndKillFeedNetwork;
import com.cdp.codpattern.snd.storage.SndDeployment;
import com.mojang.logging.LogUtils;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import com.phasetranscrystal.fpsmatch.core.map.SpawnSafetyValidator;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

import java.util.*;

/** One referee per room. Only the core room tick route advances the round clock. */
final class SndRounds implements ReadyStatePort, ModeRoomTickPort, ModeCombatEventPort,
        ModeRespawnPolicyPort, ModeKitDistributionPort, ModeRuntimeStatePort {
    private enum Phase { WAITING, COUNTDOWN, WARMUP, PLAYING, ROUND_RESOLVED, ROUND_END, ENDED }
    private static final int RESULT_DELAY_TICKS = 40;

    private final SndMap map;
    final SndBomb bomb;
    final SndSpectators spectators;
    final SndStartVote vote;
    final SndMatchStats stats = new SndMatchStats();
    private final Map<UUID, Boolean> readyFlags = new HashMap<>();
    private final DefaultReadyStateService ready;
    private final Set<UUID> roundPlayers = new LinkedHashSet<>();
    private final Set<UUID> alive = new HashSet<>();
    private final Map<UUID, Integer> combatRegenCooldowns = new HashMap<>();
    private record Anchor(ServerLevel level, Vec3 position) { }
    private final Map<UUID, Anchor> warmupAnchors = new HashMap<>();
    private Phase phase = Phase.WAITING;
    private SndMatchRules rules;
    private UUID generation;
    private long deadline;
    private int round;
    private int redScore;
    private int blueScore;
    private int redTotal;
    private int blueTotal;
    private String winner = "";
    private String roundReason = "";

    SndRounds(SndMap map) {
        this.map = map;
        bomb = new SndBomb(map);
        spectators = new SndSpectators(map, player -> members().stream()
                .filter(other -> alive.contains(other.getUUID()) && team(other).equals(team(player))).toList());
        ready = new DefaultReadyStateService(readyFlags, id -> map.checkGameHasPlayer(id)
                && !map.recoveryBlocked() && (waiting() || initialPreparation()));
        vote = new SndStartVote(map, this);
    }

    @Override public RoomId roomId() { return map.roomId(); }
    @Override public String gameType() { return map.getGameType(); }
    @Override public String mapName() { return map.getMapName(); }
    @Override public String modeDisplayNameKey() { return "mode.codpattern_snd.name"; }
    boolean waiting() { return phase == Phase.WAITING; }
    boolean playing() { return phase == Phase.PLAYING; }
    boolean ended() { return phase == Phase.ENDED; }
    boolean showingResult() { return phase == Phase.ROUND_END || ended(); }
    boolean roundResolved() { return phase == Phase.ROUND_RESOLVED; }
    boolean preparing() { return phase == Phase.COUNTDOWN || phase == Phase.WARMUP; }
    boolean activeCombat() { return playing() && currentMatch(); }
    boolean isAttacker(ServerPlayer player) { return player != null && team(player).equals(attackers()); }
    Optional<Vec3> spectatorBombTarget(ServerPlayer viewer) {
        if (!activeCombat() || !bomb.planted()) return Optional.empty();
        return map.getMapTeams().getTeamByPlayer(viewer)
                .filter(t -> t.name.equals(attackers()) && Collections.disjoint(t.getPlayerList(), alive))
                .flatMap(t -> bomb.plantedPosition());
    }
    UUID matchGeneration() { return generation; }
    int currentRound() { return round; }
    private boolean initialPreparation() { return phase == Phase.COUNTDOWN || (phase == Phase.WARMUP && round == 1); }
    boolean canAdmit() { return waiting() || playing() || phase == Phase.ROUND_END
            || (roundResolved() && !matchWonAfterRound()); }
    boolean canFight(UUID id) { return playing() && alive.contains(id) && currentMatch(); }
    String lobbyPhase() { return roundResolved() || phase == Phase.ROUND_END ? "PLAYING" : phase.name(); }
    int remainingTicks() { return (int)Math.max(0, (playing() && bomb.planted() ? bomb.fuseDeadline() : deadline) - now()); }
    Map<String, Integer> scores() { return Map.of("red", redScore, "blue", blueScore); }
    Map<UUID, Boolean> readySnapshot() { return Map.copyOf(readyFlags); }
    void clearReady() { ready.clear(); vote.cancel(); }
    private long now() { return map.getServerLevel().getServer().overworld().getGameTime(); }
    private boolean currentMatch() {
        return generation != null && !map.recoveryBlocked() && map.termination().valid(roomId(), generation);
    }
    private static String attackers(int round) { return round > 0 && (round - 1) / 3 % 2 == 1 ? "blue" : "red"; }
    private String attackers() { return attackers(round); }
    private String defenders() { return "red".equals(attackers()) ? "blue" : "red"; }
    private String team(ServerPlayer p) {
        return map.getMapTeams().getTeamByPlayer(p).map(t -> t.name).orElse("");
    }
    private List<ServerPlayer> onlineRoster() {
        var players = map.getServerLevel().getServer().getPlayerList();
        return map.getMapTeams().getJoinedUUID().stream().map(players::getPlayer).filter(Objects::nonNull).toList();
    }
    List<ServerPlayer> members() {
        return onlineRoster().stream().filter(p -> !map.termination().playerPending(p.getUUID())).toList();
    }
    void broadcast(String key, Object... args) {
        Component text = Component.translatable(key, args);
        members().forEach(p -> p.sendSystemMessage(text));
    }
    private void onBombPlanted(List<ServerPlayer> members) {
        var sound = SndC4Content.PLANT_ALERT.getHolder().orElseThrow();
        for (ServerPlayer viewer : members) {
            map.syncRuntimeState(viewer);
            if (team(viewer).equals(defenders())) {
                viewer.connection.send(new ClientboundSoundEntityPacket(sound, SoundSource.PLAYERS,
                        viewer.getCamera(), 1F, 1F, viewer.getRandom().nextLong()));
            }
        }
    }
    private Component side(String id) { return Component.translatable("team.codpattern_snd." + id); }
    private void refresh() {
        CodTdmRoomManager.getInstance().markRoomListDirty();
        map.syncToClient();
    }
    private void phase(Phase value, int ticks) {
        Phase previous = phase;
        if (previous == Phase.PLAYING && value != Phase.PLAYING) combatRegenCooldowns.clear();
        phase = value;
        deadline = ticks == 0 ? 0 : now() + ticks;
        refresh();
        if (value == Phase.ROUND_RESOLVED || previous == Phase.ROUND_RESOLVED || value == Phase.ENDED || previous == Phase.ENDED
                || value == Phase.ROUND_END || previous == Phase.ROUND_END || value == Phase.COUNTDOWN
                || previous == Phase.COUNTDOWN || (previous == Phase.WARMUP && value == Phase.WAITING))
            members().forEach(map::syncRuntimeState);
    }

    void onAdmitted(ServerPlayer p) {
        initializeReadyState(p);
        if (!waiting()) spectators.beginWaiting(p);
    }
    @Override public void initializeReadyState(ServerPlayer p) {
        ready.initialize(p.getUUID());
        vote.cancel(); // Admission or a team switch changes the electorate that agreed to play.
    }
    @Override public boolean setPlayerReady(ServerPlayer p, boolean value) {
        if (p == null || !ready.setReady(p.getUUID(), value).accepted()) return false;
        if (!value) {
            vote.cancel();
            if (initialPreparation()) cancelStart("message.codpattern_snd.start_cancelled", "START_CANCELLED");
        }
        refresh();
        if (waiting()) members().forEach(map::syncRuntimeState);
        return true;
    }
    void beforeLeave(ServerPlayer player) {
        vote.memberLeft(player.getUUID());
        if (generation != null) SndKillFeedNetwork.clear(player, roomId().encode());
        bomb.removePlayer(player);
        spectators.clear(player);
        if (AttachmentEditSessionManager.hasSession(player.getUUID()))
            AttachmentEditSessionManager.abortSession(player, "snd_leave");
        WarmupMovementLockService.unlock(player);
        warmupAnchors.remove(player.getUUID());
        removeFromCombat(player.getUUID());
    }
    void removeMember(UUID id) {
        vote.memberLeft(id);
        spectators.remove(id);
        ready.remove(id);
        removeFromCombat(id);
        roundPlayers.remove(id);
        warmupAnchors.remove(id);
    }
    private void removeFromCombat(UUID id) {
        alive.remove(id);
        stats.endStreak(id);
        CombatRegenService.clearPlayerCooldown(combatRegenCooldowns, id);
    }

    FailureReason startProblem(List<ServerPlayer> members) {
        if (!waiting() || map.recoveryBlocked()) return FailureReason.NOT_WAITING;
        if (members.isEmpty()) return FailureReason.EMPTY_SNAPSHOT;
        if (members.size() != map.getMapTeams().getJoinedUUID().size() || !ready.areAllReady(SndStartVote.ids(members)))
            return FailureReason.PLAYERS_NOT_READY;
        return null;
    }
    boolean validStartDeployment() {
        List<String> problems = map.deployment().problems(map);
        if (problems.isEmpty()) return true;
        broadcast("message.codpattern_snd.invalid_map", Component.translatable(problems.get(0)));
        clearReady();
        refresh();
        return false;
    }
    boolean beginCountdown(Set<UUID> voters, UUID approvedGeneration) {
        List<ServerPlayer> members = members();
        if (startProblem(members) != null || !voters.equals(SndStartVote.ids(members)) || !validStartDeployment()) {
            broadcast("message.codpattern.game.vote_failed");
            members.forEach(map::syncRuntimeState);
            return false;
        }
        try {
            generation = approvedGeneration;
            rules = SndMatchRules.current();
            map.isStart = true;
            for (ServerPlayer player : members) {
                closeRefit(player);
                player.stopUsingItem();
                ThrowableInventoryService.abortSession(player, true);
            }
            broadcast("message.codpattern.game.vote_passed");
            phase(Phase.COUNTDOWN, MatchOpeningTiming.beforeTeleportTicks());
            return true;
        } catch (RuntimeException error) {
            abort(error, "START_FAILED");
            return false;
        }
    }
    private void startWarmup(List<ServerPlayer> members) {
        spectators.clearAll();
        round++;
        winner = "";
        roundReason = "";
        bomb.clear();
        roundPlayers.clear();
        alive.clear();
        redTotal = blueTotal = 0;
        warmupAnchors.clear();
        // Complete validation for the whole roster before moving anyone or replacing equipment.
        Map<ServerPlayer, SpawnPointData> spawns = new LinkedHashMap<>();
        for (ServerPlayer p : members) {
            boolean attack = team(p).equals(attackers());
            List<SpawnPointData> choices = attack ? map.deployment().attackSpawns() : map.deployment().defendSpawns();
            int offset = (int)spawns.keySet().stream().filter(other -> team(other).equals(team(p))).count();
            SpawnPointData chosen = null;
            for (int i = 0; i < choices.size(); i++) {
                var candidate = choices.get((offset + i) % choices.size());
                if (SndDeployment.safeGround(map.getServerLevel(), candidate)
                        && SpawnSafetyValidator.isSafe(map.getServerLevel(), p, candidate)) {
                    chosen = candidate;
                    break;
                }
            }
            if (chosen == null) throw new IllegalStateException("No safe " + (attack ? "attacker" : "defender") + " spawn");
            spawns.put(p, chosen);
        }
        for (var entry : spawns.entrySet()) {
            ServerPlayer p = entry.getKey();
            closeRefit(p);
            p.stopUsingItem();
            ThrowableInventoryService.abortSession(p, true);
            p.setCamera(p);
            p.setGameMode(GameType.ADVENTURE);
            if (p.gameMode.getGameModeForPlayer() != GameType.ADVENTURE)
                throw new IllegalStateException("Cannot prepare a spectator for combat: " + p.getScoreboardName());
            p.stopRiding();
            if (!map.teleportToPoint(p, entry.getValue())) throw new IllegalStateException("Spawn became unavailable");
            p.setHealth(p.getMaxHealth());
            p.getFoodData().setFoodLevel(20);
            lockPosition(p);
            roundPlayers.add(p.getUUID());
        }
        phase(Phase.WARMUP, round == 1 ? rules.firstWarmupTicks() : rules.warmupTicks());
        broadcast("message.codpattern_snd.round_start", round, side(attackers()));
    }
    private void openRound() {
        var participants = members().stream().filter(p -> roundPlayers.contains(p.getUUID())).toList();
        var server = map.getServerLevel().getServer();
        Objects.requireNonNull(WeaponFilterConfigRepository.loadOrCreate(ConfigPath.SERVER_FILTER.getPath(server)));
        for (ServerPlayer p : participants) {
            var data = BackpackConfigRepository.loadOrCreatePlayer(p.getUUID().toString(), ConfigPath.SERVERBACKPACK.getPath(server));
            if (data == null || data.getBackpacks_MAP() == null || data.getBackpacks_MAP().isEmpty())
                throw new IllegalStateException("No backpack available for " + p.getScoreboardName());
        }
        for (ServerPlayer p : participants) {
            closeRefit(p);
            map.termination().registerRoundInventory(p);
            BackpackDistributor.distributeBackpackItemsSilently(p);
            WarmupMovementLockService.unlock(p);
            // These are separate vanilla checks before room damage callbacks. Combatants must pass both.
            p.setInvulnerable(false);
            if (p.getAbilities().invulnerable) {
                p.getAbilities().invulnerable = false;
                p.onUpdateAbilities();
            }
            alive.add(p.getUUID());
            stats.enterRound(p, team(p));
        }
        // Freeze the number of lives issued. A disconnect costs a life but keeps its HUD slot.
        redTotal = aliveCount("red", participants);
        blueTotal = aliveCount("blue", participants);
        phase(Phase.PLAYING, rules.actionTicks());
        bomb.start(generation, round, rules);
        warmupAnchors.clear();
        if (round == 1) {
            var duration = new ClientboundSetTitlesAnimationPacket(4, 42, 16);
            var title = new ClientboundSetTitleTextPacket(Component.translatable(modeDisplayNameKey()));
            var objective = new ClientboundSetSubtitleTextPacket(Component.translatable("message.codpattern_snd.match_objective", rules.roundsToWin()));
            for (ServerPlayer p : participants) {
                map.syncRuntimeState(p);
                p.connection.send(duration);
                p.connection.send(title);
                p.connection.send(objective);
                p.playNotifySound(SoundEvents.NOTE_BLOCK_PLING.get(), SoundSource.PLAYERS, 0.9F, 1.0F);
            }
        }
    }
    private void lockPosition(ServerPlayer player) {
        WarmupMovementLockService.lock(player);
        warmupAnchors.put(player.getUUID(), new Anchor(player.serverLevel(), player.position()));
        holdWarmupPosition(player);
    }
    private void holdWarmupPosition(ServerPlayer player) {
        Anchor anchor = warmupAnchors.get(player.getUUID());
        if (anchor == null) return;
        player.stopRiding();
        player.setSprinting(false);
        player.setDeltaMovement(Vec3.ZERO);
        player.fallDistance = 0;
        Vec3 pos = anchor.position();
        if (player.serverLevel() != anchor.level() || player.position().distanceToSqr(pos) > 1.0E-8) {
            player.teleportTo(anchor.level(), pos.x, pos.y, pos.z, player.getYRot(), player.getXRot());
        }
    }
    private static void closeRefit(ServerPlayer p) {
        if (AttachmentEditSessionManager.hasSession(p.getUUID())) AttachmentEditSessionManager.abortSession(p, "snd_round");
    }
    private void cancelStart(String key, String reason) {
        broadcast(key);
        map.termination().finish(map, generation, reason);
    }
    private void abort(RuntimeException error, String reason) {
        LogUtils.getLogger().error("S&D room {} could not start round {}", roomId(), round, error);
        clearReady();
        cancelStart("message.codpattern_snd.round_aborted", reason);
    }
    @Override public void tick(ModeRoomTickContext context) {
        if (!roomId().equals(context.roomId())) return;
        if (map.recoveryBlocked()) { vote.cancel(); return; }
        if (waiting()) { vote.tick(); return; }
        if (!currentMatch()) return;
        try {
            var members = members();
            if (members.isEmpty()) { map.termination().finish(map, generation, "ROOM_EMPTY"); return; }
            if (phase == Phase.WARMUP) members.forEach(this::holdWarmupPosition);
            spectators.tick(members);
            if (playing()) {
                // Expiring the action clock outranks completing a plant on this same tick.
                if (!bomb.planted() && now() >= deadline) {
                    winRound(defenders(), "timeout");
                    return;
                }
                var outcome = bomb.tick();
                if (outcome == SndBomb.Outcome.PLANTED) onBombPlanted(members);
                if (outcome == SndBomb.Outcome.EXPLODED) winRound(attackers(), "exploded");
                else if (outcome == SndBomb.Outcome.DEFUSED) winRound(defenders(), "defused");
                else if (bothTeamsParticipating(members)) {
                    // The remaining defenders must defuse even after every attacker has died.
                    if (!bomb.planted() && aliveCount(attackers(), members) == 0) winRound(defenders(), "elimination");
                    else if (aliveCount(defenders(), members) == 0) winRound(attackers(), "elimination");
                }
                CombatRegenService.tick(combatRegenCooldowns, members, Set.of(), playing(), CodTdmConfig.getConfig());
                return;
            }
            if (now() < deadline) return;
            switch (phase) {
                case COUNTDOWN, ROUND_END -> startWarmup(members);
                case WARMUP -> openRound();
                case ROUND_RESOLVED -> publishRoundResult();
                case ENDED -> map.termination().finish(map, generation, "NORMAL_END");
                default -> { }
            }
        } catch (RuntimeException error) { abort(error, initialPreparation() ? "START_FAILED" : "MODE_FAILURE"); }
    }
    private int aliveCount(String team, List<ServerPlayer> members) {
        return (int)members.stream().filter(p -> team(p).equals(team) && alive.contains(p.getUUID())).count();
    }
    private boolean bothTeamsParticipating(List<ServerPlayer> members) {
        // A spectator cannot create a side that never fielded a life. Rejoining after death cannot erase the lost life.
        return redTotal > 0 && blueTotal > 0 && members.stream().map(this::team).distinct().count() == 2;
    }
    private void winRound(String id, String reason) {
        if (!playing()) return;
        bomb.clear();
        winner = id;
        roundReason = reason;
        phase(Phase.ROUND_RESOLVED, RESULT_DELAY_TICKS);
    }
    private boolean matchWonAfterRound() {
        return ("red".equals(winner) ? redScore : blueScore) + 1 >= rules.roundsToWin();
    }
    private void publishRoundResult() {
        boolean matchWon = matchWonAfterRound();
        if (matchWon && !map.termination().beginResult(roomId(), generation, "NORMAL_END")) return;
        if ("red".equals(winner)) redScore++; else blueScore++;
        if (matchWon) {
            broadcast("message.codpattern_snd.match_won", side(winner), redScore, blueScore);
            phase(Phase.ENDED, rules.matchResultTicks());
        } else phase(Phase.ROUND_END, rules.roundResultTicks());
        spectators.tick(members());
    }
    void stop() {
        bomb.clear();
        spectators.clearAll();
        for (ServerPlayer p : onlineRoster()) {
            closeRefit(p);
            WarmupMovementLockService.unlock(p);
            p.setCamera(p);
        }
        generation = null;
        rules = null;
        stats.clear();
        winner = "";
        roundReason = "";
        redScore = blueScore = round = 0;
        redTotal = blueTotal = 0;
        alive.clear();
        roundPlayers.clear();
        warmupAnchors.clear();
        clearReady();
        phase(Phase.WAITING, 0);
    }
    boolean canReceiveDamage(ServerPlayer victim, ServerPlayer attacker) {
        return waiting() || (canFight(victim.getUUID()) && (attacker == null
                || (canFight(attacker.getUUID()) && !team(attacker).equals(team(victim)))));
    }
    @Override public DamageDecision onPlayerHurt(ServerPlayer victim, DamageContext ctx) {
        if (!canReceiveDamage(victim, ctx.attacker().orElse(null))) return DamageDecision.cancel();
        if (playing() && ctx.amount() > 0) {
            CombatRegenService.onPlayerDamaged(combatRegenCooldowns, victim, CodTdmConfig.getConfig());
        }
        return DamageDecision.passThrough();
    }
    @Override public DeathDecision onPlayerDeath(ServerPlayer victim, DeathContext ctx) {
        if (waiting() || !currentMatch()) return DeathDecision.passThrough();
        if (playing() && alive.contains(victim.getUUID())) {
            bomb.removePlayer(victim);
            removeFromCombat(victim.getUUID());
            closeRefit(victim);
            ServerPlayer feedKiller = ctx.killer().filter(p -> p != victim && map.checkGameHasPlayer(p)).orElse(null);
            stats.recordDeath(victim, feedKiller);
            SndKillFeedNetwork.broadcast(roomId().encode(), generation, round, victim, feedKiller, members(), this::team);
            spectators.beginDeath(victim, ctx.killer().filter(killer -> killer != victim)
                    .map(killer -> killer.getGameProfile().getName()).orElse(""));
            refresh();
        }
        return DeathDecision.cancelAndRestoreHealth();
    }
    @Override public void onPlayerRespawn(ServerPlayer p, PlayerRespawnContext ctx) {
        if (!waiting() && currentMatch()) {
            bomb.removePlayer(p);
            removeFromCombat(p.getUUID());
            spectators.beginWaiting(p);
        }
    }
    @Override public void onBackpackSelected(ServerPlayer p, int id) {
        if (preparing()) p.sendSystemMessage(Component.translatable("message.codpattern_snd.prepared_backpack"));
        else if (!waiting()) p.sendSystemMessage(Component.translatable("message.codpattern_snd.next_backpack"));
    }
    @Override public ModeRuntimeStateSnapshot runtimeStateSnapshot(ServerPlayer viewer) {
        List<ServerPlayer> members = members();
        var values = new LinkedHashMap<>(Map.of("round", ModePlayerValue.ofInt(round), "redScore", ModePlayerValue.ofInt(redScore),
                "blueScore", ModePlayerValue.ofInt(blueScore), "attackers", ModePlayerValue.ofString(attackers()),
                "redAlive", ModePlayerValue.ofInt(aliveCount("red", members)), "blueAlive", ModePlayerValue.ofInt(aliveCount("blue", members)),
                "role", ModePlayerValue.ofString(team(viewer).equals(attackers()) ? "attack" : "defend"),
                "alive", ModePlayerValue.ofBoolean(alive.contains(viewer.getUUID())), "roundWinner", ModePlayerValue.ofString(roundResolved() ? "" : winner)));
        values.put("redTotal", ModePlayerValue.ofInt(redTotal));
        values.put("blueTotal", ModePlayerValue.ofInt(blueTotal));
        values.put("roundReason", ModePlayerValue.ofString(roundResolved() ? "" : roundReason));
        if (phase == Phase.ROUND_END) values.put("roundResultTicks", ModePlayerValue.ofInt(rules.roundResultTicks()));
        if (ended()) values.put("matchResultTicks", ModePlayerValue.ofInt(rules.matchResultTicks()));
        values.put("switchSidesNextRound", ModePlayerValue.ofBoolean(phase == Phase.ROUND_END
                && !attackers().equals(attackers(round + 1))));
        values.put("team", ModePlayerValue.ofString(team(viewer)));
        values.put("roundsToWin", ModePlayerValue.ofInt(rules == null ? 0 : rules.roundsToWin()));
        values.put("firstWarmupTicks", ModePlayerValue.ofInt(rules == null ? 0 : rules.firstWarmupTicks()));
        long voteId = vote.activeId().orElse(0);
        values.put("startVoteId", ModePlayerValue.ofLong(voteId));
        values.put("canStartVote", ModePlayerValue.ofBoolean(waiting() && voteId == 0 && startProblem(members) == null));
        spectators.followedTeammate(viewer).ifPresent(target -> SndObservedEquipment.add(target, values));
        bomb.addSnapshot(viewer, values);
        return new ModeRuntimeStateSnapshot(roomId().encode(), voteId != 0 ? "START_VOTE" : phase.name(),
                remainingTicks(), List.of(), values, List.of(), now());
    }
}
