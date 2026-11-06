package com.cdp.codpattern.snd.deploy;

import com.cdp.codpattern.app.match.management.MapNameValidation;
import com.cdp.codpattern.compat.fpsmatch.map.FpsMatchMapRegistry;
import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.room.SndMap;
import com.cdp.codpattern.snd.storage.SndDeployment;
import com.cdp.codpattern.snd.storage.SndMapStorage;
import com.mojang.logging.LogUtils;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolAccessHelper;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolInteractionAction;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolInteractionHit;
import com.phasetranscrystal.fpsmatch.common.service.MapCreationService;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;

/** All draft edits run on the server thread. No client-supplied coordinates are accepted by the GUI. */
public final class SndDeployService {
    public enum Action { CREATE, SELECT, NEXT, PREVIOUS, NEW, FIELD, SAVE, CLEAR, DISCARD, VALIDATE, NAME }
    public enum Field {
        BOUNDS, ATTACK, DEFEND, PICKUP, SITE_A, SITE_B, END;
        public boolean paired() { return this == BOUNDS || this == SITE_A || this == SITE_B; }
        public boolean site() { return this == SITE_A || this == SITE_B; }
        public String label() { return "tool.codpattern_snd.field." + name().toLowerCase(Locale.ROOT); }
    }

    private static final Map<ServerPlayer, Draft> DRAFTS = new WeakHashMap<>();
    private SndDeployService() { }

    private static final class Draft {
        final ItemStack tool;
        final String dimension;
        UUID session = UUID.randomUUID();
        UUID mapVersion;
        Field field = Field.BOUNDS;
        String selected = "";
        String name = "";
        BlockPos first;
        BlockPos second;
        float yaw;
        Component feedback = Component.empty();

        Draft(ServerPlayer player) {
            tool = player.getMainHandItem();
            dimension = player.serverLevel().dimension().location().toString();
        }

        boolean pending() { return first != null || second != null; }
        void clearPicks() { first = null; second = null; }
        void bind(SndMap map) {
            selected = map.getMapName();
            name = selected;
            mapVersion = map.deploymentVersion();
            field = Field.ATTACK;
            clearPicks();
        }
    }

    private static Draft current(ServerPlayer player) {
        if (!ToolAccessHelper.ensureAdminAccess(player) || !player.getMainHandItem().is(SndDeploymentTool.ITEM.get())) {
            return null;
        }
        Draft draft = DRAFTS.get(player);
        if (draft == null || draft.tool != player.getMainHandItem()
                || !draft.dimension.equals(player.serverLevel().dimension().location().toString())) {
            draft = new Draft(player);
            DRAFTS.put(player, draft);
        }
        return draft;
    }

    record Preview(SndMap map, Field field, BlockPos first, BlockPos second, float yaw) { }

    static Preview preview(ServerPlayer player) {
        Draft draft = DRAFTS.get(player);
        if (draft == null || draft.tool != player.getMainHandItem()
                || !draft.dimension.equals(player.serverLevel().dimension().location().toString())) return null;
        SndMap map = draft.selected.isEmpty() ? null : find(draft.selected);
        if (!draft.selected.isEmpty() && map == null) return null;
        boolean current = map == null || map.deploymentVersion().equals(draft.mapVersion);
        return new Preview(map, draft.field, current ? draft.first : null,
                current ? draft.second : null, draft.yaw);
    }

    public static SndDeployView open(ServerPlayer player) {
        Draft draft = current(player);
        if (draft == null) return null;
        return snapshot(draft);
    }

