package com.github.xandergos.terraindiffusionmc.world;

import net.minecraft.server.level.ServerLevel;

/**
 * Which generation of vegetation disturbance a world uses (avalanche chutes, burn patches, windthrow gaps and
 * landslide scars: {@code worldgen.disturbance}), fixed when the world is created and kept in its own saved
 * file ({@link DisturbanceSettingsState}).
 *
 * <ul>
 *   <li>{@link #CLASSIC} (0): worlds made before: uniform forests, decoration exactly as before (both hooks
 *   return before doing anything).</li>
 *   <li>{@link #V1} (1): the disturbance field. New worlds get it.</li>
 * </ul>
 * The field needs at least {@link #MIN_SCALE} (coarser scales make its patches smaller than a tree).
 */
public final class WorldDisturbance {
    public static final int CLASSIC = 0, V1 = 1;
    public static final int CURRENT = V1;
    /** Below this world scale (more than 7.5 m per block) the field is off; the version is still saved. */
    public static final int MIN_SCALE = 4;

    private static volatile int version = CURRENT;

    private WorldDisturbance() {
    }

    public static int version() {
        return version;
    }

    /** Whether chunks generated now get disturbance patches. */
    public static boolean enabled() {
        return version >= V1 && WorldScaleManager.getCurrentScale() >= MIN_SCALE;
    }

    public static void set(int v) {
        version = Math.max(CLASSIC, Math.min(CURRENT, v));
    }

    /**
     * Reads (or decides and saves) the world's version: the saved value when there is one, else
     * {@link #CURRENT} for a world being created and {@link #CLASSIC} for a world played before.
     */
    public static void initialize(ServerLevel overworld, boolean newWorld) {
        DisturbanceSettingsState s = overworld.getDataStorage().computeIfAbsent(DisturbanceSettingsState.TYPE);
        if (s.version() < 0) s.setVersion(newWorld ? CURRENT : CLASSIC);
        set(s.version());
        com.github.xandergos.terraindiffusionmc.worldgen.disturbance.DisturbanceField.clearCaches();
        org.slf4j.LoggerFactory.getLogger("terrain-diffusion-mc").info(
                "Terrain Diffusion: disturbance version {} ({})", version, enabled() ? "on" : "off at this scale or version");
    }

    /** After a server stops: today's version again, no cached samples. */
    public static void reset() {
        set(CURRENT);
        com.github.xandergos.terraindiffusionmc.worldgen.disturbance.DisturbanceField.clearCaches();
    }
}
