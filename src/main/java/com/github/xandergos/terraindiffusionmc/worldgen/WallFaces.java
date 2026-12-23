package com.github.xandergos.terraindiffusionmc.worldgen;

/**
 * The great faces of a mountain wall in rock without beds (granite, gneiss). Such a wall does not fall evenly: tall sheer
 * faces, 30 to 150 m high, stand between slabs and ledges, and each runs along the wall for a hundred metres or two until a
 * joint of another direction cuts it off.
 *
 * <p>The faces follow the joints that run nearest to the wall's own direction, out of four directions 45 degrees apart
 * (two sets of joints and the diagonals between them). Each direction parts the rock into strips along it; in most strips
 * one face takes a good part of the height, and the slabs above and below it lie back by as much. A strip begins and ends
 * at the height of the even wall, so the wall stands where it stood, and is as high as it was.
 *
 * <p>All lengths are metres; the pattern is a pure function of the place in the foliation of the rock.
 */
public final class WallFaces {
    private WallFaces() {
    }

    private static double sw(String n, double d) {
        return Double.parseDouble(System.getProperty(n, String.valueOf(d)));
    }

    /** Mean width (m, across the wall) and length (m, along it) of a strip. */
    private static final double WIDE = sw("wfw", 75), LONG = sw("wfl", 200);
    /** Strips without a face. */
    private static final double WHOLE = sw("wfo", 0.2);
    /** Share of a strip's height that its face takes, from and to. */
    private static final double LEAST = sw("wfa", 0.3), MOST = sw("wfb", 0.75);
    /** How steep (rise over run) a face stands at least, and how much steeper (natural logarithm) at most. */
    private static final double STEEP = sw("wft", 3.2), STEEPER = 0.35;
    /** Distance (m) over which a face runs out at its ends: from a corner to a slope. */
    private static final double CORNER = 8, RUN_OUT = sw("wfe", 40);
    /** How far a face may lie aslant in its strip. */
    private static final double ASLANT = 0.5;
    /** How much of the wall's small facets ({@link RockFaces#jointOffset}) its faces follow. */
    private static final double JAGGED = sw("wfj", 0.5);
    /** Cosine of the angle between wall and joints from which their faces show, and show fully. */
    private static final double FROM = 0.86, FULL = 0.98;
    private static final long SEED = 0x3C1F;
    private static final double D = Math.sqrt(0.5);
    private static final double[] COS = {1, D, 0, -D}, SIN = {0, D, 1, D};

    /**
     * How far (m, up) the ground of an even wall moves to stand in faces and slabs.
     *
     * @param along,across foliation coordinates of the place (m), bent as the joints are
     * @param ga,gb        rise of the wall per metre along each of them
     * @param block        how far the small facets stand out there (m)
     */
    public static double move(double along, double across, double ga, double gb, double block) {
        double g = Math.sqrt(ga * ga + gb * gb), sum = 0;
        if (g < 1e-3) return 0;
        for (int k = 0; k < 4; k++) {
            double rise = COS[k] * ga + SIN[k] * gb, w = (Math.abs(rise) / g - FROM) / (FULL - FROM);
            if (w <= 0) continue;
            w = Math.min(1, w);
            sum += w * w * (3 - 2 * w) * face(k, COS[k] * along + SIN[k] * across + JAGGED * block, COS[k] * across - SIN[k] * along, rise);
        }
        return sum;
    }

    /** The same for the joints of direction k alone: q (m) lies across them, p along them, the wall rises by {@code rise} per metre of q. */
    private static double face(int k, double q, double p, double rise) {
        // long pieces of wall, each with strips of its own
        double v = p / (3 * LONG);
        int m = cell(v, 0, 860 + k);
        double u = q / WIDE + Geology.u01(Geology.hash(SEED, m, 0, 0, 864 + k));
        int i = cell(u, m, 868 + k);
        double y = p / LONG + Geology.u01(Geology.hash(SEED, i, m, 0, 872 + k));
        int j = cell(y, i, 876 + k);
        long h = Geology.hash(SEED, i, m, j, 880 + k);
        if (Geology.u01(h) < WHOLE) return 0;
        double a0 = joint(i, m, 868 + k), a1 = joint(i + 1, m, 868 + k), b0 = joint(j, i, 876 + k), b1 = joint(j + 1, i, 876 + k);
        double slope = Math.max(0.3, Math.abs(rise)), at = (u - a0) / (a1 - a0);
        if (rise < 0) at = 1 - at;   // 0 at the foot of the strip, 1 at its top
        h = Geology.mix(h + 1);
        double part = LEAST + (MOST - LEAST) * Geology.u01(h);
        h = Geology.mix(h + 1);
        double run = Math.max(0.02, Math.min(0.9 * part, part * slope / (STEEP * Math.exp(STEEPER * Geology.u01(h)))));
        h = Geology.mix(h + 1);
        double lies = 0.15 + 0.7 * Geology.u01(h);
        h = Geology.mix(h + 1);
        lies += ASLANT * (2 * Geology.u01(h) - 1) * ((y - b0) / (b1 - b0) - 0.5);
        double from = 0.04 + (0.92 - run) * Math.max(0, Math.min(1, lies)), slab = (1 - part) / (1 - run);
        double up = at < from ? slab * at : at > from + run ? 1 - slab * (1 - at) : slab * from + (at - from) * part / run;
        // the ends of the face, and of the piece of wall
        double left = Math.min((y - b0) * LONG, (v - joint(m, 0, 860 + k)) * 3 * LONG);
        double right = Math.min((b1 - y) * LONG, (joint(m + 1, 0, 860 + k) - v) * 3 * LONG);
        h = Geology.mix(h + 1);
        double e = left / (CORNER + RUN_OUT * Geology.u01(h));
        h = Geology.mix(h + 1);
        e = Math.max(0, Math.min(1, Math.min(e, right / (CORNER + RUN_OUT * Geology.u01(h)))));
        return e * slope * (a1 - a0) * WIDE * (up - at);
    }

    /** Place of joint i of a set, in mean spacings: neighbours are 0.4 to 1.6 apart. */
    private static double joint(int i, int of, int set) {
        return i + 0.6 * (Geology.u01(Geology.hash(SEED, i, of, 1, set)) - 0.5);
    }

    private static int cell(double u, int of, int set) {
        int i = (int) Math.floor(u + 0.5);
        return u >= joint(i, of, set) ? i : i - 1;
    }
}
