package com.github.xandergos.terraindiffusionmc.client.storm;

import com.github.xandergos.terraindiffusionmc.client.ClientSettings;
import com.github.xandergos.terraindiffusionmc.client.ambient.PlacedSound;
import com.github.xandergos.terraindiffusionmc.client.ambient.SoundPhysicsLink;
import com.github.xandergos.terraindiffusionmc.weather.ClientWeather;
import com.github.xandergos.terraindiffusionmc.weather.WeatherSounds;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Thunder that comes after its flash: each flash's sound is a wavefront spreading at 343 m/s from the moment the flash
 * was shown, and it is played the tick the front reaches where the listener is now (so a listener who moves towards
 * or away from the storm hears it sooner or later, exactly). Distances are in real metres. Loudness, band, pitch and
 * length come from {@link ThunderAcoustics}. The sound has no attenuation (its level is set here, so vanilla's range
 * never cuts it) and stays 8 blocks from the listener, towards the flash, so it is heard from where the storm is (24 blocks and
 * under the sky where Sound Physics Remastered is to let walls muffle it).
 * At most {@link #MAX_PLAYING} thunder sounds play at once; one that comes within 0.7 s of a louder one is merged
 * into it (not played), so a squall line does not exhaust the sound channels. Client thread only.
 */
public final class ThunderSoundScheduler {
    private ThunderSoundScheduler() {}

    static final int MAX_PLAYING = 6;
    /** Fronts that have gone this far are dropped: no thunder is heard beyond the cut-off. */
    static final double GIVE_UP_M = ThunderAcoustics.CUTOFF_TO_M + 2_000.0;
    private static final float MIN_VOLUME = 0.003f;

    /** A flash's sound on its way: the flash time (ticks) and its source (blocks): a point, or a segment a..b. */
    record Pending(double tick, double ax, double ay, double az, double bx, double by, double bz, float peak, boolean intraCloud) {
    }

    private static final List<Pending> QUEUE = new ArrayList<>();
    private static final List<Thunder> PLAYING = new ArrayList<>();
    private static long playedCount, mergedCount;

    /** Queues the sound of a flash shown at game tick {@code tick} (fractional), its channel from a to b (blocks). */
    public static void add(double tick, double ax, double ay, double az, double bx, double by, double bz, float peak,
                           boolean intraCloud) {
        if (QUEUE.size() > 512) QUEUE.removeFirst();
        QUEUE.add(new Pending(tick, ax, ay, az, bx, by, bz, peak, intraCloud));
    }

    public static void clear() {
        QUEUE.clear();
        Minecraft mc = Minecraft.getInstance();
        for (Thunder t : PLAYING) mc.getSoundManager().stop(t);
        PLAYING.clear();
    }

    /** Whether anything is queued or playing. */
    public static boolean busy() {
        return !QUEUE.isEmpty() || !PLAYING.isEmpty();
    }

    public static int pending() {
        return QUEUE.size();
    }

    /** Once a client tick. */
    public static void tick(Minecraft mc) {
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) {
            if (!QUEUE.isEmpty() || !PLAYING.isEmpty()) clear();
            return;
        }
        if (mc.isPaused()) return;
        SoundManager sounds = mc.getSoundManager();
        double now = level.getGameTime();
        // (by its length: a streamed sound is not yet active the tick it is played)
        PLAYING.removeIf(t -> now > t.until || t.isStopped());
        if (QUEUE.isEmpty()) return;
        Vec3 ear = mc.gameRenderer.mainCamera().position();
        double mpb = ClientWeather.metresPerBlock();
        float rain = ClientWeather.active() ? ClientWeather.rain(1f) : 0f;
        float volume = ClientSettings.thunderVolume() / 100f;
        Iterator<Pending> it = QUEUE.iterator();
        while (it.hasNext()) {
            Pending p = it.next();
            double front = ThunderAcoustics.SPEED * Math.max(0.0, now - p.tick) / 20.0;   // metres
            double[] near = nearest(p, ear);
            double nearM = Math.sqrt(near[0]) * mpb;
            // never heard (a little margin for the listener walking towards it): drop it now, so far flashes do
            // not fill the queue and push out the near ones whose sound is about to arrive
            if (nearM > GIVE_UP_M + 2.0 * ThunderAcoustics.SPEED) {
                it.remove();
                continue;
            }
            if (front < nearM) {
                if (front > GIVE_UP_M) it.remove();
                continue;
            }
            it.remove();
            if (nearM > GIVE_UP_M || volume <= 0f) continue;
            double farM = Math.sqrt(near[1]) * mpb;
            play(sounds, p, near, nearM, farM, rain, volume, ear, now);
        }
    }

    /**
     * Squared distances (blocks²) from the ear to the nearest and the farthest point of the source, and the nearest
     * point itself: {d²near, d²far, x, y, z}.
     */
    static double[] nearest(Pending p, Vec3 ear) {
        double dx = p.bx - p.ax, dy = p.by - p.ay, dz = p.bz - p.az;
        double len2 = dx * dx + dy * dy + dz * dz;
        double t = len2 < 1e-9 ? 0.0 : ((ear.x - p.ax) * dx + (ear.y - p.ay) * dy + (ear.z - p.az) * dz) / len2;
        t = Math.max(0.0, Math.min(1.0, t));
        double nx = p.ax + dx * t, ny = p.ay + dy * t, nz = p.az + dz * t;
        double da = sq(ear.x - p.ax, ear.y - p.ay, ear.z - p.az), db = sq(ear.x - p.bx, ear.y - p.by, ear.z - p.bz);
        return new double[]{sq(ear.x - nx, ear.y - ny, ear.z - nz), Math.max(da, db), nx, ny, nz};
    }

    private static double sq(double x, double y, double z) {
        return x * x + y * y + z * z;
    }

    private static void play(SoundManager sounds, Pending p, double[] near, double nearM, double farM, float rain,
                             float volume, Vec3 ear, double now) {
        float level = ThunderAcoustics.level(nearM, p.peak, rain, p.intraCloud) * volume;
        if (level < MIN_VOLUME) return;
        // merged into a louder thunder that began less than 0.7 s ago (its rumble covers this one)
        for (Thunder t : PLAYING) {
            if (now - t.started < 14 && t.loudness >= level) {
                mergedCount++;
                return;
            }
        }
        float[] w = ThunderAcoustics.weights(nearM, p.intraCloud);
        float[] vol = new float[ThunderAcoustics.BANDS];
        int bands = 0;
        for (int k = 0; k < ThunderAcoustics.BANDS; k++) {
            if (w[k] <= 0.02f) continue;
            vol[k] = Math.min(1f, w[k] * ThunderAcoustics.bandLevel(k, nearM, p.peak, rain) * volume);
            if (vol[k] >= MIN_VOLUME) bands++;
            else vol[k] = 0f;
        }
        if (bands == 0) return;
        // one entry per band sound: make room for all of them, or merge
        while (PLAYING.size() + bands > MAX_PLAYING) {
            Thunder quietest = null;
            for (Thunder t : PLAYING) if (quietest == null || t.loudness < quietest.loudness) quietest = t;
            if (quietest == null || quietest.loudness >= level) {
                mergedCount++;
                return;
            }
            sounds.stop(quietest);
            PLAYING.remove(quietest);
        }
        float pitch = ThunderAcoustics.pitch(nearM);
        int len = ThunderAcoustics.variant(nearM, farM, WeatherSounds.THUNDER_SECONDS);
        double dx = near[2] - ear.x, dy = near[3] - ear.y, dz = near[4] - ear.z;
        double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
        Vec3 dir = d < 1e-6 ? new Vec3(0, 1, 0) : new Vec3(dx / d, dy / d, dz / d);
        for (int k = 0; k < ThunderAcoustics.BANDS; k++) {
            float v = vol[k];
            if (v <= 0f) continue;
            Thunder t = new Thunder(WeatherSounds.THUNDER[k][len], v, pitch, dir, level, now,
                    now + 20.0 * WeatherSounds.THUNDER_SECONDS[len] / pitch);
            SoundPhysicsLink.start(t);
            sounds.play(t);
            PLAYING.add(t);
            playedCount++;
        }
    }

    /** For the debug overlay and probes: played and merged thunders since the start. */
    public static long[] counts() {
        return new long[]{playedCount, mergedCount};
    }

    /** One thunder sound, kept near the listener towards where it came from. */
    static final class Thunder extends PlacedSound {
        final Vec3 dir;
        final float loudness;
        final double started, until;

        Thunder(SoundEvent event, float volume, float pitch, Vec3 dir, float loudness, double started, double until) {
            super(event, SoundSource.WEATHER);
            this.volume = volume;
            this.pitch = pitch;
            this.dir = dir;
            this.loudness = loudness;
            this.started = started;
            this.until = until;
            this.looping = false;
            this.delay = 0;
            this.relative = false;
            this.attenuation = SoundInstance.Attenuation.NONE;
            place();
        }

        private void place() {
            Vec3 ear = Minecraft.getInstance().gameRenderer.mainCamera().position();
            ClientLevel level = Minecraft.getInstance().level;
            if (SoundPhysicsLink.on() && level != null) {   // out under the sky, so that walls are between
                Vec3 p = outside(level, ear.x, ear.y, ear.z, dir.x, dir.y, dir.z);
                this.x = p.x;
                this.y = p.y;
                this.z = p.z;
                return;
            }
            this.x = ear.x + dir.x * 8.0;
            this.y = ear.y + dir.y * 8.0;
            this.z = ear.z + dir.z * 8.0;
        }

        @Override
        protected void move() {
            place();
        }
    }
}
