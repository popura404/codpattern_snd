package com.cdp.codpattern.snd.deploy;

import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.client.SndDeployScreen;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.UUID;
import java.util.function.Supplier;

public final class SndDeployNetwork {
    private static final String PROTOCOL = "1";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            ResourceLocation.fromNamespaceAndPath(SndAddon.MOD_ID, "deployment"),
            () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals);

    private SndDeployNetwork() { }

    static void register() {
        CHANNEL.messageBuilder(Request.class, 0, NetworkDirection.PLAY_TO_SERVER)
                .encoder(Request::write).decoder(Request::read).consumerMainThread(Request::accept).add();
        CHANNEL.messageBuilder(Response.class, 1, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(Response::write).decoder(Response::read).consumerMainThread(Response::accept).add();
    }

    public static void send(UUID session, SndDeployService.Action action, String value) {
        CHANNEL.sendToServer(new Request(session, action, value));
    }

    static void show(ServerPlayer player, SndDeployView view, boolean open) {
        // A revoked permission or missing tool must also complete the pending GUI request.
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new Response(view, open));
    }

    private record Request(UUID session, SndDeployService.Action action, String value) {
        void write(FriendlyByteBuf buf) { buf.writeUUID(session); buf.writeEnum(action); buf.writeUtf(value, 100); }
        static Request read(FriendlyByteBuf buf) {
            return new Request(buf.readUUID(), buf.readEnum(SndDeployService.Action.class), buf.readUtf(100));
        }
        void accept(Supplier<NetworkEvent.Context> ctx) {
            ServerPlayer player = ctx.get().getSender();
            if (player != null) show(player, SndDeployService.perform(player, session, action, value), false);
        }
    }

    private record Response(SndDeployView view, boolean open) {
        void write(FriendlyByteBuf buf) {
            buf.writeBoolean(view != null);
            if (view != null) view.write(buf);
            buf.writeBoolean(open);
        }
        static Response read(FriendlyByteBuf buf) {
            return new Response(buf.readBoolean() ? SndDeployView.read(buf) : null, buf.readBoolean());
        }
        void accept(Supplier<NetworkEvent.Context> ctx) {
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> SndDeployScreen.receive(view, open));
        }
    }
}
