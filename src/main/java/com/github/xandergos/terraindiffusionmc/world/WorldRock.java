package com.github.xandergos.terraindiffusionmc.world;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;

/**
 * Where a world's rock comes from, fixed when the world is created ({@code worldgen.rock_history}) and kept in its
 * {@link FeatureVersions} under {@link #KEY}: a bed may not end at the border of what is generated already.
 *
 * <ul>
 *   <li>{@link #PROVINCES} (0): worlds made before, or with the option off: a stack of beds for each province of 22 km
 *   ({@code worldgen.Geology}).</li>
 *   <li>{@link #HISTORY} (1): beds laid down, folded, broken and shot through with melt one after the other, on planets as the plates
 *   had it ({@code worldgen.rock.RockHistory}).</li>
 * </ul>
 */
public final class WorldRock {
    public static final String KEY = "rock";
    public static final int PROVINCES = 0, HISTORY = 1;

    private static volatile int version = PROVINCES;

    private WorldRock() {
    }

    public static int version() {
        return version;
    }

    /** Whether the rock follows from a history. */
    public static boolean history() {
        return version >= HISTORY;
    }

    /** What a world created now gets. */
    public static int forNewWorld() {
        return TerrainDiffusionConfig.rockHistory() ? HISTORY : PROVINCES;
    }

    /** A world created again after another one keeps the rock that one has. One from before there was a choice leaves it to the setting of the day. */
    static void setFromOld(WorldScaleSettingsState old) {
        if (old.getFeatureVersions().containsKey(KEY)) set(old.getFeatureVersion(KEY, PROVINCES));
    }

    /** @return true if it changed (terrain caches must then be dropped) */
    public static boolean set(int v) {
        int next = Math.max(PROVINCES, Math.min(HISTORY, v));
        boolean changed = next != version;
        version = next;
        return changed;
    }
}
