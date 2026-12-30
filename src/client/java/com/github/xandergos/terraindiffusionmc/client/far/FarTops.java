package com.github.xandergos.terraindiffusionmc.client.far;

import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.util.Arrays;

/**
 * The land of one set of rings as blocks: how high the block of a size at a place stands, what colour it has. The heights are
 * those of the smooth land (its own triangles) in the middle of each block. Nothing here depends on the eye, so a patch is
 * worked out once and kept ({@link FarBlocks}).
 */
final class FarTops {
    /** Blocks along a side of a patch, with the row of the next patch for the sides towards it. */
    static final int ROW = FarBlocks.SIDE + 1;
    /** In place of a height: there is no ground. */
    static final short NONE = Short.MIN_VALUE;
    /** Land that rises by one in so many or more goes up in steps as high as the blocks are wide. */
    private static final double STEEP = 8;

    final FarRing[] rings = new FarRing[FarLand.RINGS];
    private final Bounds[] bounds = new Bounds[FarLand.RINGS];
    private final boolean[][] shown = new boolean[FarLand.RINGS][];
    private final long[] x0 = new long[FarLand.RINGS], z0 = new long[FarLand.RINGS];
    private final int[] cell = new int[FarLand.RINGS];
    /** How far the outermost ring's ground reaches from its middle (blocks). */
    final double reach;

    // what find() found: the ring, the cell's first corner, where in the cell
    private FarRing ring;
    private int wide, k;
    private double u, v;
    // what top() found besides
    private double slopeX, slopeZ;
    // what bounds() found: lowest ground, highest ground or water, whether there is ground everywhere
    double low, high;
    boolean complete;

    /** @param before the land before this one: its rings are often the same */
    FarTops(FarRing[] of, FarTops before) {
        double far = 0;
        for (int r = 0; r < Math.min(of.length, rings.length); r++) {
            FarRing g = rings[r] = of[r];
            if (g == null) continue;
            bounds[r] = before != null && before.rings[r] == g ? before.bounds[r] : null;
            shown[r] = new boolean[FarRing.PATCHES * FarRing.PATCHES];
            for (int a = 0, n = 0; a < FarRing.PATCHES; a++) {
                for (int b = 0; b < FarRing.PATCHES; b++, n++) shown[r][n] = g.whole[n] && !g.covered(r == 0 ? null : rings[r - 1], a, b);
            }
            x0[r] = (long) Math.rint(g.x0());
            z0[r] = (long) Math.rint(g.z0());
            cell[r] = (int) Math.rint(g.cell);
            far = g.cell * FarRing.CELLS / 2;
        }
        reach = far;
    }

    /** Works out how high and low the land of one ring lies; false when that is done for all. Before that {@link #bounds} is not to be asked. */
    boolean more() {
        for (int r = 0; r < rings.length; r++) {
            if (rings[r] == null || bounds[r] != null) continue;
            bounds[r] = new Bounds(rings[r]);
            return true;
        }
        return false;
    }

    boolean of(FarRing[] others) {
        for (int r = 0; r < rings.length; r++) if (rings[r] != (r < others.length ? others[r] : null)) return false;
        return true;
    }

    /** Whether a place lies within this land. */
    boolean holds(double x, double z) {
        for (FarRing g : rings) if (g != null && x >= g.x0() && z >= g.z0() && x < g.x0() + g.cell * FarRing.CELLS && z < g.z0() + g.cell * FarRing.CELLS) return true;
        return false;
    }

    /** The ground shown at a place, given as twice its blocks, in the finest ring that has some there. */
    private boolean find(long twiceX, long twiceZ) {
        for (int r = 0; r < rings.length; r++) {
            if (rings[r] == null) continue;
            long w = 2L * cell[r], dx = twiceX - 2 * x0[r], dz = twiceZ - 2 * z0[r];
            if (dx < 0 || dz < 0 || dx >= w * FarRing.CELLS || dz >= w * FarRing.CELLS) continue;
            int j = (int) (dx / w), i = (int) (dz / w);
            if (!shown[r][i / FarRing.PATCH * FarRing.PATCHES + j / FarRing.PATCH]) continue;
            ring = rings[r];
            wide = cell[r];
            k = i * FarRing.CORNERS + j;
            u = (double) (dx - j * w) / w;
            v = (double) (dz - i * w) / w;
            return true;
        }
        return false;
    }

