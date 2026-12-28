package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;
import com.github.xandergos.terraindiffusionmc.hydro.RiverRouter;
import com.github.xandergos.terraindiffusionmc.world.ExactPlaces;
import com.github.xandergos.terraindiffusionmc.world.WorldRock;
import com.github.xandergos.terraindiffusionmc.world.WorldShapes;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockCountry;

/**
 * Walking-scale ground of worlds with {@link com.github.xandergos.terraindiffusionmc.world.WorldGround#DRAINAGE}
 * ground: gullies that grow where water gathers, instead of the evenly spaced stripes of
 * {@link ReliefDetail}.
 *
 * <p>Gullies are drawn as the paths water takes down the 30 m ground: a gully heads in a concave
 * hollow some way below the crest, where the flow off the slope above gathers, with a steep
 * headcut; it runs down the line of steepest descent (wandering a little), so gullies heading in
 * the same hollow or in neighbouring ones run together and join, and side gullies join the main
 * one where their hollows meet. It deepens and widens downstream and where the ground converges,
 * and where the slope eases out at its foot it shallows out and spreads a small fan of the
 * sediment it carried. The spurs between are left as they are: broad and smooth. How many gullies
 * head on a slope follows how easily the ground erodes: soft sediment, volcanic ash and sandstone
 * under a semi-arid climate (sparse plants, rare heavy storms) gully most; humid, forested slopes,
 * granite, wet karst and frozen ground very little.
 *
 * <p>Every gully is a function of its head alone, and the heads lie on a fixed grid in world
 * metres; the 30 m ground and the climate are read from a window of native pixels wide enough to
 * hold every gully that can reach the tile, so tiles join seamlessly.
 *
 * <p>The shape is laid on the finished ground after the rivers are cut, and fades out towards
 * rivers, lakes and the sea, so no water level, shore or channel moves.
 */
final class GroundDetail {
    private GroundDetail() {
    }

    private static final float RES = WorldPipelineModelConfig.nativeResolution();
    /** Longest gully (m) and longest fan beyond its end (m). */
    private static final float MAX_LEN = 300f, MAX_FAN = 45f;
    /** Spacing of the grid of possible gully heads (m). */
    private static final float HEAD_GRID = 20f;
    /** Radius (m) of the ring that tells how high a point stands on its slope. */
    private static final float POS_R = 80f;
    /** Native pixels of ground needed around a tile. */
    static final int HALO_NATIVE = (int) Math.ceil((MAX_LEN + MAX_FAN + 12f + POS_R + 25f + 20f) / RES) + 4;
    /** Trace step (m). */
    private static final float STEP = 2.5f;

    /** Diagnostics (system property td.ground.debug): the layers of the last tile, see {@link #apply}. */
    private static final boolean DEBUG = Boolean.getBoolean("td.ground.debug");
    static volatile float[] lastDebug;
    /** Diagnostics: nanoseconds spent per phase (lattice, gullies, rock, water, field window, tiles, final pass). */
    static final long[] TIMES = new long[7];

    /** A fresh array for the diagnostic layers of the next tile, or null when not asked for. */
    static float[] debugSink() {
        return DEBUG ? (lastDebug = new float[0]) : null;
    }

    /** Bends the paths a little, the same way for every path passing a point. */
    private static final FastNoiseLite WIGGLE = noise(61_231);
    /** Regional patchiness (~1.5 km): some slopes are gullied, the next much less. */
    private static final FastNoiseLite PATCH = noise(62_417);

    private static FastNoiseLite noise(int seed) {
        FastNoiseLite n = new FastNoiseLite(seed);
        n.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        n.SetFrequency(1f);
        n.SetFractalType(FastNoiseLite.FractalType.FBm);
        n.SetFractalOctaves(2);
        return n;
    }

    /** Native elevation (m) and climate (4 channels) over a window, read at any world position. */
    static final class Field {
        final float[] elev, clim;
        final int i0, j0, h, w;

        /**
         * @param elev  (h, w) native elevation starting at native pixel (i0, j0)
         * @param clim  (4, h, w) native climate (temperature, seasonality, precipitation, its
         *              variability), or null
         */
        Field(float[] elev, float[] clim, int i0, int j0, int h, int w) {
            this.elev = elev;
            this.clim = clim;
            this.i0 = i0;
            this.j0 = j0;
            this.h = h;
            this.w = w;
        }

        /**
         * Elevation (m) at world metres (x east, z south), as the bicubic upsampling of the tiles
         * gives it at block centres.
         */
        float at(double x, double z) {
            double u = z / RES - 0.5 - i0, v = x / RES - 0.5 - j0;
            int r0 = (int) Math.floor(u), c0 = (int) Math.floor(v);
            float tr = (float) (u - r0), tc = (float) (v - c0);
            float wr0, wr1, wr2, wr3, wc0, wc1, wc2, wc3;
            {
                float t2 = tr * tr, t3 = t2 * tr;
                wr0 = 0.5f * (-t3 + 2f * t2 - tr);
                wr1 = 0.5f * (3f * t3 - 5f * t2 + 2f);
                wr2 = 0.5f * (-3f * t3 + 4f * t2 + tr);
                wr3 = 0.5f * (t3 - t2);
            }
            {
                float t2 = tc * tc, t3 = t2 * tc;
                wc0 = 0.5f * (-t3 + 2f * t2 - tc);
                wc1 = 0.5f * (3f * t3 - 5f * t2 + 2f);
                wc2 = 0.5f * (-3f * t3 + 4f * t2 + tc);
                wc3 = 0.5f * (t3 - t2);
            }
            int ca = clampC(c0 - 1), cb = clampC(c0), cc = clampC(c0 + 1), cd = clampC(c0 + 2);
            float v0 = row(clampR(r0 - 1), ca, cb, cc, cd, wc0, wc1, wc2, wc3);
            float v1 = row(clampR(r0), ca, cb, cc, cd, wc0, wc1, wc2, wc3);
            float v2 = row(clampR(r0 + 1), ca, cb, cc, cd, wc0, wc1, wc2, wc3);
            float v3 = row(clampR(r0 + 2), ca, cb, cc, cd, wc0, wc1, wc2, wc3);
            return wr0 * v0 + wr1 * v1 + wr2 * v2 + wr3 * v3;
        }

        /**
         * Elevation and its gradient at world metres, from the same bicubic as {@link #at}: writes
         * the elevation (m), d/dx and d/dz (m per m) into {@code out[0..2]} and returns the elevation.
         */
        float atGrad(double x, double z, float[] out) {
            double u = z / RES - 0.5 - i0, v = x / RES - 0.5 - j0;
            int r0 = (int) Math.floor(u), c0 = (int) Math.floor(v);
            float tr = (float) (u - r0), tc = (float) (v - c0);
            float t2 = tr * tr, t3 = t2 * tr;
            float wr0 = 0.5f * (-t3 + 2f * t2 - tr), wr1 = 0.5f * (3f * t3 - 5f * t2 + 2f);
            float wr2 = 0.5f * (-3f * t3 + 4f * t2 + tr), wr3 = 0.5f * (t3 - t2);
            float dr0 = 0.5f * (-3f * t2 + 4f * tr - 1f), dr1 = 0.5f * (9f * t2 - 10f * tr);
            float dr2 = 0.5f * (-9f * t2 + 8f * tr + 1f), dr3 = 0.5f * (3f * t2 - 2f * tr);
            t2 = tc * tc;
            t3 = t2 * tc;
            float wc0 = 0.5f * (-t3 + 2f * t2 - tc), wc1 = 0.5f * (3f * t3 - 5f * t2 + 2f);
            float wc2 = 0.5f * (-3f * t3 + 4f * t2 + tc), wc3 = 0.5f * (t3 - t2);
            float dc0 = 0.5f * (-3f * t2 + 4f * tc - 1f), dc1 = 0.5f * (9f * t2 - 10f * tc);
            float dc2 = 0.5f * (-9f * t2 + 8f * tc + 1f), dc3 = 0.5f * (3f * t2 - 2f * tc);
            int ca = clampC(c0 - 1), cb = clampC(c0), cc = clampC(c0 + 1), cd = clampC(c0 + 2);
            float val = 0f, ddx = 0f, ddz = 0f;
            for (int k = 0; k < 4; k++) {
                int o = clampR(r0 - 1 + k) * w;
                float a = elev[o + ca], b = elev[o + cb], c = elev[o + cc], d = elev[o + cd];
                float rv = wc0 * a + wc1 * b + wc2 * c + wc3 * d;
                float rd = dc0 * a + dc1 * b + dc2 * c + dc3 * d;
                float wr = k == 0 ? wr0 : k == 1 ? wr1 : k == 2 ? wr2 : wr3;
                float dr = k == 0 ? dr0 : k == 1 ? dr1 : k == 2 ? dr2 : dr3;
                val += wr * rv;
                ddx += wr * rd;
                ddz += dr * rv;
            }
            out[0] = val;
            out[1] = ddx / RES;
            out[2] = ddz / RES;
            return val;
        }

