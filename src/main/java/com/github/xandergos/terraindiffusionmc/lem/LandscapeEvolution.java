/*
 * Landscape-evolution pass for the 30 m ground.
 *
 * Contains algorithms translated from two MIT-licensed landscape evolution models:
 *
 * Tadpole (priorityflood.h, flowstack.h, mexSPACE.c SolveZT, hilldiffusion.h)
 *   Copyright (c) 2017-2026 MITGeomorph
 * Landlab (FastscapeEroder, ThresholdEroder, TaylorNonLinearDiffuser, PriorityFloodFlowRouter)
 *   Copyright (c) 2013 The Landlab Team
 *
 * Both under the MIT License:
 * Permission is hereby granted, free of charge, to any person obtaining a copy of this software and
 * associated documentation files (the "Software"), to deal in the Software without restriction,
 * including without limitation the rights to use, copy, modify, merge, publish, distribute,
 * sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions: The above copyright notice and this
 * permission notice shall be included in all copies or substantial portions of the Software.
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT
 * NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND
 * NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES
 * OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN
 * CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */
package com.github.xandergos.terraindiffusionmc.lem;

/**
 * Pure-Java landscape-evolution kernel on a square-pixel height window (a port of the river and
 * hillslope parts of Tadpole 2.0 and Landlab). It returns only the CHANGE to the ground, so the
 * generator's own fine texture survives wherever the change is zero, which is almost everywhere
 * away from channels.
 *
 * <p>Each of {@code steps} operator-split steps:
 * <ol>
 *   <li><b>Routing</b>: Priority-Flood + epsilon (Barnes, Lehman &amp; Mulla 2014) from the outlets
 *       (sea / fixed pixels and the window edge), ties broken by a hash of absolute position so the
 *       result does not depend on the window; D8 steepest descent on the filled surface; the flood
 *       order is the receivers-first stack (Braun &amp; Willett 2013).</li>
 *   <li><b>Discharge</b>: Q = sum of upstream runoff x pixel area (+ injected inflow), m^3/yr.</li>
 *   <li><b>Incision</b>: E = K F(Q^m S), n = 1, with Tadpole's smooth threshold
 *       F(x) = x - Xc (1 - exp(-x/Xc)) (Shobe, Tucker &amp; Barnhart 2017), solved implicitly
 *       receivers-first (Tadpole SolveZT: Newton from an upper bound on a convex monotone
 *       function), only where the drainage area exceeds Ac. Lakes do not erode; rivers entering a lake
 *       grade to its surface; never below the receiver (pit limiter); capped per pixel.</li>
 *   <li><b>Threshold slopes</b> (Landlab ThresholdEroder, Campforts et al. 2022): near lowered
 *       pixels, ground is cut back to the material's critical slope Sc by a priority sweep. Steep
 *       walls stay planar and steep instead of being rounded.</li>
 *   <li><b>Nonlinear hillslope creep</b> (Roering, Kirchner &amp; Dietrich 1999; Ganti et al. 2012
 *       series as in Landlab TaylorNonLinearDiffuser), conservative fluxes, tiny diffusivity, masked
 *       to soil-mantled ground near channels; channel pixels are sinks (Tadpole).</li>
 * </ol>
 * Afterwards the change fades to zero 12 px from any channel, is blurred on worked walls only by
 * {@code detailRestore} (equivalent to giving back the model's own high-frequency relief there) and
 * is clamped.
 *
 * <p>Deterministic: same inputs give bit-identical output; no shared state; thread-safe.
 */
public final class LandscapeEvolution {
    private LandscapeEvolution() {
    }

