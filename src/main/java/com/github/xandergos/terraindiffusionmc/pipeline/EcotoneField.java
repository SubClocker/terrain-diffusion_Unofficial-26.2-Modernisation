package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.world.ExactPlaces;

/**
 * The inputs of the ecotone biome borders (world biome version 1, see
 * {@link com.github.xandergos.terraindiffusionmc.world.WorldBiomes}), read at any block position by
 * the same bilinear interpolation the tiles use, and the displacement field through which the zonal
 * part of the classifier reads the climate.
 *
 * <p>Two native grids:
 * <ul>
 *   <li>the <b>climate grid</b>, wide (the tile plus the largest displacement): the model's large-scale
 *   climate without the local elevation, i.e. the sea-level temperature {@code tBase} and the local
 *   lapse rate {@code beta} of the model's own regression ({@code t = tBase + beta * max(0, elev)}),
 *   temperature seasonality, precipitation and its variability. It comes from the coarse model alone,
 *   so the wide window costs no diffusion inference;</li>
 *   <li>the <b>land grid</b>, narrower: the native elevation, the climate the tile sees (with the
 *   elevation term), and the landform channels (small/large TPI, relief, sea fraction within a disc).</li>
 * </ul>
 *
 * <p>Everything here is a pure function of the absolute block position (the native grid is the same
 * for every tile), so tiles join without seams.
 */
final class EcotoneField {
    /**
     * How far borders wander, all in blocks.
     *
     * @param warp   typical displacement: borders wander by up to about 1.6 times this
     * @param most   largest displacement the field can produce; the climate grid is padded by it
     * @param reach  the local terms (height dither, slope aspect) may move a border by at most this many blocks
     *               along the temperature gradient where they act: on the plains, where the climate hardly changes,
     *               they can not scatter islands of a neighbouring zone far from its border
     * @param lobes  wavelengths of the displacement octaves (lobes, then fingers along them)
     * @param dither wavelengths of the height dither
     */
    record Spread(float warp, float most, float reach, float[] lobes, float[] dither) {
        /** Worlds of scale 1 to 8: the same blocks at every scale. */
        private static final Spread BLOCKS = of(96f, 12f, new float[]{256f, 64f}, new float[]{64f, 24f});

        /** A metre world: what those are in metres at scale 8 (3.75 m a block), and one finer octave, for whoever walks along. */
        private static Spread metres(float perBlock) {
            return of(360f / perBlock, 45f / perBlock, new float[]{960f / perBlock, 240f / perBlock, 60f / perBlock},
                    new float[]{240f / perBlock, 90f / perBlock, 30f / perBlock});
        }

        private static Spread of(float warp, float reach, float[] lobes, float[] dither) {
            return new Spread(warp, 1.6f * warp + 1f, reach, lobes, dither);
        }

        /** For a grid of {@code scale} cells to a native pixel of 30 m. */
        static Spread at(int scale) {
            return ExactPlaces.on() ? metres(30f / scale) : BLOCKS;
        }
    }

    /** Weight of each displacement octave relative to the one before. */
    static final float WARP_FALLOFF = 0.35f;
    /**
     * Largest displacement of the sea fraction (native pixels): it needs the elevation (diffusion
     * inference) over the window, so it is kept short; the coastal climate borders (fog deserts,
     * coastal air) wander by up to this.
     */
    static final int SEA_WARP_NATIVE = 12;
    /** Cooling (°C) of a fully pole-facing slope, and the moisture gain (fraction) that goes with it. */
    static final float TOPO_T = 1.0f;
    static final float TOPO_P = 0.06f;
    /**
     * Height (m) of the dither of the zonal temperature: the tree line and the other altitudinal belts
     * get a ragged edge (tongues of forest up the slope, meadow down it).
     */
    static final float ELEV_JITTER_M = 40f;

    private static final FastNoiseLite WARP_X = simplex(424242), WARP_Z = simplex(434343);
    private static final FastNoiseLite JITTER = simplex(454545);

    /** Climate grid channels: sea-level temperature, temperature SD, precipitation, its CV, lapse rate (°C/m, negative). */
    static final int C_TBASE = 0, C_TSTD = 1, C_P = 2, C_PCV = 3, C_BETA = 4, C_CHANNELS = 5;
    /** Land grid channels: the tile's climate (4, with the elevation term), elevation, landform (4). */
    static final int L_CLIMATE = 0, L_ELEV = 4, L_LAND = 5, L_CHANNELS = 9;

    private final Grid climate, land;
    private final int scale;
    final Spread spread;

    private record Grid(float[] data, int channels, int nH, int nW, int i0n, int j0n) {
    }

