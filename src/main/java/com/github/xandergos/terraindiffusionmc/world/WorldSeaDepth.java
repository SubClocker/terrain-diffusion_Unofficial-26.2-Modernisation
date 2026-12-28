package com.github.xandergos.terraindiffusionmc.world;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;

/**
 * How deep the sea of a world is in blocks ({@link SeaDepth}), kept in its {@link FeatureVersions}: a floor begun in one chunk
 * goes on in the next. New worlds follow {@code worldgen.true_sea_depth}; worlds made before keep the floor they had.
 */
public final class WorldSeaDepth {
    /** {@link #ROOT}: the square root of the depth, the same at every scale. {@link #TRUE_SHALLOWS}: true depth down to 75 m where a block is small enough. */
    public static final int ROOT = 0, TRUE_SHALLOWS = 1;
    /** Key in the world's {@code feature_versions} map. */
    public static final String KEY = "sea_depth";

    private static volatile int version = TRUE_SHALLOWS;

    private WorldSeaDepth() {
    }

    public static int version() {
        return version;
    }

    /** Whether shallow sea is as deep as it really is. */
    public static boolean trueShallows() {
        return version >= TRUE_SHALLOWS;
    }

    static int forNewWorld() {
        return TerrainDiffusionConfig.trueSeaDepth() ? TRUE_SHALLOWS : ROOT;
    }

    /** @return true if it changed (terrain caches must then be dropped: rivers are cut in blocks) */
    public static boolean set(int v) {
        int next = Math.max(ROOT, Math.min(TRUE_SHALLOWS, v));
        boolean changed = next != version;
        version = next;
        return changed;
    }
}
