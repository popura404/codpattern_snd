package com.cdp.codpattern.snd.smoke;

import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.client.SndBombClientInput;
import com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.entity.ShootResult;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.entity.EntityKineticBullet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderNameTagEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** A real red client and synthetic blue player attack in both directions; no simulated hurt/death events. */
@Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class CombatClientProbe {
    private enum Step { WAIT, BASELINE, SETTLE, RED_MELEE, BLUE_MELEE, FRIENDLY, DRAW, RED_SHOT, BLUE_SHOT, FOCUS, OCCLUDED, DONE }
    private static Step step = Step.WAIT;
    private static int ticks;
    private static long entered;
    private static final Map<String, Object> evidence = new LinkedHashMap<>();
    private static final List<String> damage = new CopyOnWriteArrayList<>();
    private static final AtomicInteger redBullets = new AtomicInteger(), blueBullets = new AtomicInteger();
    private record Health(float red, float blue, float mate) {}
    private static volatile Health health;
    private static Health before;
    private static ServerPlayer red, blue, mate;
    private static CompletableFuture<?> job;
    private static RenderNameTagEvent blueNameTag;
    private static int fullBar;

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !SndHudProbe.waitingForCombatCheck() || step == Step.DONE) return;
        var mc = Minecraft.getInstance();
        try {
            ticks++;
            if (entered == 0) entered = System.nanoTime();
            if (System.nanoTime() - entered > TimeUnit.SECONDS.toNanos(28)) throw new IllegalStateException(
                    "Timed out at " + step + " health=" + health + " before=" + before + " damage=" + damage
                            + " bullets=" + List.of(redBullets.get(), blueBullets.get()));
            if (job != null) {
                if (!job.isDone()) return;
                job.join();
                job = null;
            }
            var state = SndBombClientInput.snapshot().orElse(null);
            if (state == null || !state.phaseKey().equals("PLAYING")) return;
            var server = mc.getSingleplayerServer();
            if (red == null) {
                red = server.getPlayerList().getPlayer(mc.player.getUUID());
                mate = SndHudProbe.combatPeers().get(0);
                blue = SndHudProbe.combatPeers().get(1);
            }
            var target = mc.level.getEntity(blue.getId());
            if (!(target instanceof Player enemy) || !(mc.level.getEntity(mate.getId()) instanceof Player ally)) return;
            switch (step) {
                case WAIT -> {
                    job = CompletableFuture.runAsync(() -> {
                        var level = red.serverLevel();
                        level.getGameRules().getRule(GameRules.RULE_NATURAL_REGENERATION).set(false, server);
                        // Leave room behind both participants for normal melee knockback.
                        for (int x = 2; x <= 14; x++) for (int z = 1; z <= 15; z++) {
                            level.setBlockAndUpdate(new BlockPos(x, 79, z), Blocks.STONE.defaultBlockState());
                            for (int y = 80; y < 84; y++) level.setBlockAndUpdate(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState());
                        }
                        position(red, 8.5, 5.4, 0);
                        position(blue, 8.5, 10.5, 180);
                        position(mate, 6.5, 10.2, 180);
                        position(SndHudProbe.combatPeers().get(2), 5.5, 5.2, 180);
                        evidence.put("pvpRules", Map.of("serverPvp", server.isPvpAllowed(), "redCanHarmBlue", red.canHarmPlayer(blue),
                                "blueCanHarmRed", blue.canHarmPlayer(red), "redInvulnerableAbility", red.getAbilities().invulnerable,
                                "blueInvulnerableAbility", blue.getAbilities().invulnerable));
                    }, server);
                    select(mc, 7);
                    next(Step.BASELINE);
                }
                case BASELINE -> {
                    aim(mc.player, enemy);
                    if (ticks < 80 || health == null) return;
                    fullBar = capture(mc, "full-health-before-contact");
                    evidence.put("fullHealthRedPixels", fullBar);
                    require(fullBar > 8, "No visible focused enemy bar before contact: " + fullBar);
                    require(blueNameTag != null && blueNameTag.getResult() == Event.Result.DENY,
                            "Vanilla enemy ID was not suppressed");
                    evidence.put("enemyDefaultNameTag", blueNameTag.getResult().name());
                    job = CompletableFuture.runAsync(() -> {
                        position(red, 8.5, 5.6, 0);
                        position(blue, 8.5, 8.1, 180);
                        position(mate, 10.3, 7.8, 165);
                    }, server);
                    next(Step.SETTLE);
                }
                case SETTLE -> {
                    if (ticks < 12 || health == null || !mc.player.getMainHandItem().isEmpty()) return;
                    before = health;
                    aim(mc.player, enemy);
                    mc.gameMode.attack(mc.player, enemy);
                    next(Step.RED_MELEE);
                }
                case RED_MELEE -> {
                    if (health.blue >= before.blue || enemy.getHealth() != health.blue) return;
                    evidence.put("redMeleeToBlue", List.of(before.blue, health.blue));
                    before = health;
                    job = CompletableFuture.runAsync(() -> {
                        blue.getInventory().selected = 7;
                        aim(blue, red);
                        blue.attack(red);
                    }, server);
                    next(Step.BLUE_MELEE);
                }
                case BLUE_MELEE -> {
                    if (health.red >= before.red || mc.player.getHealth() != health.red) return;
                    evidence.put("blueMeleeToRed", List.of(before.red, health.red));
                    before = health;
                    aim(mc.player, ally);
                    mc.gameMode.attack(mc.player, ally);
                    next(Step.FRIENDLY);
                }
                case FRIENDLY -> {
                    if (ticks < 23) return;
                    require(before.mate == health.mate, "Friendly melee damaged a teammate: " + health);
                    evidence.put("redMeleeToTeammate", List.of(before.mate, health.mate));
                    before = health;
                    select(mc, 0);
                    job = CompletableFuture.runAsync(() -> {
                        position(blue, 8.5, 8.3, 180);
                        position(red, 8.5, 5.6, 0);
                        blue.getInventory().selected = 0;
                        IGunOperator.fromLivingEntity(blue).draw(blue::getMainHandItem);
                        aim(blue, red);
                    }, server);
                    next(Step.DRAW);
                }
                case DRAW -> {
                    aim(mc.player, enemy);
                    if (ticks < 38 || ticks % 3 != 0) return;
                    var gun = IGun.getIGunOrNull(mc.player.getMainHandItem());
                    require(gun != null && "tacz:ak47".equals(gun.getGunId(mc.player.getMainHandItem()).toString()), "Red rifle missing");
                    var result = IClientPlayerGunOperator.fromLocalPlayer(mc.player).shoot();
                    evidence.put("redClientShot", result.name());
                    if (result == ShootResult.COOL_DOWN || result == ShootResult.IS_DRAWING) return;
                    require(result == ShootResult.SUCCESS, "Normal red client shot failed: " + result);
                    next(Step.RED_SHOT);
                }
                case RED_SHOT -> {
                    if (redBullets.get() == 0 || health.blue >= before.blue || enemy.getHealth() != health.blue) return;
                    require(health.blue > 0, "Red rifle unexpectedly ended the test before return fire");
                    evidence.put("redAk47ToBlue", List.of(before.blue, health.blue));
                    before = health;
                    job = CompletableFuture.runAsync(() -> {
                        aim(blue, red);
                        var gun = IGun.getIGunOrNull(blue.getMainHandItem());
                        require(gun != null && "tacz:m4a1".equals(gun.getGunId(blue.getMainHandItem()).toString()), "Blue rifle missing");
                        var result = IGunOperator.fromLivingEntity(blue).shoot(blue::getXRot, blue::getYRot);
                        evidence.put("blueServerShot", result.name());
                        require(result == ShootResult.SUCCESS, "Blue server player could not fire: " + result);
                    }, server);
                    next(Step.BLUE_SHOT);
                }
                case BLUE_SHOT -> {
                    if (blueBullets.get() == 0 || health.red >= before.red || mc.player.getHealth() != health.red) return;
                    evidence.put("blueM4ToRed", List.of(before.red, health.red));
                    job = CompletableFuture.runAsync(() -> {
                        position(red, 8.5, 5.4, 0);
                        position(blue, 8.5, 10.5, 180);
                        position(mate, 6.5, 10.2, 180);
                    }, server);
                    next(Step.FOCUS);
                }
                case FOCUS -> {
                    aim(mc.player, enemy);
                    if (ticks < 35) return;
                    var bars = capture(mc, "visible-enemy-and-teammate");
                    require(bars > 8, "Focused enemy had no red health bar in the rendered scene (longest red row " + bars + ")");
                    evidence.put("visibleBarRedPixels", bars);
                    double fill = (double) bars / fullBar, hp = enemy.getHealth() / enemy.getMaxHealth();
                    evidence.put("barFillAndHealthRatios", List.of(fill, hp));
                    require(Math.abs(fill - hp) < .1, "Rendered health fraction disagrees with the tracked player's HP: "
                            + fill + " vs " + hp);
                    job = CompletableFuture.runAsync(() -> {
                        for (int x = 5; x <= 9; x++) for (int y = 80; y <= 83; y++)
                            red.serverLevel().setBlockAndUpdate(new BlockPos(x, y, 8), Blocks.STONE.defaultBlockState());
                    }, server);
                    next(Step.OCCLUDED);
                }
                case OCCLUDED -> {
                    if (ticks < 22) return;
                    require(!mc.player.hasLineOfSight(ally) && !mc.player.hasLineOfSight(enemy),
                            "The wall did not occlude both players");
                    require(mc.shouldEntityAppearGlowing(ally) && ally.getTeamColor() == 0xFFFFFF,
                            "The occluded teammate did not have a white outline");
                    require(!mc.shouldEntityAppearGlowing(enemy) && !mc.shouldEntityAppearGlowing(mc.player),
                            "The client enabled an outline for the enemy or the local player");
                    int bars = capture(mc, "occluded-enemy-and-teammate-outline");
                    require(bars < 8, "Enemy health bar persisted through a wall: " + bars);
                    evidence.put("occludedBarRedPixels", bars);
                    evidence.put("occludedTeammateColor", ally.getTeamColor());
                    finish(null);
                }
                default -> { }
            }
        } catch (Throwable error) { finish(error); }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void name(RenderNameTagEvent event) {
        // Event dispatch is complete when the next client tick inspects this same object.
        if (blue != null && event.getEntity().getUUID().equals(blue.getUUID())) blueNameTag = event;
    }
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void bullets(EntityJoinLevelEvent event) {
        if (red == null || event.getLevel().isClientSide() || !(event.getEntity() instanceof EntityKineticBullet bullet)) return;
        if (bullet.getOwner() == red) redBullets.incrementAndGet();
        if (bullet.getOwner() == blue) blueBullets.incrementAndGet();
    }
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void damaged(LivingDamageEvent event) {
        if (red != null && !event.getEntity().level().isClientSide && (event.getEntity() == red || event.getEntity() == blue
                || event.getEntity() == mate)) damage.add(event.getEntity().getScoreboardName() + " / " + event.getSource().getMsgId() + " / " + event.getAmount());
    }
    @SubscribeEvent
    public static void health(TickEvent.ServerTickEvent event) {
        if (red != null && event.phase == TickEvent.Phase.END && blue != null && mate != null)
            health = new Health(red.getHealth(), blue.getHealth(), mate.getHealth());
    }
    private static void select(Minecraft mc, int slot) {
        mc.player.getInventory().selected = slot;
        mc.getConnection().send(new ServerboundSetCarriedItemPacket(slot));
    }
    private static void aim(Player p, Player target) {
        p.lookAt(EntityAnchorArgument.Anchor.EYES, target.position().add(0, 1.05, 0));
    }
    private static void position(ServerPlayer p, double x, double z, float yaw) {
        p.teleportTo(p.serverLevel(), x, 80, z, yaw, 0);
        p.setDeltaMovement(Vec3.ZERO);
    }
    private static int capture(Minecraft mc, String name) throws Exception {
        var dir = Path.of(System.getProperty("snd.hud.result")).toAbsolutePath().getParent().resolve("screenshots");
        Files.createDirectories(dir);
        try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            image.writeToFile(dir.resolve("snd-pvp-" + name + ".png"));
            int w = image.getWidth(), h = image.getHeight(), longest = 0;
            for (int y = h / 16; y < h / 2; y++) {
                int width = 0;
                for (int x = w * 2 / 5; x < w * 3 / 5; x++) {
                    int abgr = image.getPixelRGBA(x, y), r = abgr & 255, g = (abgr >> 8) & 255, b = (abgr >> 16) & 255;
                    if (r >= 180 && g >= 35 && g <= 95 && Math.abs(g - b) <= 12) {
                        longest = Math.max(longest, ++width);
                    } else width = 0;
                }
            }
            return longest;
        }
    }
    private static void next(Step value) { step = value; ticks = 0; entered = System.nanoTime(); }
    private static void require(boolean ok, String message) { if (!ok) throw new IllegalStateException(message); }
    private static void finish(Throwable error) {
        evidence.put("lastStep", step.name());
        evidence.put("bulletsSpawned", Map.of("red", redBullets.get(), "blue", blueBullets.get()));
        evidence.put("damageEvents", List.copyOf(damage));
        if (health != null) evidence.put("finalHealth", List.of(health.red, health.blue, health.mate));
        step = Step.DONE;
        SndHudProbe.completedCombatCheck(Map.copyOf(evidence), error);
    }
}
