package com.github.xandergos.terraindiffusionmc.pipeline;

/**
 * feat-desert (desert version 1): aeolian landforms in the terrain heightmap.
 *
 * <p>The dune type follows the wind regime and the sand supply (Fryberger 1979, Wasson and Hyde 1983):
 * <ul>
 *   <li>U, the directional variability of the sand-moving winds (RDP/DP: 1 = one direction), is a smooth
 *   ~60 km field, raised towards 0.9 on coasts (onshore trades, as on the Namib and Peruvian coasts);</li>
 *   <li>S, the sand supply in 0..1, grows with aridity, in basins (negative large-scale TPI), in low-relief
 *   ground, and with a ~25 km "erg" field, so that only part of the arid land is sand sea.</li>
 * </ul>
 * U above ~0.7: crescentic dunes, barchans on low supply and transverse ridges on high supply; U 0.4-0.7:
 * linear (seif) dunes parallel to the wind with real Y-junctions; U below ~0.4: star dunes on high supply and
 * low domes on low supply. Low supply without dunes is a sand sheet; bare gentle arid ground is desert pavement.
 *
 * <p>Everything is a pure function of the world position, the seed and per-column values of the tile
 * pipeline (climate, landform metrics, smooth and carved ground), so tiles join without seams. Lengths are
 * metres; at scale 8 a block is 3.75 m both ways, so slopes are the same in metres and blocks. Each dune
 * shape keeps its slip faces below ~0.6 (31 deg) by construction; the combination is a max of weighted shapes.
 */
public final class DesertDunes {
    /**
     * Surface classes stored per column in {@code HeightmapData.desert}, read by the desert surface rule. The last two hold
     * only where that rule sees a desert biome, so that their borders curve like those of any other ground; a
     * {@link #SHEET} is sand on whatever the plain is made of.
     */
    public static final byte NONE = 0, DUNE = 1, RED_DUNE = 2, SHEET = 3, PAVEMENT = 4, DESERT_SHEET = 5;

    private DesertDunes() {
    }

    private static final float LEE = 0.52f;          // design slip-face slope before warps (about 27-31 deg)
    private static final float LAMBDA_T = 270f;      // transverse crest spacing (m)
    private static final float CELL_B = 420f;        // barchan cell (m)
    private static final float LAMBDA_L = 1500f;     // linear dune spacing (m)
    private static final float CELL_D = 6000f;       // Y-junction (phase defect pair) cell (m)
    private static final float SEG_D = 1250f;        // half length of a defect pair (m)
    private static final float CELL_S = 1500f;
    private static final float JOIN_L = 2000f;       // length over which a ridge end bends into its neighbour (m)       // star dune cell (m)

    /** Per-seed noise set. */
    private static final class Noises {
        final long seed;
        final FastNoiseLite u, erg, drift, sinu, crest, red;
        final double c0, s0;

        Noises(long seed) {
            this.seed = seed;
            u = make(seed, 0x5DE5, 2);
            erg = make(seed, 0x5DE6, 2);
            drift = make(seed, 0x5DE7, 1);
            sinu = make(seed, 0x5DE8, 2);
            crest = make(seed, 0x5DE9, 1);
            red = make(seed, 0x5DEA, 1);
            double ang = ((seed >>> 17) & 0xffff) / 65536.0 * Math.PI * 2.0;
            c0 = Math.cos(ang);
            s0 = Math.sin(ang);
        }

        static FastNoiseLite make(long seed, int salt, int oct) {
            FastNoiseLite n = new FastNoiseLite((int) (seed ^ (seed >>> 32)) * 31 + salt);
            n.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
            n.SetFrequency(1f);
            if (oct > 1) {
                n.SetFractalType(FastNoiseLite.FractalType.FBm);
                n.SetFractalOctaves(oct);
            }
            return n;
        }
    }

    private static volatile Noises noises;

    private static Noises noises(long seed) {
        Noises n = noises;
        if (n == null || n.seed != seed) noises = n = new Noises(seed);
        return n;
    }

    /** Per-tile result: dune height (m) and the fields the surface classes need. */
    public static final class Tile {
        final int H, W;
        final float[] dune, supply, arid, slope, temp, wind;
        /**
         * Among wind-grown crescent dunes: a sheet of sand lies here where no dune does, whatever the plain under it is made
         * of. Patches of it between the first cross ridges, most of the floor in a full sand sea; the rest is bare plain.
         */
        final boolean[] sheet;
        final float blockM;
        final Noises nz;
        final int i1, j1;

        Tile(int H, int W, float blockM, Noises nz, int i1, int j1) {
            this.H = H;
            this.W = W;
            this.blockM = blockM;
            this.nz = nz;
            this.i1 = i1;
            this.j1 = j1;
            int n = H * W;
            dune = new float[n];
            supply = new float[n];
            arid = new float[n];
            slope = new float[n];
            temp = new float[n];
            wind = new float[n];
            sheet = new boolean[n];
        }

        /** {@link #streaks} on a lattice of 15 m (at least one block) fixed to the world, worked out where it is asked for. */
        private float[] uneven;

        /** The unevenness of the sand cover at a column, -1 to 1. */
        private float uneven(int r, int c) {
            int L = Math.max(1, Math.round(15f / blockM)), i0 = Math.floorDiv(i1, L), j0 = Math.floorDiv(j1, L);
            int w = Math.floorDiv(j1 + W - 1, L) - j0 + 2, h = Math.floorDiv(i1 + H - 1, L) - i0 + 2;
            if (uneven == null) java.util.Arrays.fill(uneven = new float[w * h], Float.NaN);
            int gi = i1 + r - i0 * L, gj = j1 + c - j0 * L, k = gi / L * w + gj / L;
            float fz = gi % L / (float) L, fx = gj % L / (float) L;
            for (int q = 0; q < 4; q++) {
                int m = k + (q >> 1) * w + (q & 1);
                if (Float.isNaN(uneven[m])) uneven[m] = streaks(nz, (j0 + m % w) * (double) L * blockM, (i0 + m / w) * (double) L * blockM);
            }
            float a = uneven[k] + (uneven[k + 1] - uneven[k]) * fx, b = uneven[k + w] + (uneven[k + w + 1] - uneven[k + w]) * fx;
            return a + (b - a) * fz;
        }

