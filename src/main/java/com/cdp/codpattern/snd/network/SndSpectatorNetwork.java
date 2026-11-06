package com.cdp.codpattern.snd.network;

import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.room.SndMap;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** The server owns targets; the client only acknowledges a rendered blackout or requests a direction. */
public final class SndSpectatorNetwork {
    public enum Stage { CLEAR, DEATH, FOLLOW, WAITING, BOMB }
    private static final UUID EMPTY = new UUID(0, 0);
    private static final String PROTOCOL = "2";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            ResourceLocation.fromNamespaceAndPath(SndAddon.MOD_ID, "spectator"),
            () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals);
    private static Consumer<State> clientHandler = state -> { };

    private SndSpectatorNetwork() { }

    public static void register() {
        CHANNEL.messageBuilder(State.class, 0, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(State::write).decoder(State::read).consumerMainThread(State::accept).add();
        CHANNEL.messageBuilder(Input.class, 1, NetworkDirection.PLAY_TO_SERVER)
                .encoder(Input::write).decoder(Input::read).consumerMainThread(Input::accept).add();
    }

    public static void installClientHandler(Consumer<State> handler) { clientHandler = handler; }
    public static void sendState(ServerPlayer player, State state) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), state);
    }
    public static void clear(ServerPlayer player) {
        sendState(player, new State("", EMPTY, 0, EMPTY, Stage.CLEAR, "", 0, 0, -1));
    }
    public static void sendInput(State state, long sequence, int direction, boolean blackoutReady) {
        CHANNEL.sendToServer(new Input(state.roomKey, state.generation, state.round, state.session,
                sequence, direction, blackoutReady));
    }

    public record State(String roomKey, UUID generation, int round, UUID session, Stage stage,
                        String killerName, float yaw, float pitch, int targetId) {
        void write(FriendlyByteBuf buf) {
            buf.writeUtf(roomKey, 512); buf.writeUUID(generation); buf.writeVarInt(round);
            buf.writeUUID(session); buf.writeEnum(stage); buf.writeUtf(killerName, 256);
            buf.writeFloat(yaw); buf.writeFloat(pitch); buf.writeVarInt(targetId);
        }
        static State read(FriendlyByteBuf buf) {
            return new State(buf.readUtf(512), buf.readUUID(), buf.readVarInt(), buf.readUUID(),
                    buf.readEnum(Stage.class), buf.readUtf(256), buf.readFloat(), buf.readFloat(), buf.readVarInt());
        }
        void accept(Supplier<NetworkEvent.Context> context) {
            clientHandler.accept(this);
            context.get().setPacketHandled(true);
        }
    }

    private record Input(String roomKey, UUID generation, int round, UUID session, long sequence,
                         int direction, boolean blackoutReady) {
        void write(FriendlyByteBuf buf) {
            buf.writeUtf(roomKey, 512); buf.writeUUID(generation); buf.writeVarInt(round);
            buf.writeUUID(session); buf.writeVarLong(sequence); buf.writeInt(direction); buf.writeBoolean(blackoutReady);
        }
        static Input read(FriendlyByteBuf buf) {
            return new Input(buf.readUtf(512), buf.readUUID(), buf.readVarInt(), buf.readUUID(),
                    buf.readVarLong(), buf.readInt(), buf.readBoolean());
        }
        void accept(Supplier<NetworkEvent.Context> context) {
            ServerPlayer player = context.get().getSender();
            boolean validAction = blackoutReady ? direction == 0 : direction == -1 || direction == 1;
            if (player != null && round > 0 && sequence > 0 && validAction && FPSMCore.initialized()
                    && FPSMCore.getInstance().getMapByPlayerWithSpec(player).orElse(null) instanceof SndMap room
                    && room.roomId().encode().equals(roomKey)) {
                room.spectatorInput(player, generation, round, session, sequence, direction, blackoutReady);
            }
            context.get().setPacketHandled(true);
        }
    }
}