    /** The top of a block (x and z of its first corner in the world, its size as a power of two); {@link #NONE} without ground. */
    private short top(long x, long z, int size) {
        long s = 1L << size;
        if (!find(2 * x + s, 2 * z + s)) return NONE;
        float[] h = ring.height, w = ring.water;
        int n = FarRing.CORNERS;
        boolean first = u + v <= 1;
        int o = first ? k : k + n + 1;
        double a = first ? u : 1 - v, b = first ? v : 1 - u;   // (shares of the corners at +x and at +z)
        double ground = h[o] + a * (h[k + 1] - h[o]) + b * (h[k + n] - h[o]), water = w[o] + a * (w[k + 1] - w[o]) + b * (w[k + n] - w[o]);
        slopeX = (h[k + 1] - h[o]) / wide;
        slopeZ = (h[k + n] - h[o]) / wide;
        // Whole steps from the sea's level, as high as the blocks are wide on a slope, down to a single block on level ground: there
        // the land would else jump up or down where the size doubles. Land at least the first block over the water beside it, a bed at
        // least one under it.
        double want = s * Math.min(1, STEEP * Math.sqrt(slopeX * slopeX + slopeZ * slopeZ)), rise = 1;
        while (rise < want) rise *= 2;
        double top = Math.floor(ground / rise + 0.5) * rise;
        top = ground > water ? Math.max(top, Math.floor(water) + 1) : Math.min(top, Math.ceil(water) - 1);
        crown[0] = crown[1] = 0;
        if (ring.wood != null && ground > water) {
            woods(x + 0.5 * s, z + 0.5 * s, s);
            top += Math.rint(crown[0]);
        }
        return (short) Math.max(NONE + 1, Math.min(Short.MAX_VALUE, top));
    }

    /** What {@link FarWoods#at} said of the block of the last {@link #top}, and the corner of the cell whose trees they are. */
    private final double[] crown = new double[3];
    private int stand;

    /** The trees of a block, those of the four corners around by their shares: a wood ends little by little. */
    private void woods(double x, double z, double wide) {
        FarWoods.Trees trees = ring.paint.trees();
        double cover = 0, high = 0, most = 0;
        for (int q = 0; q < 4; q++) {
            int c = k + (q & 1) + (q >> 1) * FarRing.CORNERS;
            double of = ((q & 1) == 0 ? 1 - u : u) * ((q & 2) == 0 ? 1 - v : v) * FarWoods.cover(trees, ring.wood[c]);
            cover += of;
            high += of * trees.high()[FarWoods.biome(ring.wood[c])];
            if (of <= most) continue;
            most = of;
            stand = c;
        }
        if (cover > 0) FarWoods.at(x, z, wide, cover, high / cover, crown);
    }

    /** So much of the snow is seen on a crown: it lies on top of it, and its sides stay green. */
    private static final double SNOWY = 0.15;

    /** The colour of a block among trees: its crown, or the ground between them in their shade. */
    private int among(int ground) {
        FarColours.Paint p = ring.paint;
        int wood = ring.wood[stand], b = FarWoods.biome(wood), leaves = p.trees().crown()[b], floor = p.trees().floor()[b];
        // (no crown was seen yet: the biome's colour from above has the shade of a wood in it already)
        double light = crown[2] / (leaves < 0 ? 0.75 : 1);
        int c = FarLand.whiten(leaves < 0 ? p.of(b, p.satellite()[b]) : leaves, p.snow(), SNOWY * FarWoods.snow(wood)), g = floor < 0 ? ground : FarLand.whiten(floor, p.snow(), FarWoods.snow(wood));
        double shade = 0.75;
        float[] sum = new float[3];
        for (int k = 0; k < 3; k++) sum[k] = (float) (crown[1] * light * FarColours.linear(c >> 16 - 8 * k) + (1 - crown[1]) * shade * FarColours.linear(g >> 16 - 8 * k));
        return ground & 0xff000000 | FarColours.pack(sum[0], sum[1], sum[2]);
    }

