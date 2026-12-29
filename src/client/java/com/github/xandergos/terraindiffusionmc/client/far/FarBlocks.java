package com.github.xandergos.terraindiffusionmc.client.far;

import org.joml.FrustumIntersection;

import java.nio.IntBuffer;
import java.nio.ShortBuffer;

/**
 * The distant land as blocks: which patches of blocks are drawn, and what the program needs to know for them
 * (td_photon_far_vertex.glsl, TD_FAR_LOOK 1). The heights are those of the smooth land, read in the middle of each block.
 * <p>
 * Near the eye a block is a block. Further out, where one would be narrower than {@link #PIXELS} points of the picture, the blocks
 * drawn are 2, 4, 8 ... wide and high, on the world's own grid of that size. The size depends on the place's distance from the
 * eye alone, and a little on the block itself ({@link #SPREAD}), so there is no line to be seen where it doubles.
 */
final class FarBlocks {
    /** Blocks along a side of a patch, and corners of a patch: one row of blocks more, for the sides towards them. */
    static final int SIDE = 32, CORNERS = 4 * (SIDE + 1) * (SIDE + 1), INDICES = 18 * SIDE * SIDE;
    /** The largest blocks are 2 to this power wide. */
    static final int LARGEST = 12;
    /** A block is at least so many points of the picture wide, and up to twice as many. */
    static final double PIXELS = 4;
    /** From so many lines of the picture on it grows with the picture: more blocks than on such a screen are never drawn. */
    private static final double LINES = 1440;
    /** By this part a block's own distance may be nearer or farther than the others'. */
    static final double SPREAD = 0.12;
    /** Blocks four wide begin beyond this many times the chunks' distance along the ground: beside the real ones the land is at most a block off. */
    private static final double BESIDE = 1.3;
    /** Numbers of a patch in the list. */
    static final int NUMBERS = 4;

    /** For the program: {@code uFarCorner} and {@code uFarShown}. */
    final int[] corner = new int[4 * FarLand.RINGS], shown = new int[8 * FarLand.RINGS];

    private final FrustumIntersection view;
    private FarRing[] rings;
    private double ex, ey, ez, two, beside, near;
    private int bx, bz, count;
    private IntBuffer out;
    // (the ground of a square: what bounds() found)
    private double low, high;
    private int from;

    FarBlocks(FrustumIntersection view) {
        this.view = view;
    }

    /**
     * From which distance on blocks are two wide.
     *
     * @param lines  height of the picture in points
     * @param focal  points of the picture for a length of 1 seen from a distance of 1, in its middle
     */
    static double two(double lines, double focal) {
        return focal / (PIXELS * Math.max(1, lines / LINES));
    }

    /**
     * From which distance along the ground on blocks may be four wide, however high the eye is; eight wide from 1.4 times as far,
     * and so on, so that a block that is drawn whole has no smaller one beside it that is not.
     *
     * @param chunks how far the game's own chunks reach (blocks)
     */
    static double beside(double chunks) {
        return BESIDE * chunks / (1 - SPREAD);
    }

    /**
     * Puts the patches that may be seen into the list, the nearest first.
     *
     * @param column first column of each ring in the textures
     * @param y      the eye's height over the sea
     * @param two    see {@link #two}, and {@link #beside}
     * @param near   nothing is drawn nearer than this (blocks along the ground)
     * @param curve  the drop of the ground is this times the squared distance
     * @return how many
     */
    int list(FarRing[] rings, int[] column, double x, double y, double z, double two, double beside, double near, double curve, IntBuffer out) {
        this.rings = rings;
        this.ex = x;
        this.ey = y;
        this.ez = z;
        this.two = two;
        this.beside = beside;
        this.near = near;
        this.out = out;
        this.curve = curve;
        bx = (int) Math.floor(x);
        bz = (int) Math.floor(z);
        count = 0;
        double reach = 0;
        for (int k = 0; k < FarLand.RINGS; k++) {
            FarRing r = k < rings.length ? rings[k] : null;
            java.util.Arrays.fill(shown, 8 * k, 8 * k + 8, 0);
            java.util.Arrays.fill(corner, 4 * k, 4 * k + 4, 0);
            if (r == null) continue;
            corner[4 * k] = (int) ((long) Math.rint(r.x0()) - bx);
            corner[4 * k + 1] = (int) ((long) Math.rint(r.z0()) - bz);
            corner[4 * k + 2] = (int) Math.rint(r.cell);
            corner[4 * k + 3] = column[k];
            for (int a = 0, n = 0; a < FarRing.PATCHES; a++) {
                for (int b = 0; b < FarRing.PATCHES; b++, n++) {
                    if (r.whole[n] && !r.covered(k == 0 ? null : rings[k - 1], a, b)) shown[8 * k + (n >> 5)] |= 1 << (n & 31);
                }
            }
            reach = Math.max(reach, r.cell * FarRing.CELLS);
        }
        int size = LARGEST;
        while (size > 0 && from(size) > reach * 0.75) size--;
        long w = (long) SIDE << size;
        long i0 = Math.floorDiv((long) (z - reach), w), i1 = Math.floorDiv((long) (z + reach), w), j0 = Math.floorDiv((long) (x - reach), w), j1 = Math.floorDiv((long) (x + reach), w);
        for (long i = i0; i <= i1; i++) for (long j = j0; j <= j1; j++) square(size, j * w - bx, i * w - bz, false);
        return count;
    }

    private double curve;

