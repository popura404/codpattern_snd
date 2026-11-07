package com.cdp.codpattern.snd.room;

import com.cdp.codpattern.app.tdm.service.WarmupMovementLockService;
import com.cdp.codpattern.snd.network.SndSpectatorNetwork;
import com.cdp.codpattern.snd.network.SndSpectatorNetwork.Stage;
import com.cdp.codpattern.snd.network.SndSpectatorNetwork.State;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/** Room-owned cameras. A client may acknowledge darkness or cycle an eligible teammate, never choose an entity. */
final class SndSpectators {
    static final int DEATH_TRANSITION_TICKS = 80;
    // Try elevated diagonals, cardinals and finally an overhead view for a bomb enclosed on every side.
    private static final List<Vec3> BOMB_EYE_OFFSETS = List.of(
            new Vec3(2.2, 1.4, 2.2), new Vec3(-2.2, 1.4, 2.2), new Vec3(-2.2, 1.4, -2.2), new Vec3(2.2, 1.4, -2.2),
            new Vec3(3.1, 1.4, 0), new Vec3(-3.1, 1.4, 0), new Vec3(0, 1.4, 3.1), new Vec3(0, 1.4, -3.1),
            new Vec3(0, 2.2, 0));

    private final SndMap map;
    private final Function<ServerPlayer, List<ServerPlayer>> targets;
    private final Map<UUID, Session> sessions = new HashMap<>();

    SndSpectators(SndMap map, Function<ServerPlayer, List<ServerPlayer>> targets) {
        this.map = map;
        this.targets = targets;
    }

    void beginDeath(ServerPlayer player, String killerName) {
        Vec3 deathPosition = player.position();
        Vec3 cameraPosition = deathPosition.add(player.getLookAngle().scale(-2.6)).add(0, 0.75, 0);
        prepare(player);
        player.teleportTo(map.getServerLevel(), cameraPosition.x, cameraPosition.y, cameraPosition.z,
                player.getYRot(), player.getXRot());
        player.lookAt(EntityAnchorArgument.Anchor.EYES, deathPosition);
        begin(player, Stage.DEATH, killerName, now() + DEATH_TRANSITION_TICKS);
    }

    void beginWaiting(ServerPlayer player) {
        prepare(player);
        var spawns = map.isAttacker(player) ? map.deployment().attackSpawns() : map.deployment().defendSpawns();
        if (!spawns.isEmpty()) map.teleportToPoint(player, spawns.get(0));
        begin(player, Stage.WAITING, "", now());
    }

    private void prepare(ServerPlayer player) {
        player.stopUsingItem();
        player.stopRiding();
        player.setCamera(player);
        player.setGameMode(GameType.SPECTATOR);
        WarmupMovementLockService.unlock(player);
    }

    private void begin(ServerPlayer player, Stage stage, String killerName, long earliestFollowTick) {
        Session session = new Session(map.matchGeneration(), map.currentRound(), stage,
                killerName, player.position(), player.getYRot(), player.getXRot(), earliestFollowTick);
        sessions.put(player.getUUID(), session);
        hold(player, session);
        send(player, session);
    }

    void input(ServerPlayer player, UUID generation, int round, UUID sessionId, long sequence,
               int direction, boolean blackoutReady) {
        Session session = current(player);
        if (session == null || !session.generation.equals(generation) || session.round != round
                || !session.id.equals(sessionId) || sequence <= 0 || sequence <= session.lastSequence) return;
        boolean acknowledgment = direction == 0 && blackoutReady;
        boolean cycle = (direction == -1 || direction == 1) && !blackoutReady;
        if (!acknowledgment && !cycle) return;
        if (cycle && session.stage != Stage.FOLLOW && session.stage != Stage.WAITING) return;
        session.lastSequence = sequence;
        if (acknowledgment) {
            session.blackoutReady = true;
            update(player, session);
        } else if (session.blackoutReady) {
            choose(player, session, direction);
        }
    }

    void tick(List<ServerPlayer> members) {
        for (ServerPlayer player : members) {
            Session session = current(player);
            if (session != null) update(player, session);
        }
    }

