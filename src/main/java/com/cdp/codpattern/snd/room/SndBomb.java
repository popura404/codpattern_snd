package com.cdp.codpattern.snd.room;

import com.cdp.codpattern.app.match.model.ModePlayerValue;
import com.cdp.codpattern.core.throwable.ThrowableInventoryService;
import com.cdp.codpattern.snd.SndMatchRules;
import com.cdp.codpattern.snd.c4.SndC4Content;
import com.cdp.codpattern.snd.c4.SndC4Entity;
import com.cdp.codpattern.snd.storage.SndDeployment;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** A room-owned objective. Inventory contents never confer bomb ownership or create an objective. */
public final class SndBomb {
    public enum Input { PRESS, HOLD, RELEASE, CANCEL, DROP }
    public enum Outcome { NONE, PLANTED, DEFUSED, EXPLODED }
    private enum State { INACTIVE, GROUND, CARRIED, PLANTED, DEFUSED, EXPLODED }
    private enum Action { PLANT, DEFUSE }

    public static final double INTERACTION_RANGE = 2.5;
    public static final double DEFUSE_HORIZONTAL_RANGE = 1.5;
    public static final double DEFUSE_VERTICAL_RANGE = 2.5;
    public static final int HEARTBEAT_TICKS = 15;
    public static final int RELEASE_GRACE_TICKS = 2;
    private static final List<String> OPTIONAL_SNAPSHOT_KEYS = List.of(
            "bombX", "bombY", "bombZ", "bombCarrierName", "bombCarrierEntityId", "mapDimension",
            "siteAx", "siteAy", "siteAz", "siteAWidth", "siteADepth", "siteAFloorY",
            "siteBx", "siteBy", "siteBz", "siteBWidth", "siteBDepth", "siteBFloorY");
    private final SndMap map;
    private final Map<UUID, Long> sequences = new HashMap<>();
    private final Map<UUID, String> lastPrompts = new HashMap<>();
    private State state = State.INACTIVE;
    private UUID generation;
    private int round;
    private SndMatchRules rules;
    private UUID carrier;
    private Vec3 position;
    private Vec3 lastSafeCarrierPosition;
    private String site = "";
    private long fuseDeadline;
    private Operation operation;
    private SndC4Entity visualEntity;

    private static final class Operation {
        final UUID player;
        final Action action;
        final String site;
        final Vec3 position;
        final int hotbar;
        final long started;
        long heartbeat;
        long releaseDeadline;

        Operation(ServerPlayer player, Action action, String site, Vec3 position, long now) {
            this.player = player.getUUID();
            this.action = action;
            this.site = site;
            this.position = position;
            this.hotbar = player.getInventory().selected;
            this.started = this.heartbeat = now;
        }
    }

    public SndBomb(SndMap map) { this.map = Objects.requireNonNull(map); }

    /** Called once after round equipment and living participants have been established. */
    public void start(UUID generation, int round, SndMatchRules rules) {
        clear();
        this.generation = Objects.requireNonNull(generation);
        this.round = round;
        this.rules = Objects.requireNonNull(rules);
        this.position = pickupPosition();
        this.state = State.GROUND;
        syncVisualEntity();
    }

    public void clear() {
        discardVisualEntity();
        state = State.INACTIVE;
        generation = carrier = null;
        rules = null;
        round = 0;
        position = lastSafeCarrierPosition = null;
        site = "";
        fuseDeadline = 0;
        setOperation(null);
        sequences.clear();
        lastPrompts.clear();
    }

    public boolean planted() { return state == State.PLANTED; }
    Optional<Vec3> plantedPosition() {
        return planted() && current() ? Optional.of(position) : Optional.empty();
    }
    public long fuseDeadline() { return fuseDeadline; }
    public boolean interacting(UUID player) {
        return current() && map.isActiveCombat() && operation != null && operation.player.equals(player)
                && !inputExpired(operation);
    }

    /** Reject movement before it is applied; external teleports are never undone by the objective. */
    public boolean movementBlocked(ServerPlayer player) {
        if (operation == null || !operation.player.equals(player.getUUID())) return false;
        if (!current() || !map.isActiveCombat() || inputExpired(operation) || !operationValid(player, operation)) {
            setOperation(null);
            return false;
        }
        return true;
    }

