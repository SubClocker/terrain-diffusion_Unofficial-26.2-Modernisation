package com.github.xandergos.terraindiffusionmc.world;

import java.util.concurrent.atomic.AtomicReference;

/**
 * How many hot springs a world has ({@code pipeline.SpringField}), chosen when it is created and kept in
 * {@link WorldScaleSettingsState} under {@code feature_versions["hot_springs"]}. Fixed after that: towns are founded by them.
 *
 * <ul>
 *   <li>{@link #NONE} (0): none; also worlds made before there were any.</li>
 *   <li>{@link #EARTH} (1): as many as on Earth, few and far between. New worlds get it.</li>
 *   <li>{@link #MORE} (2): three times as many.</li>
 * </ul>
 */
public final class WorldSprings {
    public static final int NONE = 0, EARTH = 1, MORE = 2;
    public static final int DEFAULT = EARTH;
    /** Key in the world's {@code feature_versions} map. */
    public static final String KEY = "hot_springs";

    private static volatile int version = DEFAULT;
    private static final AtomicReference<Integer> PENDING = new AtomicReference<>();

    private WorldSprings() {
    }

    public static int version() {
        return version;
    }

    public static boolean on() {
        return version != NONE;
    }

    /** How many times Earth's springs the world has. */
    public static double times() {
        return version == MORE ? 3 : version == EARTH ? 1 : 0;
    }

    /** @return true if it changed (terrain caches must then be dropped) */
    public static boolean set(int v) {
        int next = Math.max(NONE, Math.min(MORE, v));
        boolean changed = next != version;
        version = next;
        return changed;
    }

    // ---- world-creation handoff (client and integrated server share the JVM) ----

    public static void setPending(int v) {
        PENDING.set(Math.max(NONE, Math.min(MORE, v)));
    }

    public static int pendingOrDefault() {
        Integer p = PENDING.get();
        return p == null ? DEFAULT : p;
    }

    public static void consumePending() {
        PENDING.set(null);
    }
}
