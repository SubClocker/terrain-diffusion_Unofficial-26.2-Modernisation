package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.world.WorldSeaIce;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;

import static com.github.xandergos.terraindiffusionmc.worldgen.TDBiome.*;

/**
 * Sea biomes of open-seas worlds ({@link WorldSeaIce#OPEN_SEAS}): no pack ice, multiyear ice or Iceberg Alley; an ice
 * shelf only where a land ice sheet reaches the coast and the sea is cold enough ({@link SeaIceField}). Every other
 * cold sea is POLAR_SEA or COLD_SEA as before. Called from the first line of {@code BiomeClassifier.sea}.
 */
final class SeaIceRules {
    private SeaIceRules() {
    }

    static boolean openSeas() {
        return WorldSeaIce.openSeas();
    }

    static TDBiome sea(BiomeClassifier.Pixel x) {
        if (x.t < SeaIceField.SHELF_T_START && x.elev > SeaIceField.MAX_DEPTH_M
                && SeaIceField.iceShelfAt(x.mx, x.mz, x.t)) return ICE_SHELF;
        if (x.t < 3f) return POLAR_SEA;
        if (x.t < 11f) return COLD_SEA;
        if (x.t < 20f) return TEMPERATE_SEA;
        if (x.elev > -70f && x.t >= 22f && x.patch + 0.4f * x.detail > -0.05f) return CORAL_REEF;
        return TROPICAL_SEA;
    }
}
