package com.github.xandergos.terraindiffusionmc.pipeline;

/**
 * One side of an atoll cut through from the open sea to the middle of its lagoon: where the reef stands after the ice ages of the
 * last 3.2 million years. Coral grows by the light that reaches it, the warmth, the movement of the water and the mud; a rim uses up
 * the fresh sea water, so the inside starves and stays behind as a lagoon; a part of what grows breaks under the waves and is
 * carried on as sand; still floors in the light make a little sand of their own; rock steeper than 45 degrees slides; what stands
 * dry while the ice binds the sea dissolves; and the volcano below keeps sinking.
 *
 * <p>Growth by light after Bosscher and Schlager (1992) in the form of Landlab's CarbonateProducer (MIT), the three groups of coral
 * with the flow and the mud they bear from a table of Bayesreef (Pall and others, arXiv 1808.02763), sea level from the ice volume
 * of arXiv 2312.02043 with well-known points for the last 130,000 years. Chosen without a source: the sand's 1 mm a year, the 45
 * degrees, full growth from 26 degrees in the coldest month, the speeds of dissolving. One number, {@link #USED_UP}, is fitted to
 * the width of one real atoll's rim.
 *
 * <p>A section across, nothing moves along the ring. All in metres and years.
 */
final class AtollSection {
    /** Metres between two points, and how far outside the edge the section begins. */
    static final double DX = 25, OUTSIDE = 2000;
    /** The section reaches at most so far in; from there to the middle the lagoon is as deep as at its end. */
    static final double INSIDE = 4000;
    /** Nothing grows higher than this under the sea (m). */
    static final double LOW = 0.5;
    /** Length (m) over which a growing reef in shallow water uses up the fresh water that crosses it. */
    static final double USED_UP = 141;
    /** The section starts so many years ago as a flat table at the sea's level: a lagoon takes millions of years to find its depth. */
    static final double START = -3_200_000;

    private static final double[][] FLOW = {{.055, .082, .259, .288}, {.008, .051, .172, .185}, {-1, -.5, .058, .066}};
    private static final double[][] MUD = {{1.6e-3, 1.7e-3}, {2.8e-3, 3.1e-3}, {2.7e-3, 4.3e-3}};
    private static final double[] MOST = {11e-3, 12e-3, 9e-3};
    private static final double SAND = 1e-3, MURK = 0.05, ROOM = 1.5;

    /** Height over the sea of today at {@link #DX} * (i + 0.5) - {@link #OUTSIDE} inwards of the edge, and how much of it grew in the last 8,500 years. */
    final double[] top, young;
    /** Where the reef's outer edge (3 m deep) has come to in the section, metres inwards of where it began. */
    final double edge;

    /**
     * @param radius of the ring (m), @param waves height (m) of those that come from this side, @param coldest month of the water
     * (degrees), @param sinking (m a year), @param flank slope of the drowned volcano (1 = 45 degrees), @param sunk depth (m) of the
     * volcano's flank under the ring, @param start year, negative, @param step 1, or less for a finer
     * calculation
     */
    AtollSection(double radius, double waves, double coldest, double sinking, double flank, double sunk, double start, double step) {
        this(radius, waves, coldest, sinking, flank, sunk, start, step, USED_UP);
    }

