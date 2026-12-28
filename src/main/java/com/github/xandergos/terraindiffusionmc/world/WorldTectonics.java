package com.github.xandergos.terraindiffusionmc.world;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;

/**
 * Whether a planet world's mountain ranges, plateaus and sea floor come from simulated plates
 * ({@code pipeline.PlanetTectonics}) or are placed by the coasts' rules ({@code pipeline.PlanetOrogeny}),
 * fixed when the world is created ({@code worldgen.planet_tectonics}) and kept in the world's
 * {@link FeatureVersions} under {@link #KEY}, so chunks generated later keep matching the ones already there.
 *
 * <ul>
 *   <li>{@link #PLACED} (0): worlds made before, or with the option off.</li>
 *   <li>{@link #PLATES} (1): the relief of plate motions, eroded.</li>
 *   <li>{@link #MARGINS} (2): the same with trenches at the foot of the active margins and more running collisions, so
 *       coastal ranges, volcano belts and collision belts stand elsewhere; and with the large relief: the ranges are worn
 *       down on the hint's own cells of 7.7 km ({@code lem.LargeRelief}), and the terrain model is given that ground.</li>
 * </ul>
 */
public final class WorldTectonics {
    public static final String KEY = "tectonics";
    public static final int PLACED = 0, PLATES = 1, MARGINS = 2, CURRENT = MARGINS;

    private static volatile int version = PLACED;

    private WorldTectonics() {
    }

    public static int version() {
        return version;
    }

    /** Whether planet worlds take their relief from the plates. */
    public static boolean on() {
        return version >= PLATES;
    }

    /** What a world created now gets. */
    public static int forNewWorld() {
        return TerrainDiffusionConfig.planetTectonics() ? CURRENT : PLACED;
    }

    /** @return true if it changed (terrain caches must then be dropped) */
    public static boolean set(int v) {
        int next = Math.max(PLACED, Math.min(CURRENT, v));
        boolean changed = next != version;
        version = next;
        return changed;
    }
}
