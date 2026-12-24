package com.github.xandergos.terraindiffusionmc.world;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;

/**
 * Whether a world's crescent dunes and cross ridges are grown by the model of blown sand ({@code pipeline.WernerDunes},
 * {@code worldgen.wind_grown_dunes}) or drawn. The two stand in different places, so the choice is fixed when the world is
 * created and kept in its {@link FeatureVersions}: a dune begun in one chunk goes on in the next whatever the config says by
 * then. Worlds made before it was kept have drawn dunes, unless their player had switched the grown ones on.
 */
public final class WorldDunes {
    public static final String KEY = "wind_grown_dunes";
    /** The switch of versions before 39, off by default: in a world without the number above it still counts. */
    private static final String OLD_OPTION = "worldgen.werner_dunes";

    /** 1 grown, 0 drawn, or -1 with no world open: as the config says. */
    private static volatile int grown = -1;

    private WorldDunes() {
    }

    public static boolean grown() {
        int v = grown;
        return v < 0 ? TerrainDiffusionConfig.windGrownDunes() : v > 0;
    }

    /** A world being created. */
    static boolean setFromConfig() {
        return set(TerrainDiffusionConfig.windGrownDunes());
    }

    /** A played world without saved settings. */
    static boolean setFromOldOption() {
        return set(oldOption());
    }

    /** The world's own choice, kept with it from now on if it had none. @return true if it changed (terrain caches must then be dropped) */
    static boolean setFromWorld(WorldScaleSettingsState s) {
        boolean changed = set(s.getFeatureVersion(KEY, oldOption() ? 1 : 0) > 0);
        if (!s.getFeatureVersions().containsKey(KEY)) store(s);
        return changed;
    }

    /** Keeps the choice in force with the world. */
    static void store(WorldScaleSettingsState s) {
        s.setFeatureVersion(KEY, grown() ? 1 : 0);
    }

    /** No world open any more. */
    static void reset() {
        grown = -1;
    }

    private static boolean oldOption() {
        return Boolean.parseBoolean(TerrainDiffusionConfig.saved(OLD_OPTION));
    }

    private static boolean set(boolean g) {
        boolean changed = grown() != g;
        grown = g ? 1 : 0;
        return changed;
    }
}