    private void setOperation(Operation next) {
        UUID previous = operation == null ? null : operation.player;
        operation = next;
        if (previous != null) syncOperator(previous);
    }

    private void syncOperator(UUID id) {
        ServerPlayer player = online(id);
        if (player != null) {
            lastPrompts.put(id, interactionPrompt(player));
            map.syncRuntimeState(player);
        }
    }

    /** Eligibility changes must not wait for the core's periodic room snapshot. */
    private void syncPromptChanges() {
        for (UUID id : map.getMapTeams().getJoinedUUID()) {
            ServerPlayer player = online(id);
            if (player != null && !interactionPrompt(player).equals(lastPrompts.get(id))) syncOperator(id);
        }
    }

    private static void stopMotion(ServerPlayer player) {
        player.setSprinting(false);
        player.setShiftKeyDown(false);
        player.setDeltaMovement(Vec3.ZERO);
        player.fallDistance = 0;
    }

    private boolean inputExpired(Operation op) {
        long tick = now();
        return tick - op.heartbeat > HEARTBEAT_TICKS || (op.releaseDeadline != 0 && tick >= op.releaseDeadline);
    }

    /** Network intent contains no position, target, client clock, duration or success flag. */
    public void input(ServerPlayer player, UUID generation, int round, long sequence, Input input) {
        if (player == null || input == null || !map.getServerLevel().getServer().isSameThread()
                || !current() || !Objects.equals(this.generation, generation) || this.round != round
                || !map.isActiveCombat() || sequence < 0
                || sequence <= sequences.getOrDefault(player.getUUID(), -1L)) return;
        if (!map.checkGameHasPlayer(player)) return;
        sequences.put(player.getUUID(), sequence);
        try {
            // Expiry also applies before new input, so a press on the deadline starts from zero.
            if (operation != null && inputExpired(operation)) setOperation(null);
            if (input == Input.CANCEL) {
                if (operation != null && operation.player.equals(player.getUUID())) setOperation(null);
                return;
            }
            if (input == Input.RELEASE) {
                if (operation != null && operation.player.equals(player.getUUID())) {
                    if (!operationValid(player, operation)) setOperation(null);
                    else if (operation.releaseDeadline == 0) {
                        operation.releaseDeadline = now() + RELEASE_GRACE_TICKS;
                        operation.heartbeat = now();
                    }
                }
                return;
            }
            if (!eligible(player)) {
                if (operation != null && operation.player.equals(player.getUUID())) setOperation(null);
                return;
            }
            if (input == Input.DROP) {
                if (state == State.CARRIED && player.getUUID().equals(carrier) && map.isAttacker(player))
                    drop(player);
                return;
            }
            if (operation != null) {
                // Repeated PRESS packets cannot reset accumulated progress or steal another player's use.
                if (operation.player.equals(player.getUUID())) {
                    if (!operationValid(player, operation)) setOperation(null);
                    else {
                        // Only a new press resumes a released key; late heartbeats cannot undo release.
                        if (input == Input.PRESS) operation.releaseDeadline = 0;
                        if (operation.releaseDeadline == 0) operation.heartbeat = now();
                    }
                }
                return;
            }
            if (input != Input.PRESS) return;
            if (state == State.GROUND && map.isAttacker(player) && pickupReachable(player, position)) {
                state = State.CARRIED;
                carrier = player.getUUID();
                lastSafeCarrierPosition = safePosition(player.blockPosition()) ? grounded(player.blockPosition()) : position;
                position = null;
                discardVisualEntity();
                announce(true, "message.codpattern_snd.bomb_picked", player.getDisplayName());
                player.playNotifySound(SoundEvents.ITEM_PICKUP, SoundSource.PLAYERS, .6f, 1.2f);
                return;
            }
            if (state == State.CARRIED && player.getUUID().equals(carrier)) {
                String selected = plantSite(player);
                if (!selected.isEmpty()) begin(player, Action.PLANT, selected, player.position());
            } else if (state == State.PLANTED && !map.isAttacker(player) && defuseReachable(player, position)) {
                begin(player, Action.DEFUSE, site, position);
                map.getServerLevel().playSound(null, position.x, position.y, position.z,
                        SndC4Content.DEFUSE_START.get(), SoundSource.BLOCKS, 0.8F, 1F);
            }
        } finally {
            // A rejected press must also acknowledge and release the client's provisional movement lock.
            if (input == Input.PRESS) syncOperator(player.getUUID());
        }
    }

