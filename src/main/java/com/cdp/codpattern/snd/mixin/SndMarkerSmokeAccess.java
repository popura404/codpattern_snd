package com.cdp.codpattern.snd.mixin;

import com.cdp.codpattern.client.MarkerSmoke;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Use the same particle snapshot and line-of-sight test as the main mod. */
@Mixin(value = MarkerSmoke.class, remap = false)
public interface SndMarkerSmokeAccess {
    @Invoker("snapshot")
    static MarkerSmoke snd$snapshot(ParticleEngine engine) {
        throw new AssertionError();
    }

    @Invoker("obscures")
    boolean snd$obscures(Vec3 eye, Vec3 target);
}
