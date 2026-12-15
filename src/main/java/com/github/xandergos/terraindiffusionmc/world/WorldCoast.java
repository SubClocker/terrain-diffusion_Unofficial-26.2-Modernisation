package com.github.xandergos.terraindiffusionmc.world;

/**
 * Which generation of beaches and coasts a world uses (see
 * {@link com.github.xandergos.terraindiffusionmc.pipeline.CoastStep}), fixed when the world is created and
 * kept in {@link WorldScaleSettingsState} as {@code coast_version}, so chunks generated later in a world
 * made before keep matching the chunks already there.
 *
 * <ul>
 *   <li>{@link #CLASSIC} (0): worlds made before: a beach is the biome strip of low flat ground by the sea,
 *   on whatever ramp the terrain model drew.</li>
 *   <li>{@link #BEACHES} (1): beaches with a real cross-shore profile whose width and dunes follow the
 *   wave exposure of the coast (wide flat open-coast beaches, narrow pocket beaches in coves, none under
 *   cliffs), a foredune ridge parallel to the shore behind sandy beaches, shingle storm ridges on cold and
 *   exposed rocky coasts, a shallow sandy nearshore, a drift line, and plants in their zones (bare beach,
 *   a few pioneers, marram tussocks on the foredune, grey dune grassland, then scrub). New worlds get it.</li>
 * </ul>
 * Version 1 acts at scales 2 and above (at scale 1 a whole beach is one block).
 */
public final class WorldCoast {
    public static final int CLASSIC = 0, BEACHES = 1;
    public static final int CURRENT = BEACHES;

    private static volatile int version = CURRENT;

    private WorldCoast() {
    }

    public static int version() {
        return version;
    }

    /** Whether tiles generated now get the beach profile, shore surfaces and shore plants of version 1. */
    public static boolean beaches() {
        return version >= BEACHES;
    }

    /** @return true if it changed (terrain caches must then be dropped) */
    public static boolean set(int v) {
        int next = Math.max(CLASSIC, Math.min(CURRENT, v));
        boolean changed = next != version;
        version = next;
        return changed;
    }
}
