package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.infinitetensor.FloatTensor;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.atomic.LongAdder;

/**
 * Wave-driven evolution of sandy coastlines on the model's 30 m ground, after the Coastline Evolution Model
 * (CEM) of Ashton, Murray and Arnoult (2001, "Formation of coastline features by large-scale instabilities
 * induced by high-angle waves", Nature 414) and Ashton and Murray (2006, "High-angle wave instability and
 * emergent shoreline shapes", JGR 111, F04011 and F04012). This is an independent re-implementation of the
 * published method, not a port of the CSDMS code.
 *
 * <h2>Model</h2>
 * The coast is a grid of cells with a fill fraction {@code F} (0 sea, 1 land; the 3 m band around sea level
 * gives a cell its sub-cell shoreline position). Every model step draws one deep-water wave direction from
 * the wave climate (the CEM's asymmetry {@code A} and highness {@code U} around the prevailing direction) and
 * moves sand along the shore by the CERC formula {@code Qs = K H^(12/5) cos^(6/5)(phi0 - theta)
 * sin(phi0 - theta)}: each shore cell (a filled cell beside an open one) takes its seaward normal from the
 * smoothed fill, is skipped when the wave cannot reach it (approach behind the shoreline, or shadowed by land
 * up-wave), and passes its flux to the next shore cell down-drift; sand that overfills a cell spills seaward
 * and is spread over the shoreface depth, so spits slow down over deep water. Low-angle waves smooth the
 * shore into curved bays; high-angle waves (above about 45 degrees) make it unstable, growing cuspate
 * forelands and flying spits, and an asymmetric climate turns them into spits off headlands. Sand moves
 * only alongshore, so the land area is kept (less what fills deeper water).
 *
 * <p>Only sandy and soft coasts move: land cells erode only when low (below 12 m) and flat (5 x 5 relief
 * under 30 m), so cliffs and rocky shores stay as they are (they still shadow and block), and nothing moves
 * where the sea-level temperature is below freezing (ice-bound coasts).
 *
 * <p>Wave climate: prevailing waves from the west (as the beaches of {@link CoastStep}); on planet worlds by
 * latitude: trade-wind swell from the north-east (south-east in the south) within 30 degrees of the
 * equator, westerlies to 60 degrees, polar easterlies beyond, with weaker waves in the trades and the polar
 * band. The step sequence comes from the world seed alone, so every block sees the same storms.
 *
 * <h2>Seams</h2>
 * The change is computed per block of {@link #B} pixels on a window of the block's {@code 2B} neighbourhood
 * plus a margin of {@link #MG} pixels (1.4 km) and blended with the neighbouring blocks by tent weights
 * (a partition of unity), so the ground is a pure function of world position, the same for every tile,
 * river cell and map, and for the wrap of planet worlds (the period is a multiple of {@link #B}). Blocks
 * whose coarse ground is all deep sea or all high land are skipped without decoding anything.
 */
final class CoastEvolution {
    static final int B = 128, MG = 48, N = 2 * B + 2 * MG;
    /** Model steps (storm events) and the flux scale (fill units per step at the most effective angle). */
    static final int STEPS = 360;
    static final float K = 0.12f;
    /** CEM wave climate: share of waves from the left of the prevailing direction, share of high-angle ones. */
    static final float A = 0.6f, U = 0.4f;
    /** Half width of the fill band around sea level (m), shoreface depth (m), shadow reach (px). */
    static final float BAND = 1.5f, SHOREFACE = 10f;
    static final int SHADOW_PX = 40;

    static final LongAdder NANOS = new LongAdder(), RUNS = new LongAdder(), CORE_NANOS = new LongAdder();

    private record Key(long seed, int continents, boolean planet, int bi, int bj) {
    }