        /** Surface class per column, whatever the biome (see {@link #DESERT_SHEET}). */
        public byte[][] classes() {
            byte[][] out = new byte[H][W];
            for (int r = 0; r < H; r++) {
                for (int c = 0; c < W; c++) {
                    int q = r * W + c;
                    if (arid[q] <= 0f) continue;
                    if (dune[q] >= 0.5f * blockM) {
                        double X = (j1 + c) * (double) blockM, Z = (i1 + r) * (double) blockM;
                        // iron-stained (older, inland) sands: a ~70 km field, in warm deserts only
                        boolean red = temp[q] > 12f && nz.red.GetNoise((float) (X / 70000.0), (float) (Z / 70000.0)) > 0.25f;
                        out[r][c] = red ? RED_DUNE : DUNE;
                        continue;
                    }
                    if (sheet[q]) {
                        out[r][c] = SHEET;
                        continue;
                    }
                    // sand sheets on the margins of the sand seas and between crescentic dunes; elsewhere the
                    // interdune corridors and the bare plains are reg (desert pavement)
                    float S = supply[q], U = wind[q];
                    if (S > 0f && (Math.abs(S - 0.12f) < FRAY || Math.abs(S - 0.3f) < FRAY || Math.abs(U - 0.66f) < 0.2f * FRAY)) {
                        float f = FRAY * smoothstep(0f, 0.06f, S) * uneven(r, c);
                        S += f;
                        U += 0.2f * f;
                    }
                    if ((S >= 0.12f && S < 0.3f) || (S >= 0.3f && U > 0.66f)) out[r][c] = DESERT_SHEET;
                    else if (arid[q] > 0.7f && slope[q] < 0.05f) out[r][c] = PAVEMENT;
                }
            }
            return out;
        }
    }

    static float smoothstep(float a, float b, float x) {
        float t = Math.max(0f, Math.min(1f, (x - a) / (b - a)));
        return t * t * (3f - 2f * t);
    }

    /**
     * The landform the sand answers to, in the layout of {@link LandformMetrics#compute} (channel 0 is not used): height
     * above the mean of the land, its standard deviation, and the share of sea, on the native grid. The means are
     * taken with a tent window (two box means of radius 16, the same 960 m reach): in a plain box a ridge counts fully the
     * moment it enters. The sea floor counts as sea level, so a steep shelf does not starve the dunes of its coast.
     */
    static float[] landform(float[] elev, int H, int W) {
        int n = H * W, R = LandformMetrics.R_LARGE / 2;
        float[] land = new float[n], sq = new float[n], sea = new float[n];
        for (int q = 0; q < n; q++) {
            float e = Math.max(0f, elev[q]);
            land[q] = e;
            sq[q] = e * e;
            sea[q] = elev[q] < 0f ? 1f : 0f;
        }
        float[] m = box(box(land, H, W, R), H, W, R), m2 = box(box(sq, H, W, R), H, W, R);
        float[] out = new float[LandformMetrics.CHANNELS * n];
        for (int q = 0; q < n; q++) {
            out[n + q] = elev[q] - m[q];
            out[2 * n + q] = (float) Math.sqrt(Math.max(0f, m2[q] - m[q] * m[q]));
        }
        System.arraycopy(box(box(sea, H, W, R), H, W, R), 0, out, 3 * n, n);
        return out;
    }

    /** Box mean of radius R, the window clipped at the grid's edge. */
    private static float[] box(float[] a, int H, int W, int R) {
        float[] t = new float[H * W], o = new float[H * W];
        double[] acc = new double[Math.max(H, W) + 1];
        for (int r = 0; r < H; r++) {
            for (int c = 0; c < W; c++) acc[c + 1] = acc[c] + a[r * W + c];
            for (int c = 0; c < W; c++) {
                int c0 = Math.max(0, c - R), c1 = Math.min(W, c + R + 1);
                t[r * W + c] = (float) ((acc[c1] - acc[c0]) / (c1 - c0));
            }
        }
        for (int c = 0; c < W; c++) {
            for (int r = 0; r < H; r++) acc[r + 1] = acc[r] + t[r * W + c];
            for (int r = 0; r < H; r++) {
                int r0 = Math.max(0, r - R), r1 = Math.min(H, r + R + 1);
                o[r * W + c] = (float) ((acc[r1] - acc[r0]) / (r1 - r0));
            }
        }
        return o;
    }

    /** Aridity weight in 0..1 from P/Pth (Koppen threshold, as the biome classifier): full below 0.35, none above 0.6. */
    static float aridity(float tC, float pMm) {
        float dry = Math.max(0f, pMm) / (20f * Math.max(tC, 0f) + 140f);
        return 1f - smoothstep(0.35f, 0.6f, dry);
    }

    /**
     * Adds the dunes to {@code big} (the carved ground, (H+2) x (W+2), metres) in the tile's inner columns.
     *
     * @param preCarve  the same ground before the river carver (to keep clear of carved channels and banks)
     * @param smoothBig the smooth ground (H+2) x (W+2), for the ground slope
     * @param waterBig  carver water levels (H+2) x (W+2), or null
     * @param terrain   {@link #landform}, upsampled to the tile
     * @return null when no column of the tile is arid (nothing changed)
     */
    public static Tile apply(float[] big, float[] preCarve, float[] smoothBig, short[] waterBig, float[] climate,
                             float[] terrain, int H, int W, int i1, int j1, float blockM, long seed) {
        return apply(big, preCarve, smoothBig, waterBig, climate, terrain, H, W, i1, j1, blockM, seed, null, 0, 0, null);
    }

    /**
     * As above; {@code ground} is the smooth ground around the tile (the upsampled native elevation, metres) with the
     * tile's first column at row {@code groundI}, column {@code groundJ}, at least {@link #groundRadius} + 1 blocks inside
     * it. The Werner dunes need it: their hillside and shore fades are averaged over that many blocks around each
     * column, so tall dunes thin out over a few hundred metres at the edge of a field instead of ending in a wall.
     *
     * @param beside  the most sand (m) that lies on each column beside water ({@link #besideWater}), or null for no water;
     *                asked for only where wind-grown dunes stand
     */
    public static Tile apply(float[] big, float[] preCarve, float[] smoothBig, short[] waterBig, float[] climate,
                             float[] terrain, int H, int W, int i1, int j1, float blockM, long seed,
                             float[][] ground, int groundI, int groundJ, java.util.function.Supplier<float[]> beside) {
        return apply(big, preCarve, smoothBig, waterBig, climate, terrain, H, W, i1, j1, blockM, seed, ground, groundI, groundJ,
                beside, blockM);
    }

