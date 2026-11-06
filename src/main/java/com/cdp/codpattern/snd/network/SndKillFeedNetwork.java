package com.cdp.codpattern.snd.network;

import com.cdp.codpattern.app.tdm.model.TdmGamePhase;
import com.cdp.codpattern.app.tdm.service.KillFeedService;
import com.cdp.codpattern.network.match.KillFeedPacket;
import com.cdp.codpattern.snd.SndAddon;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/** Routes the built-in kill-feed payload to this round's viewers instead of the TDM client store. */
public final class SndKillFeedNetwork {
    private static final String PROTOCOL = "2";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            ResourceLocation.fromNamespaceAndPath(SndAddon.MOD_ID, "kill_feed"),
            () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals);
    private static BiConsumer<Header, Row> clientReceiver = (header, row) -> { };
    private static Consumer<String> clientClear = room -> { };

    private SndKillFeedNetwork() { }

    public static void register() {
        CHANNEL.messageBuilder(Notice.class, 0, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(Notice::write).decoder(Notice::read).consumerMainThread(Notice::accept).add();
        CHANNEL.messageBuilder(Clear.class, 1, NetworkDirection.PLAY_TO_CLIENT)
                .encoder((message, buf) -> buf.writeUtf(message.room, 512))
                .decoder(buf -> new Clear(buf.readUtf(512))).consumerMainThread(Clear::accept).add();
    }

    public static void installClient(BiConsumer<Header, Row> receiver, Consumer<String> clear) {
        clientReceiver = receiver;
        clientClear = clear;
    }

    public static void broadcast(String room, UUID match, int round, ServerPlayer victim, ServerPlayer killer,
                                 List<ServerPlayer> viewers, Function<ServerPlayer, String> teamOf) {
        String victimTeam = teamOf.apply(victim);
        String killerTeam = killer == null ? victimTeam : teamOf.apply(killer);
        KillFeedService.broadcast(victim, killer, TdmGamePhase.PLAYING, packet -> {
            for (ServerPlayer viewer : viewers) {
                Header header = new Header(room, match, round, victim.getUUID(), killerTeam, victimTeam, teamOf.apply(viewer));
                CHANNEL.send(PacketDistributor.PLAYER.with(() -> viewer), new Notice(header, packet, null));
            }
        });
    }

    public static void clear(ServerPlayer player, String room) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new Clear(room));
    }

    public record Header(String room, UUID match, int round, UUID victimId, String killerTeam, String victimTeam,
                         String viewerTeam) {
        private void write(FriendlyByteBuf buf) {
            buf.writeUtf(room, 512);
            buf.writeUUID(match);
            buf.writeVarInt(round);
            buf.writeUUID(victimId);
            buf.writeUtf(killerTeam, 16);
            buf.writeUtf(victimTeam, 16);
            buf.writeUtf(viewerTeam, 16);
        }

        private static Header read(FriendlyByteBuf buf) {
            return new Header(buf.readUtf(512), buf.readUUID(), buf.readVarInt(), buf.readUUID(),
                    buf.readUtf(16), buf.readUtf(16), buf.readUtf(16));
        }
    }

    public record Row(String killer, String victim, ItemStack weapon, boolean blunder) { }

    // CodPattern 0.8.18b owns the sender-side rules and encoding. Decode its four payload fields
    // directly so a Search & Destroy notice never invokes the built-in TDM packet handler.
    private record Notice(Header header, KillFeedPacket outbound, Row inbound) {
        private void write(FriendlyByteBuf buf) {
            header.write(buf);
            outbound.encode(buf);
        }

        private static Notice read(FriendlyByteBuf buf) {
            Header header = Header.read(buf);
            return new Notice(header, null, new Row(buf.readUtf(), buf.readUtf(), buf.readItem(), buf.readBoolean()));
        }

        private void accept(Supplier<NetworkEvent.Context> context) {
            clientReceiver.accept(header, inbound);
            context.get().setPacketHandled(true);
        }
    }

    private record Clear(String room) {
        private void accept(Supplier<NetworkEvent.Context> context) {
            clientClear.accept(room);
            context.get().setPacketHandled(true);
        }
    }
}
