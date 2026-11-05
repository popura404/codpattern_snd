package com.cdp.codpattern.snd.mixin;

import com.cdp.codpattern.snd.event.SndWarmupActions;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keep movement packets from changing an active bomb operator's authoritative position. */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class SndBombMovementMixin {
    @Shadow public ServerPlayer player;
    @Shadow private boolean clientIsFloating;
    @Shadow private int aboveGroundTickCount;

    @Inject(method = "tick", at = @At("HEAD"))
    private void snd$clearLockedFloatingCheck(CallbackInfo callback) {
        if (player.server.isSameThread() && SndWarmupActions.bombMovementBlocked(player)) {
            // A permitted airborne interaction can last longer than vanilla's 80-tick flight limit.
            // Consumed movement packets cannot update this bookkeeping until the lock is released.
            clientIsFloating = false;
            aboveGroundTickCount = 0;
        }
    }

    @Inject(method = "handleMovePlayer", at = @At("HEAD"), cancellable = true)
    private void snd$holdBombMovement(ServerboundMovePlayerPacket packet, CallbackInfo callback) {
        // On the network thread vanilla first schedules this method on the server thread.
        // Only that second invocation may inspect room state and reject positional input.
        if (player.server.isSameThread() && SndWarmupActions.holdBombMovement(player, packet)) {
            clientIsFloating = false;
            aboveGroundTickCount = 0;
            callback.cancel();
        }
    }
}
