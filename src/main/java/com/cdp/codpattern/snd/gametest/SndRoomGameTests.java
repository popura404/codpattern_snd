package com.cdp.codpattern.snd.gametest;

import com.cdp.codpattern.app.match.GameModeRegistry;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.app.match.service.ModeRoomInteractionService;
import com.cdp.codpattern.compat.fpsmatch.FpsMatchGatewayProvider;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.cdp.codpattern.fpsmatch.room.CodTdmRoomManager;
import com.cdp.codpattern.network.match.RoomListSyncPacket;
import com.cdp.codpattern.snd.deploy.SndDeploymentTool;
import com.cdp.codpattern.snd.deploy.SndDeployService;
import com.mojang.authlib.GameProfile;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolInteractionAction;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolInteractionHit;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.RelativeMovement;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@GameTestHolder("codpattern_snd")
@PrefixGameTestTemplate(false)
public final class SndRoomGameTests {
    private static final String MODE = "searchanddestroy";

    private SndRoomGameTests() { }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void createReloadJoinLeaveAndRejoin(GameTestHelper helper) throws Exception {
        var level = helper.getLevel();
        var server = level.getServer();
        // readData reloads every registered mode, so only exercise it in the GameTest world.
        helper.assertTrue(server instanceof GameTestServer, "Run this test using runGameTestServer");
        var core = FPSMCore.getInstance();
        var storage = ServerMapStorage.get(server);
        var room = RoomId.of(MODE, "snd-test-" + UUID.randomUUID().toString().substring(0, 8));
        Path directory = storage.paths().map(storage.migration().registration(MODE).directory(), room.mapName());
        Path definition = directory.resolve("map.json");
        var sent = new ArrayList<Packet<?>>();
        var first = player(helper, "snd-first", sent);
        var second = player(helper, "snd-second", new ArrayList<>());
        var gateway = FpsMatchGatewayProvider.gateway();
        try {
            helper.assertTrue(GameModeRegistry.orderedModes().stream().anyMatch(mode -> MODE.equals(mode.gameType())),
                    "mode must appear in the catalog read by the mode menu");
            helper.assertTrue(server.getCommands().getDispatcher().getRoot().getChild("snd") == null,
                    "deployment must use the item and screen");
            ItemStack tool = new ItemStack(SndDeploymentTool.ITEM.get());
            first.setItemInHand(InteractionHand.MAIN_HAND, tool);
            helper.assertTrue(SndDeployService.open(first) == null, "regular players must not open the editor");
            helper.assertTrue(core.getMapByTypeWithName(MODE, room.mapName()).isEmpty() && !Files.exists(definition),
                    "denied creation must not leave a map or definition");
            server.getPlayerList().getOps().add(new net.minecraft.server.players.ServerOpListEntry(first.getGameProfile(), 2, false));
            var from = first.blockPosition().offset(-2, -1, -1);
            var to = first.blockPosition().offset(2, 1, 1);
            level.setBlockAndUpdate(from, Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(to, Blocks.STONE.defaultBlockState());
            SndDeploymentTool.ITEM.get().handleWorldInteraction(first, tool, ToolInteractionAction.LEFT_CLICK_BLOCK,
                    ToolInteractionHit.fromClicked(from, Direction.UP));
            SndDeploymentTool.ITEM.get().handleWorldInteraction(first, tool, ToolInteractionAction.RIGHT_CLICK_BLOCK,
                    ToolInteractionHit.fromClicked(to, Direction.UP));
            var editing = SndDeployService.open(first);
            helper.assertTrue(editing != null, "operator holding the tool must receive a deployment session");
            SndDeployService.perform(first, editing.session(), SndDeployService.Action.CREATE, room.mapName());
            var original = core.getMapByTypeWithName(MODE, room.mapName()).orElseThrow();
            String saved = Files.readString(definition);
            var next = SndDeployService.open(first);
            SndDeployService.perform(first, next.session(), SndDeployService.Action.CREATE, room.mapName());
            helper.assertTrue(core.getMapByTypeWithName(MODE, room.mapName()).orElseThrow() == original
                    && Files.readString(definition).equals(saved), "duplicate creation replaced the map");

            core.unregisterMap(original);
            original.getMapTeams().retireCreatedScoreboardTeams();
            core.getFPSMDataManager().readData();
            var loaded = core.getMapByTypeWithName(MODE, room.mapName()).orElseThrow();
            var read = gateway.findRoomReadPort(room).orElseThrow();
            helper.assertTrue(loaded != original && loaded.getServerLevel() == level
                    && read.mapArea().equals(original.getMapArea()),
                    "startup reader must reconstruct this room, dimension and bounding corners");
            assertLobby(helper, first, sent, room, 0);

            var termination = RoomTerminationService.get(server);
            var feet = first.blockPosition();
            var originalFeet = level.getBlockState(feet);
            try {
                level.setBlockAndUpdate(feet, Blocks.WATER.defaultBlockState());
                var denied = ModeRoomInteractionService.joinRoom(first, room.encode(), "");
                helper.assertTrue(!denied.success() && "UNSAFE_RETURN_POSITION".equals(denied.code()),
                        "player standing in water needs a safe return point before joining: " + denied);
                helper.assertTrue(!read.containsJoinedPlayer(first.getUUID()) && !termination.hasLease(room)
                        && termination.readyForEviction(room, termination.generation(room), first.getUUID()),
                        "failed admission created a roster entry, lease or armed recovery record");
            } finally {
                level.setBlockAndUpdate(feet, originalFeet);
            }
            join(helper, first, room, "");
            UUID generation = termination.generation(room);
            helper.assertTrue(termination.hasLease(room), "first admission must reserve the map");
            ModeRoomInteractionService.selectTeamInRoom(first, room.encode(), "specgru");
            helper.assertTrue(read.findTeamNameByPlayer(first).orElseThrow().equals("blue"), "blue lobby button failed");
            ModeRoomInteractionService.selectTeamInRoom(first, room.encode(), "kortac");
            helper.assertTrue(read.findTeamNameByPlayer(first).orElseThrow().equals("red"), "red lobby button failed");
            join(helper, second, room, "");
            helper.assertTrue(!read.findTeamNameByPlayer(first).orElseThrow()
                    .equals(read.findTeamNameByPlayer(second).orElseThrow()), "two auto-joined players must be split");
            assertLobby(helper, first, sent, room, 2);
            String selectedTeam = read.findTeamNameByPlayer(first).orElseThrow();
            assertLeaveCanBeRetried(helper, first, room);
            leave(helper, first, room);
            assertLobby(helper, first, sent, room, 1);
            join(helper, first, room, selectedTeam);
            helper.assertTrue(read.findTeamNameByPlayer(first).orElseThrow().equals(selectedTeam),
                    "rejoin must honor the selected team");
            leave(helper, second, room);
            leave(helper, first, room);
            helper.assertTrue(!ModeRoomInteractionService.leaveRoom(first).success(), "duplicate leave reported success");
            assertLobby(helper, first, sent, room, 0);
            helper.assertTrue(!termination.hasLease(room), "last exit must release the empty room lease");
            join(helper, first, room, "");
            helper.assertTrue(termination.hasLease(room) && !generation.equals(termination.generation(room)),
                    "re-entering an empty room must start a new generation");
            leave(helper, first, room);
            helper.assertTrue(!termination.hasLease(room), "last exit of reopened room must also release the lease");
        } finally {
            if (server.getPlayerList().isOp(first.getGameProfile())) server.getPlayerList().deop(first.getGameProfile());
            for (var player : List.of(first, second)) {
                if (gateway.findPlayerRoomLifecyclePort(player).isPresent()) ModeRoomInteractionService.leaveRoom(player);
            }
            core.getMapByTypeWithName(MODE, room.mapName()).ifPresent(map -> {
                core.unregisterMap(map);
                map.getMapTeams().retireCreatedScoreboardTeams();
            });
            Files.deleteIfExists(definition);
            Files.deleteIfExists(directory);
        }
        helper.succeed();
    }

    private static void join(GameTestHelper helper, ServerPlayer player, RoomId room, String team) {
        var result = ModeRoomInteractionService.joinRoom(player, room.encode(), team);
        helper.assertTrue(result.success() && room.encode().equals(result.roomKey()),
                "join should be acknowledged for this room: " + result);
        helper.assertTrue(FpsMatchGatewayProvider.gateway().findPlayerRoomReadPort(player).orElseThrow()
                .containsJoinedPlayer(player.getUUID()), "player lookup must see the joined roster");
    }

    private static void leave(GameTestHelper helper, ServerPlayer player, RoomId room) {
        var result = ModeRoomInteractionService.leaveRoom(player);
        helper.assertTrue(result.success() && room.encode().equals(result.roomKey()),
                "leave should be acknowledged for this room: " + result);
        helper.assertTrue(FpsMatchGatewayProvider.gateway().findPlayerRoomLifecyclePort(player).isEmpty()
                && player.gameMode.getGameModeForPlayer() == GameType.ADVENTURE,
                "leaving must detach the player and restore the CodPattern exit game mode");
    }

    private static void assertLeaveCanBeRetried(GameTestHelper helper, ServerPlayer player, RoomId room) {
        var level = helper.getLevel();
        var overworld = level.getServer().overworld();
        var originalSpawn = overworld.getSharedSpawnPos();
        float angle = overworld.getSharedSpawnAngle();
        var floor = helper.absolutePos(new BlockPos(0, 1, 0));
        var originalFloor = level.getBlockState(floor);
        try {
            // In this isolated test world, temporarily make both the return target and fallback unusable.
            overworld.setDefaultSpawnPos(originalSpawn.atY(overworld.getMaxBuildHeight() + 1), angle);
            level.setBlockAndUpdate(floor, Blocks.AIR.defaultBlockState());
            var result = ModeRoomInteractionService.leaveRoom(player);
            helper.assertTrue(!result.success() && "RECOVERY_PENDING".equals(result.code()),
                    "unavailable landing must return a failure acknowledgement: " + result);
            helper.assertTrue(FpsMatchGatewayProvider.gateway().findPlayerRoomLifecyclePort(player).isPresent()
                    && RoomTerminationService.get(level.getServer()).playerPending(player.getUUID()),
                    "failed recovery must keep membership and pending recovery until retry");
        } finally {
            level.setBlockAndUpdate(floor, originalFloor);
            overworld.setDefaultSpawnPos(originalSpawn, angle);
        }
    }

    private static void assertLobby(GameTestHelper helper, ServerPlayer viewer, List<Packet<?>> sent,
                                    RoomId room, int expectedCount) {
        sent.clear();
        CodTdmRoomManager.getInstance().syncRoomListToClient(viewer);
        helper.assertTrue(sent.size() == 1 && sent.get(0) instanceof ClientboundCustomPayloadPacket,
                "expected the ordinary lobby response");
        var payload = (ClientboundCustomPayloadPacket) sent.get(0);
        var data = payload.getData();
        try {
            data.readUnsignedByte(); // Forge SimpleChannel discriminator
            data.readLong(); // lobby snapshot version
            int size = data.readInt();
            boolean found = false;
            for (int i = 0; i < size; i++) {
                var id = RoomId.read(data);
                var info = RoomListSyncPacket.RoomInfo.read(data);
                if (room.equals(id)) {
                    helper.assertTrue(!found && "WAITING".equals(info.state) && info.playerCount == expectedCount
                            && info.teamPlayerCounts.size() == 2, "incorrect room state, teams or count in lobby");
                    found = true;
                }
            }
            helper.assertTrue(found && !data.isReadable(), "lobby response must include this room");
        } finally {
            data.release();
        }
    }

    static ServerPlayer player(GameTestHelper helper, String name, List<Packet<?>> sent) {
        var level = helper.getLevel();
        var player = new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), name));
        var connection = new Connection(PacketFlow.SERVERBOUND) {
            @Override public void send(Packet<?> packet) { sent.add(packet); }
            @Override public void send(Packet<?> packet, PacketSendListener listener) { sent.add(packet); }
        };
        player.connection = new ServerGamePacketListenerImpl(level.getServer(), connection, player) {
            @Override public void teleport(double x, double y, double z, float yaw, float pitch) {
                player.moveTo(x, y, z, yaw, pitch);
            }
            @Override public void teleport(double x, double y, double z, float yaw, float pitch, Set<RelativeMovement> flags) {
                player.moveTo(x, y, z, yaw, pitch);
            }
        };
        BlockPos feet = helper.absolutePos(new BlockPos(0, 2, 0));
        level.setBlockAndUpdate(feet.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(feet, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(feet.above(), Blocks.AIR.defaultBlockState());
        player.moveTo(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5, 0, 0);
        return player;
    }
}