    /** As above on a grid whose columns are {@code blockM} apart, with the dunes of a world whose blocks measure {@code worldM}. */
    private static Tile apply(float[] big, float[] preCarve, float[] smoothBig, short[] waterBig, float[] climate,
                              float[] terrain, int H, int W, int i1, int j1, float blockM, long seed,
                              float[][] ground, int groundI, int groundJ, java.util.function.Supplier<float[]> beside, float worldM) {
        int n = H * W;
        // early out on a 9 x 9 sample of the climate
        boolean any = false;
        for (int a = 0; a < 9 && !any; a++) {
            for (int b = 0; b < 9 && !any; b++) {
                int q = (a * (H - 1) / 8) * W + b * (W - 1) / 8;
                if (aridity(climate[q], climate[2 * n + q]) > 0f) any = true;
            }
        }
        if (!any) return null;
        Noises nz = noises(seed);
        boolean werner = com.github.xandergos.terraindiffusionmc.world.WorldDunes.grown();
        int R = groundRadius(blockM);
        float[] groundFade = werner && ground != null && groundI > R && groundJ > R
                && groundI + H + R < ground.length && groundJ + W + R < ground[0].length
                ? groundFade(ground, groundI, groundJ, H, W, blockM) : null;
        float[] most = werner && beside != null ? beside.get() : null;
        Tile t = new Tile(H, W, blockM, nz, i1, j1);
        int WB = W + 2;
        double mid = 0.5 * (blockM - worldM);   // the middle of a native pixel, among the columns it covers; 0 for columns
        // the slow fields (15-60 km) on an 8-block lattice in world coordinates, bilinear in between
        final int L = 8;
        int lj0 = Math.floorDiv(j1, L), li0 = Math.floorDiv(i1, L);
        int lw = Math.floorDiv(j1 + W - 1, L) - lj0 + 2, lh = Math.floorDiv(i1 + H - 1, L) - li0 + 2;
        float[][] lat = new float[werner ? 5 : 4][lw * lh];
        for (int li = 0; li < lh; li++) {
            for (int lj = 0; lj < lw; lj++) {
                double X = (double) (lj0 + lj) * L * blockM, Z = (double) (li0 + li) * L * blockM;
                int k = li * lw + lj;
                lat[0][k] = nz.u.GetNoise((float) (X / 60000.0), (float) (Z / 60000.0));
                lat[1][k] = nz.erg.GetNoise((float) (X / 25000.0), (float) (Z / 25000.0));
                lat[2][k] = nz.drift.GetNoise((float) (X / 15000.0), (float) (Z / 15000.0));
                lat[3][k] = nz.drift.GetNoise((float) (X / 15000.0) + 57.3f, (float) (Z / 15000.0) - 31.9f);
                if (werner) lat[4][k] = crowding(nz, X, Z);
            }
        }
        for (int r = 0; r < H; r++) {
            for (int c = 0; c < W; c++) {
                int q = r * W + c, b = (r + 1) * WB + c + 1;
                float tC = climate[q];
                float A = aridity(tC, climate[2 * n + q]);
                t.temp[q] = tC;
                if (A <= 0f) continue;
                t.arid[q] = A;
                float gx = (smoothBig[b + 1] - smoothBig[b - 1]) / (2f * blockM);
                float gz = (smoothBig[b + WB] - smoothBig[b - WB]) / (2f * blockM);
                float slope = (float) Math.sqrt(gx * gx + gz * gz);
                t.slope[q] = slope;
                double X = (j1 + c) * (double) blockM + mid, Z = (i1 + r) * (double) blockM + mid;
                int gj = j1 + c - lj0 * L, gi = i1 + r - li0 * L;
                int k00 = (gi / L) * lw + gj / L;
                float fx = (gj % L) / (float) L, fz = (gi % L) / (float) L;
                float w00 = (1 - fx) * (1 - fz), w01 = fx * (1 - fz), w10 = (1 - fx) * fz, w11 = fx * fz;

                float tpiL = terrain[n + q], relief = terrain[2 * n + q], sea = terrain[3 * n + q];
                float basin = Math.max(0f, Math.min(1f, 0.5f - tpiL / 60f));
                float flat = 1f - smoothstep(60f, 200f, relief);
                float erg = smoothstep(-0.15f, 0.3f, bil(lat[1], k00, lw, w00, w01, w10, w11));
                float dryRatio = Math.max(0f, climate[2 * n + q]) / (20f * Math.max(tC, 0f) + 140f);
                float S = A * erg * (0.4f + 0.6f * basin) * flat + (dryRatio < 0.1f ? 0.1f * erg : 0f);
                S = Math.max(0f, Math.min(1f, S));
                t.supply[q] = S;

                float presence = smoothstep(0.12f, 0.3f, S);
                if (presence <= 0f) continue;
                // fades: ground slope (no dunes draped over hillsides), shore, carved channels and water
                float ground1 = groundFade != null ? groundFade[q]
                        : (1f - smoothstep(0.04f, 0.10f, slope)) * smoothstep(2f, 10f, preCarve[b]);
                float fade = (werner ? 1f : presence) * ground1 * (most != null ? 1f : 1f - smoothstep(0.3f, 2f, preCarve[b] - big[b]));
                if (waterBig != null && waterBig[b] != RiverCarver.NO_WATER) fade = 0f;
                if (fade <= 0f) continue;

                float U = 0.645f + 0.42f * bil(lat[0], k00, lw, w00, w01, w10, w11);
                U += (0.9f - U) * smoothstep(0.02f, 0.2f, sea) * (U < 0.9f ? 1f : 0f);
                U = Math.max(0.05f, Math.min(0.98f, U));
                t.wind[q] = U;
                double px = X + 1000.0 * bil(lat[2], k00, lw, w00, w01, w10, w11);
                double pz = Z + 1000.0 * bil(lat[3], k00, lw, w00, w01, w10, w11);
                float h = duneHeight(nz, X, Z, px, pz, U, S, presence, werner ? bil(lat[4], k00, lw, w00, w01, w10, w11) : 1f, worldM, werner) * fade;
                if (most != null) h = Math.min(h, most[q]);
                if (werner) t.sheet[q] = S >= 0.3f && U > 0.66f && fade >= 0.5f
                        && nz.crest.GetNoise((float) (X / SHEET_M), (float) (Z / SHEET_M)) < -0.6f + 1.1f * smoothstep(0.3f, 0.9f, S);
                t.dune[q] = h;
                big[b] += h;
            }
        }
        return t;
    }

    /** Pixels that {@link #onPixels} reads round a window: its landforms are exact 32 pixels inside what it reads. */
    static final int PIXELS_RIM = 16;

