/*
 * Hillslope and headwater-valley evolution on cells of a few metres.
 *
 * The numerical schemes follow two MIT-licensed models:
 *   Landlab (TaylorNonLinearDiffuser, FastscapeEroder), Copyright (c) 2013 The Landlab Team
 *   Tadpole (priorityflood.h, flowstack.h), Copyright (c) 2017-2026 MITGeomorph
 * See lem/LandscapeEvolution.java for the licence text, which applies to this file as well.
 */
package com.github.xandergos.terraindiffusionmc.lem;

import java.util.Arrays;

/**
 * Hills, spurs and the small valleys between them: the competition of soil creep, which rounds the ground, and running
 * water, which gathers in hollows and cuts them, on a square grid of cells a few metres wide.
 *
 * <pre>dz/dt = div( D grad z / (1 - (|grad z| / Sc)^2) ) - K A^m |grad z| + U</pre>
 *
 * <ul>
 *   <li>The first term is the nonlinear soil transport of Roering, Kirchner and Dietrich (1999, Water Resour. Res.
 *   35: 853-870): slopes are convex at the crest and straighten towards the critical gradient {@code Sc}.</li>
 *   <li>The second is stream-power incision with drainage area {@code A} (m^2). The two set one length,
 *   {@code Lc = (D / K)^(1 / (2 m + 1))}: hollows narrower than a few {@code Lc} are filled by creep faster than water
 *   cuts them, so ridges and valleys come out evenly spaced at about ten {@code Lc} (Perron, Kirchner and Dietrich
 *   2009, Nature 460: 502-505). {@code Lc} is an input here ({@link Input#lc}).</li>
 *   <li>{@code U} holds the ground where the coarser terrain put it: after every step the mean height of each block of
 *   {@link Params#pin} cells is returned to what it was, so only the form below that size evolves. At steady state
 *   this is the uplift that balances erosion.</li>
 * </ul>
 *
 * <p>Each step: Priority-Flood + epsilon from the window's edge and the fixed cells (Barnes, Lehman and Mulla 2014),
 * whose pop order is the receivers-first stack; drainage area by multiple flow directions (Freeman 1991, exponent
 * 1.1), so a smooth slope gathers no water by accident of the grid; incision to the steepest receiver, solved
 * implicitly from the outlets up (Braun and Willett 2013, as in Landlab's FastscapeEroder with n = 1); creep by an
 * implicit solve along rows and then columns with the transport coefficient of Landlab's TaylorNonLinearDiffuser
 * summed to infinity, evaluated on the faces between cells and capped at {@link Params#nearCritical}.
 *
 * <p>Deterministic, no shared state, thread-safe.
 */
public final class HillslopeEvolution {
    private HillslopeEvolution() {
    }

    /** Model settings common to the window. */
    public static final class Params {
        /** Cell size (m). */
        public double dx = 7.5;
        public int steps = 6;
        /** Length of a step (yr). */
        public double dt = 3000.0;
        /** Drainage-area exponent (n = 1). */
        public double m = 0.5;
        /** Largest drainage area that counts (m^2): bigger streams are the rivers' business, cut elsewhere. */
        public double maxArea = 5.0e4;
        /** Cells along the side of the blocks whose mean height is kept; 0: none is. */
        public int pin = 8;
        /** Largest (|grad z| / Sc)^2 in the transport coefficient. */
        public double nearCritical = 0.8;
        /** Ends with the pits filled, a short incision and a little creep, so valleys drain. */
        public boolean finish = true;
    }

    /** One window, row-major h x w. */
    public static final class Input {
        public int w, h;
        /** Ground (m), with any small roughness to grow valleys from. */
        public double[] z;
        /** Soil diffusivity (m^2/yr), valley length {@code Lc} (m) and critical gradient. */
        public float[] d, lc, sc;
        /** Cells that keep their height and take all water (sea), or null. */
        public boolean[] fixed;
    }

