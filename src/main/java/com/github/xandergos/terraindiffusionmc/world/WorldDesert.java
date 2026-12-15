package com.github.xandergos.terraindiffusionmc.world;

/**
 * Which generation of desert landforms a world uses (feat-desert), fixed when the world is created and kept in
 * {@link WorldScaleSettingsState} as {@code desert_version}, so worlds made before keep generating identical chunks.
 *
 * <ul>
 *   <li>{@link #CLASSIC} (0): worlds made before: the decoration-step transverse dunes of
 *   {@link com.github.xandergos.terraindiffusionmc.worldgen.DunesFeature} in every sandy biome.</li>
 *   <li>{@link #AEOLIAN} (1): dunes are part of the terrain heightmap and their type follows the wind regime and
 *   the sand supply (barchans, transverse ridges, linear dunes with Y-junctions, star dunes, sand sheets); desert
 *   pavement on bare gentle desert ground (see {@link com.github.xandergos.terraindiffusionmc.pipeline.DesertDunes}).
 *   New worlds get it.</li>
 * </ul>
 */
public final class WorldDesert {
    public static final int CLASSIC = 0, AEOLIAN = 1;
    public static final int CURRENT = AEOLIAN;

    private static volatile int version = CURRENT;
    /** Read by the per-column surface rule: a plain field so worlds at version 0 pay one load and a branch. */
    private static volatile boolean on = true;

    private WorldDesert() {
    }

    public static int version() {
        return version;
    }

    /** Whether tiles generated now get the heightmap dunes of version 1. */
    public static boolean on() {
        return on;
    }

    /** @return true if it changed (terrain caches must then be dropped) */
    public static boolean set(int v) {
        int next = Math.max(CLASSIC, Math.min(CURRENT, v));
        boolean changed = next != version;
        version = next;
        on = next >= AEOLIAN;
        return changed;
    }
}