    /**
     * How high (m) the dunes will stand above the plain on every native pixel of a window, taken in its middle: for
     * those who look for a place before the tiles are made. The same fields as in the tiles, so the two agree; they depend on
     * the world and the place alone. Null where no dune lies.
     *
     * @param ground where the ground round the window comes from
     * @param carved the ground of the window, with the river beds cut in
     * @param water  whether a pixel is water (any value but 0), or null
     */
    static float[] onPixels(WorldPipeline p, long seed, int scale, int i1, int j1, int i2, int j2,
                            com.github.xandergos.terraindiffusionmc.hydro.RiverRouter.Fine ground, float[] carved, byte[] water) {
        int H = i2 - i1, W = j2 - j1, m = PIXELS_RIM, GH = H + 2 * m, GW = W + 2 * m;
        // no desert anywhere near: the climate alone tells, without the ground (its pattern is some 8 km wide)
        boolean any = false;
        for (int i = i1; !any && i < i2 + 64; i += 64) {
            for (int j = j1; !any && j < j2 + 64; j += 64) {
                int a = Math.min(i, i2 - 1), b = Math.min(j, j2 - 1);
                float[] c = p.getReliefClimateBase(a, b, a + 1, b + 1);
                any = aridity(c[0], 0.8f * c[2]) > 0f;
            }
        }
        if (!any) return null;
        float[] elev = ground.get(i1 - m, j1 - m, i2 + m, j2 + m), land = landform(elev, GH, GW);
        float[] cl = p.getReliefClimateBase(i1 - m, j1 - m, i2 + m, j2 + m);
        for (int q = 0; q < GH * GW; q++) cl[q] += cl[4 * GH * GW + q] * Math.max(0f, elev[q]);
        int channels = Math.min(cl.length / (GH * GW), 4), n = H * W;
        float[] climate = new float[channels * n], terrain = new float[LandformMetrics.CHANNELS * n];
        for (int r = 0; r < H; r++) {
            for (int k = 0; k < channels; k++) System.arraycopy(cl, (k * GH + r + m) * GW + m, climate, (k * H + r) * W, W);
            for (int k = 0; k < LandformMetrics.CHANNELS; k++) System.arraycopy(land, (k * GH + r + m) * GW + m, terrain, (k * H + r) * W, W);
        }
        float[][] rows = new float[GH][];
        for (int r = 0; r < GH; r++) rows[r] = java.util.Arrays.copyOfRange(elev, r * GW, (r + 1) * GW);
        float[] smooth = new float[(H + 2) * (W + 2)];
        for (int r = 0; r < H + 2; r++) System.arraycopy(elev, (r + m - 1) * GW + m - 1, smooth, r * (W + 2), W + 2);
        float[] big = smooth.clone();
        short[] wet = water == null ? null : new short[big.length];
        if (wet != null) java.util.Arrays.fill(wet, RiverCarver.NO_WATER);
        for (int r = 0; r < H; r++) {
            for (int c = 0; c < W; c++) {
                int b = (r + 1) * (W + 2) + c + 1;
                big[b] = carved[r * W + c];
                if (wet != null && water[r * W + c] != 0) wet[b] = 0;
            }
        }
        float pixelM = WorldPipelineModelConfig.nativeResolution();
        Tile t = apply(big, smooth, smooth, wet, climate, terrain, H, W, i1, j1, pixelM, seed, rows, m, m,
                water == null ? null : () -> besideWater(water, H, W, pixelM, pixelM / scale), pixelM / scale);
        if (t != null) for (float h : t.dune) if (h > 0f) return t.dune;
        return null;
    }

    /** The most sand (m) on every pixel beside a pixel of water, within three pixels of it. */
    private static float[] besideWater(byte[] water, int H, int W, float pixelM, float blockM) {
        float[] most = new float[H * W];
        java.util.Arrays.fill(most, Float.MAX_VALUE);
        for (int r = 0; r < H; r++) {
            for (int c = 0; c < W; c++) {
                if (water[r * W + c] == 0) continue;
                for (int a = Math.max(0, r - 3); a <= Math.min(H - 1, r + 3); a++) {
                    for (int b = Math.max(0, c - 3); b <= Math.min(W - 1, c + 3); b++) {
                        int q = a * W + b;
                        float d = pixelM * (float) Math.hypot(a - r, b - c);
                        most[q] = Math.min(most[q], Math.max(0f, REPOSE * (d - 2f * blockM)));
                    }
                }
            }
        }
        return most;
    }

    /** How far (radians) from downwind the slip faces of crescents and cross ridges look: 25 degrees, near their horns more. */
    private static final double FAN = Math.toRadians(25);

    /** The share of the domain warp that bends the wind-grown dunes of a single wind: their crests turn less than the drawn ones. */
    private static final double BEND = 0.3;

    /** Size (m) of the patches of sand sheet between the dunes. */
    private static final float SHEET_M = 250f;

    /**
     * How much supply the unevenness of the wind adds or takes at the edge of a sand sheet ({@link #streaks}). The supply is a
     * field many kilometres wide, so without this the edge would run dead straight for hundreds of metres; with it the sand
     * ends in tongues and patches over some 200 m. An estimate, chosen by eye.
     */
    private static final float FRAY = 0.15f;

    /** Streaks of more and less sand, drawn out downwind: 700 m long and 220 m wide, with finer ones of 180 m by 70 m on them. */
    private static float streaks(Noises nz, double X, double Z) {
        double a = X * nz.c0 + Z * nz.s0, b = -X * nz.s0 + Z * nz.c0;
        return 0.7f * nz.sinu.GetNoise((float) (a / 700.0), (float) (b / 220.0))
                + 0.3f * nz.crest.GetNoise((float) (a / 180.0), (float) (b / 70.0));
    }

    /** Rise over run of sand that has slid (32 degrees). */
    private static final float REPOSE = 0.62f;

    /** Rise over run of the banks {@link RiverCarver} lays beside a channel. */
    private static final float BANK_SLOPE = 0.35f;

    /** How far (m) from a lake a dune can still be held down by it: the way over which sand lying at rest climbs to the highest crests. */
    private static final float LAKE_REACH_M = 170f;

    /** Radius (m) over which the Werner dunes' hillside and shore fades are averaged. */
    private static final float GROUND_R_M = 150f;

    /** {@link #GROUND_R_M} in blocks: 40 at scale 8, 20 at scale 4 (a tile knows at least six pixels round itself: 48 and 24). */
    static int groundRadius(float blockM) {
        return Math.round(GROUND_R_M / blockM);
    }

    /**
     * The hillside and shore fade of every column (gentle ground above the sea), averaged over a square of
     * 2 {@link #groundRadius} + 1 blocks: a box mean of a pure function of the smooth ground, so neighbouring tiles agree.
     * A dune scaled by a fade that changes within a few blocks becomes a wall as high as the dune; averaged, the fade
     * takes the whole radius to change. Where half of the square is no ground for dunes, as at the foot of a hill or on a
     * beach, nothing is left of them: the field ends there, as a field of drawn dunes does.
     */
    static float[] groundFade(float[][] g, int gi, int gj, int H, int W, float blockM) {
        int R = groundRadius(blockM), h = H + 2 * R, w = W + 2 * R;
        // summed-area table of the per-column fade over the tile and its margin
        double[] sat = new double[(h + 1) * (w + 1)];
        for (int r = 0; r < h; r++) {
            float[] row = g[gi - R + r], up = g[gi - R + r - 1], dn = g[gi - R + r + 1];
            double acc = 0;
            for (int c = 0; c < w; c++) {
                int x = gj - R + c;
                float gx = (row[x + 1] - row[x - 1]) / (2f * blockM), gz = (dn[x] - up[x]) / (2f * blockM);
                float f = (1f - smoothstep(0.04f, 0.10f, (float) Math.sqrt(gx * gx + gz * gz))) * smoothstep(2f, 10f, row[x]);
                acc += f;
                sat[(r + 1) * (w + 1) + c + 1] = sat[r * (w + 1) + c + 1] + acc;
            }
        }
        float[] out = new float[H * W];
        float inv = 1f / ((2 * R + 1) * (2 * R + 1));
        for (int r = 0; r < H; r++) {
            for (int c = 0; c < W; c++) {
                int r0 = r, r1 = r + 2 * R + 1, c0 = c, c1 = c + 2 * R + 1;
                double sum = sat[r1 * (w + 1) + c1] - sat[r0 * (w + 1) + c1] - sat[r1 * (w + 1) + c0] + sat[r0 * (w + 1) + c0];
                out[r * W + c] = Math.max(0f, Math.min(1f, ((float) sum * inv - 0.5f) / 0.45f));
            }
        }
        return out;
    }

