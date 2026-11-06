package com.cdp.codpattern.snd.client;

import com.cdp.codpattern.client.ClientMatchState;
import com.cdp.codpattern.client.ClientModeRuntimeState;
import com.cdp.codpattern.snd.SndAddon;
import com.tacz.guns.api.event.common.GunFireEvent;
import com.tacz.guns.api.event.common.GunShootEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.event.entity.living.LivingEntityUseItemEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Suppress local combat and movement prediction while preparation or a bomb operation is locked. */
@Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SndWarmupClientActions {
    private SndWarmupClientActions() { }

    public static boolean blocked(Entity player) {
        if (player == null || player != Minecraft.getInstance().player) return false;
        String room = ClientMatchState.roomContextName();
        return room != null && room.startsWith(SndAddon.GAME_TYPE + "|")
                && ClientModeRuntimeState.snapshot(room).filter(state -> preparing(state.phaseKey())).isPresent();
    }

    private static boolean preparing(String phase) {
        return "COUNTDOWN".equals(phase) || "WARMUP".equals(phase);
    }

    public static boolean combatBlocked(Entity player) {
        if (player == null || player != Minecraft.getInstance().player) return false;
        if (SndSpectatorClient.controlled()) return true;
        String room = ClientMatchState.roomContextName();
        return room != null && room.startsWith(SndAddon.GAME_TYPE + "|")
                && ClientModeRuntimeState.snapshot(room).filter(state -> preparing(state.phaseKey())
                || "true".equals(state.playerValues().getOrDefault("interacting",
                    com.cdp.codpattern.app.match.model.ModePlayerValue.ofBoolean(false)).value())).isPresent();
    }

    public static boolean movementBlocked(Entity player) {
        if (player == null || player != Minecraft.getInstance().player) return false;
        return SndBombClientInput.movementPending() || combatBlocked(player);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void shoot(GunShootEvent event) {
        if (combatBlocked(event.getShooter())) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void fire(GunFireEvent event) {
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
    public static void input(InputEvent.InteractionKeyMappingTriggered event) {
        if ((event.isAttack() || event.isUseItem()) && combatBlocked(Minecraft.getInstance().player)) {
            event.setSwingHand(false);
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void movement(MovementInputUpdateEvent event) {
        // The authoritative interaction remains active throughout the two-tick release grace.
        // Do not unlock from the local F key state: releasing it is not an immediate cancel.
        if (!movementBlocked(event.getEntity())) return;
        event.getInput().leftImpulse = 0;
        event.getInput().forwardImpulse = 0;
        event.getInput().up = false;
        event.getInput().down = false;
        event.getInput().left = false;
        event.getInput().right = false;
        event.getInput().jumping = false;
        event.getInput().shiftKeyDown = false;
        event.getEntity().setSprinting(false);
        event.getEntity().setDeltaMovement(Vec3.ZERO);
    }
}
