package com.cdp.codpattern.snd.gametest;

import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.app.match.runtime.termination.ForceEndCoordinator;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.app.match.service.ModeRoomInteractionService;
import com.cdp.codpattern.app.refit.service.AttachmentPresetRequestService;
import com.cdp.codpattern.compat.tacz.TaczGatewayProvider;
import com.cdp.codpattern.config.backpack.BackpackConfig;
import com.cdp.codpattern.config.backpack.BackpackConfigRepository;
import com.cdp.codpattern.config.path.ConfigPath;
import com.cdp.codpattern.core.refit.AttachmentEditSessionManager;
import com.cdp.codpattern.fpsmatch.room.PlayerInfo;
import com.cdp.codpattern.snd.SndMatchRules;
import com.cdp.codpattern.snd.room.SndMap;
import com.cdp.codpattern.snd.storage.SndDeployment;
import com.mojang.logging.LogUtils;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import com.phasetranscrystal.fpsmatch.core.map.SpawnSafetyValidator;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.entity.ShootResult;
import com.tacz.guns.api.event.common.GunFireEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.projectile.ThrownEgg;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.fml.LogicalSide;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Real server ticks and the core event route; no reflection into the room's phase or clock. */
@GameTestHolder("codpattern_snd")
@PrefixGameTestTemplate(false)
public final class SndLifecycleGameTests {
    private static final String FIRST_PRIMARY = "tacz:hk_g3";
    private static final String SECOND_PRIMARY = "tacz:ak47";

    private SndLifecycleGameTests() { }

    @GameTest(template = "empty", batch = "snd_two_way_damage", timeoutTicks = 650)
    public static void liveOpponentsCanDamageEachOtherBeforeAndAfterSpectating(GameTestHelper helper) throws Exception {
        var run = new Run(helper);
        var server = helper.getLevel().getServer();
        boolean originalPvp = server.isPvpAllowed();
        try {
            server.setPvpAllowed(true); // Vanilla's isolated GameTestServer does not initialize the dedicated PVP option.
            run.red.setInvulnerable(true);
            run.late.setGameMode(GameType.ADVENTURE);
            run.late.getAbilities().invulnerable = true;
            run.startPvpMatch();
            int[] stage = {0};
            long[] firstHits = {0};
            float[] initialLoss = new float[3];
            helper.onEachTick(() -> {
                if (run.closed) return;
                try {
                    if (stage[0] == 0 && run.phase().equals("PLAYING")) {
                        initialLoss[0] = hit(run.red, run.blue);
                        initialLoss[1] = hit(run.blue, run.red);
                        initialLoss[2] = hit(run.red, run.late);
                        firstHits[0] = helper.getTick();
                        stage[0]++;
                    } else if (stage[0] == 1 && helper.getTick() - firstHits[0] >= 22) {
                        // A rejected friendly hit must not consume the victim's next enemy hit.
                        float friendly = hit(run.late, run.blue);
                        float followup = hit(run.red, run.blue);
                        helper.assertTrue(initialLoss[0] > 0 && initialLoss[1] > 0 && initialLoss[2] > 0
                                        && friendly == 0 && followup > 0,
                                "Actual HP lost red→blue=" + initialLoss[0] + ", blue→red=" + initialLoss[1]
                                        + ", red→ability-protected blue=" + initialLoss[2] + ", friendly=" + friendly
                                        + ", red→blue immediately after friendly=" + followup);
                        run.kill(run.red);
                        helper.assertTrue(run.red.isSpectator(), "Eliminated participant did not enter spectator mode");
                        stage[0]++;
                    } else if (stage[0] == 2 && run.integer("round") == 2 && run.phase().equals("PLAYING")) {
                        helper.assertTrue(!run.red.isSpectator() && hit(run.red, run.blue) > 0 && hit(run.blue, run.red) > 0,
                                "Returning from spectator must restore two-way combat");
                        run.leave(run.red);
                        run.leave(run.late);
                        helper.assertTrue(run.red.isInvulnerable() && run.late.getAbilities().invulnerable,
                                "Room exit must restore each player's original protection");
                        run.cleanup();
                        server.setPvpAllowed(originalPvp);
                        helper.succeed();
                    }
                    helper.assertTrue(helper.getTick() < 640, "Damage fixture stalled at stage " + stage[0]);
                } catch (RuntimeException | Error failure) {
                    try { run.cleanup(); } finally { server.setPvpAllowed(originalPvp); }
                    throw failure;
                }
            });
        } catch (RuntimeException | Error failure) {
            try { run.cleanup(); } finally { server.setPvpAllowed(originalPvp); }
            throw failure;
        }
    }

    private static float hit(ServerPlayer attacker, ServerPlayer victim) {
        float before = victim.getHealth();
        victim.hurt(victim.damageSources().playerAttack(attacker), 3.0F);
        return before - victim.getHealth();
    }

    @GameTest(template = "empty", batch = "snd_combat_regen", timeoutTicks = 1030)
    public static void combatRegenFollowsDamageAndRoundLives(GameTestHelper helper) throws Exception {
        var run = new Run(helper);
        var server = helper.getLevel().getServer();
        boolean originalPvp = server.isPvpAllowed();
        var check = new CombatRegenCheck(run);
        try {
            server.setPvpAllowed(true);
            run.startPvpMatch();
            helper.onEachTick(() -> {
                if (run.closed) return;
                try {
                    helper.assertTrue(helper.getTick() < 1020, "Combat regeneration test stalled in " + run.phase());
                    if (check.tick()) {
                        run.cleanup();
                        server.setPvpAllowed(originalPvp);
                        helper.succeed();
                    }
                } catch (RuntimeException | Error failure) {
                    try { run.cleanup(); } finally { server.setPvpAllowed(originalPvp); }
                    throw failure;
                }
            });
        } catch (RuntimeException | Error failure) {
            try { run.cleanup(); } finally { server.setPvpAllowed(originalPvp); }
            throw failure;
        }
    }

    private static final class CombatRegenCheck {
        final Run run;
        long firstHitTick = -1, lastHitTick, secondRoundStart = -1;
        float afterHit;

        CombatRegenCheck(Run run) { this.run = run; }

        void woundBlue(long tick) {
            run.helper.assertTrue(hit(run.red, run.blue) > 0, "Expected an actual enemy hit");
            afterHit = run.blue.getHealth();
            lastHitTick = tick;
        }

        boolean tick() {
            if (!run.phase().equals("PLAYING")) return false;
            long tick = run.helper.getTick();
            if (run.integer("round") == 2) {
                if (secondRoundStart < 0) {
                    secondRoundStart = tick;
                    run.helper.assertTrue(run.red.getHealth() == run.red.getMaxHealth(), "New life must start at full HP");
                    // Expose a stale timer without posting a fresh hit in this life.
                    run.red.setHealth(10);
                }
                run.helper.assertTrue(run.red.getHealth() == 10, "A previous round's damage triggered healing");
                return tick - secondRoundStart >= 120;
            }
            if (firstHitTick < 0) {
                firstHitTick = tick;
                woundBlue(tick);
            }
            long elapsed = tick - firstHitTick;
            long healingTicks = Math.max(0, tick - lastHitTick - 119);
            float expected = Math.min(run.blue.getMaxHealth(), afterHit + healingTicks * 0.25F);
            run.helper.assertTrue(run.blue.getHealth() == expected,
                    "HP at " + (tick - lastHitTick) + " ticks since damage: expected " + expected + ", got " + run.blue.getHealth());
            if (elapsed == 110) {
                run.helper.assertTrue(hit(run.late, run.blue) == 0, "A blocked friendly hit must leave HP unchanged");
                run.helper.assertTrue(hit(run.red, run.late) > 0, "Expected damage before elimination");
                run.kill(run.late);
                run.late.setHealth(10);
            }
            if (elapsed >= 110) run.helper.assertTrue(run.late.getHealth() == 10, "An eliminated player regenerated HP");
            if (elapsed == 124) woundBlue(tick); // Interrupt healing after it has already started.
            if (elapsed == 274) {
                run.helper.assertTrue(run.blue.getHealth() == run.blue.getMaxHealth(), "Expected full recovery");
                run.helper.assertTrue(hit(run.blue, run.red) > 0, "Expected a pending timer on the surviving player");
                run.kill(run.blue);
            }
            return false;
        }
    }

