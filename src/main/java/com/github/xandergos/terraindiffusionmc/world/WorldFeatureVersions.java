package com.github.xandergos.terraindiffusionmc.world;

import java.util.Map;
import java.util.TreeMap;

/**
 * Per-world versions of generation features, kept in one shared map in {@link WorldScaleSettingsState}
 * (saved as {@code feature_versions}), so each feature can add its own key without a new codec field
 * ({@code RecordCodecBuilder.group} takes at most 16). A key that is missing reads 0: the world was made
 * before that feature existed and keeps the chunks it had.
 *
 * <p>Keys in use: {@code "sea_ice"} ({@link WorldSeaIce}).
 */
public final class WorldFeatureVersions {
    private WorldFeatureVersions() {
    }

    /** The saved version of a feature, or 0 when the world has none. */
    public static int get(Map<String, Integer> saved, String key) {
        Integer v = saved == null ? null : saved.get(key);
        return v == null ? 0 : v;
    }

    /**
     * Folds the active feature versions into a tile cache key. Returns {@code options} unchanged while every
     * feature is at version 0, so worlds that use none of them keep their existing cache keys.
     */
    public static int mixInto(int options) {
        Map<String, Integer> active = new TreeMap<>();
        if (WorldSeaIce.version() != 0) active.put("sea_ice", WorldSeaIce.version());
        if (active.isEmpty()) return options;
        return options * 31 + 0x5EA1CE + active.hashCode() * 1_000_003;
    }
}
