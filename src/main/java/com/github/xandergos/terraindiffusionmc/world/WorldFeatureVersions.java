package com.github.xandergos.terraindiffusionmc.world;

import java.util.Map;

/**
 * Per-world versions of generation features, kept in one shared map in {@link WorldScaleSettingsState}
 * (saved as {@code feature_versions}), so each feature can add its own key without a new codec field
 * ({@code RecordCodecBuilder.group} takes at most 16). A key that is missing reads 0: the world was made
 * before that feature existed and keeps the chunks it had.
 *
 * <p>Keys in use: {@code "sea_ice"} ({@link WorldSeaIce}), {@code "soils"} ({@link WorldSoils}).
 */
public final class WorldFeatureVersions {
    private WorldFeatureVersions() {
    }

    /** The saved version of a feature, or 0 when the world has none. */
    public static int get(Map<String, Integer> saved, String key) {
        Integer v = saved == null ? null : saved.get(key);
        return v == null ? 0 : v;
    }
}