    /** Model parameters (defaults for 30 m pixels; see the class doc). */
    public static final class Params {
        public double dx = 30.0;
        public int steps = 3;
        /** Total nominal time (yr), split into {@code steps}. */
        public double time = 1000.0;
        /** Erodibility Kr (yr^-0.5 m^-0.5 for m = 0.5, n = 1). */
        public double kr = 1.5e-4;
        public double m = 0.5;
        /** Smooth-threshold scale of Q^m S (m^1.5 yr^-0.5). */
        public double omegaC = 32.0;
        /** Channel-head area threshold (pixels). */
        public int areaThreshold = 111;
        /** Hillslope diffusivity Kh (m^2/yr), scaled by {@code hillslopes}. */
        public double kh = 0.015;
        public double hillslopes = 1.0;
        /** Overall strength: scales K, the cap and the clamp. */
        public double strength = 1.0;
        /** Largest lowering at any pixel (m), times strength. */
        public double maxCut = 40.0;
        /** Final clamp on |delta| (m), times strength. */
        public double clamp = 60.0;
        /** Width (px) of the band near channels where the ground may change. */
        public int band = 12;
        /** Fraction of the model's high-frequency relief given back on worked walls. */
        public double detailRestore = 0.7;
        /** Seed for the position-hash tie-break. */
        public long seed = 0;
    }

    /** One window to evolve. Arrays are row-major {@code h x w}; nullable ones take defaults. */
    public static final class Input {
        public int w, h;
        /** Absolute pixel position of element 0 (row, column), used for the hash tie-break. */
        public long i0, j0;
        public float[] z;
        /** Effective runoff (m/yr) per pixel, or null for {@link #runoffConst}. */
        public float[] runoff;
        public float runoffConst = 0.3f;
        /** Extra water entering at a pixel (m^3/yr), or null. */
        public float[] inflow;
        /** Erodibility factor (1 = ordinary), or null. */
        public float[] kFactor;
        /** Critical slope (tan) for threshold slopes and creep, or null for 0.85. */
        public float[] sc;
        /** Rock hardness 0..1 (1 = bare rock, no creep), or null for 0. */
        public float[] hardness;
        /** Fixed base-level pixels (sea, ice caps), or null for {@code z <= 0}. */
        public boolean[] fixed;
    }

    /** Result: change in metres (negative = lowered) and diagnostics. */
    public static final class Result {
        public float[] delta;
        public float[] discharge;
        public int[] receiver;
        public float maxCut;
        public int channelPixels;
    }

    private static final int[] DI = {-1, -1, -1, 0, 0, 1, 1, 1};
    private static final int[] DJ = {-1, 0, 1, -1, 1, -1, 0, 1};
    private static final double SQ2 = Math.sqrt(2.0);