        /** Whether the ground at world metres is read from real pixels (not the clamped edge). */
        boolean inside(double x, double z) {
            double u = z / RES - 0.5 - i0, v = x / RES - 0.5 - j0;
            return u >= 1.0 && v >= 1.0 && u < h - 3 && v < w - 3;
        }

        private float row(int r, int ca, int cb, int cc, int cd, float w0, float w1, float w2, float w3) {
            int o = r * w;
            return w0 * elev[o + ca] + w1 * elev[o + cb] + w2 * elev[o + cc] + w3 * elev[o + cd];
        }

        private int clampR(int r) {
            return Math.max(0, Math.min(h - 1, r));
        }

        private int clampC(int c) {
            return Math.max(0, Math.min(w - 1, c));
        }

        /** Climate channel {@code ch} at world metres, bilinear. */
        float climate(int ch, double x, double z, float fallback) {
            if (clim == null) return fallback;
            double u = z / RES - 0.5 - i0, v = x / RES - 0.5 - j0;
            int r0 = (int) Math.floor(u), c0 = (int) Math.floor(v);
            float tr = (float) (u - r0), tc = (float) (v - c0);
            int o = ch * h * w;
            int ra = clampR(r0), rb = clampR(r0 + 1), ca = clampC(c0), cb = clampC(c0 + 1);
            float a = clim[o + ra * w + ca] * (1f - tc) + clim[o + ra * w + cb] * tc;
            float b = clim[o + rb * w + ca] * (1f - tc) + clim[o + rb * w + cb] * tc;
            return a * (1f - tr) + b * tr;
        }
    }

    /**
     * Replaces the striped gullies of a window of finished ground (rivers already cut) with
     * drainage gullies.
     *
     * @param ground    (H2, W2) finished ground (m), changed in place; its first pixel is block (z0, x0)
     * @param preCarve  the same ground before the rivers were cut
     * @param noGully   the ground before the rivers were cut as it would be without the striped gullies
     * @param water     the carver's water per pixel, or null
     * @param router    the world's rivers, or null
     * @param debug     if not null, 4 * H2 * W2 floats receiving the incision, the fans, the fade
     *                  by water and the striped gullies taken away
     */
    static void apply(float[] ground, float[] preCarve, float[] noGully, short[] water, Field field,
                      RiverRouter router, int H2, int W2, int z0, int x0, int scale, long stamp, float[] debug) {
        apply(ground, preCarve, noGully, water, field, router, H2, W2, z0, x0, scale, stamp, debug, null);
    }

    /** The hills over a tile: what they change (m) given how far the rivers cut its blocks and the lowest they may go by the water. */
    interface Hills {
        float[] change(float[] cut, float[] level);
    }

    /**
     * As above; {@code hills}, if not null, is the shape {@link HillRelief} gives the ground (m of change per block),
     * laid on instead of the traced gullies and their fans.
     */
    static void apply(float[] ground, float[] preCarve, float[] noGully, short[] water, Field field,
                      RiverRouter router, int H2, int W2, int z0, int x0, int scale, long stamp, float[] debug, Hills hills) {
        float bm = RES / scale;
        int n = H2 * W2;
        if (debug != null) debug = lastDebug = new float[4 * n];
        float[] cut = new float[n];
        float[] fan = new float[n];
        // world metres of the window's block centres
        double wx0 = (x0 + 0.5) * bm, wz0 = (z0 + 0.5) * bm;
        double wx1 = (x0 + W2 - 0.5) * bm, wz1 = (z0 + H2 - 0.5) * bm;

        long t0 = System.nanoTime();
        Lattice lat = new Lattice(field, wx0 - MAX_LEN - MAX_FAN - 40.0, wz0 - MAX_LEN - MAX_FAN - 40.0,
                wx1 + MAX_LEN + MAX_FAN + 40.0, wz1 + MAX_LEN + MAX_FAN + 40.0);
        long t1 = System.nanoTime();
        if (hills == null) traceGullies(field, lat, cut, fan, H2, W2, wx0, wz0, wx1, wz1, bm, stamp);
        long t2 = System.nanoTime();
        float[] rock = new float[n];
        if (hills == null) placeOutcrops(field, lat, rock, H2, W2, wx0, wz0, wx1, wz1, bm);
        // (with the hills, the talus of the cliffs is {@link Talus})
        if (hills == null) placeTalus(field, lat, rock, H2, W2, wx0, wz0, wx1, wz1, bm);
        long t3 = System.nanoTime();

        float[] fade = new float[n];
        float[] floorMin = new float[n];
        waterFade(fade, floorMin, preCarve, water, router, H2, W2, z0, x0, scale, bm);
        long t4 = System.nanoTime();
        TIMES[0] += t1 - t0;
        TIMES[1] += t2 - t1;
        TIMES[2] += t3 - t2;
        TIMES[3] += t4 - t3;
        TIMES[5]++;

        float[] hill = null;
        if (hills != null) {
            float[] dug = new float[n];
            for (int p = 0; p < n; p++) dug[p] = ground[p] - preCarve[p];
            hill = hills.change(dug, floorMin);
            // the wall of a gorge is a hillside like any other: only the water, its banks and its flood plain are left
            for (int p = 0; p < n; p++) {
                if (fade[p] < 1f && floorMin[p] > -1e6f && (water == null || water[p] == RiverCarver.NO_WATER)) {
                    fade[p] = Math.max(fade[p], smoothstep(1.5f * bm, 5f * bm, ground[p] - floorMin[p] + 1f));
                }
            }
        }

        long t5 = System.nanoTime();
        float[] tex = hill == null ? unevenness(H2, W2, z0, x0, bm) : null;
        for (int p = 0; p < n; p++) {
            float pre = preCarve[p];
            float f = fade[p];
            if (pre <= 0f) f = 0f;
            else f *= smoothstep(0.5f, 4f, Math.min(pre, ground[p]));
            float delta = (noGully[p] - pre) + Math.max(fan[p], rock[p]) - cut[p];
            if (hill != null) delta += hill[p];
            else if (f > 0f) delta += slopeTexture(noGully, tex, p, H2, W2, bm);
            // ground at or below sea level (sea floor, low lake and river beds) is left as it is
            if (f > 0f && ground[p] > 0f) {
                float g0 = ground[p];
                float g = g0 + f * delta;
                if (g < g0) g = Math.max(g, Math.min(g0, floorMin[p]));
                ground[p] = Math.max(0f, g);
            }
            if (debug != null) {
                debug[p] = cut[p];
                debug[n + p] = Math.max(fan[p], rock[p]);
                debug[2 * n + p] = f;
                debug[3 * n + p] = noGully[p] - pre;
            }
        }
        TIMES[6] += System.nanoTime() - t5;
    }

    /**
     * How readily the ground gullies and the rock stands out, on a lattice of {@link #LAT} metres
     * fixed in the world, read bilinearly (the rock and climate change over kilometres).
     */
    private static final class Lattice {
        static final double LAT = 64.0;
        final int a0, b0, na, nb;
        final float[] ero, hard;

