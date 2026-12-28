package com.github.xandergos.terraindiffusionmc.worldgen;

/**
 * The even faces of a rock wall between two joints. Hard rock breaks along near-vertical joints that stand metres to tens of
 * metres apart: a face runs on evenly from one to the next, turns a sharp corner there and goes on. On lidar ground of 1 m
 * (Longs Peak, the Tetons, the Black Canyon of the Gunnison) one can go along a face 19 to 23 m before it has turned by 20
 * degrees (medians; a quarter of the places under 12 to 14 m, a quarter over 31 to 45 m). In the thick sandstone of Zion it
 * is 52 m (26 to 113 m).
 *
 * <p>A wall that stands aslant to the grid of the world cannot be even in blocks: it comes out as pillars one block wide. So
 * its faces are turned into the grid here: each piece of the wall, as wide as the joints are apart, takes over its whole width
 * the heights of the ground at its middle, and the corners between the pieces make up for the slant. The pieces differ in width
 * and in how far they stand out, so a slanting wall does not become a stair of equal corners. Where the wall stands and how
 * high it is stays the same. Some pieces also break into ledges a few metres deep.
 *
 * <p>All lengths are metres; the pattern is a pure function of the block's place.
 */
public final class JointFaces {
    private JointFaces() {
    }

    /** A stretch of wall whose joints are equally close: length along the wall and up the wall (m, across the map). */
    private static final double LONG = 130, HIGH = 180;
    /** Mean width of a face (m), and by how much it differs from one stretch to the next (natural logarithm, from end to end). */
    private static final double WIDE = 19, VARIES = 0.9;
    /**
     * How many times as wide the faces of thick massive sandstone are, and the stretches with equally close joints there:
     * 30 m. This is less than measured, on purpose. On lidar ground of 1 m a face at Zion runs on 2.4 times as far as one in
     * granite (52 against 19 to 24 m), which would be 46 m. But real faces run aslant to the blocks as often as not and come
     * out in shorter pieces, ours run along them: with 2.4 more than a fifth of the tall steps stand in faces wider than 12
     * blocks, with 1.6 about 13 %, on the real ground in the same blocks 9 %.
     */
    private static final double MASSIVE = 1.6;
    /** Share of the pieces with ledges, and the mean depth (m) of a ledge with the face above it. */
    private static final double LEDGED = 0.2, DEEP = 9.4;
    /** The same where the wall is high and very steep: there the cliffs between the ledges are what makes it so. */
    private static final double LEDGED_SHEER = 1, DEEP_SHEER = 14;
    /** How far (m) a face stands before or behind the line of the wall at most: some joint blocks have gone, others not yet. */
    private static final double SETBACK = 4;
    /** How far (m) from a block, at most, the place lies whose height it takes. */
    public static final double REACH = 60;
    private static final long SEED = 0x71F3;

    /**
     * The block whose height a block of a wall takes.
     *
     * @param x,z    the block
     * @param alongX whether the wall runs along x here (its faces then look north or south)
     * @param thick  whether the rock is a thick massive sandstone, whose joints stand far apart
     * @param sheer  how far (0..1) the wall is a high and very steep one, whose faces stand behind each other on ledges
     * @param bm     metres to a block
     * @param to     gets the x and the z of the other block
     */
    public static void middle(int x, int z, boolean alongX, boolean thick, double sheer, double bm, int[] to) {
        double q = ((alongX ? x : z) + 0.5) * bm, p = ((alongX ? z : x) + 0.5) * bm;
        int s = (alongX ? 890 : 900) + (thick ? 20 : 0);
        double size = thick ? MASSIVE : 1, stretch = LONG * size, u = q / stretch;
        int i = cell(u, 0, s);
        double from = joint(i, 0, s) * stretch, wide = joint(i + 1, 0, s) * stretch - from;
        int j = cell(p / HIGH + Geology.u01(Geology.hash(SEED, i, 0, 0, s + 1)), i, s + 2);
        long h = Geology.hash(SEED, i, j, 0, s + 3);
        // faces are never narrower than some three blocks, however large the blocks are
        double mean = Math.max(size * WIDE * Math.exp(VARIES * (Geology.u01(h) - 0.5)), 3 * bm);
        int n = Math.max(1, (int) Math.round(wide / mean)), key = (int) (Geology.mix(h + 1) >>> 40);
        double v = (q - from) / wide * n;
        int k = Math.max(0, Math.min(n - 1, cell(v, key, s + 4)));
        double a = k == 0 ? 0 : joint(k, key, s + 4), b = k == n - 1 ? n : joint(k + 1, key, s + 4);
        double mid = from + (a + b) / 2 * wide / n, step = p;
        h = Geology.hash(SEED, key, k, 0, s + 5);
        double ledged = Geology.u01(h);
        if (ledged < LEDGED + (LEDGED_SHEER - LEDGED) * sheer) {
            double deep = Math.max(ledged < LEDGED ? DEEP : DEEP_SHEER, 2 * bm), t = p / deep;
            int of = (int) (Geology.mix(h + 1) >>> 40), l = cell(t, of, s + 6);
            step = (joint(l, of, s + 6) + joint(l + 1, of, s + 6)) / 2 * deep;
        }
        step += SETBACK * (2 * Geology.u01(Geology.hash(SEED, key, k, 0, s + 7)) - 1);
        int along = (int) Math.floor((q + Math.max(-REACH, Math.min(REACH, mid - q))) / bm);
        int up = (int) Math.floor(step / bm);
        to[0] = alongX ? along : up;
        to[1] = alongX ? up : along;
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
