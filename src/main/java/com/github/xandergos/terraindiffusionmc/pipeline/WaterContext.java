package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;
import com.github.xandergos.terraindiffusionmc.hydro.RiverRouter;
import com.github.xandergos.terraindiffusionmc.world.ExactPlaces;

import java.util.HashMap;
import java.util.Map;

/**
 * What the biome classifier needs to know about surface water near each pixel of a window: how
 * close the nearest river runs, and whether the pixel lies in a closed (endorheic) basin.
 *
 * <p>Both are pure functions of the pixel's position, so neighbouring tiles agree at their seams.
 *
 * @param riverside   per pixel, 1 in a river channel, falling to 0 at the outer edge of the strip a
 *                    river waters beside it (wider for bigger rivers); null when no river is near
 * @param basin       per pixel, how far (0..1) it lies inside closed basins, blended between the
 *                    centres of the drainage cells; null when none is near
 * @param basinFloor  per pixel, the floor (low elevation, m) of the closed basins it lies in
 * @param waterNear   per pixel, nearness to open fresh water: {@code exp(-d / 250 m)} with d the
 *                    distance beyond the edge of the nearest river channel (rivers run through the
 *                    lakes they fill, so lake shores count too), 0 beyond {@link #NEAR_MAX}; null
 *                    when no river is within reach. Drives soil moisture for vegetation patches.
 * @param riverDist   per pixel, distance (m) beyond the edge of the nearest channel, {@link #NEAR_MAX} where none is
 *                    within reach; null with {@code waterNear}
 * @param riverLevel  per pixel, the water level (m) of that channel; anything where {@code riverDist} is NEAR_MAX
 * @param twi         per pixel, the topographic wetness index ln(a / tan&beta;) of {@link TopoIndices}; null when unknown
 * @param till        per pixel, the share (0..1) of ground the last ice covered; null when unknown
 * @param seaDist     per pixel, distance (m) to the sea ({@link Shore#FAR}: none near); null when unknown
 * @param exposure    per pixel, how open to the waves the nearest shore is (0..1, {@link Shore}); null with seaDist
 * @param highWater   per pixel, the level (m) of the spring high water there ({@link Shore#DRY}: never); null with seaDist
 * @param delta       per pixel, how much of the ground (0..1) a river itself has built: the bars, islands and plain
 *                    between the arms of a delta, fading over about 200 m at its edge; null when no delta is in reach
 * @param deltaAge    per pixel, the age of that ground from 0 (the youngest bars at the mouths) to 1 (the plain at the
 *                    delta's head), or {@link #DELTA_SILTED}; null with delta
 * @param deltaSalt   per pixel, how salt its water is, 0 (fresh) to 1 (as the sea); null with delta
 * @param deltaBeach  per pixel, how much of it is a strip of sand the waves built at the outer edge (0..1); null with delta
 * @param deltaWater  per pixel, the level (m) the water of its arms and basins stands at there; null with delta
 */
