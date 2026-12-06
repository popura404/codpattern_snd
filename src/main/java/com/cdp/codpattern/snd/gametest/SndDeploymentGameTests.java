package com.cdp.codpattern.snd.gametest;

import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.deploy.SndDeployService;
import com.cdp.codpattern.snd.deploy.SndDeployView;
import com.cdp.codpattern.snd.deploy.SndDeploymentTool;
import com.cdp.codpattern.snd.room.SndMap;
import com.cdp.codpattern.snd.storage.SndDeployment;
import com.cdp.codpattern.snd.storage.SndMapStorage;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.mojang.serialization.JsonOps;
import com.phasetranscrystal.fpsmatch.common.service.MapCreationService;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolInteractionAction;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolInteractionHit;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.ServerOpListEntry;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@GameTestHolder(SndAddon.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SndDeploymentGameTests {
    private SndDeploymentGameTests() { }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void toolRejectsDegenerateBoundsAndStaleEdits(GameTestHelper helper) throws Exception {
        var level = helper.getLevel();
        var server = level.getServer();
        helper.assertTrue(server instanceof GameTestServer, "Requires an isolated GameTest world");
        var admin = SndRoomGameTests.player(helper, "snd-tool", new ArrayList<>());
        var tool = new ItemStack(SndDeploymentTool.ITEM.get());
        admin.setItemInHand(InteractionHand.MAIN_HAND, tool);
        server.getPlayerList().getOps().add(new ServerOpListEntry(admin.getGameProfile(), 2, false));
        var core = FPSMCore.getInstance();
        var name = "snd-tool-" + UUID.randomUUID().toString().substring(0, 8);
        var file = ServerMapStorage.get(server).paths().map(SndMapStorage.DIRECTORY, name).resolve("map.json");
        var first = admin.blockPosition().offset(-2, -1, -2);
        var second = admin.blockPosition().offset(2, 2, 2);
        try {
            mark(admin, tool, ToolInteractionAction.LEFT_CLICK_BLOCK, first);
            mark(admin, tool, ToolInteractionAction.RIGHT_CLICK_BLOCK, first);
            var same = SndDeployService.open(admin);
            var rejected = SndDeployService.perform(admin, same.session(), SndDeployService.Action.CREATE, name);
            assertFeedback(helper, rejected, "tool.codpattern_snd.same_corners");
            helper.assertTrue(core.getMapByTypeWithName(SndAddon.GAME_TYPE, name).isEmpty() && !Files.exists(file),
                    "identical corners must not create a room or world file");

            mark(admin, tool, ToolInteractionAction.RIGHT_CLICK_BLOCK, second);
            assertFeedback(helper, SndDeployService.perform(admin, rejected.session(), SndDeployService.Action.CREATE, name),
                    "tool.codpattern_snd.expired");
            var current = SndDeployService.open(admin);
            var created = SndDeployService.perform(admin, current.session(), SndDeployService.Action.CREATE, name);
            helper.assertTrue(created.selected().equals(name) && !created.pending(), "valid tool draft must bind its created map");
            var map = (SndMap) core.getMapByTypeWithName(SndAddon.GAME_TYPE, name).orElseThrow();

            var floor = admin.blockPosition().below();
            Vec3 face = Vec3.atBottomCenterOf(floor.above());
            var occluded = SndDeployService.pick(admin, created.session(), false, floor.below(), Vec3.atCenterOf(floor.below()));
            assertFeedback(helper, occluded, "tool.codpattern_snd.out_of_reach");
            helper.assertTrue(!occluded.pending(), "Picking a hidden block must leave the draft untouched");
            current = SndDeployService.pick(admin, created.session(), false, floor, face);
            helper.assertTrue(current.pending() && !current.hasStored(SndDeployService.Field.ATTACK),
                    "Picking the visible floor in the open panel must stage a mark without saving it");
            assertFeedback(helper, SndDeployService.pick(admin, created.session(), true, floor, face),
                    "tool.codpattern_snd.expired");
            var saved = SndDeployService.perform(admin, current.session(), SndDeployService.Action.SAVE, "");
            assertFeedback(helper, saved, "tool.codpattern_snd.saved");
            helper.assertTrue(map.deployment().attackSpawns().size() == 1 && saved.hasStored(SndDeployService.Field.ATTACK)
                            && !saved.hasStored(SndDeployService.Field.DEFEND),
                    "Saving the panel pick must update the correct spawn and field status");

            var siteField = SndDeployService.perform(admin, saved.session(), SndDeployService.Action.FIELD, "SITE_A");
            helper.assertTrue(siteField.field() == SndDeployService.Field.SITE_A, "site field must be selected");
            mark(admin, tool, ToolInteractionAction.LEFT_CLICK_BLOCK, admin.blockPosition().offset(-1, -1, -1));
            mark(admin, tool, ToolInteractionAction.RIGHT_CLICK_BLOCK, admin.blockPosition().offset(1, -1, 1));
            current = SndDeployService.open(admin);
            saved = SndDeployService.perform(admin, current.session(), SndDeployService.Action.SAVE, "");
            assertFeedback(helper, saved, "tool.codpattern_snd.saved");
            var flatSite = map.deployment().siteA().orElseThrow();
            helper.assertTrue(flatSite.pos1().getY() == flatSite.pos2().getY()
                            && SndDeployment.containsPlantPosition(flatSite, admin.position()),
                    "two floor marks must include the player standing above them");
            var attackField = SndDeployService.perform(admin, saved.session(), SndDeployService.Action.FIELD, "ATTACK");
            helper.assertTrue(attackField.field() == SndDeployService.Field.ATTACK, "restore the edited spawn field");

            var before = map.deployment();
            var otherAdminEdit = new SndDeployment(before.attackSpawns(), before.defendSpawns(),
                    Optional.of(before.attackSpawns().get(0)), before.siteA(), before.siteB(), before.endPoint());
            SndMapStorage.update(admin, map, map.deploymentVersion(), otherAdminEdit);
            var stale = SndDeployService.open(admin);
            helper.assertTrue(!stale.editable(), "another edit must invalidate the old map version");
            assertFeedback(helper, stale, "deployment.codpattern_snd.stale");
            assertFeedback(helper, SndDeployService.perform(admin, stale.session(), SndDeployService.Action.CLEAR, ""),
                    "deployment.codpattern_snd.stale");
            helper.assertTrue(map.deployment().equals(otherAdminEdit), "stale clear must preserve the newer layout");

            current = SndDeployService.open(admin);
            var refreshed = SndDeployService.perform(admin, current.session(), SndDeployService.Action.DISCARD, "");
            helper.assertTrue(refreshed.editable(), "discard must load the current map version");
            var cleared = SndDeployService.perform(admin, refreshed.session(), SndDeployService.Action.CLEAR, "");
            assertFeedback(helper, cleared, "tool.codpattern_snd.saved");
            helper.assertTrue(map.deployment().attackSpawns().isEmpty() && map.deployment().pickup().isPresent(),
                    "clear must remove only the selected field");
            admin.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            helper.assertTrue(SndDeployService.perform(admin, cleared.session(), SndDeployService.Action.CLEAR, "") == null,
                    "requests after the tool is removed must be rejected");
        } finally {
            server.getPlayerList().deop(admin.getGameProfile());
            core.getMapByTypeWithName(SndAddon.GAME_TYPE, name).ifPresent(map -> {
                core.unregisterMap(map);
                SndMapStorage.INSTANCE.retire(map);
            });
            Files.deleteIfExists(file);
            Files.deleteIfExists(file.getParent());
        }
        helper.succeed();
    }

    private static void mark(ServerPlayer player, ItemStack tool, ToolInteractionAction action, BlockPos position) {
        SndDeploymentTool.ITEM.get().handleWorldInteraction(player, tool, action, ToolInteractionHit.fromClicked(position, Direction.UP));
    }

    private static void assertFeedback(GameTestHelper helper, SndDeployView view, String key) {
        helper.assertTrue(view != null && view.feedback().getContents() instanceof TranslatableContents contents
                && contents.getKey().equals(key), "expected " + key + ", got " + view);
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void oldDraftEditsCommitOnlyWhenValidAndCurrent(GameTestHelper helper) throws Exception {
        var level = helper.getLevel();
        var server = level.getServer();
        helper.assertTrue(server instanceof GameTestServer, "Requires an isolated GameTest world");
        var admin = new ServerPlayer(server, level, new GameProfile(UUID.randomUUID(), "snd-editor")) {
            @Override public boolean hasPermissions(int permission) { return permission <= 2; }
        };
        var core = FPSMCore.getInstance();
        var name = "snd-layout-" + UUID.randomUUID().toString().substring(0, 8);
        var bounds = new AreaData(helper.absolutePos(new BlockPos(0, 18, 0)), helper.absolutePos(new BlockPos(8, 21, 8)));
        var file = ServerMapStorage.get(server).paths().map(SndMapStorage.DIRECTORY, name).resolve("map.json");
        var attack = new SpawnPointData(level.dimension(), bounds.pos1().offset(1, 1, 1), 90, 0);
        var defend = new SpawnPointData(level.dimension(), bounds.pos1().offset(4, 1, 4), -90, 0);
        for (var point : List.of(attack, defend)) {
            level.setBlockAndUpdate(point.getPosition().below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(point.getPosition(), Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(point.getPosition().above(), Blocks.AIR.defaultBlockState());
        }
        try {
            var created = MapCreationService.instance().createMap(admin, SndAddon.GAME_TYPE, name, bounds.pos1(), bounds.pos2());
            helper.assertTrue(created.success(), "Creation service must persist an unfinished draft: " + created.code());
            SndMap first = (SndMap) created.map();
            var firstVersion = first.deploymentVersion();
            var legacy = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            legacy.addProperty("schemaVersion", 1);
            legacy.remove("layout");
            legacy.add("matchEndTeleportPoint", SpawnPointData.CODEC.encodeStart(JsonOps.INSTANCE, attack).result().orElseThrow());
            Files.writeString(file, legacy.toString());
            core.unregisterMap(first);
            SndMapStorage.INSTANCE.retire(first);
            core.getFPSMDataManager().readData();
            var map = (SndMap) core.getMapByTypeWithName(SndAddon.GAME_TYPE, name).orElseThrow();
            helper.assertTrue(map != first && !firstVersion.equals(map.deploymentVersion())
                    && map.matchEndTeleportPoint().equals(Optional.of(attack))
                    && map.deployment().problems(map).size() == 5, "v1 must load with its end point and five missing layers");
            var siteA = new AreaData(bounds.pos1().offset(0, -1, 5), bounds.pos1().offset(1, -1, 6));
            var siteB = new AreaData(bounds.pos1().offset(3, 2, 5), bounds.pos1().offset(4, 0, 6));
            var complete = new SndDeployment(List.of(attack), List.of(defend), Optional.of(attack),
                    Optional.of(siteA), Optional.of(siteB), map.matchEndTeleportPoint());
            var upperSiteA = new AreaData(siteA.pos1().above(8), siteA.pos2().above(8));
            var overlapping = new SndDeployment(complete.attackSpawns(), complete.defendSpawns(), complete.pickup(),
                    complete.siteA(), Optional.of(upperSiteA), complete.endPoint());
            var outsideSite = new AreaData(bounds.pos1().offset(-1, 0, 5), bounds.pos1().offset(1, 0, 6));
            var outside = new SndDeployment(complete.attackSpawns(), complete.defendSpawns(), complete.pickup(),
                    Optional.of(outsideSite), complete.siteB(), complete.endPoint());
            var token = map.deploymentVersion();
            String original = Files.readString(file);
            expectRejection(helper, "overlap", () -> SndMapStorage.update(admin, map, token, overlapping));
            expectRejection(helper, "invalid_site", () -> SndMapStorage.update(admin, map, token, outside));
            expectRejection(helper, "stale", () -> SndMapStorage.update(admin, map, firstVersion, complete));
            helper.assertTrue(Files.readString(file).equals(original) && map.deploymentVersion().equals(token),
                    "rejected edits must not change the world file or revision");
            SndMapStorage.update(admin, map, token, complete);
            var saved = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            helper.assertTrue(saved.get("schemaVersion").getAsInt() == 2 && map.deployment().equals(complete)
                    && complete.problems(map).isEmpty() && !map.deploymentVersion().equals(token),
                    "a floor marked directly below the map must remain playable on its top face");
            Vec3 bottom = Vec3.atBottomCenterOf(siteB.pos2());
            Vec3 top = Vec3.atBottomCenterOf(siteB.pos1().above());
            helper.assertTrue(SndDeployment.containsPlantPosition(siteB, bottom)
                            && SndDeployment.containsPlantPosition(siteB, top)
                            && SndDeployment.containsPlantPosition(siteB, bottom.add(0, 0.5, 0))
                            && !SndDeployment.containsPlantPosition(siteB, bottom.add(0, -0.001, 0))
                            && !SndDeployment.containsPlantPosition(siteB, top.add(0, 0.001, 0))
                            && !SndDeployment.containsPlantPosition(siteB, bottom.add(0.5, 0, 0)),
                    "plant height must include both faces of reversed corners and preserve the X/Z footprint");
            var highSite = new AreaData(siteB.pos1().above(4), siteB.pos2().above(4));
            var unreachable = new SndDeployment(complete.attackSpawns(), complete.defendSpawns(), complete.pickup(),
                    complete.siteA(), Optional.of(highSite), complete.endPoint());
            helper.assertTrue(unreachable.problems(map).contains("deployment.codpattern_snd.site_height"),
                    "validation must flag a saved site whose entire height is above the playable map");
            var otherDimension = server.getLevel(Level.NETHER);
            helper.assertTrue(otherDimension != null, "cross-dimension edit fixture requires the Nether");
            var remoteAdmin = new ServerPlayer(server, otherDimension, new GameProfile(UUID.randomUUID(), "snd-remote")) {
                @Override public boolean hasPermissions(int permission) { return permission <= 2; }
            };
            var remoteToken = map.deploymentVersion();
            expectRejection(helper, "dimension", () -> SndMapStorage.update(remoteAdmin, map, remoteToken, SndDeployment.EMPTY));
            SndMapStorage.update(remoteAdmin, map, remoteToken, complete.withEndPoint(Optional.empty()));
            helper.assertTrue(map.matchEndTeleportPoint().isEmpty(), "remote edit may change only the exit point");
            SndMapStorage.update(remoteAdmin, map, map.deploymentVersion(), complete);
            helper.assertTrue(map.deployment().equals(complete), "remote exit update must preserve the arena layout");
            core.unregisterMap(map);
            SndMapStorage.INSTANCE.retire(map);
            core.getFPSMDataManager().readData();
            var reloaded = (SndMap) core.getMapByTypeWithName(SndAddon.GAME_TYPE, name).orElseThrow();
            helper.assertTrue(reloaded.deployment().equals(complete), "all layers must survive a disk reload");
            var newToken = reloaded.deploymentVersion();
            Files.writeString(file, "broken");
            try {
                expectRejection(helper, "save_failed", () -> SndMapStorage.update(admin, reloaded, newToken, SndDeployment.EMPTY));
                helper.assertTrue(reloaded.deployment().equals(complete) && reloaded.deploymentVersion().equals(newToken)
                        && Files.readString(file).equals("broken"), "failed write must leave both states untouched");
            } finally {
                Files.writeString(file, saved.toString());
            }
        } finally {
            core.getMapByTypeWithName(SndAddon.GAME_TYPE, name).ifPresent(map -> {
                core.unregisterMap(map);
                SndMapStorage.INSTANCE.retire(map);
            });
            Files.deleteIfExists(file);
            Files.deleteIfExists(file.getParent());
        }
        helper.succeed();
    }

    private static void expectRejection(GameTestHelper helper, String reason, Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException | IllegalStateException rejected) {
            helper.assertTrue(("deployment.codpattern_snd." + reason).equals(rejected.getMessage()), "wrong rejection: " + rejected);
            return;
        }
        helper.fail("Expected rejection: " + reason);
    }
}
