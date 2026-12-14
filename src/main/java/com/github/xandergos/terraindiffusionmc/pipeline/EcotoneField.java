package com.github.xandergos.terraindiffusionmc.pipeline;

/**
 * The inputs of the ecotone biome borders (world biome version 1, see
 * {@link com.github.xandergos.terraindiffusionmc.world.WorldBiomes}): the model's native climate,
 * elevation and landform channels over a window wider than the tile, read at any block position by
 * the same bilinear interpolation the tiles use, and the displacement field through which the zonal
 * part of the classifier reads the climate.
 *
 * <p>Everything here is a pure function of the absolute block position (the native grid is the
 * same for every tile), so tiles join without seams.
 */
final class EcotoneField {
    /** Typical displacement scale (blocks): borders wander by up to about 1.6 times this. */
    static final float WARP_BLOCKS = 96f;
    /** Largest displacement the field can produce (blocks); the native window is padded by it. */
    static final float WARP_MAX = 1.6f * WARP_BLOCKS + 1f;
    /** Wavelengths (blocks) of the displacement octaves, each with half the weight of the one before. */
    private static final float[] WARP_OCTAVES = {256f, 64f};
    /** Cooling (°C) of a fully pole-facing slope, and the moisture gain (fraction) that goes with it. */
    static final float TOPO_T = 1.0f;
    static final float TOPO_P = 0.06f;
    /** Environmental lapse rate (°C per metre) used to bring a displaced temperature to the pixel's own height. */
    static final float LAPSE = 0.0065f;

    /**
     * Amplitude (m) of the height dither of the zonal temperature: the tree line and the other
     * altitudinal belts get a ragged edge (tongues of forest up the slope, meadow down it) even where
     * the climate changes too fast with height for the displacement to show.
     */
    static final float ELEV_JITTER_M = 40f;
    /** Wavelengths (blocks) of the height dither. */
    private static final float[] JITTER_OCTAVES = {64f, 24f};

    private static final FastNoiseLite WARP_X = simplex(424242), WARP_Z = simplex(434343);
    private static final FastNoiseLite JITTER = simplex(454545);

    static final int CLIMATE = 0, ELEV = 4, LAND = 5, CHANNELS = 9;

    private final float[] data;   // (CHANNELS, nH, nW)
    private final int nH, nW, i0n, j0n, scale;

    /**
     * @param climate native climate (4, nH, nW) of the window starting at native row i0n, column j0n
     * @param elev    native elevation (nH, nW) of the same window
     * @param land    native landform channels (4, nH, nW) of the same window
     */
    EcotoneField(float[] climate, float[] elev, float[] land, int nH, int nW, int i0n, int j0n, int scale) {
        int n = nH * nW;
        this.data = new float[CHANNELS * n];
        System.arraycopy(climate, 0, data, CLIMATE * n, 4 * n);
        System.arraycopy(elev, 0, data, ELEV * n, n);
        System.arraycopy(land, 0, data, LAND * n, 4 * n);
        this.nH = nH;
        this.nW = nW;
        this.i0n = i0n;
        this.j0n = j0n;
        this.scale = scale;
    }

    /** Native pixels the window must reach beyond the tile (each side) for a margin of {@code marginBlocks}. */
    static int nativePad(int scale, int marginBlocks) {
        return (int) Math.ceil((WARP_MAX + marginBlocks + 16f) / scale) + 2;
    }

    /**
     * Channel {@code ch} at block row {@code bz}, column {@code bx} (block centres are whole numbers,
     * fractions in between), bilinear on the native grid exactly as the tiles upsample it.
     */
    float sample(int ch, double bz, double bx) {
        double sr = (bz + 0.5) / scale - 0.5 - i0n;
        double sc = (bx + 0.5) / scale - 0.5 - j0n;
        int r0 = (int) Math.floor(sr), c0 = (int) Math.floor(sc);
        float wr = (float) (sr - r0), wc = (float) (sc - c0);
        int r1 = clamp(r0 + 1, nH), c1 = clamp(c0 + 1, nW);
        r0 = clamp(r0, nH);
        c0 = clamp(c0, nW);
        int o = ch * nH * nW;
        return (1 - wr) * ((1 - wc) * data[o + r0 * nW + c0] + wc * data[o + r0 * nW + c1])
                + wr * ((1 - wc) * data[o + r1 * nW + c0] + wc * data[o + r1 * nW + c1]);
    }

    private static int clamp(int v, int n) {
        return Math.max(0, Math.min(n - 1, v));
    }

    /**
     * The displacement (blocks) at a block position, into {@code out} as {dz, dx}: fractal simplex noise
     * with octaves {@link #WARP_OCTAVES}, so a border moves by at most {@link #WARP_MAX} blocks however
     * slowly the climate changes there, and wanders in lobes and fingers on several scales.
     */
    static void displacement(double bz, double bx, float[] out) {
        float dx = 0f, dz = 0f, amp = 1f, norm = 0f;
        for (int o = 0; o < WARP_OCTAVES.length; o++) {
            float wl = WARP_OCTAVES[o];
            float x = (float) (bx / wl), z = (float) (bz / wl);
            dx += amp * WARP_X.GetNoise(x + 17.1f * o, z - 3.7f * o);
            dz += amp * WARP_Z.GetNoise(x - 9.3f * o, z + 21.4f * o);
            norm += amp;
            amp *= 0.5f;
        }
        float k = 1.6f * WARP_BLOCKS / norm;
        out[0] = dz * k;
        out[1] = dx * k;
    }

    /** Height dither (m) at a block position, within about +-{@link #ELEV_JITTER_M}. */
    static float elevationJitter(double bz, double bx) {
        float v = 0f, amp = 1f, norm = 0f;
        for (int o = 0; o < JITTER_OCTAVES.length; o++) {
            float wl = JITTER_OCTAVES[o];
            v += amp * JITTER.GetNoise((float) (bx / wl) + 5.3f * o, (float) (bz / wl) - 11.9f * o);
            norm += amp;
            amp *= 0.5f;
        }
        return ELEV_JITTER_M * 1.4f * v / norm;
    }

    private static FastNoiseLite simplex(int seed) {
        FastNoiseLite n = new FastNoiseLite(seed);
        n.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        n.SetFrequency(1f);
        return n;
    }
}
