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
 *   <li>{@link #MOUTHS} (3): and a river or brook that ends in the sea comes over the edge of the router's cell as wide as it was,
 *   and widens only then; before, it stood up to three times as wide on one side of the edge as on the other. Here and not with
 *   the deltas ({@link WorldDeltas}), as it holds for mouths of every size and in worlds without deltas too.</li>
 *   <li>{@link #STEEP} (4): and a river that comes down by a block and more within its own width does so in drops of two blocks and
 *   more, with level pools between them (see {@code hydro.SteepWater}); before, in one-block sills from bank to bank.</li>
 * </ul>
 */
public final class WorldBrooks {
    public static final int SWINGING = 0, BENDS = 1, THROUGH_PONDS = 2, MOUTHS = 3, STEEP = 4;
    public static final int CURRENT = STEEP;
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

    /** Whether what ends in the sea widens only after it has come over its cell's edge. */
    public static boolean mouths() {
        return version >= MOUTHS;
    }

    /** Whether steep water of some width falls from pool to pool. */
    public static boolean steepWater() {
        return version >= STEEP;
    }

    /** @return true if it changed (terrain caches must then be dropped) */
    public static boolean set(int v) {
        int next = Math.max(SWINGING, Math.min(CURRENT, v));
        boolean changed = next != version;
        version = next;
        return changed;
    }
}
