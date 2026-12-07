package com.github.xandergos.terraindiffusionmc.farming;

import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * Other mods that set crop growth by season or climate. With one of them loaded, the climate part of farming is left to
 * it (two climate models on one crop would multiply), and only the soil part stays.
 */
public final class FarmCompat {
    private static final Logger LOG = LoggerFactory.getLogger("terrain-diffusion-mc");
    /** Mod ids that own crop climate: Serene Seasons, Fabric Seasons. */
    private static final List<String> SEASON_MODS = List.of("sereneseasons", "seasons");
    private static final String OWNER = SEASON_MODS.stream()
            .filter(id -> FabricLoader.getInstance().isModLoaded(id)).findFirst().orElse(null);
    private static boolean logged;

    private FarmCompat() {
    }

    /** Whether another mod owns crop climate (the climate part is off). */
    public static boolean climateOff() {
        return OWNER != null;
    }

    /** The mod id that owns crop climate, or null. */
    public static String owner() {
        return OWNER;
    }

    /** Logs once (at server start) what farming does with the mods present. */
    public static void logOnce() {
        if (logged) return;
        logged = true;
        if (OWNER != null) {
            LOG.info("Terrain Diffusion: '{}' is loaded and sets crop growth by season; farming keeps only the soil "
                    + "quality, not its crop climate", OWNER);
        }
    }
}
