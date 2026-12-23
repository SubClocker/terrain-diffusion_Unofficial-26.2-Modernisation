package com.github.xandergos.terraindiffusionmc.client.ambient;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

/**
 * One positional ambient sound, kept playing while it is heard and eased every tick towards the
 * volume, pitch and place the handler sets: it fades in over about a second, glides at most a
 * quarter block per tick when its cluster moves, and fades out before it stops. Positional ones
 * use vanilla's linear distance law over the range in sounds.json (their volume stays at most 1,
 * so the range does not grow); directional ones (the distant surf, the wind from its direction)
 * are placed a few blocks from the ear towards their source with no distance law, their level
 * computed by the handler.
 */
final class Emitter extends PlacedSound {
    final AmbientMix.Cat cat;
    final long key;
    final SoundEvent event;
    final boolean positional;
    /** Volume and pitch the handler wants (before occlusion), and where. */
    float target, targetPitch = 1f;
    double tx, ty, tz;
    /** Smoothed occlusion and the tick it was last measured. */
    float occ;
    long occAt = -1000;
    /** Gain and pitch factor of occlusion and shelter, applied each tick. */
    float occGain = 1f, occPitch = 1f;
    /** The mod Sound Physics Remastered works on it: walls are its business, and those two only say what is worth playing. */
    boolean physics;
    /** Ticks played (as the engine ticks it), ticks since it was started, ticks the engine has not had it, ticks it was inaudible. */
    int age, life, inactive, quiet;
    /** Last audibility (for selection and the status command). */
    float audible;
    boolean fading;
    /** Variant chosen with hysteresis (leaves: needles/strong bits, river: event). */
    int variant;
    /** Its level, pitch and place are taken as they are set (the surf's: they are eased where they are made). */
    boolean direct;
    private final float fadeIn;

    Emitter(AmbientMix.Cat cat, long key, SoundEvent event, SoundSource source, boolean positional, boolean looping) {
        super(event, source);
        this.cat = cat;
        this.key = key;
        this.event = event;
        this.positional = positional;
        this.looping = looping;
        this.delay = 0;
        this.volume = 0f;
        this.pitch = 1f;
        this.relative = false;
        this.attenuation = positional ? SoundInstance.Attenuation.LINEAR : SoundInstance.Attenuation.NONE;
        this.fadeIn = looping ? 0.05f : 1f;
    }

    /** Places the sound at once (before it starts). */
    void snap(double x, double y, double z) {
        this.x = tx = x;
        this.y = ty = y;
        this.z = tz = z;
        this.pitch = targetPitch * walledPitch();
    }

    /** A sound known by its direction only, for Sound Physics: out under the sky. */
    void toward(ClientLevel level, double ex, double ey, double ez, double dx, double dy, double dz) {
        Vec3 p = outside(level, ex, ey, ez, dx, dy, dz);
        tx = p.x;
        ty = p.y;
        tz = p.z;
    }

    /** Where the water or the leaves are that it stands for: its own place lies nearer to the ear. */
    void from(AmbientClusters.Cluster k) {
        if (k != null) from(k.x, k.y, k.z, k.spots, 4);
    }

    /** A one-shot at a fixed volume. */
    void fixed(float v) {
        this.volume = Math.max(0f, Math.min(1f, v));
        this.target = this.volume;
    }

    @Override
    public boolean canStartSilent() {
        return true;
    }

    /** What walls and shelter leave of it, as far as this mod sees to that. */
    float walled() {
        return physics ? seen() : occGain;
    }

    float walledPitch() {
        return physics ? 1f : occPitch;
    }

    @Override
    protected void move() {
        age++;
        if (!looping) return;   // one-shots play as they started
        if (direct && !fading) {
            volume = Math.max(0f, Math.min(1f, target * walled()));
            pitch = Math.max(0.5f, Math.min(2f, targetPitch * walledPitch()));
            x = tx;
            y = ty;
            z = tz;
            return;
        }
        float goal = fading ? 0f : Math.max(0f, Math.min(1f, target * walled()));
        float rate = goal > volume ? (age < 30 ? fadeIn : 0.06f) : fading ? 0.04f : 0.035f;
        volume += (goal - volume) * rate;
        if (volume < 1e-4f && goal <= 0f) volume = 0f;
        pitch += (Math.max(0.5f, Math.min(2f, targetPitch * walledPitch())) - pitch) * 0.05f;
        if (positional) {
            x = glide(x, tx);
            y = glide(y, ty);
            z = glide(z, tz);
        } else {
            x = tx;
            y = ty;
            z = tz;
        }
        if (fading && volume < 1e-3f) stop();
    }

    private static double glide(double from, double to) {
        double d = to - from;
        return Math.abs(d) <= 0.25 ? to : from + Math.signum(d) * 0.25;
    }

    float volume() {
        return volume;
    }

    void end() {
        stop();
    }
}