    @GameTest(template = "empty", batch = "snd_solo_start_vote", timeoutTicks = 840)
    public static void startVotesRequireConsentAndAllowSoloRounds(GameTestHelper helper) throws Exception {
        var run = new Run(helper);
        var check = new StartVoteCheck(run);
        try {
            run.prepareBackpacks();
            // Separate the other fixture players from the origin used for admission/recovery.
            for (int i = 1; i < run.players.size(); i++) {
                var spot = run.home.offset(0, 0, i);
                run.players.get(i).moveTo(spot.getX() + .5, spot.getY(), spot.getZ() + .5);
            }
            run.join(run.red, "red");
            run.join(run.blue, "red");
            run.ready(run.red, true);
            run.ready(run.blue, true);
            helper.onEachTick(check::tick);
        } catch (RuntimeException | Error failure) {
            run.cleanup();
            throw failure;
        }
    }

    private static final class StartVoteCheck {
        final Run run;
        int stage;
        long timeoutVote, deadline;
        Vec3 countdownPosition;
        StartVoteCheck(Run run) { this.run = run; }
        void require(boolean condition, String message) { run.helper.assertTrue(condition, message); }
        long now() { return run.helper.getLevel().getServer().overworld().getGameTime(); }
        long openVote() {
            ModeRoomInteractionService.initiateStartVote(run.red);
            require(run.phase().equals("START_VOTE"), "Room's normal start request did not open the vote");
            return run.map.activeStartVoteId().orElseThrow();
        }
        void tick() {
            if (run.closed) return;
            try {
                switch (stage) {
                    case 0 -> {
                        if (run.helper.getTick() < 12) return;
                        run.map.startGame();
                        require(run.phase().equals("WAITING") && run.text("canStartVote").equals("true"),
                                "All-ready teammates must still wait for an explicit vote");
                        long rejected = openVote();
                        UUID generation = run.termination.generation(run.map.roomId());
                        ModeRoomInteractionService.submitVoteResponse(run.red, rejected, true);
                        ModeRoomInteractionService.submitVoteResponse(run.red, rejected, true);
                        require(run.phase().equals("START_VOTE"), "One voter counted twice");
                        ModeRoomInteractionService.submitVoteResponse(run.blue, rejected, false);
                        require(run.phase().equals("WAITING"), "A veto must end the vote");

                        long cancelled = openVote();
                        ModeRoomInteractionService.submitVoteResponse(run.red, rejected, true);
                        require(run.map.activeStartVoteId().orElseThrow() == cancelled
                                        && generation.equals(run.termination.generation(run.map.roomId())),
                                "A late answer from the vetoed vote must not affect the same-generation revote");
                        run.ready(run.blue, false);
                        require(run.phase().equals("WAITING") && run.text("canStartVote").equals("false"),
                                "Withdrawing readiness must invalidate the vote");
                        ModeRoomInteractionService.submitVoteResponse(run.red, cancelled, true);
                        run.ready(run.blue, true);
                        long interrupted = openVote();
                        ModeRoomInteractionService.submitVoteResponse(run.red, interrupted, true);
                        run.leave(run.blue);
                        require(run.phase().equals("WAITING"), "Departure must invalidate the existing electorate");

                        timeoutVote = openVote();
                        deadline = now() + 300;
                        stage++;
                    }
                    case 1 -> {
                        if (run.phase().equals("START_VOTE")) {
                            require(now() <= deadline, "The vote never timed out");
                            return;
                        }
                        require(run.phase().equals("WAITING") && now() >= deadline - 1, "Vote ended before its 15-second deadline");
                        long solo = openVote();
                        ModeRoomInteractionService.submitVoteResponse(run.red, timeoutVote, true);
                        require(run.map.activeStartVoteId().orElseThrow() == solo, "An expired answer affected the new solo vote");
                        Vec3 origin = run.red.position();
                        SndTestRules.withSettings(Map.of("ACTION", 2),
                                () -> ModeRoomInteractionService.submitVoteResponse(run.red, solo, true));
                        require(run.phase().equals("COUNTDOWN") && run.integer("round") == 0
                                && run.snapshot(run.red).remainingTimeTicks() == 100, "The accepted solo vote skipped the five-second countdown");
                        require(run.map.activeStartVoteId().isEmpty(), "A passed vote must close");
                        run.map.startGame();
                        ModeRoomInteractionService.submitVoteResponse(run.red, solo, true);
                        require(run.snapshot(run.red).remainingTimeTicks() == 100 && run.map.activeStartVoteId().isEmpty(),
                                "Replaying the accepted vote or legacy start must not deploy again");
                        require(run.red.position().equals(origin), "Passing the vote moved the player before deployment");
                        Vec3 step = new Vec3(.5, 0, 0);
                        countdownPosition = origin.add(step);
                        run.red.move(MoverType.SELF, step);
                        deadline = now() + 100;
                        stage++;
                    }
                    case 2 -> {
                        if (run.phase().equals("COUNTDOWN")) {
                            require(now() <= deadline && run.red.position().distanceToSqr(countdownPosition) < 1.0E-8
                                    && run.red.getInventory().getItem(0).isEmpty(), "Countdown blocked movement, pulled the voter back or issued a kit early");
                            return;
                        }
                        require(run.phase().equals("WARMUP") && now() >= deadline && run.red.blockPosition().equals(run.attack),
                                "The solo attacker must deploy only when countdown ends");
                        require(run.red.getInventory().getItem(0).isEmpty(), "Warmup issued the kit early");
                        stage++;
                    }
                    case 3 -> {
                        if (run.phase().equals("WARMUP")) return;
                        var state = run.snapshot(run.red);
                        require(state.phaseKey().equals("PLAYING") && run.hasPrimary(FIRST_PRIMARY)
                                && run.integer("redAlive") == 1 && run.integer("blueAlive") == 0, "Solo player could not enter combat");
                        deadline = state.revision() + state.remainingTimeTicks();
                        stage++;
                    }
                    case 4 -> {
                        if (run.phase().equals("PLAYING")) {
                            require(now() <= deadline, "The solo action timer did not expire");
                            return;
                        }
                        if (run.phase().equals("ROUND_RESOLVED")) {
                            require(now() >= deadline && now() + run.snapshot(run.red).remainingTimeTicks() == deadline + 40
                                            && run.text("roundWinner").isEmpty() && run.text("roundReason").isEmpty(),
                                    "The timeout result must stay hidden for forty ticks");
                            return;
                        }
                        require(now() >= deadline + 40 && run.phase().equals("ROUND_END") && run.text("roundReason").equals("timeout"),
                                "An empty defender team must not end the round before the action timer");
                        run.cleanup();
                        run.helper.succeed();
                    }
                    default -> throw new AssertionError(stage);
                }
            } catch (RuntimeException | Error failure) {
                run.cleanup();
                throw failure;
            }
        }
    }

