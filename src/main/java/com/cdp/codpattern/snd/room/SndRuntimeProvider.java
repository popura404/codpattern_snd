package com.cdp.codpattern.snd.room;

import com.cdp.codpattern.app.match.GameModeRuntimeProvider;
import com.cdp.codpattern.app.match.ModeRoomHandle;
import com.cdp.codpattern.compat.fpsmatch.map.FpsMatchMapRegistry;
import com.cdp.codpattern.snd.SndAddon;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;
import net.minecraft.server.level.ServerLevel;

import java.util.Optional;
import java.util.stream.Stream;

public final class SndRuntimeProvider implements GameModeRuntimeProvider {
    public static final SndRuntimeProvider INSTANCE = new SndRuntimeProvider();

    private SndRuntimeProvider() { }

    @Override
    public String gameType() {
        return SndAddon.GAME_TYPE;
    }

    @Override
    public SndMap createMap(ServerLevel level, String mapName, AreaData area) {
        return new SndMap(level, mapName, area);
    }

    @Override
    public Optional<ModeRoomHandle> roomHandle(BaseMap map) {
        return map instanceof SndMap snd ? Optional.of(snd.roomHandle()) : Optional.empty();
    }

    @Override
    public Stream<ModeRoomHandle> listRoomHandles() {
        if (!FPSMCore.initialized()) return Stream.empty();
        return FpsMatchMapRegistry.listMaps(gameType()).stream().flatMap(map -> roomHandle(map).stream());
    }
}
