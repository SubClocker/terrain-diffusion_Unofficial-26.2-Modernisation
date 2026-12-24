package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.world.ExactPlaces;
import com.github.xandergos.terraindiffusionmc.world.WorldShapes;

/**
 * Small-scale relief below the diffusion model's 30 m pixel, for worlds with
 * {@link com.github.xandergos.terraindiffusionmc.world.WorldRelief#DETAILED} relief.
 *
 * <p>Upsampled 30 m elevation is smooth between its samples: at large scales whole hillsides and
 * plains come out as flat ramps. Two kinds of detail are added here, both in world metres so tiles
 * join seamlessly:
 * <ol>
 *   <li><b>Micro-relief on gentle ground</b>, by landscape: low swells everywhere; hummocky moraine
 *   and kettle holes where the last glaciation's ice was ({@link GlacialDeposits}: its former
 *   extent, not today's climate); sinkholes on wet limestone; rounded knolls (tors) on granite. It
 *   fades out at the shore and on steep slopes.</li>
 *   <li><b>Gullies and spurs on slopes</b>: grooves running straight downhill, V-shaped in their
 *   floors and rounded on the spurs between, deeper on steeper ground and in soft sediment
 *   (badlands), shallower on granite. Drawn as phasor noise oriented by the local slope, so the
 *   grooves bend with the hillside and never cross it.</li>
 * </ol>
 */
final class ReliefDetail {
    private ReliefDetail() {
    }

    private static final FastNoiseLite SWELL = noise(51_771, FastNoiseLite.NoiseType.OpenSimplex2, 2);
    private static final FastNoiseLite HUMMOCK = noise(52_913, FastNoiseLite.NoiseType.OpenSimplex2, 2);
    /**
     * Counted on lidar ground of 3.75 m (Becker and Leaf Hills MN, Coteau ND and SD, Mitchell IN, Park City KY): moraine has
     * 1 to 3 hollows of a metre and more to the km2, karst some 20; ground finer than 60 m varies by 0.2 to 0.3 m.
     * SWELLS: the broad swells (m) of such ground; DEAD: where in the noise of regions the fields of dead ice begin
     * (it is higher on 5.6 % of the ground, and higher than their middle on 3 %).
     */
    private static final float SWELLS = 1.2f, DEAD = 0.65f;
    private static final boolean KNOBS = Boolean.getBoolean("knob");

    /**
     * A noise of mean 0 and standard deviation 0.41 turned into knobs and basins of the same mean height and spread: moraine
     * has narrow knobs that stand out of broad low ground (skewness of the heights +0.7 to +1.0 at widths of 13 to 106 m on
     * lidar ground of Becker and Leaf Hills, Minnesota, and of the Coteau, South Dakota).
     */
    private static float knob(float n) {
        return 0.5066f * ((float) Math.exp(1.6f * n) - 1.2348f);
    }

    /** Regional character (~2 km): how rough the gentle ground is, how closely gullies are spaced. */
    private static final FastNoiseLite REGION = noise(53_337, FastNoiseLite.NoiseType.OpenSimplex2, 2);
    /** Warps the swells so they are irregular, not round. */
    private static final FastNoiseLite WARP = noise(54_601, FastNoiseLite.NoiseType.OpenSimplex2, 1);

    private static FastNoiseLite noise(int seed, FastNoiseLite.NoiseType type, int octaves) {
        FastNoiseLite n = new FastNoiseLite(seed);
        n.SetNoiseType(type);
        n.SetFrequency(1f);
        n.SetFractalType(FastNoiseLite.FractalType.FBm);
        n.SetFractalOctaves(octaves);
        n.SetFractalLacunarity(2.1f);
        n.SetFractalGain(0.45f);
        return n;
    }

    /** Gully octaves: wavelength across the slope (m), relative depth, hash salt. */
    private static final float[] GULLY_LAMBDA = {64f, 26f};
    private static final float[] GULLY_DEPTH = {0.20f, 0.07f};
    /** Largest change made here, metres. */
    private static final float MAX_DELTA = 12f;

