package com.github.xandergos.terraindiffusionmc.world;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;

/**
 * Whether a world has atolls ({@code pipeline.Reefs}), kept in its {@link FeatureVersions}: a ring begun in one chunk goes on in
 * the next. New worlds follow {@code worldgen.reefs}; worlds made before keep the sea they had. Only planets with plates have
 * volcanoes for a reef to stand on.
 */
public final class WorldReefs {
    /** {@link #NONE}: banks under water where the planet names an atoll. {@link #ATOLLS}: reefs by the rule, with ring, islets and lagoon. */
    public static final int NONE = 0, ATOLLS = 1;
    /** Key in the world's {@code feature_versions} map. */
    public static final String KEY = "reefs";

    private static volatile int version = ATOLLS;

    private WorldReefs() {
    }

    public static int version() {
        return version;
    }

    /** Whether reefs grow round drowned volcanoes, where the planet has any. */
    public static boolean atolls() {
        return version >= ATOLLS;
    }

    static int forNewWorld() {
        return TerrainDiffusionConfig.reefs() ? ATOLLS : NONE;
    }

    /** @return true if it changed (terrain caches must then be dropped) */
    public static boolean set(int v) {
        int next = Math.max(NONE, Math.min(ATOLLS, v));
        boolean changed = next != version;
        version = next;
        return changed;
    }
}
