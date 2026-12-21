package com.github.xandergos.terraindiffusionmc.worldgen.flora;

import java.util.ArrayList;
import java.util.List;

/**
 * The gap-phase shifting mosaic of a closed forest (Watt 1947; Bormann and Likens 1979): canopy gaps open where
 * one or a few trees die, fill again, and the forest is a patchwork of stands of different ages. A pure function of
 * the world seed and the position: the gaps of the last {@link #HORIZON} years are sparse objects on hash
 * lattices, and the stand age of a column is the time since the youngest gap that covers it.
 *
 * <p><b>Model.</b>
 * <ul>
 *   <li>Gaps arrive as a Poisson process in space and time. The rate makes a fraction {@code 1 / ROTATION} of the
 *   ground a gap each year: Runkle (1982, 1985) measured about 1 % a year (0.5-2 %) in old-growth eastern
 *   deciduous forest, a canopy turnover time of about a century. With independent gaps the stand age of a point
 *   is then exponential with mean {@link #ROTATION} (Van Wagner 1978; Johnson and Van Wagner 1985), cut at the
 *   horizon.</li>
 *   <li>Gap areas follow a power law, {@code n(A) ~ A^-ALPHA} (Kellner and Asner 2009 fitted exponents of about
 *   1.6-2.0 to lidar canopy gaps of tropical forests; Asner et al. 2013; Runkle 1982 for the temperate size
 *   range), from one crown ({@link #A_MIN} blocks squared) to {@link #A_MAX}. Bigger openings are the
 *   disturbance field's windthrow patches and fires.</li>
 *   <li>Four size classes (factor 4 in area each) have their own lattice, so that a column only looks at gaps
 *   that can reach it. Each lattice cell draws a Poisson number of gaps, each with an area from the class's slice
 *   of the power law (inverse CDF), an age uniform over the horizon, an ellipse (axis ratio 1-1.6, any
 *   orientation) and a ragged edge.</li>
 *   <li>Wind-exposed slopes ({@code stretch > 1}): the gap is compressed along the prevailing storm wind and drawn
 *   out across it, keeping its area: the crescent-shaped dieback bands of wave-regenerated fir forest, which lie
 *   across the wind on exposed slopes and move downwind (Sprugel 1976; Sato and Iwasa 1993).</li>
 * </ul>
 * Sizes are in blocks: the flora grids do not scale with the world (a canopy tree takes a 4-block cell at every
 * scale), so a gap is counted in trees, not metres.
 */
public final class StandMosaic {
    /** Power-law exponent of the gap-size distribution (Kellner and Asner 2009: about 1.6-2.0). */
    public static final double ALPHA = 1.8;
    /** Smallest and largest gap, blocks squared (one crown; about 55 x 55 blocks). */
    public static final double A_MIN = 12, A_MAX = 12 * 256;
    /** Canopy turnover time, years (Runkle 1982: about 1 % of the area a year). */
    public static final double ROTATION = 100;
    /** Gaps older than this are not kept: the stand counts as old growth (age = HORIZON). */
    public static final int HORIZON = 400;
    /** Largest stretch across the wind on exposed slopes (axis ratio 2.5 : 1 from a round gap). */
    public static final double STRETCH_MAX = 2.5;
    /** Gap area (blocks squared) whose centre gets half the light of the open sky (gap diameter about one canopy height). */
    public static final double A_HALF_LIGHT = 80;

    static final int CLASSES = 4;
    private static final long SALT = 0x6A95E1L;
    private static final double LB_MAX = 1.6, EDGE = 0.25;
    static final double[] LO = new double[CLASSES], HI = new double[CLASSES], LAMBDA = new double[CLASSES],
            MEAN = new double[CLASSES], SHARE = new double[CLASSES];
    static final int[] CELL = new int[CLASSES];
    static final double[] REACH = new double[CLASSES];