    public static Result evolve(Input in, Params p) {
        final int w = in.w, h = in.h, n = w * h;
        final float[] raw = in.z;
        final double[] z = new double[n];
        for (int k = 0; k < n; k++) z[k] = raw[k];
        final boolean[] fixed = new boolean[n];
        for (int k = 0; k < n; k++) fixed[k] = in.fixed != null ? in.fixed[k] : raw[k] <= 0f;
        final int[] hash = new int[n];
        for (int i = 0; i < h; i++)
            for (int j = 0; j < w; j++) hash[i * w + j] = mix(p.seed, in.i0 + i, in.j0 + j);

        final double dt = p.time / p.steps;
        final double str = p.strength;
        final double cutCap = p.maxCut * str;
        final double[] zf = new double[n];
        final int[] rec = new int[n];
        final int[] stack = new int[n];
        final double[] q = new double[n];
        final int[] area = new int[n];
        final double[] af = new double[n];
        final boolean[] lowered = new boolean[n];
        final double[] own = new double[n];
        for (int k = 0; k < n; k++) {
            double r = in.runoff != null ? in.runoff[k] : in.runoffConst;
            own[k] = Math.max(0, r) * p.dx * p.dx + (in.inflow != null ? in.inflow[k] : 0);
        }
        final Heap heap = new Heap(n);
        final boolean[] seen = new boolean[n];
        int ns = 0;
        for (int step = 0; step < p.steps; step++) {
            // 1. Priority-Flood + epsilon from outlets.
            java.util.Arrays.fill(seen, false);
            heap.clear();
            for (int k = 0; k < n; k++) {
                int i = k / w, j = k % w;
                if (fixed[k] || i == 0 || j == 0 || i == h - 1 || j == w - 1) {
                    zf[k] = z[k];
                    seen[k] = true;
                    heap.push(z[k], k, hash[k]);
                }
            }
            ns = 0;
            while (heap.size > 0) {
                int c = heap.pop();
                stack[ns++] = c;
                int ci = c / w, cj = c % w;
                for (int d = 0; d < 8; d++) {
                    int ii = ci + DI[d], jj = cj + DJ[d];
                    if (ii < 0 || jj < 0 || ii >= h || jj >= w) continue;
                    int nb = ii * w + jj;
                    if (seen[nb]) continue;
                    seen[nb] = true;
                    zf[nb] = Math.max(z[nb], zf[c] + 1e-3);
                    heap.push(zf[nb], nb, hash[nb]);
                }
            }
            // D8 steepest descent on the filled surface.
            for (int k = 0; k < n; k++) {
                int i = k / w, j = k % w;
                if (fixed[k] || i == 0 || j == 0 || i == h - 1 || j == w - 1) {
                    rec[k] = k;
                    continue;
                }
                double best = 0;
                int r = k;
                for (int d = 0; d < 8; d++) {
                    int nb = (i + DI[d]) * w + j + DJ[d];
                    double s = (zf[k] - zf[nb]) / ((DI[d] != 0 && DJ[d] != 0) ? SQ2 : 1.0);
                    if (s > best || (s == best && s > 0 && hash[nb] < hash[r])) {
                        best = s;
                        r = nb;
                    }
                }
                rec[k] = r;
            }
            // 2. Discharge and area, donors before receivers (reverse stack).
            // Multiple flow directions (Freeman 1991, exponent 1.1) as in Landlab's MFD router, so
            // planar slopes spread their water instead of forming parallel D8 channels.
            for (int k = 0; k < n; k++) {
                q[k] = own[k];
                af[k] = 1;
            }
            double[] wgt = new double[8];
            for (int s = ns - 1; s >= 0; s--) {
                int k = stack[s];
                if (rec[k] == k) continue;
                int i = k / w, j = k % w;
                double sum = 0;
                for (int d = 0; d < 8; d++) {
                    int nb = (i + DI[d]) * w + j + DJ[d];
                    double sl = (zf[k] - zf[nb]) / ((DI[d] != 0 && DJ[d] != 0) ? SQ2 : 1.0);
                    wgt[d] = sl > 0 ? Math.pow(sl, 1.1) * ((DI[d] != 0 && DJ[d] != 0) ? 0.5 * SQ2 : 0.5) : 0;
                    sum += wgt[d];
                }
                if (sum <= 0) {
                    q[rec[k]] += q[k];
                    af[rec[k]] += af[k];
                    continue;
                }
                for (int d = 0; d < 8; d++) {
                    if (wgt[d] <= 0) continue;
                    int nb = (i + DI[d]) * w + j + DJ[d];
                    double f = wgt[d] / sum;
                    q[nb] += f * q[k];
                    af[nb] += f * af[k];
                }
            }
            for (int k = 0; k < n; k++) area[k] = (int) Math.min(Integer.MAX_VALUE, af[k]);
            // 3. Implicit incision, receivers first.
            for (int s = 0; s < ns; s++) {
                int k = stack[s], r = rec[k];
                if (r == k || area[k] < p.areaThreshold) continue;
                if (zf[k] - z[k] > 0.05) continue; // lake bed: no erosion
                double zr = (zf[r] - z[r] > 0.05) ? zf[r] : z[r];
                double drop = z[k] - zr;
                if (drop <= 0) continue;
                int di = r / w - k / w, dj = r % w - k % w;
                double len = p.dx * ((di != 0 && dj != 0) ? SQ2 : 1.0);
                double kk = p.kr * str * (in.kFactor != null ? in.kFactor[k] : 1.0);
                double a = Math.pow(q[k], p.m) / len;
                double x = solveX(a, dt * kk, p.omegaC, drop);
                double zn = zr + x / a;
                zn = Math.max(zn, raw[k] - cutCap);
                if (zn < z[k]) {
                    if (raw[k] - zn > 0.5) lowered[k] = true;
                    z[k] = zn;
                }
            }
            // 4. Threshold slopes near lowered pixels.
            thresholdSlopes(z, w, h, in.sc, lowered, p, raw, cutCap, hash, heap);
            // 5. Nonlinear creep, masked; channel pixels are sinks.
            if (p.hillslopes > 0 && p.kh > 0) creep(z, w, h, in, area, lowered, p, dt);
        }
        // Fade with distance to channel pixels, detail restore on walls, clamp.
        float[] dist = chamfer(area, p.areaThreshold, w, h);
        double[] delta = new double[n];
        for (int k = 0; k < n; k++) {
            double f = 1.0 - smooth(3.0, p.band, dist[k]);
            delta[k] = fixed[k] ? 0 : (z[k] - raw[k]) * f;
        }
        if (p.detailRestore > 0) {
            double[] g = gauss(delta, w, h, 1.5);
            for (int k = 0; k < n; k++) {
                boolean floor = area[k] >= p.areaThreshold && delta[k] < -1;
                double beta = floor ? 0 : p.detailRestore;
                delta[k] = (1 - beta) * delta[k] + beta * g[k];
            }
        }
        Result res = new Result();
        res.delta = new float[n];
        res.discharge = new float[n];
        res.receiver = rec;
        double cl = p.clamp * str;
        for (int k = 0; k < n; k++) {
            double d = Math.max(-cl, Math.min(cl, delta[k]));
            if (fixed[k]) d = 0;
            res.delta[k] = (float) d;
            res.discharge[k] = (float) q[k];
            res.maxCut = Math.max(res.maxCut, (float) -d);
            if (area[k] >= p.areaThreshold) res.channelPixels++;
        }
        return res;
    }