    boolean controlled(ServerPlayer player) {
        return player != null && current(player) != null;
    }

    Optional<State> state(ServerPlayer player) {
        Session session = player == null ? null : current(player);
        return session == null ? Optional.empty() : Optional.of(snapshot(session));
    }

    Optional<ServerPlayer> followedTeammate(ServerPlayer viewer) {
        Session session = current(viewer);
        if (session == null || session.stage != Stage.FOLLOW) return Optional.empty();
        return eligible(viewer).stream().filter(target -> target == viewer.getCamera()
                && target.getUUID().equals(session.target)).findFirst();
    }

    void enforce(ServerPlayer player) {
        Session session = current(player);
        if (session != null) update(player, session);
    }

    private Session current(ServerPlayer player) {
        Session session = sessions.get(player.getUUID());
        return session != null && session.generation != null && session.generation.equals(map.matchGeneration())
                && session.round == map.currentRound() && map.checkGameHasPlayer(player) ? session : null;
    }

    private void update(ServerPlayer player, Session session) {
        // Keep the camera at the objective while the explosion plays, even after the C4 is gone.
        if ((session.stage == Stage.BOMB && map.rounds.roundResolved())
                || !session.blackoutReady || now() < session.earliestFollowTick) {
            hold(player, session);
            return;
        }
        if (session.stage == Stage.DEATH) {
            choose(player, session, 1);
            return;
        }
        List<ServerPlayer> eligible = eligible(player);
        ServerPlayer target = eligible.stream().filter(candidate -> candidate.getUUID().equals(session.target))
                .findFirst().orElse(null);
        if (target == null) {
            if (!eligible.isEmpty()) follow(player, session, eligible.get(0));
            else noTeammate(player, session);
        } else follow(player, session, target);
    }

    private List<ServerPlayer> eligible(ServerPlayer player) {
        return targets.apply(player).stream()
                .filter(candidate -> candidate != player && candidate.isAlive() && !candidate.isSpectator()
                        && candidate.serverLevel() == map.getServerLevel())
                .sorted(Comparator.comparing(ServerPlayer::getUUID)).toList();
    }

    private void choose(ServerPlayer player, Session session, int direction) {
        List<ServerPlayer> eligible = eligible(player);
        if (eligible.isEmpty()) {
            noTeammate(player, session);
            return;
        }
        int index = -1;
        for (int i = 0; i < eligible.size(); i++) {
            if (eligible.get(i).getUUID().equals(session.target)) { index = i; break; }
        }
        int next = index < 0 ? (direction > 0 ? 0 : eligible.size() - 1)
                : Math.floorMod(index + direction, eligible.size());
        follow(player, session, eligible.get(next));
    }

    private void follow(ServerPlayer player, Session session, ServerPlayer target) {
        boolean changed = session.stage != Stage.FOLLOW || !target.getUUID().equals(session.target)
                || session.targetId != target.getId();
        session.stage = Stage.FOLLOW;
        session.target = target.getUUID();
        session.targetId = target.getId();
        immobilize(player);
        if (player.getCamera() != target) player.setCamera(target);
        if (changed) {
            send(player, session);
            map.syncRuntimeState(player);
        }
    }

    private void noTeammate(ServerPlayer viewer, Session session) {
        var target = map.rounds.spectatorBombTarget(viewer);
        if (target.isEmpty()) {
            waitForTeammate(viewer, session);
            return;
        }
        if (session.stage == Stage.BOMB) {
            hold(viewer, session);
            return;
        }
        // Keep the spectator as the camera entity so the C4 remains visible in first person.
        Vec3 aim = target.get().add(0, .35, 0);
        Vec3 eye = bombCameraEye(viewer, aim);
        Vec3 look = aim.subtract(eye);
        session.position = eye.subtract(0, viewer.getEyeHeight(), 0);
        session.yaw = (float)Math.toDegrees(Math.atan2(-look.x, look.z));
        session.pitch = (float)Math.toDegrees(Math.atan2(-look.y, look.horizontalDistance()));
        session.stage = Stage.BOMB;
        session.target = null;
        session.targetId = -1;
        hold(viewer, session);
        send(viewer, session);
        map.syncRuntimeState(viewer);
    }

