package com.github.xandergos.terraindiffusionmc.world;

/**
 * Which generation of small hollows and mounds a world has: hummocks and kettle holes on moraine, sinkholes in
 * limestone, tors and rock knobs (see {@code pipeline.ReliefDetail}). Fixed when the world is created and kept in its
 * {@link FeatureVersions} under {@link #KEY}: villages, stored roads and brooks stand on this ground.
 *
 * <ul>
 *   <li>{@link #BEFORE} (0): worlds made before: hummocks up to 5 m high every 50 m on all moraine, and sinkholes on
 *   three of five places in every limestone country.</li>
 *   <li>{@link #COUNTED} (1): as many and as wide as counted on lidar ground, with regions that have more and fewer of
 *   them. New worlds get it.</li>
 * </ul>
 */
public final class WorldHollows {
    public static final String KEY = "hollows";
    public static final int BEFORE = 0, COUNTED = 1;
    public static final int CURRENT = COUNTED;

    private static volatile int version = CURRENT;

    private WorldHollows() {
    }

    public static int version() {
        return version;
    }

    /** Whether hollows and mounds stand as counted on real ground. */
    public static boolean counted() {
        return version >= COUNTED;
    }

    /** @return true if it changed (terrain caches must then be dropped) */
    public static boolean set(int v) {
        int next = Math.max(BEFORE, Math.min(CURRENT, v));
        boolean changed = next != version;
        version = next;
        return changed;
    }
}