    /**
     * Solves x/a + c F(x) = drop for x &gt;= 0 (Tadpole SolveZT), F the smooth threshold with scale
     * xc (identity when xc &lt;= 0). g is increasing and convex, so Newton from the upper bound
     * x0 = a drop converges monotonically.
     */
    static double solveX(double a, double c, double xc, double drop) {
        if (xc <= 0) return drop / (1.0 / a + c);
        double x = a * drop;
        for (int it = 0; it < 30; it++) {
            double e = Math.exp(-x / xc);
            double g = x / a + c * (x - xc * (1 - e)) - drop;
            double gp = 1.0 / a + c * (1 - e);
            double nx = x - g / gp;
            if (nx < 0) nx = 0;
            if (Math.abs(nx - x) < 1e-9 * (1 + x)) return nx;
            x = nx;
        }
        return x;
    }

    private static void thresholdSlopes(double[] z, int w, int h, float[] sc, boolean[] lowered,
                                        Params p, float[] raw, double cutCap, int[] hash, Heap heap) {
        int n = w * h;
        int[] dist = new int[n];
        java.util.Arrays.fill(dist, Integer.MAX_VALUE);
        heap.clear();
        for (int k = 0; k < n; k++)
            if (lowered[k]) {
                dist[k] = 0;
                heap.push(z[k], k, hash[k]);
            }
        while (heap.size > 0) {
            int c = heap.pop();
            int ci = c / w, cj = c % w;
            if (dist[c] >= p.band) continue;
            for (int d = 0; d < 8; d++) {
                int ii = ci + DI[d], jj = cj + DJ[d];
                if (ii < 0 || jj < 0 || ii >= h || jj >= w) continue;
                int nb = ii * w + jj;
                double len = p.dx * ((DI[d] != 0 && DJ[d] != 0) ? SQ2 : 1.0);
                double s = sc != null ? sc[nb] : 0.85;
                // Only the steepening the incision created is cut back to Sc: the model's own cliffs keep
                // their drop, and no wall pixel is cut deeper than the incision next to it.
                double lim = z[c] + Math.max(s * len, raw[nb] - raw[c]);
                lim = Math.max(lim, raw[nb] - Math.min(cutCap, raw[c] - z[c]));
                if (z[nb] > lim + 1e-6) {
                    z[nb] = lim;
                    if (dist[nb] > dist[c] + 1) {
                        dist[nb] = dist[c] + 1;
                    }
                    heap.push(z[nb], nb, hash[nb]);
                }
            }
        }
    }

