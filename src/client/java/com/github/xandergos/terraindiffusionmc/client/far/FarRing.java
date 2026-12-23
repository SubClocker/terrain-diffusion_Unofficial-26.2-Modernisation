package com.github.xandergos.terraindiffusionmc.client.far;

/**
 * One square of far land: {@link #CELLS} x {@link #CELLS} cells, heights and colours at their corners. Rings lie inside one
 * another, each with cells twice as wide as the next one in.
 */
final class FarRing {
    /** Cells along a side: a multiple of {@link FarIris#PATCH}. */
    static final int CELLS = 512, CORNERS = CELLS + 1;

    /** The first corner's place in the world (blocks) and the width of a cell. */
    final double x0, z0;
    final float cell;
    /** Blocks over the sea, row by row (rows go along z). */
    final float[] height = new float[CORNERS * CORNERS];
    /** sRGB colour in the lower three bytes (red highest), over it what lies there: Photon's material number. */
    final int[] colour = new int[CORNERS * CORNERS];

    FarRing(double x0, double z0, float cell) {
        this.x0 = x0;
        this.z0 = z0;
        this.cell = cell;
    }
}
