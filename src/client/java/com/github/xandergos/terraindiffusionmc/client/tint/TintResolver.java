package com.github.xandergos.terraindiffusionmc.client.tint;

import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.biome.Biome;

/**
 * Stands in for one of vanilla's biome colour resolvers: Terrain Diffusion's biomes take the smooth
 * colour of {@link TintField}, every other biome (vanilla's, other mods', other dimensions') and any
 * place without a field keeps the original resolver's colour. The biome passed in is that of the
 * block (vanilla's 4-block zig-zag between biome cells); the field already holds the neighbourhood, so
 * for the mod's biomes only the position counts.
 */
public final class TintResolver implements ColorResolver {
    private final int channel;
    private final ColorResolver original;

    public TintResolver(int channel, ColorResolver original) {
        this.channel = channel;
        this.original = original;
    }

    public ColorResolver original() {
        return original;
    }

    @Override
    public int getColor(Biome biome, double x, double z) {
        if (TintField.active() && TintField.covers(biome) && (channel != TintField.WATER || TintField.waterBlended())) {
            int c = TintField.sample(channel, x, z);
            if (c >= 0) return c;
        }
        return original.getColor(biome, x, z);
    }
}
