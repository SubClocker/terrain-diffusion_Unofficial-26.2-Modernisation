package com.github.xandergos.terraindiffusionmc.world;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;

/**
 * Whether a world's slopes are shaped by the hill model ({@code pipeline.HillRelief}, {@code worldgen.hill_relief}) and
 * its scree lies where rockfall lands ({@code pipeline.Talus}, {@code worldgen.talus}). Both change the height of the
 * ground, so they are fixed when the world is created and kept in its {@link FeatureVersions}: chunks generated later
 * join the ones already there whatever the config says by then. A world made before they were kept takes them from the
 * config once, the first time it is loaded.
 */
public final class WorldSlopes {
    public static final String HILLS_KEY = "hill_relief", TALUS_KEY = "talus";

    /** 1 on, 0 off, or -1 with no world open: as the config says. */
    private static volatile int hills = -1, talus = -1;

    private WorldSlopes() {
    }

    public static boolean hills() {
        int v = hills;
        return v < 0 ? TerrainDiffusionConfig.hillRelief() : v > 0;
    }

    public static boolean talus() {
        int v = talus;
        return v < 0 ? TerrainDiffusionConfig.talus() : v > 0;
    }

    /** What the config asks for, as {@link #set} takes it. */
    static boolean setFromConfig() {
        return set(TerrainDiffusionConfig.hillRelief() ? 1 : 0, TerrainDiffusionConfig.talus() ? 1 : 0);
    }

    /** The world's own choice, kept with it from now on if it had none. @return true if it changed (terrain caches must then be dropped) */
    static boolean setFromWorld(WorldScaleSettingsState s) {
        boolean changed = set(s.getFeatureVersion(HILLS_KEY, TerrainDiffusionConfig.hillRelief() ? 1 : 0),
                s.getFeatureVersion(TALUS_KEY, TerrainDiffusionConfig.talus() ? 1 : 0));
        if (!s.getFeatureVersions().containsKey(HILLS_KEY) || !s.getFeatureVersions().containsKey(TALUS_KEY)) store(s);
        return changed;
    }

    /** Keeps the choice in force with the world. */
    static void store(WorldScaleSettingsState s) {
        s.setFeatureVersion(HILLS_KEY, hills() ? 1 : 0);
        s.setFeatureVersion(TALUS_KEY, talus() ? 1 : 0);
    }

    /** No world open any more. */
    static void reset() {
        hills = talus = -1;
    }

    private static boolean set(int h, int t) {
        boolean changed = hills() != h > 0 || talus() != t > 0;
        hills = h > 0 ? 1 : 0;
        talus = t > 0 ? 1 : 0;
        return changed;
    }
}