    /** Wind regime U at a column (for probes and the type histogram), without the coastal raise. */
    public static float windVariability(long seed, double X, double Z) {
        Noises nz = noises(seed);
        return Math.max(0.05f, Math.min(0.98f, 0.645f + 0.42f * nz.u.GetNoise((float) (X / 60000.0), (float) (Z / 60000.0))));
    }

    /** Weights of the three families (crescentic, linear, star/dome) for a variability U. */
    public static float[] familyWeights(float U) {
        float wC = smoothstep(0.66f, 0.76f, U);
        float wS = 1f - smoothstep(0.34f, 0.44f, U);
        return new float[]{wC, Math.max(0f, 1f - wC - wS), wS};
    }

    /** The dune height (m) for a given regime and supply, before the fades: for probes and tests. */
    public static float shape(long seed, double X, double Z, float U, float S, float blockM) {
        return shape(seed, X, Z, U, S, blockM, false);
    }

    /** As {@link #shape(long, double, double, float, float, float)}, from the Werner templates when {@code werner}. */
    public static float shape(long seed, double X, double Z, float U, float S, float blockM, boolean werner) {
        Noises nz = noises(seed);
        double px = X + 1000.0 * nz.drift.GetNoise((float) (X / 15000.0), (float) (Z / 15000.0));
        double pz = Z + 1000.0 * nz.drift.GetNoise((float) (X / 15000.0) + 57.3f, (float) (Z / 15000.0) - 31.9f);
        return duneHeight(nz, X, Z, px, pz, U, S, 1f, werner ? crowding(nz, X, Z) : 1f, blockM, werner);
    }

    // ---- Werner (1995) sand-slab dunes ------------------------------------------------------------------

    /*
     * Metres per lattice cell of each template. A slab is a third of a cell, so the templates are scaled the same
     * way across and up and keep the model's slopes (slip faces at the angle of repose, shadow zones at 15 deg).
     * The cell sizes put the emergent spacings at real ones: transverse ridges ~250 m (57 cells) and, on the
     * highest supply, ~500 m; barchans 15-25 m high.
     */
    static final float W_TRANSVERSE = 4.4f, W_BARCHAN = 3.75f;

    /** Gives the slip faces back the half degree that averaging and smoothing took off the stored templates. */
    private static final float SLIP = 1.02f;

    /**
     * One template laid out over the world: (a, cr) in metres in the wind frame, height in metres. With a share {@code w}
     * of its sand under 1 the field sinks as a whole: small dunes vanish, tall ones get lower and narrower, and what is
     * left keeps its slopes. (Heights times w would press every dune flat, and a slip face stands at the angle of repose
     * however small its dune is.)
     */
    static float template(Noises nz, WernerDunes.Kind k, double a, double cr, float cellM, float w) {
        if (w <= 0f) return 0f;
        WernerDunes.Template t = WernerDunes.template(k);
        long hsh = hash(nz.seed, k.ordinal(), Float.floatToIntBits(cellM), 0x3E);
        double u = a / cellM + u01(hsh, 0) * t.n, v = cr / cellM + u01(hsh, 1) * t.n;
        return Math.max(0f, t.at(u, v) - (1f - w) * t.max) * cellM * SLIP / (float) WernerDunes.CELL_IN_SLABS;
    }

    /**
     * The most sand (m) that lies on each column of a tile beside a river or a lake: water eats into the foot of a dune, and
     * the sand above it slides after. Lakes are looked for as far round the tile as the dunes beside them reach, so
     * neighbouring tiles agree.
     * @param big    the finished ground (m), one column wider than the tile on every side
     * @param ground the smooth ground (m), known round the tile; {@code [gi][gj]} is its first column
     * @return null where there is no water near
     */
    static float[] besideWater(int H, int W, int i1, int j1, int scale, float blockM,
                               com.github.xandergos.terraindiffusionmc.hydro.RiverRouter rivers, float[] big,
                               float[][] ground, int gi, int gj) {
        float[][] near = WaterContext.waterNear(H, W, i1, j1, scale, rivers);
        float[] most = near == null ? null : besideRiver(near[1], near[2], big, H, W, blockM);
        int m = Math.min((int) Math.ceil(LAKE_REACH_M / blockM), Math.min(Math.min(gi, gj),
                Math.min(ground.length - gi - H, ground[0].length - gj - W)));
        int hh = H + 2 * m, ww = W + 2 * m, y0 = i1 - m, x0 = j1 - m, cells = com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork.CELL * scale;
        boolean[] lake = null;
        for (int ci = Math.floorDiv(y0, cells); ci <= Math.floorDiv(y0 + hh - 1, cells); ci++) {
            for (int cj = Math.floorDiv(x0, cells); cj <= Math.floorDiv(x0 + ww - 1, cells); cj++) {
                var cell = rivers.cell(ci, cj);
                if (cell == null) continue;
                // the window as the cell's lakes count it (blocks from their origin)
                int oy = y0 - cell.oi * scale, ox = x0 - cell.oj * scale;
                for (var lk : cell.lakes) {
                    // (a lake lies in its own cell only)
                    int r0 = Math.max(Math.max(0, ci * cells - y0), (int) Math.floor(lk.minI * scale) - oy);
                    int r1 = Math.min(Math.min(hh, (ci + 1) * cells - y0), (int) Math.ceil(lk.maxI * scale) - oy + 1);
                    int c0 = Math.max(Math.max(0, cj * cells - x0), (int) Math.floor(lk.minJ * scale) - ox);
                    int c1 = Math.min(Math.min(ww, (cj + 1) * cells - x0), (int) Math.ceil(lk.maxJ * scale) - ox + 1);
                    for (int r = r0; r < r1; r++) {
                        for (int c = c0; c < c1; c++) {
                            if (ground[gi - m + r][gj - m + c] >= lk.level
                                    || !lk.covers((oy + r + 0.5f) / scale, (ox + c + 0.5f) / scale)) continue;
                            if (lake == null) lake = new boolean[hh * ww];
                            lake[r * ww + c] = true;
                        }
                    }
                }
            }
        }
        return lake == null ? most : besideLake(lake, m, H, W, blockM, most);
    }