    /** Evolves the window and returns the new ground. */
    public static double[] evolve(Input in, Params p) {
        final int w = in.w, h = in.h, n = w * h;
        final double[] z = in.z.clone();
        final double[] f = new double[n], area = new double[n];
        final int[] order = new int[n], rec = new int[n];
        final double[] kdt = new double[n], ddt = new double[n];
        for (int c = 0; c < n; c++) {
            ddt[c] = in.d[c] * p.dt;
            kdt[c] = ddt[c] / Math.pow(in.lc[c], 2.0 * p.m + 1.0);
        }
        final double[] pinned = p.pin > 0 ? blockMeans(in.z, w, h, p.pin) : null;
        final Work wk = new Work(n, Math.max(w, h));
        for (int s = 0; s < p.steps; s++) {
            route(z, f, order, rec, area, in.fixed, w, h, p.dx, wk);
            incise(z, order, rec, area, kdt, 1.0, p, w, in.fixed);
            creep(z, ddt, 1.0, in.sc, p, w, h, in.fixed, wk);
            if (pinned != null) restore(z, pinned, w, h, p.pin, in.fixed);
        }
        if (p.finish) {
            route(z, f, order, rec, area, in.fixed, w, h, p.dx, wk);
            for (int c = 0; c < n; c++) if (z[c] < f[c]) z[c] = f[c];
            incise(z, order, rec, area, kdt, 0.5, p, w, in.fixed);
            creep(z, ddt, 0.25, in.sc, p, w, h, in.fixed, wk);
        }
        return z;
    }

    private static final class Work {
        final long[] heap;
        final boolean[] seen;
        final double[] gx, gy, cp, dp, row;

        Work(int n, int side) {
            heap = new long[n + 1];
            seen = new boolean[n];
            gx = new double[n];
            gy = new double[n];
            cp = new double[side];
            dp = new double[side];
            row = new double[n];
        }
    }

    private static final int[] DI = {-1, -1, -1, 0, 0, 1, 1, 1}, DJ = {-1, 0, 1, -1, 1, -1, 0, 1};
    private static final double SQ2 = Math.sqrt(2.0);
    /** Rise per cell given to filled ground so it drains (m). */
    private static final double EPS = 2e-3;

    /** Heap key: height (its float, ordered as an unsigned number) above, cell below. */
    private static long key(double z, int c) {
        int b = Float.floatToRawIntBits((float) z);
        b = b < 0 ? ~b : b | 0x80000000;
        return (long) b << 32 ^ 0x8000000000000000L | c;
    }

    /** Filled surface, pop order (receivers first), steepest receiver and drainage area (m^2) of every cell. */
    static void route(double[] z, double[] f, int[] order, int[] rec, double[] area, boolean[] fixed, int w, int h,
                      double dx, Work wk) {
        final int n = w * h;
        final long[] heap = wk.heap;
        final boolean[] seen = wk.seen;
        Arrays.fill(seen, false);
        System.arraycopy(z, 0, f, 0, n);
        int hs = 0, ns = 0;
        for (int c = 0; c < n; c++) {
            int i = c / w, j = c - i * w;
            if (i == 0 || j == 0 || i == h - 1 || j == w - 1 || fixed != null && fixed[c]) {
                seen[c] = true;
                hs = push(heap, hs, key(z[c], c));
            }
        }
        while (hs > 0) {
            int c = (int) heap[1];
            hs = pop(heap, hs);
            order[ns++] = c;
            int i = c / w, j = c - i * w;
            double fc = f[c], lift = fc + EPS;
            boolean inside = i > 0 && j > 0 && i < h - 1 && j < w - 1;
            for (int k = 0; k < 8; k++) {
                if (!inside && (i + DI[k] < 0 || j + DJ[k] < 0 || i + DI[k] >= h || j + DJ[k] >= w)) continue;
                int q = c + DI[k] * w + DJ[k];
                if (seen[q]) continue;
                seen[q] = true;
                if (f[q] <= fc) f[q] = lift;
                hs = push(heap, hs, key(f[q], q));
            }
        }
        Arrays.fill(area, dx * dx);
        for (int k = n - 1; k >= 0; k--) {
            int c = order[k], i = c / w, j = c - i * w;
            rec[c] = c;
            if (i == 0 || j == 0 || i == h - 1 || j == w - 1 || fixed != null && fixed[c]) continue;
            double best = 0.0, sum = 0.0, fc = f[c];
            double w0 = 0, w1 = 0, w2 = 0, w3 = 0, w4 = 0, w5 = 0, w6 = 0, w7 = 0;
            for (int d = 0; d < 8; d++) {
                int q = c + DI[d] * w + DJ[d];
                boolean diag = DI[d] != 0 && DJ[d] != 0;
                double s = (fc - f[q]) / (diag ? SQ2 : 1.0);
                if (s <= 0) continue;
                // Freeman (1991): share ~ contour length x slope^1.1
                double g = share(s) * (diag ? 0.354 : 0.5);
                sum += g;
                switch (d) {
                    case 0 -> w0 = g;
                    case 1 -> w1 = g;
                    case 2 -> w2 = g;
                    case 3 -> w3 = g;
                    case 4 -> w4 = g;
                    case 5 -> w5 = g;
                    case 6 -> w6 = g;
                    default -> w7 = g;
                }
                if (s > best) {
                    best = s;
                    rec[c] = q;
                }
            }
            if (sum <= 0) continue;
            double a = area[c] / sum;
            if (w0 > 0) area[c - w - 1] += a * w0;
            if (w1 > 0) area[c - w] += a * w1;
            if (w2 > 0) area[c - w + 1] += a * w2;
            if (w3 > 0) area[c - 1] += a * w3;
            if (w4 > 0) area[c + 1] += a * w4;
            if (w5 > 0) area[c + w - 1] += a * w5;
            if (w6 > 0) area[c + w] += a * w6;
            if (w7 > 0) area[c + w + 1] += a * w7;
        }
    }

