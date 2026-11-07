package com.cdp.codpattern.snd.client;

import com.cdp.codpattern.client.ClientMatchState;
import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.SndTheme;
import com.cdp.codpattern.snd.network.SndSpectatorNetwork;
import com.cdp.codpattern.snd.network.SndSpectatorNetwork.Stage;
import com.cdp.codpattern.snd.network.SndSpectatorNetwork.State;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.client.event.RenderNameTagEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11;

/** A blackout is acknowledged only after a fully opaque frame has actually been drawn. */
@Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SndSpectatorClient {
    private static State state;
    private static ClientPacketListener connection;
    private static CameraType previousCamera;
    private static long deathStarted;
    private static long receivedAt;
    private static long sequence;
    private static boolean blackFrameRendered;
    private static boolean blackoutSent;
    private static boolean targetFrameRendered;

    private SndSpectatorClient() { }

    public static void receive(State next) {
        Minecraft mc = Minecraft.getInstance();
        if (next.stage() == Stage.CLEAR) { clear(); return; }
        if (mc.player == null || mc.level == null || !Float.isFinite(next.yaw()) || !Float.isFinite(next.pitch())) return;
        boolean fresh = state == null || !state.session().equals(next.session())
                || !state.generation().equals(next.generation()) || state.round() != next.round();
        if (fresh) {
            if (previousCamera == null) previousCamera = mc.options.getCameraType();
            clearCombatKeys(mc);
            sequence = 0;
            blackFrameRendered = false;
            blackoutSent = false;
            deathStarted = next.stage() == Stage.DEATH ? System.nanoTime() : 0;
        }
        if (fresh || state.stage() != next.stage() || state.targetId() != next.targetId()) targetFrameRendered = false;
        state = next;
        connection = mc.getConnection();
        receivedAt = System.nanoTime();
        enforceCamera();
    }

    public static boolean controlled() {
        Minecraft mc = Minecraft.getInstance();
        return state != null && mc.player != null && mc.level != null && mc.getConnection() == connection;
    }

    public static void clear() {
        Minecraft mc = Minecraft.getInstance();
        if (state != null) clearCombatKeys(mc);
        if (state != null && mc.player != null) mc.setCameraEntity(mc.player);
        if (previousCamera != null) mc.options.setCameraType(previousCamera);
        previousCamera = null;
        state = null;
        connection = null;
        deathStarted = receivedAt = sequence = 0;
        blackFrameRendered = blackoutSent = targetFrameRendered = false;
    }

    private static boolean targetReady() {
        Minecraft mc = Minecraft.getInstance();
        if (!controlled()) return false;
        if (state.stage() == Stage.BOMB) {
            // The fixed camera uses the observer's own entity at the position chosen by the server.
            var snapshot = SndBombClientInput.snapshot().orElse(null);
            return mc.getCameraEntity() == mc.player && mc.level.hasChunkAt(mc.player.blockPosition())
                    && snapshot != null && state.roomKey().equals(snapshot.roomKey())
                    && state.round() == SndBombClientInput.number(snapshot, "round", 0)
                    && state.generation().toString().equals(SndBombClientInput.value(snapshot, "generation", ""))
                    && "PLANTED".equals(SndBombClientInput.value(snapshot, "bombState", ""));
        }
        return state.stage() == Stage.FOLLOW
                && mc.level.getEntity(state.targetId()) instanceof Player target
                && target != mc.player && target.isAlive() && !target.isSpectator()
                && mc.getCameraEntity() == target;
    }

    public static void enforceCamera() {
        if (!controlled()) return;
        Minecraft mc = Minecraft.getInstance();
        mc.options.setCameraType(CameraType.FIRST_PERSON);
        mc.player.setShiftKeyDown(false);
        if (state.stage() == Stage.FOLLOW) {
            if (mc.level.getEntity(state.targetId()) instanceof Player target && target != mc.player
                    && target.isAlive() && !target.isSpectator() && mc.getCameraEntity() != target) mc.setCameraEntity(target);
        } else {
            if (mc.getCameraEntity() != mc.player) mc.setCameraEntity(mc.player);
            mc.player.setYRot(state.yaw()); mc.player.yRotO = state.yaw();
            mc.player.setXRot(state.pitch()); mc.player.xRotO = state.pitch();
            mc.player.setYHeadRot(state.yaw()); mc.player.yHeadRotO = state.yaw();
        }
    }

    /** Two seconds held, then a pronounced cubic ease-in toward black. */
    public static float deathOpacity(double elapsedSeconds) {
        double progress = Math.max(0, Math.min(1, (elapsedSeconds - 2) / 2));
        return (float) (progress * progress * progress);
    }

    public static boolean hidesHud() {
        return controlled() && !showingResolvedRound() && (!targetFrameRendered || !targetReady());
    }

    private static boolean showingResolvedRound() {
        return SndBombClientInput.snapshot().filter(snapshot -> "ROUND_RESOLVED".equals(snapshot.phaseKey())
                && state.roomKey().equals(snapshot.roomKey()) && state.round() == SndBombClientInput.number(snapshot, "round", 0)
                && state.generation().toString().equals(SndBombClientInput.value(snapshot, "generation", ""))).isPresent();
    }

    public static boolean watchingBomb() { return controlled() && state.stage() == Stage.BOMB; }

    /** Draw after the world/HUD but before screens, including F1-hidden HUD frames. */
    public static void render() {
        if (!controlled() || showingResolvedRound()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.getOverlay() != null) return;
        if (targetFrameRendered && targetReady()) return;
        GuiGraphics graphics = new GuiGraphics(mc, mc.renderBuffers().bufferSource());
        int width = mc.getWindow().getGuiScaledWidth(), height = mc.getWindow().getGuiScaledHeight();
        if (state.stage() == Stage.DEATH) {
            int alpha = Math.min(255, (int) (deathOpacity((System.nanoTime() - deathStarted) / 1_000_000_000.0) * 255));
            if (alpha > 0) graphics.fill(0, 0, width, height, 300, alpha << 24);
            graphics.flush();
            Component killer = state.killerName().isBlank()
                    ? Component.translatable("hud.codpattern_snd.killer_environment") : Component.literal(state.killerName());
            Component text = Component.translatable("hud.codpattern_snd.killer", killer);
            // The killer label deliberately stays legible above the blackout, including its opaque frame.
            graphics.pose().pushPose();
            graphics.pose().translate(0, 0, 400);
            graphics.drawCenteredString(mc.font, text, width / 2, Math.max(16, height * 3 / 4), SndTheme.LIGHT);
            graphics.pose().popPose();
            graphics.flush();
            if (alpha == 255) blackFrameRendered = true;
        } else {
            graphics.fill(0, 0, width, height, 300, 0xFF000000);
            blackFrameRendered = true;
            // Keep the first fully rendered target frame covered, not just its arrival packet.
            if (targetReady()) targetFrameRendered = true;
        }
        graphics.flush();
        // This layer is inserted after vanilla's HUD depth clear. Leave screens a clean depth buffer.
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void hud(RenderGuiEvent.Pre event) { if (hidesHud()) event.setCanceled(true); }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void nameTag(RenderNameTagEvent event) { if (hidesHud()) event.setResult(Event.Result.DENY); }

    @SubscribeEvent
    public static void renderTick(TickEvent.RenderTickEvent event) {
        if (event.phase == TickEvent.Phase.START) enforceCamera();
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (state == null) return;
        if (!controlled()) { clear(); return; }
        // Room admission packets may follow the first camera packet. Give that ordering a short grace.
        if (System.nanoTime() - receivedAt > 1_000_000_000L
                && !state.roomKey().equals(ClientMatchState.roomContextName())) { clear(); return; }
        if (event.phase == TickEvent.Phase.START) {
            enforceCamera();
            clearCombatKeys(mc);
            mc.options.keyShift.setDown(false);
            mc.options.keyJump.setDown(false);
            while (mc.options.keyTogglePerspective.consumeClick()) { }
            for (var key : mc.options.keyHotbarSlots) while (key.consumeClick()) { }
        } else if (blackFrameRendered && !blackoutSent && (state.stage() == Stage.DEATH || state.stage() == Stage.WAITING)) {
            blackoutSent = true;
            send(0, true);
        }
    }

    private static void send(int direction, boolean ready) {
        if (controlled() && sequence < Long.MAX_VALUE) SndSpectatorNetwork.sendInput(state, ++sequence, direction, ready);
    }

    private static void clearCombatKeys(Minecraft mc) {
        for (var key : new net.minecraft.client.KeyMapping[] {
                mc.options.keyAttack, mc.options.keyUse, mc.options.keyPickItem }) {
            key.setDown(false);
            while (key.consumeClick()) { }
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void mouse(InputEvent.MouseButton.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        if (!controlled() || mc.screen != null) return;
        if (event.getAction() == GLFW.GLFW_PRESS && mc.isWindowActive()
                && (state.stage() == Stage.FOLLOW || state.stage() == Stage.WAITING)) {
            if (event.getButton() == GLFW.GLFW_MOUSE_BUTTON_LEFT) send(-1, false);
            else if (event.getButton() == GLFW.GLFW_MOUSE_BUTTON_RIGHT) send(1, false);
        }
        // Let releases reset MouseHandler's pressed flags as well as the vanilla KeyMapping.
        if (event.getAction() == GLFW.GLFW_PRESS) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void scroll(InputEvent.MouseScrollingEvent event) {
        if (controlled() && Minecraft.getInstance().screen == null) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void interaction(InputEvent.InteractionKeyMappingTriggered event) {
        if (controlled()) { event.setSwingHand(false); event.setCanceled(true); }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void movement(MovementInputUpdateEvent event) {
        if (!controlled()) return;
        var input = event.getInput();
        input.forwardImpulse = input.leftImpulse = 0;
        input.up = input.down = input.left = input.right = input.jumping = input.shiftKeyDown = false;
    }
}
