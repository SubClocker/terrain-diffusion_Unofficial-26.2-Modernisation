package com.github.xandergos.terraindiffusionmc.far;

/**
 * A square of far land: {@link #side} x {@link #side} points, rows along z. A point stands for the square of {@link #step} x
 * {@link #step} points of the terrain model around it.
 *
 * @param step   points of the terrain model along a side of one point here
 * @param metres height over the sea; below it the sea's bed
 * @param water  0 dry, 1 river, 2 lake; null where nothing is known of it
 * @param colour sRGB as seen from above; -1 at sea
 * @param biome  the biome there ({@link com.github.xandergos.terraindiffusionmc.worldgen.TDBiome#id}); null where it is not known yet
 */
public record FarTile(int step, int side, float[] metres, byte[] water, int[] colour, byte[] biome) {
}