    /** Nearest distance at which a block of a size is drawn. */
    private double from(int size) {
        return size == 0 ? 0 : two * (1 << (size - 1)) * (1 - SPREAD);
    }

    /** The same along the ground. */
    private double along(int size) {
        return size < 2 ? 0 : beside * Math.pow(2, (size - 2) * 0.5) * (1 - SPREAD);
    }

    private static final double WIDER = (1 + SPREAD) / (1 - SPREAD);

    /** One square of the world, blocks of this size across it: what of it is drawn with them, and the rest with smaller ones. */
    private void square(int size, long x, long z, boolean inside) {
        double w = (double) ((long) SIDE << size), more = w + (1 << size);   // (with the next row of blocks, for the sides towards it)
        double x0 = x - (ex - bx), z0 = z - (ez - bz);
        double fx = Math.max(Math.abs(x0), Math.abs(x0 + more)), fz = Math.max(Math.abs(z0), Math.abs(z0 + more)), far2 = fx * fx + fz * fz;
        if (far2 < near * near || !bounds(x, z, more)) return;
        double nx = Math.max(0, Math.max(x0, -x0 - more)), nz = Math.max(0, Math.max(z0, -z0 - more));
        double drop = curve * far2;
        // (a block stands up to half its size over the ground, a side goes down behind the next block)
        double top = high + (1 << size), foot = low - drop - (1 << size);
        if (!inside) {
            int seen = view.intersectAab((float) x0, (float) (foot - ey), (float) z0, (float) (x0 + more), (float) (top - ey), (float) (z0 + more));
            if (seen != FrustumIntersection.INSIDE && seen != FrustumIntersection.INTERSECT) return;
            inside = seen == FrustumIntersection.INSIDE;
        }
        double up = Math.max(0, Math.max(low - ey, ey - high)), farUp = Math.max(Math.abs(low - ey), Math.abs(high - ey));
        double nearest = Math.sqrt(nx * nx + nz * nz + up * up), farthest = Math.sqrt(far2 + farUp * farUp);
        int first = from;
        double flat = Math.sqrt(nx * nx + nz * nz);
        if (size > 0 && (nearest < from(size) * WIDER || flat < along(size) * WIDER)) {
            long half = (long) SIDE << (size - 1);
            boolean south = z0 + half < 0, east = x0 + half < 0;   // (the quarter the eye is nearer to comes first)
            for (int q = 0; q < 4; q++) square(size - 1, x + ((q & 1) != 0 ^ east ? half : 0), z + ((q & 2) != 0 ^ south ? half : 0), inside);
        }
        if (farthest < from(size) || far2 < along(size) * along(size)) return;
        if (size < LARGEST && nearest > from(size + 1) * WIDER && flat > along(size + 1) * WIDER) return;
        if (out.remaining() < NUMBERS) return;
        out.put((int) x).put((int) z).put(size).put(first);
        count++;
    }

    /** Fills in the lowest and the highest ground that may lie in a square, and the first ring with some there; whether any has. */
    private boolean bounds(long x, long z, double w) {
        low = Double.MAX_VALUE;
        high = -Double.MAX_VALUE;
        from = -1;
        for (int k = 0; k < rings.length; k++) {
            FarRing r = rings[k];
            if (r == null) continue;
            double p = corner[4 * k + 2] * (double) FarRing.PATCH, u0 = (x - corner[4 * k]) / p, v0 = (z - corner[4 * k + 1]) / p, u1 = u0 + w / p, v1 = v0 + w / p;
            if (u1 < 0 || v1 < 0 || u0 >= FarRing.PATCHES || v0 >= FarRing.PATCHES) continue;
            int b0 = Math.max(0, (int) Math.floor(u0)), b1 = Math.min(FarRing.PATCHES - 1, (int) u1), a0 = Math.max(0, (int) Math.floor(v0)), a1 = Math.min(FarRing.PATCHES - 1, (int) v1);
            for (int a = a0; a <= a1; a++) {
                for (int b = b0; b <= b1; b++) {
                    int n = a * FarRing.PATCHES + b;
                    if ((shown[8 * k + (n >> 5)] >> (n & 31) & 1) == 0) continue;
                    low = Math.min(low, r.low[n]);
                    high = Math.max(high, r.high[n]);
                    if (from < 0) from = k;
                }
            }
            if (u0 >= 0 && v0 >= 0 && u1 <= FarRing.PATCHES && v1 <= FarRing.PATCHES) break;   // (the coarser ones are covered there)
        }
        return from >= 0;
    }

    /**
     * The triangles of a patch: each block's top, its side towards the next one in x and that towards the next one in z. The last
     * corner of a triangle says how it looks: the block's 0, 1 and 2. In columns of a few blocks, so that corners are used again soon.
     * They run anticlockwise seen from where the top or side looks to; a side between two blocks turns round with which one is higher.
     */
    static void indices(ShortBuffer b) {
        int row = 4 * (SIDE + 1), wide = 8;
        for (int c = 0; c < SIDE; c += wide) {
            for (int z = 0; z < SIDE; z++) {
                for (int x = c; x < c + wide; x++) {
                    int o = z * row + 4 * x, e = o + 4, s = o + row;
                    for (int v : new int[]{o + 3, o + 1, o, o + 2, o + 3, o, o + 3, e + 2, o + 1, e + 2, e, o + 1, s + 1, o + 3, o + 2, s, s + 1, o + 2}) b.put((short) v);
                }
            }
        }
    }
}