    private static void creep(double[] z, int w, int h, Input in, int[] area, boolean[] lowered,
                              Params p, double dt) {
        int n = w * h;
        // Band mask: within p.band px (chamfer) of a lowered pixel.
        float[] dl = chamferMask(lowered, w, h);
        double kh = p.kh * p.hillslopes;
        double dx2 = p.dx * p.dx;
        double maxD = 3 * kh;
        int sub = (int) Math.ceil(dt * maxD / (0.2 * dx2));
        sub = Math.max(1, sub);
        double ddt = dt / sub;
        double[] dz = new double[n];
        for (int it = 0; it < sub; it++) {
            java.util.Arrays.fill(dz, 0);
            for (int i = 0; i < h; i++)
                for (int j = 0; j < w; j++) {
                    int k = i * w + j;
                    if (dl[k] > p.band) continue;
                    // Fluxes to the right and down neighbours (each pair once).
                    for (int d = 0; d < 2; d++) {
                        int ii = i + (d == 1 ? 1 : 0), jj = j + (d == 0 ? 1 : 0);
                        if (ii >= h || jj >= w) continue;
                        int nb = ii * w + jj;
                        if (dl[nb] > p.band) continue;
                        double s = (z[k] - z[nb]) / p.dx;
                        double sc = in.sc != null ? 0.5 * (in.sc[k] + in.sc[nb]) : 0.85;
                        double r = Math.min(1.0, (s * s) / (sc * sc));
                        double soil = soilMask(in, k, s, sc) * soilMask(in, nb, s, sc);
                        // q = D(S) S (m^2/yr); dz = q dt / dx.
                        double ch = kh * (1 + r + r * r) * s * soil * ddt / p.dx;
                        boolean kc = area[k] >= p.areaThreshold, nc = area[nb] >= p.areaThreshold;
                        if (!kc) dz[k] -= ch;
                        if (!nc) dz[nb] += ch;
                    }
                }
            for (int k = 0; k < n; k++) z[k] += dz[k];
        }
    }

    private static double soilMask(Input in, int k, double s, double sc) {
        double hard = in.hardness != null ? in.hardness[k] : 0;
        return smooth(sc, 0.6 * sc, Math.abs(s)) * (1 - hard);
    }

    /** Chamfer distance (px) to pixels with area &gt;= threshold. */
    private static float[] chamfer(int[] area, int thr, int w, int h) {
        boolean[] m = new boolean[w * h];
        for (int k = 0; k < m.length; k++) m[k] = area[k] >= thr;
        return chamferMask(m, w, h);
    }

    private static float[] chamferMask(boolean[] m, int w, int h) {
        float[] d = new float[w * h];
        final float inf = 1e9f, a = 1f, b = (float) SQ2;
        for (int k = 0; k < d.length; k++) d[k] = m[k] ? 0 : inf;
        for (int i = 0; i < h; i++)
            for (int j = 0; j < w; j++) {
                int k = i * w + j;
                float v = d[k];
                if (j > 0) v = Math.min(v, d[k - 1] + a);
                if (i > 0) {
                    v = Math.min(v, d[k - w] + a);
                    if (j > 0) v = Math.min(v, d[k - w - 1] + b);
                    if (j < w - 1) v = Math.min(v, d[k - w + 1] + b);
                }
                d[k] = v;
            }
        for (int i = h - 1; i >= 0; i--)
            for (int j = w - 1; j >= 0; j--) {
                int k = i * w + j;
                float v = d[k];
                if (j < w - 1) v = Math.min(v, d[k + 1] + a);
                if (i < h - 1) {
                    v = Math.min(v, d[k + w] + a);
                    if (j < w - 1) v = Math.min(v, d[k + w + 1] + b);
                    if (j > 0) v = Math.min(v, d[k + w - 1] + b);
                }
                d[k] = v;
            }
        return d;
    }