    /** The same with another length for {@link #USED_UP}, to fit it. */
    AtollSection(double radius, double waves, double coldest, double sinking, double flank, double sunk, double start, double step, double usedUp) {
        int n = (int) ((Math.min(radius, INSIDE) + OUTSIDE) / DX);
        double[] h = new double[n], rock = new double[n], young = new double[n], mud = new double[n], own = new double[n], sand = new double[n];
        double[] in = new double[n], out = new double[n], fresh = new double[n], g = new double[n];
        double warm = Math.max(0, Math.min(1, (coldest - 18) / 8)), since = -start * sinking;
        for (int i = 0; i < n; i++) {
            double x = (i + 0.5) * DX - OUTSIDE, bed = -sunk + since + Math.min(0, x) * flank;   // (the volcano's flank as it lay then)
            h[i] = Math.max(bed, Math.min(0, x));
            rock[i] = Math.max(0, h[i] - bed);
        }
        double rest = Math.max(0, radius - INSIDE);
        int steps = 0, outer = (int) (OUTSIDE / DX);
        for (double t = start; t < -1e-6; ) {
            double dt = Math.min(-t, step * (t < -800_000 ? 1000 : t < -130_000 ? 500 : t < -20_000 ? 200 : 100));
            t += dt;
            if (++steps % 50 == 0) {   // the frame goes along with the outer edge: where the ring lies is not this calculation's to say
                int a = 0;
                while (a < outer && h[a] < -15) a++;
                int k = outer - a;
                if (k > 8) {
                    System.arraycopy(h, 0, h, k, n - k);
                    System.arraycopy(rock, 0, rock, k, n - k);
                    System.arraycopy(mud, 0, mud, k, n - k);
                    System.arraycopy(g, 0, g, k, n - k);
                    System.arraycopy(young, 0, young, k, n - k);
                    for (int i = 0; i < n; i++) {
                        double bed = -sunk - t * sinking + Math.min(0, (i + 0.5) * DX - OUTSIDE) * flank;
                        if (i < k) {
                            h[i] = Math.max(bed, h[k] - (k - i) * DX);
                            mud[i] = g[i] = young[i] = 0;
                        }
                        rock[i] = Math.max(0, h[i] - bed);
                    }
                }
            }
            double sea = SeaLevels.at(t);
            // ---- waves and fresh water, from the sea inwards and from the lagoon's far side back out
            double H = waves, r = 1, F = 1e9;
            for (int i = 0; i < n; i++) {
                double d = sea - h[i];
                if (d <= 0) {
                    H = r = F = in[i] = fresh[i] = 0;
                    continue;
                }
                F = d < ROOM ? 0 : F + DX;
                in[i] = H = shoaled(H, d, F);
                fresh[i] = r;
                r *= Math.exp(-g[i] / 12e-3 * DX / usedUp * Math.min(1, 2 / d));
            }
            F += 2 * rest;
            for (int i = n - 1; i >= 0; i--) {
                double d = sea - h[i];
                if (d <= 0) {
                    H = F = out[i] = 0;
                    continue;
                }
                F = d < ROOM ? 0 : F + DX;
                out[i] = H = shoaled(H, d, F);
            }
            // ---- growth, and the sand it leaves
            for (int i = 0; i < n; i++) {
                h[i] -= sinking * dt;
                double d = sea - h[i];
                g[i] = own[i] = sand[i] = 0;
                if (d <= 0) continue;
                double u = 0.3 * Math.min(1, Math.max(in[i], out[i]) / 2) * Math.exp(-d / 15), murk = MURK * (2 - fresh[i]);
                g[i] = growth(d, u, mud[i], murk) * warm;
                double a = Math.min(g[i] * fresh[i] * dt, Math.max(0, d - LOW)), kept = u > 0.05 ? 0.8 * a : a;
                h[i] += kept;
                sand[i] = (a - kept) / dt;
                double floor = Math.min(SAND * Math.max(0, 1 - u / 0.05) * light(Math.max(0, sea - h[i]), murk) * warm * dt, Math.max(0, sea - h[i] - LOW));
                h[i] += floor;
                own[i] = floor / dt;
                rock[i] += kept + floor;
                if (t > -8500) young[i] += kept + floor;
            }
            System.arraycopy(own, 0, mud, 0, n);
            double q = 0;
            for (int j = 0; j < 2 * n; j++) {   // inwards, through the middle, and out again: the other half sends as much
                int i = j < n ? j : 2 * n - 1 - j;
                double d = sea - h[i];
                if (d <= 0) {
                    q = 0;
                    continue;
                }
                if (out[i] > in[i] == j >= n) q += sand[i] * DX;
                double e = Math.min(1, Math.max(in[i], out[i]) / 2);
                double left = Math.min(q * (1 - Math.exp(-DX / (200 + 3000 * e))), Math.max(0, d - LOW) * DX / dt);
                q -= left;
                h[i] += left * dt / DX;
                rock[i] += left * dt / DX;
                if (t > -8500) young[i] += left * dt / DX;
                mud[i] += left / DX;
            }
            // ---- too steep, and dry
            for (int p = 0; p < 4; p++)
                for (int j = 0; j < n - 1; j++) {
                    int i = (p & 1) == 0 ? j : n - 2 - j, hi = h[i] > h[i + 1] ? i : i + 1, lo = 2 * i + 1 - hi;
                    double over = h[hi] - h[lo] - DX;
                    if (over <= 0 || rock[hi] <= 0) continue;
                    over = Math.min(over / 2, rock[hi]);
                    h[hi] -= over;
                    rock[hi] -= over;
                    h[lo] += over;
                    rock[lo] += over;
                }
            int first = 0;
            while (first < n && !(sea <= h[first] && rock[first] > 0)) first++;
            for (int i = first; i < n; i++)
                if (sea <= h[i] && rock[i] > 0) {
                    double w = Math.min(((i - first) * DX > 1000 ? 0.15e-3 : 0.05e-3) * dt, rock[i]);
                    h[i] -= w;
                    rock[i] -= w;
                }
        }
        this.top = h;
        this.young = young;
        int e = 0;
        while (e < n && !(h[e] >= -3 && young[e] >= 1)) e++;
        this.edge = e == n ? 0 : (e + (e > 0 && h[e] > h[e - 1] ? (-3 - h[e]) / (h[e] - h[e - 1]) : 0) + 0.5) * DX - OUTSIDE;
    }

