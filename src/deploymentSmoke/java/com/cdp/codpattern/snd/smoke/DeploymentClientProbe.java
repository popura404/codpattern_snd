package com.cdp.codpattern.snd.smoke;

import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.client.SndDeployScreen;
import com.cdp.codpattern.snd.deploy.SndDeployService.Field;
import com.cdp.codpattern.snd.deploy.SndDeployView;
import com.cdp.codpattern.snd.deploy.SndDeploymentTool;
import com.cdp.codpattern.snd.storage.SndMapStorage;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParser;
import com.phasetranscrystal.fpsmatch.FPSMatch;
import com.phasetranscrystal.fpsmatch.common.client.FPSMClient;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolInteractionAction;
import com.phasetranscrystal.fpsmatch.common.packet.ToolInteractionC2SPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.*;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.gui.LoadingErrorScreen;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Actual deployment screen interactions and server replies. Only the isolated player and terrain are seeded. */
@Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class DeploymentClientProbe {
    private static final Path RESULT = Path.of(System.getProperty("snd.deployment.result")).toAbsolutePath().normalize();
    private static final String NEW = "snd-panel-check", EXISTING = "snd-ui-smoke";
    private static final BlockPos FIRST = new BlockPos(6, 79, 6), SECOND = new BlockPos(10, 81, 10);
    private static final BlockPos DEFENSE = new BlockPos(9, 79, 8), EXIT = new BlockPos(7, 79, 9);
    private static final Map<String, Object> evidence = new LinkedHashMap<>();
    private enum Step { TITLE, WORLD, OPEN, DRAFT, FIRST, SECOND, CREATE, BIND, FIELD, SAVE, SAVED,
        SELECT, LOAD, END_FIELD, END_PICK, SMALL, DISK, DONE }
    private static Step step = Step.TITLE;
    private static long entered = System.nanoTime();
    private static int ticks;
    private static CompletableFuture<?> job;

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || step == Step.DONE) return;
        var mc = Minecraft.getInstance();
        try {
            ticks++;
            check(System.nanoTime() - entered < TimeUnit.SECONDS.toNanos(step.ordinal() <= Step.WORLD.ordinal() ? 210 : 25),
                    "Timed out at " + step + ": " + (mc.screen instanceof SndDeployScreen ? view(mc) : mc.screen));
            if (job != null) {
                if (!job.isDone()) return;
                job.join();
                job = null;
            }
            if (mc.getOverlay() != null) return;
            check(!(mc.screen instanceof LoadingErrorScreen), "Forge mod loading failed");
            mc.options.pauseOnLostFocus = false;
            switch (step) {
                case TITLE -> {
                    if (mc.screen instanceof AccessibilityOnboardingScreen welcome) welcome.onClose();
                    else if (mc.screen instanceof TitleScreen) {
                        mc.options.guiScale().set(1);
                        mc.resizeDisplay();
                        next(Step.WORLD);
                        mc.createWorldOpenFlows().loadLevel(mc.screen, "snd-smoke");
                    }
                }
                case WORLD -> {
                    if (mc.screen instanceof BackupConfirmScreen) click(mc.screen, "selectWorld.backupJoinSkipButton");
                    else if (mc.screen instanceof ConfirmScreen) click(mc.screen, "gui.proceed");
                    else if (mc.player != null && mc.level != null && mc.getSingleplayerServer() != null
                            && !(mc.screen instanceof ReceivingLevelScreen)) {
                        mc.setScreen(null);
                        var server = mc.getSingleplayerServer();
                        var id = mc.player.getUUID();
                        job = CompletableFuture.runAsync(() -> setup(server, server.getPlayerList().getPlayer(id)), server);
                        next(Step.OPEN);
                    }
                }
                case OPEN -> {
                    if (!mc.player.getMainHandItem().is(SndDeploymentTool.ITEM.get())) return;
                    FPSMatch.sendToServer(new ToolInteractionC2SPacket(ToolInteractionAction.CTRL_RIGHT_CLICK, null, Direction.UP));
                    next(Step.DRAFT);
                }
                case DRAFT -> {
                    if (!(mc.screen instanceof SndDeployScreen) || ticks < 5) return;
                    nameBox(mc).setValue(NEW);
                    next(Step.FIRST);
                }
                case FIRST -> { if (worldClick(mc, FIRST, 0)) next(Step.SECOND); }
                case SECOND -> {
                    if (!view(mc).first().equals(FIRST.toShortString())) return;
                    check(nameBox(mc).getValue().equals(NEW), "A server mark reply discarded the typed map name");
                    if (worldClick(mc, SECOND, 1)) next(Step.CREATE);
                }
                case CREATE -> {
                    if (!view(mc).second().equals(SECOND.toShortString()) || ticks < 6) return;
                    capture(mc, "new-map-two-corners");
                    click(mc.screen, "tool.codpattern_snd.create");
                    next(Step.BIND);
                }
                case BIND -> {
                    if (!view(mc).selected().equals(NEW)) return;
                    click(mc.screen, Field.DEFEND.label());
                    next(Step.FIELD);
                }
                case FIELD -> {
                    if (view(mc).field() == Field.DEFEND && worldClick(mc, DEFENSE, 0)) next(Step.SAVE);
                }
                case SAVE -> {
                    if (!view(mc).first().equals(DEFENSE.above().toShortString()) || ticks < 6) return;
                    capture(mc, "new-map-point-confirmed");
                    click(mc.screen, "tool.codpattern_snd.save");
                    next(Step.SAVED);
                }
                case SAVED -> {
                    if (view(mc).pending() || !key(view(mc)).equals("tool.codpattern_snd.saved")) return;
                    evidence.put("newMap", NEW);
                    click(mc.screen, "tool.codpattern_snd.new");
                    next(Step.SELECT);
                }
                case SELECT -> {
                    if (!view(mc).selected().isEmpty()) return;
                    nameBox(mc).setValue(EXISTING);
                    click(mc.screen, "tool.codpattern_snd.select");
                    next(Step.LOAD);
                }
                case LOAD -> {
                    if (!view(mc).selected().equals(EXISTING)) return;
                    click(mc.screen, Field.END.label());
                    next(Step.END_FIELD);
                }
                case END_FIELD -> {
                    if (view(mc).field() == Field.END && worldClick(mc, EXIT, 0)) next(Step.END_PICK);
                }
                case END_PICK -> {
                    if (!view(mc).first().equals(EXIT.above().toShortString())) return;
                    mc.options.guiScale().set(2);
                    mc.resizeDisplay();
                    next(Step.SMALL);
                }
                case SMALL -> {
                    if (ticks < 8) return;
                    check(mc.screen.width == 320 && mc.screen.height == 240, "Expected a real 320x240 GUI, got "
                            + mc.screen.width + "x" + mc.screen.height);
                    for (var child : mc.screen.children()) if (child instanceof AbstractWidget w && w.visible)
                        check(w.getX() >= 0 && w.getY() >= 0 && w.getX() + w.getWidth() <= 320 && w.getY() + w.getHeight() <= 240,
                                "Clipped control at 320x240: " + w.getMessage().getString());
                    var debug = FPSMClient.getGlobalData().getDebugData();
                    var areas = debug.getAreas().stream().map(a -> a.key()).filter(s -> s.contains("codpattern_snd:")).toList();
                    var points = debug.getPoints().stream().map(p -> p.key()).filter(s -> s.contains("codpattern_snd:")).toList();
                    evidence.put("previewAreas", areas);
                    evidence.put("previewPoints", points);
                    check(!areas.isEmpty() && !points.isEmpty(), "No search-and-destroy preview geometry received");
                    capture(mc, "existing-map-320x240");
                    click(mc.screen, "tool.codpattern_snd.save");
                    next(Step.DISK);
                }
                case DISK -> {
                    if (view(mc).pending() || !key(view(mc)).equals("tool.codpattern_snd.saved") || ticks < 5) return;
                    var server = mc.getSingleplayerServer();
                    var paths = ServerMapStorage.get(server).paths();
                    var old = paths.map(SndMapStorage.DIRECTORY, EXISTING).resolve("map.json");
                    var draft = paths.map(SndMapStorage.DIRECTORY, NEW).resolve("map.json");
                    var newLayout = JsonParser.parseString(Files.readString(draft)).getAsJsonObject().getAsJsonObject("layout");
                    check(newLayout.getAsJsonArray("defendSpawns").size() == 1, "New map placement was not saved");
                    var data = JsonParser.parseString(Files.readString(old)).getAsJsonObject();
                    check(data.getAsJsonObject("matchEndTeleportPoint").getAsJsonArray("Position").toString()
                            .equals("[7,80,9]"), "Existing map update missing on disk");
                    evidence.put("editedMap", old.toString());
                    capture(mc, "existing-map-saved");
                    finish(mc, null);
                }
                default -> { }
            }
        } catch (Throwable failure) { finish(mc, failure); }
    }

    private static void setup(MinecraftServer server, ServerPlayer player) {
        check(server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().equals(
                RESULT.getParent().resolve("saves/snd-smoke")), "Refusing to edit outside the copied world");
        var level = player.serverLevel();
        server.getPlayerList().op(player.getGameProfile());
        for (int x = 5; x <= 11; x++) for (int z = 5; z <= 11; z++) {
            level.setBlockAndUpdate(new BlockPos(x, 79, z), Blocks.STONE.defaultBlockState());
            for (int y = 80; y <= 84; y++) level.setBlockAndUpdate(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState());
        }
        level.setBlockAndUpdate(SECOND, Blocks.STONE.defaultBlockState());
        player.teleportTo(level, 8.5, 80, 8.5, 0, 0);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(SndDeploymentTool.ITEM.get()));
        player.inventoryMenu.broadcastChanges();
    }

    private static boolean worldClick(Minecraft mc, BlockPos block, int button) {
        var target = block.equals(SECOND) ? Vec3.atCenterOf(block) : Vec3.atBottomCenterOf(block.above());
        mc.player.lookAt(EntityAnchorArgument.Anchor.EYES, target);
        var camera = mc.gameRenderer.getMainCamera();
        if (!camera.isInitialized() || new Vec3(camera.getLookVector())
                .dot(target.subtract(camera.getPosition()).normalize()) < 0.99998)
            return false;
        int x = mc.screen.width / 2, y = mc.screen.height / 2;
        check(mc.screen.mouseClicked(x, y, button), "World click rejected at " + block + " from " + camera.getPosition());
        mc.screen.mouseReleased(x, y, button);
        return true;
    }

    private static SndDeployView view(Minecraft mc) throws ReflectiveOperationException {
        check(mc.screen instanceof SndDeployScreen, "Deployment screen closed at " + step);
        var field = SndDeployScreen.class.getDeclaredField("view");
        field.setAccessible(true);
        return (SndDeployView) field.get(mc.screen);
    }
    private static String key(SndDeployView view) {
        return view.feedback().getContents() instanceof TranslatableContents text ? text.getKey() : "";
    }
    private static EditBox nameBox(Minecraft mc) {
        return mc.screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).findFirst().orElseThrow();
    }
    private static void click(Screen screen, String key) {
        for (var widget : screen.children()) if (widget instanceof AbstractWidget w && w.active && w.visible
                && w.getMessage().getContents() instanceof TranslatableContents text && text.getKey().equals(key)) {
            double x = w.getX() + w.getWidth() / 2.0, y = w.getY() + w.getHeight() / 2.0;
            check(screen.mouseClicked(x, y, 0), "Widget click rejected: " + key);
            screen.mouseReleased(x, y, 0);
            return;
        }
        throw new IllegalStateException("No active button " + key + " at " + step);
    }
    private static void capture(Minecraft mc, String label) throws Exception {
        var dir = RESULT.getParent().resolve("screenshots");
        Files.createDirectories(dir);
        try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) { image.writeToFile(dir.resolve(label + ".png")); }
    }
    private static void next(Step value) { step = value; ticks = 0; entered = System.nanoTime(); }
    private static void check(boolean ok, String message) { if (!ok) throw new IllegalStateException(message); }
    private static void finish(Minecraft mc, Throwable failure) {
        evidence.put("lastStep", step.name());
        evidence.put("success", failure == null);
        if (failure != null) evidence.put("error", failure.toString());
        try { Files.writeString(RESULT, new GsonBuilder().setPrettyPrinting().create().toJson(evidence)); }
        catch (Exception e) { throw new IllegalStateException(e); }
        step = Step.DONE;
        mc.stop();
    }
}