    /**
     * Beside a river: from two blocks beyond its channel the surface of the sand rises at the angle of repose, the slope of the
     * bank under it included.
     * @param dist  way (m) beyond the edge of the channel
     * @param level the water of the channel (m)
     */
    static float[] besideRiver(float[] dist, float[] level, float[] big, int H, int W, float blockM) {
        float[] most = new float[H * W];
        for (int r = 0; r < H; r++) {
            for (int c = 0; c < W; c++) {
                int q = r * W + c;
                float d = dist[q], bank = Math.max(0f, Math.min(BANK_SLOPE * d, big[(r + 1) * (W + 2) + c + 1] - level[q]));
                most[q] = d >= WaterContext.NEAR_MAX ? Float.MAX_VALUE : Math.max(0f, REPOSE * (d - 2f * blockM) - bank);
            }
        }
        return most;
    }

    /**
     * Beside lakes, known {@code m} columns round the tile: the sand rises at the angle of repose from two blocks away, since
     * the shore wanders a little with the detail of the ground. The smaller of that and {@code most} (null: none).
     */
    static float[] besideLake(boolean[] lake, int m, int H, int W, float blockM, float[] most) {
        int hh = H + 2 * m, ww = W + 2 * m;
        float[] d = new float[hh * ww];
        float far = LAKE_REACH_M / blockM, di = (float) Math.sqrt(2);
        for (int q = 0; q < d.length; q++) d[q] = lake[q] ? 0f : far;
        for (int r = 0; r < hh; r++) {
            for (int c = 0; c < ww; c++) {
                int q = r * ww + c;
                float v = d[q];
                if (c > 0) v = Math.min(v, d[q - 1] + 1f);
                if (r > 0) {
                    v = Math.min(v, d[q - ww] + 1f);
                    if (c > 0) v = Math.min(v, d[q - ww - 1] + di);
                    if (c < ww - 1) v = Math.min(v, d[q - ww + 1] + di);
                }
                d[q] = v;
            }
        }
        for (int r = hh - 1; r >= 0; r--) {
            for (int c = ww - 1; c >= 0; c--) {
                int q = r * ww + c;
                float v = d[q];
                if (c < ww - 1) v = Math.min(v, d[q + 1] + 1f);
                if (r < hh - 1) {
                    v = Math.min(v, d[q + ww] + 1f);
                    if (c < ww - 1) v = Math.min(v, d[q + ww + 1] + di);
                    if (c > 0) v = Math.min(v, d[q + ww - 1] + di);
                }
                d[q] = v;
            }
        }
        float[] out = new float[H * W];
        for (int r = 0; r < H; r++) {
            for (int c = 0; c < W; c++) {
                float v = d[(r + m) * ww + c + m], w = most == null ? Float.MAX_VALUE : most[r * W + c];
                out[r * W + c] = v >= far ? w : Math.min(w, Math.max(0f, REPOSE * (v - 2f) * blockM));
            }
        }
        return out;
    }

    /**
     * How much closer together (over 1) or farther apart (under 1) the domain warp sets the slip faces of the dunes: the
     * largest stretch among the directions these faces look in, downwind and {@link #FAN} to either side. Heights are
     * divided by it: a slip face stands at the angle of repose whether its dune is a long or a short one, and never steeper.
     */
    static float crowding(Noises nz, double X, double Z) {
        double d = 240.0, x = X / 15000.0, z = Z / 15000.0, e = d / 15000.0, k = BEND * 1000.0 / (2 * d);
        double ax = nz.drift.GetNoise((float) (x + e), (float) z) - nz.drift.GetNoise((float) (x - e), (float) z);
        double az = nz.drift.GetNoise((float) x, (float) (z + e)) - nz.drift.GetNoise((float) x, (float) (z - e));
        double bx = nz.drift.GetNoise((float) (x + e) + 57.3f, (float) z - 31.9f) - nz.drift.GetNoise((float) (x - e) + 57.3f, (float) z - 31.9f);
        double bz = nz.drift.GetNoise((float) x + 57.3f, (float) (z + e) - 31.9f) - nz.drift.GetNoise((float) x + 57.3f, (float) (z - e) - 31.9f);
        // gradients, on the ground, of the two coordinates of the wind frame: downwind and across
        double ux = nz.c0 * (1 + k * ax) + nz.s0 * k * bx, uz = nz.c0 * k * az + nz.s0 * (1 + k * bz);
        double vx = -nz.s0 * (1 + k * ax) + nz.c0 * k * bx, vz = -nz.s0 * k * az + nz.c0 * (1 + k * bz);
        double c = Math.cos(FAN), s = Math.sin(FAN), most = ux * ux + uz * uz;
        for (int side = -1; side <= 1; side += 2) {
            double gx = c * ux + side * s * vx, gz = c * uz + side * s * vz;
            most = Math.max(most, gx * gx + gz * gz);
        }
        return (float) Math.max(0.5, Math.sqrt(most));
    }

    /**
     * Crescentic dunes (m) from the Werner templates: barchans on low supply, transverse ridges on high supply, larger
     * ones on the highest (the wavelength grows with the sand available). Where two kinds meet, one rises before the
     * other has sunk, so there is no strip without dunes between them. The ranges of supply are wide, since the slope at
     * which a field sinks adds to its slip faces.
     *
     * <p>Only these dunes of a single wind come from the model. Under two winds its linear dunes are blunt bars one or two
     * kilometres long, where real ones run on for tens; under more winds it piles sand into plain pyramids, whatever the
     * cycle of the winds, where real star dunes grow long sinuous arms (the model of Zhang et al. 2012 that grows them
     * computes the air flow over the dune, which the slab rules leave out). Those types stay the drawn ones.
     *
     * @param w the share of the wind regime and of the field's edge ({@link #template})
     */
    static float wernerCrescent(Noises nz, double a, double cr, float S, float w) {
        float barchans = smoothstep(0.11f, 0.22f, S) * (1f - smoothstep(0.34f, 0.5f, S));
        float ridges = smoothstep(0.23f, 0.38f, S) * (1f - smoothstep(0.8f, 0.96f, S));
        float large = smoothstep(0.58f, 0.86f, S);
        float h = template(nz, WernerDunes.Kind.BARCHAN, a, cr, W_BARCHAN, w * barchans);
        h = Math.max(h, template(nz, WernerDunes.Kind.TRANSVERSE, a, cr, W_TRANSVERSE, w * ridges));
        return Math.max(h, template(nz, WernerDunes.Kind.TRANSVERSE, a, cr, 2f * W_TRANSVERSE, w * large));
    }