        Lattice(Field f, double x0, double z0, double x1, double z1) {
            a0 = (int) Math.floor(x0 / LAT);
            b0 = (int) Math.floor(z0 / LAT);
            na = (int) Math.floor(x1 / LAT) + 2 - a0;
            nb = (int) Math.floor(z1 / LAT) + 2 - b0;
            ero = new float[na * nb];
            hard = new float[na * nb];
            for (int b = 0; b < nb; b++) {
                for (int a = 0; a < na; a++) {
                    double x = (a0 + a) * LAT, z = (b0 + b) * LAT;
                    BiomeClassifier.Province prov = RockCountry.at(x, WorldRock.history() ? f.at(x, z) : 0f, z, 40);
                    float p = Math.max(0f, f.climate(2, x, z, 600f));
                    float t = f.climate(0, x, z, 10f);
                    float pcv = f.climate(3, x, z, 50f);
                    ero[b * na + a] = erodibility(prov, p, t, pcv, x, z);
                    hard[b * na + a] = hardness(prov, p);
                }
            }
        }

        float ero(double x, double z) {
            return sample(ero, x, z);
        }

        float hard(double x, double z) {
            return sample(hard, x, z);
        }

        private float sample(float[] g, double x, double z) {
            double u = x / LAT - a0, v = z / LAT - b0;
            int a = (int) Math.floor(u), b = (int) Math.floor(v);
            if (a < 0 || b < 0 || a + 1 >= na || b + 1 >= nb) return 0f;
            float tu = (float) (u - a), tv = (float) (v - b);
            int o = b * na + a;
            float top = g[o] * (1f - tu) + g[o + 1] * tu;
            float bot = g[o + na] * (1f - tu) + g[o + na + 1] * tu;
            return top * (1f - tv) + bot * tv;
        }
    }

    // ------------------------------------------------------------------------------------------
    // gullies

    /** No gully heads in this grid cell. */
    private static final float[] NO_GULLY = new float[0];
    /** Most gullies (and empty head cells) remembered between tiles. */
    private static final int CACHE_MAX = 120_000;
    private static long cacheStamp = Long.MIN_VALUE;
    /**
     * Gullies traced for neighbouring tiles, by head cell: each is a function of its head alone,
     * so the tiles around share them instead of tracing them again. Packed as (vertex count, fan
     * depth, then x, z (see {@link #from}), depth, half width per vertex). Only gullies traced wholly over real
     * pixels are kept.
     */
    private static final java.util.LinkedHashMap<Long, float[]> CACHE = WorldCaches.kept(new java.util.LinkedHashMap<Long, float[]>(1 << 16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(java.util.Map.Entry<Long, float[]> e) {
            return size() > CACHE_MAX;
        }
    });

    /** Where the remembered vertices of a gully heading in grid row or column {@code cell} are counted from (m). */
    private static double from(int cell) {
        return ExactPlaces.on() ? cell * (double) HEAD_GRID : 0.0;
    }

    private static float[] cached(long key, long stamp) {
        synchronized (CACHE) {
            if (stamp != cacheStamp) {
                CACHE.clear();
                cacheStamp = stamp;
                return null;
            }
            return CACHE.get(key);
        }
    }

    private static void remember(long key, long stamp, float[] g) {
        synchronized (CACHE) {
            if (stamp == cacheStamp) CACHE.put(key, g);
        }
    }

    private static void traceGullies(Field field, Lattice lat, float[] cut, float[] fan, int H2, int W2,
                                     double wx0, double wz0, double wx1, double wz1, float bm, long stamp) {
        double reach = MAX_LEN + MAX_FAN + 12.0;
        int a0 = (int) Math.floor((wx0 - reach) / HEAD_GRID), a1 = (int) Math.floor((wx1 + reach) / HEAD_GRID);
        int b0 = (int) Math.floor((wz0 - reach) / HEAD_GRID), b1 = (int) Math.floor((wz1 + reach) / HEAD_GRID);
        int maxSteps = (int) (MAX_LEN / STEP);
        double[] px = new double[maxSteps + 3], pz = new double[maxSteps + 3];
        float[] pd = new float[maxSteps + 3], pw = new float[maxSteps + 3];
        java.util.HashMap<Long, Float> scores = new java.util.HashMap<>();
        for (int b = b0; b <= b1; b++) {
            for (int a = a0; a <= a1; a++) {
                long key = ((long) a << 32) ^ (b & 0xFFFFFFFFL);
                float[] g = cached(key, stamp);
                if (g == null) {
                    g = gullyAt(field, lat, a, b, px, pz, pd, pw, maxSteps, bm, scores);
                    if (g == null) continue;   // not wholly over real pixels: traced again next time
                    remember(key, stamp, g);
                }
                if (g == NO_GULLY) continue;
                int m = (int) g[0];
                double fromX = from(a), fromZ = from(b);
                for (int k = 0; k < m; k++) {
                    px[k] = fromX + g[2 + 4 * k];
                    pz[k] = fromZ + g[3 + 4 * k];
                    pd[k] = g[4 + 4 * k];
                    pw[k] = g[5 + 4 * k];
                }
                rasterCut(cut, px, pz, pd, pw, m, H2, W2, wx0, wz0, bm);
                // a fan where it ran out on gentle ground
                if (g[1] > 0f) {
                    rasterFan(fan, px[m - 1], pz[m - 1], (float) (px[m - 1] - px[m - 2]), (float) (pz[m - 1] - pz[m - 2]), g[1],
                            H2, W2, wx0, wz0, bm);
                }
            }
        }
    }

    /** Heads closer than this (m) to a stronger head give way to it: gullies do not run side by side. */
    private static final float HEAD_SPACING = 46f;

    /**
     * How strongly a gully wants to head in grid cell (a, b): below 1 it is a candidate (the lower
     * the stronger), {@link Float#POSITIVE_INFINITY} if not, NaN if the field cannot tell. A function
     * of the cell alone. {@code hd} receives the head position.
     */
    private static float headScore(Field field, Lattice lat, int a, int b, double[] hd, float[] gr) {
        long h = hash(a, b, 0x6A11E7);
        double hx = (a + 0.1 + 0.8 * unit(h)) * HEAD_GRID, hz = (b + 0.1 + 0.8 * unit(h >>> 20)) * HEAD_GRID;
        hd[0] = hx;
        hd[1] = hz;
        float draw = (float) unit(h >>> 40);
        if (!field.inside(hx - POS_R - 25, hz - POS_R - 25) || !field.inside(hx + POS_R + 25, hz + POS_R + 25)) {
            return Float.NaN;
        }
        float rho = lat.ero(hx, hz);
        if (draw >= rho) return Float.POSITIVE_INFINITY;
        float e = field.atGrad(hx, hz, gr);
        if (e < 4f) return Float.POSITIVE_INFINITY;
        float gx = gr[1], gz = gr[2];
        float s = (float) Math.sqrt(gx * gx + gz * gz);
        if (s < 0.12f || s > 1.5f) return Float.POSITIVE_INFINITY;
        float p = rho * smoothstep(0.12f, 0.3f, s);
        if (draw >= p) return Float.POSITIVE_INFINITY;
        // a hollow: the ground across the slope rises on both sides
        float nx = -gz / s, nz = gx / s;
        float rr = 22f;
        float across = 0.5f * (field.at(hx + rr * nx, hz + rr * nz) + field.at(hx - rr * nx, hz - rr * nz)) - e;
        p *= smoothstep(0.03f, 0.12f, across / (rr * s));
        if (draw >= p) return Float.POSITIVE_INFINITY;
        // below the crest: the head stands well down from the ground around it
        float sum = 0f, mx = -1e9f, mn = 1e9f;
        for (int k = 0; k < 8; k++) {
            double ang = k * Math.PI / 4;
            float v = field.at(hx + POS_R * Math.cos(ang), hz + POS_R * Math.sin(ang));
            sum += v;
            mx = Math.max(mx, v);
            mn = Math.min(mn, v);
        }
        float pos = (e - sum / 8f) / Math.max(3f, 0.5f * (mx - mn));
        p *= smoothstep(0.3f, -0.1f, pos);
        if (draw >= p) return Float.POSITIVE_INFINITY;
        return draw / p;
    }

