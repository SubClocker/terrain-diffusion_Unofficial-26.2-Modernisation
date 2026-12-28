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
 * </ul>
 */
public final class WorldBrooks {
    public static final int SWINGING = 0, BENDS = 1;
    public static final int CURRENT = BENDS;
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

    /** @return true if it changed (terrain caches must then be dropped) */
    public static boolean set(int v) {
        int next = Math.max(SWINGING, Math.min(CURRENT, v));
        boolean changed = next != version;
        version = next;
        return changed;
    }
}
