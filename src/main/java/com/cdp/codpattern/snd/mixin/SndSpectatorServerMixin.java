package com.cdp.codpattern.snd.mixin;

import com.cdp.codpattern.snd.room.SndMap;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundTeleportToEntityPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Vanilla spectator movement, sneak and entity/menu targeting cannot override the room's camera. */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class SndSpectatorServerMixin {
    @Shadow public ServerPlayer player;
    @Shadow private boolean clientIsFloating;
    @Shadow private int aboveGroundTickCount;

    private SndMap snd$controlledRoom() {
        if (!player.server.isSameThread() || !FPSMCore.initialized()) return null;
        return FPSMCore.getInstance().getMapByPlayerWithSpec(player).orElse(null) instanceof SndMap room
                && room.isSpectatorControlled(player) ? room : null;
    }

    @Inject(method = "handleMovePlayer", at = @At("HEAD"), cancellable = true)
    private void snd$blockFreeMovement(ServerboundMovePlayerPacket packet, CallbackInfo callback) {
        SndMap room = snd$controlledRoom();
        if (room == null) return;
        clientIsFloating = false;
        aboveGroundTickCount = 0;
        room.enforceSpectatorCamera(player);
        callback.cancel();
    }

    @Inject(method = "handlePlayerCommand", at = @At("HEAD"), cancellable = true)
    private void snd$blockDismount(ServerboundPlayerCommandPacket packet, CallbackInfo callback) {
        SndMap room = snd$controlledRoom();
        if (room != null) { room.enforceSpectatorCamera(player); callback.cancel(); }
    }

    @Inject(method = "handleTeleportToEntityPacket", at = @At("HEAD"), cancellable = true)
    private void snd$blockSpectatorMenu(ServerboundTeleportToEntityPacket packet, CallbackInfo callback) {
        if (snd$controlledRoom() != null) callback.cancel();
    }

    @Inject(method = "handleInteract", at = @At("HEAD"), cancellable = true)
    private void snd$blockEntityTargeting(ServerboundInteractPacket packet, CallbackInfo callback) {
        if (snd$controlledRoom() != null) callback.cancel();
    }
}