    // The separate batch avoids another test's deliberate global map-data reload.
    @GameTest(template = "empty", batch = "snd_lifecycle", timeoutTicks = 2770)
    public static void sixWinsSwapSidesAndRestoreBeforeReopening(GameTestHelper helper) throws Exception {
        var run = new Run(helper);
        try {
            run.prepare();
            helper.onEachTick(run::tick);
        } catch (RuntimeException | Error failure) {
            run.cleanup();
            throw failure;
        }
    }

    @GameTest(template = "empty", batch = "snd_warmup", timeoutTicks = 1320)
    public static void firstPreparationLastsFifteenSecondsAndLocksUntilCombat(GameTestHelper helper) throws Exception {
        var check = new WarmupCheck(new Run(helper));
        try {
            check.begin();
            helper.onEachTick(check::tick);
        } catch (RuntimeException | Error failure) {
            check.run.cleanup();
            throw failure;
        }
    }

    /** Exercise the normal 15s / 5s clocks rather than shortening them through test settings. */
    private static final class WarmupCheck {
        final Run run;
        final GameTestHelper helper;
        int stage;
        long votePassedAt, deadline;
        Vec3 freePosition;

        WarmupCheck(Run run) { this.run = run; helper = run.helper; }

        void begin() {
            var rules = SndMatchRules.current();
            helper.assertTrue(rules.firstWarmupTicks() == 300 && rules.warmupTicks() == 100,
                    "Default preparation must be 15 seconds initially and 5 seconds thereafter");
            run.prepareBackpacks();
            run.red.getInventory().setItem(8, new ItemStack(Items.GOLD_INGOT));
            run.join(run.red, "red");
            run.join(run.blue, "blue");
            run.ready(run.red, true);
            run.ready(run.blue, true);
            helper.assertTrue(run.phase().equals("WAITING"), "Readiness alone must not start a match");
            SndTestRules.unanimousStart(run.map, run.players);
            votePassedAt = now();
            helper.assertTrue(run.phase().equals("COUNTDOWN") && run.snapshot(run.red).remainingTimeTicks() == 100,
                    "The vote must open a five-second deployment countdown before teleport");
            combatActions(true);
        }

        long now() { return helper.getLevel().getServer().overworld().getGameTime(); }

        void tick() {
            if (run.closed) return;
            try {
                helper.assertTrue(helper.getTick() < 1310, "Preparation check timed out in stage " + stage);
                switch (stage) {
                    case 0 -> {
                        if (run.phase().equals("COUNTDOWN")) return;
                        preparation(300);
                        helper.assertTrue(deadline == votePassedAt + 400,
                                "First preparation must end exactly 400 ticks after the vote");
                        run.selectBag(run.red, 2);
                        helper.assertTrue(run.red.getInventory().getItem(8).is(Items.GOLD_INGOT)
                                        && run.red.getInventory().getItem(0).isEmpty(),
                                "Preparation selection must not issue combat equipment early");
                        disturbPosition();
                        stage = 1;
                    }
                    case 1 -> {
                        anchored();
                        stage = 2;
                    }
                    case 2 -> {
                        if (run.phase().equals("WARMUP")) {
                            helper.assertTrue(now() <= deadline, "Expired preparation was not advanced by the room tick");
                            return;
                        }
                        helper.assertTrue(run.phase().equals("PLAYING") && now() >= deadline
                                        && now() <= deadline + 1,
                                "Combat must open as soon as the fifteen-second preparation ends");
                        helper.assertTrue(run.hasPrimary(SECOND_PRIMARY),
                                "The backpack selected during preparation must be issued in this round");
                        helper.assertTrue(!run.map.isPreparing() && run.red.getAttributeValue(Attributes.MOVEMENT_SPEED) > 0,
                                "Combat must release preparation restrictions");
                        combatActions(false);
                        freePosition = run.red.position().add(1, 0, 0);
                        run.red.moveTo(freePosition.x, freePosition.y, freePosition.z);
                        stage = 3;
                    }
                    case 3 -> {
                        unanchored(run.red);
                        run.kill(run.blue);
                        stage = 4;
                    }
                    case 4 -> {
                        if (!run.phase().equals("WARMUP")) return;
                        helper.assertTrue(run.integer("round") == 2, "Expected the second round");
                        preparation(100);
                        run.selectBag(run.red, 1);
                        helper.assertTrue(run.hasPrimary(SECOND_PRIMARY),
                                "Later preparation must also wait until combat before issuing the new backpack");
                        disturbPosition();
                        stage = 5;
                    }
                    case 5 -> {
                        anchored();
                        stage = 6;
                    }
                    case 6 -> {
                        if (run.phase().equals("WARMUP")) return;
                        helper.assertTrue(run.phase().equals("PLAYING") && now() >= deadline,
                                "Later preparation ended before five full server seconds");
                        helper.assertTrue(run.hasPrimary(FIRST_PRIMARY),
                                "Second-round preparation selection was deferred to the wrong round");
                        var result = run.termination.forceEnd(helper.getLevel().getServer().createCommandSourceStack(),
                                run.map.roomId(), run.termination.generation(run.map.roomId()));
                        helper.assertTrue(result.outcome() == ForceEndCoordinator.Outcome.COMPLETED, "Force end failed");
                        run.assertRecovered(run.red, true);
                        run.ready(run.red, true);
                        run.ready(run.blue, true);
                        SndTestRules.unanimousStart(run.map, run.players);
                        stage = 7;
                    }
                    case 7 -> {
                        if (run.phase().equals("COUNTDOWN")) return;
                        preparation(300);
                        run.ready(run.blue, false);
                        helper.assertTrue(run.phase().equals("WAITING") && !run.map.isPreparing(),
                                "Unready must cancel and release the initial preparation");
                        gunActions(false);
                        helper.assertTrue(run.termination.terminationReason(run.map.roomId()).equals("START_CANCELLED"),
                                "Preparation cancellation must keep its cause through recovery");
                        freePosition = run.red.position().add(1, 0, 0);
                        run.red.moveTo(freePosition.x, freePosition.y, freePosition.z);
                        stage = 8;
                    }
                    case 8 -> {
                        unanchored(run.red);
                        run.ready(run.red, true);
                        run.ready(run.blue, true);
                        SndTestRules.unanimousStart(run.map, run.players);
                        stage = 9;
                    }
                    case 9 -> {
                        if (run.phase().equals("COUNTDOWN")) return;
                        preparation(300);
                        run.leave(run.red);
                        helper.assertTrue(run.phase().equals("WARMUP") && !run.map.checkGameHasPlayer(run.red),
                                "Leaving releases that player while the remaining teammate continues preparing");
                        freePosition = run.red.position().add(1, 0, 0);
                        run.red.moveTo(freePosition.x, freePosition.y, freePosition.z);
                        stage = 10;
                    }
                    case 10 -> {
                        unanchored(run.red);
                        run.cleanup();
                        helper.succeed();
                    }
                    default -> throw new AssertionError(stage);
                }
            } catch (RuntimeException | Error failure) {
                LogUtils.getLogger().error("S&D preparation GameTest failed in stage {} with {}", stage, run.snapshot(run.red), failure);
                run.diagnoseRecovery();
                run.cleanup();
                throw failure;
            }
        }

