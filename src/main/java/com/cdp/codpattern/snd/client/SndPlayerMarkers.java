package com.cdp.codpattern.snd.client;

import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.client.ClientMatchState;
import com.cdp.codpattern.client.TdmCombatMarkerTracker;
import com.cdp.codpattern.client.render.CombatMarkerWorldRenderer;
import com.cdp.codpattern.snd.SndAddon;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.event.RenderNameTagEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Use TDM's roster and world marker drawing with the S&D round phase and the viewer's actual camera. */
@Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, value = Dist.CLIENT)
public final class SndPlayerMarkers {
    private static final int FOCUS_TICKS = 20, GRACE_TICKS = 3;
    private static final double MAX_DISTANCE = 96, FOCUS_COS = Math.cos(Math.toRadians(30));
    private static final Map<UUID, Focus> focused = new HashMap<>();
    private static View previous;

    private record Focus(int ticks, int grace) {}
    private record View(String room, String match, int round, Player subject) {}

    private SndPlayerMarkers() {}

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void nameTag(RenderNameTagEvent event) {
        if (!(event.getEntity() instanceof Player player) || player == Minecraft.getInstance().player) return;
        String room = ClientMatchState.roomContextName();
        if (room == null || !room.startsWith(SndAddon.GAME_TYPE + "|")) return;
        var state = SndBombClientInput.snapshot().orElse(null);
        var roster = TdmCombatMarkerTracker.INSTANCE.snapshot();
        // In the lobby ordinary teammate tags are fine. Until an ID is known to be friendly,
        // suppress the vanilla tag as well: a newly joined opponent can precede the roster packet.
        if (state != null && ("WAITING".equals(state.phaseKey()) || "START_VOTE".equals(state.phaseKey()))
                && currentRoster(state, roster) && roster.isTeammate(player.getUUID())) return;
        event.setResult(Event.Result.DENY);
    }

    private static boolean currentRoster(ModeRuntimeStateSnapshot state, TdmCombatMarkerTracker.TeamVisionSnapshot roster) {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && state.roomKey().equals(ClientMatchState.syncedMapName()) && roster.hasLocalTeam()
                && mc.player.getUUID().equals(roster.localPlayerId())
                && roster.localTeam().equals(SndBombClientInput.value(state, "team", ""));
    }

    private static Player viewer(ModeRuntimeStateSnapshot state, TdmCombatMarkerTracker.TeamVisionSnapshot roster) {
        Minecraft mc = Minecraft.getInstance();
        if (state == null || !currentRoster(state, roster) || SndSpectatorClient.hidesHud()
                || !(mc.getCameraEntity() instanceof Player camera) || !camera.isAlive() || camera.isSpectator()) return null;
        if (camera != mc.player && !(SndSpectatorClient.controlled() && roster.isTeammate(camera.getUUID()))) return null;
        // The WARMUP roster can arrive just before the respawn changes spectators to Adventure.
        return "WARMUP".equals(state.phaseKey()) || roster.isLiving(camera.getUUID()) ? camera : null;
    }

    private static boolean target(Player player, Player subject) {
        return player != null && player != subject && player != Minecraft.getInstance().player
                && player.isAlive() && !player.isRemoved() && !player.isSpectator() && !player.isInvisibleTo(Minecraft.getInstance().player);
    }