    static {
        double total = 0;
        for (int k = 0; k < CLASSES; k++) {
            LO[k] = A_MIN * Math.pow(4, k);
            HI[k] = LO[k] * 4;
            // area share of the class: integral of A n(A); count share: integral of n(A)
            SHARE[k] = (Math.pow(HI[k], 2 - ALPHA) - Math.pow(LO[k], 2 - ALPHA)) / (2 - ALPHA);
            double count = (Math.pow(LO[k], 1 - ALPHA) - Math.pow(HI[k], 1 - ALPHA)) / (ALPHA - 1);
            MEAN[k] = SHARE[k] / count;
            total += SHARE[k];
        }
        for (int k = 0; k < CLASSES; k++) {
            SHARE[k] /= total;
            double a = Math.sqrt(HI[k] * LB_MAX / Math.PI);
            REACH[k] = a * (1 + EDGE) * Math.sqrt(STRETCH_MAX) + 1;
            CELL[k] = Math.max(16, (int) Math.ceil(2 * REACH[k]));
            // gaps per cell over the horizon: area rate x horizon x class share / mean area
            LAMBDA[k] = (double) CELL[k] * CELL[k] * (HORIZON / ROTATION) * SHARE[k] / MEAN[k];
        }
    }

    /** One gap: centre, half axes, orientation, age (years) and area (blocks squared). */
    public static final class Gap {
        public double px, pz, a, b, ca, sa, area, reach;
        public int age;
        long key;
    }

    /** The stand at a column: years since its last gap, and the area of that gap (0 if none within the horizon). */
    public record Stand(int age, double gapArea) {
        /** Relative light the stand's canopy trees grew up in: high in big gaps, low under a closed canopy. */
        public float establishmentLight() {
            return gapArea <= 0 ? 0f : (float) (gapArea / (gapArea + A_HALF_LIGHT));
        }
    }

    private StandMosaic() {
    }

    // ------------------------------------------------------------------------------------------------ hashing

    static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    static long h(long seed, long salt, long a, long b) {
        return mix(mix(mix(seed ^ salt * 0x9E3779B97F4A7C15L) + a * 0xC2B2AE3D27D4EB4FL) + b * 0x165667B19E3779F9L);
    }

    static double u(long k, int i) {
        return (mix(k + i * 0x9E3779B97F4A7C15L) >>> 11) * 0x1.0p-53;
    }

    /** Smooth value noise in [-1, 1], lattice spacing {@code cell}. */
    static double noise(long key, double x, double z, double cell) {
        double fx = x / cell, fz = z / cell;
        long ix = (long) Math.floor(fx), iz = (long) Math.floor(fz);
        double tx = fx - ix, tz = fz - iz;
        tx = tx * tx * (3 - 2 * tx);
        tz = tz * tz * (3 - 2 * tz);
        double v00 = u(h(key, 1, ix, iz), 0), v10 = u(h(key, 1, ix + 1, iz), 0);
        double v01 = u(h(key, 1, ix, iz + 1), 0), v11 = u(h(key, 1, ix + 1, iz + 1), 0);
        return ((v00 + (v10 - v00) * tx) * (1 - tz) + (v01 + (v11 - v01) * tx) * tz) * 2 - 1;
    }

    // ------------------------------------------------------------------------------------------------ gaps

