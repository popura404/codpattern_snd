package com.cdp.codpattern.snd.room;

import com.cdp.codpattern.app.backpack.service.BackpackDistributor;
import com.cdp.codpattern.app.match.model.*;
import com.cdp.codpattern.app.match.port.*;
import com.cdp.codpattern.app.match.runtime.ready.DefaultReadyStateService;
import com.cdp.codpattern.app.tdm.service.WarmupMovementLockService;
import com.cdp.codpattern.config.backpack.BackpackConfigRepository;
import com.cdp.codpattern.config.path.ConfigPath;
import com.cdp.codpattern.config.weaponfilter.WeaponFilterConfigRepository;
import com.cdp.codpattern.core.refit.AttachmentEditSessionManager;
import com.cdp.codpattern.core.throwable.ThrowableInventoryService;
import com.cdp.codpattern.fpsmatch.room.CodTdmRoomManager;
import com.cdp.codpattern.snd.SndMatchRules;
import com.cdp.codpattern.snd.network.SndKillFeedNetwork;
import com.cdp.codpattern.snd.storage.SndDeployment;
import com.mojang.logging.LogUtils;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import com.phasetranscrystal.fpsmatch.core.map.SpawnSafetyValidator;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

import java.util.*;

/** One referee per room. Only the core room tick route advances the round clock. */
final class SndRounds implements ReadyStatePort, ModeRoomTickPort, ModeCombatEventPort,
        ModeRespawnPolicyPort, ModeKitDistributionPort, ModeRuntimeStatePort {
    private enum Phase { WAITING, WARMUP, PLAYING, ROUND_END, ENDED }

    private final SndMap map;
    final SndBomb bomb;
    final SndSpectators spectators;
    private final Map<UUID, Boolean> readyFlags = new HashMap<>();
    private final DefaultReadyStateService ready;
    private final Set<UUID> roundPlayers = new LinkedHashSet<>();
    private final Set<UUID> alive = new HashSet<>();
    private final Map<UUID, Vec3> warmupAnchors = new HashMap<>();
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
                && !map.recoveryBlocked() && (waiting() || firstWarmup()));
    }

    @Override public RoomId roomId() { return map.roomId(); }
    @Override public String gameType() { return map.getGameType(); }
    @Override public String mapName() { return map.getMapName(); }
    @Override public String modeDisplayNameKey() { return "mode.codpattern_snd.name"; }
    boolean waiting() { return phase == Phase.WAITING; }
    boolean playing() { return phase == Phase.PLAYING; }
    boolean preparing() { return phase == Phase.WARMUP; }
    boolean activeCombat() { return playing() && currentMatch(); }
    boolean isAttacker(ServerPlayer player) { return player != null && team(player).equals(attackers()); }
    UUID matchGeneration() { return generation; }
    int currentRound() { return round; }
    private boolean firstWarmup() { return phase == Phase.WARMUP && round == 1; }
    boolean canAdmit() { return waiting() || playing() || phase == Phase.ROUND_END; }
    boolean canFight(UUID id) { return playing() && alive.contains(id) && currentMatch(); }
    String lobbyPhase() { return phase == Phase.ROUND_END ? "PLAYING" : phase.name(); }
    int remainingTicks() { return (int)Math.max(0, (playing() && bomb.planted() ? bomb.fuseDeadline() : deadline) - now()); }
    Map<String, Integer> scores() { return Map.of("red", redScore, "blue", blueScore); }
    Map<UUID, Boolean> readySnapshot() { return Map.copyOf(readyFlags); }
    void clearReady() { ready.clear(); }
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
    private List<ServerPlayer> members() {
        return onlineRoster().stream().filter(p -> !map.termination().playerPending(p.getUUID())).toList();
    }
    private void broadcast(String key, Object... args) {
        Component text = Component.translatable(key, args);
        members().forEach(p -> p.sendSystemMessage(text));
    }
    private Component side(String id) { return Component.translatable("team.codpattern_snd." + id); }
    private void refresh() {
        CodTdmRoomManager.getInstance().markRoomListDirty();
        map.syncToClient();
    }
    private void phase(Phase value, int ticks) {
        Phase previous = phase;
        phase = value;
        deadline = ticks == 0 ? 0 : now() + ticks;
        refresh();
        // Show and dismiss the result at its deadline instead of waiting for the periodic snapshot.
        if (value == Phase.ROUND_END || previous == Phase.ROUND_END) members().forEach(map::syncRuntimeState);
    }

    void onAdmitted(ServerPlayer p) {
        initializeReadyState(p);
        if (!waiting()) spectators.beginWaiting(p);
    }
    @Override public void initializeReadyState(ServerPlayer p) { ready.initialize(p.getUUID()); }
    @Override public boolean setPlayerReady(ServerPlayer p, boolean value) {
        if (p == null || !ready.setReady(p.getUUID(), value).accepted()) return false;
        if (firstWarmup() && !value) cancelStart("message.codpattern_snd.start_cancelled");
        refresh();
        return true;
    }
    void beforeLeave(ServerPlayer player) {
        if (generation != null) SndKillFeedNetwork.clear(player, roomId().encode());
        bomb.removePlayer(player);
        spectators.clear(player);
        if (AttachmentEditSessionManager.hasSession(player.getUUID()))
            AttachmentEditSessionManager.abortSession(player, "snd_leave");
        WarmupMovementLockService.unlock(player);
        warmupAnchors.remove(player.getUUID());
        alive.remove(player.getUUID());
    }
    void removeMember(UUID id) {
        spectators.remove(id);
        ready.remove(id);
        alive.remove(id);
        roundPlayers.remove(id);
        warmupAnchors.remove(id);
        if (firstWarmup() && currentMatch()) cancelStart("message.codpattern_snd.start_cancelled");
    }

    void tryStart() {
        if (!waiting() || map.recoveryBlocked()) return;
        List<ServerPlayer> members = members();
        if (members.size() != map.getMapTeams().getJoinedUUID().size()
                || !ready.areAllReady(members.stream().map(ServerPlayer::getUUID).toList())
                || members.stream().map(this::team).distinct().count() != 2) return;
        List<String> problems = map.deployment().problems(map);
        if (!problems.isEmpty()) {
            broadcast("message.codpattern_snd.invalid_map", Component.translatable(problems.get(0)));
            clearReady();
            refresh();
            return;
        }
        try {
            generation = map.termination().begin(roomId(), members.stream().map(ServerPlayer::getUUID).toList(),
                    map.matchEndTeleportPoint().orElse(null));
            rules = SndMatchRules.current();
            map.isStart = true;
            startWarmup(members);
        } catch (RuntimeException error) {
            abort(error);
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
        phase(Phase.WARMUP, round == 1 ? rules.firstWarmupTicks() : rules.warmupTicks());
        for (var entry : spawns.entrySet()) {
            ServerPlayer p = entry.getKey();
            closeRefit(p);
            p.stopUsingItem();
            ThrowableInventoryService.abortSession(p, true);
            p.setCamera(p);
            p.setGameMode(GameType.ADVENTURE);
            p.stopRiding();
            if (!map.teleportToPoint(p, entry.getValue())) throw new IllegalStateException("Spawn became unavailable");
            p.setHealth(p.getMaxHealth());
            p.getFoodData().setFoodLevel(20);
            WarmupMovementLockService.lock(p);
            warmupAnchors.put(p.getUUID(), p.position());
            holdWarmupPosition(p);
            roundPlayers.add(p.getUUID());
        }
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
            alive.add(p.getUUID());
        }
        // Freeze the number of lives issued. A disconnect costs a life but keeps its HUD slot.
        redTotal = aliveCount("red", participants);
        blueTotal = aliveCount("blue", participants);
        phase(Phase.PLAYING, rules.actionTicks());
        bomb.start(generation, round, rules);
        warmupAnchors.clear();
    }
    private void holdWarmupPosition(ServerPlayer player) {
        Vec3 anchor = warmupAnchors.get(player.getUUID());
        if (anchor == null) return;
        player.stopRiding();
        player.setSprinting(false);
        player.setDeltaMovement(Vec3.ZERO);
        player.fallDistance = 0;
        if (player.serverLevel() != map.getServerLevel() || player.position().distanceToSqr(anchor) > 1.0E-8) {
            player.teleportTo(map.getServerLevel(), anchor.x, anchor.y, anchor.z, player.getYRot(), player.getXRot());
        }
    }
    private static void closeRefit(ServerPlayer p) {
        if (AttachmentEditSessionManager.hasSession(p.getUUID())) AttachmentEditSessionManager.abortSession(p, "snd_round");
    }
    private void cancelStart(String key) {
        broadcast(key);
        map.termination().finishNormally(map);
    }
    private void abort(RuntimeException error) {
        LogUtils.getLogger().error("S&D room {} could not start round {}", roomId(), round, error);
        clearReady();
        cancelStart("message.codpattern_snd.round_aborted");
    }
    @Override public void tick(ModeRoomTickContext context) {
        if (!roomId().equals(context.roomId()) || map.recoveryBlocked()) return;
        if (waiting()) { tryStart(); return; }
        if (!currentMatch()) return;
        try {
            var members = members();
            if (members.isEmpty()) { map.termination().finishNormally(map); return; }
            if (phase == Phase.WARMUP && checkForfeit(members)) return;
            if (preparing()) members.forEach(this::holdWarmupPosition);
            spectators.tick(members);
            if (playing()) {
                // Expiring the action clock outranks completing a plant on this same tick.
                if (!bomb.planted() && now() >= deadline) {
                    winRound(defenders(), "timeout");
                    return;
                }
                var outcome = bomb.tick();
                if (outcome == SndBomb.Outcome.EXPLODED) winRound(attackers(), "exploded");
                else if (outcome == SndBomb.Outcome.DEFUSED) winRound(defenders(), "defused");
                else if (bomb.planted()) {
                    // The remaining defenders must defuse even after every attacker has died.
                    if (aliveCount(defenders(), members) == 0) winRound(attackers(), "elimination");
                } else if (aliveCount(attackers(), members) == 0) winRound(defenders(), "elimination");
                else if (aliveCount(defenders(), members) == 0) winRound(attackers(), "elimination");
                return;
            }
            if (now() < deadline) return;
            switch (phase) {
                case WARMUP -> openRound();
                case ROUND_END -> { if (!checkForfeit(members)) startWarmup(members); }
                case ENDED -> map.termination().finishNormally(map);
                default -> { }
            }
        } catch (RuntimeException error) { abort(error); }
    }
    private int aliveCount(String team, List<ServerPlayer> members) {
        return (int)members.stream().filter(p -> team(p).equals(team) && alive.contains(p.getUUID())).count();
    }
    private boolean checkForfeit(List<ServerPlayer> members) {
        boolean red = members.stream().anyMatch(p -> team(p).equals("red"));
        boolean blue = members.stream().anyMatch(p -> team(p).equals("blue"));
        if (red && blue) return false;
        if (firstWarmup()) cancelStart("message.codpattern_snd.start_cancelled");
        else {
            roundReason = "forfeit";
            finish(red ? "red" : "blue");
        }
        return true;
    }
    private void winRound(String id, String reason) {
        if (!playing()) return;
        roundReason = reason;
        bomb.clear();
        winner = id;
        if (id.equals("red")) redScore++; else blueScore++;
        if (Math.max(redScore, blueScore) >= rules.roundsToWin()) finish(id);
        else phase(Phase.ROUND_END, rules.roundResultTicks());
    }
    private void finish(String id) {
        bomb.clear();
        winner = id;
        broadcast("message.codpattern_snd.match_won", side(id), redScore, blueScore);
        phase(Phase.ENDED, rules.matchResultTicks());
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
    @Override public DamageDecision onPlayerHurt(ServerPlayer victim, DamageContext ctx) {
        if (waiting()) return DamageDecision.passThrough();
        if (!canFight(victim.getUUID())) return DamageDecision.cancel();
        if (ctx.attacker().filter(p -> !canFight(p.getUUID()) || team(p).equals(team(victim))).isPresent())
            return DamageDecision.cancel();
        return DamageDecision.passThrough();
    }
    @Override public DeathDecision onPlayerDeath(ServerPlayer victim, DeathContext ctx) {
        if (waiting() || !currentMatch()) return DeathDecision.passThrough();
        if (playing() && alive.contains(victim.getUUID())) {
            bomb.removePlayer(victim);
            alive.remove(victim.getUUID());
            closeRefit(victim);
            ServerPlayer feedKiller = ctx.killer().filter(p -> p != victim && map.checkGameHasPlayer(p)).orElse(null);
            var feed = new SndKillFeedNetwork.Header(roomId().encode(), generation, round, victim.getUUID(),
                    team(feedKiller == null ? victim : feedKiller), team(victim));
            var viewers = members();
            SndKillFeedNetwork.broadcast(feed, victim, feedKiller, viewers);
            for (ServerPlayer viewer : viewers) {
                if (viewer.getUUID().equals(victim.getUUID())) continue;
                String viewerTeam = team(viewer);
                if (viewerTeam.isEmpty()) continue;
                float pitch = viewerTeam.equals(feed.victimTeam()) ? 0.75F : 1.5F;
                viewer.playNotifySound(SoundEvents.NOTE_BLOCK_HARP.get(), SoundSource.PLAYERS, 0.7F, pitch);
            }
            spectators.beginDeath(victim, ctx.killer().filter(killer -> killer != victim)
                    .map(killer -> killer.getGameProfile().getName()).orElse(""));
            refresh();
        }
        return DeathDecision.cancelAndRestoreHealth();
    }
    @Override public void onPlayerRespawn(ServerPlayer p, PlayerRespawnContext ctx) {
        if (!waiting() && currentMatch()) {
            bomb.removePlayer(p);
            alive.remove(p.getUUID());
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
                "alive", ModePlayerValue.ofBoolean(alive.contains(viewer.getUUID())), "roundWinner", ModePlayerValue.ofString(winner)));
        values.put("redTotal", ModePlayerValue.ofInt(redTotal));
        values.put("blueTotal", ModePlayerValue.ofInt(blueTotal));
        values.put("roundReason", ModePlayerValue.ofString(roundReason));
        if (phase == Phase.ROUND_END) values.put("roundResultTicks", ModePlayerValue.ofInt(rules.roundResultTicks()));
        values.put("switchSidesNextRound", ModePlayerValue.ofBoolean(phase == Phase.ROUND_END
                && !attackers().equals(attackers(round + 1))));
        values.put("team", ModePlayerValue.ofString(team(viewer)));
        values.put("roundsToWin", ModePlayerValue.ofInt(rules == null ? 0 : rules.roundsToWin()));
        spectators.followedTeammate(viewer).ifPresent(target -> SndObservedEquipment.add(target, values));
        bomb.addSnapshot(viewer, values);
        return new ModeRuntimeStateSnapshot(roomId().encode(), phase.name(), remainingTicks(), List.of(), values, List.of(), now());
    }
}