    /**
     * How deep a block lies that is not drawn itself: as deep as whatever may be drawn beside it, and no deeper. From the
     * lowest ground around, a step of the next size.
     */
    private short under(int size) {
        float[] h = ring.height;
        int n = FarRing.CORNERS, i = k / n, j = k % n, s = 1 << size, by = 1 + s / wide;
        double least = Math.min(Math.min(h[k], h[k + n + 1]), Math.min(h[k + 1], h[k + n])), most = Math.max(Math.max(h[k], h[k + n + 1]), Math.max(h[k + 1], h[k + n]));
        for (int c = 0; c < 4; c++) {
            int p = Math.max(0, Math.min(n - 1, (c & 1) == 0 ? j - by : j + 1 + by)), q = Math.max(0, Math.min(n - 1, (c & 2) == 0 ? i - by : i + 1 + by));
            float g = h[q * n + p];
            if (Float.isNaN(g)) continue;
            least = Math.min(least, g);
            most = Math.max(most, g);
        }
        return (short) Math.max(NONE + 1, Math.floor(least) - 1 - 2.0 * s * Math.min(1, STEEP * (most - least) / wide));
    }

    /** The colour in the middle, between the four corners around; over it what lies at the nearest one. */
    private int look() {
        int[] c = ring.colour;
        int n = FarRing.CORNERS, a = c[k], b = c[k + 1], d = c[k + n], e = c[k + n + 1], out = c[k + (u >= 0.5 ? 1 : 0) + (v >= 0.5 ? n : 0)] & 0xff000000;
        for (int bit = 0; bit < 24; bit += 8) {
            double t = (a >> bit & 255) * (1 - u) + (b >> bit & 255) * u, f = (d >> bit & 255) * (1 - u) + (e >> bit & 255) * u;
            out |= (int) (t * (1 - v) + f * v + 0.5) << bit;
        }
        return out;
    }

    /** Which way the land looks there, smoothly over the nine corners around: x and z of a length of 1, a byte each. */
    private short slope() {
        float[] h = ring.height;
        int n = FarRing.CORNERS, j = k % n + (u >= 0.5 ? 1 : 0), i = k / n + (v >= 0.5 ? 1 : 0);
        double s = u >= 0.5 ? u - 1 : u, t = v >= 0.5 ? v - 1 : v, x = 0, z = 0;
        for (int d = -1; d <= 1; d++) {
            for (int e = -1; e <= 1; e++) {
                float g = h[Math.max(0, Math.min(n - 1, i + d)) * n + Math.max(0, Math.min(n - 1, j + e))];
                if (Float.isNaN(g)) g = h[k];
                x += g * rise(e, s) * share(d, t);
                z += g * share(e, s) * rise(d, t);
            }
        }
        x /= wide;
        z /= wide;
        double l = Math.sqrt(x * x + 1 + z * z);
        return (short) ((int) Math.rint(-x / l * 127) << 8 | (int) Math.rint(-z / l * 127) & 255);
    }

    private static double share(int of, double t) {
        return of == 0 ? 0.75 - t * t : 0.5 * (0.5 + of * t) * (0.5 + of * t);
    }

    private static double rise(int of, double t) {
        return of == 0 ? -2 * t : t + 0.5 * of;
    }

    private final short[] next = new short[(FarBlocks.SIDE / 2 + 1) * (FarBlocks.SIDE / 2 + 1)];

    /**
     * Works out a patch, whose first corner lies at x, z in the world.
     *
     * @param tops  for each block its top, its height while it is not drawn itself, the top of the one of the next size, {@link #slope}
     * @param looks for each block its colour, and over it what lies there
     */
    void make(long x, long z, int size, ShortBuffer tops, IntBuffer looks) {
        long s = 1L << size;
        int half = FarBlocks.SIDE / 2 + 1;
        Arrays.fill(next, NONE);
        for (int i = 0, n = 0; i < half; i++) for (int j = 0; j < half; j++) next[n++] = top(x + 2 * s * j, z + 2 * s * i, size + 1);
        for (int i = 0; i < ROW; i++) {
            for (int j = 0; j < ROW; j++) {
                short top = top(x + s * j, z + s * i, size), wider = next[i / 2 * half + j / 2];
                if (top == NONE) {
                    tops.put(NONE).put((short) 0).put(wider).put((short) 0);
                    looks.put(0);
                    continue;
                }
                tops.put(top).put(under(size)).put(wider).put(slope());
                int seen = look();
                looks.put(crown[0] > 0 || crown[1] > 0 ? among(seen) : seen);
            }
        }
    }

