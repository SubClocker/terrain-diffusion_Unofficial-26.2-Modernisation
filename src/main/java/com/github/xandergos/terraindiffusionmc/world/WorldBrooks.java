package com.github.xandergos.terraindiffusionmc.world;

/**
 * How a world's small streams bend (see {@code hydro.StreamBends}), fixed when the world is created and kept in its
 * {@link FeatureVersions}: the courses of a world made before stay as they are, to the block.
 *
 * <ul>
 *   <li>{@link #SWINGING} (0): worlds made before: waves of 80 m or more, straight where these find no room and at the
 *   edges of the router's cells.</li>
 *   <li>{@link #BENDS} (1): laid bend by bend, in waves that look round at the world's scale. New worlds get it; a world
 *   of one block to the metre has bends of nature's size whatever this says.</li>
 *   <li>{@link #THROUGH_PONDS} (2): and where a brook's pond is too shallow for water to stand in blocks, it has a channel
 *   through it (see {@code hydro.PondWays}); before, it broke off there.</li>
 * </ul>
 */
public final class WorldBrooks {
    public static final int SWINGING = 0, BENDS = 1, THROUGH_PONDS = 2;
    public static final int CURRENT = THROUGH_PONDS;
    /** Key in the world's {@code feature_versions} map. */
    public static final String KEY = "brooks";

    private static volatile int version = SWINGING;

    private WorldBrooks() {
    }

    public static int version() {
        return version;
    }

    public static boolean bends() {
        return version >= BENDS;
    }

    /** Whether brooks keep a channel through ponds too shallow to stand in blocks. */
    public static boolean throughPonds() {
        return version >= THROUGH_PONDS;
    }

    /** @return true if it changed (terrain caches must then be dropped) */
    public static boolean set(int v) {
        int next = Math.max(SWINGING, Math.min(CURRENT, v));
        boolean changed = next != version;
        version = next;
        return changed;
    }
}
