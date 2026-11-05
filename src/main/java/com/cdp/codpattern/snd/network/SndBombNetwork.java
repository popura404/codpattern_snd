package com.cdp.codpattern.snd.network;

import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.room.SndBomb;
import com.cdp.codpattern.snd.room.SndMap;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.UUID;
import java.util.function.Supplier;

/** Only input intent crosses this channel. The room chooses and times the actual objective. */
public final class SndBombNetwork {
    private static final String PROTOCOL = "3";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            ResourceLocation.fromNamespaceAndPath(SndAddon.MOD_ID, "bomb_input"),
            () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals);

    private SndBombNetwork() { }

    public static void register() {
        CHANNEL.messageBuilder(Input.class, 0, NetworkDirection.PLAY_TO_SERVER)
                .encoder(Input::write).decoder(Input::read).consumerMainThread(Input::accept).add();
    }

    public static void send(String roomKey, UUID generation, int round, long sequence, SndBomb.Input action) {
        CHANNEL.sendToServer(new Input(roomKey, generation, round, sequence, action));
    }

    private record Input(String roomKey, UUID generation, int round, long sequence, SndBomb.Input action) {
        void write(FriendlyByteBuf buf) {
            buf.writeUtf(roomKey, 512);
            buf.writeUUID(generation);
            buf.writeVarInt(round);
            buf.writeVarLong(sequence);
            buf.writeEnum(action);
        }

        static Input read(FriendlyByteBuf buf) {
            return new Input(buf.readUtf(512), buf.readUUID(), buf.readVarInt(), buf.readVarLong(),
                    buf.readEnum(SndBomb.Input.class));
        }

        void accept(Supplier<NetworkEvent.Context> context) {
            ServerPlayer player = context.get().getSender();
            if (player != null && round > 0 && sequence > 0 && FPSMCore.initialized()
                    && FPSMCore.getInstance().getMapByPlayerWithSpec(player).orElse(null) instanceof SndMap room
                    && room.roomId().encode().equals(roomKey)) {
                room.bombInput(player, generation, round, sequence, action);
            }
            context.get().setPacketHandled(true);
        }
    }
}