    public static boolean hasTeammateOutline(Entity entity) {
        if (!(entity instanceof Player player) || player.level() != Minecraft.getInstance().level) return false;
        var state = SndBombClientInput.snapshot().orElse(null);
        if (state == null || !("WARMUP".equals(state.phaseKey()) || "PLAYING".equals(state.phaseKey()))) return false;
        var roster = TdmCombatMarkerTracker.INSTANCE.snapshot();
        if (!roster.isTeammate(player.getUUID())) return false;
        Player subject = viewer(state, roster);
        return subject != null && target(player, subject) && ("WARMUP".equals(state.phaseKey()) || roster.isLiving(player.getUUID()));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        var state = SndBombClientInput.snapshot().filter(s -> "PLAYING".equals(s.phaseKey())).orElse(null);
        var roster = TdmCombatMarkerTracker.INSTANCE.snapshot();
        Player subject = viewer(state, roster);
        View current = subject == null ? null : new View(state.roomKey(), SndBombClientInput.value(state, "generation", ""),
                SndBombClientInput.number(state, "round", 0), subject);
        if (!Objects.equals(current, previous)) focused.clear();
        previous = current;
        if (current == null) return;
        focused.keySet().retainAll(roster.enemyPlayers());
        for (UUID id : roster.enemyPlayers()) {
            Player enemy = mc.level.getPlayerByUUID(id);
            if (!roster.isLiving(id) || !target(enemy, subject) || subject.distanceToSqr(enemy) > MAX_DISTANCE * MAX_DISTANCE
                    || !subject.hasLineOfSight(enemy)) {
                focused.remove(id);
                continue;
            }
            boolean aimed = mc.hitResult instanceof EntityHitResult hit && hit.getEntity() == enemy;
            Vec3 direction = enemy.getEyePosition().subtract(subject.getEyePosition()).normalize();
            boolean inCone = subject.getLookAngle().dot(direction) >= FOCUS_COS;
            var last = focused.get(id);
            int ticks = aimed || inCone ? Math.min(FOCUS_TICKS, (last == null ? 0 : last.ticks()) + 1) : 0;
            int grace = aimed || ticks >= FOCUS_TICKS ? GRACE_TICKS : Math.max(0, last == null ? 0 : last.grace() - 1);
            if (ticks == 0 && grace == 0) focused.remove(id);
            else focused.put(id, new Focus(ticks, grace));
        }
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.options.hideGui || mc.screen != null || !event.getCamera().isInitialized()) return;
        var state = SndBombClientInput.snapshot().filter(s -> "PLAYING".equals(s.phaseKey()) || "WARMUP".equals(s.phaseKey())).orElse(null);
        var roster = TdmCombatMarkerTracker.INSTANCE.snapshot();
        Player subject = viewer(state, roster);
        if (subject == null || event.getCamera().getEntity() != subject) return;
        var camera = event.getCamera();
        Vec3 forward = CombatMarkerWorldRenderer.toVec3(camera.getLookVector()).normalize();
        double projection = Math.abs(event.getProjectionMatrix().m11());
        if (projection == 0) return;
        double pixelScale = 2 / (projection * Math.max(1, mc.getWindow().getHeight()));
        var buffer = mc.renderBuffers().bufferSource();
        boolean playing = "PLAYING".equals(state.phaseKey());
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableDepthTest();
        RenderSystem.disableCull();
        try {
            for (UUID id : roster.teamByPlayer().keySet()) {
                Player player = mc.level.getPlayerByUUID(id);
                if ((playing && !roster.isLiving(id)) || !target(player, subject)
                        || !event.getFrustum().isVisible(player.getBoundingBox().inflate(.25))) continue;
                boolean friendly = roster.isTeammate(id);
                Vec3 head = CombatMarkerWorldRenderer.interpolateHeadPos(player, event.getPartialTick());
                if (!friendly && !showEnemy(state, subject, player, camera, head)) continue;
                Vec3 relative = head.subtract(camera.getPosition());
                double depth = relative.dot(forward);
                if (depth <= .05) continue;
                float scale = (float)(pixelScale * depth);
                if (friendly) CombatMarkerWorldRenderer.renderTeammateMarker(event.getPoseStack(), buffer, mc.font, mc,
                        relative, scale, player.getScoreboardName());
                else CombatMarkerWorldRenderer.renderEnemyMarker(event.getPoseStack(), buffer, mc.font, mc,
                        relative, scale, player.getHealth(), Math.max(1F, player.getMaxHealth()), "");
            }
            buffer.endBatch();
        } finally {
            RenderSystem.enableCull();
            RenderSystem.enableDepthTest();
            RenderSystem.disableBlend();
        }
    }

    private static boolean showEnemy(ModeRuntimeStateSnapshot state, Player subject, Player enemy, Camera camera, Vec3 head) {
        Focus focus = focused.get(enemy.getUUID());
        return "PLAYING".equals(state.phaseKey()) && previous != null && previous.subject() == subject
                && previous.room().equals(state.roomKey()) && previous.round() == SndBombClientInput.number(state, "round", 0)
                && previous.match().equals(SndBombClientInput.value(state, "generation", "")) && focus != null && focus.grace() > 0
                && subject.distanceToSqr(enemy) <= MAX_DISTANCE * MAX_DISTANCE && subject.hasLineOfSight(enemy)
                && (!camera.isDetached() || subject.level().clip(new ClipContext(camera.getPosition(), head,
                        ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, subject)).getType() == HitResult.Type.MISS);
    }
}