    private static final float[] NONE = new float[0];
    private static final Map<Key, float[]> CACHE = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Key, float[]> e) {
            return size() > 64;
        }
    };

    private CoastEvolution() {
    }

    static boolean on() {
        return com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig.coastlineEvolution();
    }

    /** Adds the coastline change to {@code flat}, the elevation of native rows i1..i2, columns j1..j2. */
    static float[] apply(WorldPipeline p, int i1, int j1, int i2, int j2, float[] flat) {
        int W = j2 - j1;
        int bi0 = Math.floorDiv(i1 - B / 2, B), bi1 = Math.floorDiv(i2 - 1 - B / 2, B) + 1;
        int bj0 = Math.floorDiv(j1 - B / 2, B), bj1 = Math.floorDiv(j2 - 1 - B / 2, B) + 1;
        for (int bi = bi0; bi <= bi1; bi++)
            for (int bj = bj0; bj <= bj1; bj++) {
                float[] d = block(p, bi, bj);
                if (d == NONE) continue;
                // the block's tent covers centre +- B: rows bi*B - B/2 .. bi*B + 3B/2
                int oi = bi * B - B / 2, oj = bj * B - B / 2;
                int r0 = Math.max(i1, oi), r1 = Math.min(i2, oi + 2 * B);
                int c0 = Math.max(j1, oj), c1 = Math.min(j2, oj + 2 * B);
                for (int r = r0; r < r1; r++) {
                    float wr = 1f - Math.abs((r - oi) + 0.5f - B) / B;
                    for (int c = c0; c < c1; c++) {
                        float v = d[(r - oi) * 2 * B + (c - oj)];
                        if (v == 0f) continue;
                        float wc = 1f - Math.abs((c - oj) + 0.5f - B) / B;
                        flat[(r - i1) * W + (c - j1)] += v * wr * wc;
                    }
                }
            }
        return flat;
    }

    static void clear() {
        synchronized (CACHE) {
            CACHE.clear();
        }
    }

    private static float[] block(WorldPipeline p, int bi, int bj) {
        Key k = new Key(p.glacialSeed(), p.glacialContinents(), p.planet() != null, bi, bj);
        synchronized (CACHE) {
            float[] d = CACHE.get(k);
            if (d != null) return d;
        }
        long t = System.nanoTime();
        float[] d = compute(p, bi, bj);
        NANOS.add(System.nanoTime() - t);
        RUNS.increment();
        synchronized (CACHE) {
            CACHE.put(k, d);
        }
        return d;
    }

    /** The block's change over its 2B x 2B tent, or NONE. */
    static float[] compute(WorldPipeline p, int bi, int bj) {
        int wi0 = bi * B - B / 2 - MG, wj0 = bj * B - B / 2 - MG;
        if (!mayHaveCoast(p, wi0, wj0)) return NONE;
        float[] z = p.computeElevRaw(wi0, wj0, wi0 + N, wj0 + N);
        float[] clim = p.getClimateBase(wi0, wj0, wi0 + N, wj0 + N);
        long t = System.nanoTime();
        float[] d = core(z, clim, wi0, p.planet() != null, p.glacialSeed());
        CORE_NANOS.add(System.nanoTime() - t);
        if (d == null) return NONE;
        float[] out = new float[4 * B * B];
        for (int r = 0; r < 2 * B; r++)
            System.arraycopy(d, (r + MG) * N + MG, out, r * 2 * B, 2 * B);
        return out;
    }

    /** False when the coarse ground around the window is all deep sea or all high land. */
    private static boolean mayHaveCoast(WorldPipeline p, int wi0, int wj0) {
        final int S = 256;
        int ci0 = Math.floorDiv(wi0, S) - 1, cj0 = Math.floorDiv(wj0, S) - 1;
        int ci1 = Math.floorDiv(wi0 + N, S) + 2, cj1 = Math.floorDiv(wj0 + N, S) + 2;
        int n = (ci1 - ci0) * (cj1 - cj0);
        FloatTensor t = p.getCoarseSlice(ci0, cj0, ci1, cj1);
        float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
        for (int k = 0; k < n; k++) {
            float wt = t.data[6 * n + k];
            float v = wt > 1e-6f ? t.data[k] / wt : 0f;
            v = Math.signum(v) * v * v;
            lo = Math.min(lo, v);
            hi = Math.max(hi, v);
        }
        return lo < 60f && hi > -200f;
    }

    /** Direction (radians from +X towards +Z) the waves come from, and their height factor, by native row. */
    static float[] waveClimate(int row, boolean planet) {
        if (!planet) return new float[]{(float) Math.PI, 1f};
        double lat = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.latitudeAt(row + 0.5,
                com.github.xandergos.terraindiffusionmc.world.WorldPlanet.POLE_PX);
        double a = Math.abs(lat);
        // northern hemisphere, angles from +X towards +Z (north is -Z): NE trades -45, SW westerlies 135, NE polar -45
        double ang, h;
        if (a < 25) { ang = -45; h = 0.75; }
        else if (a < 35) { double t = sm((a - 25) / 10); ang = -45 + 180 * t; h = 0.75 + 0.25 * t; }
        else if (a < 55) { ang = 135; h = 1; }
        else if (a < 65) { double t = sm((a - 55) / 10); ang = 135 + 180 * t; h = 1 - 0.35 * t; }
        else { ang = 315; h = 0.65; }
        if (lat < 0) ang = -ang; // mirror north-south
        return new float[]{(float) Math.toRadians(ang), (float) h};
    }

    private static double sm(double t) {
        return t * t * (3 - 2 * t);
    }

    private static float fill(float e) {
        return Math.max(0f, Math.min(1f, 0.5f + e / (2 * BAND)));
    }

    /** The elevation change on the n x n window, or null when nothing moved. */
    static float[] core(float[] z, float[] clim, int wi0, boolean planet, long seed) {
        final int n = N, nn = n * n;
        float[] F = new float[nn];
        boolean[] erodible = new boolean[nn], frozen = new boolean[nn];
        boolean anyLand = false, anySea = false;
        for (int x = 0; x < nn; x++) {
            F[x] = fill(z[x]);
            if (F[x] >= 0.5f) anyLand = true; else anySea = true;
            frozen[x] = clim[x] < 0f;
        }
        if (!anyLand || !anySea) return null;
        for (int r = 0; r < n; r++)
            for (int c = 0; c < n; c++) {
                int x = r * n + c;
                if (frozen[x] || z[x] >= 12f) continue;
                if (z[x] < -BAND) { erodible[x] = true; continue; }
                float hi = -Float.MAX_VALUE, lo = Float.MAX_VALUE;
                for (int dr = -2; dr <= 2; dr++)
                    for (int dc = -2; dc <= 2; dc++) {
                        int rr = Math.min(n - 1, Math.max(0, r + dr)), cc = Math.min(n - 1, Math.max(0, c + dc));
                        float v = Math.max(0f, z[rr * n + cc]);
                        hi = Math.max(hi, v);
                        lo = Math.min(lo, v);
                    }
                erodible[x] = hi - lo < 30f;
            }
        float[] F0 = F.clone();
        float[][] wave = new float[n][];
        for (int r = 0; r < n; r++) wave[r] = waveClimate(wi0 + r, planet);

        SplittableRandom rng = new SplittableRandom(seed * 0x9E3779B97F4A7C15L + 0xC0A57L);
        int[] src = new int[nn], dst = new int[nn], dst2 = new int[nn];
        float[] amt = new float[nn];
        boolean moved = false;
        for (int step = 0; step < STEPS; step++) {
            // CEM wave draw: side by the asymmetry A, angle band by the highness U
            double side = rng.nextDouble() < A ? 1 : -1;
            double off = rng.nextDouble() < U ? Math.PI / 4 + rng.nextDouble() * Math.PI / 4 : rng.nextDouble() * Math.PI / 4;
            int m = 0;
            for (int r = 2; r < n - 2; r++) {
                double ang = wave[r][0] + side * off;
                float dx = (float) Math.cos(ang), dz = (float) Math.sin(ang); // towards the wave source
                float hFac = (float) Math.pow(wave[r][1], 2.4);
                for (int c = 2; c < n - 2; c++) {
                    int x = r * n + c;
                    float f = F[x];
                    if (f <= 0f || frozen[x]) continue;
                    if (f >= 1f && !erodible[x]) continue;
                    if (F[x - 1] >= 1f && F[x + 1] >= 1f && F[x - n] >= 1f && F[x + n] >= 1f && f >= 1f) continue;
                    // seaward normal from the smoothed fill
                    float gx = 0f, gz = 0f;
                    for (int dr = -2; dr <= 2; dr++)
                        for (int dc = -2; dc <= 2; dc++) {
                            float v = F[x + dr * n + dc];
                            gx += dc * v;
                            gz += dr * v;
                        }
                    float gl = (float) Math.sqrt(gx * gx + gz * gz);
                    if (gl < 1e-3f) continue;
                    float nx = -gx / gl, nz = -gz / gl;
                    float cosA = nx * dx + nz * dz;
                    if (cosA <= 0.02f) continue;
                    float sinA = nx * dz - nz * dx;
                    // shadow: land up-wave within reach
                    boolean shadow = false;
                    for (int s = 2; s <= SHADOW_PX; s++) {
                        int rr = r + Math.round(dz * s), cc = c + Math.round(dx * s);
                        if (rr < 0 || cc < 0 || rr >= n || cc >= n) break;
                        if (F[rr * n + cc] >= 0.5f) { shadow = true; break; }
                    }
                    if (shadow) continue;
                    float q = K * hFac * (float) Math.pow(cosA, 1.2) * Math.abs(sinA);
                    if (q < 1e-4f) continue;
                    // transport along the tangent, towards the alongshore part of the wave travel (-d)
                    float tx = -nz, tz = nx;
                    if (sinA > 0) { tx = -tx; tz = -tz; }
                    int sr = Math.abs(tz) > 0.38f ? (int) Math.signum(tz) : 0, sc = Math.abs(tx) > 0.38f ? (int) Math.signum(tx) : 0;
                    int y = x + sr * n + sc;
                    int wr = Math.abs(nz) > 0.38f ? (int) Math.signum(nz) : 0, wc = Math.abs(nx) > 0.38f ? (int) Math.signum(nx) : 0;
                    int ws = wr * n + wc;
                    if (F[y] >= 1f) y += ws;
                    if (y < n * 2 || y >= nn - 2 * n || F[y] >= 1f || frozen[y]) continue;
                    // sand stays attached to the shore: no specks out in the water
                    if (F[y] < 0.5f && F[y - 1] < 0.5f && F[y + 1] < 0.5f && F[y - n] < 0.5f && F[y + n] < 0.5f) continue;
                    src[m] = x; dst[m] = y; dst2[m] = y + ws; amt[m] = Math.min(q, f); m++;
                }
            }
            for (int k = 0; k < m; k++) {
                float a = Math.min(amt[k], F[src[k]]);
                if (a <= 0f) continue;
                F[src[k]] -= a;
                int y = dst[k];
                F[y] += a * depthFactor(z[y]);
                if (F[y] > 1f) {
                    float over = F[y] - 1f;
                    F[y] = 1f;
                    int y2 = dst2[k];
                    if (y2 >= 0 && y2 < nn && F[y2] < 1f) F[y2] = Math.min(1f, F[y2] + over * depthFactor(z[y2]) / depthFactor(z[y]));
                }
                moved = true;
            }
            // the shoreface's own smoothing (the CEM's grid diffusion): pairwise, so sand is kept
            if (step % 3 == 2) diffuse(F, erodible, frozen, n);
        }
        if (!moved) return null;
        float[] d = new float[nn];
        for (int x = 0; x < nn; x++) {
            if (Math.abs(F[x] - F0[x]) < 0.02f) continue;
            d[x] = (F[x] - 0.5f) * 2 * BAND - z[x];
        }
        return d;
    }

    private static void diffuse(float[] F, boolean[] erodible, boolean[] frozen, int n) {
        final float D = 0.06f;
        float[] G = F.clone();
        for (int r = 1; r < n - 1; r++)
            for (int c = 1; c < n - 1; c++) {
                int x = r * n + c;
                if (frozen[x]) continue;
                for (int k = 0; k < 2; k++) {
                    int y = k == 0 ? x + 1 : x + n;
                    float d = G[x] - G[y];
                    if (d == 0f || frozen[y]) continue;
                    // the giving cell must be loose sand
                    int from = d > 0 ? x : y;
                    if (G[from] >= 1f && !erodible[from]) continue;
                    float a = D * d;
                    F[x] -= a;
                    F[y] += a;
                }
            }
        for (int x = 0; x < F.length; x++) F[x] = Math.max(0f, Math.min(1f, F[x]));
    }

    /** Share of a cell's fill one unit of sand makes over water of the given depth (the shoreface rule). */
    private static float depthFactor(float e) {
        return SHOREFACE / Math.max(SHOREFACE, SHOREFACE - Math.min(0f, e));
    }
}
