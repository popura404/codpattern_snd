package com.cdp.codpattern.snd.deploy;

import com.cdp.codpattern.app.match.extension.ModeHeldToolPreviewContributor;
import com.cdp.codpattern.snd.SndTheme;
import com.cdp.codpattern.snd.deploy.SndDeployService.Field;
import com.cdp.codpattern.snd.room.SndMap;
import com.phasetranscrystal.fpsmatch.FPSMatch;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolAccessHelper;
import com.phasetranscrystal.fpsmatch.common.packet.AddAreaDataS2CPacket;
import com.phasetranscrystal.fpsmatch.common.packet.AddPointDataS2CPacket;
import com.phasetranscrystal.fpsmatch.common.packet.RemoveDebugDataByPrefixS2CPacket;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.WeakHashMap;

/** Sends editor markers only to the operator holding the tool. The core draws them as world geometry. */
public enum SndDeployPreview implements ModeHeldToolPreviewContributor {
    INSTANCE;

    private record Saved(String mapName, UUID version, ResourceLocation dimension, AreaData bounds) { }
    private record Picks(Field field, BlockPos first, BlockPos second, float yaw) { }
    private record Shown(Saved saved, Picks picks) { }
    private final Map<ServerPlayer, Shown> last = new WeakHashMap<>();

    @Override public String id() { return "codpattern_snd:deployment"; }
    @Override public boolean matches(ItemStack stack) {
        return stack != null && stack.is(SndDeploymentTool.ITEM.get());
    }

    @Override public void sync(ServerPlayer player, ItemStack stack) {
        if (!matches(stack) || !ToolAccessHelper.hasAdminAccess(player) || !FPSMCore.initialized()) {
            clear(player);
            return;
        }
        var draft = SndDeployService.preview(player);
        if (draft == null) { clear(player); return; }
        SndMap map = draft.map();
        if ((map != null && !map.isDeploymentEditable()) || FPSMCore.getInstance().getMapByPlayerWithSpec(player).isPresent()) {
            clear(player);
            return;
        }
        var saved = map == null ? null : new Saved(map.getMapName(), map.deploymentVersion(),
                player.level().dimension().location(), map.getMapArea());
        var picks = draft.first() == null && draft.second() == null ? null
                : new Picks(draft.field(), draft.first(), draft.second(), draft.yaw());
        if (saved == null && picks == null) { clear(player); return; }
        Shown previous = last.get(player);
        Shown next = new Shown(saved, picks);
        if (next.equals(previous)) return;
        last.put(player, next);
        String prefix = prefix(player);
        boolean savedChanged = !Objects.equals(saved, previous == null ? null : previous.saved());
        if (savedChanged) {
            if (previous != null && previous.saved() != null) remove(player, prefix + "saved:");
            if (saved != null) sendSaved(player, prefix + "saved:", map);
        }
        if (!Objects.equals(picks, previous == null ? null : previous.picks()) || (picks != null && savedChanged)) {
            if (previous != null && previous.picks() != null) remove(player, prefix + "draft:");
            if (picks != null) sendPicks(player, prefix + "draft:", picks, map);
        }
    }

    @Override public void clear(ServerPlayer player) {
        if (last.remove(player) != null) remove(player, prefix(player));
    }

    private static String prefix(ServerPlayer player) { return "held_tool_preview:codpattern_snd:" + player.getUUID() + ":"; }
    private static void remove(ServerPlayer player, String prefix) {
        FPSMatch.sendToPlayer(player, new RemoveDebugDataByPrefixS2CPacket(prefix));
    }

    private static void sendSaved(ServerPlayer player, String prefix, SndMap map) {
        var data = map.deployment();
        if (player.serverLevel() == map.getServerLevel()) {
            area(player, prefix + "bounds", Component.literal(map.getMapName()), SndTheme.LIGHT, map.getMapArea());
            point(player, prefix + "corner1", label(Field.BOUNDS, 1), SndTheme.LIGHT, map.getMapArea().pos1(), Float.NaN);
            point(player, prefix + "corner2", label(Field.BOUNDS, 2), SndTheme.LIGHT, map.getMapArea().pos2(), Float.NaN);
            spawns(player, prefix + "attack", Field.ATTACK, SndTheme.ACCENT, data.attackSpawns());
            spawns(player, prefix + "defend", Field.DEFEND, 0xFF63A8E6, data.defendSpawns());
            data.pickup().ifPresent(p -> point(player, prefix + "pickup", label(Field.PICKUP, 0), 0xFFFFDD55, p.getPosition(), Float.NaN));
            data.siteA().ifPresent(a -> area(player, prefix + "site_a", label(Field.SITE_A, 0), 0xFFE69E36, siteColumn(a, map.getMapArea())));
            data.siteB().ifPresent(b -> area(player, prefix + "site_b", label(Field.SITE_B, 0), 0xFFC490F2, siteColumn(b, map.getMapArea())));
        }
        data.endPoint().filter(p -> p.getDimension().equals(player.level().dimension())).ifPresent(p ->
                point(player, prefix + "end", label(Field.END, 0), 0xFF6ECE94, p.getPosition(), p.getYaw()));
    }

    private static void spawns(ServerPlayer player, String prefix, Field field, int color, List<SpawnPointData> spawns) {
        for (int i = 0; i < spawns.size(); i++) {
            var spawn = spawns.get(i);
            point(player, prefix + i, label(field, i + 1), color, spawn.getPosition(), spawn.getYaw());
        }
    }

    private static void sendPicks(ServerPlayer player, String prefix, Picks picks, SndMap map) {
        int color = 0xFFFFFFFF;
        if (picks.first() != null) point(player, prefix + "first", label(picks.field(), 1), color, picks.first(),
                picks.field().paired() ? Float.NaN : picks.yaw());
        if (picks.second() != null) point(player, prefix + "second", label(picks.field(), 2), color, picks.second(), Float.NaN);
        if (picks.field().paired() && picks.first() != null && picks.second() != null) {
            var box = new AreaData(picks.first(), picks.second());
            if (picks.field().site() && map != null) box = siteColumn(box, map.getMapArea());
            area(player, prefix + "area", label(picks.field(), 0), color, box);
        }
    }

    // A/B admit all heights inside the arena, including sites marked on the same floor.
    private static AreaData siteColumn(AreaData site, AreaData bounds) {
        return new AreaData(new BlockPos(site.pos1().getX(), bounds.pos1().getY(), site.pos1().getZ()),
                new BlockPos(site.pos2().getX(), bounds.pos2().getY(), site.pos2().getZ()));
    }
    private static Component label(Field field, int index) {
        var name = Component.translatable(field.label());
        return index == 0 ? name : name.append(" #" + index);
    }
    private static void point(ServerPlayer player, String key, Component name, int color, BlockPos pos, float yaw) {
        FPSMatch.sendToPlayer(player, new AddPointDataS2CPacket(key, name, color, Vec3.atCenterOf(pos), yaw));
    }
    private static void area(ServerPlayer player, String key, Component name, int color, AreaData box) {
        FPSMatch.sendToPlayer(player, new AddAreaDataS2CPacket(key, name, color, box));
    }
}
