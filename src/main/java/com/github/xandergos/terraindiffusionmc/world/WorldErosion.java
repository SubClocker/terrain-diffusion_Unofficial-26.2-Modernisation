package com.github.xandergos.terraindiffusionmc.world;

/**
 * Which generation of the Landlab-style erosion cycle a world uses (see
 * {@code pipeline.ErosionSculpt}), fixed when the world is created and kept in the world's
 * {@link FeatureVersions} under {@link #KEY}, so chunks generated later in a world made before
 * keep matching the chunks already there.
 *
 * <ul>
 *   <li>{@link #CLASSIC} (0): worlds made before: no erosion cycle; the model's ground stands as
 *   it is (worlds made before the cycle was added).</li>
 *   <li>{@link #ERODED} (1): the ground is reworked by priority-flood routing, implicit stream
 *   power incision, hillslope diffusion and sediment deposition (lakes and small streams kept,
 *   no dry channels below sea level, fresh rock eroded faster, alluvial fans and flat valley
 *   floors). Off unless {@code worldgen.erosion=true} is set: new worlds stay classic.</li>
 * </ul>
 */
public final class WorldErosion {
    public static final String KEY = "erosion";
    public static final int CLASSIC = 0, ERODED = 1;
    /** New worlds get the cycle only when it is switched on in the config; it is off by default. */
    public static final int CURRENT = com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig.erosion()
            ? ERODED : CLASSIC;

    private static volatile int version = CURRENT;

    private WorldErosion() {
    }

    public static int version() {
        return version;
    }

    /** Whether the erosion cycle is generated. */
    public static boolean on() {
        return version >= ERODED;
    }

    /** @return true if it changed (terrain caches must then be dropped) */
    public static boolean set(int v) {
        int next = Math.max(CLASSIC, Math.min(ERODED, v));
        boolean changed = next != version;
        version = next;
        return changed;
    }
}