    /**
     * The gully heading in grid cell (a, b): {@link #NO_GULLY} if none, or null if it could not be
     * traced wholly over real pixels of this field. A head gives way to any stronger head within
     * {@link #HEAD_SPACING}, so neighbouring hollows do not send down twin gullies side by side.
     */
    private static float[] gullyAt(Field field, Lattice lat, int a, int b, double[] px, double[] pz, float[] pd,
                                   float[] pw, int maxSteps, float bm, java.util.HashMap<Long, Float> scores) {
        double[] hd = new double[2];
        float[] gr = new float[3];
        float sc = headScore(field, lat, a, b, hd, gr);
        if (Float.isNaN(sc)) return null;
        if (!(sc < 1f)) return NO_GULLY;
        double hx = hd[0], hz = hd[1];
        int rad = (int) Math.ceil(HEAD_SPACING / HEAD_GRID);
        for (int db = -rad; db <= rad; db++) {
            for (int da = -rad; da <= rad; da++) {
                if (da == 0 && db == 0) continue;
                long nk = ((long) (a + da) << 32) ^ ((b + db) & 0xFFFFFFFFL);
                Float o = scores.get(nk);
                double ox, oz;
                long hn = hash(a + da, b + db, 0x6A11E7);
                ox = (a + da + 0.1 + 0.8 * unit(hn)) * HEAD_GRID;
                oz = (b + db + 0.1 + 0.8 * unit(hn >>> 20)) * HEAD_GRID;
                double ddx = ox - hx, ddz = oz - hz;
                if (ddx * ddx + ddz * ddz >= HEAD_SPACING * HEAD_SPACING) continue;
                if (o == null) {
                    o = headScore(field, lat, a + da, b + db, hd, gr);
                    scores.put(nk, o);
                }
                if (Float.isNaN(o)) return null;
                if (o < sc || (o == sc && (da < 0 || (da == 0 && db < 0)))) return NO_GULLY;
            }
        }
        long h = hash(a, b, 0x6A11E7);
        float rho = lat.ero(hx, hz);
        // depth of this gully: irregular, from gullies a block deep to deep ones in soft ground
        float depthRnd = 0.45f + 1.25f * (float) Math.pow(unit(h >>> 3), 1.6);
        float dHead = (2.2f + 4.5f * rho) * depthRnd;
        int m = trace(field, hx, hz, dHead, px, pz, pd, pw, maxSteps, bm);
        if (m < 0) return null;
        if (m < 2) return NO_GULLY;
        float[] g = new float[2 + 4 * m];
        double fromX = from(a), fromZ = from(b);
        g[0] = m;
        g[1] = pd[m + 1];
        for (int k = 0; k < m; k++) {
            g[2 + 4 * k] = (float) (px[k] - fromX);
            g[3 + 4 * k] = (float) (pz[k] - fromZ);
            g[4 + 4 * k] = pd[k];
            g[5 + 4 * k] = pw[k];
        }
        return g;
    }

    /**
     * Traces a gully from its head down the ground. Fills the vertices (x, z, depth, half width)
     * and returns how many (-1 if it ran off the real pixels of the field); {@code pd[m + 1]} is
     * the deepest depth if the gully ran out on gentle ground (a fan is laid there), else 0.
     */
    private static int trace(Field f, double hx, double hz, float dHead, double[] px, double[] pz, float[] pd,
                             float[] pw, int maxSteps, float bm) {
        double x = hx, z = hz;
        float s = 0f;
        float prevFloor = Float.MAX_VALUE;
        float conv = 1f, dMax = 0f;
        int m = 0;
        boolean ranOut = false;
        float dirX = 0f, dirZ = 0f;
        float[] gr = new float[3];
        float wv = 1f;
        for (int k = 0; k <= maxSteps; k++) {
            if (!f.inside(x - 20, z - 20) || !f.inside(x + 20, z + 20)) return -1;
            float e = f.atGrad(x, z, gr);
            float gx = gr[1];
            float gz = gr[2];
            float slope = (float) Math.sqrt(gx * gx + gz * gz);
            if (e < 1.5f || slope < 1e-4f) break;
            float ux = -gx / slope, uz = -gz / slope;
            // convergence of the ground across the path: deeper and wider in the valley line
            // (read every other step: it changes slowly)
            if ((k & 1) == 0) {
                float rr = 15f;
                float across = 0.5f * (f.at(x - rr * uz, z + rr * ux) + f.at(x + rr * uz, z - rr * ux)) - e;
                float c = Math.max(0.75f, Math.min(1.5f, 1f + 4f * across / (rr * Math.max(slope, 0.05f))));
                conv += 0.28f * (c - conv);
            }

            float head = smoothstep(0f, 7f, s);
            float grow = 0.55f + 0.75f * (float) Math.sqrt(Math.min(s, 260f) / 260f);
            float gentle = smoothstep(0.045f, 0.2f, slope);
            float end = smoothstep(MAX_LEN, MAX_LEN - 70f, s);
            float d = dHead * head * grow * gentle * end * conv;
            // the floor never rises downstream (no closed hollows); it may be cut a little deeper
            float floor = e - d;
            if (k > 0 && floor > prevFloor - 0.02f * STEP) {
                floor = prevFloor - 0.02f * STEP;
                d = e - floor;
                if (d > 1.6f * dHead + 2f) break;
            }
            prevFloor = floor;
            dMax = Math.max(dMax, d);
            px[m] = ExactPlaces.of(x);
            pz[m] = ExactPlaces.of(z);
            pd[m] = d;
            // the width wanders along the gully: narrow slots, wider bays where the sides slumped
            if ((k & 1) == 0) {
                wv = 0.7f + 0.6f * (0.5f + 0.5f * WIGGLE.at(ExactPlaces.of(x / 28.0) + 71.3f, ExactPlaces.of(z / 28.0) - 13.9f));
            }
            pw[m] = Math.max(0.8f * bm, (1.35f * d + 0.012f * s + 0.6f) * wv);
            m++;
            if (slope < 0.05f && s > 20f) {
                ranOut = true;
                break;
            }
            if (d <= 0.05f && k > 8) break;
            // wander a little, the same for every path through this point
            float ang = 0.45f * WIGGLE.at(x / 45.0, z / 45.0);
            float ca = (float) Math.cos(ang), sa = (float) Math.sin(ang);
            float vx = ux * ca - uz * sa, vz = ux * sa + uz * ca;
            if (k > 0) {
                vx = 0.6f * vx + 0.4f * dirX;
                vz = 0.6f * vz + 0.4f * dirZ;
                float l = (float) Math.sqrt(vx * vx + vz * vz);
                vx /= l;
                vz /= l;
            }
            dirX = vx;
            dirZ = vz;
            x += vx * STEP;
            z += vz * STEP;
            s += STEP;
        }
        pd[m + 1] = ranOut && dMax > 1.2f && m > 10 ? dMax : 0f;
        return m;
    }

    /** Cuts the gully's cross profile along its path into {@code cut} (largest wins). */
    private static void rasterCut(float[] cut, double[] px, double[] pz, float[] pd, float[] pw, int m,
                                  int H2, int W2, double wx0, double wz0, float bm) {
        for (int k = 0; k + 1 < m; k++) {
            double ax = px[k], az = pz[k], bx = px[k + 1], bz = pz[k + 1];
            float wmax = Math.max(pw[k], pw[k + 1]);
            if (Math.max(pd[k], pd[k + 1]) <= 0.02f) continue;
            int c0 = (int) Math.floor((ExactPlaces.of(Math.min(ax, bx) - wmax) - wx0) / bm);
            int c1 = (int) Math.ceil((ExactPlaces.of(Math.max(ax, bx) + wmax) - wx0) / bm);
            int r0 = (int) Math.floor((ExactPlaces.of(Math.min(az, bz) - wmax) - wz0) / bm);
            int r1 = (int) Math.ceil((ExactPlaces.of(Math.max(az, bz) + wmax) - wz0) / bm);
            if (c1 < 0 || r1 < 0 || c0 >= W2 || r0 >= H2) continue;
            c0 = Math.max(0, c0);
            r0 = Math.max(0, r0);
            c1 = Math.min(W2 - 1, c1);
            r1 = Math.min(H2 - 1, r1);
            float dx = (float) (bx - ax), dz = (float) (bz - az);
            float l2 = dx * dx + dz * dz;
            for (int r = r0; r <= r1; r++) {
                double z = ExactPlaces.of(wz0 + r * bm);
                for (int c = c0; c <= c1; c++) {
                    double x = ExactPlaces.of(wx0 + c * bm);
                    float t = l2 > 0f ? ((float) (x - ax) * dx + (float) (z - az) * dz) / l2 : 0f;
                    t = Math.max(0f, Math.min(1f, t));
                    float qx = (float) (ExactPlaces.of(ax + t * dx) - x), qz = (float) (ExactPlaces.of(az + t * dz) - z);
                    float dist = (float) Math.sqrt(qx * qx + qz * qz);
                    float w = pw[k] + t * (pw[k + 1] - pw[k]);
                    if (dist >= w) continue;
                    float d = pd[k] + t * (pd[k + 1] - pd[k]);
                    float v = d * (1f - smoothstep(0f, 1f, dist / w));
                    int p = r * W2 + c;
                    if (v > cut[p]) cut[p] = v;
                }
            }
        }
    }