    /** Waves over a bottom {@code d} m deep: broken at 0.8 of it, worn by friction, and at least what the wind raises over {@code fetch}. */
    private static double shoaled(double h, double d, double fetch) {
        h = Math.min(h, 0.8 * d);
        h = h / (1 + 0.2 / (3 * Math.PI) * h * DX / (d * d));
        double wind = 5.112e-4 * 8 * Math.sqrt(Math.min(fetch, 1e5));
        return h < wind ? Math.min(wind, 0.8 * d) : h;
    }

    private static double light(double d, double murk) {
        return Math.tanh(2100 * Math.exp(-murk * d) / 250);
    }

    /** The best of the three groups of coral there, m a year in warm water. */
    private static double growth(double d, double u, double mud, double murk) {
        double g = 0;
        for (int a = 0; a < 3; a++) {
            double[] f = FLOW[a], m = MUD[a];
            double inFlow = u <= f[0] || u >= f[3] ? 0 : u < f[1] ? (u - f[0]) / (f[1] - f[0]) : u <= f[2] ? 1 : (f[3] - u) / (f[3] - f[2]);
            double inMud = mud <= m[0] ? 1 : mud >= m[1] ? 0 : (m[1] - mud) / (m[1] - m[0]);
            g = Math.max(g, MOST[a] * inFlow * inMud);
        }
        return g * light(d, murk);
    }

    /** Height at {@code x} metres inwards of the reef's outer edge of today (negative: outside). */
    double at(double x) {
        double p = Math.max(0, Math.min(top.length - 1, (x + edge + OUTSIDE) / DX - 0.5));
        int i = Math.min(top.length - 2, (int) p);
        return top[i] + (p - i) * (top[i + 1] - top[i]);
    }

    /** From the reef's outer edge to where the lagoon is 3 m deep (m); 0 without a rim. */
    double rim() {
        int a = 0;
        while (a < top.length && !(top[a] >= -3 && young[a] >= 1)) a++;
        int b = a;
        while (b < top.length && top[b] >= -3) b++;
        return (b - a) * DX;
    }

    double deepest() {
        int a = 0;
        while (a < top.length && top[a] < -3) a++;
        double d = 0;
        for (; a < top.length; a++) d = Math.max(d, -top[a]);
        return d;
    }
}
