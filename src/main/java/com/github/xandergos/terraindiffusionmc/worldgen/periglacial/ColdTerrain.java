package com.github.xandergos.terraindiffusionmc.worldgen.periglacial;

import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;

/**
 * What the cold-ground and peatland patterns read of the world: ground height, river and lake water, the
 * classifier biome and the climate, all pure functions of position. {@link TileTerrain} reads the terrain tiles
 * (the game); tests and the offline renders plug in synthetic ground.
 */
public interface ColdTerrain {
    /** Height of the ground surface (metres, sub-block precision), or NaN where unknown. */
    float heightM(int x, int z);

    /** Whether a river or lake covers (x, z). */
    boolean water(int x, int z);

    /** Classifier biome at (x, z), or null. */
    TDBiome biome(int x, int z);

    /**
     * Climate at (x, z), corrected to the ground height: {@code out[0]} mean annual air temperature (deg C),
     * {@code out[1]} standard deviation of the monthly means (deg C), {@code out[2]} annual precipitation (mm).
     * False where no climate is known.
     */
    boolean climate(int x, int z, float[] out);

    /** World metres per block. */
    double metresPerBlock();

    /** World seed. */
    long seed();
}