    static void capture(ServerPlayer player, ToolInteractionAction action, ToolInteractionHit hit) {
        Draft draft = current(player);
        if (draft == null) return;
        SndMap map = find(draft.selected);
        Component problem = editProblem(draft, map);
        if (problem == null && map != null && player.serverLevel() != map.getServerLevel() && draft.field != Field.END) {
            problem = Component.translatable("deployment.codpattern_snd.dimension");
        }
        BlockPos clicked = hit.clickedBlockPos();
        if (problem == null && (!player.serverLevel().isInWorldBounds(clicked) || !player.serverLevel().hasChunkAt(clicked)
                || !player.serverLevel().getWorldBorder().isWithinBounds(clicked)
                || player.getEyePosition().distanceToSqr(Vec3.atCenterOf(clicked)) > 64)) {
            problem = message("out_of_reach");
        }
        if (problem != null) {
            draft.feedback = problem;
            player.displayClientMessage(problem, true);
            return;
        }
        boolean second = action == ToolInteractionAction.RIGHT_CLICK_BLOCK && draft.field.paired();
        BlockPos pos = draft.field.paired() ? clicked : hit.placementPos();
        if (second) draft.second = pos; else draft.first = pos;
        draft.yaw = player.getYRot();
        draft.session = UUID.randomUUID();
        draft.feedback = message("marked", Component.translatable(draft.field.label()), second ? 2 : 1, coord(pos, draft.field));
        player.displayClientMessage(draft.feedback, true);
    }