    /**
     * Adds the detail to {@code out}, a (H+2)x(W+2) window whose first pixel is block (z0, x0).
     *
     * @param smooth  the same window before any noise (m)
     * @param padded  that window grown by one pixel each side, (H+4)x(W+4), for slopes
     * @param climate (4, H, W) climate of the inner tile, or null
     * @param terrain (4, H, W) landform metrics of the inner tile ({@link LandformMetrics}), or null
     * @param bm      metres per block
     */
    static void add(float[] out, float[] smooth, float[] padded, float[] climate, float[] terrain, int H, int W,
                    int z0, int x0, float bm) {
        add(out, smooth, padded, climate, terrain, H, W, z0, x0, bm, null, null);
    }

    /**
     * As {@link #add(float[], float[], float[], float[], float[], int, int, int, int, float)}, and,
     * if {@code noGully} is not null, fills it with what {@code out} would have become without the
     * gullies and spurs ({@code out} itself comes out exactly the same). {@code glacial} is (3, H, W):
     * former ice extent, hummocky-moraine and kettle weights of the inner tile
     * ({@link GlacialSculpt#fields}), or null where there was no ice.
     */
    static void add(float[] out, float[] smooth, float[] padded, float[] climate, float[] terrain, int H, int W,
                    int z0, int x0, float bm, float[] noGully, float[] glacial) {
        add(out, smooth, padded, climate, terrain, H, W, z0, x0, bm, noGully, glacial, true);
    }

