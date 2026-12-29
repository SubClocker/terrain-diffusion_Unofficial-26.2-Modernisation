package com.github.xandergos.terraindiffusionmc.world;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;

/**
 * Whether a world's caves are those that water has dissolved (see {@code worldgen.cave.CaveBook}, {@code worldgen.water_caves})
 * or the game's own. Fixed when the world is created and kept in its {@link FeatureVersions}: a passage begun in one chunk goes on
 * in the next.
 *
 * <ul>
 *   <li>{@link #GAME} (0): the game's caves and canyons, in any rock: worlds made before.</li>
 *   <li>{@link #WATER} (1): by rock, springs and valleys. New worlds get it, if not switched off.</li>
 * </ul>
 */
public final class WorldCaves {
    public static final int GAME = 0, WATER = 1;
    /** Key in the world's {@code feature_versions} map. */
    public static final String KEY = "water_caves";

    private static volatile int version = GAME;

    private WorldCaves() {
    }

    public static boolean on() {
        return version >= WATER;
    }

    /** (No terrain tile holds anything of it: nothing to drop when it changes.) */
    public static void set(int v) {
        version = Math.max(GAME, Math.min(WATER, v));
    }

    static int version() {
        return version;
    }

    /**
     * A world made again from an old one ({@link RecreatedWorld}): with the caves chosen for that one. A world from before they were
     * a choice says nothing of them, and the new one keeps what any new world gets.
     */
    static void setFromWorld(WorldScaleSettingsState s) {
        if (s.getFeatureVersions().containsKey(KEY)) set(s.getFeatureVersion(KEY, GAME));
    }

    /** What a world gets that is being created. */
    static int forNewWorld() {
        return TerrainDiffusionConfig.waterCaves() ? WATER : GAME;
    }
}
