package com.cdp.codpattern.snd.storage;

import com.cdp.codpattern.app.match.management.MapNameValidation;
import com.cdp.codpattern.app.match.persistence.CommonModeMapData;
import com.cdp.codpattern.app.match.persistence.MapDefinitionCodec;
import com.cdp.codpattern.app.match.persistence.ModeMapMutationProvider;
import com.cdp.codpattern.compat.fpsmatch.map.FpsMatchMapRegistry;
import com.cdp.codpattern.config.storage.MapStorageRegistration;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.room.SndMap;
import com.google.gson.JsonObject;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import com.phasetranscrystal.fpsmatch.core.data.save.FPSMDataManager;
import com.phasetranscrystal.fpsmatch.core.data.save.SaveHolder;
import com.phasetranscrystal.fpsmatch.core.event.RegisterFPSMSaveDataEvent;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SndMapStorage implements ModeMapMutationProvider {
    public static final SndMapStorage INSTANCE = new SndMapStorage();
    public static final String DIRECTORY = SndAddon.GAME_TYPE;
    private static final int SCHEMA_VERSION = 2;

    private SndMapStorage() { }

    public record MapData(int schemaVersion, String gameType, String mapName, ResourceLocation levelName,
                          AreaData areaData, Optional<SpawnPointData> matchEndTeleportPoint,
                          Optional<SndDeployment> layout) {
        public static final Codec<MapData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.INT.fieldOf("schemaVersion").forGetter(MapData::schemaVersion),
                Codec.STRING.fieldOf("gameType").forGetter(MapData::gameType),
                Codec.STRING.fieldOf("mapName").forGetter(MapData::mapName),
                ResourceLocation.CODEC.fieldOf("levelName").forGetter(MapData::levelName),
                AreaData.CODEC.fieldOf("areaData").forGetter(MapData::areaData),
                SndDeployment.optional("matchEndTeleportPoint", SpawnPointData.CODEC).forGetter(MapData::matchEndTeleportPoint),
                SndDeployment.optional("layout", SndDeployment.LAYOUT_CODEC).forGetter(MapData::layout)
        ).apply(instance, MapData::new));

        public MapData {
            if (!SndAddon.GAME_TYPE.equals(gameType) || schemaVersion < 1 || schemaVersion > SCHEMA_VERSION
                    || (schemaVersion == SCHEMA_VERSION) != layout.isPresent()) {
                throw new IllegalArgumentException("Unsupported Search and Destroy map type or schema version");
            }
            var name = MapNameValidation.validate(mapName);
            if (!name.valid() || !name.normalized().equals(mapName)) {
                throw new IllegalArgumentException("Invalid map name: " + mapName);
            }
            layout.ifPresent(value -> {
                var problems = value.geometryProblems(levelName, areaData);
                if (!problems.isEmpty()) throw new IllegalArgumentException(problems.get(0));
            });
        }

        private SndDeployment deployment() {
            return layout.orElse(SndDeployment.EMPTY).withEndPoint(matchEndTeleportPoint);
        }

        private SndMap instantiate(ServerLevel level) {
            if (!levelName.equals(level.dimension().location())) {
                throw new IllegalArgumentException("Map " + mapName + " belongs to " + levelName);
            }
            SndMap map = new SndMap(level, mapName, areaData);
            map.replaceDeployment(deployment());
            return map;
        }
    }

    @SubscribeEvent
    public static void registerSaveData(RegisterFPSMSaveDataEvent event) {
        var holder = new SaveHolder.Builder<>(MapData.CODEC)
                .withReadHandler(SndMapStorage::load)
                .withWriteHandler(manager -> FpsMatchMapRegistry.listMaps(SndAddon.GAME_TYPE)
                        .forEach(map -> INSTANCE.save(map, manager)))
                .build();
        event.registerMapData(MapData.class, new MapStorageRegistration(SndAddon.GAME_TYPE, SndAddon.MOD_ID,
                DIRECTORY, List.of(), holder::decodeFromJson, null), holder);
    }

    private static void load(MapData data) {
        if (FpsMatchMapRegistry.findByName(SndAddon.GAME_TYPE, data.mapName()).isPresent()) {
            return;
        }
        var server = FPSMCore.getInstance().getServer();
        ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, data.levelName()));
        if (level == null) {
            throw new IllegalStateException("Missing dimension " + data.levelName() + " for map " + data.mapName());
        }
        SndMap map = data.instantiate(level);
        try {
            FpsMatchMapRegistry.register(SndAddon.GAME_TYPE, map);
        } catch (RuntimeException error) {
            INSTANCE.retire(map);
            throw error;
        }
    }

    @Override
    public String gameType() {
        return SndAddon.GAME_TYPE;
    }

    @Override
    public MapData capturePayload(BaseMap map) {
        SndMap snd = (SndMap) map;
        return data(snd, snd.deployment());
    }

    @Override
    public void applyPayload(BaseMap map, Object payload) {
        ((SndMap) map).replaceDeployment(((MapData) payload).deployment());
    }

    @Override
    public SndMap createMap(ServerLevel level, CommonModeMapData common, Object payload) {
        var config = payload == null ? SndDeployment.EMPTY.withEndPoint(common.fallbackExitPoint())
                : ((MapData) payload).deployment();
        return new MapData(SCHEMA_VERSION, common.gameType(), common.mapName(),
                ResourceLocation.parse(common.levelName()), common.areaData(), config.endPoint(), Optional.of(config))
                .instantiate(level);
    }

    @Override
    public void save(BaseMap map, FPSMDataManager manager) {
        manager.saveData(capturePayload(map), map.getMapName(), true);
    }

    @Override
    public FPSMDataManager.DeleteStatus delete(String mapName, FPSMDataManager manager) {
        return manager.deleteData(MapData.class, mapName);
    }

    public static boolean editable(SndMap map) {
        return map.isDeploymentEditable()
                && !ServerMapStorage.get(map.getServerLevel().getServer()).blocked(SndAddon.GAME_TYPE)
                && FpsMatchMapRegistry.findByName(SndAddon.GAME_TYPE, map.getMapName()).orElse(null) == map;
    }

    /** Commit on the server thread. Publish the new in-memory layout only after its atomic file write. */
    public static void update(ServerPlayer admin, SndMap map, UUID expectedVersion, SndDeployment replacement) {
        if (admin == null || !admin.hasPermissions(2) || !admin.server.isSameThread())
            throw new IllegalStateException(SndDeployment.PREFIX + "permission");
        // Exit points may be marked in another dimension; all arena geometry stays map-local.
        if (admin.serverLevel() != map.getServerLevel()
                && !replacement.withEndPoint(map.deployment().endPoint()).equals(map.deployment()))
            throw new IllegalArgumentException(SndDeployment.PREFIX + "dimension");
        if (!editable(map)) throw new IllegalStateException(SndDeployment.PREFIX + "locked");
        if (!map.deploymentVersion().equals(expectedVersion)) throw new IllegalStateException(SndDeployment.PREFIX + "stale");
        replacement.validateChange(map, map.deployment());
        if (replacement.equals(map.deployment())) return;

        try (var ignored = ServerMapStorage.get(admin.server).beginManagement(SndAddon.GAME_TYPE)) {
            FPSMCore.getInstance().getFPSMDataManager().saveData(data(map, replacement), map.getMapName(), true);
            map.replaceDeployment(replacement);
        } catch (RuntimeException failure) {
            throw new IllegalStateException(SndDeployment.PREFIX + "save_failed", failure);
        }
        map.syncToClient();
    }

    private static MapData data(SndMap map, SndDeployment config) {
        return new MapData(SCHEMA_VERSION, SndAddon.GAME_TYPE, map.getMapName(),
                map.getServerLevel().dimension().location(), map.getMapArea(), config.endPoint(), Optional.of(config));
    }

    @Override
    public JsonObject captureDefinition(BaseMap map) {
        return MapDefinitionCodec.encode(MapData.CODEC, capturePayload(map));
    }

    @Override
    public SndMap createRenamed(ServerLevel level, JsonObject definition, String newName) {
        return MapDefinitionCodec.decode(MapData.CODEC, MapDefinitionCodec.withName(definition, newName))
                .instantiate(level);
    }

    @Override
    public void retire(BaseMap map) {
        ((SndMap) map).getMapTeams().retireCreatedScoreboardTeams();
    }
}
