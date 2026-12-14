package com.github.xandergos.terraindiffusionmc.world;

import java.util.concurrent.atomic.AtomicReference;

/**
 * Which generation of biome borders a world uses, fixed when the world is created and kept in
 * {@link WorldScaleSettingsState} (like {@link WorldRelief}), so chunks generated later in a world made
 * before keep the biomes of the chunks already there.
 *
 * <ul>
 *   <li>{@link #CLASSIC} (0): worlds made before: every biome border is the smooth iso-line of the
 *   climate, with a hard edge at block level (only vanilla's 4-block zig-zag between biome cells).</li>
 *   <li>{@link #ECOTONES} (1): borders between climate (zonal) biomes and between a biome and its
 *   regional variant are ecotones: the climate is read through a bounded, fractal displacement
 *   (lobes, fingers and islands of each biome in the other within ~100 blocks of the border),
 *   pole-facing slopes are a little cooler and moister than sun-facing ones (forest climbs the
 *   shaded slopes), stray single biome cells are absorbed by their neighbourhood, and the soil
 *   under the surface follows curved rather than square cell edges. Coasts, rivers, wetlands, salt
 *   flats, glaciers and other landform biomes keep their crisp outlines. New worlds get it, unless
 *   "Classic" is chosen on the creation screen.</li>
 * </ul>
 */
public final class WorldBiomes {
    public static final int CLASSIC = 0, ECOTONES = 1;
    public static final int CURRENT = ECOTONES;

    private static volatile int version = CURRENT;
    private static final AtomicReference<Integer> PENDING = new AtomicReference<>();

    private WorldBiomes() {
    }

    public static int version() {
        return version;
    }

    /** Whether biome borders in tiles generated now are natural ecotones (version 1). */
    public static boolean ecotones() {
        return version >= ECOTONES;
    }

    /** @return true if it changed (terrain caches must then be dropped) */
    public static boolean set(int v) {
        int next = Math.max(CLASSIC, Math.min(CURRENT, v));
        boolean changed = next != version;
        version = next;
        return changed;
    }

    // ---- world-creation handoff (client and integrated server share the JVM) ----

    /** The version chosen on the creation screen for the world being created. */
    public static void setPending(int v) {
        PENDING.set(Math.max(CLASSIC, Math.min(CURRENT, v)));
    }

    /** The pending choice, or {@link #CURRENT} when none was made. */
    public static int pendingOrDefault() {
        Integer p = PENDING.get();
        return p == null ? CURRENT : p;
    }

    /** Returns and clears the pending choice; null when nothing was chosen. */
    public static Integer consumePending() {
        return PENDING.getAndSet(null);
    }
}
