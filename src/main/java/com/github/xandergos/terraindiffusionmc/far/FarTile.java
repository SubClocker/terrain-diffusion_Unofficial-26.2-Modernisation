package com.github.xandergos.terraindiffusionmc.far;

/**
 * A square of far land: {@link #side} x {@link #side} points, rows along z. A point stands for the square of {@link #step} x
 * {@link #step} points of the terrain model around it.
 *
 * @param step   points of the terrain model along a side of one point here
 * @param metres height over the sea; below it the sea's bed
 * @param water  null where there is none, or nothing is known of it
 * @param colour sRGB as seen from above; -1 at sea
 * @param biome  the biome there ({@link com.github.xandergos.terraindiffusionmc.worldgen.TDBiome#id}); null where it is not known yet
 * @param climate of the coarse cells only, else null
 */
public record FarTile(int step, int side, float[] metres, Water water, int[] colour, byte[] biome, Climate climate) {
    /**
     * Lakes and rivers.
     *
     * @param share   how much of the square a point stands for is under water (255: all of it)
     * @param surface height of the water's surface over the sea (whole m) where there is some
     */
    public record Water(byte[] share, short[] surface) {
    }

    /** The year's mean temperature (deg C) at the cell's mean height, and how far the seasons move it either way. */
    public record Climate(float[] mean, float[] swing) {
    }
}