    private void begin(ServerPlayer player, Action action, String site, Vec3 anchor) {
        // Stop a previously held item without releasing it into a grenade or projectile.
        player.stopUsingItem();
        ThrowableInventoryService.abortSession(player, true);
        player.stopRiding();
        stopMotion(player);
        setOperation(new Operation(player, action, site, anchor, now()));
    }

    /** Run after deaths/invalid input, and before the room's elimination checks. */
    public Outcome tick() {
        try {
            return tickObjective();
        } finally {
            syncPromptChanges();
        }
    }

    private Outcome tickObjective() {
        if (!current() || !map.isActiveCombat()) {
            setOperation(null);
            discardVisualEntity();
            return Outcome.NONE;
        }
        if (state == State.CARRIED) {
            ServerPlayer player = online(carrier);
            if (player == null) drop(null);
            else if (!eligible(player)) drop(player);
            else if (safePosition(player.blockPosition())) lastSafeCarrierPosition = grounded(player.blockPosition());
        } else if (state == State.GROUND && (position == null || !safePosition(BlockPos.containing(position)))) {
            position = pickupPosition();
        }
        syncVisualEntity();

        // The deadline wins at its exact tick, including a defuse that would also finish now.
        if (state == State.PLANTED && now() >= fuseDeadline) {
            state = State.EXPLODED;
            setOperation(null);
            discardVisualEntity();
            announce(false, "message.codpattern_snd.bomb_exploded");
            var level = map.getServerLevel();
            level.sendParticles(ParticleTypes.EXPLOSION_EMITTER, position.x, position.y + .3, position.z, 1, 0, 0, 0, 0);
            level.playSound(null, position.x, position.y, position.z, SoundEvents.GENERIC_EXPLODE, SoundSource.BLOCKS, 2, 1);
            return Outcome.EXPLODED;
        }
        if (operation == null) return Outcome.NONE;
        ServerPlayer actor = online(operation.player);
        if (actor == null || !operationValid(actor, operation) || inputExpired(operation)) {
            setOperation(null);
            return Outcome.NONE;
        }
        stopMotion(actor);
        int required = operation.action == Action.PLANT ? rules.plantTicks() : rules.defuseTicks();
        // The action keeps advancing during the two-tick key-release grace, including completion.
        if (now() - operation.started < required) return Outcome.NONE;
        if (operation.action == Action.PLANT) {
            position = operation.position;
            site = operation.site;
            state = State.PLANTED;
            carrier = null;
            lastSafeCarrierPosition = null;
            fuseDeadline = now() + rules.fuseTicks();
            setOperation(null);
            syncVisualEntity();
            announce(false, "message.codpattern_snd.bomb_planted", site);
            map.getServerLevel().playSound(null, position.x, position.y, position.z, SoundEvents.LEVER_CLICK, SoundSource.BLOCKS, 1, .7f);
            return Outcome.PLANTED;
        }
        state = State.DEFUSED;
        setOperation(null);
        discardVisualEntity();
        announce(false, "message.codpattern_snd.bomb_defused");
        map.getServerLevel().playSound(null, position.x, position.y, position.z, SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.BLOCKS, 1, 1);
        return Outcome.DEFUSED;
    }

    /** Invoke before restoring/teleporting a player on death, leave, logout or unexpected respawn. */
    public void removePlayer(ServerPlayer player) {
        if (player == null) return;
        if (state == State.CARRIED && player.getUUID().equals(carrier)) drop(player);
        else if (operation != null && operation.player.equals(player.getUUID())) setOperation(null);
        lastPrompts.remove(player.getUUID());
    }

