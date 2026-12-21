package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.infinitetensor.FloatTensor;
import com.github.xandergos.terraindiffusionmc.world.WorldGlacial;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Glacial landforms of the last glaciation (LGM) on the model's 30 m ground: valleys that held
 * glaciers are re-cut from V to U (flat floor, steep walls, the floor lowered by the glacial
 * deepening, so tributaries hang above the main trough), and steep glaciated coasts get fjords:
 * the troughs of the outlet glaciers go below sea level near the coast, with a sill at the mouth.
 *
 * <p>Model (all lengths in metres, 30 m native pixels):
 * <ul>
 *   <li>Where the ice was: LGM equilibrium-line altitude from today's climate (cooling 6.5 C,
 *   precipitation x0.7, summer temperature at the ELA from Ohmura et al. 1992, summer = annual +
 *   1.35 SD); valley glaciers reach down to the toe given by a toe-to-headwall altitude ratio of
 *   0.45; lowland ice sheets where the sea-level temperature is below 4-8 C.</li>
 *   <li>Trough axes: thalwegs of the 600 m parabolic closing (fill > 15 m), kept only where the
 *   1.5 km closing says the valley is deep (ice thickness H = fill, > 100 m) and the axis runs on
 *   for > 2.4 km: the hierarchy that keeps gullies from becoming troughs. Near a glaciated coast
 *   the thalwegs get the ice of the hinterland (outlet glaciers), which is what lets fjords form
 *   on a straight coast.</li>
 *   <li>Cross-section: E = F - D + (H + D) p(d / W), p flat over the inner 40 % and a power 2.5
 *   beyond, W = 1.7 H, D = 0.45 H inland and up to 1.0 H near the coast (0.4 of it at the mouth: the sill); the ground is cut to E
 *   (never raised) and the model's small relief is kept on the walls, 20 % of it on the floor.</li>
 *   <li>Today's glaciers are left as they are (the cut fades out over 1 km into present ice).</li>
 * </ul>
 *
 * <p>Pure function of position: the delta is computed per 256 px block from the raw ground of the
 * block and a 160 px margin, larger than every operator's reach, so neighbouring blocks, tiles,
 * river cells and the explorer all see the same ground. Blocks that cannot hold ice (warm and low
 * by the coarse model alone) are skipped without decoding anything; the same test is part of the
 * per-pixel weight, so skipping changes nothing.
 */
final class GlacialSculpt {
    static final int B = 256, MG = 160, N = B + 2 * MG;
    private static final float RES = 30f;

    private record Key(long seed, int continents, int version, boolean deposits, int bi, int bj) {
    }

    /**
     * One block's result: the elevation delta (B*B, or null for none) and, where there was ice at
     * the last glacial maximum, the deposit fields of {@link GlacialDeposits} (B*B bytes each, or
     * null): former ice extent, hummocky-moraine and kettle weights (0..255 for 0..1) and the
     * direction the ice flowed (256 steps from +j towards +i).
     */
    record Blk(float[] d, byte[] ice, byte[] hum, byte[] ket, byte[] ang) {
    }

