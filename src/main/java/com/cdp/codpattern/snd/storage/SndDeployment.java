package com.cdp.codpattern.snd.storage;

import com.cdp.codpattern.snd.room.SndMap;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.MapLike;
import com.mojang.serialization.RecordBuilder;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/** Map-owned geometry. Team colors keep their identities while roles exchange these spawn lists. */
public record SndDeployment(List<SpawnPointData> attackSpawns, List<SpawnPointData> defendSpawns,
                            Optional<SpawnPointData> pickup, Optional<AreaData> siteA, Optional<AreaData> siteB,
                            Optional<SpawnPointData> endPoint) {
    static final String PREFIX = "deployment.codpattern_snd.";
    public static final int MAX_SPAWNS = 32;
    public static final SndDeployment EMPTY = new SndDeployment(List.of(), List.of(), Optional.empty(),
            Optional.empty(), Optional.empty(), Optional.empty());

    // The common end point stays in the same top-level field that v1 and the core editor already use.
    static final Codec<SndDeployment> LAYOUT_CODEC = RecordCodecBuilder.create(instance -> instance.group(
            SpawnPointData.CODEC.listOf().fieldOf("attackSpawns").forGetter(SndDeployment::attackSpawns),
            SpawnPointData.CODEC.listOf().fieldOf("defendSpawns").forGetter(SndDeployment::defendSpawns),
            optional("pickup", SpawnPointData.CODEC).forGetter(SndDeployment::pickup),
            optional("siteA", AreaData.CODEC).forGetter(SndDeployment::siteA),
            optional("siteB", AreaData.CODEC).forGetter(SndDeployment::siteB)
    ).apply(instance, (attack, defend, pickup, siteA, siteB) ->
            new SndDeployment(attack, defend, pickup, siteA, siteB, Optional.empty())));

    public SndDeployment {
        if (attackSpawns.size() > MAX_SPAWNS || defendSpawns.size() > MAX_SPAWNS)
            throw new IllegalArgumentException(PREFIX + "invalid_spawn");
        attackSpawns = attackSpawns.stream().map(SndDeployment::copyPoint).toList();
        defendSpawns = defendSpawns.stream().map(SndDeployment::copyPoint).toList();
        pickup = pickup.map(SndDeployment::copyPoint);
        siteA = siteA.map(SndDeployment::copyArea);
        siteB = siteB.map(SndDeployment::copyArea);
        endPoint = endPoint.map(SndDeployment::copyPoint);
    }

    public SndDeployment withEndPoint(Optional<SpawnPointData> point) {
        return new SndDeployment(attackSpawns, defendSpawns, pickup, siteA, siteB, point);
    }

    /** Full playability check. A draft can be persisted with missing layers. */
    public List<String> problems(SndMap map) {
        var found = new LinkedHashSet<String>(geometryProblems(map.getServerLevel().dimension().location(), map.getMapArea()));
        if (attackSpawns.isEmpty()) found.add(PREFIX + "missing_attack");
        if (defendSpawns.isEmpty()) found.add(PREFIX + "missing_defend");
        if (pickup.isEmpty()) found.add(PREFIX + "missing_pickup");
        if (siteA.isEmpty()) found.add(PREFIX + "missing_a");
        if (siteB.isEmpty()) found.add(PREFIX + "missing_b");
        // Older layouts can load even if their selected floor is entirely outside the playable map.
        AABB arena = map.getMapArea().getBlockInclusiveAABB();
        if (Stream.concat(siteA.stream(), siteB.stream()).map(AreaData::getBlockInclusiveAABB)
                .anyMatch(site -> site.maxY < arena.minY || site.minY >= arena.maxY))
            found.add(PREFIX + "site_height");
        if (!found.contains(PREFIX + "invalid_spawn") && !found.contains(PREFIX + "invalid_pickup"))
            checkGround(map.getServerLevel(), attackSpawns, defendSpawns, pickup, found);
        return List.copyOf(found);
    }

    /** Check bounds before touching world chunks. Newly placed positions also need usable ground. */
    void validateChange(SndMap map, SndDeployment previous) {
        ServerLevel level = map.getServerLevel();
        var found = geometryProblems(level.dimension().location(), map.getMapArea());
        if (found.isEmpty()) {
            var newAttack = attackSpawns.stream().filter(point -> !previous.attackSpawns.contains(point)).toList();
            var newDefend = defendSpawns.stream().filter(point -> !previous.defendSpawns.contains(point)).toList();
            checkGround(level, newAttack, newDefend, pickup.filter(point -> !previous.pickup.equals(pickup)), found);
            for (AreaData site : Stream.concat(siteA.stream(), siteB.stream()).toList()) {
                if (!inWorld(level, site.pos1()) || !inWorld(level, site.pos2())) found.add(PREFIX + "invalid_site");
            }
            if (!endPoint.equals(previous.endPoint) && endPoint.isPresent()) {
                var point = endPoint.get();
                var destination = level.getServer().getLevel(point.getDimension());
                if (destination == null || !safeGround(destination, point)) found.add(PREFIX + "invalid_end");
            }
        }
        if (!found.isEmpty()) throw new IllegalArgumentException(found.get(0));
    }

    List<String> geometryProblems(ResourceLocation dimension, AreaData bounds) {
        var found = new ArrayList<String>();
        var positions = new HashSet<BlockPos>();
        if (Stream.concat(attackSpawns.stream(), defendSpawns.stream())
                .anyMatch(point -> !inside(dimension, bounds, point) || !positions.add(point.getPosition())))
            found.add(PREFIX + "invalid_spawn");
        if (pickup.isPresent() && !inside(dimension, bounds, pickup.get())) found.add(PREFIX + "invalid_pickup");
        if (Stream.concat(siteA.stream(), siteB.stream()).anyMatch(site ->
                !containsHorizontal(bounds, Vec3.atCenterOf(site.pos1()))
                        || !containsHorizontal(bounds, Vec3.atCenterOf(site.pos2()))))
            found.add(PREFIX + "invalid_site");
        if (siteA.isPresent() && siteB.isPresent()
                && overlapsHorizontal(siteA.get(), siteB.get()))
            found.add(PREFIX + "overlap");
        return found;
    }

    public static boolean containsHorizontal(AreaData area, Vec3 position) {
        return containsHorizontal(area.getBlockInclusiveAABB(), position);
    }

    private static boolean containsHorizontal(AABB bounds, Vec3 position) {
        return position.x >= bounds.minX && position.x < bounds.maxX
                && position.z >= bounds.minZ && position.z < bounds.maxZ;
    }

    /** The top face is plantable so two marks on the same floor include a player standing on it. */
    public static boolean containsPlantPosition(AreaData site, Vec3 feet) {
        AABB bounds = site.getBlockInclusiveAABB();
        return containsHorizontal(bounds, feet) && feet.y >= bounds.minY && feet.y <= bounds.maxY;
    }

    private static boolean overlapsHorizontal(AreaData first, AreaData second) {
        AABB a = first.getBlockInclusiveAABB();
        AABB b = second.getBlockInclusiveAABB();
        return a.minX < b.maxX && a.maxX > b.minX && a.minZ < b.maxZ && a.maxZ > b.minZ;
    }

    private static boolean inside(ResourceLocation dimension, AreaData bounds, SpawnPointData point) {
        return dimension.equals(point.getDimension().location()) && contains(bounds, point.getPosition())
                && Float.isFinite(point.getYaw()) && Float.isFinite(point.getPitch());
    }

    private static boolean contains(AreaData area, BlockPos pos) {
        return area.getBlockInclusiveAABB().contains(Vec3.atCenterOf(pos));
    }

    private static void checkGround(ServerLevel level, List<SpawnPointData> attack, List<SpawnPointData> defend,
                                    Optional<SpawnPointData> pickup, Collection<String> found) {
        if (attack.stream().anyMatch(point -> !safeGround(level, point))) found.add(PREFIX + "unsafe_attack");
        if (defend.stream().anyMatch(point -> !safeGround(level, point))) found.add(PREFIX + "unsafe_defend");
        if (pickup.isPresent() && !safeGround(level, pickup.get())) found.add(PREFIX + "unsafe_pickup");
    }

    private static boolean inWorld(ServerLevel level, BlockPos pos) {
        return level.isInWorldBounds(pos) && level.getWorldBorder().isWithinBounds(pos);
    }

    public static boolean safeGround(ServerLevel level, SpawnPointData point) {
        var feet = point.getPosition();
        if (!level.dimension().equals(point.getDimension()) || !Float.isFinite(point.getYaw())
                || !Float.isFinite(point.getPitch()) || !safeTerrain(level, feet)) return false;
        AABB body = new AABB(feet.getX() + 0.2, feet.getY(), feet.getZ() + 0.2,
                feet.getX() + 0.8, feet.getY() + 1.8, feet.getZ() + 0.8);
        return !level.getBlockCollisions(null, body).iterator().hasNext()
                && level.getBlockCollisions(null, body.move(0, -0.02, 0)).iterator().hasNext();
    }

    public static boolean safeTerrain(ServerLevel level, BlockPos feet) {
        if (!inWorld(level, feet) || !inWorld(level, feet.above())
                || !level.getFluidState(feet).isEmpty() || !level.getFluidState(feet.above()).isEmpty()) return false;
        for (BlockPos pos : List.of(feet.below(), feet, feet.above())) {
            var state = level.getBlockState(pos);
            if (state.is(BlockTags.FIRE) || state.is(BlockTags.CAMPFIRES) || state.is(Blocks.MAGMA_BLOCK)
                    || state.is(Blocks.CACTUS) || state.is(Blocks.SWEET_BERRY_BUSH) || state.is(Blocks.POWDER_SNOW)
                    || state.is(Blocks.WITHER_ROSE)) return false;
        }
        return true;
    }

    private static SpawnPointData copyPoint(SpawnPointData point) {
        return new SpawnPointData(point.getDimension(), point.getPosition().immutable(),
                point.getYaw(), point.getPitch(), point.getKind());
    }

    private static AreaData copyArea(AreaData area) {
        return new AreaData(area.pos1().immutable(), area.pos2().immutable());
    }

    // DFU's optionalFieldOf discards decode errors. A present but malformed field must fail the load.
    static <T> MapCodec<Optional<T>> optional(String name, Codec<T> codec) {
        return new MapCodec<>() {
            @Override public <V> Stream<V> keys(DynamicOps<V> ops) { return Stream.of(ops.createString(name)); }
            @Override public <V> DataResult<Optional<T>> decode(DynamicOps<V> ops, MapLike<V> input) {
                V value = input.get(name);
                return value == null ? DataResult.success(Optional.empty()) : codec.parse(ops, value).map(Optional::of);
            }
            @Override public <V> RecordBuilder<V> encode(Optional<T> value, DynamicOps<V> ops, RecordBuilder<V> out) {
                return value.isPresent() ? out.add(name, codec.encodeStart(ops, value.get())) : out;
            }
        };
    }
}
