package com.github.xandergos.terraindiffusionmc.client.ambient;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

import java.util.List;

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
    private final SoundPhysicsLink.Out out = new SoundPhysicsLink.Out();
    /** Where the sound comes from when it is played nearer by, as a wide water is; null: its own place. */
    Vec3 origin;
    /** What it stands for lies at these places (null: at that one), and reaches this far to the sides of them (blocks). */
    List<double[]> spots;
    double wide;
    /** With walls between, how much of it is seen past them or through an opening, as a loudness; 1 where nothing or all is hidden. */
    float seen = 1f;
    private float eased = 1f;
    /** Where the rays started last. */
    Vec3 rays;
    /** The tick it was last worked out, -1: not yet. */
    volatile long asked = -1;
    /** Whether walls hid all of it then, and whether that has changed since. */
    boolean hidden, due;
    /** What that was found with: the count of changed blocks, the ear's place, its own. */
    int looked;
    Vec3 eye = Vec3.ZERO, place = Vec3.ZERO;
    /** What that mod's filter leaves of it, loudness and high sounds (dB): as it is now, and as it is to be; for the sound thread. */
    float[] now, wanted;
    volatile boolean shifting;
    /** The ear's place then, and whether the link knows this sound. */
    Vec3 ear = Vec3.ZERO;
    boolean listed;
    private boolean fresh;

    protected PlacedSound(SoundEvent event, SoundSource source) {
        super(event, source, SoundInstance.createUnseededRandom());
    }

    /** What the sound does in a tick. */
    protected abstract void move();

    @Override
    public final void tick() {
        SoundPhysicsLink.list(this);
        move();
        eased += (seen - eased) * 0.15f;
        Vec3 f = found;
        if (f == null && bend == null) return;
        Vec3 to = f == null ? Vec3.ZERO : f;
        bend = fresh || bend == null || bend.distanceToSqr(to) < 0.01 ? to : bend.lerp(to, 0.35);
        fresh = false;
    }

    /** Where the water or the leaves are that it stands for; its own place lies nearer to the ear. */
    final void from(double x, double y, double z, List<double[]> spots, double wide) {
        origin = new Vec3(x, y, z);
        this.spots = spots;
        this.wide = wide;
    }

    /** (The engine does not know its volume before it plays.) */
    final boolean silent() {
        return volume < 0.01f;
    }

    final float seen() {
        return eased;
    }

    /** Before it starts: where it is heard from, and what the engine is told while it starts. */
    final void begin(Vec3 heard, Vec3 told) {
        found = heard;
        bend = told;
        fresh = true;
    }

    /** Puts a sound of which only the direction is known out under the sky ({@link SoundPhysicsLink.Out}). */
    protected final Vec3 outside(ClientLevel level, double ex, double ey, double ez, double dx, double dy, double dz) {
        wide = SoundPhysicsLink.Out.WIDE;
        return out.at(level, ex, ey, ez, dx, dy, dz);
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
