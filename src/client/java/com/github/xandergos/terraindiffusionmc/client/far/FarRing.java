package com.github.xandergos.terraindiffusionmc.client.far;

import com.github.xandergos.terraindiffusionmc.far.FarWorld;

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
    /** Water of two rings so near to one another in height (blocks) is the same water. */
    private static final float ALIKE = 0.5f;

    /** The place of the first corner in cells (its place in the world is that times {@link #cell}), and a cell's width in blocks. */
    final int i0, j0;
    final double cell;
    /** Blocks over the sea, row by row (rows go along z). NaN: nothing is known of the ground there (yet), and nothing is drawn. */
    final float[] height = new float[CORNERS * CORNERS];
    /** sRGB colour in the lower three bytes (red highest), over it what lies there. */
    final int[] colour = new int[CORNERS * CORNERS];
    /**
     * Blocks over the sea of the water's surface: a sheet of its own through the same corners, to be seen where it lies higher than
     * the ground. Away from lakes and rivers it is the sea's, which lies under all land.
     */
    final float[] water = new float[CORNERS * CORNERS];
    /** The lowest ground of each patch and the highest of ground and water, row by row. */
    final float[] low = new float[PATCHES * PATCHES], high = new float[PATCHES * PATCHES];
    /** Whether any water of the patch can be seen. */
    final boolean[] wet = new boolean[PATCHES * PATCHES];
    /** Whether there is ground at every corner of the patch: only then it is drawn. */
    final boolean[] whole = new boolean[PATCHES * PATCHES];
    /** What stands in for a corner's own ground until that is made: finished ground with points farther apart, or the smooth ground, which may lie two hundred metres over what belongs there. */
    static final byte ROUGH = 1, SMOOTH = 2;
    /** The corners with ground that stands in for this ring's own, 0 where it is its own; null: all of it is. */
    byte[] standing;

    /** What tells of the trees at each corner ({@link FarWoods#pack}), and with what they are painted; null without any. */
    int[] wood;
    FarColours.Paint paint;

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

    /** Fills {@link #low}, {@link #high}, {@link #wet} and {@link #whole}. */
    void bounds() {
        Arrays.fill(low, Float.MAX_VALUE);
        Arrays.fill(high, -Float.MAX_VALUE);
        Arrays.fill(whole, true);
        for (int a = 0; a < PATCHES; a++) {
            for (int b = 0; b < PATCHES; b++) {
                int k = a * PATCHES + b;
                for (int r = a * PATCH; r <= (a + 1) * PATCH; r++) {
                    for (int c = b * PATCH; c <= (b + 1) * PATCH; c++) {
                        float h = height[r * CORNERS + c], w = water[r * CORNERS + c];
                        if (Float.isNaN(h)) {
                            whole[k] = false;
                            continue;
                        }
                        low[k] = Math.min(low[k], h);
                        high[k] = Math.max(high[k], Math.max(h + trees(r * CORNERS + c), w));
                        wet[k] |= w > h;
                    }
                }
            }
        }
    }

    /** The height as the drawing takes it: at the edge of what is there, where only the light on its neighbours asks for it, their mean. */
    float lit(int k) {
        if (!Float.isNaN(height[k])) return height[k] + wood(k);
        int r = k / CORNERS, c = k % CORNERS, n = 0;
        float sum = 0;
        for (int i = Math.max(0, r - 1); i <= Math.min(CELLS, r + 1); i++) {
            for (int j = Math.max(0, c - 1); j <= Math.min(CELLS, c + 1); j++) {
                float h = height[i * CORNERS + j];
                if (Float.isNaN(h)) continue;
                sum += h;
                n++;
            }
        }
        return n == 0 ? 0 : sum / n;
    }

    /** How high the wood stands on average over a corner, a little higher or lower at each: the smooth land is drawn at its top. */
    private float wood(int k) {
        if (wood == null || water[k] > height[k]) return 0;
        double cover = FarWoods.cover(paint.trees(), wood[k]);
        // (by the corner's place in the world, so that two rings have the same there)
        return cover < 0.01 ? 0 : (float) (cover * paint.trees().high()[FarWoods.biome(wood[k])] * FarWoods.uneven((j0 + k % CORNERS) * cell, (i0 + k / CORNERS) * cell));
    }

    /** Whether the ring inside this one covers the patch (row a, column b). */
    boolean covered(FarRing inner, int a, int b) {
        if (inner == null) return false;
        int i = 2 * (i0 + a * PATCH) - inner.i0, j = 2 * (j0 + b * PATCH) - inner.j0;
        return i >= 0 && j >= 0 && i + 2 * PATCH <= CELLS && j + 2 * PATCH <= CELLS;
    }

    /**
     * Joins the land of this ring to the next one out: at the edge the ground is exactly the outer one's as it is drawn,
     * {@link #JOIN} cells further in it is this one's own; where the outer one has none there is none between. The water is the outer one's at the edge alone: what is seen of it
     * between is settled by the ground, and a lake has one height in every ring.
     */
    void join(float[] own, float[] ownWater, int[] ownColour, FarRing outer) {
        // what is seen of the next ring from above: its ground, or the water over it; the sea is the same in every ring and needs none of this
        float[] outerTop = outer == null ? null : outer.height.clone();
        for (int k = 0; outer != null && k < outerTop.length; k++) if (outer.water[k] > outerTop[k] && outer.water[k] > FarWorld.SEA) outerTop[k] = outer.water[k];
        for (int r = 0, k = 0; r < CORNERS; r++) {
            int er = Math.min(r, CELLS - r);
            for (int c = 0; c < CORNERS; c++, k++) {
                int e = Math.min(er, Math.min(c, CELLS - c));
                if (outer == null || e >= JOIN) {
                    height[k] = own[k];
                    water[k] = ownWater[k];
                    colour[k] = ownColour[k];
                    continue;
                }
                double w = (double) e / JOIN;
                w = w * w * (3 - 2 * w);
                // Only a sheet that both rings have stays one. Water that is painted here lies on ground raised to it, which goes over into the next ring's; so does that of
                // a deep river or lake that only one of the two has, else its water would stand over its neighbours like a wall.
                int there = outer.nearest(i0 + r, j0 + c);
                boolean sheet = ownWater[k] > own[k] && ownWater[k] > FarWorld.SEA, both = sheet && outer.water[there] > outer.height[there] && Math.abs(outer.water[there] - ownWater[k]) < ALIKE;
                height[k] = e == 0 || both ? (float) (w * own[k] + (1 - w) * outer.at(outer.height, i0 + r, j0 + c))
                        : (float) (w * (sheet ? ownWater[k] : own[k]) + (1 - w) * outer.at(outerTop, i0 + r, j0 + c));
                water[k] = e == 0 ? outer.at(outer.water, i0 + r, j0 + c) : both ? ownWater[k] : (float) FarWorld.SEA;
                int fresh = SOFT << 24 | FarLand.FRESH;
                colour[k] = e == 0 || both ? mix(outer.colour[there], ownColour[k], w)
                        : mix(outer.water[there] > outer.height[there] && outer.water[there] > FarWorld.SEA ? fresh : outer.colour[there], sheet ? fresh : ownColour[k], w);
            }
        }
        bounds();
    }

    /** The trees of this ring, towards its edge those of the next one out. */
    void woods(int[] own, FarColours.Paint paint, FarRing outer) {
        this.paint = paint;
        if (paint == null) return;
        wood = own.clone();
        if (outer == null || outer.wood == null) return;
        for (int r = 0, k = 0; r < CORNERS; r++) {
            int er = Math.min(r, CELLS - r);
            for (int c = 0; c < CORNERS; c++, k++) if (Math.min(er, Math.min(c, CELLS - c)) < JOIN / 2) wood[k] = outer.wood[outer.nearest(i0 + r, j0 + c)];
        }
    }

    /** How high trees may stand over a corner (blocks). */
    float trees(int k) {
        return wood == null || FarWoods.cover(paint.trees(), wood[k]) < 0.01 ? 0 : 1.2f * paint.trees().high()[FarWoods.biome(wood[k])] + 1;
    }

    /** The ground or water of this ring at a corner of the ring inside it (counted in its cells): there every second one is on this ring's lines. */
    private float at(float[] height, int i, int j) {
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

    /**
     * The corners of all rings from the eye, as the programs take them: counted in cells of the innermost ring they are whole
     * numbers, so a corner two rings have in common lies in both at the same place to the last bit.
     *
     * @param at  {@code uFarRing}: for each ring its first corner (x, z) from the corner before the eye, its cells' width, and the last of the four left alone
     * @param eye {@code uFarGrid}: width of the innermost ring's cells in blocks, the eye's place in its own (x, z)
     */
    static void places(FarRing[] rings, double x, double z, float[] at, float[] eye) {
        double unit = 0;
        for (int k = 0; k < rings.length && unit == 0; k++) if (rings[k] != null) unit = rings[k].cell / (1 << k);
        if (unit == 0) return;
        long ex = (long) Math.floor(x / unit), ez = (long) Math.floor(z / unit);
        eye[0] = (float) unit;
        eye[1] = (float) (x - ex * unit);
        eye[2] = (float) (z - ez * unit);
        for (int k = 0; k < rings.length; k++) {
            if (rings[k] == null) continue;
            at[4 * k] = ((long) rings[k].j0 << k) - ex;
            at[4 * k + 1] = ((long) rings[k].i0 << k) - ez;
            at[4 * k + 2] = 1 << k;
        }
    }

    /** The sea alone: the water's surface away from lakes and rivers. */
    static float[] sea() {
        float[] s = new float[CORNERS * CORNERS];
        Arrays.fill(s, (float) FarWorld.SEA);
        return s;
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