    /** s^1.1 within a few per cent (only ratios of shares matter): s times the tenth root of s. */
    private static double share(double s) {
        // the tenth root from a tenth of the bits: the exponent exactly, the mantissa linearly
        long b = Double.doubleToRawLongBits(s);
        return s * Double.longBitsToDouble(b / 10 + 4146464176920015872L);
    }

    private static int push(long[] a, int n, long k) {
        int i = ++n;
        while (i > 1 && a[i >> 1] > k) {
            a[i] = a[i >> 1];
            i >>= 1;
        }
        a[i] = k;
        return n;
    }

    private static int pop(long[] a, int n) {
        long k = a[n--];
        int i = 1;
        while (2 * i <= n) {
            int c = 2 * i;
            if (c < n && a[c + 1] < a[c]) c++;
            if (a[c] >= k) break;
            a[i] = a[c];
            i = c;
        }
        a[i] = k;
        return n;
    }

    /** Implicit stream-power incision, n = 1 (Braun and Willett 2013). */
    static void incise(double[] z, int[] order, int[] rec, double[] area, double[] kdt, double share, Params p, int w,
                       boolean[] fixed) {
        for (int c : order) {
            int r = rec[c];
            if (r == c || z[r] >= z[c]) continue;
            double a = Math.min(area[c], p.maxArea);
            int d = Math.abs(c - r);
            double len = d == 1 || d == w ? p.dx : p.dx * SQ2;
            double g = share * kdt[c] * (p.m == 0.5 ? Math.sqrt(a) : Math.pow(a, p.m)) / len;
            z[c] = (z[c] + g * z[r]) / (1.0 + g);
        }
    }