    /** A small fan of sediment spreading down from where a gully ran out (largest wins). */
    private static void rasterFan(float[] fan, double ex, double ez, float dx, float dz, float dMax,
                                  int H2, int W2, double wx0, double wz0, float bm) {
        float l = (float) Math.sqrt(dx * dx + dz * dz);
        if (l <= 0f) return;
        dx /= l;
        dz /= l;
        float len = Math.max(12f, Math.min(MAX_FAN, 5f * dMax));
        float h0 = 0.4f * dMax;
        float back = 0.25f * len;
        float ext = len + 2f;
        int c0 = (int) Math.floor((ExactPlaces.of(ex - ext) - wx0) / bm), c1 = (int) Math.ceil((ExactPlaces.of(ex + ext) - wx0) / bm);
        int r0 = (int) Math.floor((ExactPlaces.of(ez - ext) - wz0) / bm), r1 = (int) Math.ceil((ExactPlaces.of(ez + ext) - wz0) / bm);
        if (c1 < 0 || r1 < 0 || c0 >= W2 || r0 >= H2) return;
        c0 = Math.max(0, c0);
        r0 = Math.max(0, r0);
        c1 = Math.min(W2 - 1, c1);
        r1 = Math.min(H2 - 1, r1);
        for (int r = r0; r <= r1; r++) {
            float z = (float) (ExactPlaces.of(wz0 + r * bm) - ez);
            for (int c = c0; c <= c1; c++) {
                float x = (float) (ExactPlaces.of(wx0 + c * bm) - ex);
                float al = x * dx + z * dz, ac = -x * dz + z * dx;
                if (al < -back || al > len) continue;
                float a = Math.max(al, 0f);
                float hw = 0.32f * len * (0.35f + a / len);
                float q = ac / hw;
                if (q * q >= 1f) continue;
                float v = h0 * (float) Math.pow(1f - a / len, 1.5) * (1f - q * q) * (1f - q * q);
                if (al < 0f) v *= smoothstep(-back, 0f, al);
                int p = r * W2 + c;
                if (v > fan[p]) fan[p] = v;
            }
        }
    }

    /**
     * How readily the ground here gullies, 0..1: soft sediment and ash most, granite least; most
     * under a semi-arid climate, little under humid forest or in desert, little in frozen ground;
     * patchy from slope to slope.
     */
    private static float erodibility(BiomeClassifier.Province prov, float p, float t, float pcv, double x, double z) {
        float k;
        switch (prov) {
            case SOFT_SEDIMENT -> k = 1f;
            case VOLCANIC -> k = 0.8f;
            case SANDSTONE -> k = 0.65f;
            case LIMESTONE -> k = 0.4f * (1f - 0.6f * smoothstep(400f, 900f, p));
            case GRANITE -> k = 0.25f;
            default -> k = 0.45f;
        }
        float pEff = p * Math.max(0.45f, Math.min(1.5f, 1f - 0.035f * (t - 10f)));
        // semi-arid peak (~200-500 mm), little under closed vegetation or in true desert
        float lnp = (float) Math.log(Math.max(20f, pEff) / 320f) / 0.7f;
        float clim = 0.08f + 0.92f * (float) Math.exp(-lnp * lnp);
        clim *= 0.8f + 0.4f * smoothstep(30f, 110f, pcv);
        clim *= 1f - 0.7f * smoothstep(2f, -6f, t);
        // above the tree line frost shatters the rock and avalanches and snowmelt scour chutes into it
        clim = Math.max(clim, 0.5f * smoothstep(5f, -1f, t) * smoothstep(250f, 700f, p));
        float patch = 0.35f + 1.0f * smoothstep(-0.35f, 0.45f, PATCH.GetNoise((float) (x / 1500.0), (float) (z / 1500.0)));
        return Math.max(0f, Math.min(0.85f, 0.75f * k * clim * patch));
    }

    /** Slight unevenness of hillsides (~15-40 m): soil creep, slumps, old landslips. */
    private static final FastNoiseLite UNEVEN = noise(63_911);
    private static final FastNoiseLite UNEVEN_WARP = noise(64_133);

    /**
     * Hillsides are never quite planar: a little rise and fall of the ground, a metre or two over
     * a few tens of metres, so the block steps of a slope wander and break up instead of running on
     * as straight, evenly spaced terraces. Gentle ground has its swells already ({@link ReliefDetail}).
     */
    private static float slopeTexture(float[] g, float[] tex, int p, int H2, int W2, float bm) {
        int r = p / W2, c = p % W2;
        if (r == 0 || c == 0 || r == H2 - 1 || c == W2 - 1) {
            r = Math.max(1, Math.min(H2 - 2, r));
            c = Math.max(1, Math.min(W2 - 2, c));
        }
        int q = r * W2 + c;
        float gx = (g[q + 1] - g[q - 1]) / (2f * bm), gz = (g[q + W2] - g[q - W2]) / (2f * bm);
        float slope = (float) Math.sqrt(gx * gx + gz * gz);
        float on = smoothstep(0.1f, 0.35f, slope) * (1f - 0.5f * smoothstep(1.2f, 2f, slope));
        return on * tex[p];
    }

    /**
     * The broad rise and fall laid on hillsides (m) per pixel: noise of ~55 m read on a lattice of
     * whole blocks fixed in the world (about 12 m apart) and interpolated, so it is smooth and cheap.
     */
    private static float[] unevenness(int H2, int W2, int z0, int x0, float bm) {
        int L = Math.max(1, Math.round(12f / bm));
        int la0 = Math.floorDiv(x0, L), lb0 = Math.floorDiv(z0, L);
        int la1 = Math.floorDiv(x0 + W2 - 1, L) + 1, lb1 = Math.floorDiv(z0 + H2 - 1, L) + 1;
        int na = la1 - la0 + 1, nb = lb1 - lb0 + 1;
        float amp = Math.max(1.2f, 0.35f * bm);
        float[] node = new float[na * nb];
        for (int b = 0; b < nb; b++) {
            for (int a = 0; a < na; a++) {
                double mx = ExactPlaces.of((la0 + a) * L * (double) bm), mz = ExactPlaces.of((lb0 + b) * L * (double) bm);
                double wx = ExactPlaces.of(mx + 22f * UNEVEN_WARP.at(mx / 120.0, mz / 120.0));
                double wz = ExactPlaces.of(mz + 22f * UNEVEN_WARP.at(ExactPlaces.of(mx / 120.0) + 37.1f, ExactPlaces.of(mz / 120.0) - 11.7f));
                node[b * na + a] = amp * UNEVEN.at(wx / 55.0, wz / 55.0);
            }
        }
        float[] tex = new float[H2 * W2];
        for (int r = 0; r < H2; r++) {
            int zb = z0 + r;
            int b = Math.floorDiv(zb, L) - lb0;
            float tv = (zb - (b + lb0) * L) / (float) L;
            for (int c = 0; c < W2; c++) {
                int xb = x0 + c;
                int a = Math.floorDiv(xb, L) - la0;
                float tu = (xb - (a + la0) * L) / (float) L;
                int o = b * na + a;
                float top = node[o] + tu * (node[o + 1] - node[o]);
                float bot = node[o + na] + tu * (node[o + na + 1] - node[o + na]);
                tex[r * W2 + c] = top + tv * (bot - top);
            }
        }
        return tex;
    }