    private static double[] gauss(double[] f, int w, int h, double sigma) {
        int r = (int) Math.ceil(3 * sigma);
        double[] ker = new double[2 * r + 1];
        double sum = 0;
        for (int t = -r; t <= r; t++) sum += ker[t + r] = Math.exp(-t * t / (2 * sigma * sigma));
        for (int t = 0; t < ker.length; t++) ker[t] /= sum;
        double[] tmp = new double[f.length], out = new double[f.length];
        for (int i = 0; i < h; i++)
            for (int j = 0; j < w; j++) {
                double s = 0;
                for (int t = -r; t <= r; t++) s += ker[t + r] * f[i * w + Math.max(0, Math.min(w - 1, j + t))];
                tmp[i * w + j] = s;
            }
        for (int i = 0; i < h; i++)
            for (int j = 0; j < w; j++) {
                double s = 0;
                for (int t = -r; t <= r; t++) s += ker[t + r] * tmp[Math.max(0, Math.min(h - 1, i + t)) * w + j];
                out[i * w + j] = s;
            }
        return out;
    }

    /** 0 at e0, 1 at e1 (either order), smoothstep between. */
    static double smooth(double e0, double e1, double x) {
        double t = (x - e0) / (e1 - e0);
        t = Math.max(0, Math.min(1, t));
        return t * t * (3 - 2 * t);
    }

    static int mix(long seed, long i, long j) {
        long x = seed ^ (i * 0x9E3779B97F4A7C15L) ^ (j * 0xC2B2AE3D27D4EB4FL);
        x ^= x >>> 33;
        x *= 0xFF51AFD7ED558CCDL;
        x ^= x >>> 33;
        return (int) x;
    }

    /** Binary min-heap on (key, hash) with int payloads. */
    private static final class Heap {
        double[] key;
        int[] id, hs;
        int size;

        Heap(int cap) {
            key = new double[Math.max(16, cap)];
            id = new int[key.length];
            hs = new int[key.length];
        }

        void clear() {
            size = 0;
        }

        private boolean less(int a, int b) {
            return key[a] < key[b] || (key[a] == key[b] && hs[a] < hs[b]);
        }

        private void swap(int a, int b) {
            double k = key[a]; key[a] = key[b]; key[b] = k;
            int t = id[a]; id[a] = id[b]; id[b] = t;
            t = hs[a]; hs[a] = hs[b]; hs[b] = t;
        }

        void push(double k, int v, int h) {
            if (size == key.length) {
                int nc = size * 2;
                key = java.util.Arrays.copyOf(key, nc);
                id = java.util.Arrays.copyOf(id, nc);
                hs = java.util.Arrays.copyOf(hs, nc);
            }
            int c = size++;
            key[c] = k; id[c] = v; hs[c] = h;
            while (c > 0) {
                int pa = (c - 1) >> 1;
                if (!less(c, pa)) break;
                swap(c, pa);
                c = pa;
            }
        }

        int pop() {
            int top = id[0];
            size--;
            if (size > 0) {
                key[0] = key[size]; id[0] = id[size]; hs[0] = hs[size];
                int c = 0;
                while (true) {
                    int l = 2 * c + 1, r = l + 1, m = c;
                    if (l < size && less(l, m)) m = l;
                    if (r < size && less(r, m)) m = r;
                    if (m == c) break;
                    swap(c, m);
                    c = m;
                }
            }
            return top;
        }
    }
}