    private void drop(ServerPlayer player) {
        UUID previousCarrier = carrier;
        Vec3 landing = null;
        if (player == null) {
            if (lastSafeCarrierPosition != null && safePosition(BlockPos.containing(lastSafeCarrierPosition))) landing = lastSafeCarrierPosition;
        } else if (player.serverLevel() == map.getServerLevel() && inside(player.position())) {
            // A drop in midair can land on the safe floor directly below the carrier.
            for (int down = 0; down <= 6 && landing == null; down++) {
                BlockPos candidate = player.blockPosition().below(down);
                if (safePosition(candidate)) landing = grounded(candidate);
            }
            if (landing == null && lastSafeCarrierPosition != null && safePosition(BlockPos.containing(lastSafeCarrierPosition))) {
                landing = lastSafeCarrierPosition;
            }
        }
        position = landing == null ? pickupPosition() : landing;
        state = State.GROUND;
        carrier = null;
        lastSafeCarrierPosition = null;
        // Only the carrier can have a plant in progress. Publish the drop and its cancellation together.
        operation = null;
        syncVisualEntity();
        syncOperator(previousCarrier);
        announce(true, "message.codpattern_snd.bomb_dropped");
    }

    /** An entity, item stack or NBT copy is never accepted as a source of objective ownership. */
    public boolean ownsVisualEntity(SndC4Entity entity) {
        return entity != null && entity == visualEntity && !entity.isRemoved()
                && current() && map.isActiveCombat() && position != null
                && (state == State.GROUND || state == State.PLANTED)
                && entity.level() == map.getServerLevel() && position.equals(entity.position())
                && Objects.equals(generation, entity.generation()) && round == entity.round()
                && map.roomId().encode().equals(entity.roomKey()) && planted() == entity.planted();
    }

    private void syncVisualEntity() {
        if (!current() || !map.isActiveCombat() || position == null
                || (state != State.GROUND && state != State.PLANTED)) {
            discardVisualEntity();
            return;
        }
        if (visualEntity != null && (visualEntity.isRemoved() || visualEntity.planted() != planted())) discardVisualEntity();
        if (visualEntity == null) {
            SndC4Entity created = SndC4Content.C4_ENTITY.get().create(map.getServerLevel());
            if (created == null) return;
            created.bind(this, map.roomId().encode(), generation, round, planted());
            created.setPos(position);
            // Establish the sole owner before exposing the entity to world join hooks.
            visualEntity = created;
            if (!map.getServerLevel().addFreshEntity(created)) discardVisualEntity();
        } else {
            visualEntity.setPos(position);
        }
    }

    private void discardVisualEntity() {
        if (visualEntity != null) {
            visualEntity.discard();
            visualEntity = null;
        }
    }

    private boolean current() {
        return generation != null && generation.equals(map.matchGeneration()) && round == map.currentRound();
    }

    private long now() { return map.getServerLevel().getServer().overworld().getGameTime(); }
    private ServerPlayer online(UUID id) { return id == null ? null : map.getServerLevel().getServer().getPlayerList().getPlayer(id); }
    private static Vec3 grounded(BlockPos pos) { return Vec3.atBottomCenterOf(pos); }
    private Vec3 pickupPosition() { return grounded(map.deployment().pickup().orElseThrow().getPosition()); }

    private boolean eligible(ServerPlayer player) {
        return player != null && player.isAlive() && !player.isSpectator()
                && player.serverLevel() == map.getServerLevel() && map.isAliveParticipant(player.getUUID())
                && map.checkGameHasPlayer(player) && inside(player.position());
    }

    private boolean inside(Vec3 pos) {
        return Double.isFinite(pos.x) && Double.isFinite(pos.y) && Double.isFinite(pos.z)
                && map.getMapArea().getBlockInclusiveAABB().contains(pos)
                && map.getServerLevel().isInWorldBounds(BlockPos.containing(pos))
                && map.getServerLevel().getWorldBorder().isWithinBounds(BlockPos.containing(pos));
    }