    /** Fills in the lowest and the highest ground that may lie in a square of the world; whether there is any. */
    boolean bounds(double x, double z, double w) {
        low = Double.MAX_VALUE;
        high = -Double.MAX_VALUE;
        double there = 0;
        for (int r = 0; r < rings.length; r++) {
            if (rings[r] == null) continue;
            double p = cell[r] * (double) FarRing.PATCH, u0 = (x - x0[r]) / p, v0 = (z - z0[r]) / p, u1 = u0 + w / p, v1 = v0 + w / p;
            if (u1 < 0 || v1 < 0 || u0 >= FarRing.PATCHES || v0 >= FarRing.PATCHES) continue;
            // (in the largest squares of which no more than a few lie across it)
            int l = Bounds.LEVELS - 1, all = 1;
            while (l > 0 && w / p * all < 3) {
                l--;
                all *= 2;
            }
            int side = FarRing.PATCHES * all, up = Bounds.LEVELS - 1 - l;
            float[] least = bounds[r].low[l], most = bounds[r].high[l];
            int b0 = Math.max(0, (int) (u0 * all)), b1 = Math.min(side - 1, (int) (u1 * all)), a0 = Math.max(0, (int) (v0 * all)), a1 = Math.min(side - 1, (int) (v1 * all));
            for (int a = a0; a <= a1; a++) {
                for (int b = b0; b <= b1; b++) {
                    if (!shown[r][(a >> up) * FarRing.PATCHES + (b >> up)]) continue;
                    there += (Math.min(u1 * all, b + 1) - Math.max(u0 * all, b)) * (Math.min(v1 * all, a + 1) - Math.max(v0 * all, a)) * p * p / (all * all);
                    low = Math.min(low, least[a * side + b]);
                    high = Math.max(high, most[a * side + b]);
                }
            }
            if (u0 >= 0 && v0 >= 0 && u1 <= FarRing.PATCHES && v1 <= FarRing.PATCHES) break;   // (the coarser ones are covered there)
        }
        complete = there >= w * w * 0.999999;
        return high > -Double.MAX_VALUE;
    }

    /** A ring's lowest ground and highest ground or water in squares of 4 x 4 cells, and in larger ones up to its patches. */
    private static final class Bounds {
        static final int LEVELS = 4, SIDE = FarRing.PATCHES << LEVELS - 1, CELLS = FarRing.CELLS / SIDE;
        final float[][] low = new float[LEVELS][], high = new float[LEVELS][];

        Bounds(FarRing of) {
            for (int l = 0; l < LEVELS; l++) {
                int side = SIDE >> l;
                float[] least = low[l] = new float[side * side], most = high[l] = new float[side * side];
                for (int a = 0, n = 0; a < side; a++) {
                    for (int b = 0; b < side; b++, n++) {
                        float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
                        if (l > 0) {
                            for (int q = 0; q < 4; q++) {
                                int m = (2 * a + (q >> 1)) * 2 * side + 2 * b + (q & 1);
                                lo = Math.min(lo, low[l - 1][m]);
                                hi = Math.max(hi, high[l - 1][m]);
                            }
                        } else {
                            for (int r = a * CELLS; r <= (a + 1) * CELLS; r++) {
                                for (int c = b * CELLS, k = r * FarRing.CORNERS + c; c <= (b + 1) * CELLS; c++, k++) {
                                    lo = Math.min(lo, of.height[k]);
                                    hi = Math.max(hi, Math.max(of.height[k] + of.trees(k), of.water[k]));
                                }
                            }
                        }
                        least[n] = lo;
                        most[n] = hi;
                    }
                }
            }
        }
    }
}
