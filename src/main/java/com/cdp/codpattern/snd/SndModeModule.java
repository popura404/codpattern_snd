package com.cdp.codpattern.snd;

import com.cdp.codpattern.app.match.editor.ModeEndTeleportSupport;
import com.cdp.codpattern.app.match.extension.ModeModule;
import com.cdp.codpattern.app.match.extension.ModeHeldToolPreviewContributor;
import com.cdp.codpattern.app.match.model.ClientModePresentation;
import com.cdp.codpattern.app.match.model.GameModeDefinition;
import com.cdp.codpattern.app.match.model.JoinPolicy;
import com.cdp.codpattern.app.match.model.LifecycleKind;
import com.cdp.codpattern.app.match.model.ModeCapability;
import com.cdp.codpattern.app.match.model.ModeFamily;
import com.cdp.codpattern.app.match.model.ScoreboardKind;
import com.cdp.codpattern.app.match.model.TeamDescriptor;
import com.cdp.codpattern.app.match.model.TeamPolicy;
import com.cdp.codpattern.snd.room.SndRuntimeProvider;
import com.cdp.codpattern.snd.deploy.SndDeployPreview;
import com.cdp.codpattern.snd.storage.SndMapStorage;
import net.minecraft.resources.ResourceLocation;

import java.util.List;
import java.util.Optional;
import java.util.Set;

enum SndModeModule implements ModeModule {
    INSTANCE;

    @Override public List<ModeHeldToolPreviewContributor> heldToolPreviewContributors() {
        return List.of(SndDeployPreview.INSTANCE);
    }

    @Override
    public ResourceLocation id() {
        return ResourceLocation.fromNamespaceAndPath(SndAddon.MOD_ID, "mode");
    }

    @Override
    public List<GameModeDefinition> definitions() {
        return List.of(new GameModeDefinition(
                SndAddon.GAME_TYPE, List.of("snd"),
                "mode.codpattern_snd.name", "mode.codpattern_snd.room",
                "mode.codpattern_snd.create_hint",
                List.of(new TeamDescriptor("red", "team.codpattern_snd.red", "team.codpattern_snd.red.short", 0xFFEF6661),
                        new TeamDescriptor("blue", "team.codpattern_snd.blue", "team.codpattern_snd.blue.short", 0xFF61A1EF)),
                ModeFamily.PVP_TEAM, TeamPolicy.FIXED_TEAMS, JoinPolicy.SPECTATE_AFTER_START,
                LifecycleKind.WAVE_OR_ROUND_LOOP, ScoreboardKind.TEAM_SCORE,
                Set.of(ModeCapability.TEAM_SELECTION, ModeCapability.READY_STATE, ModeCapability.START_VOTE,
                        ModeCapability.MATCH_END_TELEPORT, ModeCapability.ROUND_START_SPAWNS,
                        ModeCapability.MODE_SPECIFIC_MAP_FEATURES),
                Optional.of(SndRuntimeProvider.INSTANCE), Optional.of(SndMapStorage.INSTANCE),
                Optional.of(ModeEndTeleportSupport.schema()),
                Optional.of(new ClientModePresentation(ResourceLocation.fromNamespaceAndPath(SndAddon.MOD_ID,
                        "textures/gui/modes/search_and_destroy_preview.png"), 800, 600, SndTheme.ACCENT,
                        "mode.codpattern_snd.description", ""))));
    }
}