    /**
     * As above; without {@code gullies} the slopes are left smooth, for {@link HillRelief} to shape, and the swells are
     * kept to nearly level ground: lidar shows soil-covered hillsides as smooth between their hollows.
     */
    static void add(float[] out, float[] smooth, float[] padded, float[] climate, float[] terrain, int H, int W,
                    int z0, int x0, float bm, float[] noGully, float[] glacial, boolean gullies) {
        int bH = H + 2, bW = W + 2, pW = W + 4;
        final boolean counted = WorldShapes.measured();
        if (noGully != null) System.arraycopy(out, 0, noGully, 0, bH * bW);
        for (int r = 0; r < bH; r++) {
            for (int c = 0; c < bW; c++) {
                int idx = r * bW + c;
                float e = smooth[idx];
                if (e < 0f) continue;

                // slope from the smooth field: d(elev)/d(metre) along x (east) and z (south)
                float gx = 0f, gz = 0f;
                int b = r * pW + c;
                gx = (padded[b + 2] + 2f * padded[b + pW + 2] + padded[b + 2 * pW + 2]
                        - padded[b] - 2f * padded[b + pW] - padded[b + 2 * pW]) / (8f * bm);
                gz = (padded[b + 2 * pW] + 2f * padded[b + 2 * pW + 1] + padded[b + 2 * pW + 2]
                        - padded[b] - 2f * padded[b + 1] - padded[b + 2]) / (8f * bm);
                float slope = (float) Math.sqrt(gx * gx + gz * gz);

                double mx = (x0 + c) * (double) bm, mz = (z0 + r) * (double) bm;
                float t = 10f, p = 600f, pcv = 50f;
                if (climate != null) {
                    int ir = Math.max(0, Math.min(H - 1, r - 1)), ic = Math.max(0, Math.min(W - 1, c - 1));
                    t = climate[ir * W + ic];
                    p = climate[2 * H * W + ir * W + ic];
                    pcv = climate[3 * H * W + ir * W + ic];
                }
                // position on the slope: +1 ridge or crest, -1 hollow or valley floor (TPI ~180 m)
                float pos = 0f, tpi = 0f;
                if (terrain != null) {
                    int ir = Math.max(0, Math.min(H - 1, r - 1)), ic = Math.max(0, Math.min(W - 1, c - 1));
                    tpi = terrain[ir * W + ic];
                    float relief = terrain[2 * H * W + ir * W + ic];
                    pos = Math.max(-1f, Math.min(1f, tpi / Math.max(8f, 0.6f * relief)));
                }
                float down = 0.5f - 0.5f * pos;   // 0 at the crest, 1 at the foot
                float fxr = (float) (mx / 2200.0), fzr = (float) (mz / 2200.0);
                float region = REGION.GetNoise(fxr, fzr);
                float region2 = REGION.GetNoise(fxr + 41.7f, fzr - 13.1f);
                BiomeClassifier.Province prov = BiomeClassifier.province(mx, mz);
                // effective rainfall: the same rain does more in a cool climate than a hot one
                float pEff = p * Math.max(0.45f, Math.min(1.5f, 1f - 0.035f * (t - 10f)));

                // 1. micro-relief on gentle ground
                float gentle = (1f - smoothstep(0.45f, 1.1f, slope)) * smoothstep(0.5f, 3f, e)
                        // flat valley floors and floodplains stay smooth
                        * (1f - 0.75f * smoothstep(-2f, -14f, tpi) * (1f - smoothstep(0.04f, 0.15f, slope)))
                        // some country is nearly flat, some rolling
                        * (0.3f + 1.05f * smoothstep(-0.55f, 0.55f, region))
                        // desert lowlands are planed into smooth gravel plains and pediments
                        * (1f - 0.4f * smoothstep(250f, 100f, pEff));
                float d = 0f;
                if (gentle > 0f) {
                    // broad swells (~110 m and ~50 m): a block or so of rise and fall, no fine pimpling
                    float wx = (float) (mx / 420.0), wz = (float) (mz / 420.0);
                    double sx = ExactPlaces.of(mx / 110.0) + 0.2f * WARP.GetNoise(wx, wz);
                    double sz = ExactPlaces.of(mz / 110.0) + 0.2f * WARP.GetNoise(wx + 29.3f, wz - 71.9f);
                    float till = 0f;   // how much of the ground is moraine
                    float swell = gullies ? 3.2f : 2.4f - 1.9f * smoothstep(0.05f, 0.18f, slope), micro = 0f;
                    if (counted) {
                        float hum = 0f, ket = 0f, wet = prov == BiomeClassifier.Province.LIMESTONE ? smoothstep(350f, 750f, p) : 0f;
                        if (glacial != null) {
                            int ir = Math.max(0, Math.min(H - 1, r - 1)), ic = Math.max(0, Math.min(W - 1, c - 1));
                            hum = glacial[H * W + ir * W + ic];
                            ket = glacial[2 * H * W + ir * W + ic];
                        }
                        if (hum > 0f || ket > 0f || wet > 0f) {
                            // some regions have many more hollows than others
                            float many = REGION.at(ExactPlaces.of(mx / 9000.0) + 17.3f, ExactPlaces.of(mz / 9000.0) - 55.2f);
                            swell += Math.max(smoothstep(0f, 0.3f, hum), wet) * (Math.min(swell, SWELLS) - swell);
                            till = smoothstep(0f, 0.3f, hum);
                            if (hum > 0f) {
                                // hummocky moraine: low mounds with shallow hollows; where much dead ice lay, high and deep ones
                                float dead = smoothstep(DEAD, DEAD + 0.15f, many) * smoothstep(0.1f, 0.3f, ket);
                                float h = HUMMOCK.at(mx / 95.0, mz / 95.0);
                                if (KNOBS) h = knob(h);
                                micro += hum * (0.6f + 1.6f * dead) * (h > 0f ? h : (0.4f + 0.6f * dead) * h);
                            }
                            // kettle holes, where blocks of buried ice melted out
                            if (ket > 0f) micro -= ket * pits(mx, mz, 110.0, Math.min(0.5, 0.015 * Math.exp(4 * many)), 12.0, 45.0, 7.0, 0x6E77, 1.6);
                            if (wet > 0f) micro -= wet * pits(mx, mz, 95.0, Math.min(0.75, 0.13 * Math.exp(3 * many)), 12.0, 60.0, 7.0, 0x51AB, 2.0);
                        }
                    }
                    float wave = SWELL.at(sx, sz);
                    if (KNOBS && till > 0f) wave += till * (knob(wave) - wave);
                    micro += swell * wave;
                    if (glacial != null && !counted) {
                        int ir = Math.max(0, Math.min(H - 1, r - 1)), ic = Math.max(0, Math.min(W - 1, c - 1));
                        float hum = glacial[H * W + ir * W + ic], ket = glacial[2 * H * W + ir * W + ic];
                        if (hum > 0f) {
                            // hummocky moraine (dead-ice topography): rounded mounds, sharper hollows
                            float h = HUMMOCK.at(mx / 48.0, mz / 48.0);
                            micro += hum * 4.5f * (h > 0f ? h : 1.6f * h);
                        }
                        // kettle holes, where blocks of buried ice melted out: round bowls 25-90 m across
                        if (ket > 0f) micro -= ket * pits(mx, mz, 110.0, 0.45, 12.0, 45.0, 7.0, 0x6E77, 1.6);
                    }
                    if (prov == BiomeClassifier.Province.LIMESTONE && !counted) {
                        float wet = smoothstep(350f, 750f, p);
                        if (wet > 0f) micro -= wet * pits(mx, mz, 95.0, 0.6, 14.0, 32.0, 7.0, 0x51AB, 2.0);
                    } else if (prov == BiomeClassifier.Province.GRANITE) {
                        float tors = 1f;
                        if (!gullies) {
                            // tors stand on crests and upper slopes, and not where ice has swept them away
                            tors = smoothstep(-0.3f, 0.4f, pos);
                            if (glacial != null) {
                                int ir = Math.max(0, Math.min(H - 1, r - 1)), ic = Math.max(0, Math.min(W - 1, c - 1));
                                tors *= 1f - glacial[ir * W + ic];
                            }
                        }
                        if (tors > 0f) micro += tors * pits(mx, mz, 150.0, 0.35, 18.0, 42.0, 6.0, 0x7A11, 1.5);
                    }
                    d += gentle * micro;
                }

                if (noGully != null) {
                    noGully[idx] = Math.max(0f, out[idx] + Math.max(-MAX_DELTA, Math.min(MAX_DELTA, d)));
                }

                // 2. gullies and spurs on slopes
                // ragged start, not blob-shaped patches at one slope
                float onSlope = gullies ? smoothstep(0.06f, 0.25f, slope * (1f + 0.45f * region2)) : 0f;
                if (onSlope > 0f) {
                    float ux = gx / slope, uz = gz / slope;   // uphill unit vector
                    // ground: soft sediment and volcanic ash gully most, sandstone sharply; on limestone
                    // the water sinks underground (in wet karst most of all); granite resists
                    float k, sharpen = 0f;
                    switch (prov) {
                        case SOFT_SEDIMENT -> k = 1.45f;
                        case VOLCANIC -> k = 1.25f;
                        case SANDSTONE -> { k = 1.15f; sharpen = 0.12f; }
                        case LIMESTONE -> k = 1f - 0.4f * smoothstep(400f, 900f, p);
                        case GRANITE -> k = 0.7f;
                        default -> k = 1f;
                    }
                    // climate: gullying peaks in semi-arid country (~250-600 mm, sparse plants, rare
                    // heavy storms) and falls off in deserts and under humid forest; seasonal rain
                    // cuts deeper; frozen ground creeps smooth
                    float lnp = (float) Math.log(Math.max(20f, pEff) / 380f) / 0.75f;
                    k *= 0.6f + 0.7f * (float) Math.exp(-lnp * lnp);
                    k *= 0.85f + 0.35f * smoothstep(30f, 110f, pcv);
                    k *= 1f - 0.35f * smoothstep(2f, -6f, t);
                    // V-shaped and close in dry country, broad and rounded under wet forest
                    float q = Math.max(0.35f, 0.45f + 0.65f * smoothstep(500f, 1600f, pEff) - sharpen);
                    float climSpread = 0.75f + 0.55f * smoothstep(600f, 1800f, pEff)
                            + 0.25f * smoothstep(250f, 80f, pEff);
                    float s = Math.min(slope, 1f);
                    // rills near the crest, merging into wider, deeper gullies lower down: the
                    // changing spacing makes the phasor stripes fork like a drainage net
                    float spread = (0.7f + 0.75f * down) * (0.85f + 0.3f * region) * climSpread;
                    float deepen = 0.45f + 0.8f * down;
                    float crest = 1f - 0.6f * smoothstep(0.55f, 0.95f, pos);
                    for (int o = 0; o < GULLY_LAMBDA.length; o++) {
                        float lam = GULLY_LAMBDA[o] * (o == 0 ? spread : 0.5f + 0.5f * spread);
                        float g = gully(mx, mz, ux, uz, GULLY_LAMBDA[o], lam, q, 0x6C1 + 977 * o);
                        d += onSlope * crest * k * deepen * GULLY_DEPTH[o] * lam * s * g;
                    }
                }

                d = Math.max(-MAX_DELTA, Math.min(MAX_DELTA, d));
                out[idx] = Math.max(0f, out[idx] + d);
            }
        }
    }