    /**
     * @param base   climate without elevation (5, cH, cW) from native row ci0, column cj0
     *               ({@link WorldPipeline#getClimateBase})
     * @param elev   native elevation (lH, lW) from native row li0, column lj0 (inside the climate window)
     * @param landf  landform channels (4, lH, lW) of the same window
     */
    EcotoneField(float[] base, int cH, int cW, int ci0, int cj0,
                 float[] elev, float[] landf, int lH, int lW, int li0, int lj0, int scale) {
        this.scale = scale;
        this.spread = Spread.at(scale);
        this.climate = new Grid(base, C_CHANNELS, cH, cW, ci0, cj0);
        int n = lH * lW, cn = cH * cW;
        float[] d = new float[L_CHANNELS * n];
        for (int r = 0; r < lH; r++) {
            int cr = r + li0 - ci0;
            for (int c = 0; c < lW; c++) {
                int k = r * lW + c, ck = cr * cW + (c + lj0 - cj0);
                float e = elev[k];
                // as WorldPipeline.computeClimate gives it to the tiles
                d[L_CLIMATE * n + k] = base[C_TBASE * cn + ck] + base[C_BETA * cn + ck] * Math.max(0f, e);
                d[(L_CLIMATE + 1) * n + k] = base[C_TSTD * cn + ck];
                d[(L_CLIMATE + 2) * n + k] = base[C_P * cn + ck];
                d[(L_CLIMATE + 3) * n + k] = base[C_PCV * cn + ck];
                d[L_ELEV * n + k] = e;
            }
        }
        System.arraycopy(landf, 0, d, L_LAND * n, 4 * n);
        this.land = new Grid(d, L_CHANNELS, lH, lW, li0, lj0);
    }

    /** Native pixels the climate window must reach beyond the tile (each side) for a margin of {@code marginBlocks}. */
    static int climatePad(int scale, int marginBlocks) {
        return (int) Math.ceil((Spread.at(scale).most + marginBlocks + 16f) / scale) + 2;
    }

    /** Native pixels the land window must reach beyond the tile (each side) for a margin of {@code marginBlocks}. */
    static int landPad(int scale, int marginBlocks) {
        return (int) Math.ceil((seaWarpBlocks(scale) + marginBlocks + 16f) / scale) + 2;
    }

    /** Largest displacement (blocks) of the sea fraction at this scale. */
    static float seaWarpBlocks(int scale) {
        return Math.min(Spread.at(scale).most, SEA_WARP_NATIVE * (float) scale);
    }

    /** The share of the displacement the sea fraction is read through (it is shorter at small scales). */
    float seaWarpFraction() {
        return seaWarpBlocks(scale) / spread.most;
    }

    /** Climate grid channel {@code ch} (C_*) at block row bz, column bx. */
    float base(int ch, double bz, double bx) {
        return sample(climate, ch, bz, bx);
    }

    /** Land grid channel {@code ch} (L_*) at block row bz, column bx. */
    float land(int ch, double bz, double bx) {
        return sample(land, ch, bz, bx);
    }

    /** Bilinear on the native grid exactly as the tiles upsample it (block centres are whole numbers). */
    private float sample(Grid g, int ch, double bz, double bx) {
        double sr = (bz + 0.5) / scale - 0.5 - g.i0n;
        double sc = (bx + 0.5) / scale - 0.5 - g.j0n;
        int r0 = (int) Math.floor(sr), c0 = (int) Math.floor(sc);
        float wr = (float) (sr - r0), wc = (float) (sc - c0);
        int nH = g.nH, nW = g.nW;
        int r1 = clamp(r0 + 1, nH), c1 = clamp(c0 + 1, nW);
        r0 = clamp(r0, nH);
        c0 = clamp(c0, nW);
        float[] data = g.data;
        int o = ch * nH * nW;
        return (1 - wr) * ((1 - wc) * data[o + r0 * nW + c0] + wc * data[o + r0 * nW + c1])
                + wr * ((1 - wc) * data[o + r1 * nW + c0] + wc * data[o + r1 * nW + c1]);
    }

    private static int clamp(int v, int n) {
        return Math.max(0, Math.min(n - 1, v));
    }

    /**
     * The displacement (blocks) at a block position, into {@code out} as {dz, dx}: fractal simplex noise
     * with the octaves {@link Spread#lobes}, so a border moves by at most {@link Spread#most} blocks however
     * slowly the climate changes there, and wanders in lobes and fingers on several scales.
     */
    static void displacement(Spread spread, double bz, double bx, float[] out) {
        float dx = 0f, dz = 0f, amp = 1f, norm = 0f;
        for (int o = 0; o < spread.lobes.length; o++) {
            float wl = spread.lobes[o];
            double x = ExactPlaces.of(bx / wl), z = ExactPlaces.of(bz / wl);
            dx += amp * WARP_X.at(x + 17.1f * o, z - 3.7f * o);
            dz += amp * WARP_Z.at(x - 9.3f * o, z + 21.4f * o);
            norm += amp;
            amp *= WARP_FALLOFF;
        }
        float k = 1.6f * spread.warp / norm;
        out[0] = dz * k;
        out[1] = dx * k;
    }

    /** Height dither (m) at a block position, within about +-{@link #ELEV_JITTER_M}. */
    static float elevationJitter(Spread spread, double bz, double bx) {
        float v = 0f, amp = 1f, norm = 0f;
        for (int o = 0; o < spread.dither.length; o++) {
            float wl = spread.dither[o];
            v += amp * JITTER.at(ExactPlaces.of(bx / wl) + 5.3f * o, ExactPlaces.of(bz / wl) - 11.9f * o);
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
