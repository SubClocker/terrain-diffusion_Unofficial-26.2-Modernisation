package com.github.xandergos.terraindiffusionmc.world;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;

/**
 * Which generation of the small shapes of the ground a world has: hollows and mounds on moraine and karst, tors and rock
 * knobs, the scree under cliffs, the rims of cliffs and the faces of rock walls. Fixed when the world is created and kept
 * in its {@link FeatureVersions} under {@link #KEY}: villages, stored roads and brooks stand on this ground, and a cliff
 * may not change at the border of what is generated already.
 *
 * <ul>
 *   <li>{@link #BEFORE} (0): worlds made up to preview 38.</li>
 *   <li>{@link #MEASURED} (1): as measured and counted on lidar ground (wiki: Hills and Cliffs, Scree and Talus): worlds
 *   made with preview 39.</li>
 *   <li>{@link #FITTED} (2): the beds of layered rock lie where the walls of the ground show strong ones
 *   ({@code worldgen.BedLevel}), and very steep walls of rock without beds step back a whole face at a time: new worlds with
 *   {@code worldgen.rock_walls} on {@code measured}.</li>
 *   <li>{@link #CALMER} (3): and most steep walls of rock without beds stand in pieces a few blocks wide, as only
 *   the calm quarter of real walls does ({@code worldgen.WallPieces}); a choice for the eye. New worlds get it.</li>
 * </ul>
 * Whether a world has spurs, ledges and scree at all is another matter: see {@link WorldSlopes}.
 */
public final class WorldShapes {
    public static final String KEY = "shapes";
    public static final int BEFORE = 0, MEASURED = 1, FITTED = 2, CALMER = 3;
    public static final int CURRENT = CALMER;

    private static volatile int version = CURRENT;

    private WorldShapes() {
    }

    public static int version() {
        return version;
    }

    /** Whether the small shapes are the ones measured on real ground. */
    public static boolean measured() {
        return version >= MEASURED;
    }

    /** Whether beds meet the walls of the ground and very steep walls step back by whole faces. */
    public static boolean fitted() {
        return version >= FITTED;
    }

    /** Whether steep walls of rock without beds are calmer than most real ones. */
    public static boolean calmer() {
        return version >= CALMER;
    }

    /** What a world created now gets. */
    public static int forNewWorld() {
        return TerrainDiffusionConfig.calmerRockWalls() ? CALMER : FITTED;
    }

    /** @return true if it changed (terrain caches must then be dropped) */
    public static boolean set(int v) {
        int next = Math.max(BEFORE, Math.min(CURRENT, v));
        boolean changed = next != version;
        version = next;
        return changed;
    }
}
