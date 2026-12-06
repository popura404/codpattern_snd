package com.cdp.codpattern.snd.gametest;

import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.app.match.model.ModePlayerValue;
import com.cdp.codpattern.app.match.model.MetricDisplay;
import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.network.match.ModeRuntimeStatePacket;
import com.cdp.codpattern.app.match.runtime.termination.ForceEndCoordinator;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.app.match.service.ModeRoomInteractionService;
import com.cdp.codpattern.config.backpack.BackpackConfig;
import com.cdp.codpattern.config.backpack.BackpackConfigRepository;
import com.cdp.codpattern.config.path.ConfigPath;
import com.cdp.codpattern.snd.SndMatchRules;
import com.cdp.codpattern.snd.c4.SndC4Content;
import com.cdp.codpattern.snd.c4.SndC4Entity;
import com.cdp.codpattern.snd.network.SndSpectatorNetwork.Stage;
import com.cdp.codpattern.snd.room.SndBomb;
import com.cdp.codpattern.snd.room.SndMap;
import com.cdp.codpattern.snd.storage.SndDeployment;
import com.mojang.logging.LogUtils;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.entity.ShootResult;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundDisconnectPacket;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.ThrownEgg;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import net.minecraftforge.network.NetworkDirection;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Full room integration using real server ticks, ordinary player events and authenticated bomb intents. */
@GameTestHolder("codpattern_snd")
@PrefixGameTestTemplate(false)
public final class SndBombGameTests {
    private SndBombGameTests() { }