    // ------------------------------------------------------------------------------------------
    // outcrops

    /** Cells (m) holding at most one cluster of outcrops. */
    private static final float ROCK_CELL = 46f;

    /**
     * Rock outcrops on crests, spur noses and steep convex ground, where the soil is thin and
     * harder rock stands out: small clusters of steep-sided, flat-topped knobs, a block or two
     * high, longest along the contour. Most on granite, sandstone and volcanic rock and in dry
     * country, hardly any in soft sediment.
     */
    private static void placeOutcrops(Field f, Lattice lat, float[] rock, int H2, int W2, double wx0, double wz0,
                                      double wx1, double wz1, float bm) {
        float[] gr = new float[3];
        double m = 30.0;
        int a0 = (int) Math.floor((wx0 - m) / ROCK_CELL), a1 = (int) Math.floor((wx1 + m) / ROCK_CELL);
        int b0 = (int) Math.floor((wz0 - m) / ROCK_CELL), b1 = (int) Math.floor((wz1 + m) / ROCK_CELL);
        for (int b = b0; b <= b1; b++) {
            for (int a = a0; a <= a1; a++) {
                long h = hash(a, b, 0x0C7A0B);
                double cx = (a + 0.15 + 0.7 * unit(h)) * ROCK_CELL, cz = (b + 0.15 + 0.7 * unit(h >>> 20)) * ROCK_CELL;
                float draw = (float) unit(h >>> 40);
                if (draw > 0.6f) continue;
                float hard = lat.hard(cx, cz);
                if (draw >= 0.6f * hard) continue;
                float e = f.atGrad(cx, cz, gr);
                if (e < 6f) continue;
                float gx = gr[1];
                float gz = gr[2];
                float s = (float) Math.sqrt(gx * gx + gz * gz);
                // how much it stands out: crest and spur noses (convex), steep ground
                float sum = 0f, mx = -1e9f, mn = 1e9f;
                for (int k = 0; k < 8; k++) {
                    double ang = k * Math.PI / 4 + 0.3;
                    float v = f.at(cx + 55 * Math.cos(ang), cz + 55 * Math.sin(ang));
                    sum += v;
                    mx = Math.max(mx, v);
                    mn = Math.min(mn, v);
                }
                float pos = (e - sum / 8f) / Math.max(3f, 0.5f * (mx - mn));
                float convex = smoothstep(0.1f, 0.6f, pos);
                // no knobs on plains: the ground around must rise and fall by some metres
                float relief = smoothstep(8f, 20f, mx - mn);
                if (relief <= 0f) continue;
                float steep = smoothstep(0.35f, 0.9f, s) * smoothstep(-0.1f, 0.25f, pos);
                float p = hard * relief * Math.max(convex * smoothstep(0.03f, 0.15f, s + 0.1f), 0.6f * steep);
                if (draw >= 0.6f * p) continue;
                // the knobs: elongated along the contour
                float ang = s > 0.02f ? (float) Math.atan2(gx, -gz) : (float) (unit(h >>> 3) * Math.PI);
                int knobs = 1 + (int) (unit(h >>> 7) * 3.2);
                float size = 0.6f + 0.8f * (float) unit(h >>> 11);
                for (int k = 0; k < knobs; k++) {
                    long hk = hash(a * 7 + k, b, 0x0C7A0C);
                    double kx = cx + (unit(hk) - 0.5) * 22 * size, kz = cz + (unit(hk >>> 20) - 0.5) * 22 * size;
                    float len = (6f + 9f * (float) unit(hk >>> 40)) * size;
                    float wid = len * (0.45f + 0.35f * (float) unit(hk >>> 5));
                    float ht = (2.5f + 4.5f * (float) unit(hk >>> 25)) * size * (0.6f + 0.4f * hard);
                    float ka = ang + (float) ((unit(hk >>> (WorldShapes.measured() ? 44 : 45)) - 0.5) * 0.8);
                    stampKnob(rock, kx, kz, len, wid, ht, ka, H2, W2, wx0, wz0, bm);
                }
            }
        }
    }

    private static void stampKnob(float[] rock, double kx, double kz, float len, float wid, float ht, float ang,
                                  int H2, int W2, double wx0, double wz0, float bm) {
        float ca = (float) Math.cos(ang), sa = (float) Math.sin(ang);
        int c0 = (int) Math.floor((kx - len - wx0) / bm), c1 = (int) Math.ceil((kx + len - wx0) / bm);
        int r0 = (int) Math.floor((kz - len - wz0) / bm), r1 = (int) Math.ceil((kz + len - wz0) / bm);
        if (c1 < 0 || r1 < 0 || c0 >= W2 || r0 >= H2) return;
        c0 = Math.max(0, c0);
        r0 = Math.max(0, r0);
        c1 = Math.min(W2 - 1, c1);
        r1 = Math.min(H2 - 1, r1);
        for (int r = r0; r <= r1; r++) {
            float z = (float) (wz0 + r * bm - kz);
            for (int c = c0; c <= c1; c++) {
                float x = (float) (wx0 + c * bm - kx);
                float u = (x * ca + z * sa) / len, v = (-x * sa + z * ca) / wid;
                float q = u * u * u * u + v * v * v * v;   // squarish
                if (q >= 1f) continue;
                float val = ht * (float) Math.sqrt(1f - q);
                int p = r * W2 + c;
                if (val > rock[p]) rock[p] = val;
            }
        }
    }

    /** Cells (m) holding at most one talus cone. */
    private static final float TALUS_CELL = 34f;

    /**
     * Talus cones and scree aprons at the feet of cliffs and steep rock faces: half cones of
     * fallen rock leaning against the face, a few metres to a dozen high (a fraction of the face
     * above them), spreading downslope at less than the angle of repose. Most under hard rock and
     * in cold country, where frost splits the face.
     */
    private static void placeTalus(Field f, Lattice lat, float[] rock, int H2, int W2, double wx0, double wz0,
                                   double wx1, double wz1, float bm) {
        float[] gr = new float[3];
        double m = 110.0;
        int a0 = (int) Math.floor((wx0 - m) / TALUS_CELL), a1 = (int) Math.floor((wx1 + m) / TALUS_CELL);
        int b0 = (int) Math.floor((wz0 - m) / TALUS_CELL), b1 = (int) Math.floor((wz1 + m) / TALUS_CELL);
        for (int b = b0; b <= b1; b++) {
            for (int a = a0; a <= a1; a++) {
                long h = hash(a, b, 0x7A1D5);
                float draw = (float) unit(h >>> 40);
                if (draw > 0.8f) continue;
                double cx = (a + 0.1 + 0.8 * unit(h)) * TALUS_CELL, cz = (b + 0.1 + 0.8 * unit(h >>> 20)) * TALUS_CELL;
                float e = f.atGrad(cx, cz, gr);
                if (e < 4f) continue;
                float gx = gr[1];
                float gz = gr[2];
                float s = (float) Math.sqrt(gx * gx + gz * gz);
                if (s < 0.08f || s > 0.8f) continue;
                float ux = gx / s, uz = gz / s;   // uphill
                // walk up to the face: its foot, and how steep and high it is
                float prev = e, foot = -1f, steepest = 0f;
                for (int k = 1; k <= 8; k++) {
                    float d = 7.5f * k;
                    float v = f.at(cx + ux * d, cz + uz * d);
                    float sl = (v - prev) / 7.5f;
                    if (sl > 0.9f && foot < 0f) foot = d - 7.5f;
                    steepest = Math.max(steepest, sl);
                    prev = v;
                }
                if (foot < 0f || steepest < 1.0f) continue;
                float hard = lat.hard(cx, cz);
                float cold = smoothstep(14f, 0f, f.climate(0, cx, cz, 10f));
                float p = smoothstep(1.0f, 1.6f, steepest) * (0.35f + 0.4f * hard + 0.25f * cold);
                if (draw >= 0.8f * p) continue;
                float face = f.at(cx + ux * (foot + 45f), cz + uz * (foot + 45f)) - f.at(cx + ux * foot, cz + uz * foot);
                float ht = Math.min(13f, 0.28f * face) * (0.55f + 0.45f * (float) unit(h >>> 5));
                if (ht < 2f) continue;
                double fx = cx + ux * foot, fz = cz + uz * foot;
                float len = ht / 0.55f, wid = len * (0.6f + 0.35f * (float) unit(h >>> 9));
                stampCone(rock, fx, fz, -ux, -uz, len, wid, ht, H2, W2, wx0, wz0, bm);
            }
        }
    }

