package com.github.xandergos.terraindiffusionmc.world;

import java.util.concurrent.atomic.AtomicReference;

/**
 * Whether a world's seas carry sea ice, fixed when the world is created (key {@code "sea_ice"} of
 * {@link WorldFeatureVersions}, read and written only through {@link #KEY}), so worlds made before keep
 * generating the chunks they had.
 *
 * <ul>
 *   <li>{@link #CLASSIC} (0): worlds made before: pack ice, multiyear ice, Iceberg Alley, icebergs and blue ice in
 *   polar seas, sheet ice frozen onto cold seas at generation, ice shelves wherever the sea is cold enough.</li>
 *   <li>{@link #OPEN_SEAS} (1): the sea is open water. The only ice on it is a floating ice shelf fed by a land ice
 *   sheet that reaches the coast ({@code SeaIceField}). No icebergs, blue ice or frozen sea surface at
 *   generation.</li>
 * </ul>
 * Runtime freezing of the sea (all worlds) is handled separately by {@code SeaNoFreezeMixin}.
 */
public final class WorldSeaIce {
    /** The world-settings key. Switching to a dedicated codec field is a change of this accessor only. */
    public static final String KEY = "sea_ice";
    public static final int CLASSIC = 0, OPEN_SEAS = 1;
    public static final int CURRENT = OPEN_SEAS;

    private static volatile int version = CURRENT;

    private WorldSeaIce() {
    }

    public static int version() {
        return version;
    }

    /** Whether tiles and chunks generated now have open seas (version 1). */
    public static boolean openSeas() {
        return version >= OPEN_SEAS;
    }

    /** @return true if it changed (terrain caches must then be dropped) */
    public static boolean set(int v) {
        int next = Math.max(CLASSIC, Math.min(CURRENT, v));
        boolean changed = next != version;
        version = next;
        return changed;
    }

    /** The version saved in a world's settings (0 when absent). */
    public static int saved(WorldScaleSettingsState s) {
        return s.getFeatureVersion(KEY);
    }

    /** Stores the version in a world's settings. */
    public static void save(WorldScaleSettingsState s, int v) {
        s.setFeatureVersion(KEY, v);
    }
}
