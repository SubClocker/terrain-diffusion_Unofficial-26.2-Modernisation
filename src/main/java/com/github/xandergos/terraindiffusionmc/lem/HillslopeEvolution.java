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
 *   this is the uplift that balances erosion. Only the slopes of a block are raised, not the flat beside them.</li>
 *   <li>Ground above its angle of rest ({@link Input#rest}) slides.</li>
 * </ul>
 *
 * <p>Each step: Priority-Flood + epsilon from the window's edge and the fixed cells (Barnes, Lehman and Mulla 2014, in
 * the faster variant of Zhou, Sun and Fu 2016, where only cells with lower open ground beside them wait by height);
 * drainage area by multiple flow directions (Freeman 1991, exponent 1.1), so a smooth slope gathers no water by
 * accident of the grid, handed down from cell to cell once all higher neighbours have given theirs, which also gives
 * the receivers-first order; incision to the steepest receiver, solved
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
        /** Steepest the ground stands without sliding (gradient), or null: it never slides. */
        public float[] rest;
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
            double lc = in.lc[c];
            kdt[c] = ddt[c] / (p.m == 0.5 ? lc * lc : Math.pow(lc, 2.0 * p.m + 1.0));   // (the square of a float has no rounding)
        }
        final double[] pinned = p.pin > 0 ? blockMeans(in.z, w, h, p.pin) : null;
        final double[] share = pinned == null ? null : slopes(in.z, w, h, p.dx);
        final double[] shares = share == null ? null : blockMeans(share, w, h, p.pin);
        if (shares != null) for (int k = 0; k < shares.length; k++) shares[k] = 1.0 / Math.max(0.25, shares[k]);
        final Work wk = new Work(n, Math.max(w, h));
        for (int s = 0; s < p.steps; s++) {
            route(z, f, order, rec, area, in.fixed, w, h, p.dx, wk);
            incise(z, order, rec, area, kdt, 1.0, p, w, in.fixed);
            creep(z, ddt, 1.0, in.sc, p, w, h, in.fixed, wk);
            if (in.rest != null && s >= p.steps - 2) slide(z, in.rest, w, h, p.dx, in.fixed);
            if (pinned != null) restore(z, pinned, share, shares, w, h, p.pin, in.fixed);
        }
        if (p.finish) {
            route(z, f, order, rec, area, in.fixed, w, h, p.dx, wk);
            for (int c = 0; c < n; c++) if (z[c] < f[c]) z[c] = f[c];
            incise(z, order, rec, area, kdt, 0.5, p, w, in.fixed);
            if (in.rest != null) slide(z, in.rest, w, h, p.dx, in.fixed);
            creep(z, ddt, 0.25, in.sc, p, w, h, in.fixed, wk);
        }
        return z;
    }

    static final class Work {
        final Turns turns;
        final byte[] state, wait;
        final int[] fifo;
        final double[] gx, gy, cp, dp, row;

        Work(int n, int side) {
            turns = new Turns(n);
            state = new byte[n];
            wait = new byte[n];
            fifo = new int[n + 1];
            gx = new double[n];
            gy = new double[n];
            cp = new double[TOGETHER * side];
            dp = new double[TOGETHER * side];
            row = new double[n];
        }
    }

    /** Rows that are swept side by side: the cells of a row wait for one another, those of two rows do not. */
    private static final int TOGETHER = 4;
    private static final int[] DI = {-1, -1, -1, 0, 0, 1, 1, 1}, DJ = {-1, 0, 1, -1, 1, -1, 0, 1};
    private static final double SQ2 = Math.sqrt(2.0);
    /** Rise per cell given to filled ground so it drains (m). */
    private static final double EPS = 2e-3;

    /** Filled surface, receivers-first order, steepest receiver and drainage area (m^2) of every cell. */
    static void route(double[] z, double[] f, int[] order, int[] rec, double[] area, boolean[] fixed, int w, int h,
                      double dx, Work wk) {
        final int n = w * h;
        final Turns turns = wk.turns;
        final byte[] st = wk.state;   // 0 open, 1 seen, 2 seen and an end (edge, sea): takes water, gives none
        final int[] fifo = wk.fifo;
        final int[] off = {-w - 1, -w, -w + 1, -1, 1, w - 1, w, w + 1};
        System.arraycopy(z, 0, f, 0, n);
        turns.start(z, n);
        for (int c = 0; c < n; c++) st[c] = (byte) (fixed != null && fixed[c] ? 2 : 0);
        for (int j = 0; j < w; j++) st[j] = st[n - 1 - j] = 2;
        for (int i = 0; i < h; i++) st[i * w] = st[i * w + w - 1] = 2;
        for (int c = 0; c < n; c++) if (st[c] == 2) {
            // an end among ends has nothing to give the flood
            int i = c / w, j = c - i * w;
            boolean open = false;
            if (i > 0 && j > 0 && i < h - 1 && j < w - 1) {
                for (int o : off) open |= st[c + o] == 0;
            } else {
                for (int k = 0; k < 8; k++) {
                    int a = i + DI[k], b = j + DJ[k];
                    if (a >= 0 && b >= 0 && a < h && b < w) open |= st[a * w + b] == 0;
                }
            }
            if (open) turns.put(z[c], c);
        }
        // the flood: up a slope and through a pit cells follow one another in a plain queue; only a cell with lower
        // open ground beside it waits its turn by height (Zhou, Sun and Fu 2016)
        int head = 0, tail = 0;
        while (true) {
            int c;
            boolean turn = false;
            if (head < tail) c = fifo[head++];
            else if ((c = turns.next()) >= 0) {
                head = tail = 0;
                turn = true;
            } else break;
            double fc = f[c], lift = fc + EPS;
            boolean inside = st[c] != 2;
            if (!inside) {
                int i = c / w, j = c - i * w;
                inside = i > 0 && j > 0 && i < h - 1 && j < w - 1;
            }
            if (inside) {
                if (!turn && f[c] == z[c]) {   // reached up a slope, before its turn: lower open ground beside it must wait for it
                    boolean waits = false;
                    for (int o : off) if (st[c + o] == 0 && z[c + o] <= fc) {
                        waits = true;
                        break;
                    }
                    if (waits) {
                        turns.put(fc, c);
                        continue;
                    }
                }
                for (int o : off) {
                    int q = c + o;
                    if (st[q] != 0) continue;
                    st[q] = 1;
                    if (f[q] <= fc) f[q] = lift;
                    fifo[tail++] = q;
                }
            } else {
                int i = c / w, j = c - i * w;
                for (int k = 0; k < 8; k++) {
                    int a = i + DI[k], b = j + DJ[k];
                    if (a < 0 || b < 0 || a >= h || b >= w) continue;
                    int q = a * w + b;
                    if (st[q] != 0) continue;
                    st[q] = 1;
                    if (f[q] <= fc) f[q] = lift;
                    fifo[tail++] = q;
                }
            }
        }
        // how many neighbours each cell still waits for, then the water from the tops down
        final byte[] wait = wk.wait;
        Arrays.fill(wait, (byte) 0);
        for (int i = 1; i < h - 1; i++) {
            for (int c = i * w + 1, e = i * w + w - 1; c < e; c++) {
                double fc = f[c];
                int k = 0;
                for (int o : off) if (f[c + o] > fc && st[c + o] != 2) k++;
                wait[c] = (byte) k;
            }
        }
        Arrays.fill(area, dx * dx);
        int ns = n;
        head = tail = 0;
        for (int c = 0; c < n; c++) {
            if (st[c] == 2) {
                order[--ns] = c;
                rec[c] = c;
            }
        }
        // the ends receive and give nothing: first in the order
        int ends = n - ns;
        System.arraycopy(order, ns, order, 0, ends);
        ns = n;
        for (int c0 = 0; c0 < n; c0++) {
            if (st[c0] == 2 || wait[c0] != 0) continue;
            wait[c0] = -1;
            fifo[tail++] = c0;
            while (tail > 0) {
                int c = fifo[--tail];
                order[--ns] = c;
                rec[c] = c;
                double best = 0.0, sum = 0.0, fc = f[c];
                double g0 = (fc - f[c - w - 1]) * IQ2, g1 = fc - f[c - w], g2 = (fc - f[c - w + 1]) * IQ2, g3 = fc - f[c - 1];
                double g4 = fc - f[c + 1], g5 = (fc - f[c + w - 1]) * IQ2, g6 = fc - f[c + w], g7 = (fc - f[c + w + 1]) * IQ2;
                int r = c;
                if (g0 > best) { best = g0; r = c - w - 1; }
                if (g1 > best) { best = g1; r = c - w; }
                if (g2 > best) { best = g2; r = c - w + 1; }
                if (g3 > best) { best = g3; r = c - 1; }
                if (g4 > best) { best = g4; r = c + 1; }
                if (g5 > best) { best = g5; r = c + w - 1; }
                if (g6 > best) { best = g6; r = c + w; }
                if (g7 > best) { best = g7; r = c + w + 1; }
                rec[c] = r;
                // Freeman (1991): share ~ contour length x slope^1.1
                g0 = g0 > 0 ? share(g0) * 0.354 : 0;
                g1 = g1 > 0 ? share(g1) * 0.5 : 0;
                g2 = g2 > 0 ? share(g2) * 0.354 : 0;
                g3 = g3 > 0 ? share(g3) * 0.5 : 0;
                g4 = g4 > 0 ? share(g4) * 0.5 : 0;
                g5 = g5 > 0 ? share(g5) * 0.354 : 0;
                g6 = g6 > 0 ? share(g6) * 0.5 : 0;
                g7 = g7 > 0 ? share(g7) * 0.354 : 0;
                sum = g0 + g1 + g2 + g3 + g4 + g5 + g6 + g7;
                if (sum <= 0) continue;
                double a = area[c] / sum;
                if (g0 > 0) tail = give(c - w - 1, a * g0, area, wait, st, fifo, tail);
                if (g1 > 0) tail = give(c - w, a * g1, area, wait, st, fifo, tail);
                if (g2 > 0) tail = give(c - w + 1, a * g2, area, wait, st, fifo, tail);
                if (g3 > 0) tail = give(c - 1, a * g3, area, wait, st, fifo, tail);
                if (g4 > 0) tail = give(c + 1, a * g4, area, wait, st, fifo, tail);
                if (g5 > 0) tail = give(c + w - 1, a * g5, area, wait, st, fifo, tail);
                if (g6 > 0) tail = give(c + w, a * g6, area, wait, st, fifo, tail);
                if (g7 > 0) tail = give(c + w + 1, a * g7, area, wait, st, fifo, tail);
            }
        }
        // every cell has given its water by now; were one left over (a height that is no number), an end stands in for it
        while (ns > ends) order[--ns] = order[0];
    }

    private static final double IQ2 = Math.sqrt(0.5);

    /** Gives cell q its share; returns the stack's height: q joins it once all above it have given theirs. */
    private static int give(int q, double a, double[] area, byte[] wait, byte[] st, int[] stack, int n) {
        area[q] += a;
        if (st[q] != 2 && --wait[q] == 0) {
            wait[q] = -1;
            stack[n++] = q;
        }
        return n;
    }

    /** s^1.1 within a few per cent (only ratios of shares matter): s times the tenth root of s. */
    private static double share(double s) {
        // the tenth root from a tenth of the bits: the exponent exactly, the mantissa linearly
        long b = Double.doubleToRawLongBits(s);
        return s * Double.longBitsToDouble(b / 10 + 4146464176920015872L);
    }

    /**
     * Cells waiting for their turn, the lowest first (of two as low the one with the smaller number). They come out in rising
     * order and none is put in that is lower than the last one out, so only those of the lowest step of height are kept in
     * order, in a heap, and the others just by their step.
     */
    private static final class Turns {
        private static final int STEPS = 1024;
        private final int[] first = new int[STEPS], after;
        private final float[] height;
        private final long[] heap;
        private int size, step;
        private float low, scale;

        Turns(int n) {
            after = new int[n];
            height = new float[n];
            heap = new long[n + 1];
        }

        void start(double[] z, int n) {
            double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
            for (int c = 0; c < n; c++) {
                double v = z[c];
                lo = v < lo ? v : lo;
                hi = v > hi ? v : hi;
            }
            low = (float) lo;
            scale = hi > lo ? (float) ((STEPS - 1) / (hi - lo)) : 0f;
            size = step = 0;
            Arrays.fill(first, -1);
        }

        void put(double z, int c) {
            float v = (float) z;
            int s = Math.min(STEPS - 1, (int) ((v - low) * scale));
            if (s <= step) {
                push(v, c);
                return;
            }
            height[c] = v;
            after[c] = first[s];
            first[s] = c;
        }

        /** Takes out the cell whose turn it is; -1: none is left. */
        int next() {
            while (size == 0) {
                if (++step >= STEPS) return -1;
                for (int c = first[step]; c >= 0; c = after[c]) push(height[c], c);
            }
            final long[] a = heap;
            int c = (int) a[1], n = size--, i = 1;
            long k = a[n--];
            while (2 * i <= n) {
                int q = 2 * i;
                if (q < n && a[q + 1] < a[q]) q++;
                if (a[q] >= k) break;
                a[i] = a[q];
                i = q;
            }
            a[i] = k;
            return c;
        }

        private void push(float v, int c) {
            final long[] a = heap;
            // height (its float, ordered as an unsigned number) above, cell below
            int b = Float.floatToRawIntBits(v), i = ++size;
            b = b < 0 ? ~b : b | 0x80000000;
            long k = (long) b << 32 ^ 0x8000000000000000L | c;
            while (i > 1 && a[i >> 1] > k) {
                a[i] = a[i >> 1];
                i >>= 1;
            }
            a[i] = k;
        }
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
        int i0 = 0;
        for (; i0 + TOGETHER <= h; i0 += TOGETHER) {
            for (int j = 0; j < w; j++) {
                for (int k = 0; k < TOGETHER; k++) {
                    int c = (i0 + k) * w + j, a = TOGETHER * j + k;
                    double gl = j > 0 ? gx[c - 1] : 0, gr = j < w - 1 ? gx[c] : 0;
                    if (fixed != null && fixed[c]) gl = gr = 0;
                    double dd = 1 + gl + gr - (j > 0 ? gl * cp[a - TOGETHER] : 0);
                    cp[a] = gr / dd;
                    dp[a] = (z[c] + (j > 0 ? gl * dp[a - TOGETHER] : 0)) / dd;
                }
            }
            double x0 = 0, x1 = 0, x2 = 0, x3 = 0;
            for (int j = w - 1, a = TOGETHER * j, c = i0 * w + j; j >= 0; j--, a -= TOGETHER, c--) {
                boolean on = j < w - 1;
                z[c] = x0 = dp[a] + (on ? cp[a] * x0 : 0);
                z[c + w] = x1 = dp[a + 1] + (on ? cp[a + 1] * x1 : 0);
                z[c + 2 * w] = x2 = dp[a + 2] + (on ? cp[a + 2] * x2 : 0);
                z[c + 3 * w] = x3 = dp[a + 3] + (on ? cp[a + 3] * x3 : 0);
            }
        }
        for (int i = i0; i < h; i++) {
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
        for (int i = 0; i < bh * s; i++) {
            for (int b = 0, k = i / s * bw, c = i * w; b < bw; b++, k++) {
                double t = m[k];
                for (int e = c + s; c < e; c++) t += z[c];
                m[k] = t;
            }
        }
        for (int k = 0; k < m.length; k++) m[k] /= s * s;
        return m;
    }

    /** Share of the ground above the angle of rest that has come down: not every slope has failed yet. */
    private static final double SLID = 0.5;

    /**
     * Slides: ground steeper than its rock or soil can bear comes down, {@link #SLID} of the way to its angle of rest over
     * the ground below, as on threshold hillslopes (Schmidt and Montgomery 1995, Science 270: 617-620; Burbank et al.
     * 1996, Nature 379: 505-510). That is the highest surface under the old one whose gradient is nowhere above {@code
     * rest}: the eikonal equation by four sweeps (Zhao 2005, Math. Comput. 74: 603-627), the same in every direction.
     */
    private static void slide(double[] z, float[] rest, int w, int h, double dx, boolean[] fixed) {
        final double[] was = z.clone();
        boolean moved = true;
        // (where one sweep finds nothing too steep the others find nothing either)
        for (int k = 0; k < 4 && moved; k++) {
            boolean down = k < 2, right = k == 0 || k == 3;
            moved = false;
            for (int i = down ? 0 : h - 1; i >= 0 && i < h; i += down ? 1 : -1) {
                int o = i * w, up = i > 0 ? -w : w, dn = i < h - 1 ? w : -w, step = right ? 1 : -1;
                for (int j = right ? 0 : w - 1; j >= 0 && j < w; j += step) {
                    int c = o + j;
                    double l = z[j > 0 ? c - 1 : c + 1], r = z[j < w - 1 ? c + 1 : c - 1], u = z[c + up], v = z[c + dn];
                    double a = l < r ? l : r, b = u < v ? u : v, g = rest[c] * dx, lo = a < b ? a : b, zc = z[c];
                    if (zc <= lo + 0.70710678 * g || fixed != null && fixed[c]) continue;
                    double d = a - b, most = d * d >= g * g ? lo + g : 0.5 * (a + b + Math.sqrt(2.0 * g * g - d * d));
                    if (zc > most) {
                        z[c] = most;
                        moved = true;
                    }
                }
            }
        }
        for (int c = 0; c < z.length; c++) z[c] += (1.0 - SLID) * (was[c] - z[c]);
    }

    /** How much of what its block has lost each cell is given back (0..1): hillsides all of it, level ground nothing. */
    private static double[] slopes(double[] z, int w, int h, double dx) {
        final int s = 4, bw = w / s, bh = h / s;   // on means of 4 x 4 cells, blind to small roughness
        double[] m = blockMeans(z, w, h, s), k = new double[bw * bh], out = new double[w * h];
        for (int i = 0; i < bh; i++) {
            int up = Math.max(0, i - 1), down = Math.min(bh - 1, i + 1);
            for (int j = 0; j < bw; j++) {
                int l = Math.max(0, j - 1), r = Math.min(bw - 1, j + 1);
                double gx = (m[i * bw + r] - m[i * bw + l]) / (r - l), gz = (m[down * bw + j] - m[up * bw + j]) / (down - up);
                double t = Math.max(0.0, Math.min(1.0, (Math.sqrt(gx * gx + gz * gz) / (s * dx) - 0.05) / 0.15));
                k[i * bw + j] = t * t * (3.0 - 2.0 * t);
            }
        }
        for (int i = 0; i < h; i++) spread(k, bw, bh, s, w, i, out, i * w);
        return out;
    }

    /** Adds back, smoothly, what each block's mean height has lost, where the ground slopes. */
    private static void restore(double[] z, double[] target, double[] share, double[] shares, int w, int h, int s, boolean[] fixed) {
        int bw = w / s, bh = h / s;
        double[] m = blockMeans(z, w, h, s);
        for (int k = 0; k < m.length; k++) m[k] = (target[k] - m[k]) * (shares == null ? 1.0 : shares[k]);
        double[] row = new double[w];
        for (int i = 0; i < h; i++) {
            spread(m, bw, bh, s, w, i, row, 0);
            for (int j = 0, q = i * w; j < w; j++, q++) if (fixed == null || !fixed[q]) z[q] += share == null ? row[j] : row[j] * share[q];
        }
    }

    /** The bilinear values, on the cells of row i, of a field given at the centres of blocks of s x s cells. */
    private static void spread(double[] m, int bw, int bh, int s, int w, int i, double[] out, int at) {
        double u = (i + 0.5) / s - 0.5;
        int a = (int) Math.floor(u);
        double tu = u - a;
        int a0 = Math.max(0, Math.min(bh - 1, a)) * bw, a1 = Math.max(0, Math.min(bh - 1, a + 1)) * bw;
        for (int j = 0; j < w; ) {
            // (cells between the same two centres)
            int b = (int) Math.floor((j + 0.5) / s - 0.5), b0 = Math.max(0, Math.min(bw - 1, b)), b1 = Math.max(0, Math.min(bw - 1, b + 1));
            double m00 = m[a0 + b0], m01 = m[a0 + b1], m10 = m[a1 + b0], m11 = m[a1 + b1];
            for (; j < w; j++) {
                double tv = (j + 0.5) / s - 0.5 - b;
                if (tv >= 1) break;
                out[at + j] = (m00 * (1 - tv) + m01 * tv) * (1 - tu) + (m10 * (1 - tv) + m11 * tv) * tu;
            }
        }
    }
}
