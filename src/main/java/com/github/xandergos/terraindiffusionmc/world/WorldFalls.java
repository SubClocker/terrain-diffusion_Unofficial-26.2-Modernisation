package com.github.xandergos.terraindiffusionmc.world;

/**
 * Which generation of waterfalls a world uses (see
 * {@link com.github.xandergos.terraindiffusionmc.hydro.Waterfalls}), fixed when the world is created
 * and kept in {@link WorldScaleSettingsState} under {@code feature_versions["waterfalls"]}.
 *
 * <ul>
 *   <li>{@link #NONE} (0): worlds made before: a steep river is a smooth ramp of one-block steps.</li>
 *   <li>{@link #FALLS} (1): the drop of a short, steep stretch of a river carrying at least
 *   0.3 m^3/s is gathered into a waterfall with a plunge pool below it, and a curtain of falling
 *   water hangs over every drop of two blocks or more. New worlds get it.</li>
 * </ul>
 */
public final class WorldFalls {
    public static final int NONE = 0, FALLS = 1;
    public static final int CURRENT = FALLS;
    /** Key in the world's {@code feature_versions} map. */
    public static final String KEY = "waterfalls";

    private static volatile int version = NONE;

    private WorldFalls() {
    }

    public static int version() {
        return version;
    }

    public static boolean falls() {
        return version >= FALLS;
    }

    /** @return true if it changed (terrain caches must then be dropped) */
    public static boolean set(int v) {
        int next = Math.max(NONE, Math.min(CURRENT, v));
        boolean changed = next != version;
        version = next;
        return changed;
    }
}