    /**
     * Oriented phasor noise: stripes of wavelength {@code lam} running along the slope (crossing
     * the contours), on a grid of jittered points spaced {@code base}. Returns a groove profile about
     * -1.3..0.7, its sharpness set by {@code q} (see below).
     */
    private static float gully(double mx, double mz, float ux, float uz, float base, float lam, float q, int salt) {
        // the point grid is fixed (base wavelength) so neighbouring blocks share points whatever lam is
        double cell = base;
        double sigAlong = 2.6 * base, sigAcross = 0.9 * base;
        int ci = (int) Math.floor(mx / cell), cj = (int) Math.floor(mz / cell);
        double re = 0, im = 0;
        int R = 3;
        for (int a = -R; a <= R; a++) {
            for (int bb = -R; bb <= R; bb++) {
                int kx = ci + a, kz = cj + bb;
                long h = hash(kx, kz, salt);
                double px = (kx + unit(h)) * cell, pz = (kz + unit(h >>> 21)) * cell;
                double dx = mx - px, dz = mz - pz;
                double along = dx * ux + dz * uz, across = -dx * uz + dz * ux;
                // every point within 3 cells lies in this 7x7 search, so tapering each point's weight
                // to zero at 3 cells keeps the sum continuous (a cut-off Gaussian left seams)
                double tap = 1.0 - (dx * dx + dz * dz) / (9.0 * cell * cell);
                if (tap <= 0) continue;
                double w = tap * tap * Math.exp(-0.5 * (along * along / (sigAlong * sigAlong)
                        + across * across / (sigAcross * sigAcross)));
                if (w < 1e-4) continue;
                double ph = 2 * Math.PI * across / lam + 2 * Math.PI * unit(h >>> 42);
                re += w * Math.cos(ph);
                im += w * Math.sin(ph);
            }
        }
        double mag = Math.sqrt(re * re + im * im);
        if (mag < 1e-6) return 0f;
        double v = 0.5 + 0.5 * re / mag;      // 1 on the spur crest, 0 in the groove
        // profile v^q: q 0.5 is a sharp V groove between rounded spurs, q 1 a smooth wave; the
        // mean of v^q (about 0.774 - 0.274 q over this range) is taken off so no ground is raised overall
        // fade where the phasors cancel (rare) instead of snapping the phase
        double conf = Math.min(1.0, mag / 0.25);
        return (float) (conf * 2.0 * (Math.pow(v, q) - (0.774 - 0.274 * q)));
    }

