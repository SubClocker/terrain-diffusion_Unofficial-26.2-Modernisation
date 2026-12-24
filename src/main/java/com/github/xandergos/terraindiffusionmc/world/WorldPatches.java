package com.github.xandergos.terraindiffusionmc.world;

/**
 * How soil and stones lie among each other on desert pavement and on scree (see {@code worldgen.GroundPatches}), fixed
 * when the world is created and kept in its {@link FeatureVersions}: a plain begun in one chunk goes on in the next.
 *
 * <ul>
 *   <li>{@link #SCATTERED} (0): worlds made before: mixed block by block; grey fine scree under white rock.</li>
 *   <li>{@link #PATCHES} (1): in patches some tens of metres wide; white scree under white rock. New worlds get it.</li>
 * </ul>
 */
public final class WorldPatches {
    public static final int SCATTERED = 0, PATCHES = 1;
    public static final int CURRENT = PATCHES;
    /** Key in the world's {@code feature_versions} map. */
    public static final String KEY = "ground_patches";

    private static volatile int version = CURRENT;

    private WorldPatches() {
    }

    public static boolean on() {
        return version >= PATCHES;
    }

    /** (No terrain tile holds anything of it: nothing to drop when it changes.) */
    public static void set(int v) {
        version = Math.max(SCATTERED, Math.min(CURRENT, v));
    }
}
