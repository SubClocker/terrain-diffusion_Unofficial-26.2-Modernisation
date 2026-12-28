package com.github.xandergos.terraindiffusionmc.world;

/**
 * How the walls of a world's castles are laid out (see {@code village.building.CastleLayout}), fixed when the world is
 * created and kept in its {@link FeatureVersions}. The plan of a castle is not saved but worked out anew after every start,
 * so one that stands already, or stands half, must get the same plan again.
 *
 * <ul>
 *   <li>{@link #POINTED} (0): worlds made before: a yard on a narrow crest may run out into a point.</li>
 *   <li>{@link #ENDED} (1): there a wall stands across the crest, and a roof slab that touches nothing is left out. New
 *       worlds get it.</li>
 * </ul>
 */
public final class WorldCastles {
    public static final int POINTED = 0, ENDED = 1;
    public static final int CURRENT = ENDED;
    /** Key in the world's {@code feature_versions} map. */
    public static final String KEY = "castles";

    private static volatile int version = POINTED;

    private WorldCastles() {
    }

    public static int version() {
        return version;
    }

    /** Whether a yard ends in a wall across where it would run out into a point. */
    public static boolean ended() {
        return version >= ENDED;
    }

    /** Changes no terrain; plans of castles are forgotten when a world closes. */
    public static void set(int v) {
        version = Math.max(POINTED, Math.min(CURRENT, v));
    }
}