    /** A half cone of fallen rock, apex at (ax, az) against the face, opening along (dx, dz) (largest wins). */
    private static void stampCone(float[] rock, double ax, double az, float dx, float dz, float len, float wid, float ht,
                                  int H2, int W2, double wx0, double wz0, float bm) {
        float back = 9f;
        float rad = Math.max(len, wid) + back;
        int c0 = (int) Math.floor((ax - rad - wx0) / bm), c1 = (int) Math.ceil((ax + rad - wx0) / bm);
        int r0 = (int) Math.floor((az - rad - wz0) / bm), r1 = (int) Math.ceil((az + rad - wz0) / bm);
        if (c1 < 0 || r1 < 0 || c0 >= W2 || r0 >= H2) return;
        c0 = Math.max(0, c0);
        r0 = Math.max(0, r0);
        c1 = Math.min(W2 - 1, c1);
        r1 = Math.min(H2 - 1, r1);
        for (int r = r0; r <= r1; r++) {
            float z = (float) (wz0 + r * bm - az);
            for (int c = c0; c <= c1; c++) {
                float x = (float) (wx0 + c * bm - ax);
                float u = x * dx + z * dz, v = -x * dz + z * dx;
                float uu = u >= 0f ? u / len : -u / back;
                float q = (float) Math.sqrt(uu * uu + (v / wid) * (v / wid));
                if (q >= 1f) continue;
                float t = 1f - q;
                float val = ht * t * t * (3f - 2f * t);   // concave foot, rounded top
                int p = r * W2 + c;
                if (val > rock[p]) rock[p] = val;
            }
        }
    }

    /** How readily the rock here stands out as outcrops, 0..1 (more in dry country). */
    private static float hardness(BiomeClassifier.Province prov, float p) {
        float k;
        switch (prov) {
            case GRANITE -> k = 1f;
            case VOLCANIC, SANDSTONE -> k = 0.75f;
            case LIMESTONE -> k = 0.55f;
            case SOFT_SEDIMENT -> k = 0.05f;
            default -> k = 0.3f;
        }
        return k * (0.45f + 0.55f * smoothstep(1400f, 300f, p));
    }

    // ------------------------------------------------------------------------------------------
    // water

    /**
     * {@link #waterFade} around a lake, by the distance to the pixels it may stand on: ground low beside it is left as it
     * is near its shore, not all over the rectangle that holds the lake, whose sides would show as straight walls where a
     * mountainside next to a pond falls away below its level.
     */
    private static void lakeFade(float[] fade, float[] floorMin, float[] preCarve, RiverRouter.Lake lk, int r0, int r1, int c0, int c1,
                                 int W2, int z0, int x0, int scale, float reach) {
        int ring = (int) Math.ceil(reach / RES);
        int i0 = Math.floorDiv(z0 + r0, scale) - ring, i1 = Math.floorDiv(z0 + r1 - 1, scale) + ring + 1;
        int j0 = Math.floorDiv(x0 + c0, scale) - ring, j1 = Math.floorDiv(x0 + c1 - 1, scale) + ring + 1, w = j1 - j0;
        boolean[] at = new boolean[(i1 - i0) * w];
        boolean[] near = new boolean[at.length];   // pixels no farther than the reach from one the lake may stand on
        for (int i = i0; i < i1; i++) {
            for (int j = j0; j < j1; j++) {
                if (!(at[(i - i0) * w + j - j0] = lk.covers(i + 0.5f, j + 0.5f))) continue;
                for (int a = Math.max(i0, i - ring); a <= Math.min(i1 - 1, i + ring); a++) {
                    java.util.Arrays.fill(near, (a - i0) * w + Math.max(0, j - j0 - ring), (a - i0) * w + Math.min(w, j - j0 + ring + 1), true);
                }
            }
        }
        for (int r = r0; r < r1; r++) {
            double u = ExactPlaces.of(ExactPlaces.of(z0 + r, 0.5f) / scale);
            int i = (int) Math.floor(u);
            for (int c = c0; c < c1; c++) {
                double v = ExactPlaces.of(ExactPlaces.of(x0 + c, 0.5f) / scale);
                int j = (int) Math.floor(v);
                if (!near[(i - i0) * w + j - j0]) continue;
                float d2 = at[(i - i0) * w + j - j0] ? 0f : Float.MAX_VALUE;
                for (int a = i - ring; a <= i + ring && d2 > 0f; a++) {
                    float di = Math.max(0f, Math.max((float) (a - u), (float) (u - a) - 1f));
                    for (int b = j - ring; b <= j + ring; b++) {
                        if (!at[(a - i0) * w + b - j0]) continue;
                        float dj = Math.max(0f, Math.max((float) (b - v), (float) (v - b) - 1f));
                        d2 = Math.min(d2, di * di + dj * dj);
                    }
                }
                float d = d2 == Float.MAX_VALUE ? Float.MAX_VALUE : (float) Math.sqrt(d2) * RES;
                if (d >= reach) continue;
                int p = r * W2 + c;
                float shore = smoothstep(reach, 0.25f * reach, d);
                if (fade != null) fade[p] = Math.min(fade[p], 1f - shore * (1f - smoothstep(0.5f, 6f, preCarve[p] - lk.level)));
                floorMin[p] = Math.max(floorMin[p], lk.level + 1f - easing(d, reach));
            }
        }
    }

    /** How far (m) the lowest height by the water eases down {@code d} metres off, so that it ends at no edge. */
    private static float easing(float d, float reach) {
        return Math.max(0f, d - 0.25f * reach);
    }

    /**
     * The lowest height (m) of the ground by the water near, as {@link Hills} gets it, for blocks beyond a tile too; less
     * than -1e6: no water near.
     */
    static float[] levelByWater(RiverRouter router, int H2, int W2, int z0, int x0, int scale) {
        float[] level = new float[H2 * W2];
        waterFade(null, level, null, null, router, H2, W2, z0, x0, scale, RES / scale);
        return level;
    }

    /**
     * Per pixel: how much of the new shape is laid on (0 near rivers and lakes, 1 well away) and
     * the lowest the ground may be lowered to (just above the nearest water nearby). {@code fade} may be null: not wanted.
     */
    private static void waterFade(float[] fade, float[] floorMin, float[] preCarve, short[] water,
                                  RiverRouter router, int H2, int W2, int z0, int x0, int scale, float bm) {
        if (fade != null) java.util.Arrays.fill(fade, 1f);
        java.util.Arrays.fill(floorMin, -Float.MAX_VALUE);
        if (fade != null && water != null) {
            for (int p = 0; p < H2 * W2; p++) if (water[p] != RiverCarver.NO_WATER) fade[p] = 0f;
        }
        if (router == null) return;
        float marginPx = (CLAMP + 2f * bm) / RES;
        int cell = HydroNetwork.CELL;
        int ci0 = Math.floorDiv((int) Math.floor(z0 / (double) scale - marginPx - 1), cell);
        int ci1 = Math.floorDiv((int) Math.ceil((z0 + H2) / (double) scale + marginPx + 1), cell);
        int cj0 = Math.floorDiv((int) Math.floor(x0 / (double) scale - marginPx - 1), cell);
        int cj1 = Math.floorDiv((int) Math.ceil((x0 + W2) / (double) scale + marginPx + 1), cell);
        java.util.List<RiverRouter.CellRivers> cells = new java.util.ArrayList<>();
        for (int ci = ci0; ci <= ci1; ci++) {
            for (int cj = cj0; cj <= cj1; cj++) {
                RiverRouter.CellRivers cr = router.cell(ci, cj);
                if (!cr.isEmpty()) cells.add(cr);
            }
        }
        banks(fade, floorMin, preCarve, cells, H2, W2, z0, x0, scale, bm);
    }

