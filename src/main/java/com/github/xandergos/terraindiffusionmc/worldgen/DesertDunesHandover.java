package com.github.xandergos.terraindiffusionmc.worldgen;

import com.github.xandergos.terraindiffusionmc.pipeline.DesertDunes;
import com.github.xandergos.terraindiffusionmc.world.WorldDesert;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;

/**
 * feat-desert: how {@link DunesFeature} steps aside for the heightmap dunes of desert version 1. In the hot, cold and
 * coastal deserts the feature yields entirely; in the other sandy biomes (sandhills prairie, coastal dune fields,
 * beaches, gypsum dunes) it keeps its dunes but leaves any column that already carries a heightmap dune.
 */
final class DesertDunesHandover {
    private DesertDunesHandover() {
    }

    static boolean yields(ResourceKey<Biome> biome) {
        if (!WorldDesert.on()) return false;
        return biome.equals(TDBiome.HOT_DESERT.key) || biome.equals(TDBiome.COLD_DESERT.key)
                || biome.equals(TDBiome.COASTAL_DESERT.key);
    }

    static boolean duneColumn(int x, int z) {
        if (!WorldDesert.on()) return false;
        byte c = DesertSurfaceRule.classAt(x, z);
        return c == DesertDunes.DUNE || c == DesertDunes.RED_DUNE;
    }
}
