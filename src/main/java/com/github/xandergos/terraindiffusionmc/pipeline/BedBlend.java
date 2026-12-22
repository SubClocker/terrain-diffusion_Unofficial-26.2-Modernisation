package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;
import com.github.xandergos.terraindiffusionmc.hydro.RiverRouter;

/**
 * The bed of a channel put together from every stretch of river near a column rather than from
 * the nearest point of the centre line alone.
 *
 * <p>The models of {@link Riverbed} give the bed as a function of the place along the centre line
 * and the distance across it. Taken at the nearest point only, that jumps where the nearest point
 * does: along the line half way between the two limbs of a bend, and between two rivers where
 * they meet, one profile ended against another in a straight step. Here each stretch of centre line
 * adds the bed it would give, weighted by a Gaussian of its distance (sigma {@link #SIGMA} half
 * widths) integrated along the stretch,
 * {@code z(p) = sum_k z_k(n, s) W_k / sum_k W_k},
 * {@code W_k = exp(-n^2 / 2 sigma^2) (Phi((L - s) / sigma) - Phi(-s / sigma))},
 * with {@code (s, n)} the column's place along and across the stretch's own line. On a straight
 * channel every stretch gives the same profile and the sum is that profile, a little smoothed along the river;
 * where two limbs or two rivers lie near one another it passes smoothly from one to the
 * other. (The same distance-weighted interpolation in channel coordinates that bathymetry is
 * gridded with, Merwade et al. 2006.) It depends on the column alone, so tiles join.
 */
final class BedBlend {
    private static final float RES = WorldPipelineModelConfig.nativeResolution();
    /** Spread of a stretch's weight across and along, in half widths. */
    static final float SIGMA = 0.42f;
    /** Half width (blocks) from which beds are blended; narrower channels are a block or two deep all over. */
    static final float MIN_BLOCKS = 2f;
    /** The normal distribution function at -4 .. 4 in steps of 1/32. */
    private static final float[] PHI = new float[257];
    /** {@code exp(-x)} at 0 .. 8 in steps of 1/64. */
    private static final float[] EXP = new float[514];

    static {
        double sum = 0;
        for (int k = 0; k <= 256; k++) {
            double x = -4 + k / 32.0;
            PHI[k] = (float) sum;
            for (int q = 0; q < 8; q++) sum += Math.exp(-0.5 * Math.pow(x + (q + 0.5) / 256, 2)) / 256 / Math.sqrt(2 * Math.PI);
        }
        for (int k = 0; k <= 256; k++) PHI[k] /= PHI[256];
        for (int k = 0; k < EXP.length; k++) EXP[k] = (float) Math.exp(-k / 64.0);
    }

    /** Weight, and weighted depth (m), pool (1) to riffle (-1), place up the point bar (0..1) and log2 of the D50 (m). */
    final float[] w, depth, pool, bar, grain;

    BedBlend(int size) {
        w = new float[size];
        depth = new float[size];
        pool = new float[size];
        bar = new float[size];
        grain = new float[size];
    }

    private static float phi(float x) {
        float t = (Math.max(-4f, Math.min(4f, x)) + 4f) * 32f;
        int k = Math.min(255, (int) t);
        return PHI[k] + (t - k) * (PHI[k + 1] - PHI[k]);
    }

    private static float exp(float x) {
        if (x >= 8f) return 0f;
        float t = x * 64f;
        int k = (int) t;
        return EXP[k] + (t - k) * (EXP[k + 1] - EXP[k]);
    }