    private Vec3 bombCameraEye(ServerPlayer viewer, Vec3 aim) {
        var bounds = map.getMapArea().getBlockInclusiveAABB();
        Vec3 best = aim;
        for (Vec3 offset : BOMB_EYE_OFFSETS) {
            Vec3 eye = new Vec3(Mth.clamp(aim.x + offset.x, bounds.minX + .2, bounds.maxX - .2),
                    Mth.clamp(aim.y + offset.y, bounds.minY + .2, bounds.maxY - .2),
                    Mth.clamp(aim.z + offset.z, bounds.minZ + .2, bounds.maxZ - .2));
            var hit = map.getServerLevel().clip(new ClipContext(aim, eye, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, viewer));
            if (hit.getType() != HitResult.Type.MISS) {
                double distance = Math.max(0, aim.distanceTo(hit.getLocation()) - .25);
                eye = aim.add(eye.subtract(aim).normalize().scale(distance));
            }
            if (eye.distanceToSqr(aim) > best.distanceToSqr(aim)) best = eye;
        }
        return best;
    }

    private void waitForTeammate(ServerPlayer player, Session session) {
        boolean changed = session.stage != Stage.WAITING || session.target != null;
        if (session.stage == Stage.FOLLOW) {
            session.position = player.position();
            session.yaw = player.getYRot();
            session.pitch = player.getXRot();
        }
        session.stage = Stage.WAITING;
        session.target = null;
        session.targetId = -1;
        hold(player, session);
        if (changed) send(player, session);
    }

    private void hold(ServerPlayer player, Session session) {
        immobilize(player);
        if (player.getCamera() != player) player.setCamera(player);
        if (player.serverLevel() != map.getServerLevel() || player.position().distanceToSqr(session.position) > 1.0E-8
                || Math.abs(player.getYRot() - session.yaw) > 1.0E-4F
                || Math.abs(player.getXRot() - session.pitch) > 1.0E-4F) {
            player.teleportTo(map.getServerLevel(), session.position.x, session.position.y, session.position.z,
                    session.yaw, session.pitch);
        }
        player.setYHeadRot(session.yaw);
    }

    private static void immobilize(ServerPlayer player) {
        if (!player.isSpectator()) player.setGameMode(GameType.SPECTATOR);
        player.stopRiding();
        player.setSprinting(false);
        player.setShiftKeyDown(false);
        player.setDeltaMovement(Vec3.ZERO);
        player.fallDistance = 0;
    }

    void clear(ServerPlayer player) {
        if (sessions.remove(player.getUUID()) == null) return;
        player.setCamera(player);
        SndSpectatorNetwork.clear(player);
    }

    void remove(UUID id) {
        ServerPlayer player = map.getServerLevel().getServer().getPlayerList().getPlayer(id);
        if (player != null) clear(player);
        else sessions.remove(id);
    }

    void clearAll() {
        for (UUID id : new ArrayList<>(sessions.keySet())) remove(id);
    }

    private void send(ServerPlayer player, Session session) {
        SndSpectatorNetwork.sendState(player, snapshot(session));
    }

    private State snapshot(Session session) {
        return new State(map.roomId().encode(), session.generation, session.round, session.id, session.stage,
                session.killerName, session.yaw, session.pitch, session.targetId);
    }

    private long now() {
        return map.getServerLevel().getServer().overworld().getGameTime();
    }

    private static final class Session {
        final UUID generation;
        final int round;
        final UUID id = UUID.randomUUID();
        final String killerName;
        final long earliestFollowTick;
        Stage stage;
        Vec3 position;
        float yaw;
        float pitch;
        UUID target;
        int targetId = -1;
        long lastSequence = -1;
        boolean blackoutReady;

        Session(UUID generation, int round, Stage stage, String killerName, Vec3 position,
                float yaw, float pitch, long earliestFollowTick) {
            this.generation = generation;
            this.round = round;
            this.stage = stage;
            this.killerName = killerName == null ? "" : killerName;
            this.position = position;
            this.yaw = yaw;
            this.pitch = pitch;
            this.earliestFollowTick = earliestFollowTick;
        }
    }
}
