package com.github.xandergos.terraindiffusionmc.world;

/**
 * Which generation of the realistic fluvial and coastal geomorphic models a world uses, fixed when
 * the world is created and kept in the world's {@link FeatureVersions} under {@link #KEY}, so chunks
 * generated later in a world made before keep matching the chunks already there.
 *
 * <ul>
 *   <li>{@link #CLASSIC} (0): worlds made before: noise-based meanders, heuristic deltas, no
 *   coastal barrier dynamics, no riverbed forms.</li>
 *   <li>{@link #REALISTIC} (1): physics-based models: Howard-Knutson meander migration (meanderpy),
 *   BRIE-style coastal barrier rollover and inlets, and pool-riffle riverbed forms. Off unless the
 *   corresponding config flags are set: new worlds stay classic by default.</li>
 * </ul>
 */
public final class WorldFluvial {
    public static final String KEY = "fluvial";
    public static final int CLASSIC = 0, REALISTIC = 1;
    /** New worlds get the realistic models only when they are switched on in the config; off by default. */
    public static final int CURRENT = (com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig.meanderMigration()
            || com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig.coastalBarriers()
            || com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig.riverbedForms())
            ? REALISTIC : CLASSIC;

    private static volatile int version = CURRENT;

    private WorldFluvial() {
    }

    public static int version() {
        return version;
    }

    /** Whether the realistic fluvial/coastal models are generated. */
    public static boolean on() {
        return version >= REALISTIC;
    }

    /** Individual model switches, independent of the version gate. */
    public static boolean meandersOn() {
        return on() && com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig.meanderMigration();
    }

    public static boolean barriersOn() {
        return on() && com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig.coastalBarriers();
    }

    public static boolean riverbedsOn() {
        return on() && com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig.riverbedForms();
    }

    /** @return true if it changed (terrain caches must then be dropped) */
    public static boolean set(int v) {
        int next = Math.max(CLASSIC, Math.min(REALISTIC, v));
        boolean changed = next != version;
        version = next;
        return changed;
    }
}