    @GameTest(template = "empty", batch = "snd_bomb_partial_blocks", timeoutTicks = 880)
    public static void plantAndDefuseAtActualFeetOnSlabAndInOpenHalfOfStair(GameTestHelper helper) throws Exception {
        var f = new Fixture(helper, 30, 1, 1, 10);
        var s = new Script(f);
        s.once(() -> {
            var level = helper.getLevel();
            level.setBlockAndUpdate(f.a, Blocks.STONE_SLAB.defaultBlockState());
            // The north half rises to y+1. The south half has floor at y+.5 and is open above.
            level.setBlockAndUpdate(f.b, Blocks.STONE_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.NORTH));
            f.start();
        });
        for (BlockPos block : List.of(f.a, f.b)) {
            boolean stair = block.equals(f.b);
            String site = stair ? "B" : "A";
            Vec3 feet = Vec3.atLowerCornerOf(block).add(.375, .5, stair ? .875 : .625);
            s.await(f::playing);
            s.once(() -> {
                f.move(f.red, f.pickup);
                f.pickup(f.red);
                f.move(f.red, feet);
                var body = f.red.getBoundingBox();
                var level = helper.getLevel();
                f.check(f.red.blockPosition().equals(block) && level.noCollision(f.red, body),
                        "Carrier must stand inside the selected partial block, in free space at " + feet);
                if (stair) f.check(level.getBlockCollisions(f.red, body.move(0, 0, -.5)).iterator().hasNext(),
                        "The other half of the same stair cell must obstruct the carrier");
                f.check(f.text(f.red, "bombPrompt").equals("plant"), "Missing plant prompt at " + feet);
                f.begin(f.red);
                f.check(f.text(f.red, "action").equals("PLANT"), "Plant press was rejected at " + feet);
            });
            s.await(() -> f.text(f.red, "bombState").equals("PLANTED"));
            s.once(() -> {
                f.release(f.red);
                f.check(f.text(f.blue, "bombSite").equals(site)
                                && f.assertObjectiveEntity().position().distanceToSqr(feet) < 1.0E-8,
                        "Planted C4 must stay at the carrier's fractional feet position at site " + site);
                f.move(f.red, f.pickup);
                f.move(f.blue, feet);
                f.check(f.text(f.blue, "bombPrompt").equals("defuse"), "Missing defuse prompt at " + feet);
                f.begin(f.blue);
                f.check(f.text(f.blue, "action").equals("DEFUSE"), "Defuse press was rejected at " + feet);
            });
            s.await(() -> f.phase().equals("ROUND_END"));
            s.once(() -> {
                f.release(f.blue);
                f.check(f.text(f.blue, "roundReason").equals("defused") && f.number("blueScore") == (stair ? 2 : 1),
                        "Defuse did not settle the round at site " + site);
            });
        }
        s.run();
    }

    @GameTest(template = "empty", batch = "snd_bomb_site_height", timeoutTicks = 500)
    public static void plantingChecksSiteHeightOnPromptPressAndDuringProgress(GameTestHelper helper) throws Exception {
        var f = new Fixture(helper, 30, 5, 5, 15);
        var s = new Script(f);
        var level = helper.getLevel();
        var wrongColumn = f.a.east();
        var upperAnchorFloor = f.a.south();
        s.once(() -> {
            var layout = f.map.deployment();
            var flatA = new AreaData(f.a.offset(1, 0, 1), f.a.offset(-1, 0, -1));
            f.map.replaceDeployment(new SndDeployment(layout.attackSpawns(), layout.defendSpawns(), layout.pickup(),
                    Optional.of(flatA), layout.siteB(), layout.endPoint()));
            level.setBlockAndUpdate(upperAnchorFloor, Blocks.STONE.defaultBlockState());
            // Two walkable surfaces share the same X/Z inside A, one below and one above its selection.
            level.setBlockAndUpdate(wrongColumn.below(2), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(wrongColumn.below(), Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(wrongColumn.above(), Blocks.STONE_SLAB.defaultBlockState());
            f.start();
        });
        s.await(f::playing);
        s.once(() -> { f.move(f.red, f.pickup); f.pickup(f.red); });
        record Floor(String name, Vec3 boundary, Vec3 outside) { }
        for (var floor : List.of(
                new Floor("lower", Vec3.atBottomCenterOf(f.a), Vec3.atBottomCenterOf(wrongColumn.below())),
                new Floor("upper", Vec3.atBottomCenterOf(upperAnchorFloor.above()), Vec3.atBottomCenterOf(wrongColumn.above()).add(0, .5, 0)))) {
            s.once(() -> {
                f.move(f.red, floor.outside());
                var body = f.red.getBoundingBox();
                f.check(level.noCollision(f.red, body) && level.getBlockCollisions(f.red, body.move(0, -.02, 0)).iterator().hasNext(),
                        "Wrong-floor fixture must have standing room and foot support on the " + floor.name() + " floor");
                f.check(f.text(f.red, "bombPrompt").equals("none"), "Plant prompt on wrong " + floor.name() + " floor");
                f.begin(f.red);
                f.check(f.text(f.red, "action").equals("NONE"), "Plant press accepted on wrong " + floor.name() + " floor");
                f.release(f.red);
                f.move(f.red, floor.boundary());
                f.check(f.text(f.red, "bombPrompt").equals("plant"), "No prompt at inclusive " + floor.name() + " boundary");
                f.begin(f.red);
                f.check(f.text(f.red, "action").equals("PLANT"), "Plant rejected at inclusive " + floor.name() + " boundary");
            });
            s.delay(2);
            s.once(() -> {
                f.check(f.number(f.red, "actionProgress") > 0, "Plant did not advance before changing floors");
                f.check(floor.boundary().distanceTo(floor.outside()) < SndBomb.INTERACTION_RANGE,
                        "Wrong floor must remain within the allowed distance of the supported plant anchor");
                f.move(f.red, floor.outside());
            });
            s.delay(1);
            s.once(() -> {
                f.check(f.text(f.red, "action").equals("NONE") && f.flag(f.red, "bombCarrying"),
                        "Changing to the wrong " + floor.name() + " floor kept the plant in progress");
                f.release(f.red);
            });
        }
        s.run();
    }

    @GameTest(template = "empty", batch = "snd_bomb_spectator", timeoutTicks = 1230)
    public static void eliminatedAttackersWatchThePlantedBombUntilResolution(GameTestHelper helper) throws Exception {
        var f = new Fixture(helper, 40, 1, 1, 15);
        var s = new Script(f);
        s.once(f::start);
        s.await(f::playing);
        s.once(() -> {
            f.kill(f.red2);
            f.kill(f.red3);
            f.kill(f.blue2);
            for (var dead : List.of(f.red2, f.red3, f.blue2)) {
                var state = f.map.spectatorState(dead).orElseThrow();
                f.map.spectatorInput(dead, state.generation(), state.round(), state.session(), 1, 0, true);
            }
        });
        s.await(() -> f.red2.getCamera() == f.red && f.red3.getCamera() == f.red && f.blue2.getCamera() == f.blue);
        s.once(() -> {
            f.move(f.red, f.pickup); f.pickup(f.red); f.move(f.red, f.a); f.begin(f.red);
            f.checkPlantAlerts(0);
        });
        s.await(() -> f.text(f.red, "bombState").equals("PLANTED"));
        s.once(() -> {
            f.checkPlantAlerts(1);
            f.release(f.red);
            f.check(f.map.spectatorState(f.red2).orElseThrow().stage() == Stage.FOLLOW, "C4 displaced a living teammate");
            f.kill(f.red);
            var death = f.map.spectatorState(f.red).orElseThrow();
            f.map.spectatorInput(f.red, death.generation(), death.round(), death.session(), 1, 0, true);
        });
        s.delay(2);
        s.once(() -> {
            f.check(f.map.spectatorState(f.red).orElseThrow().stage() == Stage.DEATH, "Final attacker skipped the death transition");
            f.checkBombCamera(f.red2);
            f.checkBombCamera(f.red3);
            var state = f.map.spectatorState(f.red3).orElseThrow();
            f.leave(f.red3);
            f.map.spectatorInput(f.red3, state.generation(), state.round(), state.session(), 2, 1, false);
            f.check(f.map.spectatorState(f.red3).isEmpty() && !f.red3.isSpectator() && f.red3.getCamera() == f.red3,
                    "Leaving the C4 view retained or reopened the camera");
        });
        s.await(() -> f.map.spectatorState(f.red).orElseThrow().stage() == Stage.BOMB);
        s.once(() -> f.checkBombCamera(f.red));
        s.await(() -> f.phase().equals("ROUND_END"));
        s.once(() -> f.check(f.number("redScore") == 1 && f.text(f.red, "roundReason").equals("exploded")
                        && f.map.spectatorState(f.red).map(state -> state.stage() != Stage.BOMB).orElse(true),
                "C4 view outlasted the fuse result"));
        s.await(() -> f.map.isPreparing() && f.map.currentRound() == 2);
        s.once(() -> f.check(f.map.spectatorState(f.red).isEmpty() && f.map.spectatorState(f.red2).isEmpty()
                        && f.red.getCamera() == f.red && !f.red.isSpectator(), "New round retained the bomb camera"));
        s.await(f::playing);
        s.once(() -> { f.move(f.red, f.pickup); f.pickup(f.red); f.move(f.red, f.b); f.begin(f.red); });
        s.await(() -> f.text(f.red, "bombState").equals("PLANTED"));
        s.once(() -> {
            f.release(f.red);
            for (var attacker : List.of(f.red, f.red2)) {
                f.kill(attacker);
                var death = f.map.spectatorState(attacker).orElseThrow();
                f.map.spectatorInput(attacker, death.generation(), death.round(), death.session(), 1, 0, true);
            }
        });
        s.await(() -> f.map.spectatorState(f.red).orElseThrow().stage() == Stage.BOMB);
        s.once(() -> { f.checkBombCamera(f.red); f.move(f.blue, f.b); f.begin(f.blue); });
        s.await(() -> f.phase().equals("ROUND_END"));
        s.once(() -> f.check(f.text(f.blue, "roundReason").equals("defused") && f.number("blueScore") == 1
                        && f.map.spectatorState(f.red).map(state -> state.stage() != Stage.BOMB).orElse(true),
                "Defuse did not retire the bomb camera"));
        s.run();
    }

    @GameTest(template = "empty", batch = "snd_bomb_geometry_movement", timeoutTicks = 1000)
    public static void flatSitesDefuseCylinderAndMovementLockIncludeReleaseGrace(GameTestHelper helper) throws Exception {
        var f = new Fixture(helper, 30, 5, 5, 15);
        var s = new Script(f);
        s.once(() -> {
            var layout = f.map.deployment();
            // Both selected corners are floor blocks, one block below the player's feet.
            var flatA = new AreaData(f.a.offset(1, -1, 2), f.a.offset(-1, -1, -2));
            f.map.replaceDeployment(new SndDeployment(layout.attackSpawns(), layout.defendSpawns(), layout.pickup(),
                    Optional.of(flatA), layout.siteB(), layout.endPoint()));
            f.check(f.map.deployment().problems(f.map).isEmpty(), "Floor-only site selection was rejected");
            f.start();
        });
        s.await(f::playing);
        s.once(() -> {
            for (var viewer : List.of(f.red, f.blue)) {
                f.check(f.number(viewer, "siteAWidth") == 3 && f.number(viewer, "siteADepth") == 5
                                && f.number(viewer, "siteAFloorY") == f.a.getY(),
                        "Site A perimeter did not match the selected floor blocks");
                f.check(f.number(viewer, "siteBWidth") == 3 && f.number(viewer, "siteBDepth") == 3
                                && f.number(viewer, "siteBFloorY") == f.b.getY() + 1,
                        "Site B perimeter did not use its own lower selection");
            }
            // The fixture normally joins only the UUID lookup. Positional sounds use vanilla's broadcast list.
            f.soundBroadcastPlayers = ObfuscationReflectionHelper.getPrivateValue(PlayerList.class, f.red.server.getPlayerList(), "f_11196_");
            f.soundBroadcastPlayers.addAll(List.of(f.red2, f.red3));
            f.move(f.red, f.pickup.offset(2, 0, 0));
            f.pickup(f.red);
            f.check(f.flag(f.red, "bombCarrying"), "Pickup incorrectly inherited the smaller defuse radius");
        });
        s.await(() -> f.now() % 10 == 3); // Deliberately avoid the core's ten-tick state broadcast.
        s.once(() -> {
            f.move(f.red, f.a);
            f.sentPackets.get(f.red.getUUID()).clear();
        });
        s.delay(1);
        s.once(() -> {
            f.check(f.lastRuntimePrompt(f.red).equals("plant"), "Entering a plant site waited for the periodic room snapshot");
            f.move(f.red, f.pickup);
            f.sentPackets.get(f.red.getUUID()).clear();
        });
        s.delay(1);
        s.once(() -> {
            f.check(f.lastRuntimePrompt(f.red).equals("none"), "Leaving a plant site left a stale plant prompt");
            f.move(f.red, f.a);
            f.move(f.red2, f.a);
            f.move(f.blue, f.a);
            f.check(f.text(f.red2, "bombPrompt").equals("none"), "A non-carrier received a plant prompt");
            f.check(f.text(f.blue, "bombPrompt").equals("none"), "A defender received a plant prompt");
            f.move(f.red2, f.home.offset(1, 0, 2));
            f.move(f.blue, f.home.offset(11, 0, 2));
            var floor = helper.getLevel().getBlockState(f.a.below());
            try {
                helper.getLevel().setBlockAndUpdate(f.a.below(), Blocks.AIR.defaultBlockState());
                f.check(f.text(f.red, "bombPrompt").equals("none"), "Unsafe ground still offered planting");
                f.begin(f.red);
                f.check(f.text(f.red, "action").equals("NONE"), "Unsafe ground started planting without eligibility");
                f.checkPlantAlerts(0);
                f.cancel(f.red);
            } finally { helper.getLevel().setBlockAndUpdate(f.a.below(), floor); }
            f.check(f.text(f.red, "bombPrompt").equals("plant"), "Floor-selected site did not offer planting above its saved Y");
            f.begin(f.red);
            f.check(f.text(f.red, "action").equals("PLANT"), "Floor-selected site did not start planting");
            f.checkPlantAlerts(0);
            f.send(f.red, SndBomb.Input.PRESS);
            f.send(f.red, SndBomb.Input.HOLD);
            f.release(f.red);
            f.begin(f.red);
            f.checkPlantAlerts(0);
            f.check(f.text(f.red, "bombPrompt").equals("none"), "An active plant kept the idle prompt visible");
        });
        movementLockBoundaries(s, f, f.red, "PLANT");
        s.once(() -> f.checkPlantAlerts(0));
        floatingLockSurvives(s, f, f.red, "PLANT");
        s.await(() -> f.number(f.red, "actionProgress") == f.number(f.red, "actionTotal") - 1);
        s.once(() -> f.checkPlantAlerts(0));
        s.await(() -> f.text(f.red, "bombState").equals("PLANTED"));
        s.once(() -> {
            f.checkPlantAlerts(1);
            f.release(f.red);
            f.checkDefuseSounds(f.red2, 0);
            Vec3 bomb = Vec3.atBottomCenterOf(f.a);
            Vec3 red2Position = f.red2.position(), red3Position = f.red3.position();
            f.move(f.red2, bomb.add(24.99, 0, 0));
            f.move(f.red3, bomb.add(25.01, 0, 0));
            f.move(f.blue, bomb.add(.75, 0, 0));
            f.begin(f.blue);
            f.checkDefuseSounds(f.red2, 1);
            f.send(f.blue, SndBomb.Input.HOLD);
            f.release(f.blue);
            f.begin(f.blue);
            f.checkDefuseSounds(f.red2, 1);
            f.cancel(f.blue);
            f.begin(f.blue);
            f.checkDefuseSounds(f.red2, 2);
            f.checkDefuseSounds(f.red3, 0);
            f.cancel(f.blue);
            f.move(f.red2, red2Position);
            f.move(f.red3, red3Position);
            f.defuseAt(new Vec3(1.5, 0, 0), true, "horizontal boundary");
            f.defuseAt(new Vec3(1.501, 0, 0), false, "outside horizontal boundary");
            f.defuseAt(new Vec3(-1.5, 0, 0), true, "negative horizontal boundary");
            f.defuseAt(new Vec3(0, 0, -1.501), false, "outside negative Z boundary");
            f.defuseAt(new Vec3(1, 0, 1), true, "inside diagonal radius");
            f.defuseAt(new Vec3(1.1, 0, 1.1), false, "diagonal outside circle but inside square");
            f.defuseAt(new Vec3(0, 2.5, 0), true, "vertical boundary");
            f.defuseAt(new Vec3(0, 2.501, 0), false, "outside vertical boundary");
            f.defuseAt(new Vec3(1.5, 2.5, 0), true, "combined horizontal and vertical boundaries");
            f.defuseAt(new Vec3(1.501, 2.5, 0), false, "combined boundary with excessive horizontal distance");
            f.defuseAt(new Vec3(1.5, 2.501, 0), false, "combined boundary with excessive vertical distance");
            var wall = f.a.offset(1, 0, 0);
            helper.getLevel().setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
            helper.getLevel().setBlockAndUpdate(wall.above(), Blocks.STONE.defaultBlockState());
            try {
                f.defuseAt(new Vec3(1.5, 0, 0), true, "blocked line of sight inside the cylinder");
                f.defuseAt(new Vec3(1, 0, 0), true, "operator embedded in solid blocks inside the cylinder");
            } finally {
                helper.getLevel().setBlockAndUpdate(wall, Blocks.AIR.defaultBlockState());
                helper.getLevel().setBlockAndUpdate(wall.above(), Blocks.AIR.defaultBlockState());
            }
            var oldPose = f.blue.getPose();
            try {
                f.blue.setPose(Pose.SWIMMING);
                f.defuseAt(new Vec3(1.5, 0, 0), true, "prone operator at the horizontal boundary");
                f.defuseAt(new Vec3(1.501, 0, 0), false, "prone operator outside the horizontal boundary");
            } finally { f.blue.setPose(oldPose); }
            f.move(f.blue, f.a);
            f.begin(f.blue);
            // An external pose adjustment may shift the feet; only leaving the defuse cylinder invalidates it.
            f.move(f.blue, Vec3.atBottomCenterOf(f.a).add(.25, .25, 0));
            f.send(f.blue, SndBomb.Input.HOLD);
            f.check(f.text(f.blue, "action").equals("DEFUSE"), "In-range position adjustment cancelled defuse");
            f.cancel(f.blue);
            f.move(f.blue, f.a);
            f.begin(f.blue);
            f.check(f.text(f.blue, "action").equals("DEFUSE"), "Defuse did not start after boundary checks");
            f.checkPlantAlerts(1);
        });
        movementLockBoundaries(s, f, f.blue, "DEFUSE");
        floatingLockSurvives(s, f, f.blue, "DEFUSE");
        s.await(() -> f.phase().equals("ROUND_END"));
        s.once(() -> {
            f.check(f.number("blueScore") == 1 && f.text(f.blue, "roundReason").equals("defused"),
                    "Movement locking prevented a valid defuse from completing");
            f.checkPlantAlerts(1);
        });
        s.run();
    }

    /** Exercise actual movement packets, server movement suppression and both sides of the release deadline. */
    private static void movementLockBoundaries(Script s, Fixture f, ServerPlayer actor, String action) {
        var origin = new Vec3[1];
        var progress = new int[1];
        s.once(() -> {
            origin[0] = actor.position();
            f.lockedMovement(actor, origin[0], action + " while held");
            actor.setDeltaMovement(new Vec3(.3, .42, .2));
            actor.setSprinting(true);
        });
        s.delay(1);
        s.once(() -> {
            // Entity collisions may queue velocity between room ticks; applying it must still be suppressed.
            actor.move(MoverType.SELF, actor.getDeltaMovement());
            f.check(actor.position().distanceToSqr(origin[0]) < 1.0E-8 && actor.getDeltaMovement().lengthSqr() < 1.0E-8
                            && !actor.isSprinting() && f.text(actor, "action").equals(action),
                    action + " allowed velocity or sprint movement: origin=" + origin[0]
                            + ", position=" + actor.position() + ", velocity=" + actor.getDeltaMovement()
                            + ", sprinting=" + actor.isSprinting() + ", action=" + f.text(actor, "action")
                            + ", interacting=" + f.map.isBombInteracting(actor.getUUID()));
            progress[0] = f.number(actor, "actionProgress");
            f.release(actor);
            f.lockedMovement(actor, origin[0], action + " immediately after release");
        });
        s.delay(1);
        s.once(() -> {
            f.check(f.text(actor, "action").equals(action) && f.number(actor, "actionProgress") == progress[0] + 1,
                    action + " did not continue during the first released tick");
            f.lockedMovement(actor, origin[0], action + " during the first released tick");
            f.begin(actor);
            f.check(f.number(actor, "actionProgress") == progress[0] + 1, action + " short release reset progress");
            f.lockedMovement(actor, origin[0], action + " after resuming inside grace");
            f.release(actor);
        });
        s.delay(2);
        s.once(() -> {
            f.check(f.text(actor, "action").equals("NONE"), action + " did not expire after two released ticks");
            actor.move(MoverType.SELF, new Vec3(.25, 0, 0));
            f.check(Math.abs(actor.getX() - origin[0].x - .25) < 1.0E-8,
                    action + " still blocked physical movement after grace expired");
            f.move(actor, origin[0]);
            actor.connection.resetPosition();
            actor.connection.handleMovePlayer(new ServerboundMovePlayerPacket.PosRot(origin[0].x + .25, origin[0].y,
                    origin[0].z, 35, 10, true));
            f.check(Math.abs(actor.getX() - origin[0].x - .25) < 1.0E-8,
                    action + " still blocked a movement packet after grace expired");
            f.move(actor, origin[0]);
            f.begin(actor);
            f.check(f.text(actor, "action").equals(action) && f.number(actor, "actionProgress") == 0,
                    action + " failed to restart from zero after grace expired");
        });
    }

    /** A stationary objective action must not inherit vanilla's stale pre-action flying kick state. */
    private static void floatingLockSurvives(Script s, Fixture f, ServerPlayer actor, String action) throws Exception {
        var floating = listenerField("clientIsFloating", "f_9736_");
        var airborneTicks = listenerField("aboveGroundTickCount", "f_9737_");
        var started = new long[1];
        s.once(() -> {
            started[0] = f.now();
            try { airborneTicks.setInt(actor.connection, 80); }
            catch (IllegalAccessException failure) { throw new IllegalStateException(failure); }
            f.floatingTick(actor, floating, airborneTicks, action);
        });
        s.await(() -> {
            // Run the real listener once per server tick for longer than vanilla's 80-tick limit.
            f.floatingTick(actor, floating, airborneTicks, action);
            f.check(f.text(actor, "action").equals(action), action + " ended during stationary floating regression");
            return f.now() - started[0] >= 81;
        });
    }

    private static Field listenerField(String mapped, String srg) throws NoSuchFieldException {
        for (String name : List.of(mapped, srg)) {
            try {
                var field = ServerGamePacketListenerImpl.class.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException ignored) { }
        }
        throw new NoSuchFieldException(mapped + " / " + srg);
    }

    @GameTest(template = "empty", batch = "snd_bomb_explosion", timeoutTicks = 1200)
    public static void pickupDropsStayUniqueAndPlantedBombSurvivesAttackers(GameTestHelper helper) throws Exception {
        var f = new Fixture(helper, 30, 1, 1, 3);
        var oldGeneration = new UUID[1];
        var s = new Script(f);
        s.once(() -> {
            var defaults = SndMatchRules.current();
            f.check(defaults.plantTicks() == 100 && defaults.defuseTicks() == 100 && defaults.fuseTicks() == 900,
                    "Bomb defaults must be 5 second plant, 5 second defuse and 45 second fuse");
            f.start();
        });
        s.await(f::playing);
        s.once(() -> {
            f.check(f.text(f.red, "bombState").equals("GROUND"), "Every round starts with one ground bomb");
            f.bombAt(f.pickup);
            f.privateBeforePlant();
            f.move(f.blue, f.pickup);
            f.pickup(f.blue);
            f.check(f.text(f.red, "bombState").equals("GROUND"), "Defender picked up the bomb");
            f.move(f.red, f.home.offset(0, 0, 2));
            f.pickup(f.red);
            f.check(!f.flag(f.red, "bombCarrying"), "Out-of-range attacker remotely picked up the bomb");
            f.move(f.red, f.pickup.offset(0, 0, 2));
            var screen = f.pickup.offset(0, 1, 1);
            helper.getLevel().setBlockAndUpdate(screen, Blocks.STONE.defaultBlockState());
            try {
                f.pickup(f.red);
                f.check(!f.flag(f.red, "bombCarrying"), "Attacker picked up the bomb through a solid wall");
            } finally { helper.getLevel().setBlockAndUpdate(screen, Blocks.AIR.defaultBlockState()); }
            f.move(f.red, f.pickup);
            f.move(f.red2, f.pickup);
            f.pickup(f.red);
            f.pickup(f.red2);
            f.check(f.flag(f.red, "bombCarrying") && !f.flag(f.red2, "bombCarrying"), "Competing pickup created two carriers");
            f.check(f.number(f.red2, "bombCarrierEntityId") == f.red.getId(), "Protect marker must follow the actual carrier");
            f.privateBeforePlant();
            f.move(f.red, f.a);
            f.kill(f.red);
            f.check(f.text(f.red2, "bombState").equals("GROUND"), "Death must immediately drop the carried bomb");
            f.bombAt(f.a);
            f.move(f.red2, f.a);
            f.pickup(f.red2);
            f.check(f.flag(f.red2, "bombCarrying"), "Teammate could not retrieve a death drop");
            f.leave(f.red2);
            f.check(f.text(f.red3, "bombState").equals("GROUND"), "Leaving with the bomb did not drop it");
            f.bombAt(f.a);
            f.join(f.red2, "red");
            f.move(f.red2, f.a);
            f.pickup(f.red2);
            f.check(f.red2.isSpectator() && !f.flag(f.red2, "bombCarrying"), "Rejoining restored pickup eligibility");
            f.move(f.red3, f.a);
            f.pickup(f.red3);
            f.check(f.flag(f.red3, "bombCarrying"), "Remaining attacker could not take the drop");
            // Outside the arena, no exact world position is permitted to become a new bomb target.
            f.red3.moveTo(f.home.getX() + 40.5, f.home.getY() - 8, f.home.getZ() + .5);
            f.map.onPlayerLoggedOut(f.red3);
            f.bombAt(f.pickup);
            f.check(!f.map.checkGameHasPlayer(f.red3), "Disconnect did not remove the old carrier");
            f.check(f.number(f.blue, "redAlive") == 0 && f.number(f.blue, "redTotal") == 3,
                    "Death, leave/rejoin and disconnect must leave three eliminated attacker slots");
            oldGeneration[0] = f.map.matchGeneration();
            f.forceEnd();
            f.assertCleared();
            f.join(f.red3, "red");
            f.start();
        });
        s.await(f::playing);
        s.once(() -> {
            f.check(!oldGeneration[0].equals(f.map.matchGeneration()), "Rematch reused the old generation");
            f.move(f.red, f.pickup);
            f.raw(f.red, oldGeneration[0], 1, f.next(f.red), SndBomb.Input.PRESS);
            f.check(!f.flag(f.red, "bombCarrying"), "Old-generation input picked up a new bomb");
            f.pickup(f.red);
            f.move(f.red, f.a);
            f.begin(f.red);
            f.send(f.red2, SndBomb.Input.DROP);
            f.check(f.text(f.red, "action").equals("PLANT"), "A teammate interrupted the carrier's plant with a drop request");
            f.send(f.red, SndBomb.Input.DROP);
            f.check(f.text(f.red, "action").equals("NONE") && !f.flag(f.red, "bombCarrying"),
                    "Dropping the bomb must cancel planting and release ownership");
            f.bombAt(f.a);
            f.release(f.red);
            f.move(f.red, f.pickup);
            f.move(f.red2, f.a);
            f.pickup(f.red2);
            f.check(f.flag(f.red2, "bombCarrying"), "Teammate could not pick up the manually dropped bomb");
            f.begin(f.red2);
        });
        s.await(() -> f.text(f.red, "bombState").equals("PLANTED"));
        s.once(() -> {
            f.release(f.red2);
            f.assertObjectiveEntity();
            f.check(f.text(f.blue, "bombSite").equals("A") && f.snapshot(f.blue).playerValues().containsKey("bombX"),
                    "Installed A bomb must be revealed to both teams");
            f.kill(f.red);
            f.kill(f.red2);
            f.kill(f.red3);
            f.check(f.playing() && f.number("redScore") == 0 && f.number("blueScore") == 0,
                    "Attacker elimination settled an already planted bomb");
        });
        s.delay(3);
        s.once(() -> f.check(f.playing(), "Planted bomb stopped as soon as all attackers died"));
        s.await(() -> f.phase().equals("ROUND_END"));
        s.once(() -> {
            f.check(f.number("redScore") == 1 && f.number("blueScore") == 0 && f.text(f.red, "roundReason").equals("exploded"),
                    "Fuse expiry must award attackers exactly one point");
            f.assertCleared();
            f.unchangedSite();
        });
        s.await(() -> f.playing() && f.map.currentRound() == 2);
        s.once(() -> {
            f.check(f.number("redScore") == 1 && f.number("blueScore") == 0, "Explosion scored twice across the next round");
            f.bombAt(f.pickup);
            f.move(f.red, f.pickup);
            f.raw(f.red, f.map.matchGeneration(), 1, f.next(f.red), SndBomb.Input.PRESS);
            f.check(!f.flag(f.red, "bombCarrying"), "Previous-round input affected the next round");
            f.privateBeforePlant();
        });
        s.run();
    }

    @GameTest(template = "empty", batch = "snd_bomb_defuse", timeoutTicks = 1400)
    public static void plantAndDefuseNeedContinuousEligibleInput(GameTestHelper helper) throws Exception {
        var f = new Fixture(helper, 30, 1, 2, 10);
        var s = new Script(f);
        var originalPress = new long[1];
        var progress = new int[1];
        s.once(f::start);
        s.await(f::playing);
        s.once(() -> {
            f.move(f.red, f.pickup);
            f.pickup(f.red);
            f.move(f.red, f.b);
            f.begin(f.red);
        });
        s.await(() -> f.number(f.red, "actionProgress") >= 5);
        s.once(() -> f.actionLockedButDamageable(f.red));
        releaseGraceBoundaries(s, f, f.red, "PLANT");
        s.once(() -> originalPress[0] = f.begin(f.red));
        s.await(() -> f.number(f.red, "actionProgress") >= 5);
        s.once(() -> {
            progress[0] = f.number(f.red, "actionProgress");
            f.raw(f.red, f.map.matchGeneration(), f.map.currentRound(), originalPress[0], SndBomb.Input.PRESS);
            f.check(f.number(f.red, "actionProgress") >= progress[0], "Replay of a PRESS restarted the operation");
            f.release(f.red);
            f.move(f.red, f.pickup);
            f.send(f.red, SndBomb.Input.HOLD);
            f.check(f.text(f.red, "action").equals("NONE"), "Leaving the site retained the release grace");
        });
        s.once(() -> {
            f.move(f.red, f.b);
            f.begin(f.red);
        });
        s.delay(3);
        s.once(() -> {
            f.release(f.red);
            f.red.getInventory().selected = 1;
            f.send(f.red, SndBomb.Input.HOLD);
            f.check(f.text(f.red, "action").equals("NONE"), "Changing hotbar retained the release grace");
        });
        s.once(() -> {
            f.red.getInventory().selected = 0;
            f.begin(f.red);
            f.holding.remove(f.red); // deliberately lose the heartbeat while the key is logically held
        });
        s.delay(17);
        s.once(() -> {
            f.check(f.text(f.red, "action").equals("NONE") && f.text(f.red, "bombState").equals("CARRIED"),
                    "A stale input connection completed a plant");
            f.release(f.red);
            f.begin(f.red);
        });
        s.await(() -> f.number(f.red, "actionProgress") >= 3);
        s.once(() -> {
            f.release(f.red);
            f.kill(f.red);
            f.holding.remove(f.red);
            f.check(f.text(f.red, "action").equals("NONE") && f.text(f.red2, "bombState").equals("GROUND"),
                    "Death kept a planting operation alive");
            f.move(f.red2, f.b);
            f.pickup(f.red2);
            f.begin(f.red2);
        });
        s.await(() -> f.number(f.red2, "actionProgress") == f.number(f.red2, "actionTotal") - 1);
        s.once(() -> {
            f.release(f.red2);
            f.check(f.text(f.red2, "action").equals("PLANT"), "Release one tick before completion cancelled plant immediately");
        });
        s.await(() -> f.text(f.red2, "bombState").equals("PLANTED"));
        s.once(() -> {
            f.release(f.red2);
            f.assertObjectiveEntity();
            f.check(f.text(f.blue, "bombSite").equals("B"), "The installed site is not B");
            f.move(f.blue, f.b);
            f.move(f.blue2, f.b);
            f.begin(f.blue);
            f.begin(f.blue2);
            f.check(f.text(f.blue, "action").equals("DEFUSE") && f.text(f.blue2, "action").equals("NONE"),
                    "Two defenders acquired the same defuse operation");
            f.release(f.blue2);
        });
        s.await(() -> f.number(f.blue, "actionProgress") >= 5);
        s.once(() -> f.actionLockedButDamageable(f.blue));
        releaseGraceBoundaries(s, f, f.blue, "DEFUSE");
        s.await(() -> f.number(f.blue, "actionProgress") >= 3);
        s.once(() -> {
            f.release(f.blue);
            f.move(f.blue, f.pickup);
            f.send(f.blue, SndBomb.Input.HOLD);
            f.check(f.text(f.blue, "action").equals("NONE"), "Leaving the bomb retained defuse release grace");
            f.move(f.blue, f.b);
            f.begin(f.blue);
        });
        s.await(() -> f.number(f.blue, "actionProgress") >= 5);
        s.once(() -> {
            f.release(f.blue);
            f.map.onPlayerLoggedOut(f.blue);
            f.holding.remove(f.blue);
            f.check(f.text(f.blue2, "action").equals("NONE"), "Disconnect transferred partially completed progress");
            f.begin(f.blue2);
            f.check(f.number(f.blue2, "actionProgress") == 0, "Replacement defender inherited defuse progress");
        });
        s.await(() -> f.number(f.blue2, "actionProgress") == f.number(f.blue2, "actionTotal") - 1);
        s.once(() -> {
            f.release(f.blue2);
            f.check(f.text(f.blue2, "action").equals("DEFUSE"), "Release one tick before completion cancelled defuse immediately");
        });
        s.await(() -> f.phase().equals("ROUND_END"));
        s.once(() -> {
            f.check(f.number("blueScore") == 1 && f.number("redScore") == 0 && f.text(f.blue2, "roundReason").equals("defused"),
                    "Completed B defuse did not award defenders exactly one point");
            f.assertCleared();
            f.unchangedSite();
        });
        s.run();
    }

    @GameTest(template = "empty", batch = "snd_c4_authority", timeoutTicks = 1160)
    public static void previewItemsAndCopiedEntitiesNeverGrantBombOwnership(GameTestHelper helper) throws Exception {
        var f = new Fixture(helper, 30, 1, 1, 3);
        var s = new Script(f);
        var original = new SndC4Entity[1];
        var counterfeit = new SndC4Entity[1];
        var restored = new SndC4Entity[1];
        var redInventory = new ArrayList<ItemStack>();
        var blueInventory = new ArrayList<ItemStack>();
        s.once(f::start);
        s.await(f::playing);
        s.once(() -> {
            original[0] = f.assertObjectiveEntity();
            f.check(original[0] != null && !original[0].shouldBeSaved(), "Room C4 must be transient");
            var preview = new ItemStack(SndC4Content.C4.get());
            var forged = preview.getOrCreateTag();
            forged.putString("roomKey", f.map.roomId().encode());
            forged.putUUID("generation", f.map.matchGeneration());
            forged.putInt("round", f.map.currentRound());
            forged.putUUID("carrier", f.red.getUUID());
            f.red.getInventory().setItem(7, preview);
            f.blue.getInventory().setItem(8, preview.copy());
            f.red.getInventory().selected = 7;
            f.blue.getInventory().selected = 8;
            redInventory.addAll(f.inventory(f.red));
            blueInventory.addAll(f.inventory(f.blue));
            f.move(f.red, f.a);
            f.move(f.blue, f.pickup);
            for (var player : List.of(f.red, f.blue)) {
                var item = player.getMainHandItem();
                var use = player.gameMode.useItem(player, helper.getLevel(), item, InteractionHand.MAIN_HAND);
                f.check(!use.consumesAction(), "Preview C4 item supplied an objective action");
                f.pickup(player);
                f.check(!f.flag(player, "bombCarrying"), "A fake C4 stack granted carrier authority");
            }
            f.check(f.assertObjectiveEntity() == original[0], "Preview item replaced the legitimate C4 entity");

            counterfeit[0] = SndC4Content.C4_ENTITY.get().create(helper.getLevel());
            f.check(counterfeit[0] != null, "C4 entity registry factory failed");
            counterfeit[0].bind(new SndBomb(f.map), f.map.roomId().encode(), f.map.matchGeneration(), f.map.currentRound(), false);
            counterfeit[0].setPos(original[0].position());
            f.check(helper.getLevel().addFreshEntity(counterfeit[0]), "Could not insert counterfeit C4 fixture");
            f.extraEntities.add(counterfeit[0]);

            var tag = original[0].saveWithoutId(new CompoundTag());
            restored[0] = SndC4Content.C4_ENTITY.get().create(helper.getLevel());
            f.check(restored[0] != null, "Could not create NBT-copy C4 fixture");
            restored[0].load(tag);
            restored[0].setUUID(UUID.randomUUID());
            f.check(helper.getLevel().addFreshEntity(restored[0]), "Could not insert NBT-copy C4 fixture");
            f.extraEntities.add(restored[0]);
        });
        s.delay(2);
        s.once(() -> {
            f.check(counterfeit[0].isRemoved() && restored[0].isRemoved(), "Copied or forged C4 entity survived without room ownership");
            f.check(f.assertObjectiveEntity() == original[0], "Invalid entities displaced the legitimate objective");
            f.privateBeforePlant();
            original[0].discard();
        });
        s.delay(2);
        s.once(() -> {
            var replacement = f.assertObjectiveEntity();
            f.check(replacement != null && replacement != original[0] && original[0].isRemoved(),
                    "Externally removed C4 was not restored as exactly one new room entity");
            f.move(f.red, f.pickup);
            f.pickup(f.red);
            f.check(f.flag(f.red, "bombCarrying"), "Normal pickup failed with a preview C4 in inventory");
            f.unchangedInventory(f.red, redInventory);
            f.unchangedInventory(f.blue, blueInventory);
            var tossed = new ItemEntity(helper.getLevel(), f.red.getX(), f.red.getY(), f.red.getZ(), f.red.getMainHandItem().copy());
            tossed.setNeverPickUp();
            f.check(helper.getLevel().addFreshEntity(tossed), "Could not insert ordinary dropped item fixture");
            f.extraEntities.add(tossed);
        });
        s.delay(2);
        s.once(() -> {
            f.check(f.flag(f.red, "bombCarrying") && f.assertObjectiveEntity() == null,
                    "Dropping a preview item duplicated or dropped the authoritative bomb");
            f.unchangedInventory(f.red, redInventory);
            f.unchangedInventory(f.blue, blueInventory);
            f.move(f.red, f.a);
            f.kill(f.red);
            f.bombAt(f.a);
            f.move(f.red2, f.a);
            f.pickup(f.red2);
            f.check(f.flag(f.red2, "bombCarrying"), "Actual death drop could not be retrieved");
            f.forceEnd();
            f.assertCleared();
            f.start();
        });
        s.await(f::playing);
        s.once(() -> {
            f.bombAt(f.pickup);
            f.check(f.number("redScore") == 0 && f.number("blueScore") == 0, "Fake C4 data changed the rematch score");
        });
        s.run();
    }

    /** Run the same real-tick grace boundaries for both operations, leaving a new operation active. */
    private static void releaseGraceBoundaries(Script s, Fixture f, ServerPlayer actor, String action) {
        var progress = new int[1];
        var releasedAt = new long[1];
        s.once(() -> {
            progress[0] = f.number(actor, "actionProgress");
            f.release(actor);
            f.check(f.text(actor, "action").equals(action) && f.number(actor, "actionProgress") == progress[0],
                    action + " release discarded progress before its grace elapsed");
        });
        s.delay(1);
        s.once(() -> {
            f.check(f.text(actor, "action").equals(action) && f.number(actor, "actionProgress") == progress[0] + 1,
                    action + " did not advance during the first released tick");
            f.begin(actor);
            f.check(f.number(actor, "actionProgress") == progress[0] + 1,
                    action + " re-press inside grace restarted the operation");
        });
        s.delay(1);
        s.once(() -> {
            f.check(f.number(actor, "actionProgress") == progress[0] + 2,
                    action + " re-press failed to keep the original start tick");
            f.release(actor);
            f.cancel(actor);
            f.check(f.text(actor, "action").equals("NONE"), action + " CANCEL retained release grace");
            f.send(actor, SndBomb.Input.HOLD);
            f.check(f.text(actor, "action").equals("NONE"), action + " HOLD revived a cancelled operation");
            f.begin(actor);
        });
        s.await(() -> f.number(actor, "actionProgress") >= 5);
        s.once(() -> {
            progress[0] = f.number(actor, "actionProgress");
            releasedAt[0] = f.now();
            f.release(actor);
        });
        s.delay(1);
        s.once(() -> {
            f.release(actor); // A newer sequence is still the same physical release interval.
            f.send(actor, SndBomb.Input.HOLD);
            f.check(f.now() == releasedAt[0] + 1 && f.text(actor, "action").equals(action)
                            && f.number(actor, "actionProgress") == progress[0] + 1,
                    action + " repeat RELEASE/HOLD changed the first grace tick");
        });
        s.delay(1);
        s.once(() -> {
            f.check(f.now() == releasedAt[0] + 2, "Grace boundary did not use consecutive server ticks");
            f.check(f.text(actor, "action").equals("NONE"), action + " RELEASE/HOLD extended grace past two ticks");
            // No other intent clears the old operation first: PRESS must expire it itself.
            f.begin(actor);
            f.check(f.text(actor, "action").equals(action) && f.number(actor, "actionProgress") == 0,
                    action + " re-press at the exact deadline resumed expired progress");
        });
        s.await(() -> f.number(actor, "actionProgress") == f.number(actor, "actionTotal") - 2);
        s.once(() -> f.release(actor));
        // Room ticks run at ServerTick END. Observe after the tied completion/deadline tick executes.
        s.delay(3);
        s.once(() -> {
            f.check(f.playing() && f.text(actor, "action").equals("NONE")
                            && f.text(f.red2, "bombState").equals(action.equals("PLANT") ? "CARRIED" : "PLANTED"),
                    action + " completion won a tie with its release deadline");
            f.begin(actor);
        });
    }

    @GameTest(template = "empty", batch = "snd_bomb_deadlines", timeoutTicks = 1360)
    public static void deadlinesBeatPlantAndDefuseCompletionAndOldInputs(GameTestHelper helper) throws Exception {
        var f = new Fixture(helper, 2, 1, 1, 2);
        var s = new Script(f);
        var deadline = new long[1];
        var old = new UUID[1];
        s.once(f::start);
        s.await(f::playing);
        s.once(() -> {
            deadline[0] = f.now() + f.snapshot(f.red).remainingTimeTicks();
            f.move(f.red, f.pickup);
            f.pickup(f.red);
            f.move(f.red, f.a);
        });
        s.await(() -> f.now() >= deadline[0] - 20);
        s.once(() -> f.begin(f.red));
        s.await(() -> f.now() == deadline[0] - 1);
        s.once(() -> f.release(f.red));
        s.await(() -> f.phase().equals("ROUND_END"));
        s.once(() -> {
            f.holding.clear();
            f.check(f.number("blueScore") == 1 && f.number("redScore") == 0 && f.text(f.red, "roundReason").equals("timeout"),
                    "A plant completing exactly at action expiry beat the timer");
            f.assertCleared();
        });
        s.await(() -> f.playing() && f.map.currentRound() == 2);
        s.once(() -> {
            f.move(f.red, f.pickup);
            f.pickup(f.red);
            f.move(f.red, f.a);
            f.begin(f.red);
        });
        s.await(() -> f.text(f.red, "bombState").equals("PLANTED"));
        s.once(() -> {
            f.release(f.red);
            deadline[0] = f.now() + f.number(f.blue, "fuseRemaining");
            f.move(f.blue, f.a);
        });
        s.await(() -> f.now() >= deadline[0] - 20);
        s.once(() -> f.begin(f.blue));
        s.await(() -> f.now() == deadline[0] - 1);
        s.once(() -> f.release(f.blue));
        s.await(() -> f.phase().equals("ROUND_END"));
        s.once(() -> {
            f.holding.clear();
            f.check(f.number("redScore") == 1 && f.number("blueScore") == 1 && f.text(f.blue, "roundReason").equals("exploded"),
                    "A defuse completing exactly at fuse expiry beat the explosion");
            old[0] = f.map.matchGeneration();
            f.forceEnd();
            f.assertCleared();
            f.raw(f.red, old[0], 2, f.next(f.red), SndBomb.Input.HOLD);
            f.check(f.phase().equals("WAITING"), "Late bomb input restarted a terminated round");
            f.start();
        });
        s.await(f::playing);
        s.once(() -> {
            f.move(f.red, f.pickup);
            f.raw(f.red, old[0], 1, f.next(f.red), SndBomb.Input.PRESS);
            f.check(!f.flag(f.red, "bombCarrying") && f.number("redScore") == 0 && f.number("blueScore") == 0,
                    "Old match input mutated a fresh match");
            f.pickup(f.red);
            f.check(f.flag(f.red, "bombCarrying"), "Fresh input failed after rejecting the old match");
            f.move(f.red, f.a);
            f.begin(f.red);
            f.release(f.red);
            f.check(f.text(f.red, "action").equals("PLANT"), "Expected a release grace before force end");
            f.forceEnd();
            f.assertCleared();
        });
        s.run();
    }

    private interface Step { boolean tick(); }

    private static final class Script {
        final Fixture f;
        final List<Step> steps = new ArrayList<>();
        int index;
        Script(Fixture f) { this.f = f; }
        void once(Runnable action) { steps.add(() -> { action.run(); return true; }); }
        void await(BooleanSupplier condition) { steps.add(condition::getAsBoolean); }
        void delay(int ticks) {
            long[] until = {-1};
            steps.add(() -> { if (until[0] < 0) until[0] = f.now() + ticks; return f.now() >= until[0]; });
        }
        void run() {
            f.helper.onEachTick(() -> {
                if (f.closed) return;
                try {
                    f.check(f.helper.getTick() < 1410, "Bomb test exceeded its tick budget at step " + index);
                    if (f.now() % 4 == 0) List.copyOf(f.holding).forEach(p -> f.send(p, SndBomb.Input.HOLD));
                    while (index < steps.size() && steps.get(index).tick()) index++;
                    if (index == steps.size()) { f.cleanup(); f.helper.succeed(); }
                } catch (RuntimeException | Error failure) {
                    LogUtils.getLogger().error("S&D bomb test failed at step {} with red={} blue={}", index,
                            f.snapshot(f.red), f.snapshot(f.blue2), failure);
                    f.cleanup();
                    throw failure;
                }
            });
        }
    }

    private static final class Fixture {
        final GameTestHelper helper;
        final SndMap map;
        final RoomTerminationService termination;
        final ServerPlayer red, red2, red3, blue, blue2;
        final List<ServerPlayer> players;
        final BlockPos home, pickup, a, b;
        final Map<String, Integer> settings;
        final Map<UUID, Long> sequences = new HashMap<>();
        final Set<ServerPlayer> holding = new LinkedHashSet<>();
        final List<SndC4Entity> seenObjectives = new ArrayList<>();
        final List<Entity> extraEntities = new ArrayList<>();
        final Map<UUID, List<Packet<?>>> sentPackets = new HashMap<>();
        List<ServerPlayer> soundBroadcastPlayers;
        boolean closed;

        Fixture(GameTestHelper helper, int action, int plant, int defuse, int fuse) throws Exception {
            this.helper = helper;
            var level = helper.getLevel();
            check(level.getServer() instanceof GameTestServer, "Use an isolated GameTest server");
            home = helper.absolutePos(new BlockPos(0, 2, 0));
            pickup = home.offset(4, 0, 2);
            a = home.offset(3, 0, 7);
            b = home.offset(9, 0, 7);
            for (int x = -3; x <= 14; x++) for (int z = -3; z <= 14; z++) {
                level.setBlockAndUpdate(home.offset(x, 4, z), Blocks.SEA_LANTERN.defaultBlockState());
                if (x == -3 || x == 14 || z == -3 || z == 14)
                    for (int y = -1; y <= 4; y++) level.setBlockAndUpdate(home.offset(x, y, z), Blocks.STONE.defaultBlockState());
            }
            for (int x = -2; x <= 13; x++) for (int z = -2; z <= 13; z++) {
                var feet = home.offset(x, 0, z);
                level.setBlockAndUpdate(feet.below(), Blocks.STONE.defaultBlockState());
                for (int y = 0; y <= 3; y++) level.setBlockAndUpdate(feet.above(y), Blocks.AIR.defaultBlockState());
            }
            map = new SndMap(level, "snd-bomb-" + UUID.randomUUID().toString().substring(0, 8),
                    new AreaData(home.offset(-2, -1, -2), home.offset(13, 3, 13)));
            // Keep mobs from the copied world from occupying the single spawn used by each team.
            level.getEntitiesOfClass(Mob.class, map.getMapArea().getBlockInclusiveAABB()).forEach(Entity::discard);
            map.replaceDeployment(new SndDeployment(List.of(point(home.offset(1, 0, 2))), List.of(point(home.offset(11, 0, 2))),
                    Optional.of(point(pickup)), Optional.of(new AreaData(a.offset(-1, 0, -1), a.offset(1, 2, 1))),
                    Optional.of(new AreaData(b.offset(-1, 0, -1), b.offset(1, 2, 1))), Optional.of(point(home.offset(6, 0, 11)))));
            FPSMCore.getInstance().registerMap(map.getGameType(), map);
            termination = RoomTerminationService.get(level.getServer());
            red = player("bomb-red");
            red2 = player("bomb-red2");
            red3 = player("bomb-red3");
            blue = player("bomb-blue");
            blue2 = player("bomb-blue2");
            players = List.of(red, red2, red3, blue, blue2);
            for (var player : players) {
                online(player, true);
                level.addNewPlayer(player);
                var data = BackpackConfigRepository.loadOrCreatePlayer(player.getUUID().toString(), ConfigPath.SERVERBACKPACK.getPath(player.server));
                var bag = new BackpackConfig.Backpack("bomb test");
                bag.setItem_MAP("primary", BackpackConfig.itemDataP2);
                data.getBackpacks_MAP().put(1, bag);
                data.setSelectedBackpack(1);
            }
            BackpackConfigRepository.save();
            settings = Map.of("WARMUP", 1, "ACTION", action, "PLANT", plant, "DEFUSE", defuse,
                    "FUSE", fuse, "WINS", 6);
            for (var player : players) join(player, player == blue || player == blue2 ? "blue" : "red");
            check(map.deployment().problems(map).isEmpty(), "Bomb fixture must be playable");
        }

        SpawnPointData point(BlockPos pos) { return new SpawnPointData(helper.getLevel().dimension(), pos, 0, 0); }
        ServerPlayer player(String name) {
            var packets = new ArrayList<Packet<?>>();
            var player = SndRoomGameTests.player(helper, name, packets);
            sentPackets.put(player.getUUID(), packets);
            return player;
        }
        long now() { return helper.getLevel().getServer().overworld().getGameTime(); }
        void check(boolean value, String reason) { helper.assertTrue(value, reason); }
        void checkDefuseSounds(ServerPlayer viewer, int expected) {
            var sounds = sentPackets.get(viewer.getUUID()).stream()
                    .filter(ClientboundSoundPacket.class::isInstance).map(ClientboundSoundPacket.class::cast)
                    .filter(packet -> packet.getSound().value().getLocation().toString().equals("codpattern_snd:c4.defuse_start"))
                    .toList();
            check(sounds.size() == expected, "Expected " + expected + " defuse sounds for " + viewer.getScoreboardName()
                    + ", received " + sounds.size());
            Vec3 bomb = Vec3.atBottomCenterOf(a);
            for (var sound : sounds) {
                check(sound.getX() == bomb.x && sound.getY() == bomb.y && sound.getZ() == bomb.z
                                && sound.getVolume() == .8F && sound.getSound().value().getRange(sound.getVolume()) == 25F,
                        "Defuse sound must originate at the planted C4 at 80% volume with a 25-block range");
            }
        }
        void checkPlantAlerts(int expectedPerDefender) {
            for (var viewer : players) {
                var alerts = sentPackets.get(viewer.getUUID()).stream()
                        .filter(ClientboundSoundEntityPacket.class::isInstance).map(ClientboundSoundEntityPacket.class::cast)
                        .filter(sound -> sound.getSound().value().getLocation().toString().equals("codpattern_snd:c4.plant_alert"))
                        .toList();
                int expected = viewer == blue || viewer == blue2 ? expectedPerDefender : 0;
                check(alerts.size() == expected, "Expected " + expected + " plant alerts for " + viewer.getScoreboardName()
                        + ", received " + alerts.size());
                check(alerts.stream().allMatch(sound -> sound.getId() == viewer.getCamera().getId()),
                        "Plant alert did not play at the recipient's camera");
            }
        }
        ModeRuntimeStateSnapshot snapshot(ServerPlayer viewer) { return map.roomHandle().runtimeStatePort().orElseThrow().runtimeStateSnapshot(viewer); }
        String text(ServerPlayer viewer, String key) { var value = snapshot(viewer).playerValues().get(key); return value == null ? "" : value.value(); }
        String lastRuntimePrompt(ServerPlayer viewer) {
            var reference = (ClientboundCustomPayloadPacket) ModNetworkChannel.channel().toVanillaPacket(
                    new ModeRuntimeStatePacket(snapshot(viewer)), NetworkDirection.PLAY_TO_CLIENT);
            var encoded = reference.getData();
            int discriminator;
            try { discriminator = encoded.readVarInt(); }
            finally { encoded.release(); }
            String result = "missing";
            for (var packet : sentPackets.get(viewer.getUUID())) {
                if (!(packet instanceof ClientboundCustomPayloadPacket payload)
                        || !payload.getIdentifier().equals(reference.getIdentifier())) continue;
                var data = payload.getData();
                try {
                    if (data.readVarInt() != discriminator) continue;
                    check(data.readUtf().equals(map.roomId().encode()), "Prompt packet belongs to another room");
                    data.readUtf(); // phase
                    data.readVarInt(); // remaining ticks
                    for (int metrics = data.readVarInt(); metrics > 0; metrics--) {
                        data.readUtf(); data.readUtf(); data.readVarInt(); data.readEnum(MetricDisplay.class);
                    }
                    for (int values = data.readVarInt(); values > 0; values--) {
                        String key = data.readUtf();
                        var value = ModePlayerValue.read(data);
                        if (key.equals("bombPrompt")) result = value.value();
                    }
                } finally { data.release(); }
            }
            return result;
        }
        boolean flag(ServerPlayer viewer, String key) { return text(viewer, key).equals("true"); }
        int number(ServerPlayer viewer, String key) { var text = text(viewer, key); return text.isEmpty() ? 0 : Integer.parseInt(text); }
        int number(String key) { return number(red, key); }
        String phase() { return snapshot(red).phaseKey(); }
        boolean playing() { return phase().equals("PLAYING"); }
        void checkBombCamera(ServerPlayer viewer) {
            var state = map.spectatorState(viewer).orElseThrow();
            check(playing() && state.stage() == Stage.BOMB && state.targetId() == -1 && viewer.isSpectator()
                            && viewer.getCamera() == viewer, "Expected locked bomb view with no player target");
            Vec3 target = assertObjectiveEntity().position().add(0, .35, 0);
            Vec3 eye = viewer.getEyePosition();
            check(target.subtract(eye).length() > .4 && viewer.getLookAngle().dot(target.subtract(eye).normalize()) > .96
                            && helper.getLevel().clip(new ClipContext(eye, target, ClipContext.Block.COLLIDER,
                            ClipContext.Fluid.NONE, viewer)).getType() == HitResult.Type.MISS,
                    "Bomb camera is inside the device or looking away/through a wall: eye=" + eye + ", C4=" + target);
        }
        void move(ServerPlayer player, BlockPos feet) {
            move(player, Vec3.atBottomCenterOf(feet));
        }
        void move(ServerPlayer player, Vec3 feet) {
            player.teleportTo(helper.getLevel(), feet.x, feet.y, feet.z, 0, 0);
            player.setDeltaMovement(Vec3.ZERO);
        }
        void defuseAt(Vec3 offset, boolean allowed, String reason) {
            cancel(blue);
            move(blue, Vec3.atBottomCenterOf(a).add(offset));
            check(text(blue, "bombPrompt").equals(allowed ? "defuse" : "none"), "Wrong defuse prompt at " + reason);
            begin(blue);
            check(text(blue, "action").equals(allowed ? "DEFUSE" : "NONE"), "Wrong defuse eligibility at " + reason);
            send(blue, SndBomb.Input.HOLD);
            check(text(blue, "action").equals(allowed ? "DEFUSE" : "NONE"), "Wrong continuing defuse eligibility at " + reason);
            cancel(blue);
        }
        void lockedMovement(ServerPlayer actor, Vec3 origin, String reason) {
            actor.move(MoverType.SELF, new Vec3(.3, .2, .3));
            check(actor.position().distanceToSqr(origin) < 1.0E-8, "Physical self movement escaped lock " + reason);
            actor.move(MoverType.PLAYER, new Vec3(.3, .2, .3));
            check(actor.position().distanceToSqr(origin) < 1.0E-8, "Physical player movement escaped lock " + reason);
            actor.connection.resetPosition();
            actor.connection.handleMovePlayer(new ServerboundMovePlayerPacket.PosRot(origin.x + .3, origin.y + .2,
                    origin.z + .3, 75, 20, false));
            check(actor.position().distanceToSqr(origin) < 1.0E-8, "Movement packet escaped lock " + reason);
            check(Math.abs(actor.getYRot() - 75) < .001 && Math.abs(actor.getXRot() - 20) < .001,
                    "Movement lock also blocked looking " + reason);
        }
        void floatingTick(ServerPlayer actor, Field floating, Field airborneTicks, String action) {
            try {
                floating.setBoolean(actor.connection, true);
                actor.connection.tick();
                check(!floating.getBoolean(actor.connection) && airborneTicks.getInt(actor.connection) == 0,
                        action + " retained vanilla's floating kick state");
                check(sentPackets.get(actor.getUUID()).stream().noneMatch(ClientboundDisconnectPacket.class::isInstance),
                        action + " disconnected its stationary operator");
            } catch (IllegalAccessException failure) { throw new IllegalStateException(failure); }
        }
        void join(ServerPlayer p, String team) { check(ModeRoomInteractionService.joinRoom(p, map.roomId().encode(), team).success(), "Join failed for " + p.getScoreboardName()); }
        void leave(ServerPlayer p) { holding.remove(p); check(ModeRoomInteractionService.leaveRoom(p).success(), "Leave failed for " + p.getScoreboardName()); }
        void start() {
            holding.clear();
            for (var player : players) if (map.checkGameHasPlayer(player))
                check(map.roomHandle().readyPort().orElseThrow().setPlayerReady(player, true), "Ready failed");
            SndTestRules.withSettings(settings, () -> {
                SndTestRules.unanimousStart(map, players);
                check(phase().equals("COUNTDOWN"), "Unanimous fixture vote failed to start the countdown");
            });
        }
        long next(ServerPlayer player) { return sequences.merge(player.getUUID(), 1L, Long::sum); }
        void raw(ServerPlayer player, UUID generation, int round, long sequence, SndBomb.Input action) {
            map.bombInput(player, generation, round, sequence, action);
        }
        long send(ServerPlayer player, SndBomb.Input action) {
            long sequence = next(player);
            raw(player, map.matchGeneration(), map.currentRound(), sequence, action);
            return sequence;
        }
        void pickup(ServerPlayer player) {
            send(player, SndBomb.Input.PRESS);
            send(player, SndBomb.Input.RELEASE);
            assertObjectiveEntity();
        }
        long begin(ServerPlayer player) { long sequence = send(player, SndBomb.Input.PRESS); holding.add(player); return sequence; }
        void release(ServerPlayer player) { holding.remove(player); send(player, SndBomb.Input.RELEASE); }
        void cancel(ServerPlayer player) { holding.remove(player); send(player, SndBomb.Input.CANCEL); }
        void kill(ServerPlayer player) {
            player.setHealth(0);
            var death = new LivingDeathEvent(player, player.damageSources().playerAttack(player == blue || player == blue2 ? red : blue));
            MinecraftForge.EVENT_BUS.post(death);
            check(death.isCanceled() && player.isSpectator() && player.getHealth() == player.getMaxHealth(), "Death did not use the normal room route");
        }
        void privateBeforePlant() {
            var hidden = snapshot(blue).playerValues();
            check(!hidden.containsKey("bombX") && !hidden.containsKey("bombY") && !hidden.containsKey("bombZ")
                            && !hidden.containsKey("bombCarrierName") && !hidden.containsKey("bombCarrierEntityId"), "Defender snapshot leaked an unplanted bomb position or identity");
            assertObjectiveEntity();
        }
        void bombAt(BlockPos expected) {
            var state = snapshot(red).playerValues();
            check(text(red, "bombState").equals("GROUND"), "Expected one ground bomb, got " + text(red, "bombState"));
            var actual = new Vec3(Double.parseDouble(state.get("bombX").value()), Double.parseDouble(state.get("bombY").value()),
                    Double.parseDouble(state.get("bombZ").value()));
            check(actual.distanceToSqr(Vec3.atBottomCenterOf(expected)) < 1, "Wrong ground bomb point: " + actual + " expected " + expected);
            assertObjectiveEntity();
        }
        SndC4Entity assertObjectiveEntity() {
            var entities = helper.getLevel().getEntitiesOfClass(SndC4Entity.class, map.getMapArea().getBlockInclusiveAABB());
            String state = text(red, "bombState");
            boolean visible = state.equals("GROUND") || state.equals("PLANTED");
            check(entities.size() == (visible ? 1 : 0), "Wrong C4 entity count for " + state + ": " + entities.size());
            if (!visible) return null;
            var entity = entities.get(0);
            if (!seenObjectives.contains(entity)) seenObjectives.add(entity);
            check(entity.roomKey().equals(map.roomId().encode()) && entity.generation().equals(map.matchGeneration())
                            && entity.round() == map.currentRound() && entity.planted() == state.equals("PLANTED"),
                    "C4 entity identity does not match the current room, match, round and state");
            check(!entity.shouldBeSaved() && !entity.isPickable() && !entity.canChangeDimensions(),
                    "C4 scene entity can escape the room lifecycle");
            for (var viewer : players) check(!entity.broadcastToPlayer(viewer), "C4 entity tracking leaked a private world position");
            var values = snapshot(red).playerValues();
            var point = new Vec3(Double.parseDouble(values.get("bombX").value()), Double.parseDouble(values.get("bombY").value()),
                    Double.parseDouble(values.get("bombZ").value()));
            check(entity.position().distanceToSqr(point) < .0001, "C4 entity and authoritative snapshot positions differ");
            return entity;
        }
        List<ItemStack> inventory(ServerPlayer player) {
            var result = new ArrayList<ItemStack>();
            for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) result.add(player.getInventory().getItem(slot).copy());
            return result;
        }
        void unchangedInventory(ServerPlayer player, List<ItemStack> expected) {
            for (int slot = 0; slot < expected.size(); slot++) check(ItemStack.matches(expected.get(slot), player.getInventory().getItem(slot)),
                    "Objective projection changed backpack slot " + slot + " for " + player.getScoreboardName());
        }
        void assertCleared() {
            for (var p : players) check(text(p, "bombState").equals("INACTIVE") && text(p, "action").equals("NONE")
                            && !snapshot(p).playerValues().containsKey("bombX"), "Terminated objective survived its room phase");
            assertObjectiveEntity();
            for (var entity : seenObjectives) check(entity.isRemoved(), "A previous round's C4 scene entity survived cleanup");
        }
        void unchangedSite() {
            for (var pos : List.of(a, b)) check(helper.getLevel().getBlockState(pos.below()).is(Blocks.STONE)
                            && helper.getLevel().getBlockState(pos).isAir(), "Bomb explosion changed arena blocks");
        }
        void actionLockedButDamageable(ServerPlayer player) {
            var operator = IGunOperator.fromLivingEntity(player);
            var holder = operator.getDataHolder();
            var previous = holder.currentGunItem;
            try {
                holder.currentGunItem = null;
                check(operator.shoot(() -> 0f, () -> 0f, 0L) == ShootResult.FORGE_EVENT_CANCEL, "Objective operator could fire a gun");
            } finally { holder.currentGunItem = previous; }
            var foe = player == blue || player == blue2 ? red2 : blue;
            var hurt = new LivingHurtEvent(player, player.damageSources().playerAttack(foe), 1);
            MinecraftForge.EVENT_BUS.post(hurt);
            check(!hurt.isCanceled(), "Objective operation incorrectly made its actor invulnerable");
            var old = player.getOffhandItem().copy();
            var eggs = new ItemStack(Items.EGG, 2);
            try {
                player.setItemInHand(InteractionHand.OFF_HAND, eggs);
                var before = helper.getLevel().getEntitiesOfClass(ThrownEgg.class, player.getBoundingBox().inflate(5)).size();
                var use = player.gameMode.useItem(player, helper.getLevel(), eggs, InteractionHand.OFF_HAND);
                check(eggs.getCount() == 2 && !use.consumesAction()
                                && helper.getLevel().getEntitiesOfClass(ThrownEgg.class, player.getBoundingBox().inflate(5)).size() == before,
                        "Objective operator consumed/threw an item");
            } finally { player.setItemInHand(InteractionHand.OFF_HAND, old); }
        }
        void forceEnd() {
            holding.clear();
            var result = termination.forceEnd(helper.getLevel().getServer().createCommandSourceStack(), map.roomId(), termination.generation(map.roomId()));
            check(result.outcome() == ForceEndCoordinator.Outcome.COMPLETED, "Force end did not finish: " + result);
        }
        void cleanup() {
            if (closed) return;
            closed = true;
            if (soundBroadcastPlayers != null) soundBroadcastPlayers.removeAll(List.of(red2, red3));
            try { forceEnd(); } catch (RuntimeException error) { LogUtils.getLogger().warn("Bomb test cleanup termination failed", error); }
            extraEntities.forEach(Entity::discard);
            for (var player : players) {
                try { if (map.checkGameHasPlayer(player)) map.leave(player); } catch (RuntimeException ignored) { }
                try { online(player, false); } catch (Exception error) { throw new IllegalStateException(error); }
                player.serverLevel().removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
            }
            FPSMCore.getInstance().unregisterMap(map);
            map.getMapTeams().retireCreatedScoreboardTeams();
        }
    }

    @SuppressWarnings("unchecked")
    private static void online(ServerPlayer player, boolean present) throws IllegalAccessException {
        for (var field : net.minecraft.server.players.PlayerList.class.getDeclaredFields()) {
            if (Map.class.isAssignableFrom(field.getType()) && field.getGenericType().getTypeName().contains("UUID")
                    && field.getGenericType().getTypeName().contains("ServerPlayer")) {
                field.setAccessible(true);
                var online = (Map<UUID, ServerPlayer>) field.get(player.server.getPlayerList());
                if (present) online.put(player.getUUID(), player); else online.remove(player.getUUID());
                return;
            }
        }
        throw new IllegalStateException("Online player lookup missing");
    }
}
