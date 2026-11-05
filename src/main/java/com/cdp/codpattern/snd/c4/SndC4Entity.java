package com.cdp.codpattern.snd.c4;

import com.cdp.codpattern.snd.room.SndBomb;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;

import java.util.UUID;

/**
 * Transient server scene projection of one room-owned ground/planted objective.
 * Clients render only their recipient-filtered snapshot, never this entity's tracking packets.
 */
public final class SndC4Entity extends Entity {
    private SndBomb owner;
    private String roomKey = "";
    private UUID generation;
    private int round;
    private boolean planted;

    public SndC4Entity(EntityType<? extends SndC4Entity> type, Level level) {
        super(type, level);
        noPhysics = true;
        setNoGravity(true);
        setInvulnerable(true);
    }

    public void bind(SndBomb owner, String roomKey, UUID generation, int round, boolean planted) {
        this.owner = owner;
        this.roomKey = roomKey;
        this.generation = generation;
        this.round = round;
        this.planted = planted;
    }

    public String roomKey() { return roomKey; }
    public UUID generation() { return generation; }
    public int round() { return round; }
    public boolean planted() { return planted; }

    @Override
    public void tick() {
        if (!level().isClientSide && (owner == null || !owner.ownsVisualEntity(this))) discard();
    }

    /** A zero tracking radius alone still permits a colocated player; the explicit gate is required. */
    @Override
    public boolean broadcastToPlayer(ServerPlayer player) { return false; }

    @Override
    public boolean shouldBeSaved() { return false; }

    @Override
    public boolean canChangeDimensions() { return false; }

    @Override
    public boolean isPickable() { return false; }

    @Override
    public boolean isPushable() { return false; }

    @Override
    public boolean hurt(DamageSource source, float amount) { return false; }

    @Override
    protected void defineSynchedData() { }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        // Neither NBT nor /summon may restore a live objective or its room ownership.
        owner = null;
        roomKey = "";
        generation = null;
        round = 0;
        planted = false;
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) { }
}