    /** Crescentic dunes (m) drawn from their formulas. */
    private static float drawnCrescent(Noises nz, double a, double cr, float S, float blockM) {
        float wB = 1f - smoothstep(0.22f, 0.38f, S);
        float h = 0f;
        if (wB < 1f) h = Math.max(h, (1f - wB) * transverse(nz, a, cr, S, blockM));
        if (wB > 0f) h = Math.max(h, wB * barchan(nz, a, cr, S, blockM));
        return h;
    }

    private static float bil(float[] g, int k, int lw, float w00, float w01, float w10, float w11) {
        return g[k] * w00 + g[k + 1] * w01 + g[k + lw] * w10 + g[k + lw + 1] * w11;
    }

    /**
     * @param X, Z     the position (m)
     * @param px, pz   the position (m) after the domain warp of the wind frame
     * @param presence the fade at the edge of a field, for a little sand; counted only with {@code werner} (the drawn
     *                 dunes take it afterwards)
     * @param crowding {@link #crowding} of the place, for {@code werner}
     */
    static float duneHeight(Noises nz, double X, double Z, double px, double pz, float U, float S, float presence, float crowding,
                            float blockM, boolean werner) {
        float[] w = familyWeights(U);
        // wind frame: a fixed per-seed direction bent by a smooth domain warp (never a varying rotation)
        double a = px * nz.c0 + pz * nz.s0;      // downwind
        double cr = -px * nz.s0 + pz * nz.c0;    // across the wind
        float h = 0f, crescents = 0f;
        if (w[0] > 0f) {
            if (werner) {
                double x = X + BEND * (px - X), z = Z + BEND * (pz - Z);
                crescents = wernerCrescent(nz, x * nz.c0 + z * nz.s0, -x * nz.s0 + z * nz.c0, S, w[0]) / crowding;
            }
            else h = Math.max(h, w[0] * drawnCrescent(nz, a, cr, S, blockM));
        }
        if (w[1] > 0f) h = Math.max(h, w[1] * linear(nz, a, cr, S));
        if (w[2] > 0f) {
            float big = smoothstep(0.4f, 0.6f, S);
            if (big > 0f) h = Math.max(h, w[2] * big * star(nz, a, cr, S, blockM));
            if (big < 1f) h = Math.max(h, w[2] * (1f - big) * dome(nz, a, cr, S, blockM));
        }
        return werner ? Math.max(crescents, h * presence) : h;
    }

    // ---- crescentic: transverse ridges ---------------------------------------------------------------

    static float transverse(Noises nz, double a, double cr, float S, float blockM) {
        float H = Math.min(LAMBDA_T / 11f, Math.max(2f * blockM, 7.5f + 15f * smoothstep(0.3f, 0.9f, S)));
        double warp = nz.sinu.GetNoise((float) (cr / (LAMBDA_T * 2.2)), (float) (a / (LAMBDA_T * 3.0))) * LAMBDA_T * 0.2;
        double ph = (a + warp) / LAMBDA_T;
        float f = (float) (ph - Math.floor(ph));
        float fl = Math.min(0.4f, (H / LEE) / LAMBDA_T);
        float p = f < 1f - fl ? f / (1f - fl) : (1f - f) / fl;
        p = p * (1f - 0.12f * pow8(p));   // rounded brink
        float crest = 0.72f + 0.28f * nz.crest.GetNoise((float) (cr / (LAMBDA_T * 1.5)), (float) (a / (LAMBDA_T * 1.5)));
        return H * p * crest;
    }

    /** x^1.5 for x in 0..1 (crest slope 1.5 H / half width). */
    private static float p15(float x) {
        return x * (float) Math.sqrt(x);
    }

    private static float pow8(float p) {
        float p2 = p * p, p4 = p2 * p2;
        return p4 * p4;
    }

    // ---- crescentic: barchans -------------------------------------------------------------------------

    static float barchan(Noises nz, double a, double cr, float S, float blockM) {
        long ia = (long) Math.floor(a / CELL_B), ic = (long) Math.floor(cr / CELL_B);
        long hsh = hash(nz.seed, ia, ic, 0xBA);
        float prob = 0.9f * Math.max(0.35f, Math.min(1f, S / 0.2f));
        if (u01(hsh, 0) >= prob) return 0f;
        // at least 2 blocks: smaller crescents are invisible at this block size
        float H = 2f * blockM + u01(hsh, 1) * 2.5f * blockM;
        float R = 5.5f * H;
        float room = CELL_B / 2f - R - 5f;
        double ca = (ia + 0.5) * CELL_B + (u01(hsh, 2) * 2f - 1f) * room;
        double cc = (ic + 0.5) * CELL_B + (u01(hsh, 3) * 2f - 1f) * room;
        float u = (float) (a - ca), v = (float) (cr - cc);
        float rr = (u * u + v * v) / (R * R);
        if (rr >= 1f) return 0f;
        float dome = H * (1f - rr);
        // slip face into the lee hollow (a circle shifted downwind); its rim leaves the two horns pointing downwind
        float ci = 0.55f * R, rho = 0.75f * R;
        float din = (float) Math.sqrt((u - ci) * (u - ci) + v * v);
        float lee = LEE * (din - (rho - 0.9f * H / LEE));
        return Math.max(0f, Math.min(dome, lee));
    }

    // ---- linear (seif) dunes with Y-junctions ---------------------------------------------------------