        void preparation(int duration) {
            var snapshot = run.snapshot(run.red);
            helper.assertTrue(snapshot.phaseKey().equals("WARMUP") && run.map.isPreparing(), "Expected active preparation");
            helper.assertTrue(snapshot.remainingTimeTicks() >= duration - 1 && snapshot.remainingTimeTicks() <= duration,
                    "Wrong preparation duration: " + snapshot.remainingTimeTicks() + " expected " + duration);
            deadline = now() + snapshot.remainingTimeTicks();
            helper.assertTrue(run.red.getAttributeValue(Attributes.MOVEMENT_SPEED) == 0, "Preparation permits walking");
            var incoming = new LivingHurtEvent(run.red, run.red.damageSources().playerAttack(run.blue), 5);
            MinecraftForge.EVENT_BUS.post(incoming);
            helper.assertTrue(incoming.isCanceled(), "Preparation permits incoming damage");
            var outgoing = new LivingHurtEvent(run.late, run.late.damageSources().playerAttack(run.red), 5);
            MinecraftForge.EVENT_BUS.post(outgoing);
            helper.assertTrue(outgoing.isCanceled(), "Preparation permits damage to a player outside the room");
            combatActions(true);
        }

        void gunActions(boolean preparing) {
            var player = run.red;
            var operator = IGunOperator.fromLivingEntity(player);
            var holder = operator.getDataHolder();
            var originalGun = holder.currentGunItem;
            long beforeShot = holder.shootTimestamp;
            long beforeLastShot = holder.lastShootTimestamp;
            try {
                // Native TaCZ returns NOT_DRAW with no drawn gun; FORGE_EVENT_CANCEL proves that
                // the real public shooting entry was intercepted earlier by the preparation guard.
                holder.currentGunItem = null;
                var shot = operator.shoot(() -> 0f, () -> 0f, 0L);
                helper.assertTrue(shot == (preparing ? ShootResult.FORGE_EVENT_CANCEL : ShootResult.NOT_DRAW),
                        "TaCZ shooting guard is incorrect in " + run.phase() + ": " + shot);
                if (preparing) helper.assertTrue(holder.shootTimestamp == beforeShot && holder.lastShootTimestamp == beforeLastShot,
                        "Rejected preparation shooting changed TaCZ's shot state");
                var burst = new GunFireEvent(player, player.getMainHandItem(), LogicalSide.SERVER);
                helper.assertTrue(MinecraftForge.EVENT_BUS.post(burst) == preparing,
                        "Queued TaCZ burst shot has the wrong cancellation in " + run.phase());
            } finally {
                holder.currentGunItem = originalGun;
            }
        }

        void combatActions(boolean preparing) {
            gunActions(preparing);
            var player = run.red;
            var level = helper.getLevel();
            var search = player.getBoundingBox().inflate(8);
            var before = level.getEntitiesOfClass(ThrownEgg.class, search).stream().map(Entity::getUUID).toList();
            var originalOffhand = player.getOffhandItem().copy();
            try {
                var eggs = new ItemStack(Items.EGG, 2);
                player.setItemInHand(InteractionHand.OFF_HAND, eggs);
                // This is vanilla's actual server item-use path, including Forge's right-click gate.
                var result = player.gameMode.useItem(player, level, eggs, InteractionHand.OFF_HAND);
                var created = level.getEntitiesOfClass(ThrownEgg.class, search).stream()
                        .filter(entity -> !before.contains(entity.getUUID())).toList();
                try {
                    helper.assertTrue(eggs.getCount() == (preparing ? 2 : 1)
                                    && created.size() == (preparing ? 0 : 1)
                                    && result.consumesAction() != preparing,
                            "Vanilla throw gate consumed an item/spawned a projectile during preparation, or stayed locked in combat");
                } finally {
                    created.forEach(Entity::discard);
                }
            } finally {
                player.setItemInHand(InteractionHand.OFF_HAND, originalOffhand);
            }
        }

        void disturbPosition() {
            var position = run.red.position();
            run.red.moveTo(position.x + 1, position.y + .42, position.z + 1);
            run.red.setDeltaMovement(1, .42, 1);
            run.red.fallDistance = 5;
            run.red.setSprinting(true);
        }

        void anchored() {
            helper.assertTrue(run.red.position().distanceToSqr(Vec3.atBottomCenterOf(run.attack)) < 1.0E-8
                            && run.red.getDeltaMovement().lengthSqr() < 1.0E-8 && run.red.fallDistance == 0,
                    "Preparation must restore its server anchor and clear jumping, movement and falling: pos="
                            + run.red.position() + ", velocity=" + run.red.getDeltaMovement() + ", fallDistance=" + run.red.fallDistance);
        }

        void unanchored(ServerPlayer player) {
            helper.assertTrue(player.position().distanceToSqr(freePosition) < 1.0E-8
                            && player.getAttributeValue(Attributes.MOVEMENT_SPEED) > 0,
                    "An ended preparation pulled a released player back or kept movement locked");
        }
    }

