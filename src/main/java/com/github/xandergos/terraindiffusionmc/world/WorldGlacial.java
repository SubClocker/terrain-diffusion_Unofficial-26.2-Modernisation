package com.github.xandergos.terraindiffusionmc.world;

/**
 * Which generation of glacial landforms a world uses (see
 * {@code pipeline.GlacialSculpt}), fixed when the world is created and kept in the world's
 * {@link FeatureVersions} under {@link #KEY}, so chunks generated later in a world made before
 * keep matching the chunks already there.
 *
 * <ul>
 *   <li>{@link #CLASSIC} (0): worlds made before: no glacial landforms.</li>
 *   <li>{@link #TROUGHS} (1): valleys that held glaciers at the last glacial maximum are U-shaped
 *   troughs with flat floors and hanging side valleys; steep glaciated coasts have fjords with
 *   sills.</li>
 *   <li>{@link #COASTS} (2): the troughs are cut near the sea only. Inland the model's valleys stay as they are: they
 *   already have the width of glaciated ones, and the cut made sheer walls of up to 2,400 m out of their sides. The
 *   moraines and the other traces of the ice lie where they did. New worlds get it.</li>
 * </ul>
 */
public final class WorldGlacial {
    public static final String KEY = "glacial";
    public static final int CLASSIC = 0, TROUGHS = 1, COASTS = 2;
    public static final int CURRENT = COASTS;

    private static volatile int version = CURRENT;

    private WorldGlacial() {
    }

    public static int version() {
        return version;
    }

    /** Whether the glacial landforms are generated. */
    public static boolean on() {
        return version >= TROUGHS;
    }

    /** Whether the ice of this version cuts its troughs inland too, not only near the sea. */
    public static boolean cutsInland(int version) {
        return version == TROUGHS;
    }

    /** @return true if it changed (terrain caches must then be dropped) */
    public static boolean set(int v) {
        int next = Math.max(CLASSIC, Math.min(CURRENT, v));
        boolean changed = next != version;
        version = next;
        return changed;
    }
}
