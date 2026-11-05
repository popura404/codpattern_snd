package com.cdp.codpattern.snd.client;

import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.client.SndBombFirstPersonPose.Action;
import com.cdp.codpattern.snd.client.SndBombFirstPersonPose.Phase;
import com.cdp.codpattern.snd.client.render.SndC4Renderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.UUID;

/** Presentation only: objective ownership, progress and success remain server authoritative. */
@Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SndBombFirstPerson {
    private static final float USE_SECONDS = 4.9f;
    private static final float DEFUSE_FROM = 2.0f;
    private static final float DEFUSE_TO = 4.3f;
    private static final int MAX_EXTRAPOLATION_TICKS = 10;
    private static final int DRAW_TICKS = 3;
    private static final int CANCEL_TICKS = 4;
    private static final int COMPLETE_TICKS = 5;

    private record Session(String room, UUID generation, int round) { }
    private record Operation(Session session, Action action, long started) { }

    private static ClientPacketListener connection;
    private static Session session;
    private static Operation operation;
    private static Operation blockedOperation;
    private static Phase phase = Phase.HIDDEN;
    private static long clientTick;
    private static long seenRevision = Long.MIN_VALUE;
    private static long snapshotReceivedTick;
    private static int selectedSlot;
    private static int releasedTicks;
    private static float previousSeconds;
    private static float seconds;
    private static float previousVisibility;
    private static float visibility;
    private static int exitTicks;
    private static float exitSeconds;
    private static float exitVisibility;

    private SndBombFirstPerson() { }

    /** No input is sent and no gameplay state is changed when sampling the current presentation. */
    public static SndBombFirstPersonPose currentPose(float partialTick) {
        if (phase == Phase.HIDDEN || operation == null) return SndBombFirstPersonPose.HIDDEN;
        float partial = Mth.clamp(partialTick, 0, 1);
        return new SndBombFirstPersonPose(phase, operation.action(),
                Mth.lerp(partial, previousSeconds, seconds),
                Mth.lerp(partial, previousVisibility, visibility), operation.started());
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        clientTick++;
        previousSeconds = seconds;
        previousVisibility = visibility;

        if (connection != mc.getConnection()) {
            connection = mc.getConnection();
            clear();
        }
        var snapshot = SndBombClientInput.snapshot().orElse(null);
        Session incomingSession = readSession(snapshot);
        if (mc.player == null || mc.level == null || connection == null || incomingSession == null
                || !value(snapshot, "mapDimension").equals(mc.level.dimension().location().toString())) {
            clear();
            return;
        }
        if (!incomingSession.equals(session)) {
            clear();
            session = incomingSession;
        }
        if (mc.player.isSpectator() || !mc.player.isAlive() || !value(snapshot, "alive").equals("true")) {
            clearPresentation();
            return;
        }
        if (snapshot.revision() != seenRevision) {
            seenRevision = snapshot.revision();
            snapshotReceivedTick = clientTick;
        }

        Action incomingAction = action(snapshot);
        int progress = Math.max(0, SndBombClientInput.number(snapshot, "actionProgress", 0));
        int total = SndBombClientInput.number(snapshot, "actionTotal", 0);
        // The server uses the same clock for snapshot.revision and actionProgress. This
        // identity survives release grace and changes when a canceled action really restarts.
        Operation incoming = incomingAction == Action.NONE || total <= 0 ? null
                : new Operation(session, incomingAction, snapshot.revision() - Math.min(progress, total));
        boolean usableContext = mc.screen == null && mc.isWindowActive();
        boolean changedSlot = operation != null && phase == Phase.ACTIVE
                && mc.player.getInventory().selected != selectedSlot;

        if (completed(snapshot) && (phase == Phase.ACTIVE || phase == Phase.CANCELING)) {
            withdraw(true);
        } else if (!usableContext || changedSlot) {
            if (incoming != null) blockedOperation = incoming;
            if (phase == Phase.ACTIVE) withdraw(false);
        } else if (incoming == null) {
            if (phase == Phase.ACTIVE) withdraw(completed(snapshot));
        } else if (!incoming.equals(blockedOperation)) {
            if (phase == Phase.HIDDEN) {
                begin(incoming, mc.player.getInventory().selected, animationTime(incomingAction, progress, total));
            } else if (phase == Phase.ACTIVE && !incoming.equals(operation)) {
                // Finish withdrawing the old pose before showing a newly started operation.
                // Its next snapshot still carries the new server start, so it cannot be lost.
                withdraw(false);
            }
        }

        if (phase == Phase.ACTIVE) {
            releasedTicks = SndBombKeys.INTERACT.isDown() ? 0 : releasedTicks + 1;
            // Presentation need not wait up to ten ticks for the next room snapshot.
            // This only withdraws the model; the server still owns release grace and progress.
            if (releasedTicks >= 2) withdraw(false);
        } else releasedTicks = 0;

        if (phase == Phase.ACTIVE && operation != null && operation.equals(incoming)
                && !operation.equals(blockedOperation) && usableContext && !changedSlot) {
            float elapsed = Math.min(MAX_EXTRAPOLATION_TICKS, Math.max(0, clientTick - snapshotReceivedTick));
            float sampled = animationTime(operation.action(), progress + elapsed, total);
            // Packet timing corrections within one operation must not rewind the authored clip.
            seconds = Math.max(seconds, sampled);
            visibility = Math.min(1, visibility + 1f / DRAW_TICKS);
        } else if (phase == Phase.CANCELING || phase == Phase.COMPLETING) {
            advanceWithdrawal();
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void renderHand(RenderHandEvent event) {
        Minecraft mc = Minecraft.getInstance();
        var pose = currentPose(event.getPartialTick());
        if (!pose.overridesHands() || mc.player == null || mc.player.isSpectator()
                || !mc.options.getCameraType().isFirstPerson()) return;
        // TaCZ handles RenderHandEvent at NORMAL without receiveCanceled. Cancel both
        // vanilla hand passes here, then draw the authored device and its two hands once.
        event.setCanceled(true);
        if (event.getHand() != InteractionHand.MAIN_HAND || pose.visibility() <= 0) return;
        var matrices = event.getPoseStack();
        matrices.pushPose();
        try {
            SndC4Renderer.renderFirstPerson(matrices, event.getMultiBufferSource(), event.getPackedLight(),
                    pose.animationSeconds(), pose.visibility(), pose.defusing());
        } finally { matrices.popPose(); }
    }

    private static void begin(Operation next, int slot, float atSeconds) {
        operation = next;
        phase = Phase.ACTIVE;
        selectedSlot = slot;
        releasedTicks = 0;
        previousSeconds = seconds = atSeconds;
        previousVisibility = visibility = 0;
        exitTicks = 0;
    }

    private static void withdraw(boolean success) {
        if (operation == null || (phase != Phase.ACTIVE && !(success && phase == Phase.CANCELING))) return;
        blockedOperation = operation;
        phase = success ? Phase.COMPLETING : Phase.CANCELING;
        exitTicks = 0;
        exitSeconds = seconds;
        exitVisibility = visibility;
        releasedTicks = 0;
    }

    private static void advanceWithdrawal() {
        int duration = phase == Phase.COMPLETING ? COMPLETE_TICKS : CANCEL_TICKS;
        float progress = Mth.clamp(++exitTicks / (float) duration, 0, 1);
        float smooth = progress * progress * (3 - 2 * progress);
        visibility = exitVisibility * (1 - smooth);
        // Cancellation keeps the exact interrupted pose; success finishes the authored
        // placement/hand release while lowering it out of view.
        if (phase == Phase.COMPLETING) {
            float finish = operation.action() == Action.PLANT ? USE_SECONDS : DEFUSE_TO;
            seconds = Mth.lerp(smooth, exitSeconds, finish);
        }
        if (exitTicks >= duration) {
            phase = Phase.HIDDEN;
            operation = null;
            previousVisibility = visibility = 0;
        }
    }

    private static boolean completed(ModeRuntimeStateSnapshot snapshot) {
        if (operation == null) return false;
        return operation.action() == Action.PLANT ? value(snapshot, "bombState").equals("PLANTED")
                : value(snapshot, "roundReason").equals("defused");
    }

    private static Action action(ModeRuntimeStateSnapshot snapshot) {
        if (!snapshot.phaseKey().equals("PLAYING") || !value(snapshot, "interacting").equals("true")) return Action.NONE;
        return switch (value(snapshot, "action")) {
            case "PLANT" -> Action.PLANT;
            case "DEFUSE" -> Action.DEFUSE;
            default -> Action.NONE;
        };
    }

    private static float animationTime(Action action, float progress, int total) {
        float ratio = Mth.clamp(progress / Math.max(1, total), 0, 1);
        return action == Action.DEFUSE ? Mth.lerp(ratio, DEFUSE_FROM, DEFUSE_TO) : ratio * USE_SECONDS;
    }

    private static Session readSession(ModeRuntimeStateSnapshot snapshot) {
        if (snapshot == null) return null;
        try {
            int round = SndBombClientInput.number(snapshot, "round", 0);
            if (round <= 0) return null;
            return new Session(snapshot.roomKey(), UUID.fromString(value(snapshot, "generation")), round);
        } catch (IllegalArgumentException invalid) { return null; }
    }

    private static String value(ModeRuntimeStateSnapshot snapshot, String key) {
        return SndBombClientInput.value(snapshot, key, "");
    }

    private static void clearPresentation() {
        phase = Phase.HIDDEN;
        operation = null;
        blockedOperation = null;
        previousSeconds = seconds = 0;
        previousVisibility = visibility = 0;
        exitTicks = 0;
        releasedTicks = 0;
    }

    private static void clear() {
        clearPresentation();
        session = null;
        seenRevision = Long.MIN_VALUE;
        snapshotReceivedTick = clientTick;
    }
}