    @GameTest(template = "empty", batch = "snd_recovery", timeoutTicks = 200)
    public static void pendingRecoveryBlocksRestartUntilLandingIsRestored(GameTestHelper helper) throws Exception {
        var run = new Run(helper);
        var level = helper.getLevel();
        var overworld = level.getServer().overworld();
        var originalSpawn = overworld.getSharedSpawnPos();
        float originalAngle = overworld.getSharedSpawnAngle();
        var oldHomeFloor = level.getBlockState(run.home.below());
        var oldExitFloor = level.getBlockState(run.exit.below());
        try {
            run.join(run.red, "red");
            run.join(run.blue, "blue");
            run.ready(run.red, true);
            run.ready(run.blue, true);
            run.fastStart();
            helper.assertTrue(run.phase().equals("COUNTDOWN"), "Recovery fixture must own an active match");
            var generation = run.termination.generation(run.map.roomId());
            level.setBlockAndUpdate(run.home.below(), Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(run.exit.below(), Blocks.AIR.defaultBlockState());
            overworld.setDefaultSpawnPos(originalSpawn.atY(overworld.getMaxBuildHeight() + 1), originalAngle);
            var pending = run.termination.forceEnd(level.getServer().createCommandSourceStack(), run.map.roomId(), generation);
            helper.assertTrue(pending.outcome() == ForceEndCoordinator.Outcome.PENDING
                            && run.termination.playerPending(run.red.getUUID()) && run.map.recoveryBlocked(),
                    "An unsafe return must remain pending: " + pending);
            helper.assertTrue(!run.map.isDeploymentEditable() && run.termination.hasLease(run.map.roomId()),
                    "Pending recovery must retain the map lease and lock editing");
            helper.assertTrue(!run.map.roomHandle().readyPort().orElseThrow().setPlayerReady(run.red, true),
                    "Pending player recovery cannot ready a new match");
            var rejected = ModeRoomInteractionService.joinRoom(run.late, run.map.roomId().encode(), "red");
            helper.assertTrue(!rejected.success() && !run.map.checkGameHasPlayer(run.late), "Pending recovery admitted another player");
            run.map.startGame();
            helper.assertTrue(run.phase().equals("WAITING"), "Pending recovery restarted a match");
            level.setBlockAndUpdate(run.home.below(), oldHomeFloor);
            level.setBlockAndUpdate(run.exit.below(), oldExitFloor);
            overworld.setDefaultSpawnPos(originalSpawn, originalAngle);
            var done = run.termination.forceEnd(level.getServer().createCommandSourceStack(), run.map.roomId(), generation);
            helper.assertTrue(done.outcome() == ForceEndCoordinator.Outcome.COMPLETED && !run.map.recoveryBlocked(),
                    "Retry must finish the same recovery operation: " + done);
            run.assertRecovered(run.red, false);
            run.assertRecovered(run.blue, false);
            run.ready(run.red, true);
            run.ready(run.blue, true);
            run.fastStart();
            helper.assertTrue(run.phase().equals("COUNTDOWN") && !generation.equals(run.termination.generation(run.map.roomId())),
                    "Recovered room must start a new lifecycle");
            helper.succeed();
        } finally {
            level.setBlockAndUpdate(run.home.below(), oldHomeFloor);
            level.setBlockAndUpdate(run.exit.below(), oldExitFloor);
            overworld.setDefaultSpawnPos(originalSpawn, originalAngle);
            run.cleanup();
        }
    }

    private static final class Run {
        final GameTestHelper helper;
        final SndMap map;
        final RoomTerminationService termination;
        final ServerPlayer red, blue, late;
        final List<Packet<?>> redPackets = new ArrayList<>();
        final List<ServerPlayer> players;
        final BlockPos home, attack, defend, exit;
        UUID firstGeneration;
        int observedRound, warmupRound, resultRound, stage;
        long warmupStarted, resultDeadline, eliminationTick;
        boolean closed, endedObserved, timeoutObserved;

        Run(GameTestHelper helper) throws Exception {
            this.helper = helper;
            var level = helper.getLevel();
            helper.assertTrue(level.getServer() instanceof GameTestServer, "Use the isolated GameTest server");
            home = helper.absolutePos(new BlockPos(0, 2, 0));
            attack = home.offset(1, 0, 2);
            defend = home.offset(7, 0, 2);
            exit = home.offset(4, 0, 7);
            // Production GameTest worlds can contain aquifers at this underground height.
            // Seal the fixture before clearing its interior so external lava/water cannot
            // reach the recovery point while the match advances through real world ticks.
            for (int x = -3; x <= 10; x++) for (int z = -3; z <= 10; z++) {
                level.setBlockAndUpdate(home.offset(x, 4, z), Blocks.SEA_LANTERN.defaultBlockState());
                if (x == -3 || x == 10 || z == -3 || z == 10) {
                    for (int y = -1; y <= 4; y++)
                        level.setBlockAndUpdate(home.offset(x, y, z), Blocks.STONE.defaultBlockState());
                }
            }
            for (int x = -2; x <= 9; x++) for (int z = -2; z <= 9; z++) {
                var feet = home.offset(x, 0, z);
                level.setBlockAndUpdate(feet.below(), Blocks.STONE.defaultBlockState());
                for (int y = 0; y <= 3; y++) level.setBlockAndUpdate(feet.above(y), Blocks.AIR.defaultBlockState());
            }
            // A reused world can already have mobs inside the sealed arena that push or hit the test players.
            var arena = new AABB(home.offset(-2, 0, -2), home.offset(10, 4, 10));
            level.getEntitiesOfClass(Mob.class, arena).forEach(Entity::discard);
            map = new SndMap(level, "snd-cycle-" + UUID.randomUUID().toString().substring(0, 8),
                    new AreaData(home.offset(-2, -1, -2), home.offset(9, 3, 9)));
            map.replaceDeployment(new SndDeployment(List.of(point(attack)), List.of(point(defend)),
                    Optional.of(point(home.offset(4, 0, 2))),
                    Optional.of(new AreaData(home.offset(1, 0, 5), home.offset(2, 2, 6))),
                    Optional.of(new AreaData(home.offset(6, 0, 5), home.offset(7, 2, 6))), Optional.of(point(exit))));
            FPSMCore.getInstance().registerMap(map.getGameType(), map);
            termination = RoomTerminationService.get(level.getServer());
            red = SndRoomGameTests.player(helper, "snd-red", redPackets);
            blue = SndRoomGameTests.player(helper, "snd-blue", new ArrayList<>());
            late = SndRoomGameTests.player(helper, "snd-late", new ArrayList<>());
            players = List.of(red, blue, late);
            for (var player : players) {
                online(player, true);
                // Spectator cameras move their owner's chunk tickets through vanilla ChunkMap.
                // Merely registering the UUID lookup is insufficient for that real code path.
                level.addNewPlayer(player);
            }
        }

        SpawnPointData point(BlockPos pos) { return new SpawnPointData(helper.getLevel().dimension(), pos, 0, 0); }

        void prepareBackpacks() {
            for (var player : players) {
                var data = BackpackConfigRepository.loadOrCreatePlayer(player.getUUID().toString(),
                        ConfigPath.SERVERBACKPACK.getPath(player.server));
                data.getBackpacks_MAP().put(1, backpackWithPrimary("cycle first", FIRST_PRIMARY));
                data.getBackpacks_MAP().put(2, backpackWithPrimary("cycle next", SECOND_PRIMARY));
                data.setSelectedBackpack(1);
            }
            BackpackConfigRepository.save();
        }

        private static BackpackConfig.Backpack backpackWithPrimary(String name, String gunId) {
            var kit = new BackpackConfig.Backpack(name);
            kit.setItem_MAP("primary", new BackpackConfig.Backpack.ItemData("tacz:modern_kinetic_gun", 1,
                    "{GunId:\"" + gunId + "\"}"));
            return kit;
        }

        boolean hasPrimary(String gunId) {
            return TaczGatewayProvider.gateway().resolveGunId(red.getInventory().getItem(0)).filter(gunId::equals).isPresent();
        }

        void startPvpMatch() {
            prepareBackpacks();
            for (int i = 1; i < players.size(); i++) {
                var spot = home.offset(0, 0, i);
                players.get(i).moveTo(spot.getX() + .5, spot.getY(), spot.getZ() + .5);
            }
            join(red, "red");
            join(blue, "blue");
            join(late, "blue");
            players.forEach(p -> ready(p, true));
            SndTestRules.withSettings(Map.of("WARMUP", 1),
                    () -> SndTestRules.unanimousStart(map, players));
        }

        void prepare() {
            helper.assertTrue(map.deployment().problems(map).isEmpty(), "Fixture must be playable");
            prepareBackpacks();
            red.getInventory().setItem(8, new ItemStack(Items.GOLD_INGOT));
            join(red, "red");
            ready(red, true);
            map.startGame();
            helper.assertTrue(phase().equals("WAITING"), "Direct start must not bypass a vote, even for one player");
            join(blue, "blue");
            map.startGame();
            helper.assertTrue(phase().equals("WAITING"), "An unready player must prevent start");
            helper.assertTrue(AttachmentPresetRequestService.prepare(red, UUID.randomUUID(), 3, "primary").isPresent()
                            && AttachmentEditSessionManager.hasSession(red.getUUID()),
                    "The real gun preset must be editable while waiting, to prove the later combat rejection");
            ready(blue, true);
            fastStart();
            helper.assertTrue(phase().equals("COUNTDOWN"), "Both teams voted to enter the deployment countdown");
            helper.assertTrue(!AttachmentEditSessionManager.hasSession(red.getUUID())
                            && red.getInventory().getItem(8).is(Items.GOLD_INGOT), "Starting the countdown must restore and close an open refit preview");
            helper.assertTrue(red.getAttributeValue(Attributes.MOVEMENT_SPEED) > 0, "The deployment countdown must permit walking");
            var blocked = new LivingHurtEvent(red, red.damageSources().playerAttack(blue), 5);
            MinecraftForge.EVENT_BUS.post(blocked);
            helper.assertTrue(blocked.isCanceled(), "Countdown damage must be canceled through the core event route");
            ready(blue, false);
            helper.assertTrue(phase().equals("WAITING") && map.isDeploymentEditable(), "Unready cancels first warmup");
            helper.assertTrue(red.getInventory().getItem(8).is(Items.GOLD_INGOT), "Cancelled warmup must not clear undistributed inventory");
            assertRecovered(red, false);
            helper.assertTrue(!termination.hasLease(map.roomId()), "Canceled start releases the lifecycle lease");
            ready(red, true);
            ready(blue, true);
            fastStart();
            firstGeneration = termination.generation(map.roomId());
        }

        /** Apply supported server settings only while taking a match snapshot, then restore them. */
        void fastStart() {
            SndTestRules.withSettings(Map.of("WARMUP", 1, "ACTION", 2, "WINS", 6),
                    () -> SndTestRules.unanimousStart(map, players));
        }

        void tick() {
            if (closed) return;
            try {
                helper.assertTrue(helper.getTick() < 2760, "Lifecycle timed out in stage " + stage + ", snapshot=" + snapshot(red));
                switch (stage) {
                    case 0 -> playSixWins();
                    case 1 -> waitForNormalRecovery();
                    case 2 -> verifyTimeoutBeforeTeamLeaves();
                    case 3 -> verifyRemainingPlayer();
                    case 4 -> verifyReadyLobby();
                    default -> throw new AssertionError(stage);
                }
            } catch (RuntimeException | Error failure) {
                LogUtils.getLogger().error("S&D lifecycle GameTest failed in stage {} with {}", stage, snapshot(red), failure);
                diagnoseRecovery();
                cleanup();
                throw failure;
            }
        }

        void playSixWins() {
            String phase = phase();
            int round = integer("round");
            if (phase.equals("WARMUP") && round != warmupRound) {
                if (round > 1) {
                    // GameTest may sample just before the room's end-of-tick transition.
                    long elapsed = helper.getTick() - resultDeadline;
                    helper.assertTrue(resultRound == round - 1 && elapsed >= 0 && elapsed <= 1,
                            "Next preparation must start when the previous summary expires, in round " + round);
                    helper.assertTrue(text("roundWinner").isEmpty() && text("roundReason").isEmpty()
                                    && text("switchSidesNextRound").equals("false"),
                            "The round result must clear when the next preparation starts");
                }
                warmupRound = round;
                warmupStarted = helper.getTick();
                helper.assertTrue(!map.isDeploymentEditable(), "Deployment must be locked through the match");
                helper.assertTrue(red.blockPosition().equals(round <= 3 ? attack : defend), "Red role spawn incorrect in round " + round);
                helper.assertTrue(blue.blockPosition().equals(round <= 3 ? defend : attack), "Blue role spawn incorrect in round " + round);
                helper.assertTrue(text("attackers").equals(round <= 3 ? "red" : "blue"), "Sides must exchange at round 4");
            }
            if (phase.equals("PLAYING") && round > observedRound) {
                helper.assertTrue(helper.getTick() - warmupStarted >= 19, "Countdown advanced faster than the server tick clock");
                helper.assertTrue(red.getAttributeValue(Attributes.MOVEMENT_SPEED) > 0, "Action must unlock movement");
                helper.assertTrue(hasPrimary(round == 1 ? FIRST_PRIMARY : SECOND_PRIMARY),
                        "Selected backpack was not distributed at round start " + round);
                helper.assertTrue(!red.isSpectator() && !blue.isSpectator(), "Round participants need one fresh life");
                var enemyHit = new LivingHurtEvent(blue, blue.damageSources().playerAttack(red), 5);
                MinecraftForge.EVENT_BUS.post(enemyHit);
                helper.assertTrue(!enemyHit.isCanceled(), "An alive enemy must be damageable");
                if (round == 1) {
                    // A real valid gun preset would swap the live inventory without the addon guard.
                    helper.assertTrue(AttachmentPresetRequestService.prepare(red, UUID.randomUUID(), 3, "primary").isEmpty()
                                    && !AttachmentEditSessionManager.hasSession(red.getUUID())
                                    && hasPrimary(FIRST_PRIMARY), "Combat refit opened or changed the live inventory");
                    var selected = BackpackConfigRepository.getOrCreatePlayerData(red.getUUID().toString());
                    selected.setSelectedBackpack(2);
                    BackpackConfigRepository.save();
                    map.roomHandle().kitDistributionPort().orElseThrow().onBackpackSelected(red, 2);
                    helper.assertTrue(hasPrimary(FIRST_PRIMARY), "Selecting a bag must not refresh combat inventory");
                    join(late, "blue");
                    helper.assertTrue(late.isSpectator() && integer("blueAlive") == 1, "Late join must wait for the next round");
                    helper.assertTrue(integer("redTotal") == 1 && integer("blueTotal") == 1,
                            "A late spectator must not add a slot to the current round");
                } else {
                    helper.assertTrue(!late.isSpectator() && integer("blueAlive") == 2, "Late player did not receive the next-round life");
                    helper.assertTrue(integer("redTotal") == 1 && integer("blueTotal") == 2,
                            "The next round must include the new participant in the HUD");
                    var friendly = new LivingHurtEvent(blue, blue.damageSources().playerAttack(late), 5);
                    MinecraftForge.EVENT_BUS.post(friendly);
                    helper.assertTrue(friendly.isCanceled(), "Friendly fire must be blocked");
                }
                kill(blue);
                if (round == 1) {
                    leave(blue);
                    helper.assertTrue(integer("blueAlive") == 0 && integer("blueTotal") == 1,
                            "The eliminated player's slot must survive leaving the room");
                    join(blue, "blue");
                    helper.assertTrue(blue.isSpectator() && integer("blueAlive") == 0, "Rejoining restored a consumed round life");
                } else {
                    helper.assertTrue(blue.getCamera() == blue, "Death must retain its fixed camera until the black-screen transition");
                    // One environmental death and a departure before the decisive result.
                    kill(late, round == 2 ? late.damageSources().generic() : late.damageSources().playerAttack(red));
                    if (round == 6) leave(late);
                }
                kill(blue); // duplicate death events cannot produce another result
                observedRound = round;
                eliminationTick = helper.getTick();
            }
            if (phase.equals("ROUND_RESOLVED")) {
                helper.assertTrue(helper.getTick() + snapshot(red).remainingTimeTicks() == eliminationTick + 40
                                && text("roundWinner").isEmpty() && text("roundReason").isEmpty()
                                && integer("redScore") == round - 1 && integer("blueScore") == 0,
                        "The elimination result or score appeared during the two-second delay");
            }
            if ((phase.equals("ROUND_END") && resultRound != round) || phase.equals("ENDED")) {
                verifyResultRoster(round);
                long elapsed = helper.getTick() - eliminationTick;
                helper.assertTrue(elapsed >= 40 && elapsed <= 41, "Round result shown after " + elapsed + " ticks");
                for (var viewer : List.of(red, blue)) {
                    var result = snapshot(viewer).playerValues();
                    helper.assertTrue(result.get("roundReason").value().equals("elimination")
                                    && result.get("roundWinner").value().equals("red")
                                    && result.get("attackers").value().equals(round <= 3 ? "red" : "blue"),
                            "The elimination reason must identify the losing side in round " + round);
                }
            }
            if (phase.equals("ROUND_END")) {
                var losingView = snapshot(blue).playerValues();
                helper.assertTrue(text("team").equals("red") && losingView.get("team").value().equals("blue")
                                && text("roundWinner").equals("red") && losingView.get("roundWinner").value().equals("red"),
                        "Living winners and eliminated opponents need their own result for the same round");
                helper.assertTrue(text("switchSidesNextRound").equals(Boolean.toString(round == 3)),
                        "Only the third summary should announce a side switch in this six-win match");
                int ticksLeft = snapshot(red).remainingTimeTicks();
                if (resultRound != round) {
                    helper.assertTrue(integer("roundResultTicks") == 120 && ticksLeft >= 119 && ticksLeft <= 120,
                            "Ordinary round results must last six seconds");
                    resultRound = round;
                    resultDeadline = helper.getTick() + ticksLeft;
                }
                helper.assertTrue(helper.getTick() + ticksLeft == resultDeadline,
                        "The summary countdown must follow one server deadline");
                helper.assertTrue(integer("redScore") == observedRound && integer("blueScore") == 0,
                        "Round result must settle exactly once");
            }
            if (phase.equals("ENDED")) {
                helper.assertTrue(observedRound == 6 && integer("redScore") == 6 && integer("blueScore") == 0,
                        "Six wins must finish the match");
                helper.assertTrue(resultRound == 5 && text("switchSidesNextRound").equals("false"),
                        "A decisive sixth round must show the final result with no next-round notice");
                int remaining = snapshot(red).remainingTimeTicks();
                helper.assertTrue(integer("matchResultTicks") == 250 && remaining >= 249 && remaining <= 250,
                        "The final result must use the full 12.5-second TDM timeline");
                resultDeadline = helper.getTick() + remaining;
                helper.assertTrue(redPackets.stream().filter(ClientboundSetTitleTextPacket.class::isInstance).count() == 1,
                        "Six rounds of one match must send the opening title only once");
                endedObserved = true;
                stage = 1;
            }
        }

        void waitForNormalRecovery() {
            if (!phase().equals("WAITING")) return;
            long elapsed = helper.getTick() - resultDeadline;
            helper.assertTrue(elapsed >= 0 && elapsed <= 1, "The lobby must reopen when the final result expires");
            helper.assertTrue(endedObserved && integer("round") == 0 && integer("redScore") == 0, "Normal completion must reset state");
            helper.assertTrue(map.deletionMembers().size() == 2, "Normal end retains both remaining room members");
            assertRecovered(red, true);
            assertRecovered(blue, true);
            helper.assertTrue(!termination.hasLease(map.roomId()), "Normal completion releases lease");
            join(late, "blue");
            map.startGame();
            helper.assertTrue(phase().equals("WAITING"), "Cleared readiness must prevent automatic rematch");
            players.forEach(p -> ready(p, true));
            fastStart();
            helper.assertTrue(!firstGeneration.equals(termination.generation(map.roomId())), "Rematch must have a fresh lifecycle generation");
            var forced = termination.forceEnd(helper.getLevel().getServer().createCommandSourceStack(), map.roomId(),
                    termination.generation(map.roomId()));
            helper.assertTrue(forced.outcome() == ForceEndCoordinator.Outcome.COMPLETED, "Force end must complete: " + forced);
            helper.assertTrue(phase().equals("WAITING") && map.deletionMembers().size() == 3, "Force end must restore the retained lobby");
            players.forEach(p -> assertRecovered(p, true));
            players.forEach(p -> ready(p, true));
            fastStart();
            stage = 2;
        }

        void verifyTimeoutBeforeTeamLeaves() {
            if (phase().equals("ROUND_END")) {
                helper.assertTrue(integer("round") == 1 && integer("blueScore") == 1 && integer("redScore") == 0,
                        "Action timeout awards the defending team exactly once");
                timeoutObserved = true;
                // The remaining player must get a normal second round, even with no opponents.
                leave(blue);
                leave(late);
                stage = 3;
            }
        }

        void verifyRemainingPlayer() {
            if (!phase().equals("ROUND_END") || integer("round") != 2) return;
            helper.assertTrue(timeoutObserved && text("roundReason").equals("timeout")
                            && integer("blueScore") == 2,
                    "An empty opposing side must let the action clock expire instead of immediately forfeiting");
            var end = termination.forceEnd(helper.getLevel().getServer().createCommandSourceStack(), map.roomId(),
                    termination.generation(map.roomId()));
            helper.assertTrue(end.outcome() == ForceEndCoordinator.Outcome.COMPLETED, "Solo match cleanup failed");
            assertRecovered(red, true);
            leave(red);
            helper.assertTrue(map.deletionMembers().isEmpty() && !termination.hasLease(map.roomId()), "Final exit must release empty room");
            // Leaving the countdown does not cancel a match for the remaining player.
            join(red, "red");
            join(blue, "blue");
            ready(red, true);
            ready(blue, true);
            fastStart();
            map.onPlayerLoggedOut(blue);
            helper.assertTrue(phase().equals("COUNTDOWN") && !map.checkGameHasPlayer(blue),
                    "Disconnect during deployment must leave the remaining player in the countdown");
            leave(red);
            helper.assertTrue(map.deletionMembers().isEmpty() && !termination.hasLease(map.roomId()), "Disconnected lobby leaked a lifecycle lease");
            helper.assertTrue(termination.terminationReason(map.roomId()).equals("ROOM_EMPTY"),
                    "The last player's departure must close the original generation as empty");
            join(red, "red");
            join(blue, "blue");
            ready(red, true);
            ready(blue, true);
            // Leave everyone ready without a vote: shared room ticks must not start another match.
            helper.assertTrue(phase().equals("WAITING"), "Preparing should wait for the shared tick route");
            warmupStarted = helper.getTick();
            stage = 4;
        }

        void verifyReadyLobby() {
            helper.assertTrue(phase().equals("WAITING") && integer("round") == 0, "The lobby started without a vote");
            if (helper.getTick() - warmupStarted < 20) return;
            cleanup();
            helper.succeed();
        }

        void verifyResultRoster(int round) {
            int packets = redPackets.size();
            map.roomHandle().rosterPort().orElseThrow().requestRosterResync(red);
            helper.assertTrue(redPackets.size() == packets + 1, "Expected a full result roster on resync");
            var data = ((ClientboundCustomPayloadPacket) redPackets.get(packets)).getData();
            try {
                data.readVarInt(); // Forge discriminator
                helper.assertTrue(data.readUtf().equals(map.roomId().encode()), "Wrong result roster room");
                data.readInt(); // roster version
                int teams = data.readInt();
                Map<UUID, PlayerInfo> rows = new HashMap<>();
                for (int i = 0; i < teams; i++) {
                    String team = data.readUtf();
                    for (int remaining = data.readInt(); remaining > 0; remaining--) {
                        var row = PlayerInfo.read(data);
                        helper.assertTrue(team.equals(row.uuid().equals(red.getUUID()) ? "red" : "blue"), "Wrong result team");
                        rows.put(row.uuid(), row);
                    }
                }
                helper.assertTrue(rows.size() == (round == 1 ? 2 : 3) && rows.containsKey(red.getUUID())
                                && rows.containsKey(blue.getUUID()) && rows.containsKey(late.getUUID()) == (round > 1),
                        "Results must include everyone issued a life so far, even after departure, in round " + round);
                var winner = rows.get(red.getUUID());
                int creditedKills = round + Math.max(0, round - 2); // The second round's second death is environmental.
                helper.assertTrue(winner.kills() == creditedKills && winner.deaths() == 0
                                && winner.maxKillStreak() == creditedKills && winner.isAlive(),
                        "Incorrect cumulative winner stats in round " + round + ": " + winner);
                var opponent = rows.get(blue.getUUID());
                helper.assertTrue(opponent.deaths() == round && !opponent.isAlive()
                                && (round == 1 || rows.get(late.getUUID()).deaths() == round - 1),
                        "Eliminated, environmental or rejoined/departed player deaths were miscounted: " + rows);
            } finally { data.release(); }
        }

        void kill(ServerPlayer player) {
            kill(player, player.damageSources().playerAttack(red));
        }

        void kill(ServerPlayer player, DamageSource source) {
            player.setHealth(0);
            var event = new LivingDeathEvent(player, source);
            MinecraftForge.EVENT_BUS.post(event);
            helper.assertTrue(event.isCanceled() && player.getHealth() == player.getMaxHealth() && player.isSpectator(),
                    "Death route must restore health and spectate without vanilla respawn");
            helper.assertTrue(map.checkGameHasPlayer(player) && !map.checkSpecHasPlayer(player), "Dead player lost their logical team");
        }

        void assertRecovered(ServerPlayer player, boolean emptyInventory) {
            helper.assertTrue(player.gameMode.getGameModeForPlayer() == GameType.ADVENTURE && player.getCamera() == player
                            && player.getAttributeValue(Attributes.MOVEMENT_SPEED) > 0 && !termination.playerPending(player.getUUID()),
                    "Player controls or recovery evidence remain pending for " + player.getScoreboardName());
            helper.assertTrue(player.blockPosition().equals(exit), "Recovery must use the deployed match-end point");
            if (emptyInventory) helper.assertTrue(player.getInventory().isEmpty(), "Round equipment survived recovery");
        }

        /** Failure-only evidence; capture collision state before cleanup can change the fixture. */
        void diagnoseRecovery() {
            var log = LogUtils.getLogger();
            var level = helper.getLevel();
            for (var player : players) {
                log.error("SND_RECOVERY_DIAG player={} uuid={} pos={} box={} mode={} camera={} health={} onGround={} noPhysics={} pending={}",
                        player.getScoreboardName(), player.getUUID(), player.position(), player.getBoundingBox(),
                        player.gameMode.getGameModeForPlayer(), player.getCamera().getUUID(), player.getHealth(),
                        player.onGround(), player.noPhysics, termination.playerPending(player.getUUID()));
                for (var target : List.of(exit, home)) {
                    try {
                        var box = player.getBoundingBox().move(target.getX() + .5 - player.getX(),
                                target.getY() - player.getY(), target.getZ() + .5 - player.getZ());
                        var entities = level.getEntities(player, box).stream().map(entity ->
                                entity.getType() + " " + entity.getUUID() + " pos=" + entity.position()
                                        + " box=" + entity.getBoundingBox() + " collidable=" + entity.canBeCollidedWith()
                                        + " noPhysics=" + entity.noPhysics).toList();
                        var blockShapes = new ArrayList<Object>();
                        level.getBlockCollisions(player, box).forEach(shape -> blockShapes.add(shape.toAabbs()));
                        log.error("SND_RECOVERY_DIAG player={} target={} translatedBox={} ground={} feet={} head={} safeGround={} spawnSafe={} noCollision={} entityShapes={} blockShapes={} entities={}",
                                player.getScoreboardName(), target, box, level.getBlockState(target.below()),
                                level.getBlockState(target), level.getBlockState(target.above()),
                                SndDeployment.safeGround(level, point(target)), SpawnSafetyValidator.isSafe(level, player, point(target)),
                                level.noCollision(player, box), level.getEntityCollisions(player, box).stream().map(shape -> shape.toAabbs()).toList(),
                                blockShapes, entities);
                    } catch (RuntimeException error) {
                        log.error("SND_RECOVERY_DIAG collision probe failed for " + player.getScoreboardName() + " at " + target, error);
                    }
                }
            }
            // The test has already failed. Only after preserving every player's original evidence,
            // retry the same public teleport for a verified candidate so swallowed core exceptions are visible.
            for (var player : players) {
                var box = player.getBoundingBox().move(exit.getX() + .5 - player.getX(),
                        exit.getY() - player.getY(), exit.getZ() + .5 - player.getZ());
                if (!SndDeployment.safeGround(level, point(exit)) || !level.noCollision(player, box)) continue;
                try {
                    player.stopRiding();
                    player.teleportTo(level, exit.getX() + .5, exit.getY(), exit.getZ() + .5, 0, 0);
                    log.error("SND_RECOVERY_DIAG teleport retry player={} target={} resultPos={} correctLevel={}",
                            player.getScoreboardName(), exit, player.position(), player.serverLevel() == level);
                } catch (RuntimeException error) {
                    log.error("SND_RECOVERY_DIAG public teleport failed for " + player.getScoreboardName(), error);
                }
            }
        }

        void join(ServerPlayer player, String team) {
            var result = ModeRoomInteractionService.joinRoom(player, map.roomId().encode(), team);
            helper.assertTrue(result.success(), "Join failed: " + result);
        }
        void leave(ServerPlayer player) {
            var result = ModeRoomInteractionService.leaveRoom(player);
            helper.assertTrue(result.success(), "Leave failed: " + result);
        }
        void ready(ServerPlayer player, boolean ready) {
            helper.assertTrue(map.roomHandle().readyPort().orElseThrow().setPlayerReady(player, ready), "Ready action rejected");
        }
        void selectBag(ServerPlayer player, int id) {
            var data = BackpackConfigRepository.getOrCreatePlayerData(player.getUUID().toString());
            data.setSelectedBackpack(id);
            BackpackConfigRepository.save();
            map.roomHandle().kitDistributionPort().orElseThrow().onBackpackSelected(player, id);
        }
        ModeRuntimeStateSnapshot snapshot(ServerPlayer player) { return map.roomHandle().runtimeStatePort().orElseThrow().runtimeStateSnapshot(player); }
        String phase() { return snapshot(red).phaseKey(); }
        String text(String key) { return snapshot(red).playerValues().get(key).value(); }
        int integer(String key) { return Integer.parseInt(text(key)); }

        void cleanup() {
            if (closed) return;
            closed = true;
            try { termination.forceEnd(helper.getLevel().getServer().createCommandSourceStack(), map.roomId(), termination.generation(map.roomId())); }
            catch (RuntimeException ignored) { }
            for (var player : players) {
                try { if (map.checkGameHasPlayer(player)) map.leave(player); } catch (RuntimeException ignored) { }
                try { online(player, false); } catch (Exception failure) { throw new IllegalStateException(failure); }
                player.serverLevel().removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
            }
            FPSMCore.getInstance().unregisterMap(map);
            map.getMapTeams().retireCreatedScoreboardTeams();
        }
    }

    /** Only register the online lookup, avoiding a network client or an extra vanilla player tick. */
    @SuppressWarnings("unchecked")
    private static void online(ServerPlayer player, boolean present) throws IllegalAccessException {
        for (var field : net.minecraft.server.players.PlayerList.class.getDeclaredFields()) {
            if (Map.class.isAssignableFrom(field.getType()) && field.getGenericType().getTypeName().contains("UUID")
                    && field.getGenericType().getTypeName().contains("ServerPlayer")) {
                field.setAccessible(true);
                var players = (Map<UUID, ServerPlayer>) field.get(player.server.getPlayerList());
                if (present) players.put(player.getUUID(), player); else players.remove(player.getUUID());
                return;
            }
        }
        throw new IllegalStateException("PlayerList online lookup was not found");
    }
}
