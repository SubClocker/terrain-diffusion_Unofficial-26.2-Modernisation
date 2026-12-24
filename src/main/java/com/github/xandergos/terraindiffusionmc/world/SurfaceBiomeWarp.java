package com.github.xandergos.terraindiffusionmc.world;

import com.github.xandergos.terraindiffusionmc.pipeline.FastNoiseLite;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiomeMembership;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;

import java.util.function.Function;

/**
 * The biome lookup of the surface rules in worlds with natural biome borders: the biome is read
 * {@link #AMPLITUDE} blocks or less away, along a smooth simplex displacement of {@link #WAVELENGTH}
 * blocks, so soil edges curve and interlock instead of following vanilla's 4-block biome cells
 * (vanilla's zoom then works on the displaced position). A pure function of the block position, so
 * neighbouring chunks agree. Only applied where both the block's own biome and the displaced one are
 * Terrain Diffusion's, so other dimensions and other mods' biomes are untouched.
 */
public final class SurfaceBiomeWarp {
    static final float AMPLITUDE = 3f, WAVELENGTH = 12f;
    private static final FastNoiseLite WX = simplex(515151), WZ = simplex(525252);

    private SurfaceBiomeWarp() {
    }

    public static Function<BlockPos, Holder<Biome>> wrap(Function<BlockPos, Holder<Biome>> getter) {
        if (!WorldBiomes.ecotones()) return getter;
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();   // one surface pass runs on one thread
        return pos -> at(getter, pos, m);
    }

    /**
     * The biome the surface rules see at {@code pos} (the displaced one), for the other places that
     * must agree with the soil: the placement biome check of features (so trees and plants grow on
     * the soil of their own biome) and the top block carvers expose. Unchanged in classic worlds.
     */
    public static Holder<Biome> at(Function<BlockPos, Holder<Biome>> getter, BlockPos pos) {
        if (!WorldBiomes.ecotones()) return getter.apply(pos);
        return at(getter, pos, new BlockPos.MutableBlockPos());
    }

    private static Holder<Biome> at(Function<BlockPos, Holder<Biome>> getter, BlockPos pos, BlockPos.MutableBlockPos m) {
        Holder<Biome> own = getter.apply(pos);
        if (!TDBiomeMembership.contains(own.value())) return own;
        double x = pos.getX() / (double) WAVELENGTH, z = pos.getZ() / (double) WAVELENGTH;
        int dx = Math.round(AMPLITUDE * WX.at(x, z)), dz = Math.round(AMPLITUDE * WZ.at(x, z));
        if (dx == 0 && dz == 0) return own;
        Holder<Biome> there = getter.apply(m.set(pos.getX() + dx, pos.getY(), pos.getZ() + dz));
        return TDBiomeMembership.contains(there.value()) ? there : own;
    }

    private static FastNoiseLite simplex(int seed) {
        FastNoiseLite n = new FastNoiseLite(seed);
        n.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        n.SetFrequency(1f);
        return n;
    }
}
