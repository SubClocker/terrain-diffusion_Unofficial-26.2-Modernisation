package com.github.xandergos.terraindiffusionmc.worldgen;

/**
 * The pieces of a calmer rock wall: strips between joints, a few blocks wide, each of whose rows stands at one height.
 *
 * <p>Seen in blocks, a wall that is measured on real granite is a staircase of single columns: on lidar ground of the Tetons,
 * Longs Peak, Mount Whitney, the Black Canyon and Yosemite half of the pieces of a wall of 50 to 65 degrees have 31 % single
 * columns and more. Only one place in four is calm, with at most 21 %, and there the rows of the wall run for three blocks and
 * more. This makes all walls of rock without beds look like that quarter. It is a choice for the eye and no gain in truth.
 *
 * <p>Two sets of upright joints cut the rock, at right angles to each other. A wall takes the set that runs nearer to it for its
 * faces and the other one for the corners between them, so one that runs aslant to both stands in a row of corners, as walls
 * between joints do. The sets turn from place to place, by {@link #TURN} degrees at most from the lines of the blocks: the
 * faces of joints that run across the corners of the blocks come out as pillars one block wide.
 *
 * <p>The pattern is a pure function of the block's place.
 */
public final class WallPieces {
    private WallPieces() {
    }

    /** Ground with joints of one direction (m), and by how much (degrees) they are turned at most. */
    private static final double REGION = 340, TURN = 10;
    /** A stretch of wall whose joints are equally close: length along the wall and up the wall (m, across the map). */
    private static final double LONG = 130, HIGH = 180;
    /** Mean width of a piece (m), and by how much it differs from one stretch to the next (natural logarithm, from end to end). */
    private static final double WIDE = 9, VARIES = 0.9;
    /** Share of the pieces that stand calm; the others keep the wall as it was measured. And that of pieces with rows two blocks deep. */
    private static final double CALM = 0.6, LEDGES = 0.06;
    private static final long SEED = 0x5AB1;

    /**
     * The block whose height a block of a wall takes.
     *
     * @param x,z   the block
     * @param gx,gz which way the wall rises
     * @param bm    metres to a block
     * @param to    gets the x and the z of the other block
     * @return how far (0..1) a wall must be one at all for its piece to stand calm, or 2: it does nowhere
     */
    public static double middle(int x, int z, double gx, double gz, double bm, int[] to) {
        double mx = (x + 0.5) * bm, mz = (z + 0.5) * bm;
        int ri = cell(mx / REGION, 0, 1), rj = cell(mz / REGION + Geology.u01(Geology.hash(SEED, ri, 0, 0, 2)), ri, 3);
        long region = Geology.hash(SEED, ri, rj, 0, 4);
        double turn = Math.toRadians(TURN * (2 * Geology.u01(region) - 1)), c = Math.cos(turn), s = Math.sin(turn);
        // p up the wall, q along it: the set of joints that the wall runs along, and the other one
        boolean other = Math.abs(gx * c + gz * s) < Math.abs(gz * c - gx * s);
        double ca = other ? -s : c, sa = other ? c : s, p = mx * ca + mz * sa, q = mz * ca - mx * sa;
        int set = (int) (Geology.mix(region + (other ? 2 : 1)) >>> 40);
        double u = q / LONG;
        int i = cell(u, set, 10);
        double from = joint(i, set, 10) * LONG, wide = joint(i + 1, set, 10) * LONG - from;
        int j = cell(p / HIGH + Geology.u01(Geology.hash(SEED, i, set, 0, 11)), i, 12);
        long h = Geology.hash(SEED, i, j, set, 13);
        double mean = Math.max(WIDE * Math.exp(VARIES * (Geology.u01(h) - 0.5)), 1.2 * bm);
        int n = Math.max(1, (int) Math.round(wide / mean)), key = (int) (Geology.mix(h + 1) >>> 40);
        double v = (q - from) / wide * n;
        int k = Math.max(0, Math.min(n - 1, cell(v, key, 14)));
        double a = k == 0 ? 0 : joint(k, key, 14), b = k == n - 1 ? n : joint(k + 1, key, 14), mid = from + (a + b) / 2 * wide / n;
        // rows as deep as a block is along the grid's line that leads up the wall, so that a step on it is a row on
        double deep = bm * Math.max(Math.abs(ca), Math.abs(sa)), at = Geology.u01(Geology.hash(SEED, key, k, 0, 15));
        double row = p / deep + at;
        if (Geology.u01(Geology.hash(SEED, key, k, 0, 17)) < LEDGES) {
            int e = cell(row / 2, key + k, 18);
            row = joint(e, key + k, 18) + joint(e + 1, key + k, 18);
        } else {
            row = Math.floor(row) + 0.5;
        }
        row = (row - at) * deep;
        to[0] = (int) Math.floor((row * ca - mid * sa) / bm);
        to[1] = (int) Math.floor((row * sa + mid * ca) / bm);
        if (Math.max(Math.abs(to[0] - x), Math.abs(to[1] - z)) * bm > JointFaces.REACH) return 2;
        double lot = Geology.u01(Geology.hash(SEED, key, k, 0, 16));
        return lot < CALM ? lot / CALM : 2;
    }

    /** Place of joint i of a set, in mean spacings: neighbours are 0.3 to 1.7 apart. */
    private static double joint(int i, int of, int set) {
        return i + 0.7 * (Geology.u01(Geology.hash(SEED, i, of, 1, set)) - 0.5);
    }

    private static int cell(double u, int of, int set) {
        int i = (int) Math.floor(u + 0.5);
        return u >= joint(i, of, set) ? i : i - 1;
    }
}
