package com.github.xandergos.terraindiffusionmc.pipeline;

/**
 * Small-scale relief below the diffusion model's 30 m pixel, for worlds with
 * {@link com.github.xandergos.terraindiffusionmc.world.WorldRelief#DETAILED} relief.
 *
 * <p>Upsampled 30 m elevation is smooth between its samples: at large scales whole hillsides and
 * plains come out as flat ramps. Two kinds of detail are added here, both in world metres so tiles
 * join seamlessly:
 * <ol>
 *   <li><b>Micro-relief on gentle ground</b>, by landscape: low swells everywhere; hummocks and
 *   kettles in cold (glacial and periglacial) country; sinkholes on wet limestone; rounded knolls
 *   (tors) on granite. It fades out at the shore and on steep slopes.</li>
 *   <li><b>Gullies and spurs on slopes</b>: grooves running straight downhill, V-shaped in their
 *   floors and rounded on the spurs between, deeper on steeper ground and in soft sediment
 *   (badlands), shallower on granite. Drawn as phasor noise oriented by the local slope, so the
 *   grooves bend with the hillside and never cross it.</li>
 * </ol>
 */
final class ReliefDetail {
    private ReliefDetail() {
    }

    private static final FastNoiseLite SWELL = noise(51_771, FastNoiseLite.NoiseType.OpenSimplex2, 3);
    private static final FastNoiseLite HUMMOCK = noise(52_913, FastNoiseLite.NoiseType.OpenSimplex2, 2);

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
     * @param bm      metres per block
     */
    static void add(float[] out, float[] smooth, float[] padded, float[] climate, int H, int W,
                    int z0, int x0, float bm) {
        int bH = H + 2, bW = W + 2, pW = W + 4;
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
                float t = 10f, p = 600f;
                if (climate != null) {
                    int ir = Math.max(0, Math.min(H - 1, r - 1)), ic = Math.max(0, Math.min(W - 1, c - 1));
                    t = climate[ir * W + ic];
                    p = climate[2 * H * W + ir * W + ic];
                }
                BiomeClassifier.Province prov = BiomeClassifier.province(mx, mz);

                // 1. micro-relief on gentle ground
                float gentle = (1f - smoothstep(0.45f, 1.1f, slope)) * smoothstep(1.5f, 8f, e);
                float d = 0f;
                if (gentle > 0f) {
                    float fx = (float) (mx / 90.0), fz = (float) (mz / 90.0);
                    float micro = 2.6f * SWELL.GetNoise(fx, fz)
                            + 0.9f * SWELL.GetNoise(fx * 3.1f + 17.3f, fz * 3.1f - 5.9f);
                    float cold = smoothstep(6f, -1f, t);
                    if (cold > 0f) {
                        // hummocks and kettles: rounded mounds, sharper hollows
                        float h = HUMMOCK.GetNoise((float) (mx / 48.0), (float) (mz / 48.0));
                        micro += cold * 4.5f * (h > 0f ? h : 1.6f * h);
                    }
                    if (prov == BiomeClassifier.Province.LIMESTONE) {
                        float wet = smoothstep(350f, 750f, p);
                        if (wet > 0f) micro -= wet * pits(mx, mz, 95.0, 0.6, 14.0, 32.0, 7.0, 0x51AB, 2.0);
                    } else if (prov == BiomeClassifier.Province.GRANITE) {
                        micro += pits(mx, mz, 150.0, 0.35, 18.0, 42.0, 6.0, 0x7A11, 1.5);
                    }
                    d += gentle * micro;
                }

                // 2. gullies and spurs on slopes
                float onSlope = smoothstep(0.06f, 0.25f, slope);
                if (onSlope > 0f) {
                    float ux = gx / slope, uz = gz / slope;   // uphill unit vector
                    float k = prov == BiomeClassifier.Province.SOFT_SEDIMENT ? 1.45f
                            : prov == BiomeClassifier.Province.GRANITE ? 0.7f : 1f;
                    float s = Math.min(slope, 1f);
                    for (int o = 0; o < GULLY_LAMBDA.length; o++) {
                        float lam = GULLY_LAMBDA[o];
                        float g = gully(mx, mz, ux, uz, lam, 0x6C1 + 977 * o);
                        d += onSlope * k * GULLY_DEPTH[o] * lam * s * g;
                    }
                }

                d = Math.max(-MAX_DELTA, Math.min(MAX_DELTA, d));
                out[idx] = Math.max(0f, out[idx] + d);
            }
        }
    }

    /**
     * Oriented phasor noise: stripes of wavelength {@code lam} running along the slope (crossing
     * the contours). Returns a groove profile about -1.3..0.7, V-shaped in the groove, round on the spur.
     */
    private static float gully(double mx, double mz, float ux, float uz, float lam, int salt) {
        double cell = lam;                    // one jittered point per lam x lam cell
        double sigAlong = 2.6 * lam, sigAcross = 0.9 * lam;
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
                double w = Math.exp(-0.5 * (along * along / (sigAlong * sigAlong)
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
        // fade where the phasors cancel (rare) instead of snapping the phase
        double conf = Math.min(1.0, mag / 0.25);
        return (float) (conf * (2.0 * Math.sqrt(v) - 1.27));
    }

    /**
     * Sparse round features on a jittered grid: each cell of {@code spacing} metres holds one
     * with probability {@code prob}, radius between rMin and rMax, height up to {@code depth}
     * (bigger ones taller). Returns the summed height (m, positive).
     */
    private static float pits(double mx, double mz, double spacing, double prob, double rMin, double rMax,
                              double depth, int salt, double power) {
        int ci = (int) Math.floor(mx / spacing), cj = (int) Math.floor(mz / spacing);
        double sum = 0;
        for (int a = -1; a <= 1; a++) {
            for (int bb = -1; bb <= 1; bb++) {
                long h = hash(ci + a, cj + bb, salt);
                if (unit(h >>> 50) >= prob) continue;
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