    /** Nonlinear creep over a step, implicit along rows, then along columns. */
    static void creep(double[] z, double[] ddt, double share, float[] sc, Params p, int w, int h, boolean[] fixed,
                      Work wk) {
        final double[] gx = wk.gx, gy = wk.gy, cp = wk.cp, dp = wk.dp;
        final double dx = p.dx, q = share / (dx * dx), cap = p.nearCritical;
        // transport coefficient on the faces towards the next column (gx) and the next row (gy)
        final double id = 1.0 / dx, iq = 1.0 / (4 * dx), hq = 0.5 * q;
        for (int i = 0; i < h; i++) {
            final int o = i * w, up = i > 0 ? o - w : o, dn = i < h - 1 ? o + w : o;
            for (int j = 0; j < w - 1; j++) {
                double a = (z[o + j + 1] - z[o + j]) * id;
                double b = (z[dn + j] + z[dn + j + 1] - z[up + j] - z[up + j + 1]) * iq;
                double s = 0.5 * (sc[o + j] + sc[o + j + 1]);
                gx[o + j] = hq * (ddt[o + j] + ddt[o + j + 1]) / (1.0 - Math.min(cap, (a * a + b * b) / (s * s)));
            }
            if (i == h - 1) break;
            for (int j = 1; j < w - 1; j++) {
                double a = (z[dn + j] - z[o + j]) * id;
                double b = (z[o + j + 1] + z[dn + j + 1] - z[o + j - 1] - z[dn + j - 1]) * iq;
                double s = 0.5 * (sc[o + j] + sc[dn + j]);
                gy[o + j] = hq * (ddt[o + j] + ddt[dn + j]) / (1.0 - Math.min(cap, (a * a + b * b) / (s * s)));
            }
            for (int j = 0; j < w; j += w - 1) {
                int l = j > 0 ? -1 : 0, r = j > 0 ? 0 : 1;
                double a = (z[dn + j] - z[o + j]) * id;
                double b = (z[o + j + r] + z[dn + j + r] - z[o + j + l] - z[dn + j + l]) * iq;
                double s = 0.5 * (sc[o + j] + sc[dn + j]);
                gy[o + j] = hq * (ddt[o + j] + ddt[dn + j]) / (1.0 - Math.min(cap, (a * a + b * b) / (s * s)));
            }
        }
        for (int i = 0; i < h; i++) {
            int o = i * w;
            for (int j = 0; j < w; j++) {
                int c = o + j;
                double gl = j > 0 ? gx[c - 1] : 0, gr = j < w - 1 ? gx[c] : 0;
                if (fixed != null && fixed[c]) gl = gr = 0;
                double dd = 1 + gl + gr - (j > 0 ? gl * cp[j - 1] : 0);
                cp[j] = gr / dd;
                dp[j] = (z[c] + (j > 0 ? gl * dp[j - 1] : 0)) / dd;
            }
            double x = 0;
            for (int j = w - 1; j >= 0; j--) {
                x = dp[j] + (j < w - 1 ? cp[j] * x : 0);
                z[o + j] = x;
            }
        }
        // columns, a whole row at a time (the coefficients of the sweep kept per column)
        final double[] cc = gx, dc = wk.row;
        for (int i = 0; i < h; i++) {
            for (int j = 0; j < w; j++) {
                int c = i * w + j;
                double gl = i > 0 ? gy[c - w] : 0, gr = i < h - 1 ? gy[c] : 0;
                if (fixed != null && fixed[c]) gl = gr = 0;
                double dd = 1 + gl + gr - (i > 0 ? gl * cc[c - w] : 0);
                cc[c] = gr / dd;
                dc[c] = (z[c] + (i > 0 ? gl * dc[c - w] : 0)) / dd;
            }
        }
        for (int i = h - 1; i >= 0; i--) {
            for (int j = 0; j < w; j++) {
                int c = i * w + j;
                z[c] = dc[c] + (i < h - 1 ? cc[c] * z[c + w] : 0);
            }
        }
    }

    private static double[] blockMeans(double[] z, int w, int h, int s) {
        int bw = w / s, bh = h / s;
        double[] m = new double[bw * bh];
        for (int i = 0; i < bh * s; i++) for (int j = 0; j < bw * s; j++) m[i / s * bw + j / s] += z[i * w + j];
        for (int k = 0; k < m.length; k++) m[k] /= s * s;
        return m;
    }

    /** Adds back, smoothly, what each block's mean height has lost. */
    private static void restore(double[] z, double[] target, int w, int h, int s, boolean[] fixed) {
        int bw = w / s, bh = h / s;
        double[] m = blockMeans(z, w, h, s);
        for (int k = 0; k < m.length; k++) m[k] = target[k] - m[k];
        for (int i = 0; i < h; i++) {
            double u = (i + 0.5) / s - 0.5;
            int a = (int) Math.floor(u);
            double tu = u - a;
            int a0 = Math.max(0, Math.min(bh - 1, a)) * bw, a1 = Math.max(0, Math.min(bh - 1, a + 1)) * bw;
            for (int j = 0; j < w; j++) {
                if (fixed != null && fixed[i * w + j]) continue;
                double v = (j + 0.5) / s - 0.5;
                int b = (int) Math.floor(v);
                double tv = v - b;
                int b0 = Math.max(0, Math.min(bw - 1, b)), b1 = Math.max(0, Math.min(bw - 1, b + 1));
                z[i * w + j] += (m[a0 + b0] * (1 - tv) + m[a0 + b1] * tv) * (1 - tu)
                        + (m[a1 + b0] * (1 - tv) + m[a1 + b1] * tv) * tu;
            }
        }
    }
}