    /**
     * Adds a reach of cell (ci, cj) to the columns of that cell in the window (H x W blocks from
     * i0, j0) that it lies near.
     */
    void add(RiverRouter.Reach r, Riverbed.Profile pr, int ci, int cj, int i0, int j0, int H, int W, int scale) {
        float bm = RES / scale;
        int cr0 = Math.max(0, ci * HydroNetwork.CELL * scale - i0), cr1 = Math.min(H, (ci + 1) * HydroNetwork.CELL * scale - i0);
        int cc0 = Math.max(0, cj * HydroNetwork.CELL * scale - j0), cc1 = Math.min(W, (cj + 1) * HydroNetwork.CELL * scale - j0);
        int n = r.n;
        // per vertex: the transverse slope, the centre-line depth and what varies along the river
        float[] st = null, hc = null, h = null, env = null, wpr = null, free0 = null, lg = null, out = new float[2];
        for (int k = 0; k + 1 < n; k++) {
            float hwA = r.halfWidth[k], hwB = r.halfWidth[k + 1], hwM = Math.max(hwA, hwB);
            if (hwM < MIN_BLOCKS * bm) continue;
            float ai = r.i[k], aj = r.j[k], di = r.i[k + 1] - ai, dj = r.j[k + 1] - aj;
            // (its own channel, as far as the weight counts)
            float reach = 1.25f * hwM / RES;
            int r0 = Math.max(cr0, (int) Math.floor((Math.min(ai, ai + di) - reach) * scale) - i0);
            int r1 = Math.min(cr1, (int) Math.ceil((Math.max(ai, ai + di) + reach) * scale) - i0 + 1);
            int c0 = Math.max(cc0, (int) Math.floor((Math.min(aj, aj + dj) - reach) * scale) - j0);
            int c1 = Math.min(cc1, (int) Math.ceil((Math.max(aj, aj + dj) + reach) * scale) - j0 + 1);
            if (r0 >= r1 || c0 >= c1) continue;
            float len = (float) Math.hypot(di, dj);
            if (len < 1e-6f) continue;
            if (st == null) {
                st = new float[n];
                hc = new float[n];
                h = new float[n];
                env = new float[n];
                wpr = new float[n];
                free0 = new float[n];
                lg = new float[n];
                float an = 0f;
                for (int v = 0; v < n; v++) {
                    float hw = Math.max(r.halfWidth[v], 0.5f * bm);
                    h[v] = Math.max(r.depth[v], 1.05f * bm);
                    float s = Riverbed.scourFactor(hw, h[v]) * h[v] * pr.cLag[v] * Riverbed.XI;
                    st[v] = Math.max(-3f * h[v] / hw, Math.min(3f * h[v] / hw, s));
                    Riverbed.beckDepth(0f, hw, h[v], st[v], out);
                    hc[v] = out[0];
                    env[v] = RiverRouter.smoothstepPublic(clamp01(pr.bendEnv[v] / 0.15f));
                    wpr[v] = pr.still ? 0f : Riverbed.RP_AMP * Riverbed.poolRiffle(pr.slope[v]) * r.detail[v];
                    if (v > 0) an += Math.max(0f, r.along[v] - r.along[v - 1]) / Math.max(0.5f * (r.halfWidth[v] + r.halfWidth[v - 1]), 7.5f * bm);
                    // (free pools and riffles, many widths long: straight from vertex to vertex)
                    free0[v] = pr.still ? 0f : (float) Math.cos(2.0 * Math.PI * an / pr.freeWave);
                    lg[v] = (float) (Math.log(pr.d50[v]) / Math.log(2));
                }
            }
            float ui = di / len, uj = dj / len, segM = len * RES;
            float psiA = Math.max(-1f, Math.min(1f, Math.abs(pr.cLag[k]) * 2f * hwA / 0.125f - 1f));
            float psiB = Math.max(-1f, Math.min(1f, Math.abs(pr.cLag[k + 1]) * 2f * hwB / 0.125f - 1f));
            boolean free = !pr.still && 0.5f * (pr.d50[k] + pr.d50[k + 1]) >= Riverbed.GRAVEL_MIN;
            float wide = 3f * SIGMA * hwM / RES;
            for (int y = r0; y < r1; y++) {
                float pi = (i0 + y + 0.5f) / scale - ai;
                RiverCarver.strip(pi, ui, uj, -wide, len + wide, wide, out);
                if (!(out[0] <= out[1])) continue;
                int xa = Math.max(c0, (int) Math.floor((aj + out[0]) * scale) - 1 - j0);
                int xb = Math.min(c1, (int) Math.ceil((aj + out[1]) * scale) + 1 - j0);
                for (int x = xa; x < xb; x++) {
                    float pj = (j0 + x + 0.5f) / scale - aj;
                    float s = (pi * ui + pj * uj) * RES, q = (pi * uj - pj * ui) * RES;   // along, across (signed as Near.n)
                    float t = Math.max(0f, Math.min(1f, s / segM));
                    float hw = hwA + t * (hwB - hwA), sig = SIGMA * hw;
                    float e = 0.5f * q * q / (sig * sig);
                    if (e >= 4.5f || s < -3f * sig || s > segM + 3f * sig) continue;
                    float wt = exp(e) * (phi((segM - s) / sig) - phi(-s / sig));
                    if (wt < 1e-5f) continue;
                    float a = Math.max(-hw, Math.min(hw, q)) * (st[k] + t * (st[k + 1] - st[k]));
                    float hh = h[k] + t * (h[k + 1] - h[k]), z = hc[k] + t * (hc[k + 1] - hc[k]), b = 0f;
                    if (a >= 0f) {
                        z += a;
                    } else {
                        float f = exp(-a / hh);
                        b = 1f - f;
                        z *= f;
                    }
                    float wb = env[k] + t * (env[k + 1] - env[k]);
                    float psi = wb * (psiA + t * (psiB - psiA));
                    if (free && wb < 1f) psi += (1f - wb) * (free0[k] + t * (free0[k + 1] - free0[k]));
                    float amp = wpr[k] + t * (wpr[k + 1] - wpr[k]);
                    int p = y * W + x;
                    w[p] += wt;
                    depth[p] += wt * z * (1f + amp * psi);
                    pool[p] += wt * psi * amp / Riverbed.RP_AMP;
                    // (how much of a bar: only where the bed slopes across enough to build one)
                    bar[p] += wt * b * clamp01((-a / hh * hw / Math.max(1f, Math.abs(q)) - 0.15f) / 0.3f);
                    grain[p] += wt * (lg[k] + t * (lg[k + 1] - lg[k]));
                }
            }
        }
    }

    private static float clamp01(float x) {
        return Math.max(0f, Math.min(1f, x));
    }
}
