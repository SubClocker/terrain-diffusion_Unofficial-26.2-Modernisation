package com.github.xandergos.terraindiffusionmc.client.far;

import java.util.Arrays;

/**
 * One square of far land: {@link #CELLS} x {@link #CELLS} cells, heights and colours at their corners. Rings lie inside one
 * another, each with cells half as wide as the next one out, and corners where that one has some.
 */
final class FarRing {
    /** Cells along a side, and along a side of the patches a ring is drawn in: a ring's middle quarter is made of whole patches of it. */
    static final int CELLS = 512, PATCH = 32, PATCHES = CELLS / PATCH, CORNERS = CELLS + 1;
    /** In so many cells before its edge a ring's ground goes over into the next one's, so there is no gap and no step between them. */
    static final int JOIN = 48;
    /** What lies at a corner (the pack's number for the material), in the colour's upper byte. */
    static final int SOFT = 2, STONE = 6;

    /** The place of the first corner in cells (its place in the world is that times {@link #cell}), and a cell's width in blocks. */
    final int i0, j0;
    final double cell;
    /** Blocks over the sea, row by row (rows go along z). */
    final float[] height = new float[CORNERS * CORNERS];
    /** sRGB colour in the lower three bytes (red highest), over it what lies there. */
    final int[] colour = new int[CORNERS * CORNERS];
    /** The lowest and highest ground of each patch, row by row. */
    final float[] low = new float[PATCHES * PATCHES], high = new float[PATCHES * PATCHES];

    FarRing(int i0, int j0, double cell) {
        this.i0 = i0;
        this.j0 = j0;
        this.cell = cell;
    }

    double x0() {
        return j0 * cell;
    }

    double z0() {
        return i0 * cell;
    }

    /** Fills {@link #low} and {@link #high}. */
    void bounds() {
        Arrays.fill(low, Float.MAX_VALUE);
        Arrays.fill(high, -Float.MAX_VALUE);
        for (int a = 0; a < PATCHES; a++) {
            for (int b = 0; b < PATCHES; b++) {
                int k = a * PATCHES + b;
                for (int r = a * PATCH; r <= (a + 1) * PATCH; r++) {
                    for (int c = b * PATCH; c <= (b + 1) * PATCH; c++) {
                        float h = height[r * CORNERS + c];
                        low[k] = Math.min(low[k], h);
                        high[k] = Math.max(high[k], h);
                    }
                }
            }
        }
    }

    /** Whether the ring inside this one covers the patch (row a, column b). */
    boolean covered(FarRing inner, int a, int b) {
        if (inner == null) return false;
        int i = 2 * (i0 + a * PATCH) - inner.i0, j = 2 * (j0 + b * PATCH) - inner.j0;
        return i >= 0 && j >= 0 && i + 2 * PATCH <= CELLS && j + 2 * PATCH <= CELLS;
    }

    /**
     * Joins the land of this ring to the next one out: at the edge the ground is exactly the outer one's as it is drawn,
     * {@link #JOIN} cells further in it is this one's own.
     */
    void join(float[] own, int[] ownColour, FarRing outer) {
        for (int r = 0, k = 0; r < CORNERS; r++) {
            int er = Math.min(r, CELLS - r);
            for (int c = 0; c < CORNERS; c++, k++) {
                int e = Math.min(er, Math.min(c, CELLS - c));
                if (outer == null || e >= JOIN) {
                    height[k] = own[k];
                    colour[k] = ownColour[k];
                    continue;
                }
                double w = (double) e / JOIN;
                w = w * w * (3 - 2 * w);
                height[k] = (float) (w * own[k] + (1 - w) * outer.heightAt(i0 + r, j0 + c));
                colour[k] = mix(outer.colour[outer.nearest(i0 + r, j0 + c)], ownColour[k], w);
            }
        }
        bounds();
    }

    /** The ground of this ring at a corner of the ring inside it (counted in its cells): there every second one is on this ring's lines. */
    float heightAt(int i, int j) {
        int a = Math.floorDiv(i, 2) - i0, b = Math.floorDiv(j, 2) - j0, k = a * CORNERS + b;
        boolean oi = (i & 1) != 0, oj = (j & 1) != 0;
        if (oi && oj) return (height[k + 1] + height[k + CORNERS]) / 2;   // (the triangles' common side)
        return oi ? (height[k] + height[k + CORNERS]) / 2 : oj ? (height[k] + height[k + 1]) / 2 : height[k];
    }

    /** The drawn ground between the corners (two triangles a cell), at a place in cells from the first corner (z, x). */
    float between(double u, double v) {
        int i = Math.min(CELLS - 1, (int) u), j = Math.min(CELLS - 1, (int) v), k = i * CORNERS + j;
        double a = u - i, b = v - j;
        float h = height[k], x = height[k + 1], z = height[k + CORNERS], d = height[k + CORNERS + 1];
        return (float) (a + b <= 1 ? h + b * (x - h) + a * (z - h) : d + (1 - b) * (z - d) + (1 - a) * (x - d));
    }

    int nearest(int i, int j) {
        return (Math.floorDiv(i, 2) - i0) * CORNERS + Math.floorDiv(j, 2) - j0;
    }

    /** From a to b; what lies there is the nearer one's. */
    static int mix(int a, int b, double w) {
        int v = (int) Math.round(256 * w), u = 256 - v;
        return (v < 128 ? a : b) & 0xff000000
                | ((a >> 16 & 255) * u + (b >> 16 & 255) * v >> 8) << 16
                | ((a >> 8 & 255) * u + (b >> 8 & 255) * v >> 8) << 8
                | (a & 255) * u + (b & 255) * v >> 8;
    }
}