    private boolean safePosition(BlockPos feet) {
        return inside(grounded(feet)) && map.getServerLevel().hasChunkAt(feet)
                && SndDeployment.safeGround(map.getServerLevel(), new SpawnPointData(map.getServerLevel().dimension(), feet, 0, 0));
    }

    private boolean hasPlantSupport(ServerPlayer player, Vec3 anchor) {
        var level = map.getServerLevel();
        BlockPos feet = BlockPos.containing(anchor);
        if (!inside(anchor) || !level.hasChunkAt(feet) || !SndDeployment.safeTerrain(level, feet)) return false;
        // Sample only the surface touching the feet, including at fractional slab and stair heights.
        double halfWidth = player.getBbWidth() / 2.0;
        AABB contact = new AABB(anchor.x - halfWidth, anchor.y - 0.02, anchor.z - halfWidth,
                anchor.x + halfWidth, anchor.y, anchor.z + halfWidth);
        return level.getBlockCollisions(player, contact).iterator().hasNext();
    }

    private boolean pickupReachable(ServerPlayer player, Vec3 target) {
        if (target == null || !inside(target) || player.position().distanceToSqr(target) > INTERACTION_RANGE * INTERACTION_RANGE) return false;
        Vec3 aim = target.add(0, .35, 0);
        var hit = map.getServerLevel().clip(new ClipContext(player.getEyePosition(), aim,
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        return hit.getType() == HitResult.Type.MISS;
    }

    private boolean defuseReachable(ServerPlayer player, Vec3 target) {
        if (target == null || !inside(target)) return false;
        Vec3 delta = player.position().subtract(target);
        return delta.x * delta.x + delta.z * delta.z <= DEFUSE_HORIZONTAL_RANGE * DEFUSE_HORIZONTAL_RANGE
                && Math.abs(delta.y) <= DEFUSE_VERTICAL_RANGE;
    }

    private String siteAt(Vec3 pos) {
        if (siteContains("A", pos)) return "A";
        return siteContains("B", pos) ? "B" : "";
    }

    /** Shared by the actual PRESS route and the prompt; neither can grant planting on its own. */
    private String plantSite(ServerPlayer player) {
        if (state != State.CARRIED || !player.getUUID().equals(carrier) || !map.isAttacker(player)) return "";
        String selected = siteAt(player.position());
        return !selected.isEmpty() && hasPlantSupport(player, player.position()) ? selected : "";
    }

    private String interactionPrompt(ServerPlayer player) {
        if (!current() || !map.isActiveCombat() || operation != null || !eligible(player)) return "none";
        boolean attack = map.isAttacker(player);
        if (state == State.GROUND && attack && pickupReachable(player, position)) return "pickup";
        if (!plantSite(player).isEmpty()) return "plant";
        if (state == State.PLANTED && !attack && defuseReachable(player, position)) return "defuse";
        return "none";
    }

    private boolean siteContains(String site, Vec3 pos) {
        return siteArea(site).filter(area -> SndDeployment.containsPlantPosition(area, pos)).isPresent();
    }

    private Optional<AreaData> siteArea(String site) {
        return "A".equals(site) ? map.deployment().siteA() : "B".equals(site) ? map.deployment().siteB() : Optional.empty();
    }

    private boolean operationValid(ServerPlayer player, Operation op) {
        if (!eligible(player) || player.getInventory().selected != op.hotbar) return false;
        if (op.action == Action.PLANT) {
            return state == State.CARRIED && player.getUUID().equals(carrier) && map.isAttacker(player)
                    && siteContains(op.site, player.position()) && hasPlantSupport(player, op.position)
                    && player.position().distanceToSqr(op.position) <= INTERACTION_RANGE * INTERACTION_RANGE;
        }
        return state == State.PLANTED && !map.isAttacker(player) && Objects.equals(position, op.position)
                && defuseReachable(player, op.position);
    }

    private void announce(boolean attackersOnly, String key, Object... args) {
        Component message = Component.translatable(key, args);
        for (UUID id : map.getMapTeams().getJoinedUUID()) {
            ServerPlayer player = online(id);
            if (player != null && (!attackersOnly || map.isAttacker(player))) player.sendSystemMessage(message);
        }
    }

    /** Every recipient receives a separately built view; hidden objective coordinates are absent. */
    public void addSnapshot(ServerPlayer viewer, Map<String, ModePlayerValue> values) {
        for (String key : OPTIONAL_SNAPSHOT_KEYS) values.remove(key);
        boolean member = viewer != null && map.checkGameHasPlayer(viewer);
        boolean attack = member && map.isAttacker(viewer);
        boolean present = member && current() && state != State.INACTIVE;
        boolean hidden = present && !attack && (state == State.GROUND || state == State.CARRIED);
        UUID match = member ? map.matchGeneration() : null;
        values.put("generation", ModePlayerValue.ofString(match == null ? "" : match.toString()));
        values.put("bombState", ModePlayerValue.ofString(!present ? "INACTIVE" : hidden ? "UNPLANTED" : state.name()));
        values.put("bombSite", ModePlayerValue.ofString(present ? site : ""));
        values.put("bombCarrying", ModePlayerValue.ofBoolean(present && Objects.equals(carrier, viewer.getUUID())));
        values.put("bombInputSequence", ModePlayerValue.ofString(Long.toString(member
                ? sequences.getOrDefault(viewer.getUUID(), -1L) : -1L)));
        values.put("fuseRemaining", ModePlayerValue.ofInt(present && planted() ? (int)Math.max(0, fuseDeadline - now()) : 0));
        if (member) {
            values.put("mapDimension", ModePlayerValue.ofString(map.getServerLevel().dimension().location().toString()));
            map.deployment().siteA().ifPresent(area -> addSite(values, "siteA", area));
            map.deployment().siteB().ifPresent(area -> addSite(values, "siteB", area));
        }
        if (present && !hidden) {
            Vec3 visiblePosition = position;
            if (carrier != null && attack) {
                ServerPlayer carriedBy = online(carrier);
                if (carriedBy != null) {
                    visiblePosition = carriedBy.position();
                    values.put("bombCarrierName", ModePlayerValue.ofString(carriedBy.getScoreboardName()));
                    values.put("bombCarrierEntityId", ModePlayerValue.ofInt(carriedBy.getId()));
                }
            }
            if (visiblePosition != null) addCoordinates(values, "bomb", visiblePosition);
        }
        boolean using = present && interacting(viewer.getUUID());
        values.put("interacting", ModePlayerValue.ofBoolean(using));
        values.put("action", ModePlayerValue.ofString(using ? operation.action.name() : "NONE"));
        int total = using ? (operation.action == Action.PLANT ? rules.plantTicks() : rules.defuseTicks()) : 0;
        values.put("actionTotal", ModePlayerValue.ofInt(total));
        values.put("actionProgress", ModePlayerValue.ofInt(using ? (int)Math.min(total, Math.max(0, now() - operation.started)) : 0));
        values.put("bombPrompt", ModePlayerValue.ofString(present ? interactionPrompt(viewer) : "none"));
    }

    private static void addSite(Map<String, ModePlayerValue> values, String prefix, AreaData site) {
        var bounds = site.getBlockInclusiveAABB();
        addCoordinates(values, prefix, bounds.getCenter());
        values.put(prefix + "Width", ModePlayerValue.ofInt((int) bounds.getXsize()));
        values.put(prefix + "Depth", ModePlayerValue.ofInt((int) bounds.getZsize()));
        // Deployment stores the clicked floor blocks. Draw on the upper face of the lower selection.
        values.put(prefix + "FloorY", ModePlayerValue.ofInt((int) bounds.minY + 1));
    }

    private static void addCoordinates(Map<String, ModePlayerValue> values, String prefix, Vec3 pos) {
        // Site coordinates use lower-case suffixes; bomb coordinates retain their public X/Y/Z keys.
        boolean bomb = "bomb".equals(prefix);
        values.put(prefix + (bomb ? "X" : "x"), ModePlayerValue.ofDouble(pos.x));
        values.put(prefix + (bomb ? "Y" : "y"), ModePlayerValue.ofDouble(pos.y));
        values.put(prefix + (bomb ? "Z" : "z"), ModePlayerValue.ofDouble(pos.z));
    }
}