    static final Blk NONE = new Blk(null, null, null, null, null);
    private static final int CACHE_BLOCKS = 48;
    private static final Map<Key, Blk> CACHE = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Key, Blk> e) {
            return size() > CACHE_BLOCKS;
        }
    };

    private GlacialSculpt() {
    }

    /** Adds the glacial delta to {@code flat}, the raw elevation of native rows i1..i2, columns j1..j2. */
    static float[] apply(WorldPipeline p, int i1, int j1, int i2, int j2, float[] flat) {
        int W = j2 - j1;
        for (int bi = Math.floorDiv(i1, B); bi <= Math.floorDiv(i2 - 1, B); bi++)
            for (int bj = Math.floorDiv(j1, B); bj <= Math.floorDiv(j2 - 1, B); bj++) {
                float[] d = block(p, bi, bj).d;
                if (d == null) continue;
                int r0 = Math.max(i1, bi * B), r1 = Math.min(i2, bi * B + B);
                int c0 = Math.max(j1, bj * B), c1 = Math.min(j2, bj * B + B);
                for (int r = r0; r < r1; r++) {
                    int src = (r - bi * B) * B - bj * B, dst = (r - i1) * W - j1;
                    for (int c = c0; c < c1; c++) flat[dst + c] += d[src + c];
                }
            }
        return flat;
    }

    static void clear() {
        synchronized (CACHE) {
            CACHE.clear();
        }
    }

    /**
     * The deposit fields of native rows i1..i2, columns j1..j2 as (5, H, W) floats: former ice
     * extent, hummocky moraine, kettles (0..1) and the unit ice-flow vector along j and along i;
     * null when the window had no ice.
     */
    static float[] fields(WorldPipeline p, int i1, int j1, int i2, int j2) {
        if (!GlacialDeposits.on()) return null;
        int H = i2 - i1, W = j2 - j1, hw = H * W;
        float[] out = null;
        for (int bi = Math.floorDiv(i1, B); bi <= Math.floorDiv(i2 - 1, B); bi++)
            for (int bj = Math.floorDiv(j1, B); bj <= Math.floorDiv(j2 - 1, B); bj++) {
                Blk b = block(p, bi, bj);
                if (b.ice == null) continue;
                if (out == null) out = new float[5 * hw];
                int r0 = Math.max(i1, bi * B), r1 = Math.min(i2, bi * B + B);
                int c0 = Math.max(j1, bj * B), c1 = Math.min(j2, bj * B + B);
                for (int r = r0; r < r1; r++)
                    for (int c = c0; c < c1; c++) {
                        int s = (r - bi * B) * B + c - bj * B, o = (r - i1) * W + c - j1;
                        float ice = (b.ice[s] & 255) / 255f;
                        out[o] = ice;
                        out[hw + o] = (b.hum[s] & 255) / 255f;
                        out[2 * hw + o] = (b.ket[s] & 255) / 255f;
                        if (ice > 0f) {
                            double a = (b.ang[s] & 255) * (Math.PI / 128.0);
                            out[3 * hw + o] = (float) Math.cos(a);
                            out[4 * hw + o] = (float) Math.sin(a);
                        }
                    }
            }
        return out;
    }

    private static Blk block(WorldPipeline p, int bi, int bj) {
        boolean dep = GlacialDeposits.on();
        Key k = new Key(p.glacialSeed(), p.glacialContinents(), WorldGlacial.version(), dep, bi, bj);
        synchronized (CACHE) {
            Blk d = CACHE.get(k);
            if (d != null) return d;
        }
        Blk d = compute(p, bi, bj, dep);
        synchronized (CACHE) {
            CACHE.put(k, d);
        }
        return d;
    }

    // ------------------------------------------------------------------------------------------

    static float sstep(float e0, float e1, float x) {
        float t = (x - e0) / (e1 - e0);
        t = t < 0 ? 0 : t > 1 ? 1 : t;
        return t * t * (3 - 2 * t);
    }

    private static float smin(float a, float b, float k) {
        float h = 0.5f + 0.5f * (b - a) / k;
        h = h < 0 ? 0 : h > 1 ? 1 : h;
        return b * (1 - h) + a * h - k * h * (1 - h);
    }

    /** The whole block (delta B*B and deposit fields), or NONE when the block is not touched. */
    static Blk compute(WorldPipeline p, int bi, int bj, boolean deposits) {
        final int n = N, nn = n * n;
        int wi0 = bi * B - MG, wj0 = bj * B - MG;
        float[] clim = p.getClimateBase(wi0, wj0, wi0 + n, wj0 + n);
        // coarse ground bound: valley glaciers need ground above the ELA; the coarse model's
        // highest cell around a place (+2.5 km for the peaks the diffusion adds) bounds it
        float[] cmean = deposits ? new float[n * n] : null;
        float[] cmax = coarseMaxField(p, wi0, wj0, n, cmean);
        if (!mayHoldIce(clim, cmax, nn)) return NONE;
        float[] z = p.computeElevRaw(wi0, wj0, wi0 + n, wj0 + n);
        return core(z, clim, cmax, cmean, n, wi0, wj0, p.glacialSeed(), deposits);
    }

    /** False when no pixel of the window can be glaciated (by climate and coarse ground alone). */
    static boolean mayHoldIce(float[] clim, float[] cmax, int nn) {
        for (int x = 0; x < nn; x++) {
            float t0 = clim[x], s = Math.max(0f, clim[nn + x] / 100f), pr = clim[2 * nn + x], be = clim[4 * nn + x];
            if (sstep(8f, 4f, t0) > 0f) return true;
            if (sstep(-300f, 0f, cmax[x] + 2500f - ela(t0, s, pr, be)) > 0f) return true;
        }
        return false;
    }

    /** LGM equilibrium-line altitude (m) from the sea-level temperature, its SD, precipitation and lapse. */
    static float ela(float t0, float s, float pr, float be) {
        float pl = 0.7f * pr;
        float ts = (float) ((-296.0 + Math.sqrt(Math.max(296.0 * 296.0 - 36.0 * (645.0 - pl), 0.0))) / 18.0);
        float lap = Math.max(-be, 0.003f);
        return (t0 - 6.5f - (ts - 1.35f * s)) / lap;
    }

    /**
     * Read-only hook for the soils ({@link TopoIndices}): where the reconstructed LGM ice lay over an
     * n x n window from native (wi0, wj0) (multiples of 4, n too, so the 120 m grid is the one
     * {@link #core} uses), as {@code [ice weight gi of core, 0..1 | distance to present ice (m)]};
     * null where no pixel can hold ice. Changes nothing.
     */
    static float[] iceCover(WorldPipeline p, int wi0, int wj0, int n) {
        final int nn = n * n;
        float[] clim = p.getClimateBase(wi0, wj0, wi0 + n, wj0 + n);
        float[] cmax = coarseMaxField(p, wi0, wj0, n, null);
        if (!mayHoldIce(clim, cmax, nn)) return null;
        float[] z = p.computeElevRaw(wi0, wj0, wi0 + n, wj0 + n);
        float[] zc = new float[nn];
        for (int x = 0; x < nn; x++) zc[x] = Math.max(z[x], 0f);
        float[] zs = gauss(zc, n, 1.5f);
        float[] head = decimatedMax(zs, n, 10);
        float[] out = new float[2 * nn];
        boolean[] pres = new boolean[nn];
        boolean anyIce = false;
        for (int x = 0; x < nn; x++) {
            float t0 = clim[x], s = Math.max(0f, clim[nn + x] / 100f), pr = clim[2 * nn + x], be = clim[4 * nn + x];
            float e = ela(t0, s, pr, be);
            float toe = (e - 0.45f * head[x]) / 0.55f;
            float g = sstep(toe - 150f, toe + 150f, zs[x]) * sstep(0f, 300f, head[x] - e) * sstep(-300f, 0f, cmax[x] + 2500f - e);
            out[x] = Math.max(g, sstep(8f, 4f, t0));
            pres[x] = t0 + be * zc[x] + 1.414f * s < -0.5f;
            anyIce |= pres[x];
        }
        if (anyIce) System.arraycopy(edt(pres, n), 0, out, nn, nn);
        else java.util.Arrays.fill(out, nn, 2 * nn, 1e6f);
        return out;
    }

    /**
     * The delta of the inner B x B of an n x n window (raw ground z, climate base, coarse bound) at
     * native (wi0, wj0), with the deposits when {@code deposits}.
     */
    static Blk core(float[] z, float[] clim, float[] cmax, float[] cmean, int n, int wi0, int wj0, long seed,
                    boolean deposits) {
        final int nn = n * n;
        float[] ela = new float[nn], tb = new float[nn], sd = new float[nn], beta = new float[nn], q = new float[nn];
        for (int x = 0; x < nn; x++) {
            float t0 = clim[x], s = Math.max(0f, clim[nn + x] / 100f), pr = clim[2 * nn + x], be = clim[4 * nn + x];
            float e = ela(t0, s, pr, be);
            ela[x] = e; tb[x] = t0; sd[x] = s; beta[x] = be;
            q[x] = sstep(-300f, 0f, cmax[x] + 2500f - e);
        }
        float[] zc = new float[nn];
        for (int x = 0; x < nn; x++) zc[x] = Math.max(z[x], 0f);
        float[] zs = gauss(zc, n, 1.5f);
        // highest ground within ~1.2 km (on a 120 m grid aligned to absolute coordinates)
        float[] head = decimatedMax(zs, n, 10);
        float[] hinter = decimatedMax(zs, n, 15);
        // present ice (warmest month below -0.5 C) and the distance into it
        boolean[] pres = new boolean[nn];
        boolean anyIce = false;
        for (int x = 0; x < nn; x++) {
            float t = tb[x] + beta[x] * zc[x];
            pres[x] = t + 1.414f * sd[x] < -0.5f;
            anyIce |= pres[x];
        }
        float[] din = anyIce ? edt(pres, n) : null;
        float[] gi = new float[nn], gv = deposits ? new float[nn] : null;
        boolean anyG = false;
        for (int x = 0; x < nn; x++) {
            float toe = (ela[x] - 0.45f * head[x]) / 0.55f;
            float g = sstep(toe - 150f, toe + 150f, zs[x]) * sstep(0f, 300f, head[x] - ela[x]) * q[x];
            float v = Math.max(g, sstep(8f, 4f, tb[x]));
            gi[x] = v;
            if (gv != null) gv[x] = g;
            if (v > 0f) anyG = true;
        }
        if (!anyG) return NONE;

        float[] cs = closing(zs, n, 600f, 25);
        float[] cb = closing(zs, n, 1500f, 25);
        float[] f = new float[nn], fbr = new float[nn];
        for (int x = 0; x < nn; x++) {
            f[x] = cs[x] - zs[x];
            fbr[x] = cb[x] - zs[x];
        }
        float[] fb = gauss(fbr, n, 2f);
        boolean[] axis = new boolean[nn];
        int[][] dirs = {{0, 1}, {1, 0}, {1, 1}, {1, -1}};
        for (int i = 2; i < n - 2; i++)
            for (int j = 2; j < n - 2; j++) {
                int x = i * n + j;
                float v = f[x];
                if (v <= 15f || z[x] <= 0f) continue;
                boolean r = false;
                for (int[] dd : dirs) {
                    int o1 = dd[0] * n + dd[1];
                    if (v >= f[x + o1] && v >= f[x - o1] && v >= f[x + 2 * o1] && v >= f[x - 2 * o1]) {
                        r = true;
                        break;
                    }
                }
                axis[x] = r;
            }
        float[] dsea = edtOutside(z, n);
        float[] h = new float[nn], am = new float[nn];
        for (int x = 0; x < nn; x++) {
            if (!axis[x]) continue;
            float hv = gi[x] * Math.min(fb[x], 1200f);
            // fjords: an outlet glacier near a glaciated coast is as thick as its hinterland allows
            if (f[x] > 25f) hv = Math.max(hv, gi[x] * Math.min(0.45f * hinter[x], 1000f) * sstep(2700f, 900f, dsea[x]));
            h[x] = hv;
            am[x] = 1f;
        }
        // ice thickness smoothed along the axes
        float[] hn = gauss(h, n, 6f), an = gauss(am, n, 6f);
        boolean[] st = new boolean[nn];
        for (int x = 0; x < nn; x++) {
            h[x] = axis[x] ? hn[x] / Math.max(an[x], 1e-6f) : 0f;
            st[x] = axis[x] && h[x] > 100f;
        }
        dropShort(st, n, 80, 50);   // axes of >= 80 px spanning >= 50 px (a cut-off one keeps >= 92: seam-free)
        float[] s1 = new float[nn], fz = new float[nn], fh = new float[nn], fd = new float[nn];
        float[] cutw = new float[nn];
        boolean anySt = false;
        for (int x = 0; x < nn; x++) {
            if (!st[x]) continue;
            anySt = true;
            float hv = h[x];
            // deepening: 0.45 H inland, up to 1.0 H for outlet glaciers at the coast (fjord basins),
            // 0.4 of that at the mouth itself (the sill)
            float kd = 0.45f + 0.55f * sstep(2700f, 900f, dsea[x]);
            float dv = kd * hv * (0.4f + 0.6f * sstep(300f, 1500f, dsea[x]));
            s1[x] = 1f;
            fz[x] = zs[x];
            fh[x] = hv;
            fd[x] = dv;
        }
        if (!anySt && !deposits) return NONE;
        float[] ws = null, Hs = null;
        int[] axN = null;
        if (anySt) {
            ws = gauss(s1, n, 8f);
            float[] Fs = gauss(fz, n, 8f);
            Hs = gauss(fh, n, 8f);
            float[] Ds = gauss(fd, n, 8f);
            axN = new int[nn];
            float[] dax = edtIdx(st, n, axN);   // distance to the nearest trough axis, and which
            float[] zl = gauss(z, n, 2f);
            // the cut of the block, and with the deposits of the whole window (the ice margin)
            int lo = deposits ? 0 : MG, hi = deposits ? n : MG + B;
            for (int i = lo; i < hi; i++)
                for (int j = lo; j < hi; j++) {
                    int x = i * n + j;
                    float w = ws[x];
                    if (w <= 1e-4f) continue;
                    float cov = sstep(0f, 0.02f, w);
                    float F = Fs[x] / w, H = Hs[x] / w * cov, D = Ds[x] / w * cov;
                    float Wd = Math.min(1500f, Math.max(200f, 1.7f * H));
                    float d = dax[x];
                    float u = d / Wd;
                    float t = (u - 0.4f) / 0.6f;
                    t = t < 0 ? 0 : t > 1 ? 1 : t;
                    float pr = (float) Math.pow(t, 2.5);
                    float E = F - D + (H + D) * pr + Math.max(d - Wd, 0f) * 2.5f;
                    float cut = Math.min(smin(zl[x], E, 10f) - zl[x], 0f);
                    if (cut >= 0f) continue;
                    float tex = 0.2f + 0.8f * sstep(0.15f, 0.8f, u);
                    float on = sstep(0f, 20f, -cut);
                    float fade = din == null ? 1f : 1f - sstep(0f, 1000f, din[x]);
                    // the cut fades out with the axis weight, so the truncated filters leave no edge
                    cut = (cut - (z[x] - zl[x]) * (1f - tex) * on) * fade * cov;
                    // below sea level only near the sea (fjords); elsewhere basins stay above it
                    float lim = -600f + (Math.min(z[x], 2f) + 600f) * sstep(2400f, 3300f, dsea[x]);
                    float z1 = Math.max(z[x] + cut, Math.min(lim, z[x]));
                    cutw[x] = z1 - z[x];
                }
        }
        float[] out = new float[B * B];
        boolean touched = false;
        for (int r = 0; r < B; r++)
            for (int c = 0; c < B; c++) {
                float dl = cutw[(r + MG) * n + c + MG];
                if (dl != 0f) {
                    out[r * B + c] = dl;
                    touched = true;
                }
            }
        if (!deposits) return touched ? new Blk(out, null, null, null, null) : NONE;
        Recon R = new Recon();
        R.n = n; R.wi0 = wi0; R.wj0 = wj0; R.seed = seed;
        R.z = z; R.zs = zs; R.tb = tb; R.beta = beta; R.ela = ela; R.head = head; R.gi = gi; R.gv = gv;
        R.f = f; R.fb = fb; R.h = h; R.ws = ws; R.Hs = Hs; R.cutw = cutw; R.din = din;
        R.pres = pres; R.st = anySt ? st : null; R.axN = axN; R.bed = cmean;
        return GlacialDeposits.compute(R, out, touched);
    }

    /** The reconstructed ice of a window, for {@link GlacialDeposits} (all n x n, row-major). */
    static final class Recon {
        int n, wi0, wj0;
        long seed;
        /** Raw ground, its 45 m smoothing (>= 0), today's sea-level temperature, lapse (C/m, < 0). */
        float[] z, zs, tb, beta;
        /** LGM equilibrium-line altitude, highest ground within ~1.2 km, glaciated weight. */
        float[] ela, head, gi;
        /** The valley-glacier part of gi (without the ice-sheet ramp). */
        float[] gv;
        /** Fill of the 600 m closing; smoothed fill of the 1.5 km closing (valley depth, m). */
        float[] f, fb;
        /** Ice thickness on the trough axes; axis weight and thickness smoothed (8 px); the trough cut (m, <= 0). */
        float[] h, ws, Hs, cutw;
        /** Distance (m) into present ice, or null when there is none. */
        float[] din;
        boolean[] pres;
        /** Trough axes and each pixel's nearest axis pixel; null when the window has none. */
        boolean[] st;
        int[] axN;
        /** The coarse model's ground (7.7 km cells, bilinear): the bed the ice sheet's flow feels. */
        float[] bed;
    }

    // ------------------------------------------------------------------------------------------
    // fields and filters on the n x n window

    /**
     * Bilinear field of the highest coarse-model ground among the 3x3 coarse cells around each cell;
     * with {@code mean} not null, also fills it with the bilinear coarse ground itself.
     */
    static float[] coarseMaxField(WorldPipeline p, int wi0, int wj0, int n, float[] mean) {
        final int S = 256;
        int ci0 = Math.floorDiv(wi0, S) - 2, cj0 = Math.floorDiv(wj0, S) - 2;
        int ci1 = Math.floorDiv(wi0 + n, S) + 3, cj1 = Math.floorDiv(wj0 + n, S) + 3;
        int h = ci1 - ci0, w = cj1 - cj0;
        FloatTensor t = p.getCoarseSlice(ci0, cj0, ci1, cj1);
        float[] e = new float[h * w];
        for (int k = 0; k < h * w; k++) {
            float wt = t.data[6 * h * w + k];
            float v = wt > 1e-6f ? t.data[k] / wt : 0f;
            v = Math.max(0f, v);
            e[k] = v * v;
        }
        float[] m = new float[h * w];
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++) {
                float v = 0f;
                for (int dr = -1; dr <= 1; dr++)
                    for (int dc = -1; dc <= 1; dc++) {
                        int rr = Math.min(h - 1, Math.max(0, r + dr)), cc = Math.min(w - 1, Math.max(0, c + dc));
                        v = Math.max(v, e[rr * w + cc]);
                    }
                m[r * w + c] = v;
            }
        float[] out = new float[n * n];
        for (int i = 0; i < n; i++) {
            float gy = (wi0 + i + 0.5f) / S - 0.5f - ci0;
            int y0 = (int) Math.floor(gy);
            float fy = gy - y0;
            for (int j = 0; j < n; j++) {
                float gx = (wj0 + j + 0.5f) / S - 0.5f - cj0;
                int x0 = (int) Math.floor(gx);
                float fx = gx - x0;
                float a = m[y0 * w + x0], b = m[y0 * w + x0 + 1], c = m[(y0 + 1) * w + x0], d = m[(y0 + 1) * w + x0 + 1];
                out[i * n + j] = (a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy;
                if (mean != null) {
                    a = e[y0 * w + x0]; b = e[y0 * w + x0 + 1]; c = e[(y0 + 1) * w + x0]; d = e[(y0 + 1) * w + x0 + 1];
                    mean[i * n + j] = (a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy;
                }
            }
        }
        return out;
    }

    /** Max over a (2k+1)^2 neighbourhood on the 4 px decimated grid, bilinear back to n x n. */
    private static float[] decimatedMax(float[] a, int n, int k) {
        int m = n / 4;
        float[] d = new float[m * m];
        for (int i = 0; i < m; i++)
            for (int j = 0; j < m; j++) d[i * m + j] = a[(4 * i) * n + 4 * j];
        float[] t = new float[m * m], o = new float[m * m];
        for (int i = 0; i < m; i++)
            for (int j = 0; j < m; j++) {
                float v = -Float.MAX_VALUE;
                for (int q = Math.max(0, j - k); q <= Math.min(m - 1, j + k); q++) v = Math.max(v, d[i * m + q]);
                t[i * m + j] = v;
            }
        for (int i = 0; i < m; i++)
            for (int j = 0; j < m; j++) {
                float v = -Float.MAX_VALUE;
                for (int q = Math.max(0, i - k); q <= Math.min(m - 1, i + k); q++) v = Math.max(v, t[q * m + j]);
                o[i * m + j] = v;
            }
        float[] out = new float[n * n];
        for (int i = 0; i < n; i++) {
            int y0 = Math.min(i / 4, m - 2);
            float fy = (i - 4 * y0) / 4f;
            for (int j = 0; j < n; j++) {
                int x0 = Math.min(j / 4, m - 2);
                float fx = (j - 4 * x0) / 4f;
                float p00 = o[y0 * m + x0], p01 = o[y0 * m + x0 + 1], p10 = o[(y0 + 1) * m + x0], p11 = o[(y0 + 1) * m + x0 + 1];
                out[i * n + j] = (p00 * (1 - fx) + p01 * fx) * (1 - fy) + (p10 * (1 - fx) + p11 * fx) * fy;
            }
        }
        return out;
    }

    /** Separable Gaussian, truncated at 3 sigma, edges clamped. */
    static float[] gauss(float[] a, int n, float sigma) {
        int r = (int) Math.ceil(3 * sigma);
        float[] k = new float[2 * r + 1];
        float s = 0f;
        for (int q = -r; q <= r; q++) {
            k[q + r] = (float) Math.exp(-0.5 * q * q / (sigma * sigma));
            s += k[q + r];
        }
        for (int q = 0; q < k.length; q++) k[q] /= s;
        float[] t = new float[n * n], o = new float[n * n];
        for (int i = 0; i < n; i++)
            for (int j = 0; j < n; j++) {
                float v = 0f;
                for (int q = -r; q <= r; q++) v += k[q + r] * a[i * n + Math.min(n - 1, Math.max(0, j + q))];
                t[i * n + j] = v;
            }
        for (int i = 0; i < n; i++)
            for (int j = 0; j < n; j++) {
                float v = 0f;
                for (int q = -r; q <= r; q++) v += k[q + r] * t[Math.min(n - 1, Math.max(0, i + q)) * n + j];
                o[i * n + j] = v;
            }
        return o;
    }

    /** Grayscale closing with the paraboloid |d|^2 / (2 rho) over a square window of +-m px. */
    static float[] closing(float[] a, int n, float rho, int m) {
        return morph(morph(morph(morph(a, n, rho, m, true, true), n, rho, m, true, false), n, rho, m, false, true), n, rho, m, false, false);
    }

    private static float[] morph(float[] a, int n, float rho, int m, boolean dilate, boolean rows) {
        float[] pen = new float[m + 1];
        for (int d = 0; d <= m; d++) pen[d] = (d * RES) * (d * RES) / (2f * rho);
        float[] o = new float[n * n];
        for (int i = 0; i < n; i++)
            for (int j = 0; j < n; j++) {
                int x = i * n + j;
                float v = a[x];
                for (int d = 1; d <= m; d++) {
                    float p = pen[d];
                    int i1, j1, i2, j2;
                    if (rows) {
                        i1 = i;
                        i2 = i;
                        j1 = Math.min(n - 1, j + d);
                        j2 = Math.max(0, j - d);
                    } else {
                        j1 = j;
                        j2 = j;
                        i1 = Math.min(n - 1, i + d);
                        i2 = Math.max(0, i - d);
                    }
                    float u1 = a[i1 * n + j1], u2 = a[i2 * n + j2];
                    if (dilate) v = Math.max(v, Math.max(u1, u2) - p);
                    else v = Math.min(v, Math.min(u1, u2) + p);
                }
                o[x] = v;
            }
        return o;
    }

    /** Euclidean distance (m) from each pixel to the nearest pixel where {@code in} is false; 0 outside. */
    static float[] edt(boolean[] in, int n) {
        float[] g = new float[n * n];
        final float INF = 1e12f;
        for (int x = 0; x < n * n; x++) g[x] = in[x] ? INF : 0f;
        return sqrtRes(edt2(g, n), n);
    }

    /**
     * Distance (m) from each pixel to the nearest pixel where {@code seed} is true, and that pixel's
     * index in {@code idx} (0 on seeds; 1e6 m and an arbitrary index where the window has none).
     */
    static float[] edtIdx(boolean[] seed, int n, int[] idx) {
        float[] g = new float[n * n];
        for (int x = 0; x < n * n; x++) g[x] = seed[x] ? 0f : 1e12f;
        float[] f = new float[n], d = new float[n], zz = new float[n + 1];
        int[] v = new int[n], arg = new int[n], rowOf = new int[n * n];
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) f[i] = g[i * n + j];
            dt1(f, d, v, zz, n, arg);
            for (int i = 0; i < n; i++) {
                g[i * n + j] = d[i];
                rowOf[i * n + j] = arg[i];
            }
        }
        for (int i = 0; i < n; i++) {
            System.arraycopy(g, i * n, f, 0, n);
            dt1(f, d, v, zz, n, arg);
            System.arraycopy(d, 0, g, i * n, n);
            for (int q = 0; q < n; q++) idx[i * n + q] = rowOf[i * n + arg[q]] * n + arg[q];
        }
        return sqrtRes(g, n);
    }

    /** Distance (m) to the nearest pixel at or below sea level. */
    static float[] edtOutside(float[] z, int n) {
        float[] g = new float[n * n];
        for (int x = 0; x < n * n; x++) g[x] = z[x] > 0f ? 1e12f : 0f;
        return sqrtRes(edt2(g, n), n);
    }

    private static float[] sqrtRes(float[] d2, int n) {
        for (int x = 0; x < n * n; x++) d2[x] = d2[x] >= 1e11f ? 1e6f : (float) Math.sqrt(d2[x]) * RES;
        return d2;
    }

    /** Felzenszwalb-Huttenlocher squared distance transform, columns then rows. */
    private static float[] edt2(float[] g, int n) {
        float[] f = new float[n], d = new float[n], zz = new float[n + 1];
        int[] v = new int[n];
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) f[i] = g[i * n + j];
            dt1(f, d, v, zz, n, null);
            for (int i = 0; i < n; i++) g[i * n + j] = d[i];
        }
        for (int i = 0; i < n; i++) {
            System.arraycopy(g, i * n, f, 0, n);
            dt1(f, d, v, zz, n, null);
            System.arraycopy(d, 0, g, i * n, n);
        }
        return g;
    }

    private static void dt1(float[] f, float[] d, int[] v, float[] z, int n, int[] arg) {
        int k = 0;
        v[0] = 0;
        z[0] = -Float.MAX_VALUE;
        z[1] = Float.MAX_VALUE;
        for (int q = 1; q < n; q++) {
            float s;
            while (true) {
                int p = v[k];
                s = ((f[q] + (float) q * q) - (f[p] + (float) p * p)) / (2f * q - 2f * p);
                if (s <= z[k] && k > 0) k--;
                else break;
            }
            if (s <= z[k]) {   // k == 0
                v[0] = q;
                z[0] = -Float.MAX_VALUE;
                z[1] = Float.MAX_VALUE;
                continue;
            }
            k++;
            v[k] = q;
            z[k] = s;
            z[k + 1] = Float.MAX_VALUE;
        }
        k = 0;
        for (int q = 0; q < n; q++) {
            while (z[k + 1] < q) k++;
            float dq = q - v[k];
            d[q] = dq * dq + f[v[k]];
            if (arg != null) arg[q] = v[k];
        }
    }

    /** Clears 8-connected components smaller than {@code min} pixels or spanning fewer than {@code span} rows and columns. */
    private static void dropShort(boolean[] m, int n, int min, int span) {
        boolean[] seen = new boolean[n * n];
        int[] comp = new int[n * n];
        ArrayDeque<Integer> q = new ArrayDeque<>();
        for (int s = 0; s < n * n; s++) {
            if (!m[s] || seen[s]) continue;
            int cnt = 0, i0 = n, i1 = -1, j0 = n, j1 = -1;
            q.add(s);
            seen[s] = true;
            while (!q.isEmpty()) {
                int x = q.poll();
                comp[cnt++] = x;
                int i = x / n, j = x % n;
                i0 = Math.min(i0, i); i1 = Math.max(i1, i); j0 = Math.min(j0, j); j1 = Math.max(j1, j);
                for (int di = -1; di <= 1; di++)
                    for (int dj = -1; dj <= 1; dj++) {
                        int ii = i + di, jj = j + dj;
                        if (ii < 0 || jj < 0 || ii >= n || jj >= n) continue;
                        int y = ii * n + jj;
                        if (m[y] && !seen[y]) {
                            seen[y] = true;
                            q.add(y);
                        }
                    }
            }
            if (cnt < min || Math.max(i1 - i0, j1 - j0) < span) for (int k = 0; k < cnt; k++) m[comp[k]] = false;
        }
    }
}