    /** The gaps of one lattice cell of class {@code k}. */
    static List<Gap> cell(long seed, int k, long ci, long cj) {
        long h0 = h(seed, SALT + k, ci, cj);
        double lambda = LAMBDA[k];
        // Poisson by inversion
        double p = Math.exp(-lambda), cdf = p, uu = u(h0, 0);
        int n = 0;
        while (uu > cdf && n < 400) {
            n++;
            p *= lambda / n;
            cdf += p;
        }
        List<Gap> out = new ArrayList<>(n);
        double lo = Math.pow(LO[k], 1 - ALPHA), hi = Math.pow(HI[k], 1 - ALPHA);
        int cell = CELL[k];
        for (int i = 1; i <= n; i++) {
            long hh = mix(h0 + i * 0x27D4EB2F165667C5L);
            Gap g = new Gap();
            g.key = hh;
            g.px = (ci + u(hh, 0)) * cell;
            g.pz = (cj + u(hh, 1)) * cell;
            g.area = Math.pow(lo + u(hh, 2) * (hi - lo), 1 / (1 - ALPHA));
            g.age = (int) (HORIZON * u(hh, 3));
            double lb = 1 + (LB_MAX - 1) * u(hh, 4);
            g.a = Math.sqrt(g.area * lb / Math.PI);
            g.b = g.area / (Math.PI * g.a);
            double th = Math.PI * u(hh, 5);
            g.ca = Math.cos(th);
            g.sa = Math.sin(th);
            g.reach = g.a * (1 + EDGE) * Math.sqrt(STRETCH_MAX) + 1;
            out.add(g);
        }
        return out;
    }

    /** All gaps that may cover a column of the box [x0, x1] x [z0, z1], youngest first. */
    public static List<Gap> near(long seed, int x0, int z0, int x1, int z1) {
        List<Gap> out = new ArrayList<>();
        for (int k = 0; k < CLASSES; k++) {
            int cell = CELL[k];
            double r = REACH[k];
            long ci0 = Math.floorDiv((long) Math.floor(x0 - r), cell), ci1 = Math.floorDiv((long) Math.ceil(x1 + r), cell);
            long cj0 = Math.floorDiv((long) Math.floor(z0 - r), cell), cj1 = Math.floorDiv((long) Math.ceil(z1 + r), cell);
            for (long ci = ci0; ci <= ci1; ci++) {
                for (long cj = cj0; cj <= cj1; cj++) {
                    for (Gap g : cell(seed, k, ci, cj)) {
                        double dx = Math.max(0, Math.max(x0 - g.px, g.px - (x1 + 1)));
                        double dz = Math.max(0, Math.max(z0 - g.pz, g.pz - (z1 + 1)));
                        if (dx * dx + dz * dz <= g.reach * g.reach) out.add(g);
                    }
                }
            }
        }
        out.sort((p, q) -> p.age != q.age ? Integer.compare(p.age, q.age) : Long.compare(p.key, q.key));
        return out;
    }

    /**
     * The stand at column (x, z) among {@code gaps} (from {@link #near}, youngest first). {@code stretch} (1 ..
     * {@link #STRETCH_MAX}) draws gaps out across the wind blowing towards {@code wind} (radians from +X towards
     * +Z), keeping their area.
     */
    public static Stand at(List<Gap> gaps, int x, int z, double stretch, double wind) {
        double cx = x + 0.5, cz = z + 0.5;
        double cw = 1, sw = 0, sq = 1;
        boolean st = stretch > 1.0001;
        if (st) {
            cw = Math.cos(wind);
            sw = Math.sin(wind);
            sq = Math.sqrt(Math.min(STRETCH_MAX, stretch));
        }
        for (Gap g : gaps) {
            double dx = cx - g.px, dz = cz - g.pz;
            if (dx * dx + dz * dz > g.reach * g.reach) continue;
            if (st) {
                double along = (dx * cw + dz * sw) * sq, across = (-dx * sw + dz * cw) / sq;
                dx = along * cw - across * sw;
                dz = along * sw + across * cw;
            }
            double lim = g.a * (1 + EDGE);
            if (dx * dx + dz * dz > lim * lim) continue;
            double uu = (dx * g.ca + dz * g.sa) / g.a, vv = (-dx * g.sa + dz * g.ca) / g.b;
            double r2 = uu * uu + vv * vv;
            if (r2 >= (1 + EDGE) * (1 + EDGE)) continue;
            double e = 1 + EDGE * noise(g.key, cx, cz, Math.max(2.0, 0.6 * g.b));
            if (r2 < e * e) return new Stand(g.age, g.area);
        }
        return new Stand(HORIZON, 0);
    }
}
