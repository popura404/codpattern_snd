package com.cdp.codpattern.snd.event;

import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.room.SndMap;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.tacz.guns.api.event.common.GunFireEvent;
import com.tacz.guns.api.event.common.GunShootEvent;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingEntityUseItemEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Server authority for all combat input during the room's preparation countdown. */
@Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SndWarmupActions {
    private SndWarmupActions() { }

    public static boolean blocked(Entity entity) {
        return entity instanceof ServerPlayer player && FPSMCore.initialized()
                && FPSMCore.getInstance().getMapByPlayerWithSpec(player).orElse(null) instanceof SndMap room
                && (room.isPreparing() || room.isRoundResolved());
    }

    public static boolean combatBlocked(Entity entity) {
        return entity instanceof ServerPlayer player && FPSMCore.initialized()
                && FPSMCore.getInstance().getMapByPlayerWithSpec(player).orElse(null) instanceof SndMap room
                && (room.isPreparing() || room.isRoundResolved() || room.isBombInteracting(player.getUUID()) || room.isSpectatorControlled(player));
    }

    public static boolean bombMovementBlocked(Entity entity) {
        return entity instanceof ServerPlayer player && player.server.isSameThread() && FPSMCore.initialized()
                && FPSMCore.getInstance().getMapByPlayerWithSpec(player).orElse(null) instanceof SndMap room
                && room.isBombMovementBlocked(player);
    }

    /** Consume position input before vanilla applies it, while allowing the player to look around. */
    public static boolean holdBombMovement(ServerPlayer player, ServerboundMovePlayerPacket packet) {
        if (!bombMovementBlocked(player)) return false;
        float yaw = packet.getYRot(player.getYRot());
        float pitch = packet.getXRot(player.getXRot());
        // Invalid packets still reach vanilla's validation/disconnect path.
        if (!Float.isFinite(yaw) || !Float.isFinite(pitch)
                || !Double.isFinite(packet.getX(player.getX())) || !Double.isFinite(packet.getY(player.getY()))
                || !Double.isFinite(packet.getZ(player.getZ()))) return false;
        player.setYRot(Mth.wrapDegrees(yaw));
        player.setXRot(Mth.wrapDegrees(pitch));
        player.setSprinting(false);
        player.setShiftKeyDown(false);
        player.setDeltaMovement(Vec3.ZERO);
        player.fallDistance = 0;
        return true;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void shoot(GunShootEvent event) {
        if (combatBlocked(event.getShooter())) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void fire(GunFireEvent event) {
        // TaCZ posts this again for each scheduled burst shot, before consuming ammo or spawning a bullet.
        if (combatBlocked(event.getShooter())) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void use(PlayerInteractEvent.RightClickItem event) {
        if (combatBlocked(event.getEntity())) {
            event.setCancellationResult(InteractionResult.FAIL);
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void useBlock(PlayerInteractEvent.RightClickBlock event) {
        if (combatBlocked(event.getEntity())) {
            event.setCancellationResult(InteractionResult.FAIL);
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void startUsing(LivingEntityUseItemEvent.Start event) {
        if (combatBlocked(event.getEntity())) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void releaseUsing(LivingEntityUseItemEvent.Stop event) {
        if (combatBlocked(event.getEntity())) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void attack(AttackEntityEvent event) {
        if (combatBlocked(event.getEntity())) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void damage(LivingAttackEvent event) {
        ServerPlayer attacker = playerAttacker(event.getSource());
        if (blocked(attacker)) { event.setCanceled(true); return; }
        // LivingHurtEvent is too late: a blocked hit there still starts vanilla's hurt cooldown.
        if (event.getEntity() instanceof ServerPlayer victim && FPSMCore.initialized()
                && FPSMCore.getInstance().getMapByPlayerWithSpec(victim).orElse(null) instanceof SndMap room
                && !room.canReceiveDamage(victim, attacker)) event.setCanceled(true);
    }

    private static ServerPlayer playerAttacker(DamageSource source) {
        if (source.getEntity() instanceof ServerPlayer owner) return owner;
        if (source.getDirectEntity() instanceof ServerPlayer direct) return direct;
        if (source.getEntity() instanceof Projectile shot && shot.getOwner() instanceof ServerPlayer owner) return owner;
        if (source.getDirectEntity() instanceof Projectile shot && shot.getOwner() instanceof ServerPlayer owner) return owner;
        return null;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void hurt(LivingHurtEvent event) {
        if (blocked(event.getEntity()) || blocked(event.getSource().getEntity())) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void projectile(EntityJoinLevelEvent event) {
        if (event.getEntity() instanceof Projectile projectile && combatBlocked(projectile.getOwner())) event.setCanceled(true);
    }
}
