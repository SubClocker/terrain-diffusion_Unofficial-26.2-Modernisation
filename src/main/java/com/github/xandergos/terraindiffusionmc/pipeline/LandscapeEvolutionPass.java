package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;
import com.github.xandergos.terraindiffusionmc.lem.LandscapeEvolution;
import com.github.xandergos.terraindiffusionmc.world.WorldGlacial;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Runs the {@link LandscapeEvolution} kernel (Tadpole / Landlab port) on the native 30 m ground, behind
 * {@code worldgen.landscape_evolution}. Applied in {@link WorldPipeline#computeElev} before rivers are
 * traced, so rivers, tiles, biomes and the explorer all see the same graded valleys.
 *
 * <p>Blocks of one coarse drainage cell (256 px) are solved on a window with a {@link #MG} px margin
 * (64 by default: the margin is the costly part, since its ground must be decoded before its own
 * chunks are needed; the coarse drainage network supplies what lies beyond); the change is kept on the block plus a 32 px overlap and blended with its neighbours by a partition of
 * unity, so the result is a pure function of position (same in every tile order and window).
 * Water from upstream coarse cells outside the window ({@link HydroNetwork}) is injected where it
 * enters, so big rivers carry their real discharge inside every block. Runoff comes from the coarse
 * climate (Budyko), rock strength from the geological province.
 */
final class LandscapeEvolutionPass {
    static final int B = 256, O = 32, K = B + 2 * O;
    /** Margin (px) around a block; debug property {@code td.lem.margin} (at least the overlap). */
    static final int MG = Math.max(O + 8, Integer.getInteger("td.lem.margin", 64)), N = B + 2 * MG;
    /** Bump to invalidate cached blocks when the kernel changes. */
    static final int VERSION = 2;

    private record Key(long seed, int continents, int glacial, int version, long strength, int bi, int bj) {
    }

    private static final float[] NONE = new float[0];
    private static final Map<Key, float[]> CACHE = WorldCaches.kept(new LinkedHashMap<Key, float[]>(96, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Key, float[]> e) {
            return size() > 64;
        }
    });

    /** Last block solve time (ms), for logs and probes. */
    static volatile double lastBlockMs, lastKernelMs, lastInputMs, lastGroundMs, lastInflowMs;

    private LandscapeEvolutionPass() {
    }

    static boolean on() {
        return TerrainDiffusionConfig.landscapeEvolution();
    }

    /** Adds the landscape-evolution change to {@code flat} (rows i1..i2, columns j1..j2). */
    static float[] apply(WorldPipeline p, int i1, int j1, int i2, int j2, float[] flat) {
        int W = j2 - j1;
        boolean planet = p.planet() != null;
        for (int bi = Math.floorDiv(i1 - O, B); bi <= Math.floorDiv(i2 - 1 + O, B); bi++)
            for (int bj = Math.floorDiv(j1 - O, B); bj <= Math.floorDiv(j2 - 1 + O, B); bj++) {
                float[] d = block(p, bi, bj);
                if (d == NONE) continue;
                int oi = bi * B - O, oj = bj * B - O;
                int r0 = Math.max(i1, oi), r1 = Math.min(i2, oi + K);
                int c0 = Math.max(j1, oj), c1 = Math.min(j2, oj + K);
                for (int r = r0; r < r1; r++) {
                    float wr = weight(r - oi) * (planet ? poleWeight(r) : 1f);
                    if (wr == 0f) continue;
                    for (int c = c0; c < c1; c++)
                        flat[(r - i1) * W + c - j1] += wr * weight(c - oj) * d[(r - oi) * K + c - oj];
                }
            }
        return flat;
    }

    /** Partition-of-unity weight at offset u in 0..K of a kept block region. */
    static float weight(int u) {
        float a = sstep((u + 0.5f) / (2f * O)), b = sstep((u + 0.5f - B) / (2f * O));
        return a * (1f - b);
    }

    /** 0 on a planet's polar cap, 1 beyond its fade band (the cap stays as the pipeline made it). */
    static float poleWeight(int i) {
        double d = Math.abs(com.github.xandergos.terraindiffusionmc.world.WorldPlanet.POLE_PX - Math.abs((double) i));
        return sstep((float) ((d - WorldPipeline.CAP_PX) / WorldPipeline.CAP_FADE_PX));
    }

    private static float sstep(float t) {
        t = t < 0 ? 0 : t > 1 ? 1 : t;
        return t * t * (3 - 2 * t);
    }

    static void clear() {
        synchronized (CACHE) {
            CACHE.clear();
        }
    }

    static double strength() {
        return Math.max(0, Math.min(4, TerrainDiffusionConfig.readDouble("worldgen.landscape_evolution.strength", 1.0)));
    }

    static double hillslopes() {
        return Math.max(0, Math.min(1, TerrainDiffusionConfig.readDouble("worldgen.landscape_evolution.hillslopes", 1.0)));
    }

    private static float[] block(WorldPipeline p, int bi, int bj) {
        double s = strength();
        if (p.planet() != null) {
            // Planet: the inputs repeat every period, so one solve serves every copy of a block (the
            // seam is then blended like any other block edge). Blocks wholly on a polar cap are skipped.
            bj = Math.floorMod(bj, com.github.xandergos.terraindiffusionmc.world.WorldPlanet.PERIOD_PX / B);
            boolean cap = true;
            for (int i = bi * B - O; i < bi * B + B + O && cap; i += 8) cap = poleWeight(i) == 0f;
            if (cap) return NONE;
        }
        Key k = new Key(p.glacialSeed(), p.glacialContinents(), WorldGlacial.on() ? WorldGlacial.version() : -1,
                VERSION, Double.doubleToLongBits(s), bi, bj);
        synchronized (CACHE) {
            float[] d = CACHE.get(k);
            if (d != null) return d;
        }
        float[] d = compute(p, bi, bj, s, hillslopes());
        synchronized (CACHE) {
            CACHE.put(k, d);
        }
        return d;
    }

    /** The kept change of block (bi, bj) on (B + 2 O)^2, or NONE. */
    static float[] compute(WorldPipeline p, int bi, int bj, double strength, double hills) {
        long t0 = System.nanoTime();
        final int n = N, nn = n * n;
        int wi0 = bi * B - MG, wj0 = bj * B - MG;
        float[] z = p.computeElevRaw(wi0, wj0, wi0 + n, wj0 + n);
        if (WorldGlacial.on()) z = GlacialSculpt.apply(p, wi0, wj0, wi0 + n, wj0 + n, z);
        lastGroundMs = (System.nanoTime() - t0) / 1e6;
        float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
        for (float v : z) {
            lo = Math.min(lo, v);
            hi = Math.max(hi, v);
        }
        if (hi <= 0f || hi - lo < 5f) return NONE;
        LandscapeEvolution.Input in = input(p, wi0, wj0, n, z);
        LandscapeEvolution.Params pr = new LandscapeEvolution.Params();
        pr.seed = p.glacialSeed();
        pr.strength = strength;
        pr.hillslopes = hills;
        long t1 = System.nanoTime();
        LandscapeEvolution.Result r = LandscapeEvolution.evolve(in, pr);
        lastKernelMs = (System.nanoTime() - t1) / 1e6;
        lastInputMs = (t1 - t0) / 1e6;
        float[] d = new float[K * K];
        int off = MG - O;
        for (int i = 0; i < K; i++) System.arraycopy(r.delta, (i + off) * n + off, d, i * K, K);
        lastBlockMs = (System.nanoTime() - t0) / 1e6;
        return d;
    }

    /** Builds the kernel input for an n x n window at (wi0, wj0) with raw ground z. */
    static LandscapeEvolution.Input input(WorldPipeline p, int wi0, int wj0, int n, float[] z) {
        final int nn = n * n;
        LandscapeEvolution.Input in = new LandscapeEvolution.Input();
        in.w = n;
        in.h = n;
        in.i0 = wi0;
        in.j0 = wj0;
        in.z = z;
        // Runoff (m/yr) from the coarse climate; deserts keep flash-flood channels.
        float[] clim = p.getReliefClimateBase(wi0, wj0, wi0 + n, wj0 + n);
        in.runoff = new float[nn];
        for (int x = 0; x < nn; x++) {
            float pr = Math.max(0f, clim[2 * nn + x]);
            float t = clim[x] + clim[4 * nn + x] * Math.max(0f, z[x]);
            in.runoff[x] = Math.max(HydroNetwork.runoff(t, pr), 0.15f * pr) / 1000f;
        }
        // Rock from the geological province on an 8 px lattice, bilinear.
        final int L = 8, m = n / L + 2;
        float[] kf = new float[m * m], sc = new float[m * m], hd = new float[m * m];
        for (int a = 0; a < m; a++)
            for (int b = 0; b < m; b++) {
                int i = Math.min(n - 1, a * L), j = Math.min(n - 1, b * L);
                BiomeClassifier.Province prov = BiomeClassifier.province((wj0 + j) * 30.0, (wi0 + i) * 30.0);
                float pr = Math.max(0f, clim[2 * nn + i * n + j]);
                float k, s, h;
                switch (prov) {
                    case GRANITE -> { k = 0.35f; s = 2.0f; h = 1f; }
                    case VOLCANIC -> { k = 0.6f; s = 1.2f; h = 0.75f; }
                    case LIMESTONE -> { k = 0.6f; s = 1.2f; h = 0.55f; }
                    case SANDSTONE -> { k = 0.8f; s = 1.2f; h = 0.75f; }
                    case SOFT_SEDIMENT -> { k = 1.5f; s = 0.7f; h = 0.05f; }
                    default -> { k = 0.8f; s = 0.85f; h = 0.3f; }
                }
                if (prov == BiomeClassifier.Province.LIMESTONE && pr > 600f) k *= 0.5f; // karst
                kf[a * m + b] = k;
                sc[a * m + b] = s;
                hd[a * m + b] = h * (0.45f + 0.55f * GlacialSculpt.sstep(1400f, 300f, pr));
            }
        in.kFactor = bilerp(kf, m, L, n);
        in.sc = bilerp(sc, m, L, n);
        in.hardness = bilerp(hd, m, L, n);
        long ti = System.nanoTime();
        in.inflow = inflow(p, wi0, wj0, n, z);
        lastInflowMs = (System.nanoTime() - ti) / 1e6;
        return in;
    }

    private static float[] bilerp(float[] g, int m, int L, int n) {
        float[] o = new float[n * n];
        for (int i = 0; i < n; i++) {
            int a = i / L;
            float fa = (i - a * L) / (float) L;
            for (int j = 0; j < n; j++) {
                int b = j / L;
                float fb = (j - b * L) / (float) L;
                float v0 = g[a * m + b] * (1 - fb) + g[a * m + b + 1] * fb;
                float v1 = g[(a + 1) * m + b] * (1 - fb) + g[(a + 1) * m + b + 1] * fb;
                o[i * n + j] = v0 * (1 - fa) + v1 * fa;
            }
        }
        return o;
    }

    /**
     * Water (m^3/yr) from coarse cells whose centre lies outside the window but whose receiver cell's
     * centre lies inside: a donor wholly outside gives its whole discharge, one reaching into the window
     * gives what enters it from upstream plus the part of its own runoff produced outside. It is
     * injected one pixel inside the window edge, at the lowest pixel of the donor's stretch of the edge
     * (or of the receiver's stretch facing the donor); ties by position hash.
     */
    static float[] inflow(WorldPipeline p, int wi0, int wj0, int n, float[] z) {
        HydroNetwork hy = p.hydro();
        if (hy == null) return null;
        float[] f = null;
        int c0i = Math.floorDiv(wi0, B), c1i = Math.floorDiv(wi0 + n - 1, B);
        int c0j = Math.floorDiv(wj0, B), c1j = Math.floorDiv(wj0 + n - 1, B);
        for (int ci = c0i - 1; ci <= c1i + 1; ci++)
            for (int cj = c0j - 1; cj <= c1j + 1; cj++) {
                if (inside(ci, cj, wi0, wj0, n)) continue;
                HydroNetwork.Cell c = hy.cell(ci, cj);
                if (c.dir() < 0 || c.discharge() <= 0f || c.elev() <= 0f) continue;
                int ri = ci + HydroNetwork.DI[c.dir()], rj = cj + HydroNetwork.DJ[c.dir()];
                if (!inside(ri, rj, wi0, wj0, n)) continue;
                float qd = c.discharge();
                // donor's own part of the window
                int di0 = Math.max(1, ci * B - wi0), di1 = Math.min(n - 2, ci * B + B - 1 - wi0);
                int dj0 = Math.max(1, cj * B - wj0), dj1 = Math.min(n - 2, cj * B + B - 1 - wj0);
                boolean partial = di0 <= di1 && dj0 <= dj1;
                int i0, i1, j0, j1, si = 0, sj = 0;
                if (partial) {
                    double up = 0;
                    for (int d = 0; d < 8; d++) {
                        int ui = ci + HydroNetwork.DI[d], uj = cj + HydroNetwork.DJ[d];
                        HydroNetwork.Cell u = hy.cell(ui, uj);
                        if (u.dir() >= 0 && ui + HydroNetwork.DI[u.dir()] == ci && uj + HydroNetwork.DJ[u.dir()] == cj)
                            up += u.discharge();
                    }
                    double frac = (di1 - di0 + 1.0) * (dj1 - dj0 + 1.0) / (B * (double) B);
                    qd = (float) Math.max(up, qd - Math.max(0, qd - up) * frac);
                    i0 = di0; i1 = di1; j0 = dj0; j1 = dj1;
                } else {
                    si = Integer.signum(ci - ri);
                    sj = Integer.signum(cj - rj);
                    i0 = Math.max(1, ri * B - wi0); i1 = Math.min(n - 2, ri * B + B - 1 - wi0);
                    j0 = Math.max(1, rj * B - wj0); j1 = Math.min(n - 2, rj * B + B - 1 - wj0);
                }
                if (i0 > i1 || j0 > j1 || qd <= 0f) continue;
                int best = -1;
                float bz = Float.MAX_VALUE;
                int bh = 0;
                for (int i = i0; i <= i1; i++)
                    for (int j = j0; j <= j1; j++) {
                        boolean edge = partial ? (i == 1 || i == n - 2 || j == 1 || j == n - 2)
                                : (si < 0 && i == 1) || (si > 0 && i == n - 2) || (sj < 0 && j == 1) || (sj > 0 && j == n - 2);
                        if (!edge) continue;
                        float v = z[i * n + j];
                        int h = (int) ((wi0 + i) * 0x9E3779B1L ^ (wj0 + j) * 0x85EBCA77L);
                        if (v < bz || (v == bz && h < bh)) {
                            bz = v;
                            bh = h;
                            best = i * n + j;
                        }
                    }
                if (best < 0) continue;
                if (f == null) f = new float[n * n];
                f[best] += qd * 3.156e7f;
            }
        return f;
    }

    private static boolean inside(int ci, int cj, int wi0, int wj0, int n) {
        int mi = ci * B + B / 2, mj = cj * B + B / 2;
        return mi >= wi0 && mi < wi0 + n && mj >= wj0 && mj < wj0 + n;
    }
}
