package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.weather.SeaSurface;
import com.github.xandergos.terraindiffusionmc.world.WorldSeaIce;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;

import static com.github.xandergos.terraindiffusionmc.worldgen.TDBiome.*;

/**
 * Sea biomes of open-seas worlds ({@link WorldSeaIce#OPEN_SEAS}): no pack ice, multiyear ice or Iceberg Alley; an ice
 * shelf only where a land ice sheet reaches the coast and the sea is cold enough ({@link SeaIceField}). A sea that
 * freezes over in winter is POLAR_SEA ({@link #winterIce}), any other cold one COLD_SEA. Called from the first line of
 * {@code BiomeClassifier.sea}.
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
        if (winterIce(x.t, x.tMin)) return POLAR_SEA;
        if (x.t < 11f) return COLD_SEA;
        if (x.t < 20f) return TEMPERATE_SEA;
        if (x.elev > -70f && x.t >= 22f && x.patch + 0.4f * x.detail > -0.05f) return CORAL_REEF;
        return TROPICAL_SEA;
    }

    /** Whether the sea freezes over in winter ({@link SeaSurface#freezesOver}). */
    static boolean winterIce(float t, float tMin) {
        return SeaSurface.freezesOver(t, tMin);
    }
}