    /**
     * Sparse round features on a jittered grid: each cell of {@code spacing} metres holds one
     * with probability {@code prob}, radius between rMin and rMax, height up to {@code depth}
     * (bigger ones taller). Returns the summed height (m, positive).
     */
    private static float pits(double mx, double mz, double spacing, double prob, double rMin, double rMax,
                              double depth, int salt, double power) {
        int ci = (int) Math.floor(mx / spacing), cj = (int) Math.floor(mz / spacing);
        // (before, only the 14 top bits were read as a share: every cell had a hollow or a tor)
        final boolean even = WorldShapes.measured();
        double sum = 0;
        for (int a = -1; a <= 1; a++) {
            for (int bb = -1; bb <= 1; bb++) {
                long h = hash(ci + a, cj + bb, salt);
                if (unit(h >>> (even ? 44 : 50)) >= prob) continue;
                double sz = unit(h >>> 30);
                double rad = rMin + (rMax - rMin) * sz;
                double px = (ci + a + 0.15 + 0.7 * unit(h)) * spacing;
                double pz = (cj + bb + 0.15 + 0.7 * unit(h >>> 15)) * spacing;
                double q = ((mx - px) * (mx - px) + (mz - pz) * (mz - pz)) / (rad * rad);
                if (q >= 1) continue;
                sum += depth * (0.45 + 0.55 * sz) * Math.pow(1 - q, power);
            }
        }
        return (float) sum;
    }

    private static long hash(int x, int z, int salt) {
        long h = x * 0x9E3779B97F4A7C15L ^ z * 0xC2B2AE3D27D4EB4FL ^ salt * 0x165667B19E3779F9L;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        h *= 0xC4CEB9FE1A85EC53L;
        h ^= h >>> 33;
        return h;
    }

    /** Low 20 bits of h as a number in [0, 1). */
    private static double unit(long h) {
        return (h & 0xFFFFF) / (double) 0x100000;
    }

    private static float smoothstep(float a, float b, float x) {
        float u = Math.max(0f, Math.min(1f, (x - a) / (b - a)));
        return u * u * (3f - 2f * u);
    }
}
