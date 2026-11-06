package com.cdp.codpattern.snd.client;

import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.snd.SndAddon;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.sound.SoundEvent.SoundSourceEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.concurrent.CompletableFuture;

/** Follow the recipient's published fuse, including while spectating. */
@Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, value = Dist.CLIENT)
public final class SndC4Countdown {
    // The recording is 38.91 seconds. Longer fuses repeat its first slow beat before the full track.
    private static final int TRACK_TICKS = 778;
    private static final float VOLUME = 0.9f;
    private static final ResourceLocation TRACK = ResourceLocation.fromNamespaceAndPath(SndAddon.MOD_ID, "c4.countdown");
    private static final ResourceLocation LEAD = ResourceLocation.fromNamespaceAndPath(SndAddon.MOD_ID, "c4.countdown_lead");

    private record Plant(ClientLevel level, String room, String generation, int round, Vec3 point) { }
    private static Plant plant;
    private static ModeRuntimeStateSnapshot lastSnapshot;
    private static volatile CountdownSound sound;
    private static long deadline, playbackDeadline, retryAfter;

    private SndC4Countdown() { }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        var state = mc.level == null || mc.player == null ? null : SndBombClientInput.snapshot().orElse(null);
        if (state == null || !"PLAYING".equals(state.phaseKey())
                || !"PLANTED".equals(SndBombClientInput.value(state, "bombState", ""))
                || !mc.level.dimension().location().toString().equals(SndBombClientInput.value(state, "mapDimension", ""))) {
            stop(mc);
            plant = null;
            lastSnapshot = null;
            return;
        }
        long now = mc.level.getGameTime();
        if (state != lastSnapshot || plant == null || plant.level != mc.level) {
            Vec3 point = SndBombClientInput.position(state, "bomb");
            if (point == null) {
                stop(mc);
                plant = null;
                return;
            }
            var next = new Plant(mc.level, state.roomKey(), SndBombClientInput.value(state, "generation", ""),
                    SndBombClientInput.number(state, "round", 0), point);
            if (!next.equals(plant)) stop(mc);
            plant = next;
            lastSnapshot = state;
            deadline = now + SndBombClientInput.number(state, "fuseRemaining", 0);
        }
        long remaining = deadline - now;
        if (remaining <= 0) {
            stop(mc);
            return;
        }
        boolean lead = remaining > TRACK_TICKS;
        if (sound != null && sound.isLooping() == lead && (lead || Math.abs(deadline - playbackDeadline) < 20)
                && (now < retryAfter || remaining <= 2 || mc.getSoundManager().isActive(sound))) return;
        stop(mc);
        sound = new CountdownSound(plant.point, lead, lead ? 0 : TRACK_TICKS - (int) remaining);
        mc.getSoundManager().play(sound);
        playbackDeadline = deadline;
        retryAfter = now + 20;
    }

    private static void stop(Minecraft mc) {
        var old = sound;
        sound = null;
        if (old != null) mc.getSoundManager().stop(old);
    }

    @SubscribeEvent
    public static void onSourceStarted(SoundSourceEvent event) {
        // The audio thread can finish loading a stream after the client has already stopped or replaced it.
        if (event.getSound() instanceof CountdownSound started && started != sound) event.getChannel().stop();
    }

    private static final class CountdownSound extends SimpleSoundInstance {
        private final int offsetTicks;

        private CountdownSound(Vec3 point, boolean lead, int offsetTicks) {
            super(lead ? LEAD : TRACK, SoundSource.BLOCKS, VOLUME, 1, SoundInstance.createUnseededRandom(), lead, 0,
                    Attenuation.LINEAR, point.x, point.y, point.z, false);
            this.offsetTicks = offsetTicks;
        }

        @Override
        public CompletableFuture<AudioStream> getStream(SoundBufferLibrary library, Sound clip, boolean looping) {
            var stream = super.getStream(library, clip, looping);
            if (offsetTicks == 0) return stream;
            return stream.thenApplyAsync(audio -> {
                // Seek on the decoder thread. Vorbis reads end on packet boundaries.
                var format = audio.getFormat();
                long bytes = Math.round(offsetTicks * (double) format.getFrameRate() / 20) * format.getFrameSize();
                try {
                    while (bytes > 0) {
                        int skipped = audio.read((int) Math.min(bytes, 65536)).remaining();
                        if (skipped == 0) break;
                        bytes -= skipped;
                    }
                    return audio;
                } catch (IOException failure) {
                    try { audio.close(); } catch (IOException closing) { failure.addSuppressed(closing); }
                    throw new UncheckedIOException(failure);
                }
            }, Util.backgroundExecutor());
        }
    }
}
