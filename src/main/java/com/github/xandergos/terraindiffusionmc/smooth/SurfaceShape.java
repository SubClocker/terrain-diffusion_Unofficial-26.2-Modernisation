package com.github.xandergos.terraindiffusionmc.smooth;

/**
 * The smooth surface: every corner of the block grid that lies on the surface is moved a little, and
 * the faces of the blocks are drawn between the moved corners.
 *
 * <p>The blocks are taken as full (1) or empty (0) and blurred with a tent {@value #REACH} blocks wide
 * to each side. Where that blurred field is one half is the smooth ground. A corner moves straight
 * towards it, by at most half a block along each axis, so it stays inside the cube around its place on
 * the grid. That keeps the surface closed, with one face for each face of a block, and never far from
 * the blocks. At steps of a slope the upright faces close up to nothing and the flat ones join into
 * one slope.
 *
 * <p>All in whole numbers up to one division, so that it comes out the same on every machine.
 */
public final class SurfaceShape {
    /** How many blocks away a block still moves a corner. */
    public static final int REACH = 3;
    /** Steps per block of a stored move. */
    public static final int UNIT = 256;
    /** The largest move along one axis. */
    public static final int MOST = UNIT / 2;
    /** The most a corner moves into ground that is one block thick. */
    static final int THIN = UNIT / 4;
    /** Weights of the tent at the distances of half a block, one and a half, two and a half. */
    static final int[] TENT = {1, 2, 3, 3, 2, 1};
    private static final int HALF = 12 * 12 * 12 / 2;

    private SurfaceShape() {
    }

    /** Whether a surface of the kind {@code bit} passes through this corner. */
    public static boolean onSurface(SmoothCells cells, int x, int y, int z, int bit) {
        boolean full = false, open = false;
        for (int i = 0; i < 8; i++) {
            if ((cells.at(x - (i & 1), y - (i >> 1 & 1), z - (i >> 2)) & bit) != 0) {
                full = true;
            } else {
                open = true;
            }
        }
        return full && open;
    }

    /**
     * Moves the corner at the lower north west of the block (x, y, z).
     *
     * @param bits what counts as full: {@link SmoothCells#SOLID} for the ground, with {@link SmoothCells#LEAF} for leaves
     * @param out  the move in 1/{@value #UNIT} block (0 to 2), the direction out of the ground, not of length 1 (3 to 5),
     *             and how far the blurred field misses one half at the moved corner, in thousandths: above 0 in a hollow (6)
     */
    public static void corner(SmoothCells cells, int x, int y, int z, int bits, boolean pinned, int[] out) {
        int s = 0, gx = 0, gy = 0, gz = 0;
        for (int j = 0; j < 6; j++) {
            for (int k = 0; k < 6; k++) {
                int w = TENT[j] * TENT[k], row = 0, slope = 0;
                for (int i = 0; i < 6; i++) {
                    if ((cells.at(x + i - 3, y + j - 3, z + k - 3) & bits) != 0) {
                        row += TENT[i];
                        slope += i < 3 ? -1 : 1;
                    }
                }
                s += w * row;
                gx += w * slope;
                gy += (j < 3 ? -1 : 1) * TENT[k] * row;
                gz += (k < 3 ? -1 : 1) * TENT[j] * row;
            }
        }
        finish((a, b, c) -> (cells.at(a, b, c) & bits) != 0, x, y, z, s, gx, gy, gz, pinned, out);
    }

    /** Whether a block is full. */
    @FunctionalInterface
    interface Full {
        boolean at(int x, int y, int z);
    }

    /** From the blurred field and its slope at the corner to the values {@link #corner} gives. */
    static void finish(Full cells, int x, int y, int z, int s, int gx, int gy, int gz, boolean pinned, int[] out) {
        long g2 = (long) gx * gx + (long) gy * gy + (long) gz * gz;
        int mx = 0, my = 0, mz = 0;
        if (g2 != 0 && !pinned) {
            long d = (long) (HALF - s) * UNIT;
            mx = limit(cells, x, y, z, 0, clamp(Math.floorDiv(2 * d * gx + g2, 2 * g2)));
            my = limit(cells, x, y, z, 1, clamp(Math.floorDiv(2 * d * gy + g2, 2 * g2)));
            mz = limit(cells, x, y, z, 2, clamp(Math.floorDiv(2 * d * gz + g2, 2 * g2)));
        }
        out[0] = mx;
        out[1] = my;
        out[2] = mz;
        out[3] = -gx;
        out[4] = -gy;
        out[5] = -gz;
        out[6] = (int) (((long) (s - HALF) * UNIT + (long) gx * mx + (long) gy * my + (long) gz * mz) * 1000 / (2L * HALF * UNIT));
    }

    private static int clamp(long v) {
        return (int) Math.max(-MOST, Math.min(MOST, v));
    }

    /** Keeps thin ground from vanishing and narrow ways from closing. */
    private static int limit(Full cells, int x, int y, int z, int axis, int move) {
        if (move == 0) {
            return 0;
        }
        int dir = move > 0 ? 1 : -1, most = Math.abs(move);
        int ux = axis == 0 ? 1 : 0, uy = axis == 1 ? 1 : 0, uz = axis == 2 ? 1 : 0;
        // the layer of blocks the corner moves into, and the one behind it
        int near = dir > 0 ? 0 : -1, back = dir > 0 ? -1 : 0;
        for (int i = 0; i < 4; i++) {
            int a = -(i & 1), b = -(i >> 1);
            int px = axis == 0 ? x : x + a, py = axis == 1 ? y : axis == 0 ? y + a : y + b, pz = axis == 2 ? z : z + b;
            boolean into = cells.at(px + ux * near, py + uy * near, pz + uz * near);
            if (into == cells.at(px + ux * back, py + uy * back, pz + uz * back)) {
                continue;
            }
            boolean second = cells.at(px + ux * (near + dir), py + uy * (near + dir), pz + uz * (near + dir));
            if (into) {
                if (!second) {
                    most = Math.min(most, THIN);
                }
            } else if (second) {
                return 0;
            } else if (axis == 1 && cells.at(px, py + near + 2 * dir, pz)) {
                // a way two blocks high has to stay high enough to walk in
                most = Math.min(most, UNIT / 16);
            }
        }
        return dir * most;
    }
}
