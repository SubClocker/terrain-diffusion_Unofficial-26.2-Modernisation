package com.github.xandergos.terraindiffusionmc.lem;

import java.util.Arrays;

/**
 * Self-checking test of the hillslope and valley kernel (run its main): determinism, block means kept, drainage without
 * pits that loses no water, the steady hillslope of Roering et al. (2007) and the contest of water and creep that Lc
 * decides (Perron et al. 2009).
 */
public class HillslopeEvolutionCheck {
    static int fails = 0;

    static void ok(boolean b, String m) {
        System.out.println((b ? "PASS " : "FAIL ") + m);
        if (!b) fails++;
    }

    static HillslopeEvolution.Input ground(int n, double slope, float lc) {
        HillslopeEvolution.Input in = new HillslopeEvolution.Input();
        in.w = in.h = n;
        in.z = new double[n * n];
        java.util.Random r = new java.util.Random(7);
        for (int i = 0; i < n; i++) for (int j = 0; j < n; j++) in.z[i * n + j] = 200 + slope * 7.5 * (n - i) + 0.6 * r.nextGaussian();
        in.d = new float[n * n];
        in.lc = new float[n * n];
        in.sc = new float[n * n];
        Arrays.fill(in.d, 0.005f);
        Arrays.fill(in.lc, lc);
        Arrays.fill(in.sc, 1.3f);
        return in;
    }

    /** Relief (m, rms along the contour) water has cut into an even slope after 18,000 years. */
    static double relief(float lc) {
        int n = 200, o = 30, m = n - 2 * o;
        HillslopeEvolution.Params p = new HillslopeEvolution.Params();
        p.pin = 0;
        double[] z = HillslopeEvolution.evolve(ground(n, 0.35, lc), p);
        double sum = 0;
        for (int i = o; i < n - o; i++) {
            double mean = 0, sq = 0;
            for (int j = o; j < n - o; j++) {
                mean += z[i * n + j] / m;
                sq += z[i * n + j] * z[i * n + j] / m;
            }
            sum += sq - mean * mean;
        }
        return Math.sqrt(sum / m);
    }

    public static void main(String[] args) {
        int n = 160;
        HillslopeEvolution.Input in = ground(n, 0.3, 13f);
        HillslopeEvolution.Params p = new HillslopeEvolution.Params();
        double[] a = HillslopeEvolution.evolve(in, p), b = HillslopeEvolution.evolve(in, p);
        ok(Arrays.equals(a, b), "deterministic");

        p.finish = false;
        double[] c = HillslopeEvolution.evolve(in, p);
        double worst = 0;
        for (int i = p.pin; i + 2 * p.pin <= n; i += p.pin) {
            for (int j = p.pin; j + 2 * p.pin <= n; j += p.pin) {
                double s = 0;
                for (int r = 0; r < p.pin; r++) for (int q = 0; q < p.pin; q++) s += c[(i + r) * n + j + q] - in.z[(i + r) * n + j + q];
                worst = Math.max(worst, Math.abs(s / (p.pin * p.pin)));
            }
        }
        ok(worst < 1, String.format("mean height of every 60 m of ground kept to %.3f m", worst));

        double[] f = new double[n * n], area = new double[n * n];
        int[] order = new int[n * n], rec = new int[n * n];
        HillslopeEvolution.route(a, f, order, rec, area, null, n, n, p.dx, new HillslopeEvolution.Work(n * n, n));
        int uphill = 0;
        double out = 0;
        for (int q = 0; q < n * n; q++) {
            if (rec[q] == q) out += area[q];
            else if (f[rec[q]] >= f[q]) uphill++;
        }
        ok(uphill == 0, "every cell drains downhill");
        ok(Math.abs(out / (n * n * p.dx * p.dx) - 1) < 1e-6, "no water is lost on the way to the edge");

        // steady ridge: E = 0.1 mm/yr, D = 0.005 m2/yr, Sc = 1.25, half length 150 m, 60 cells of 5 m, steps of 100 yr
        int m = 61;
        double e = 1e-4, d = 0.005, sc = 1.25, dt = 100;
        HillslopeEvolution.Params q = new HillslopeEvolution.Params();
        q.dx = 5;
        q.nearCritical = 0.98;
        double[] z = new double[m * m], ddt = new double[m * m];
        float[] crit = new float[m * m];
        boolean[] fixed = new boolean[m * m];
        Arrays.fill(ddt, d * dt);
        Arrays.fill(crit, (float) sc);
        for (int i = 0; i < m; i++) fixed[i * m] = fixed[i * m + m - 1] = true;
        HillslopeEvolution.Work wk = new HillslopeEvolution.Work(m * m, m);
        for (int s = 0; s < 20000; s++) {
            HillslopeEvolution.creep(z, ddt, 1, crit, q, m, m, fixed, wk);
            for (int i = 0; i < m * m; i++) if (!fixed[i]) z[i] += e * dt;
        }
        double k = 2 * e / (d * sc), half = 150;
        double crest = profile(0, d, sc, e, k) - profile(half, d, sc, e, k), got = z[m / 2 * m + m / 2];
        ok(Math.abs(got / crest - 1) < 0.1, String.format("steady hillslope: crest %.1f m, Roering et al. (2007) %.1f m", got, crest));

        double water = relief(8f), creep = relief(24f);
        ok(water > 5 && creep < 1, String.format("water wins where Lc is short, creep where it is long: relief %.1f m for 8 m, %.1f m for 24 m", water, creep));
        System.exit(fails == 0 ? 0 : 1);
    }

    /** Height of the steady hillslope at x from the crest (Roering et al. 2007, Earth Planet. Sci. Lett. 264, eq. 9), up to a constant. */
    static double profile(double x, double d, double sc, double e, double k) {
        double r = Math.sqrt(d * d + (2 * e * x / sc) * (2 * e * x / sc));
        return -sc * sc / (2 * e) * (r - d * Math.log((r + d) / (2 * e / sc)));
    }
}
