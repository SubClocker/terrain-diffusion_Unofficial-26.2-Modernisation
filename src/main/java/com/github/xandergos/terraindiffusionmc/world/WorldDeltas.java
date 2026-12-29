package com.github.xandergos.terraindiffusionmc.world;

/**
 * Which mouths of a world's rivers get the deltas grown by sand, waves and tide ({@code pipeline.RiverDeltas}), kept in its
 * {@link FeatureVersions}. Off altogether with {@code worldgen.river_deltas=false}.
 *
 * <ul>
 *   <li>{@link #BY_MOUTH} (0): worlds made before them, or with the option off: each mouth once, see {@link KeptMouths}.</li>
 *   <li>{@link #ALL} (1): worlds made with them: every mouth, and nothing is asked.</li>
 *   <li>{@link #BENDS} (2): the same, and the river bends on its last way to the first fork, the brooks on the new land wind as brooks do,
 *   and what rivers raise beside them ends in no step at the edges of the router's cells.</li>
 *   <li>{@link #MOUTHS} (3): the same, and a large river without a delta widens only after it has come over its cell's edge. For mouths of
 *   older worlds; in new ones {@link WorldBrooks#MOUTHS} says so for all rivers and brooks.</li>
 * </ul>
 */
public final class WorldDeltas {
    public static final int BY_MOUTH = 0, ALL = 1, BENDS = 2, MOUTHS = 3;
    public static final int CURRENT = MOUTHS;
    /** Number of the form the deltas have now, kept with every answer for a mouth. A later form gets the next one, here and as a version of worlds, and mouths decided with this one keep this one. */
    public static final int FORM = MOUTHS;
    /** Key in the world's {@code feature_versions} map. */
    public static final String KEY = "deltas";

    private static volatile int version = CURRENT;

    private WorldDeltas() {
    }

    public static int version() {
        return version;
    }

    /** Whether every mouth has them. */
    public static boolean all() {
        return version >= ALL;
    }

    /** Whether they have the later form ({@link #BENDS}), at every mouth. */
    public static boolean bends() {
        return version >= BENDS;
    }

    static int forNewWorld() {
        return com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig.riverDeltas() ? CURRENT : BY_MOUTH;
    }

    /** @return true if it changed (terrain caches must then be dropped) */
    public static boolean set(int v) {
        int next = Math.max(BY_MOUTH, Math.min(CURRENT, v));
        boolean changed = next != version;
        version = next;
        return changed;
    }
}
