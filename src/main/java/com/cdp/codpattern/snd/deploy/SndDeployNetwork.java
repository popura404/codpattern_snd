package com.cdp.codpattern.snd.deploy;

import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.client.SndDeployScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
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
    private static final String PROTOCOL = "2";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            ResourceLocation.fromNamespaceAndPath(SndAddon.MOD_ID, "deployment"),
            () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals);

    private SndDeployNetwork() { }

    static void register() {
        CHANNEL.messageBuilder(Request.class, 0, NetworkDirection.PLAY_TO_SERVER)
                .encoder(Request::write).decoder(Request::read).consumerMainThread(Request::accept).add();
        CHANNEL.messageBuilder(Response.class, 1, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(Response::write).decoder(Response::read).consumerMainThread(Response::accept).add();
        CHANNEL.messageBuilder(Pick.class, 2, NetworkDirection.PLAY_TO_SERVER)
                .encoder(Pick::write).decoder(Pick::read).consumerMainThread(Pick::accept).add();
    }

    public static void send(UUID session, SndDeployService.Action action, String value) {
        CHANNEL.sendToServer(new Request(session, action, value));
    }

    public static void pick(UUID session, boolean second, BlockPos expected, Vec3 target) {
        CHANNEL.sendToServer(new Pick(session, second, expected, target));
    }

    private record Pick(UUID session, boolean second, BlockPos expected, Vec3 target) {
        void write(FriendlyByteBuf buf) {
            buf.writeUUID(session);
            buf.writeBoolean(second);
            buf.writeBlockPos(expected);
            buf.writeDouble(target.x);
            buf.writeDouble(target.y);
            buf.writeDouble(target.z);
        }
        static Pick read(FriendlyByteBuf buf) {
            return new Pick(buf.readUUID(), buf.readBoolean(), buf.readBlockPos(),
                    new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble()));
        }
        void accept(Supplier<NetworkEvent.Context> ctx) {
            ServerPlayer player = ctx.get().getSender();
            if (player != null) show(player, SndDeployService.pick(player, session, second, expected, target), false);
            ctx.get().setPacketHandled(true);
        }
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
