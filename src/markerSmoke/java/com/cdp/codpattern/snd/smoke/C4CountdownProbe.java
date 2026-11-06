package com.cdp.codpattern.snd.smoke;

import com.cdp.codpattern.app.match.model.ModePlayerValue;
import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.client.ClientMatchState;
import com.cdp.codpattern.client.ClientModeRuntimeState;
import com.cdp.codpattern.snd.SndAddon;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.sound.PlayStreamingSourceEvent;
import net.minecraftforge.client.event.sound.SoundEvent.SoundSourceEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;

/** Feed recipient snapshots through the regular client tick and observe the actual OpenAL source starts. */
@Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, value = Dist.CLIENT)
public final class C4CountdownProbe {
    static final boolean ENABLED = Boolean.getBoolean("snd.probe.countdown");
    private static final String MAIN = SndAddon.MOD_ID + ":c4.countdown";
    private static final String LEAD = SndAddon.MOD_ID + ":c4.countdown_lead";
    private static final String GENERATION = UUID.randomUUID().toString();
    private record Start(SoundInstance sound, boolean streaming, boolean playing) {}
    private static final List<Start> starts = new CopyOnWriteArrayList<>();
    private static Vec3 bomb;
    private static int tick;
    private static CompletableFuture<Double> shortSeconds;

    @SubscribeEvent
    public static void started(SoundSourceEvent event) {
        if (!ENABLED) return;
        String id = event.getSound().getLocation().toString();
        if (id.equals(MAIN) || id.equals(LEAD)) {
            starts.add(new Start(event.getSound(), event instanceof PlayStreamingSourceEvent, event.getChannel().playing()));
        }
    }

    static boolean tick(Minecraft mc, String room) {
        tick++;
        if (tick == 1) {
            mc.setScreen(null);
            ClientMatchState.setRoomContext(room);
            mc.options.getSoundSourceOptionInstance(SoundSource.MASTER).set(1d);
            mc.options.getSoundSourceOptionInstance(SoundSource.BLOCKS).set(1d);
            bomb = mc.player.position().add(2.25, .25, 1.75);
        }
        if (tick < 20) {
            publish(mc, room, 1, "PLAYING", "UNPLANTED", 0);
        } else if (tick < 70) {
            if (tick == 20) require(starts.isEmpty(), "C4 played before planting");
            publish(mc, room, 1, "PLAYING", "PLANTED", 200 - (tick - 20));
            if (shortSeconds == null && !starts.isEmpty()) {
                var started = verify(0, MAIN, true);
                shortSeconds = decodedDuration(mc, started.sound());
            }
        } else if (tick < 95) {
            if (tick == 70) {
                require(starts.size() == 1 && mc.getSoundManager().isActive(verify(0, MAIN, true).sound()),
                        "Expected a single active short-fuse source after 50 planted snapshots, got " + starts);
            }
            publish(mc, room, 1, "PLAYING", "DEFUSED", 0);
        } else if (tick < 200) {
            if (tick == 95) {
                require(!mc.getSoundManager().isActive(starts.get(0).sound()), "Defused C4 kept playing");
                require(shortSeconds != null && shortSeconds.isDone(), "Short-fuse PCM stream did not decode");
                double seconds = shortSeconds.join();
                require(seconds > 9.5 && seconds < 10.2, "10-second fuse yielded " + seconds + " seconds of PCM");
            }
            // 42s starts in the slow repeating lead, then crosses the full recording's ~39s duration.
            publish(mc, room, 2, "PLAYING", "PLANTED", 840 - (tick - 95));
            if (tick == 135) {
                require(starts.size() == 2 && mc.getSoundManager().isActive(verify(1, LEAD, false).sound()),
                        "Expected active long-fuse lead, got " + starts);
            }
        } else {
            if (tick == 200) {
                require(starts.size() == 3 && mc.getSoundManager().isActive(verify(2, MAIN, true).sound()),
                        "Expected one transition from lead to countdown, got " + starts);
                require(!mc.getSoundManager().isActive(starts.get(1).sound()), "Lead overlapped main countdown");
            }
            // Leave stale PLANTED data in the final view so the phase guard must stop the active source.
            publish(mc, room, 2, "ROUND_END", "PLANTED", 730);
            if (tick == 225) {
                require(starts.size() == 3 && !mc.getSoundManager().isActive(starts.get(2).sound()),
                        "Round result failed to stop the active countdown");
                return true;
            }
        }
        return false;
    }

    private static Start verify(int index, String id, boolean streaming) {
        var started = starts.get(index);
        var sound = started.sound();
        require(id.equals(sound.getLocation().toString()) && started.streaming() == streaming && started.playing()
                        && !sound.isRelative() && sound.getAttenuation() == SoundInstance.Attenuation.LINEAR
                        && sound.getSource() == SoundSource.BLOCKS && Math.abs(sound.getVolume() - .9f) < .001f
                        && sound.getSound().getAttenuationDistance() == 32
                        && bomb.distanceToSqr(sound.getX(), sound.getY(), sound.getZ()) < .000001,
                "Expected an audible, positioned " + id + " at " + bomb + ", got " + started);
        return started;
    }

    // Open the same resolved sound through Forge's stream API. A whole-file restart would decode ~39s here.
    private static CompletableFuture<Double> decodedDuration(Minecraft mc, SoundInstance sound) {
        return sound.getStream(new SoundBufferLibrary(mc.getResourceManager()), sound.getSound(), false)
                .thenApplyAsync(stream -> {
                    try (stream) {
                        var format = stream.getFormat();
                        long bytes = 0;
                        int read;
                        while ((read = stream.read(65_536).remaining()) > 0) bytes += read;
                        return bytes / (double) format.getFrameSize() / format.getFrameRate();
                    } catch (Exception e) { throw new CompletionException(e); }
                });
    }

    private static void publish(Minecraft mc, String room, int round, String phase, String state, int remaining) {
        var values = new HashMap<String, ModePlayerValue>();
        values.put("mapDimension", ModePlayerValue.ofString(mc.level.dimension().location().toString()));
        values.put("generation", ModePlayerValue.ofString(GENERATION));
        values.put("round", ModePlayerValue.ofInt(round));
        values.put("bombState", ModePlayerValue.ofString(state));
        values.put("fuseRemaining", ModePlayerValue.ofInt(remaining));
        if (state.equals("PLANTED")) {
            values.put("bombSite", ModePlayerValue.ofString("A"));
            values.put("bombX", ModePlayerValue.ofDouble(bomb.x));
            values.put("bombY", ModePlayerValue.ofDouble(bomb.y));
            values.put("bombZ", ModePlayerValue.ofDouble(bomb.z));
        }
        ClientModeRuntimeState.update(new ModeRuntimeStateSnapshot(room, phase, remaining, List.of(), values, List.of(), tick));
    }

    static String summary() {
        return "Passed: positional BLOCKS audio at 90% volume; single short-fuse stream; decoded tail seconds="
                + (shortSeconds == null || !shortSeconds.isDone() || shortSeconds.isCompletedExceptionally()
                    ? "unavailable" : shortSeconds.join())
                + "; stopped on DEFUSED; long fuse lead -> main; stopped on ROUND_END; OpenAL starts=" + starts.size();
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }
}
