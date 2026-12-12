package com.github.xandergos.terraindiffusionmc.world;

/**
 * Which generation of small-scale relief (the detail added between the model's 30 m pixels, see
 * {@link com.github.xandergos.terraindiffusionmc.pipeline.ReliefDetail}) a world uses, fixed when the
 * world is created and kept in {@link WorldScaleSettingsState}, so chunks generated later in a world
 * made before keep matching the chunks already there.
 *
 * <ul>
 *   <li>{@link #CLASSIC} (0): worlds made before: plain noise bumps on very steep slopes only, smooth
 *   ground everywhere else.</li>
 *   <li>{@link #DETAILED} (1): gentle ground gets low swells and, by landscape, glacial hummocks,
 *   limestone sinkholes and granite knolls; slopes get gullies and spurs running downhill. New worlds
 *   get it.</li>
 * </ul>
 */
public final class WorldRelief {
    public static final int CLASSIC = 0, DETAILED = 1;
    public static final int CURRENT = DETAILED;

    private static volatile int version = CURRENT;

    private WorldRelief() {
    }

    public static int version() {
        return version;
    }

    /** Whether tiles generated now get the detailed relief of version 1. */
    public static boolean detailed() {
        return version >= DETAILED;
    }

    /** @return true if it changed (terrain caches must then be dropped) */
    public static boolean set(int v) {
        int next = Math.max(CLASSIC, Math.min(CURRENT, v));
        boolean changed = next != version;
        version = next;
        return changed;
    }
}
