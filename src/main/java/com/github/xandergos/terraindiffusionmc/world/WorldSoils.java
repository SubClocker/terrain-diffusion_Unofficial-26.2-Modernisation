package com.github.xandergos.terraindiffusionmc.world;

/**
 * Which ground profile a world generates under its top block (see
 * {@link com.github.xandergos.terraindiffusionmc.worldgen.soil.SoilRuleSource}), fixed when the world
 * is created and stored in the world settings' feature versions ({@link WorldFeatureVersions}) under {@code "soils"}.
 *
 * <ul>
 *   <li>{@link #CLASSIC} (0): worlds made before: each biome's own under layer (mostly dirt) over rock.</li>
 *   <li>{@link #PROFILES} (1): soils by climate and rock: horizons, regolith at true thickness by slope,
 *   hollow and drainage, and a rubbly transition into the strata. New worlds get it.</li>
 * </ul>
 */
public final class WorldSoils {
    /** The key in the world settings' feature versions. */
    public static final String KEY = "soils";
    public static final int CLASSIC = 0, PROFILES = 1;
    public static final int CURRENT = PROFILES;

    private static volatile int version = CURRENT;

    private WorldSoils() {
    }

    public static int version() {
        return version;
    }

    public static boolean profiles() {
        return version >= PROFILES;
    }

    /** @return true if it changed */
    public static boolean set(int v) {
        int next = Math.max(CLASSIC, Math.min(CURRENT, v));
        boolean changed = next != version;
        version = next;
        return changed;
    }
}