public record WaterContext(float[] riverside, float[] basin, float[] basinFloor, float[] waterNear,
                           float[] riverDist, float[] riverLevel, float[] twi, float[] till,
                           float[] seaDist, float[] exposure, float[] highWater,
                           float[] delta, float[] deltaAge, float[] deltaSalt, float[] deltaBeach, float[] deltaWater) {
    /** {@link #deltaAge} of an arm that silted up where trees are closing over it; set per pixel, never averaged. */
    public static final float DELTA_SILTED = 2f;

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(WaterContext.class);
    private static final float RES = WorldPipelineModelConfig.nativeResolution();
    /** Widest strip (m beyond the channel edge) a river waters. */
    static final float STRIP_MAX = 300f;
    /** Farthest (m beyond the channel edge) open water still counts as near. */
    static final float NEAR_MAX = 1000f;
    /** e-folding distance (m) of {@code waterNear}. */
    static final float NEAR_FOLD = 250f;

    /** Backwards-compatible constructor without the distance-to-water field. */
    public WaterContext(float[] riverside, float[] basin, float[] basinFloor) {
        this(riverside, basin, basinFloor, null);
    }

    /** Without the drainage and the topographic indices. */
    public WaterContext(float[] riverside, float[] basin, float[] basinFloor, float[] waterNear) {
        this(riverside, basin, basinFloor, waterNear, null, null, null, null, null, null, null);
    }

    /** Without the ground of deltas. */
    public WaterContext(float[] riverside, float[] basin, float[] basinFloor, float[] waterNear, float[] riverDist,
                        float[] riverLevel, float[] twi, float[] till, float[] seaDist, float[] exposure,
                        float[] highWater) {
        this(riverside, basin, basinFloor, waterNear, riverDist, riverLevel, twi, till, seaDist, exposure, highWater,
                null, null, null, null, null);
    }

    /** Strip a river of half-width {@code hw} (m) waters beyond each bank (m). */
    static float strip(float hw) {
        return Math.max(60f, Math.min(STRIP_MAX, 1.5f * hw + 60f));
    }

    /**
     * Water context of H x W pixels starting at block row i0 and column j0 of a world at the given
     * scale. Call on the inference thread.
     *
     * @param rivers the world's river courses, or null for a world without rivers
     */
    static WaterContext compute(int H, int W, int i0, int j0, int scale, RiverRouter rivers, HydroNetwork hydro) {
        float[] riverside = rivers != null ? riverside(H, W, i0, j0, scale, rivers) : null;
        float[][] near = rivers != null ? waterNear(H, W, i0, j0, scale, rivers) : null;
        float[][] basin = hydro != null ? basins(H, W, i0, j0, scale, hydro) : null;
        // the biomes (the only callers with a drainage network) also want the wetness and the glacial past of the ground
        float[][] topo = hydro != null ? topo(H, W, i0, j0, scale) : null;
        float[][] delta = hydro != null && rivers != null ? delta(H, W, i0, j0, scale) : null;
        // the mud of a large river shelters the shores round its mouth, but not where the waves have built them of its sand
        if (delta != null && topo != null) for (int k = 0; k < topo[3].length; k++) topo[3][k] = Math.max(topo[3][k], 0.6f * delta[3][k]);
        return new WaterContext(riverside, basin != null ? basin[0] : null, basin != null ? basin[1] : null,
                near != null ? near[0] : null, near != null ? near[1] : null, near != null ? near[2] : null,
                topo != null ? topo[0] : null, topo != null ? topo[1] : null,
                topo != null ? topo[2] : null, topo != null ? topo[3] : null, topo != null ? topo[4] : null,
                delta != null ? delta[0] : null, delta != null ? delta[1] : null, delta != null ? delta[2] : null,
                delta != null ? delta[3] : null, delta != null ? delta[4] : null);
    }

    /** {the river's own ground, its age, its salt, its beaches, its water's level} per pixel ({@link RiverDeltas#biomes}), or null when no delta is in reach. */
    static float[][] delta(int H, int W, int i0, int j0, int scale) {
        WorldPipeline p = LocalTerrainProvider.livePipeline();
        if (p == null || !RiverDeltas.on()) return null;
        int ni0 = Math.floorDiv(i0, scale) - 1, nj0 = Math.floorDiv(j0, scale) - 1;
        int ni1 = Math.floorDiv(i0 + H - 1, scale) + 3, nj1 = Math.floorDiv(j0 + W - 1, scale) + 3, nH = ni1 - ni0, nW = nj1 - nj0;
        if (p.deltas().near(ni0, nj0, ni1, nj1).isEmpty()) return null;
        float[] b = p.deltas().biomes(nH, nW, ni0, nj0, p.getElevationBeforeDeltas(ni0, nj0, ni1, nj1));
        if (b == null) return null;
        float[][] out = new float[5][];
        for (int k = 0; k < 5; k++) out[k] = upsample(b, k, nH, nW, ni0, nj0, H, W, i0, j0, scale);
        p.deltas().grown(out[1], H, W, i0, j0, scale);
        return out;
    }

    /**
     * {wetness index, share of glacial till, distance to the sea, exposure of the shore, level of the spring high water}
     * per pixel, from {@link TopoIndices} by the bilinear interpolation the tiles use between native pixels, or null when
     * they could not be worked out.
     */
    static float[][] topo(int H, int W, int i0, int j0, int scale) {
        WorldPipeline p = LocalTerrainProvider.livePipeline();
        if (p == null) return null;
        int ni0 = Math.floorDiv(i0, scale) - 1, nj0 = Math.floorDiv(j0, scale) - 1;
        int ni1 = Math.floorDiv(i0 + H - 1, scale) + 3, nj1 = Math.floorDiv(j0 + W - 1, scale) + 3;
        float[] t;
        try {
            t = TopoIndices.window(p, LocalTerrainProvider.cacheStamp(), ni0, nj0, ni1, nj1);
        } catch (LocalTerrainProvider.Unwanted e) {
            throw e;
        } catch (RuntimeException e) {
            LOG.warn("Topographic indices failed at native ({}, {})", ni0, nj0, e);
            return null;
        }
        int nH = ni1 - ni0, nW = nj1 - nj0;
        return new float[][]{upsample(t, TopoIndices.TWI, nH, nW, ni0, nj0, H, W, i0, j0, scale),
                upsample(t, TopoIndices.ICE, nH, nW, ni0, nj0, H, W, i0, j0, scale),
                upsample(t, TopoIndices.SEA_DIST, nH, nW, ni0, nj0, H, W, i0, j0, scale),
                upsample(t, TopoIndices.EXPOSURE, nH, nW, ni0, nj0, H, W, i0, j0, scale),
                upsample(t, TopoIndices.HIGH_WATER, nH, nW, ni0, nj0, H, W, i0, j0, scale)};
    }

    /** Channel {@code ch} of a native window (from row ni0, column nj0) at the pixels of a block window. */
    static float[] upsample(float[] a, int ch, int nH, int nW, int ni0, int nj0, int H, int W, int i0, int j0, int scale) {
        float[] out = new float[H * W];
        int o = ch * nH * nW;
        for (int y = 0; y < H; y++) {
            float u = (i0 - ni0 * scale + y + 0.5f) / scale - 0.5f;
            int r = Math.max(0, Math.min(nH - 2, (int) Math.floor(u)));
            float fr = Math.max(0f, Math.min(1f, u - r));
            for (int x = 0; x < W; x++) {
                float v = (j0 - nj0 * scale + x + 0.5f) / scale - 0.5f;
                int c = Math.max(0, Math.min(nW - 2, (int) Math.floor(v)));
                float fc = Math.max(0f, Math.min(1f, v - c));
                int k = o + r * nW + c;
                out[y * W + x] = (a[k] * (1 - fc) + a[k + 1] * fc) * (1 - fr) + (a[k + nW] * (1 - fc) + a[k + nW + 1] * fc) * fr;
            }
        }
        return out;
    }

    /** Nearness to the rivers of every cell within {@link #STRIP_MAX} of the window. */
    static float[] riverside(int H, int W, int i0, int j0, int scale, RiverRouter router) {
        float bm = RES / scale;                    // metres per pixel
        float padN = STRIP_MAX / RES + 1f;          // native px a strip may reach past a cell edge
        int ci0 = Math.floorDiv((int) Math.floor(i0 / (float) scale - padN), HydroNetwork.CELL);
        int ci1 = Math.floorDiv((int) Math.ceil((i0 + H) / (float) scale + padN), HydroNetwork.CELL);
        int cj0 = Math.floorDiv((int) Math.floor(j0 / (float) scale - padN), HydroNetwork.CELL);
        int cj1 = Math.floorDiv((int) Math.ceil((j0 + W) / (float) scale + padN), HydroNetwork.CELL);
        float[] s = null;
        for (int ci = ci0; ci <= ci1; ci++) {
            for (int cj = cj0; cj <= cj1; cj++) {
                RiverRouter.CellRivers cr = router.cell(ci, cj);
                int oz = i0 - cr.oi * scale, ox = j0 - cr.oj * scale;   // the window as the cell's rivers count it
                for (RiverRouter.Reach r : cr.reaches) {
                    float reachN = (maxOf(r.halfWidth) + STRIP_MAX) / RES;
                    if ((r.maxI + reachN) * scale < oz || (r.minI - reachN) * scale > oz + H
                            || (r.maxJ + reachN) * scale < ox || (r.minJ - reachN) * scale > ox + W) continue;
                    for (int k = 0; k + 1 < r.n; k++) {
                        float ai = r.i[k], aj = r.j[k], bi = r.i[k + 1], bj = r.j[k + 1];
                        float hwMax = Math.max(r.halfWidth[k], r.halfWidth[k + 1]);
                        float lim = (hwMax + strip(hwMax)) / RES;   // native px
                        int y0 = Math.max(0, (int) Math.floor((Math.min(ai, bi) - lim) * scale) - oz);
                        int y1 = Math.min(H, (int) Math.ceil((Math.max(ai, bi) + lim) * scale) - oz + 1);
                        int x0 = Math.max(0, (int) Math.floor((Math.min(aj, bj) - lim) * scale) - ox);
                        int x1 = Math.min(W, (int) Math.ceil((Math.max(aj, bj) + lim) * scale) - ox + 1);
                        if (y0 >= y1 || x0 >= x1) continue;
                        float di = bi - ai, dj = bj - aj;
                        float l2 = di * di + dj * dj;
                        for (int y = y0; y < y1; y++) {
                            float pi = (oz + y + 0.5f) / scale;
                            for (int x = x0; x < x1; x++) {
                                float pj = (ox + x + 0.5f) / scale;
                                float t = l2 > 0f ? ((pi - ai) * di + (pj - aj) * dj) / l2 : 0f;
                                t = Math.max(0f, Math.min(1f, t));
                                float qi = ai + t * di - pi, qj = aj + t * dj - pj;
                                float d = (float) Math.sqrt(qi * qi + qj * qj) * RES;
                                float hw = Math.max(r.halfWidth[k] + (r.halfWidth[k + 1] - r.halfWidth[k]) * t, bm);
                                float out = d - hw;
                                float strip = strip(hw);
                                if (out >= strip) continue;
                                float v = out <= 0f ? 1f : 1f - out / strip;
                                if (s == null) s = new float[H * W];
                                int p = y * W + x;
                                if (v > s[p]) s[p] = v;
                            }
                        }
                    }
                }
            }
        }
        return s;
    }

    /**
     * Nearness to river channels out to {@link #NEAR_MAX}. The distance is found on a lattice of
     * native pixels anchored to the world (every {@code scale} blocks) and interpolated bilinearly
     * between them, so the cost does not grow with the scale and neighbouring tiles agree.
     *
     * @return {nearness, distance beyond the channel edge (m), water level of that channel (m)}, or null without rivers
     */
    static float[][] waterNear(int H, int W, int i0, int j0, int scale, RiverRouter router) {
        int ni0 = Math.floorDiv(i0, scale), nj0 = Math.floorDiv(j0, scale);
        int ni1 = Math.floorDiv(i0 + H - 1, scale) + 1, nj1 = Math.floorDiv(j0 + W - 1, scale) + 1;
        float reach = NEAR_MAX / RES + 1f;          // native px beyond a channel edge
        java.util.List<RiverRouter.Reach> reaches = new java.util.ArrayList<>();
        // everything counted from where the rivers of the window's first cell are
        int oi = RiverRouter.origin(Math.floorDiv(ni0, HydroNetwork.CELL)), oj = RiverRouter.origin(Math.floorDiv(nj0, HydroNetwork.CELL));
        int ci0 = Math.floorDiv((int) Math.floor(ni0 - reach), HydroNetwork.CELL);
        int ci1 = Math.floorDiv((int) Math.ceil(ni1 + reach), HydroNetwork.CELL);
        int cj0 = Math.floorDiv((int) Math.floor(nj0 - reach), HydroNetwork.CELL);
        int cj1 = Math.floorDiv((int) Math.ceil(nj1 + reach), HydroNetwork.CELL);
        for (int ci = ci0; ci <= ci1; ci++)
            for (int cj = cj0; cj <= cj1; cj++) reaches.addAll(router.cell(ci, cj).from(oi, oj).reaches);
        return near(H, W, i0 - oi * scale, j0 - oj * scale, scale, reaches);
    }

    /** {@link #waterNear} of the given courses, the window's first block and the courses counted from the same place. */
    static float[][] near(int H, int W, int i0, int j0, int scale, java.util.List<RiverRouter.Reach> reaches) {
        // lattice nodes: native pixel positions (block = node * scale) covering the window
        int ni0 = Math.floorDiv(i0, scale), nj0 = Math.floorDiv(j0, scale);
        int ni1 = Math.floorDiv(i0 + H - 1, scale) + 1, nj1 = Math.floorDiv(j0 + W - 1, scale) + 1;
        int LH = ni1 - ni0 + 1, LW = nj1 - nj0 + 1;
        float reach = NEAR_MAX / RES + 1f;          // native px beyond a channel edge
        float[] d = null, lv = null;
        for (RiverRouter.Reach r : reaches) {
            float reachN = maxOf(r.halfWidth) / RES + reach;
            if (r.maxI + reachN < ni0 || r.minI - reachN > ni1 || r.maxJ + reachN < nj0 || r.minJ - reachN > nj1) continue;
            for (int k = 0; k + 1 < r.n; k++) {
                float ai = r.i[k], aj = r.j[k], bi = r.i[k + 1], bj = r.j[k + 1];
                float lim = Math.max(r.halfWidth[k], r.halfWidth[k + 1]) / RES + reach;
                int y0 = Math.max(0, (int) Math.floor(Math.min(ai, bi) - lim) - ni0);
                int y1 = Math.min(LH, (int) Math.ceil(Math.max(ai, bi) + lim) - ni0 + 1);
                int x0 = Math.max(0, (int) Math.floor(Math.min(aj, bj) - lim) - nj0);
                int x1 = Math.min(LW, (int) Math.ceil(Math.max(aj, bj) + lim) - nj0 + 1);
                if (y0 >= y1 || x0 >= x1) continue;
                float di = bi - ai, dj = bj - aj;
                float l2 = di * di + dj * dj;
                for (int y = y0; y < y1; y++) {
                    float pi = ni0 + y + 0.5f;
                    for (int x = x0; x < x1; x++) {
                        float pj = nj0 + x + 0.5f;
                        float t = l2 > 0f ? ((pi - ai) * di + (pj - aj) * dj) / l2 : 0f;
                        t = Math.max(0f, Math.min(1f, t));
                        float qi = ai + t * di - pi, qj = aj + t * dj - pj;
                        float hw = r.halfWidth[k] + (r.halfWidth[k + 1] - r.halfWidth[k]) * t;
                        float out = Math.max(0f, (float) Math.sqrt(qi * qi + qj * qj) * RES - hw);
                        if (out >= NEAR_MAX) continue;
                        if (d == null) {
                            d = new float[LH * LW];
                            lv = new float[LH * LW];
                            java.util.Arrays.fill(d, NEAR_MAX);
                        }
                        int p = y * LW + x;
                        if (out < d[p]) {
                            d[p] = out;
                            lv[p] = r.level[k] + (r.level[k + 1] - r.level[k]) * t;
                        }
                    }
                }
            }
        }
        if (d == null) return null;
        float[] near = new float[H * W], dist = new float[H * W], level = new float[H * W];
        for (int y = 0; y < H; y++) {
            // block centre in native-pixel units, relative to the lattice (node centres at n + 0.5)
            float u = ExactPlaces.pixel(i0 + y, scale, ni0);
            int a = Math.max(0, Math.min(LH - 2, (int) Math.floor(u)));
            float fa = Math.max(0f, Math.min(1f, u - a));
            for (int x = 0; x < W; x++) {
                float v = ExactPlaces.pixel(j0 + x, scale, nj0);
                int b = Math.max(0, Math.min(LW - 2, (int) Math.floor(v)));
                float fb = Math.max(0f, Math.min(1f, v - b));
                int q = a * LW + b;
                float w00 = (1 - fa) * (1 - fb), w01 = (1 - fa) * fb, w10 = fa * (1 - fb), w11 = fa * fb;
                float dd = d[q] * w00 + d[q + 1] * w01 + d[q + LW] * w10 + d[q + LW + 1] * w11;
                int o = y * W + x;
                dist[o] = Math.min(NEAR_MAX, dd);
                if (dd >= NEAR_MAX) continue;
                near[o] = (float) Math.exp(-dd / NEAR_FOLD) * (1f - dd / NEAR_MAX);
                // the level, over the nodes a river is near to
                if (d[q] >= NEAR_MAX) w00 = 0f;
                if (d[q + 1] >= NEAR_MAX) w01 = 0f;
                if (d[q + LW] >= NEAR_MAX) w10 = 0f;
                if (d[q + LW + 1] >= NEAR_MAX) w11 = 0f;
                float ws = w00 + w01 + w10 + w11;
                if (ws > 0f) level[o] = (lv[q] * w00 + lv[q + 1] * w01 + lv[q + LW] * w10 + lv[q + LW + 1] * w11) / ws;
                else dist[o] = NEAR_MAX;
            }
        }
        return new float[][]{near, dist, level};
    }

    /**
     * Closed basins, blended bilinearly between drainage cell centres so their margins wander with
     * the ground rather than follow cell edges: {weight, floor}.
     */
    static float[][] basins(int H, int W, int i0, int j0, int scale, HydroNetwork hydro) {
        Map<Long, HydroNetwork.Cell> cells = new HashMap<>();
        float[] w = null, floor = null;
        for (int y = 0; y < H; y++) {
            double u = ExactPlaces.on() ? (i0 + y + 0.5) / scale / HydroNetwork.CELL - 0.5
                    : ((i0 + y + 0.5f) / scale) / HydroNetwork.CELL - 0.5f;
            int a0 = (int) Math.floor(u);
            float fa = (float) (u - a0);
            for (int x = 0; x < W; x++) {
                double v = ExactPlaces.on() ? (j0 + x + 0.5) / scale / HydroNetwork.CELL - 0.5
                        : ((j0 + x + 0.5f) / scale) / HydroNetwork.CELL - 0.5f;
                int b0 = (int) Math.floor(v);
                float fb = (float) (v - b0);
                float sw = 0f, sf = 0f;
                for (int da = 0; da <= 1; da++) {
                    for (int db = 0; db <= 1; db++) {
                        long key = ((long) (a0 + da) << 32) ^ ((b0 + db) & 0xffffffffL);
                        HydroNetwork.Cell c = cells.get(key);
                        if (c == null) {
                            c = hydro.cell(a0 + da, b0 + db);
                            cells.put(key, c);
                        }
                        if (!c.is(HydroNetwork.ENDORHEIC) || c.is(HydroNetwork.SEA)) continue;
                        float wt = (da == 0 ? 1f - fa : fa) * (db == 0 ? 1f - fb : fb);
                        sw += wt;
                        sf += wt * c.p5();
                    }
                }
                if (sw <= 0f) continue;
                if (w == null) {
                    w = new float[H * W];
                    floor = new float[H * W];
                }
                w[y * W + x] = sw;
                floor[y * W + x] = sf / sw;
            }
        }
        return w == null ? null : new float[][]{w, floor};
    }

    private static float maxOf(float[] a) {
        float m = 0f;
        for (float v : a) m = Math.max(m, v);
        return m;
    }
}