    /** Keep the ground above the water this far out from the carved banks (m). */
    private static final float CLAMP = 40f;

    /** The fade and the lowest heights beside the rivers and lakes of these cells. */
    static void banks(float[] fade, float[] floorMin, float[] preCarve, java.util.List<RiverRouter.CellRivers> cells,
                      int H2, int W2, int z0, int x0, int scale, float bm) {
        final float near = 30f;           // fade distance beyond the carved banks (m)
        final float clampDist = CLAMP, marginPx = (clampDist + 2f * bm) / RES;
        // The pieces of a river overlap many times over: a block is beside dozens of them, of which one or two count. First,
        // for squares of blocks, how far beyond a bank all of the square is at most, and what its lowest height is at least.
        final int S = SQUARE, across = (W2 + S - 1) / S, squares = (H2 + S - 1) / S * across;
        float[] most = new float[squares], low = new float[squares];
        java.util.Arrays.fill(most, Float.MAX_VALUE);
        java.util.Arrays.fill(low, -Float.MAX_VALUE);
        for (int pass = 0; pass < 2; pass++) {
            for (RiverRouter.CellRivers cr : cells) {
                int oz = z0 - cr.oi * scale, ox = x0 - cr.oj * scale;   // the window as the cell's rivers count it
                // (places are floats; far from where they are counted from they are a little off)
                float off = 0.1f + 16f * RES * Math.ulp((Math.max(Math.abs((float) oz), Math.abs((float) ox)) + Math.max(H2, W2)) / scale);
                if (pass == 0) for (RiverRouter.Lake lk : cr.lakes) {
                    int r0 = Math.max(0, (int) Math.floor((lk.minI - marginPx) * scale) - oz);
                    int r1 = Math.min(H2, (int) Math.ceil((lk.maxI + marginPx) * scale) - oz + 1);
                    int c0 = Math.max(0, (int) Math.floor((lk.minJ - marginPx) * scale) - ox);
                    int c1 = Math.min(W2, (int) Math.ceil((lk.maxJ + marginPx) * scale) - ox + 1);
                    if (r0 < r1 && c0 < c1) lakeFade(fade, floorMin, preCarve, lk, r0, r1, c0, c1, W2, oz, ox, scale, clampDist);
                }
                for (RiverRouter.Reach rc : cr.reaches) {
                    if (rc.maxI + marginPx < oz / (float) scale || rc.minI - marginPx > (oz + H2) / (float) scale
                            || rc.maxJ + marginPx < ox / (float) scale || rc.minJ - marginPx > (ox + W2) / (float) scale) {
                        continue;
                    }
                    for (int k = 0; k + 1 < rc.n; k++) {
                        float ai = rc.i[k], aj = rc.j[k], bi = rc.i[k + 1], bj = rc.j[k + 1];
                        // the carved zone of each end: channel and banks, no wider than the reach limit
                        float carvedA = Math.min(Math.max(rc.halfWidth[k], 0.5f * bm) + Math.max(rc.bank[k], 2.5f * bm),
                                rc.reachLimit[k]);
                        float carvedB = Math.min(Math.max(rc.halfWidth[k + 1], 0.5f * bm)
                                + Math.max(rc.bank[k + 1], 2.5f * bm), rc.reachLimit[k + 1]);
                        float ext = Math.max(carvedA, carvedB) + clampDist;
                        float lim = ext / RES;
                        int r0 = Math.max(0, (int) Math.floor((Math.min(ai, bi) - lim) * scale) - oz);
                        int r1 = Math.min(H2, (int) Math.ceil((Math.max(ai, bi) + lim) * scale) - oz + 1);
                        int c0 = Math.max(0, (int) Math.floor((Math.min(aj, bj) - lim) * scale) - ox);
                        int c1 = Math.min(W2, (int) Math.ceil((Math.max(aj, bj) + lim) * scale) - ox + 1);
                        if (r0 >= r1 || c0 >= c1) continue;
                        float di = bi - ai, dj = bj - aj;
                        float l2 = di * di + dj * dj;
                        float ext2 = lim * lim;
                        float lvA = rc.level[k], lvB = rc.level[k + 1];
                        for (int a = r0 / S; a <= (r1 - 1) / S; a++) {
                            for (int b = c0 / S; b <= (c1 - 1) / S; b++) {
                                int q = a * across + b, ra = a * S, rb = Math.min(H2, ra + S), ca = b * S, cb = Math.min(W2, ca + S);
                                // from the middle of the square to the piece, and from there to its farthest block
                                double mi = (oz + 0.5 * (ra + rb)) / scale - ai, mj = (ox + 0.5 * (ca + cb)) / scale - aj;
                                double at = l2 > 0f ? Math.max(0, Math.min(1, (mi * di + mj * dj) / l2)) : 0;
                                double away = Math.hypot(at * di - mi, at * dj - mj), half = Math.hypot(rb - ra - 1, cb - ca - 1) / (2 * scale);
                                if (pass == 0) {
                                    float far = Math.max(0f, (float) ((away + half) * RES) - Math.min(carvedA, carvedB) + off);
                                    if (far >= clampDist) continue;
                                    most[q] = Math.min(most[q], far);
                                    low[q] = Math.max(low[q], Math.min(lvA, lvB) + 1f - easing(far, clampDist) - 0.01f);
                                    continue;
                                }
                                float near0 = (float) ((away - half) * RES) - Math.max(carvedA, carvedB) - off;
                                if (near0 > clampDist || (fade == null || near0 >= bm + near || near0 >= most[q])
                                        && Math.max(lvA, lvB) + 1f - easing(Math.max(0f, near0), clampDist) + 0.01f <= low[q]) continue;
                                for (int r = Math.max(r0, ra); r < Math.min(r1, rb); r++) {
                                    float pi = (oz + r + 0.5f) / scale;
                                    for (int c = Math.max(c0, ca), ce = Math.min(c1, cb); c < ce; c++) {
                                        float pj = (ox + c + 0.5f) / scale;
                                        float t = l2 > 0f ? ((pi - ai) * di + (pj - aj) * dj) / l2 : 0f;
                                        t = Math.max(0f, Math.min(1f, t));
                                        float qi = ai + t * di - pi, qj = aj + t * dj - pj;
                                        float q2 = qi * qi + qj * qj;
                                        if (q2 >= ext2) continue;
                                        float d = (float) Math.sqrt(q2) * RES;
                                        float beyond = d - (carvedA + t * (carvedB - carvedA));
                                        if (beyond > clampDist) continue;
                                        int p = r * W2 + c;
                                        if (fade != null) fade[p] = Math.min(fade[p], smoothstep(bm, bm + near, beyond));
                                        floorMin[p] = Math.max(floorMin[p], lvA + t * (lvB - lvA) + 1f - easing(Math.max(0f, beyond), clampDist));
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /** Side (blocks) of the squares whose far-off pieces of river are passed over together. */
    private static final int SQUARE = 16;

    // ------------------------------------------------------------------------------------------

    static long hash(int x, int z, int salt) {
        long h = x * 0x9E3779B97F4A7C15L ^ z * 0xC2B2AE3D27D4EB4FL ^ salt * 0x165667B19E3779F9L;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        h *= 0xC4CEB9FE1A85EC53L;
        h ^= h >>> 33;
        return h;
    }

    /** Low 20 bits of h as a number in [0, 1). */
    static double unit(long h) {
        return (h & 0xFFFFF) / (double) 0x100000;
    }

    private static float smoothstep(float a, float b, float x) {
        float u = Math.max(0f, Math.min(1f, (x - a) / (b - a)));
        return u * u * (3f - 2f * u);
    }
}
