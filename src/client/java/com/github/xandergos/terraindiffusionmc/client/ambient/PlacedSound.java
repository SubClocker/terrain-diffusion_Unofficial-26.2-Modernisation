package com.github.xandergos.terraindiffusionmc.client.ambient;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/**
 * A sound of this mod with a place in the world. With the mod Sound Physics Remastered it is heard from where its rays find
 * the way round a corner ({@link SoundPhysicsLink}): {@code x, y, z} stay the sound's own place, and the engine, which asks for
 * the place every tick, is told the one round the corner.
 */
public abstract class PlacedSound extends AbstractTickableSoundInstance {
    /** From its own place to where it was last found to be heard from, null: there; set on the sound thread. */
    volatile Vec3 found;
    /** The same as told to the engine: it goes over there within a few ticks. */
    private Vec3 bend;
    /** Height over the ear of a sound known by its direction only ({@link #outside}). */
    private double lift = Double.NaN;
    /** The tick it was last worked out, -1: not yet. */
    volatile long asked = -1;
    /** The ear's place then, and whether the link knows this sound. */
    Vec3 ear = Vec3.ZERO;
    boolean listed;

    protected PlacedSound(SoundEvent event, SoundSource source) {
        super(event, source, SoundInstance.createUnseededRandom());
    }

    /** What the sound does in a tick. */
    protected abstract void move();

    @Override
    public final void tick() {
        SoundPhysicsLink.list(this);
        move();
        Vec3 f = found;
        if (f == null && bend == null) return;
        Vec3 to = f == null ? Vec3.ZERO : f;
        bend = bend == null || bend.distanceToSqr(to) < 0.01 ? to : bend.lerp(to, 0.35);
    }

    /** Hears it from here at once, before it starts. */
    final void begin(Vec3 from) {
        found = bend = from;
    }

    /**
     * Puts a sound of which only the direction is known out under the sky ({@link SoundPhysicsLink#OUT} blocks off, over
     * whatever stands or rises there), so that walls are between; its height changes slowly as one walks.
     */
    protected final Vec3 outside(ClientLevel level, double ex, double ey, double ez, double dx, double dy, double dz) {
        double px = ex + dx * SoundPhysicsLink.OUT, py = ey + dy * SoundPhysicsLink.OUT, pz = ez + dz * SoundPhysicsLink.OUT;
        int bx = (int) Math.floor(px), bz = (int) Math.floor(pz);
        if (level.hasChunk(bx >> 4, bz >> 4)) py = Math.max(py, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz) + 1.5);
        lift = Double.isNaN(lift) ? py - ey : lift + (py - ey - lift) * 0.1;
        return new Vec3(px, ey + lift, pz);
    }

    @Override
    public double getX() {
        return bend == null || relative ? x : x + bend.x;
    }

    @Override
    public double getY() {
        return bend == null || relative ? y : y + bend.y;
    }

    @Override
    public double getZ() {
        return bend == null || relative ? z : z + bend.z;
    }

    @Override
    public Identifier getIdentifier() {
        return SoundPhysicsLink.name(identifier);
    }

    /** Its own place. */
    final double x() {
        return x;
    }

    final double y() {
        return y;
    }

    final double z() {
        return z;
    }

    /** The name it has in sounds.json. */
    public final Identifier event() {
        return identifier;
    }
}