    static float linear(Noises nz, double a, double cr, float S) {
        // Phase across the wind plus point defects: pairs of opposite dislocations along the wind, each adding one
        // ridge between them. A ridge ending at a dislocation is carried on by a connector that bends over to the
        // neighbouring ridge, so the two meet in a Y-junction (the fork opening towards the other end of the pair).
        double c2 = cr + 0.12 * LAMBDA_L * nz.sinu.GetNoise((float) (a / 4000.0) + 311f, (float) (cr / 4000.0));
        double psi = c2 / LAMBDA_L;
        float amp = 1f;
        float H = 15f + 35f * smoothstep(0.3f, 1f, S);
        float wh = Math.max(3.4f * H, 0.2f * LAMBDA_L);
        float conn = 0f;
        long ia = (long) Math.floor(a / CELL_D), ic = (long) Math.floor(cr / CELL_D);
        for (long da = -1; da <= 1; da++) {
            for (long dc = -1; dc <= 1; dc++) {
                long hsh = hash(nz.seed, ia + da, ic + dc, 0x11);
                if (u01(hsh, 0) >= 0.7f) continue;
                double ca = (ia + da) * CELL_D + 1500.0 + u01(hsh, 1) * 3000.0;
                double cc = (ic + dc) * CELL_D + 1500.0 + u01(hsh, 2) * 3000.0;
                double pa = a - ca, pc = c2 - cc;
                if (Math.abs(pa) > SEG_D + JOIN_L + wh || Math.abs(pc) > 2900.0) continue;
                double ax = pa + SEG_D, bx = pa - SEG_D;   // offsets from the two ends along the wind
                double r = Math.sqrt(pa * pa + pc * pc);
                if (r < 2900.0) {
                    double ang = Math.atan2(ax * pc - pc * bx, ax * bx + pc * pc);
                    float taper = 1f - smoothstep(1700f, 2900f, (float) r);
                    double sign = u01(hsh, 3) < 0.5f ? 1.0 : -1.0;
                    psi += sign * taper * ang / (2.0 * Math.PI);
                    float rmin = (float) Math.min(Math.sqrt(ax * ax + pc * pc), Math.sqrt(bx * bx + pc * pc));
                    amp = Math.min(amp, 0.6f + 0.4f * smoothstep(100f, 500f, rmin));
                }
                // connectors: outward from each end, bending half a spacing sideways over JOIN_L
                for (int e = 0; e < 2; e++) {
                    double t = (e == 0 ? -ax : bx) / JOIN_L;   // 0 at the end, 1 at the junction
                    if (t < -0.1 || t > 1.0) continue;
                    float ends = smoothstep(-0.1f, 0f, (float) t) * (1f - smoothstep(0.8f, 1f, (float) t));
                    float tt = (float) Math.max(0.0, t);
                    float side = u01(hsh, 4 + e) < 0.5f ? 1f : -1f;
                    float lat = side * 0.5f * LAMBDA_L * tt * tt * (3f - 2f * tt);
                    float d = (float) Math.abs(pc - lat);
                    if (d < wh) conn = Math.max(conn, H * 0.9f * ends * p15(1f - d / wh));
                }
            }
        }
        double f = psi - Math.rint(psi);
        float d = (float) Math.abs(f) * LAMBDA_L;
        float crest = 0.75f + 0.25f * nz.crest.GetNoise((float) (a / 2500.0) + 91f, (float) (cr / 2500.0));
        float main = d >= wh ? 0f : H * amp * p15(1f - d / wh);
        return crest * Math.max(main, conn);
    }

    // ---- star dunes and domes -------------------------------------------------------------------------

    static float star(Noises nz, double a, double cr, float S, float blockM) {
        long ia = (long) Math.floor(a / CELL_S), ic = (long) Math.floor(cr / CELL_S);
        float best = 0f;
        float big = smoothstep(0.6f, 1f, S);
        for (long da = -1; da <= 1; da++) {
            for (long dc = -1; dc <= 1; dc++) {
                long hsh = hash(nz.seed, ia + da, ic + dc, 0x57);
                if (u01(hsh, 0) >= 0.85f) continue;
                double ca = (ia + da + 0.5) * CELL_S + (u01(hsh, 1) - 0.5) * 0.5 * CELL_S;
                double cc = (ic + dc + 0.5) * CELL_S + (u01(hsh, 2) - 0.5) * 0.5 * CELL_S;
                float pu = (float) (a - ca), pv = (float) (cr - cc);
                if (pu * pu + pv * pv > 950f * 950f) continue;   // beyond the longest arm
                // low domes (reversing dunes) on low supply, pyramidal star dunes on high supply
                float H = Math.max(2f * blockM, (25f + 85f * big) * (0.7f + 0.3f * u01(hsh, 3)));
                float r = (float) Math.sqrt(pu * pu + pv * pv);
                float R0 = 2.8f * H;
                float h = r < R0 ? H * p15(1f - r / R0) : 0f;
                int arms = 3 + (int) (u01(hsh, 4) * 3f);
                float a0 = u01(hsh, 5) * 6.2832f;
                for (int k = 0; k < arms; k++) {
                    float ang = a0 + k * 6.2832f / arms + (u01(hsh, 6 + k) - 0.5f) * 0.9f;
                    float ex = (float) Math.cos(ang), ey = (float) Math.sin(ang);
                    float along = pu * ex + pv * ey, q = -pu * ey + pv * ex;
                    float La = 300f + 300f * u01(hsh, 12 + k);
                    if (along <= 0f || along >= La) continue;
                    q -= 0.15f * along * along / La * (k % 2 == 0 ? 1f : -1f);   // sinuous arms
                    float Ha = 0.85f * H * p15(1f - along / La);
                    float wa = Math.max(2.8f * Ha, 40f);
                    float aq = Math.abs(q);
                    if (aq < wa) h = Math.max(h, Ha * p15(1f - aq / wa));
                }
                best = Math.max(best, h);
            }
        }
        return best;
    }

    /** Low domes and short reversing crests (multidirectional wind, low supply): 2-3 blocks, 100-250 m across. */
    static float dome(Noises nz, double a, double cr, float S, float blockM) {
        final float cell = 320f;
        long ia = (long) Math.floor(a / cell), ic = (long) Math.floor(cr / cell);
        long hsh = hash(nz.seed, ia, ic, 0xD0);
        if (u01(hsh, 0) >= 0.3f + 1.5f * S) return 0f;
        float H = Math.max(2f * blockM, 6f + 5f * u01(hsh, 1));
        float R = Math.min(cell / 2f - 6f, 9f * H);
        float room = cell / 2f - R - 5f;
        double ca = (ia + 0.5) * cell + (u01(hsh, 2) * 2f - 1f) * room;
        double cc = (ic + 0.5) * cell + (u01(hsh, 3) * 2f - 1f) * room;
        float u = (float) (a - ca), v = (float) (cr - cc);
        // a short crest: the dome stretched across a random direction
        float ang = u01(hsh, 4) * 3.1416f, ex = (float) Math.cos(ang), ey = (float) Math.sin(ang);
        float p = (u * ex + v * ey) / 1.0f, q = (-u * ey + v * ex) * 1.6f;
        float rr = (p * p + q * q) / (R * R);
        return rr >= 1f ? 0f : H * (1f - rr) * (1f - rr);
    }

    // ---- hashing ---------------------------------------------------------------------------------------

    static long hash(long seed, long a, long b, int salt) {
        long h = seed * 0x9E3779B97F4A7C15L + a * 0xC2B2AE3D27D4EB4FL + b * 0x165667B19E3779F9L + salt;
        h ^= h >>> 33;
        h *= 0xff51afd7ed558ccdL;
        h ^= h >>> 33;
        h *= 0xc4ceb9fe1a85ec53L;
        h ^= h >>> 33;
        return h;
    }

    static float u01(long h, int k) {
        long x = h + k * 0x9E3779B97F4A7C15L;
        x ^= x >>> 31;
        x *= 0xbf58476d1ce4e5b9L;
        x ^= x >>> 29;
        return (x >>> 40) / (float) (1L << 24);
    }
}