    /** The screen supplies a proposed hit. Resolve the actual block and face from the player's eyes. */
    public static SndDeployView pick(ServerPlayer player, UUID session, boolean second, BlockPos expected, Vec3 target) {
        Draft draft = current(player);
        if (draft == null) return null;
        if (!draft.session.equals(session)) {
            draft.feedback = message("expired");
            return snapshot(draft);
        }
        Vec3 eye = player.getEyePosition();
        Vec3 delta = target.subtract(eye);
        double reach = Math.min(8, player.getBlockReach());
        if (delta.lengthSqr() > 0 && delta.lengthSqr() <= reach * reach) {
            var hit = player.level().clip(new ClipContext(eye, target.add(delta.normalize().scale(0.001)),
                    ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
            if (hit.getType() == HitResult.Type.BLOCK && expected.equals(hit.getBlockPos())) {
                capture(player, second ? ToolInteractionAction.RIGHT_CLICK_BLOCK : ToolInteractionAction.LEFT_CLICK_BLOCK,
                        ToolInteractionHit.fromClicked(hit.getBlockPos(), hit.getDirection()));
                return snapshot(draft);
            }
        }
        draft.feedback = message("out_of_reach");
        return snapshot(draft);
    }

    public static SndDeployView perform(ServerPlayer player, UUID session, Action action, String value) {
        Draft draft = current(player);
        if (draft == null) return null;
        if (!draft.session.equals(session)) {
            draft.feedback = message("expired");
            return snapshot(draft);
        }
        draft.session = UUID.randomUUID();
        SndMap map = find(draft.selected);
        try {
            draft.feedback = act(player, draft, map, action, value);
        } catch (IllegalArgumentException | IllegalStateException error) {
            String key = error.getMessage();
            if (key != null && key.startsWith("deployment.codpattern_snd.")) draft.feedback = Component.translatable(key);
            else {
                LogUtils.getLogger().warn("S&D deployment action {} failed for {}", action, draft.selected, error);
                draft.feedback = Component.translatable("deployment.codpattern_snd.save_failed");
            }
        }
        return snapshot(draft);
    }

    private static Component act(ServerPlayer player, Draft draft, SndMap map, Action action, String value) {
        if (action == Action.DISCARD) {
            draft.clearPicks();
            if (map != null) draft.mapVersion = map.deploymentVersion();
            return message("discarded");
        }
        if (action == Action.NAME) {
            if (draft.selected.isEmpty()) draft.name = value;
            return draft.feedback;
        }
        if (action == Action.CREATE) return create(player, draft, value);
        if (action == Action.NEW || action == Action.SELECT || action == Action.NEXT || action == Action.PREVIOUS) {
            if (draft.pending()) return message("unsaved");
            if (action == Action.NEW) {
                draft.name = draft.selected = "";
                draft.mapVersion = null;
                draft.field = Field.BOUNDS;
                return message("draft");
            }
            SndMap target;
            if (action == Action.SELECT) {
                target = find(value.trim());
            } else {
                var names = FpsMatchMapRegistry.listMaps(SndAddon.GAME_TYPE).stream()
                        .map(m -> m.getMapName()).sorted().toList();
                if (names.isEmpty()) return message("no_maps");
                int index = names.indexOf(draft.selected);
                if (index < 0 && action == Action.PREVIOUS) index = 0;
                target = find(names.get(Math.floorMod(index + (action == Action.NEXT ? 1 : -1), names.size())));
            }
            if (target == null) return message("not_found");
            draft.bind(target);
            return message("loaded", target.getMapName());
        }
        if (map == null) return message("not_found");
        if (action == Action.VALIDATE) {
            var problems = map.deployment().problems(map);
            if (problems.isEmpty()) return message("valid");
            problems.forEach(key -> player.sendSystemMessage(Component.translatable(key)));
            return message("invalid", problems.size(), Component.translatable(problems.get(0)));
        }
        Component problem = editProblem(draft, map);
        if (problem != null) return problem;
        if (action == Action.FIELD) {
            if (draft.pending()) return message("unsaved");
            for (Field field : Field.values()) {
                if (field != Field.BOUNDS && field.name().equals(value)) {
                    draft.field = field;
                    return message("choose", Component.translatable(field.label()));
                }
            }
            return message("not_found");
        }
        if (draft.field == Field.BOUNDS) return message("not_found");
        if (action == Action.CLEAR && draft.pending()) return message("unsaved");
        if (action == Action.SAVE && (draft.first == null || (draft.field.paired() && draft.second == null))) {
            return message("missing_marks");
        }
        if (action != Action.SAVE && action != Action.CLEAR) return message("not_found");
        if (player.serverLevel() != map.getServerLevel() && draft.field != Field.END) {
            return Component.translatable("deployment.codpattern_snd.dimension");
        }
        SndDeployment changed = change(draft, map.deployment(), player, action == Action.CLEAR);
        SndMapStorage.update(player, map, draft.mapVersion, changed);
        draft.mapVersion = map.deploymentVersion();
        draft.clearPicks();
        return message("saved", Component.translatable(draft.field.label()));
    }

    private static Component create(ServerPlayer player, Draft draft, String rawName) {
        if (!draft.selected.isEmpty() || draft.field != Field.BOUNDS) return message("new_first");
        draft.name = rawName;
        if (draft.first == null || draft.second == null) return message("missing_marks");
        if (draft.first.equals(draft.second)) return message("same_corners");
        var name = MapNameValidation.validate(rawName);
        if (!name.valid()) return Component.translatable("screen.codpattern.map_admin.result.invalid_name");
        if (FpsMatchMapRegistry.listMaps(SndAddon.GAME_TYPE).stream()
                .anyMatch(m -> m.getMapName().equalsIgnoreCase(name.normalized()))) {
            return Component.translatable("message.fpsm.map_creator_tool.duplicate_map", name.normalized());
        }
        if (!player.serverLevel().isInWorldBounds(draft.first) || !player.serverLevel().isInWorldBounds(draft.second)
                || !player.serverLevel().getWorldBorder().isWithinBounds(draft.first)
                || !player.serverLevel().getWorldBorder().isWithinBounds(draft.second)) {
            return message("out_of_reach");
        }
        var result = MapCreationService.instance().createMap(player, SndAddon.GAME_TYPE, name.normalized(), draft.first, draft.second);
        if (result.success()) draft.bind((SndMap) result.map());
        return Component.translatable(result.messageKey(), result.arguments().toArray());
    }

    private static SndDeployment change(Draft draft, SndDeployment data, ServerPlayer player, boolean clear) {
        var attack = new ArrayList<>(data.attackSpawns());
        var defend = new ArrayList<>(data.defendSpawns());
        var pickup = data.pickup();
        var siteA = data.siteA();
        var siteB = data.siteB();
        var end = data.endPoint();
        Optional<SpawnPointData> point = clear || draft.field.paired() ? Optional.empty()
                : Optional.of(new SpawnPointData(player.serverLevel().dimension(), draft.first, draft.yaw, 0));
        switch (draft.field) {
            case ATTACK, DEFEND -> {
                var list = draft.field == Field.ATTACK ? attack : defend;
                if (clear) {
                    if (!list.isEmpty()) list.remove(list.size() - 1);
                } else {
                    SpawnPointData add = point.orElseThrow();
                    // Re-marking a block updates the facing without duplicating its spawn.
                    list.removeIf(existing -> existing.getPosition().equals(add.getPosition()));
                    list.add(add);
                }
            }
            case PICKUP -> pickup = point;
            case END -> end = point;
            case SITE_A, SITE_B -> {
                var area = clear ? Optional.<AreaData>empty() : Optional.of(new AreaData(draft.first, draft.second));
                if (draft.field == Field.SITE_A) siteA = area; else siteB = area;
            }
            default -> throw new IllegalStateException("Unexpected field");
        }
        return new SndDeployment(attack, defend, pickup, siteA, siteB, end);
    }

    private static SndMap find(String name) {
        return FpsMatchMapRegistry.findByName(SndAddon.GAME_TYPE, name).filter(SndMap.class::isInstance)
                .map(SndMap.class::cast).orElse(null);
    }

    private static Component editProblem(Draft draft, SndMap map) {
        if (draft.selected.isEmpty()) return null;
        if (map == null || !map.deploymentVersion().equals(draft.mapVersion)) {
            return Component.translatable("deployment.codpattern_snd.stale");
        }
        return SndMapStorage.editable(map) ? null : Component.translatable("deployment.codpattern_snd.locked");
    }

    private static SndDeployView snapshot(Draft draft) {
        var map = find(draft.selected);
        var problem = editProblem(draft, map);
        Component stored = map == null ? message("draft") : stored(draft.field, map.deployment());
        return new SndDeployView(draft.session, draft.selected, draft.name, draft.dimension, draft.field,
                coord(draft.first, draft.field), coord(draft.second, draft.field), draft.pending(), problem == null,
                map == null ? 0 : storedFields(map.deployment()), stored,
                problem != null ? problem : draft.feedback);
    }

    private static int storedFields(SndDeployment deployment) {
        int bits = 1 << Field.BOUNDS.ordinal();
        if (!deployment.attackSpawns().isEmpty()) bits |= 1 << Field.ATTACK.ordinal();
        if (!deployment.defendSpawns().isEmpty()) bits |= 1 << Field.DEFEND.ordinal();
        if (deployment.pickup().isPresent()) bits |= 1 << Field.PICKUP.ordinal();
        if (deployment.siteA().isPresent()) bits |= 1 << Field.SITE_A.ordinal();
        if (deployment.siteB().isPresent()) bits |= 1 << Field.SITE_B.ordinal();
        if (deployment.endPoint().isPresent()) bits |= 1 << Field.END.ordinal();
        return bits;
    }

    private static Component stored(Field field, SndDeployment data) {
        return switch (field) {
            case ATTACK, DEFEND -> {
                List<SpawnPointData> points = field == Field.ATTACK ? data.attackSpawns() : data.defendSpawns();
                yield message("stored_points", points.size(),
                        points.isEmpty() ? "—" : coord(points.get(points.size() - 1).getPosition()));
            }
            case SITE_A, SITE_B -> {
                var area = field == Field.SITE_A ? data.siteA() : data.siteB();
                yield message("stored_site", area.map(a -> coord(a.pos1(), field) + " / " + coord(a.pos2(), field)).orElse("—"));
            }
            case PICKUP, END -> {
                var point = field == Field.PICKUP ? data.pickup() : data.endPoint();
                yield message("stored_area", point.map(p -> p.getDimension().location() + " " + coord(p.getPosition())).orElse("—"));
            }
            default -> message("draft");
        };
    }

    private static String coord(BlockPos pos) { return pos == null ? "—" : pos.toShortString(); }
    private static String coord(BlockPos pos, Field field) {
        return pos == null ? "—" : field.site() ? pos.getX() + ", " + pos.getZ() : coord(pos);
    }
    private static Component message(String key, Object... args) { return Component.translatable("tool.codpattern_snd." + key, args); }
}
