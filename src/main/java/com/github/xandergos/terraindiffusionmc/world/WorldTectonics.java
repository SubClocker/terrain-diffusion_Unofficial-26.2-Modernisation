package com.github.xandergos.terraindiffusionmc.world;

/**
 * Which generation of kinematic plate tectonics a planet world uses (see
 * {@code pipeline.PlanetTectonics}), fixed when the world is created and kept in the world's
 * {@link FeatureVersions} under {@link #KEY}, so chunks generated later in a world made before
 * keep matching the chunks already there.
 *
 * <ul>
 *   <li>{@link #CLASSIC} (0): worlds made before: no plate tectonics; the hint's relief comes from
 *   the margin-based ranges of {@code PlanetOrogeny} only.</li>
 *   <li>{@link #KINEMATIC} (1): plates with rotation poles and angular velocities move over
 *   geological time; their relative motion raises orogenic belts with trenches, divergent ridges,
 *   transform scarps and hotspot chains, isostatically adjusted by Airy thickening with elastic
 *   flexure. Off unless {@code worldgen.planet_tectonics=true}: new worlds stay classic.</li>
 * </ul>
 */
public final class WorldTectonics {
    public static final String KEY = "tectonics";
    public static final int CLASSIC = 0, KINEMATIC = 1;
    /** New planet worlds get plate tectonics only when it is switched on in the config. */
    public static final int CURRENT = com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig.planetTectonics()
            ? KINEMATIC : CLASSIC;

    private static volatile int version = CURRENT;

    private WorldTectonics() {
    }

    public static int version() {
        return version;
    }

    /** Whether kinematic plate tectonics is generated on planet worlds. */
    public static boolean on() {
        return version >= KINEMATIC;
    }

    /** @return true if it changed (terrain caches must then be dropped) */
    public static boolean set(int v) {
        int next = Math.max(CLASSIC, Math.min(KINEMATIC, v));
        boolean changed = next != version;
        version = next;
        return changed;
    }
}
