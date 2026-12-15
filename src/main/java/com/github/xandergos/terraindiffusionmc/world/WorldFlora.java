package com.github.xandergos.terraindiffusionmc.world;

import java.util.concurrent.atomic.AtomicReference;

/**
 * Which generation of vegetation a world uses, fixed when the world is created and kept in
 * {@link WorldScaleSettingsState} (like {@link WorldBiomes}), so chunks generated later in a world made
 * before keep the plants of the chunks already there.
 *
 * <ul>
 *   <li>{@link #CLASSIC} (0): worlds made before: every biome places its own list of trees, shrubs and
 *   ground plants.</li>
 *   <li>{@link #SPECIES_V1} (1): plants by species ({@code worldgen.flora.FloraFeature}): the biomes' plant
 *   lists are switched off, and one feature chooses every tree, shrub and ground plant from the climate
 *   of the column (temperature, rainfall, seasonality, height, wetness, exposure), so plants change
 *   gradually across the climate instead of at biome borders. New worlds get it, unless "Classic" is
 *   chosen on the creation screen.</li>
 * </ul>
 */
public final class WorldFlora {
    public static final int CLASSIC = 0, SPECIES_V1 = 1;
    public static final int CURRENT = SPECIES_V1;

    private static volatile int version = CURRENT;
    private static final AtomicReference<Integer> PENDING = new AtomicReference<>();

    private WorldFlora() {
    }

    public static int version() {
        return version;
    }

    /** Whether plants in chunks generated now are chosen by species (version 1). */
    public static boolean enabled() {
        return version >= SPECIES_V1;
    }

    /** @return true if it changed */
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
