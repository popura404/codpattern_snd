package com.cdp.codpattern.snd.room;

import com.cdp.codpattern.fpsmatch.room.PlayerInfo;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Per-room statistics for issued lives across the whole match, including players who later leave. */
final class SndMatchStats {
    private record Participant(String team, String name) {}
    private final Map<UUID, Participant> participants = new HashMap<>();
    private final Map<UUID, Integer> kills = new HashMap<>();
    private final Map<UUID, Integer> deaths = new HashMap<>();
    private final Map<UUID, Integer> bestStreak = new HashMap<>();
    private final Map<UUID, Integer> streak = new HashMap<>();

    void enterRound(ServerPlayer player, String team) {
        participants.put(player.getUUID(), new Participant(team, player.getGameProfile().getName()));
    }

    void endStreak(UUID id) { streak.remove(id); }

    void recordDeath(ServerPlayer victim, ServerPlayer killer) {
        UUID victimId = victim.getUUID();
        deaths.merge(victimId, 1, Integer::sum);
        if (killer == null) return;
        UUID killerId = killer.getUUID();
        var attacker = participants.get(killerId);
        var target = participants.get(victimId);
        if (attacker == null || target == null || attacker.team().equals(target.team())) return;
        kills.merge(killerId, 1, Integer::sum);
        int consecutiveKills = streak.merge(killerId, 1, Integer::sum);
        bestStreak.merge(killerId, consecutiveKills, Math::max);
    }

    Map<String, List<PlayerInfo>> resultRoster(Map<String, List<PlayerInfo>> liveRoster) {
        Map<UUID, PlayerInfo> live = new HashMap<>();
        liveRoster.values().forEach(team -> team.forEach(row -> live.put(row.uuid(), row)));
        Map<String, List<PlayerInfo>> teams = Map.of("red", new ArrayList<>(), "blue", new ArrayList<>());
        participants.forEach((id, participant) -> {
            var current = live.get(id);
            var row = new PlayerInfo(id, participant.name(), current != null && current.isReady(),
                    kills.getOrDefault(id, 0), deaths.getOrDefault(id, 0), bestStreak.getOrDefault(id, 0),
                    current != null && current.isAlive(), false, current == null ? 0 : current.pingMs());
            teams.get(participant.team()).add(row);
        });
        var order = Comparator.comparingInt(PlayerInfo::kills).reversed().thenComparingInt(PlayerInfo::deaths)
                .thenComparing(PlayerInfo::name, String.CASE_INSENSITIVE_ORDER).thenComparing(PlayerInfo::uuid);
        teams.values().forEach(team -> team.sort(order));
        return Map.of("red", List.copyOf(teams.get("red")), "blue", List.copyOf(teams.get("blue")));
    }

    void clear() {
        participants.clear();
        kills.clear();
        deaths.clear();
        streak.clear();
        bestStreak.clear();
    }
}
