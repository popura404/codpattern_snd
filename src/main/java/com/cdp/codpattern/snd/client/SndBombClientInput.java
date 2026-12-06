package com.cdp.codpattern.snd.client;

import com.cdp.codpattern.app.match.model.ModePlayerValue;
import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.client.ClientMatchState;
import com.cdp.codpattern.client.ClientModeRuntimeState;
import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.network.SndBombNetwork;
import com.cdp.codpattern.snd.room.SndBomb;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

import java.util.Optional;
import java.util.UUID;

@Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SndBombClientInput {
    private record Session(String room, UUID generation, int round) { }
    private static Session inputSession;
    private static boolean keyHeld;
    private static ClientPacketListener connection;
    private static long sequence;
    private static int heartbeat;
    private static Session pendingMovementSession;
    private static long pendingPressSequence;

    private SndBombClientInput() { }

    public static Optional<ModeRuntimeStateSnapshot> snapshot() {
        String room = ClientMatchState.roomContextName();
        if (room == null || !room.startsWith(SndAddon.GAME_TYPE + "|")) return Optional.empty();
        return ClientModeRuntimeState.snapshot(room).filter(value -> value.roomKey().equals(room));
    }

    public static String value(ModeRuntimeStateSnapshot snapshot, String key, String fallback) {
        ModePlayerValue value = snapshot.playerValues().get(key);
        return value == null ? fallback : value.value();
    }

    public static int number(ModeRuntimeStateSnapshot snapshot, String key, int fallback) {
        try { return Integer.parseInt(value(snapshot, key, Integer.toString(fallback))); }
        catch (NumberFormatException invalid) { return fallback; }
    }

    public static Vec3 position(ModeRuntimeStateSnapshot state, String prefix) {
        // Site coordinates use siteAx/siteAy/siteAz; bomb coordinates use bombX/bombY/bombZ.
        String x = prefix.equals("bomb") ? "X" : "x";
        String y = prefix.equals("bomb") ? "Y" : "y";
        String z = prefix.equals("bomb") ? "Z" : "z";
        try {
            double px = Double.parseDouble(SndBombClientInput.value(state, prefix + x, ""));
            double py = Double.parseDouble(SndBombClientInput.value(state, prefix + y, ""));
            double pz = Double.parseDouble(SndBombClientInput.value(state, prefix + z, ""));
            return Double.isFinite(px) && Double.isFinite(py) && Double.isFinite(pz) ? new Vec3(px, py, pz) : null;
        } catch (NumberFormatException missing) { return null; }
    }

    /** Freeze only movement prediction while waiting for the server to accept or reject a press. */
    public static boolean movementPending() {
        var state = snapshot().orElse(null);
        updatePendingMovement(state, playable(state) ? session(state) : null);
        return pendingMovementSession != null;
    }

    private static boolean playable(ModeRuntimeStateSnapshot state) {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && mc.level != null && state != null
                && "PLAYING".equals(state.phaseKey()) && "true".equals(value(state, "alive", "false"));
    }

    private static void updatePendingMovement(ModeRuntimeStateSnapshot state, Session current) {
        if (pendingMovementSession == null) return;
        if (connection == null || Minecraft.getInstance().getConnection() != connection
                || !pendingMovementSession.equals(current)) {
            clearPendingMovement();
            return;
        }
        try {
            if (Long.parseLong(value(state, "bombInputSequence", "-1")) >= pendingPressSequence) {
                clearPendingMovement();
            }
        } catch (NumberFormatException invalid) {
            // A malformed/missing acknowledgment cannot release a pending movement lock.
        }
    }

    private static void clearPendingMovement() {
        pendingMovementSession = null;
        pendingPressSequence = 0;
    }

    private static Session dropSession(InputConstants.Key key) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != null || !mc.isWindowActive() || connection == null || connection != mc.getConnection()
                || !SndBombKeys.DROP.isActiveAndMatches(key)) return null;
        var state = snapshot().orElse(null);
        return playable(state) && "true".equals(value(state, "bombCarrying", "false")) ? session(state) : null;
    }

    public static boolean usesDropKey(InputConstants.Key key) {
        return dropSession(key) != null;
    }

    @SubscribeEvent
    public static void onKey(InputEvent.Key event) {
        if (event.getAction() == GLFW.GLFW_PRESS) pressDrop(InputConstants.getKey(event.getKey(), event.getScanCode()));
    }

    @SubscribeEvent
    public static void onMouseButton(InputEvent.MouseButton.Post event) {
        if (event.getAction() == GLFW.GLFW_PRESS) pressDrop(InputConstants.Type.MOUSE.getOrCreate(event.getButton()));
    }

    private static void pressDrop(InputConstants.Key key) {
        Session current = dropSession(key);
        if (current == null) return;
        send(current, SndBomb.Input.DROP);
        if (SndBombKeys.INTERACT.isDown() || SndBombKeys.INTERACT.isActiveAndMatches(key)) {
            // A held or shared interact key must be released before it can pick the bomb back up.
            inputSession = current;
            keyHeld = true;
            heartbeat = 0;
        }
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        Minecraft mc = Minecraft.getInstance();
        var snapshot = snapshot().orElse(null);
        boolean playable = playable(snapshot);
        if (mc.getConnection() != connection) {
            connection = mc.getConnection();
            inputSession = null;
            keyHeld = false;
            sequence = 0;
            heartbeat = 0;
            clearPendingMovement();
        }
        Session current = playable ? session(snapshot) : null;
        updatePendingMovement(snapshot, current);
        if (event.phase == TickEvent.Phase.START) {
            // F is vanilla's offhand-swap default. In this room it must not also swap a gun
            // while beginning an objective interaction; keep normal vanilla behavior elsewhere.
            if (playable && mc.screen == null && SndBombKeys.INTERACT.isDown()
                    && SndBombKeys.INTERACT.getKey().equals(mc.options.keySwapOffhand.getKey())) {
                while (mc.options.keySwapOffhand.consumeClick()) { }
            }
            return;
        }
        boolean validContext = current != null && mc.screen == null && mc.isWindowActive();
        if (inputSession != null && (!validContext || !inputSession.equals(current))) {
            send(inputSession, SndBomb.Input.CANCEL);
            inputSession = null;
            keyHeld = false;
            heartbeat = 0;
        }
        if (!validContext || connection == null) return;
        boolean held = SndBombKeys.INTERACT.isDown();
        if (!held) {
            if (keyHeld) {
                send(inputSession, SndBomb.Input.RELEASE);
                keyHeld = false;
                heartbeat = 0;
                // Keep the session so a GUI/focus/context change can cancel the server's
                // release grace immediately. Only the server decides when that grace expires.
            }
            return;
        }
        if (!keyHeld) {
            inputSession = current;
            keyHeld = true;
            heartbeat = 0;
            // The prompt may be older than the player's latest position or the planted state.
            // Every press waits for its immediate server acknowledgment before allowing movement.
            send(inputSession, SndBomb.Input.PRESS, true);
        } else if (++heartbeat >= 4) {
            heartbeat = 0;
            send(inputSession, SndBomb.Input.HOLD);
        }
    }

    private static Session session(ModeRuntimeStateSnapshot state) {
        try {
            int round = number(state, "round", 0);
            if (round <= 0) return null;
            return new Session(state.roomKey(), UUID.fromString(value(state, "generation", "")), round);
        } catch (IllegalArgumentException invalid) { return null; }
    }

    private static long send(Session session, SndBomb.Input action) {
        return send(session, action, false);
    }

    private static long send(Session session, SndBomb.Input action, boolean lockMovement) {
        if (connection == null || session == null || sequence == Long.MAX_VALUE) return -1;
        long sentSequence = ++sequence;
        if (lockMovement) {
            // PRESS is sent at tick END, after this tick's ordinary movement packet. Lock
            // before sending so no subsequent local physics step can advance past its anchor.
            pendingMovementSession = session;
            pendingPressSequence = sentSequence;
        }
        SndBombNetwork.send(session.room, session.generation, session.round, sentSequence, action);
        return sentSequence;
    }
}
