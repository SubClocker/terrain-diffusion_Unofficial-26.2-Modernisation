package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.weather.Seasons;
import com.github.xandergos.terraindiffusionmc.world.AzonalBiomeToggles;
import com.github.xandergos.terraindiffusionmc.world.ExactPlaces;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;

import static com.github.xandergos.terraindiffusionmc.worldgen.TDBiome.*;

/**
 * Assigns the Terrain Diffusion biome set from the diffusion model's climate
 * channels and the generated landform.
 *
 * <p>Inputs per pixel:
 * <ul>
 *   <li>elevation (m) and slope (m/m),</li>
 *   <li>climate: mean annual temperature (°C, already lapse-adjusted for altitude),
 *       temperature seasonality (std of monthly means x100), annual precipitation (mm)
 *       and precipitation seasonality (coefficient of variation, %),</li>
 *   <li>landform: topographic position at two scales (elevation minus the local
 *       mean, m), local relief (elevation std, m) and the fraction of sea within
 *       about a kilometre.</li>
 * </ul>
 *
 * <p>The decision order is: sea → perennial ice → coast → azonal landforms and
 * wetlands → tree line (tundra / alpine) → zonal vegetation by aridity and
 * temperature. Aridity uses the Köppen threshold {@code Pth = 20·T + 140}; the
 * Mediterranean (summer-dry) signature is inferred from high precipitation
 * seasonality with mild winters. Geological provinces (volcanic, sandstone,
 * limestone, granite, soft sediments) and floristic realms come from cellular
 * noise sized in real metres, so their extent does not depend on world scale.
 */
public final class BiomeClassifier {

    // ------------------------------------------------------------------
    // Tunable thresholds (metres, °C, mm, ratios)
    // ------------------------------------------------------------------
    static final float TREELINE_TMAX = 10.0f;     // warmest-month mean at the tree line
    static final float ECOTONE_TMAX = 12.5f;      // forest-tundra / subalpine band
    /** Mean annual temperature above which a cool-summer lowland is oceanic, not subarctic. */
    static final float MILD_T = 3f;
    static final float ICE_TMAX = -0.5f;          // warmest month below this: perennial ice
    static final float DESERT_RATIO = 0.5f;       // P / Pth
    static final float STEPPE_RATIO = 1.0f;
    static final float SEMIHUMID_RATIO = 1.6f;
    static final float ALPINE_ELEV = 1400f;
    /** Share of the rain that a planet's Mediterranean climate has in its five winter months (evenly spread: 0.41). */
    static final float WINTER_RAIN = 0.45f;

    private static final FastNoiseLite TEMP_NOISE = fbm(12345, 3);
    private static final FastNoiseLite MOIST_NOISE = fbm(23456, 3);
    private static final FastNoiseLite PATCH_NOISE = fbm(34567, 2);
    private static final FastNoiseLite DETAIL_NOISE = fbm(45678, 2);
    private static final FastNoiseLite PROVINCE = cellular(56789);
    private static final FastNoiseLite PROVINCE_WARP = fbm(67890, 2);
    private static final FastNoiseLite REALM = cellular(78901);
    private static final FastNoiseLite SEASON_NOISE = fbm(90123, 3);
    private static final FastNoiseLite CONTACT_WARP = fbm(11223, 3);
    private static final FastNoiseLite VARIANT_NOISE = fbm(24680, 3);
    private static final FastNoiseLite VARIANT_WARP = fbm(13579, 2);
    private static final FastNoiseLite VARIANT_REGION = fbm(97531, 2);
    private static final FastNoiseLite EDGE_NOISE = fbm(86420, 4);

    private static FastNoiseLite fbm(int seed, int octaves) {
        FastNoiseLite n = new FastNoiseLite(seed);
        n.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        n.SetFrequency(1f);
        n.SetFractalType(FastNoiseLite.FractalType.FBm);
        n.SetFractalOctaves(octaves);
        n.SetFractalLacunarity(2f);
        n.SetFractalGain(0.5f);
        return n;
    }

    private static FastNoiseLite cellular(int seed) {
        FastNoiseLite n = new FastNoiseLite(seed);
        n.SetNoiseType(FastNoiseLite.NoiseType.Cellular);
        n.SetFrequency(1f);
        n.SetCellularDistanceFunction(FastNoiseLite.CellularDistanceFunction.EuclideanSq);
        n.SetCellularReturnType(FastNoiseLite.CellularReturnType.CellValue);
        n.SetCellularJitter(0.9f);
        return n;
    }

    /** Geological province of a location. */
    /** Geological provinces (~22 km cells); also drive the strata and ores ({@code worldgen/Geology}). */
    public enum Province { ORDINARY, VOLCANIC, SANDSTONE, LIMESTONE, GRANITE, SOFT_SEDIMENT }

    /** Floristic realm used to pick the regional flavour of Mediterranean scrub and temperate rainforest. */
    public enum Realm { HOLARCTIC, CAPE, AUSTRALASIAN }

    /**
     * Classify biomes for a grid of pixels.
     *
     * @param elev       elevation in metres, (H, W) row-major
     * @param climate    climate (>=4, H, W): temp °C, temp std x100, precip mm, precip CV %; may be null
     * @param terrain    landform (4, H, W): TPI small, TPI large, relief, sea fraction; may be null
     * @param i0         world row (block Z) of the first pixel
     * @param j0         world column (block X) of the first pixel
     * @param elevPadded elevation with 1-pixel padding, (H+2, W+2) row-major
     * @param pixelSizeM size of one pixel in metres
     */
    public static short[] classify(float[] elev, float[] climate, float[] terrain, int i0, int j0,
                                   float[] elevPadded, int H, int W, float pixelSizeM) {
        return classify(elev, climate, terrain, i0, j0, elevPadded, H, W, pixelSizeM, null);
    }

    /**
     * Classify biomes for a grid of pixels, with the rivers and closed basins around them.
     *
     * @param water surface water near each pixel (see {@link WaterContext}); may be null
     */
    public static short[] classify(float[] elev, float[] climate, float[] terrain, int i0, int j0,
                                   float[] elevPadded, int H, int W, float pixelSizeM, WaterContext water) {
        int n = H * W;
        short[] out = new short[n];
        if (climate == null || climate.length < 4 * n) {
            java.util.Arrays.fill(out, TEMPERATE_DECIDUOUS_FOREST.id());
            return out;
        }
        float[] slope = computeSlopeRatio(elevPadded, H, W, pixelSizeM);
        Pixel p = new Pixel();
        for (int r = 0; r < H; r++) {
            for (int c = 0; c < W; c++) {
                int idx = r * W + c;
                double mx = (double) (j0 + c) * pixelSizeM;   // world position in metres
                double mz = (double) (i0 + r) * pixelSizeM;
                p.set(elev[idx], slope[idx], climate, terrain, idx, n, mx, mz, pixelSizeM);
                p.water(water, idx);
                out[idx] = classifyPixel(p).id();
            }
        }
        return despeckle(out, H, W);
    }

    /**
     * Absorbs isolated specks (a pixel sharing its biome with at most 4 of its 5x5 neighbourhood)
     * into the dominant surrounding biome. Biomes are sampled once per 4x4 blocks in game, so a
     * one-block speck would otherwise become a stray biome cell. Narrow strips (beaches, riparian
     * corridors two or more pixels wide) keep enough neighbours to survive.
     */
    static short[] despeckle(short[] ids, int H, int W) {
        if (H < 5 || W < 5) return ids;
        short[] out = ids.clone();
        int[] count = new int[TDBiome.count() + 2];
        short[] touched = new short[25];
        for (int r = 0; r < H; r++) {
            for (int c = 0; c < W; c++) {
                int nt = 0;
                for (int dr = -2; dr <= 2; dr++) {
                    int rr = Math.max(0, Math.min(H - 1, r + dr));
                    for (int dc = -2; dc <= 2; dc++) {
                        int cc = Math.max(0, Math.min(W - 1, c + dc));
                        short id = ids[rr * W + cc];
                        if (count[id]++ == 0) touched[nt++] = id;
                    }
                }
                short own = ids[r * W + c];
                if (count[own] <= 4) {
                    short best = own;
                    int bestCount = 0;
                    for (int k = 0; k < nt; k++) {
                        if (count[touched[k]] > bestCount) { bestCount = count[touched[k]]; best = touched[k]; }
                    }
                    if (bestCount >= 10) out[r * W + c] = best;
                }
                for (int k = 0; k < nt; k++) count[touched[k]] = 0;
            }
        }
        return out;
    }

    // ------------------------------------------------------------------
    // Ecotone worlds (WorldBiomes 1)
    // ------------------------------------------------------------------

    /** Clean-up passes; the second absorbs the specks the first one leaves. */
    private static final int CLEAN_PASSES = 2;

    /** Quarts of margin classified around the tile so the clean-up sees every neighbour. */
    static final int ECO_MARGIN_QUARTS = 2;
    /** Blocks of margin the inputs of {@link #classifyEcotones} must cover around the tile. */
    static final int ECO_MARGIN_BLOCKS = 4 * ECO_MARGIN_QUARTS + 4;

    /**
     * Classifies a tile of an ecotone world. The game reads one biome per 4x4-block column (quart, at
     * its centre block), so only quart centres are classified, over the tile and a margin of
     * {@link #ECO_MARGIN_QUARTS}; the zonal decisions read the climate through the displacement of
     * {@link EcotoneField} (at the pixel's own height), with a height dither and the topoclimate of the
     * slope's aspect bounded to the borders; then single stray quarts are absorbed by their neighbourhood
     * ({@link #cleanQuarts}); the result is filled per block (each block takes its quart's biome).
     *
     * @param elevE      smooth elevation (m) of the window of {@code HE x WE} blocks from block row
     *                   {@code i0E}, column {@code j0E}; it must reach {@link #ECO_MARGIN_BLOCKS} past the tile
     * @param elevPadE   the same with one more block all round, {@code (HE + 2) x (WE + 2)}
     * @param waterE     the water context of that window; may be null
     * @param field      native climate, elevation and landform around the tile
     * @param i1         block row of the tile's first row; j1 its first column; H x W its size
     */
    static short[] classifyEcotones(float[] elevE, float[] elevPadE, int HE, int WE, int i0E, int j0E,
                                    float pixelSizeM, WaterContext waterE, EcotoneField field,
                                    int i1, int j1, int H, int W) {
        int qz0 = Math.floorDiv(i1, 4) - ECO_MARGIN_QUARTS, qx0 = Math.floorDiv(j1, 4) - ECO_MARGIN_QUARTS;
        int qz1 = Math.floorDiv(i1 + H - 1, 4) + ECO_MARGIN_QUARTS, qx1 = Math.floorDiv(j1 + W - 1, 4) + ECO_MARGIN_QUARTS;
        int QH = qz1 - qz0 + 1, QW = qx1 - qx0 + 1;
        short[] q = new short[QH * QW];
        boolean[] crisp = new boolean[QH * QW];
        Pixel p = new Pixel();
        float[] clim = new float[4], terr = new float[4], d = new float[2];
        float seaK = field.seaWarpFraction();
        EcotoneField.Spread spread = field.spread;
        for (int a = 0; a < QH; a++) {
            int bz = 4 * (qz0 + a) + 2;
            int r = Math.max(0, Math.min(HE - 1, bz - i0E));
            for (int b = 0; b < QW; b++) {
                int bx = 4 * (qx0 + b) + 2;
                int c = Math.max(0, Math.min(WE - 1, bx - j0E));
                int idx = r * WE + c;
                for (int ch = 0; ch < 4; ch++) {
                    clim[ch] = field.land(EcotoneField.L_CLIMATE + ch, bz, bx);
                    terr[ch] = field.land(EcotoneField.L_LAND + ch, bz, bx);
                }
                float slope = sobelSlope(elevPadE, WE + 2, r, c, pixelSizeM);
                double mx = (double) bx * pixelSizeM, mz = (double) bz * pixelSizeM;
                p.set(elevE[idx], slope, clim, terr, 0, 1, mx, mz, pixelSizeM);
                p.water(waterE, idx);

                // The zonal climate read through the displacement. The temperature keeps this pixel's own
                // height and lapse rate: only the large-scale sea-level temperature of the model's own
                // regression (t = tBase + beta * elev) is read there, so a displacement never carries a
                // valley's warmth onto a ridge or back (that would bias every curved slope), nor another
                // lapse rate onto high ground.
                EcotoneField.displacement(spread, bz, bx, d);
                double wz = bz + d[0], wx = bx + d[1];
                float betaHere = field.base(EcotoneField.C_BETA, bz, bx);
                float tW = clim[0] + field.base(EcotoneField.C_TBASE, wz, wx) - field.base(EcotoneField.C_TBASE, bz, bx);
                float sW = field.base(EcotoneField.C_TSTD, wz, wx);
                float pW = field.base(EcotoneField.C_P, wz, wx);
                float cvW = field.base(EcotoneField.C_PCV, wz, wx);
                float seaW = field.land(EcotoneField.L_LAND + 3, bz + seaK * d[0], bx + seaK * d[1]);

                // Local terms, bounded by how far they may move a border (the reach along the
                // local temperature gradient), so they ruffle borders and belts but never scatter a
                // neighbouring zone over plains where the climate hardly changes:
                // - a height dither: ragged tree line and altitudinal belts;
                // - topoclimate: pole-facing slopes (the ground rising to the south, +z; the world lies in
                //   one, northern hemisphere, see weather.Seasons) are cooler and moister. The aspect's
                //   cooling may also move a border by what the displacement could along the large-scale
                //   (sea-level) temperature gradient; its moisture only by the local reach.
                float gT = gradient(field, true, EcotoneField.L_CLIMATE, bz, bx);
                float gBase = gradient(field, false, EcotoneField.C_TBASE, bz, bx);
                float localCap = gT * spread.reach();
                float dJit = clampAbs(betaHere * EcotoneField.elevationJitter(spread, bz, bx), localCap);
                int rn = Math.max(0, r - 2), rs = Math.min(HE - 1, r + 2);
                float gz = (elevE[rs * WE + c] - elevE[rn * WE + c]) / ((rs - rn) * pixelSizeM);
                float north = Math.max(-1f, Math.min(1f, 2.5f * gz));
                float gP = gradient(field, false, EcotoneField.C_P, bz, bx) / Math.max(50f, clim[2]);
                float dT = clampAbs(-EcotoneField.TOPO_T * north, localCap + gBase * spread.warp());
                float pf = 1f + clampAbs(EcotoneField.TOPO_P * north, gP * spread.reach());
                p.eco(tW + dJit, sW, pW, cvW, seaW, wx * pixelSizeM, wz * pixelSizeM, dT, pf);

                int k = a * QW + b;
                q[k] = classifyPixel(p).id();
                crisp[k] = !p.zonal;
            }
        }
        short[] clean = q;
        for (int pass = 0; pass < CLEAN_PASSES; pass++) clean = cleanQuarts(clean, crisp, QH, QW);
        short[] out = new short[H * W];
        for (int r = 0; r < H; r++) {
            int a = Math.floorDiv(i1 + r, 4) - qz0;
            for (int c = 0; c < W; c++) {
                out[r * W + c] = clean[a * QW + Math.floorDiv(j1 + c, 4) - qx0];
            }
        }
        return out;
    }

    /** Slope (m/m) by the 3x3 Sobel stencil at (r, c) of a grid whose padded copy is {@code pw} wide. */
    private static float sobelSlope(float[] elevPadded, int pw, int r, int c, float pixelSizeM) {
        int b = r * pw + c;
        float a00 = elevPadded[b], a01 = elevPadded[b + 1], a02 = elevPadded[b + 2];
        float a10 = elevPadded[b + pw], a12 = elevPadded[b + pw + 2];
        float a20 = elevPadded[b + 2 * pw], a21 = elevPadded[b + 2 * pw + 1], a22 = elevPadded[b + 2 * pw + 2];
        float dx = ((a02 + 2 * a12 + a22) - (a00 + 2 * a10 + a20)) / 8f;
        float dy = ((a20 + 2 * a21 + a22) - (a00 + 2 * a01 + a02)) / 8f;
        return (float) Math.sqrt(dx * dx + dy * dy) / pixelSizeM;
    }

    /** Magnitude of a channel's gradient per block, over 16 blocks, on the land or the climate grid. */
    private static float gradient(EcotoneField f, boolean land, int ch, double bz, double bx) {
        float gx = land ? f.land(ch, bz, bx + 8) - f.land(ch, bz, bx - 8) : f.base(ch, bz, bx + 8) - f.base(ch, bz, bx - 8);
        float gz = land ? f.land(ch, bz + 8, bx) - f.land(ch, bz - 8, bx) : f.base(ch, bz + 8, bx) - f.base(ch, bz - 8, bx);
        return (float) Math.sqrt(gx * gx + gz * gz) / 16f;
    }

    private static float clampAbs(float v, float lim) {
        return Math.max(-lim, Math.min(lim, v));
    }

    /**
     * Absorbs stray quarts: a quart sharing its biome with at most one of its 8 neighbours takes the
     * most common climate (zonal) biome around it, unless it is a landform or azonal biome ({@code crisp}: beaches,
     * wetlands, scree, salt flats...), which keep their exact outline. Reads the input only, so the
     * result does not depend on the order; the outer ring (margin) is left as it is.
     */
    static short[] cleanQuarts(short[] q, boolean[] crisp, int QH, int QW) {
        short[] out = q.clone();
        short[] ids = new short[8];
        int[] cnt = new int[8];
        for (int a = 1; a < QH - 1; a++) {
            for (int b = 1; b < QW - 1; b++) {
                int k = a * QW + b;
                if (crisp[k]) continue;
                short own = q[k];
                int same = 0, nd = 0;
                for (int da = -1; da <= 1; da++) {
                    for (int db = -1; db <= 1; db++) {
                        if (da == 0 && db == 0) continue;
                        int kn = k + da * QW + db;
                        short id = q[kn];
                        if (id == own) { same++; continue; }
                        // a landform or azonal neighbour (beach, riverbank, wetland, scree...) is no
                        // candidate: it belongs where its landform is, not on this quart
                        if (crisp[kn]) continue;
                        int j = 0;
                        while (j < nd && ids[j] != id) j++;
                        if (j == nd) { ids[nd] = id; cnt[nd] = 0; nd++; }
                        cnt[j]++;
                    }
                }
                if (same > 1) continue;
                int best = -1;
                for (int j = 0; j < nd; j++) {
                    if (best < 0 || cnt[j] > cnt[best] || (cnt[j] == cnt[best] && ids[j] < ids[best])) best = j;
                }
                if (best >= 0 && cnt[best] >= 2) out[k] = ids[best];
            }
        }
        return out;
    }

    /** {@link #coarse(float, float, float, float, float, float, float, float, double, double)} at the mean height of its surroundings. */
    public static TDBiome coarse(float elev, float slope, float relief, float t, float tStdRaw, float p, float pCv,
                                 double mx, double mz) {
        return coarse(elev, slope, relief, 0f, t, tStdRaw, p, pCv, mx, mz);
    }

    /**
     * The biome the game's decision tree gives a place from large-scale data alone, for maps drawn from coarse cells
     * (the explorer's planet and climate views): the same {@link #classifyPixel} as the world, with the climate
     * perturbed and corrected exactly as {@code Pixel.set} does at (mx, mz) metres, on a site with no river, lake,
     * basin or sea air and no local hollows or crests (the landforms below a coarse cell are unknown).
     *
     * @param elev    elevation (m)
     * @param slope   slope (m/m) of the coarse ground
     * @param relief  local relief (m) to assume: it decides the montane belts and whether flat wet ground floods
     * @param tpi     height (m) over the mean of the surroundings to assume: hollows are wet, rises dry
     * @param t       temperature (degC at this elevation), tStdRaw the model's temperature SD (x100), p rainfall
     *                (mm), pCv its CV (%), as the model's climate channels give them
     */
    public static TDBiome coarse(float elev, float slope, float relief, float tpi, float t, float tStdRaw, float p,
                                 float pCv, double mx, double mz) {
        Pixel x = COARSE.get();
        x.wide = true;
        float[] c = x.coarseClimate, l = x.coarseLand;
        c[0] = t;
        c[1] = tStdRaw;
        c[2] = p;
        c[3] = pCv;
        l[1] = tpi;
        l[2] = relief;
        x.set(elev, slope, c, l, 0, 1, mx, mz, 30f);
        x.water(null, 0);
        return classifyPixel(x);
    }

    /**
     * The biome of one place in a coarse cell whose ground is known only from its mean height and slope: the relief round
     * the place and its height over it are drawn from the statistics of 30 m ground, always the same for the same place,
     * so a map of many places shows the wetlands and mountain belts of the world in their right share.
     *
     * <p>Relief ({@link LandformMetrics}, m) is close to log-normal about a median that grows with the slope of the
     * coarse map. Fitted on 416 windows of 7.7 km of the real Earth (Copernicus DEM GLO-30) and checked against the
     * world's own 30 m tiles: over slopes read across some 15 km {@code 403 (s + 0.0002)^0.825 (z + 30)^0.064}, standard
     * deviation of the logarithm 0.8; across some 50 km {@code 59 (s + 0.0001)^0.485 (z + 30)^0.219}, 1.2. The height
     * over the surroundings scatters by 0.6 of the relief.
     *
     * @param spanM side (m) of the coarse map's cells
     */
    public static TDBiome coarsePlace(float elev, float slope, double spanM, float t, float tStdRaw, float p, float pCv,
                                      double mx, double mz) {
        float wide = r((float) (spanM / 1000.0), 8f, 23f), z = Math.max(0f, elev) + 30f;
        double ln = (1f - wide) * (6.0 + 0.825 * Math.log(slope + 2e-4) + 0.064 * Math.log(z))
                + wide * (4.07 + 0.485 * Math.log(slope + 1e-4) + 0.219 * Math.log(z));
        long h = Double.doubleToLongBits(mx) * 0x9E3779B97F4A7C15L + Double.doubleToLongBits(mz) * 0xC2B2AE3D27D4EB4FL;
        h = (h ^ (h >>> 30)) * 0xBF58476D1CE4E5B9L;
        h = (h ^ (h >>> 27)) * 0x94D049BB133111EBL;
        h ^= h >>> 31;
        float relief = (float) Math.min(400.0, Math.exp(ln + (0.8 + 0.4 * wide) * normal((int) h)));
        return coarse(elev, slope, relief, 0.6f * relief * normal((int) (h >>> 32)), t, tStdRaw, p, pCv, mx, mz);
    }

    /** A standard normal draw from 32 random bits: the sum of four uniform bytes. */
    private static float normal(int bits) {
        int sum = (bits & 255) + ((bits >>> 8) & 255) + ((bits >>> 16) & 255) + (bits >>> 24);
        return (sum - 510f) / 147.8f;
    }

    private static final ThreadLocal<Pixel> COARSE = ThreadLocal.withInitial(Pixel::new);

    /** Backwards-compatible entry without landform input. */
    public static short[] classify(float[] elev, float[] climate, int i0, int j0,
                                   float[] elevPadded, int H, int W, float pixelSizeM) {
        return classify(elev, climate, null, i0, j0, elevPadded, H, W, pixelSizeM);
    }

    // ------------------------------------------------------------------
    // Per-pixel state
    // ------------------------------------------------------------------

    static final class Pixel {
        /** A place of the wide maps, classified on any thread: nothing here may ask the terrain model. */
        boolean wide;
        float elev, slope, t, tStd, tMax, tMin, p, pCv, pth, dry;
        float tpiS, tpiL, relief, sea;
        float patch, detail;
        double mx, mz;
        /** Latitude (degrees) on a planet; NaN in an endless world, which has none. */
        double latitude;
        /** Where the variant patches are read: the pixel itself, or its displaced position in an ecotone world. */
        double vmx, vmz;
        float pixelSizeM;
        Province province;
        /** The rock under any volcanic cover (the province the volcanism ignores): carbonate for travertine. */
        Province basement;
        Realm realm;
        /** Recent volcanism, -1 (none) .. 1 (at a young centre): 2 x {@link Volcanism.Sample#young} - 1. */
        float volcanic;
        /** The volcanism at the pixel ({@link Volcanism}). */
        final Volcanism.Sample vs = new Volcanism.Sample();
        /** Set by {@link #azonal}: the geothermal pixel is a travertine apron. */
        boolean travertine;
        /** Nearness to a river (1 in the channel, 0 beyond the strip it waters). */
        float river;
        /** How far (0..1) the pixel lies inside closed basins, and their floor (m). */
        float basin, basinFloor;
        /** Nearness to open fresh water (1 at the channel edge, 0 beyond ~1 km). */
        float waterNear;
        /** Input buffers of {@link #coarse} (climate, landform), reused per thread. */
        final float[] coarseClimate = new float[4], coarseLand = new float[4];

        /** Distance (m) beyond the edge of the nearest channel ({@link WaterContext#NEAR_MAX}: none near), and its level (m). */
        float riverDist, riverLevel;
        /** Topographic wetness index (NaN unknown) and share of glacial till (0..1), {@link TopoIndices}. */
        float twi, till;
        /** Distance (m) to the sea (NaN unknown), and how open to the waves its shore is (0..1), {@link Shore}. */
        float seaDist, exposure;
        /** Level (m) of the spring high water where it comes to the place, {@link Shore#DRY} elsewhere. */
        float highWater;
        /** Ground a river has built (0..1), its age (0 youngest .. 1), its salt (0..1) and its wave-built sand (0..1). */
        float delta, deltaAge, deltaSalt, deltaBeach;
        /** Level (m) the water of a delta's arms and basins stands at (NaN unknown). */
        float deltaWater;
        /** Crest of an old beach on the plain of a delta: a ridge of sand that stands dry above the swales beside it. */
        boolean ridge;

        void water(WaterContext w, int idx) {
            riverDist = w != null && w.riverDist() != null ? w.riverDist()[idx] : WaterContext.NEAR_MAX;
            riverLevel = riverDist < WaterContext.NEAR_MAX ? w.riverLevel()[idx] : 0f;
            twi = w != null && w.twi() != null ? w.twi()[idx] : Float.NaN;
            till = w != null && w.till() != null ? w.till()[idx] : 0f;
            seaDist = w != null && w.seaDist() != null ? w.seaDist()[idx] : Float.NaN;
            exposure = w != null && w.exposure() != null ? w.exposure()[idx] : 0.5f;
            highWater = w != null && w.highWater() != null ? w.highWater()[idx] : Shore.DRY;
            delta = w != null && w.delta() != null ? w.delta()[idx] : 0f;
            deltaAge = delta > 0f && w.deltaAge() != null ? w.deltaAge()[idx] : 1f;
            deltaSalt = delta > 0f && w.deltaSalt() != null ? w.deltaSalt()[idx] : 0f;
            deltaBeach = delta > 0f && w.deltaBeach() != null ? w.deltaBeach()[idx] : 0f;
            deltaWater = delta > 0f && w.deltaWater() != null ? w.deltaWater()[idx] : Float.NaN;
            wetKnown = false;
            river = w != null && w.riverside() != null ? w.riverside()[idx] : 0f;
            waterNear = w != null && w.waterNear() != null ? w.waterNear()[idx] : 0f;
            basin = w != null && w.basin() != null ? w.basin()[idx] : 0f;
            basinFloor = basin > 0f ? w.basinFloor()[idx] : 0f;
            // rims stand beside their arm; high ground far from every arm is a beach ridge
            ridge = onDelta() && !Float.isNaN(deltaWater) && elev - deltaWater + 0.15f * detail >= DELTA_RIM
                    && riverDist > DELTA_LEVEE * (1f + 0.5f * detail);
            if (ridge) province = basement = Province.SANDSTONE;   // sand, whatever the rock below
        }

        /** Whether the place lies on the plain a river has built, which ends in patches, and not on the beach at its edge. */
        boolean onDelta() {
            return delta > 0f && deltaBeach <= 0.5f && slope <= 0.15f && delta >= 0.5f + 0.35f * detail;
        }

        void set(float elev, float slope, float[] climate, float[] terrain, int idx, int n,
                 double mx, double mz, float pixelSizeM) {
            this.elev = elev;
            this.slope = slope;
            this.mx = mx;
            this.mz = mz;
            this.vmx = mx;
            this.vmz = mz;
            this.hasEco = false;
            this.pixelSizeM = pixelSizeM;
            this.latitude = WorldPlanet.active() ? WorldPlanet.latitudeAtMetres(mz) : Double.NaN;
            // climate, gently perturbed so zone borders are irregular rather than iso-lines
            float tNoise = TEMP_NOISE.GetNoise((float) (mx / 9000.0), (float) (mz / 9000.0));
            float mNoise = MOIST_NOISE.GetNoise((float) (mx / 7000.0), (float) (mz / 7000.0));
            this.t = climate[idx] + 0.8f * tNoise;
            this.p = Math.max(0f, climate[2 * n + idx]) * (1f + 0.12f * mNoise);
            // The seasonality channels are very smooth (bilinear from ~8 km cells), so a threshold on
            // them would draw long straight borders along the interpolation creases: roughen them.
            float sNoise = SEASON_NOISE.GetNoise((float) (mx / 1800.0), (float) (mz / 1800.0));
            this.pCv = climate[3 * n + idx] + 4f * sNoise;
            this.pth = 20f * Math.max(t, 0f) + 140f;
            this.dry = p / pth;
            this.tStd = correctedSeasonality(Math.max(0f, climate[n + idx] / 100f), t, dry) - 0.3f * sNoise;
            float amp = 1.414f * tStd;
            this.tMax = t + amp;
            this.tMin = t - amp;
            if (terrain != null && terrain.length >= 4 * n) {
                this.tpiS = terrain[idx];
                this.tpiL = terrain[n + idx];
                this.relief = terrain[2 * n + idx];
                this.sea = terrain[3 * n + idx];
            } else {
                this.tpiS = 0f; this.tpiL = 0f; this.relief = 0f; this.sea = elev < 0f ? 1f : 0f;
            }
            this.patch = PATCH_NOISE.GetNoise((float) (mx / 2500.0), (float) (mz / 2500.0));
            this.detail = DETAIL_NOISE.GetNoise((float) (mx / 700.0), (float) (mz / 700.0));
            Volcanism.sample(mx, mz, vs);
            this.basement = basementProvince(mx, mz);
            this.province = vs.rock > VOLCANIC_ROCK ? Province.VOLCANIC : basement;
            this.realm = realm(mx, mz);
            this.volcanic = 2f * vs.young - 1f;
            this.travertine = false;
        }

        // ---- ecotone worlds (WorldBiomes 1): a raw and a displaced ("eco") climate ----
        /** Whether {@link #eco} was set: the zonal decisions then read the displaced climate. */
        boolean hasEco;
        /** Whether the last {@link #baseBiome} reached the climate (zonal) decisions. */
        boolean zonal;
        private final float[] raw = new float[11], eco = new float[11];
        private double rawVx, rawVz, ecoVx, ecoVz;

        /**
         * Sets the displaced climate of an ecotone world: the four climate channels (as the model gives
         * them), the sea fraction and the noise read at the displaced position (metres), plus the
         * topoclimate offsets. The raw state (as {@link #set} left it) is kept for the azonal decisions.
         */
        void eco(float tRaw, float tStdRaw, float pRaw, float pCvRaw, float seaD, double wmx, double wmz,
                 float dT, float pFactor) {
            save(raw);
            rawVx = mx; rawVz = mz;
            float tNoise = TEMP_NOISE.GetNoise((float) (wmx / 9000.0), (float) (wmz / 9000.0));
            float mNoise = MOIST_NOISE.GetNoise((float) (wmx / 7000.0), (float) (wmz / 7000.0));
            this.t = tRaw + 0.8f * tNoise + dT;
            this.p = Math.max(0f, pRaw) * (1f + 0.12f * mNoise) * pFactor;
            float sNoise = SEASON_NOISE.GetNoise((float) (wmx / 1800.0), (float) (wmz / 1800.0));
            this.pCv = pCvRaw + 4f * sNoise;
            this.pth = 20f * Math.max(t, 0f) + 140f;
            this.dry = p / pth;
            this.tStd = correctedSeasonality(Math.max(0f, tStdRaw / 100f), t, dry) - 0.3f * sNoise;
            float amp = 1.414f * tStd;
            this.tMax = t + amp;
            this.tMin = t - amp;
            this.sea = seaD;
            this.patch = PATCH_NOISE.GetNoise((float) (wmx / 2500.0), (float) (wmz / 2500.0));
            this.detail = DETAIL_NOISE.GetNoise((float) (wmx / 700.0), (float) (wmz / 700.0));
            save(eco);
            ecoVx = wmx; ecoVz = wmz;
            hasEco = true;
            useRaw();
        }

        /** The pixel's own climate (sea, ice, coast and azonal decisions). No-op in classic worlds. */
        void useRaw() {
            if (!hasEco) return;
            load(raw);
            vmx = rawVx; vmz = rawVz;
        }

        /** The displaced climate (tree line, zonal biomes and their variants). No-op in classic worlds. */
        void useEco() {
            if (!hasEco) return;
            load(eco);
            vmx = ecoVx; vmz = ecoVz;
        }

        private void save(float[] a) {
            a[0] = t; a[1] = tStd; a[2] = tMax; a[3] = tMin; a[4] = p; a[5] = pCv; a[6] = pth; a[7] = dry;
            a[8] = sea; a[9] = patch; a[10] = detail;
        }

        private void load(float[] a) {
            t = a[0]; tStd = a[1]; tMax = a[2]; tMin = a[3]; p = a[4]; pCv = a[5]; pth = a[6]; dry = a[7];
            sea = a[8]; patch = a[9]; detail = a[10];
        }

        // ---- the water table (GroundWater), worked out once per pixel from its own (raw) climate ----
        private boolean wetKnown;
        private int wetClass;
        private float surplus, conv;
        /** How many times over the year's surplus fills the ground (1: just to the surface); more stands as open water. */
        private float excess;
        /** Depth (m) of the water table; infinite where the ground is steep or hilly. */
        float wtd = Float.POSITIVE_INFINITY;

        /** Dry ground, ground flooded in the wet season only, ground wet all year. */
        static final int DRY = 0, SEASONAL = 1, WET = 2;
        /** Depth (m) of the water table that still counts as wet ground. */
        static final float WET_DEPTH = 0.15f;

        /**
         * How wet the ground is ({@link GroundWater}), from this pixel's own climate, so call it before
         * {@link #useEco}: all the year where the year's surplus holds the water table at the surface, in the wet
         * season where only the wettest months' surplus does.
         */
        int wetness() {
            if (wetKnown) return wetClass;
            wetKnown = true;
            wetClass = DRY;
            wtd = Float.POSITIVE_INFINITY;
            surplus = 0f;
            conv = 0f;
            excess = 0f;
            if (slope > 0.2f || relief > 60f) return DRY;
            surplus = GroundWater.surplus(t, p);
            if (ridge) {
                // sand drains to the swales: between two of them 230 m apart 1500 mm of surplus raise the water 0.2 m
                // (w a^2 / 2T with a = 115 m, 10 m of sand at 15 m a day)
                wtd = Math.max(0f, elev - deltaWater - 0.2f);
                return DRY;
            }
            float tr = GroundWater.transmissivity(tMin, basement, till);
            float lam = GroundWater.ratio(surplus, tr, relief);
            float depth = GroundWater.depth(lam, tpiL, relief);
            // the slopes' water gathering on a gentle valley floor
            conv = GroundWater.convergence(surplus, tr, twi);
            if (conv > 1f && slope < 0.02f && tpiL < 0f) depth = 0f;
            float above = Float.POSITIVE_INFINITY;
            if (riverDist < WaterContext.NEAR_MAX) {
                // a river drains the ground beside it down to its own level, however wet the plain
                above = elev - riverLevel;
                depth = Math.max(depth, above - GroundWater.mound(surplus, tr, riverDist));
            }
            wtd = depth;
            excess = Math.max(lam, conv);
            float z = tpiL / Math.max(1f, relief), pe = GroundWater.pet(t);
            if (depth < WET_DEPTH && slope < 0.03f && z < GroundWater.lowest(surplus, pe - p)) {
                wetClass = WET;
            } else if (slope < 0.02f) {
                // the wet season: the surplus of the wettest third of the year, at the rate it falls
                float wetP = p * (1f + 1.2f * Math.max(0f, pCv) / 100f);
                float sw = GroundWater.surplus(t, wetP);
                float ls = GroundWater.ratio(sw, tr, relief) / SEASON_LAG;
                float ds = GroundWater.depth(ls, tpiL, relief);
                if (above < Float.POSITIVE_INFINITY) ds = Math.max(ds, above - GroundWater.mound(sw / SEASON_LAG, tr, riverDist));
                // floodplain: ground a river in flood reaches
                boolean floodplain = riverDist < 300f && above < FLOOD_HEIGHT && slope < 0.01f && tpiL < 1f;
                if (ds < WET_DEPTH && pCv > 45f && z < GroundWater.lowest(sw, pe - wetP) || floodplain) wetClass = SEASONAL;
            }
            return wetClass;
        }

        /** A wet season is a third of the year, too short to fill the ground as a lasting surplus would. */
        static final float SEASON_LAG = 3f;
        /** Height (m) above a river's level its yearly floods reach. */
        static final float FLOOD_HEIGHT = 1.5f;

        /** Moisture index: rain over potential evapotranspiration. */
        float moisture() {
            return p / GroundWater.pet(t);
        }

        /**
         * Climate in which peat builds up on wet ground: cool, rain above evaporation the year round. The limits are
         * those of the real Earth's organic soils (SoilGrids against ERA5: they cover 0-2 % of the land where P/PET is
         * under 1.5, 10-25 % where it is 2-3 and near half where it is 3-5; nine tenths have a rain CV under 55 %; above
         * 10 degC they are rare outside the everwet tropics).
         */
        boolean peatClimate() {
            return t < 10f && pCv < 60f && moisture() > 1.5f;
        }

        /** Whether the peat is fed by ground water rather than by rain alone: lime-rich rock, a valley's seepage, a shore. */
        boolean fed() {
            return basement == Province.LIMESTONE || riverDist < 120f || conv > 4f && tpiL < -0.7f * relief;
        }

        /**
         * Mediterranean climate signature: mild, frost-free winters, moderate seasonality and
         * strongly seasonal rain of moderate total. Endless worlds do not know when the rain falls, so there monsoon
         * climates are kept out by the frost-free/moderate-total limits only.
         */
        boolean mediterranean() {
            if (t < 11f || t > 21f || tMin <= 1f || tStd < 2f || tStd > 7.5f || p <= 250f || p >= 1100f) return false;
            if (Double.isNaN(latitude)) return pCv >= 55f;
            // a planet has latitudes: winter rain falls between the subtropical highs and the westerlies, on the west side
            // of the land; the same seasonality on the east side and towards the equator is the summer rain of the monsoon
            return pCv >= 45f && Math.abs(latitude) > 28.0 && Math.abs(latitude) < 47.0
                    && Seasons.winterRainShare(mx, mz, t, tStd, p, pCv, elev) > WINTER_RAIN;
        }

        boolean tropical() {
            return t >= 19f && tMin >= 14f;
        }

        /**
         * Tropical climate regime judged at sea level: the model's temperatures are already lapse-adjusted,
         * so tropical highlands (East Africa, the Andes) fail {@link #tropical()} although their climate is
         * tropical. Above 1000 m the lapse is added back and the small seasonal range is required instead.
         */
        boolean tropicalRegime() {
            if (elev <= 1000f) return tropical();
            float lift = 0.0055f * elev;
            return tStd < 3.5f && t + lift >= 19f && tMin + lift >= 14f;
        }

        boolean montane() {
            return elev > ALPINE_ELEV || (elev > 800f && relief > 160f);
        }

        /**
         * Whether sea spray and sea fog reach the place: some 600 m inland behind an open shore, 250 m behind a quiet one,
         * further along some reaches than others, never to one line (the spray's salt falls off over a few hundred metres,
         * Gustafsson and Franzen 1996).
         */
        boolean coastalAir() {
            if (Float.isNaN(seaDist)) return sea > 0.002f;
            return seaDist < (250f + 700f * exposure) * Math.max(0.2f, 1f + 0.9f * detail + 0.5f * patch);
        }

        /** Shared threshold jitter (about -1..1) so transitional bands wander instead of following iso-lines. */
        float jitter() {
            return Math.max(-1f, Math.min(1f, 1.2f * patch + 0.8f * detail));
        }

        /** Oceanic climate: small seasonal range and wet, where the tree line is birch rather than conifer. */
        boolean oceanic() {
            return tStd < 5f && dry >= 1.5f;
        }
    }

    /**
     * The model's temperature seasonality (SD of monthly means) sits near 6 °C across all hot
     * climates, wet or dry, where real values run from ~0.5 °C in the wet tropics to 5-7 °C in
     * hot deserts. Remove that warm-climate bias (none at or below 2 °C, up to 4.5 °C in hot
     * humid climates, less where it is arid) so tropical, oceanic and Mediterranean climates
     * are recognised. Calibrated against the model's land distribution. Not on planet worlds, whose seasonality
     * comes from latitude and continentality.
     */
    static float correctedSeasonality(float sdRaw, float t, float dry) {
        float own = Seasons.ownSd(sdRaw);   // a planet's climate has no such bias
        if (!Float.isNaN(own)) return own;
        float bias = Math.min(4.5f, Math.max(0f, 0.25f * (t - 2f)));
        if (dry < 0.5f) bias *= 0.3f;
        else if (dry < 1.0f) bias *= 0.7f;
        return Math.max(0.4f, sdRaw - bias);
    }

    /**
     * The climate a pixel is classified with, for the vegetation: the model's channels (t °C, tStd ×100,
     * p mm, pCv %) at world position (metres) perturbed and corrected exactly as {@code Pixel.set} does.
     * Writes t, tStd, p and pCv into {@code out[0..3]}.
     */
    public static void floraClimate(float tRaw, float tStdRaw, float pRaw, float pCvRaw, double mx, double mz, float[] out) {
        float tNoise = TEMP_NOISE.GetNoise((float) (mx / 9000.0), (float) (mz / 9000.0));
        float mNoise = MOIST_NOISE.GetNoise((float) (mx / 7000.0), (float) (mz / 7000.0));
        float t = tRaw + 0.8f * tNoise;
        float p = Math.max(0f, pRaw) * (1f + 0.12f * mNoise);
        float sNoise = SEASON_NOISE.GetNoise((float) (mx / 1800.0), (float) (mz / 1800.0));
        float dry = p / (20f * Math.max(t, 0f) + 140f);
        out[0] = t;
        out[1] = correctedSeasonality(Math.max(0f, tStdRaw / 100f), t, dry) - 0.3f * sNoise;
        out[2] = p;
        out[3] = pCvRaw + 4f * sNoise;
    }

    /** Volcanic rock above which the province is volcanic ({@link Volcanism#rock}). */
    static final float VOLCANIC_ROCK = 0.5f;

    /**
     * Province at world position (metres). Volcanic where {@link Volcanism} puts volcanic rock (arcs, rifts,
     * hotspots, flood basalts, old volcanic ground); elsewhere the sedimentary and crystalline provinces, ~22 km cells.
     */
    public static Province province(double mx, double mz) {
        if (Volcanism.rock(mx, mz) > VOLCANIC_ROCK) return Province.VOLCANIC;
        return basementProvince(mx, mz);
    }

    /** The province without the volcanic cover: what lies under it (pure function of position). */
    public static Province basementProvince(double mx, double mz) {
        float wx = (float) (mx / 1000.0), wz = (float) (mz / 1000.0);
        // Voronoi cells give straight contacts: warp them at regional (18 km) and outcrop (1.5 km)
        // scale, independently in x and z, so geological borders wander like real ones.
        float ux = wx + 6f * PROVINCE_WARP.GetNoise(wx / 18f, wz / 18f)
                + 0.6f * CONTACT_WARP.GetNoise(wx / 1.5f, wz / 1.5f);
        float uz = wz + 6f * PROVINCE_WARP.GetNoise(wx / 18f + 71.3f, wz / 18f - 37.9f)
                + 0.6f * CONTACT_WARP.GetNoise(wx / 1.5f - 53.1f, wz / 1.5f + 91.7f);
        float v = PROVINCE.GetNoise(ux / 22f, uz / 22f);   // ~22 km cells
        // (below -0.90 the cells were volcanic before the volcanism had places of its own: now ordinary ground)
        if (v < -0.90f) return Province.ORDINARY;
        if (v < -0.62f) return Province.SANDSTONE;
        if (v < -0.36f) return Province.LIMESTONE;
        if (v < -0.12f) return Province.GRANITE;
        if (v < 0.06f) return Province.SOFT_SEDIMENT;
        return Province.ORDINARY;
    }

    /**
     * Steepest a simplex noise of one octave gets, a unit of its place: its three corners give 99.84 a^4 (g . d) each, a =
     * 0.5 - d^2, whose gradient is never above 7.9.
     */
    private static final double STEEPEST = 24;
    /** How far (22 km cells) the warped place that the province is read at goes in a km at most: see {@link #basementProvince}. */
    private static final double WARPED = (1 + Math.sqrt(2) * STEEPEST * (6 * 4.0 / 3 / 18 + 0.6 * 12.0 / 7 / 1.5)) / 22;

    /** {@link #basementProvince} of all ground within r km of a place (metres), or null: a border may run through it. */
    private static Province basementAround(double mx, double mz, double r) {
        float wx = (float) (mx / 1000.0), wz = (float) (mz / 1000.0);
        float ux = wx + 6f * PROVINCE_WARP.GetNoise(wx / 18f, wz / 18f)
                + 0.6f * CONTACT_WARP.GetNoise(wx / 1.5f, wz / 1.5f);
        float uz = wz + 6f * PROVINCE_WARP.GetNoise(wx / 18f + 71.3f, wz / 18f - 37.9f)
                + 0.6f * CONTACT_WARP.GetNoise(wx / 1.5f - 53.1f, wz / 1.5f + 91.7f);
        // (places are floats here: far out they are a little off)
        double moved = (r + 16 * Math.ulp(Math.max(Math.abs(wx), Math.abs(wz)))) * WARPED + 1e-3;
        return PROVINCE.cellRoom(ux / 22f, uz / 22f) > moved ? basementProvince(mx, mz) : null;
    }

    /**
     * {@link #province} of the blocks of a window. Provinces are tens of kilometres wide, so most squares of blocks are of
     * one, which is looked up once for all of them; only where a border may run through a square is each block asked.
     */
    static final class Provinces {
        private static final int SIDE = 8;
        private final long z0, x0;
        private final double bm;
        private final int across;
        /** Per square: whether it was looked at and may hold volcanic rock, and its one basement, if it has. */
        private final byte[] state;
        private final Province[] one;

        /** Of H x W blocks from block (z0, x0) on, bm metres a block. */
        Provinces(int H, int W, long z0, long x0, double bm) {
            this.z0 = z0;
            this.x0 = x0;
            this.bm = bm;
            across = (W + SIDE - 1) / SIDE;
            state = new byte[(H + SIDE - 1) / SIDE * across];
            one = new Province[state.length];
        }

        /** The province at the corner of block (r, c) of the window, as {@link #province} has it. */
        Province at(int r, int c) {
            int q = r / SIDE * across + c / SIDE;
            if (state[q] == 0) look(q, r / SIDE, c / SIDE);
            Province p = one[q];
            if (p != null && state[q] == 1) return p;
            double mx = (x0 + c) * bm, mz = (z0 + r) * bm;
            if (state[q] == 2 && Volcanism.rock(mx, mz) > VOLCANIC_ROCK) return Province.VOLCANIC;
            return p != null ? p : basementProvince(mx, mz);
        }

        private void look(int q, int i, int j) {
            double half = 0.5 * (SIDE - 1) * bm, mx = (x0 + (long) j * SIDE) * bm + half, mz = (z0 + (long) i * SIDE) * bm + half;
            one[q] = basementAround(mx, mz, Math.sqrt(2) * half / 1000);
            state[q] = (byte) (Volcanism.none(mx, mz, half) ? 1 : 2);
        }
    }

    /**
     * Recent volcanism (-1..1) at world position (metres): -1 far from any young volcanic centre, 1 at one; above
     * 0.55 within about half a centre's reach (fresh tephra, hot ground). See {@link Volcanism}.
     */
    public static float volcanicIntensity(double mx, double mz) {
        return 2f * Volcanism.young(mx, mz) - 1f;
    }

    public static Realm realm(double mx, double mz) {
        // ~600 km Voronoi cells; unwarped they meet along ruler-straight lines, so wander the border at
        // continental (250 km), regional (30 km) and local (4 km) scale, independently in x and z.
        float kx = (float) (mx / 1000.0), kz = (float) (mz / 1000.0);
        float ux = kx + 110f * PROVINCE_WARP.GetNoise(kx / 250f + 13.7f, kz / 250f - 29.1f)
                + 18f * CONTACT_WARP.GetNoise(kx / 30f - 41.3f, kz / 30f + 17.9f)
                + 2.5f * PROVINCE_WARP.GetNoise(kx / 4f + 87.1f, kz / 4f + 3.3f);
        float uz = kz + 110f * PROVINCE_WARP.GetNoise(kx / 250f - 61.9f, kz / 250f + 45.2f)
                + 18f * CONTACT_WARP.GetNoise(kx / 30f + 23.5f, kz / 30f - 77.7f)
                + 2.5f * PROVINCE_WARP.GetNoise(kx / 4f - 19.6f, kz / 4f + 64.8f);
        float v = REALM.GetNoise(ux / 600f, uz / 600f);
        if (v < -0.4f) return Realm.CAPE;
        if (v < 0.1f) return Realm.AUSTRALASIAN;
        return Realm.HOLARCTIC;
    }

    // ------------------------------------------------------------------
    // Decision tree
    // ------------------------------------------------------------------

    static TDBiome classifyPixel(Pixel x) {
        TDBiome b = baseBiome(x);
        return variant(b, x);
    }

    static TDBiome baseBiome(Pixel x) {
        x.useRaw();
        x.zonal = false;
        if (x.elev < 0f) return sea(x);

        // perennial ice
        if (x.tMax < ICE_TMAX) {
            if (x.slope > 0.6f || (x.tpiS > 60f && x.slope > 0.3f)) return NUNATAKS;
            if (x.montane() && x.t > -14f) return ALPINE_GLACIER;
            return ICE_SHEET;
        }

        TDBiome delta = delta(x);
        if (delta != null) return delta;

        TDBiome coast = coast(x);
        if (coast != null) return coast;

        TDBiome azonal = azonal(x);
        if (azonal != null) return azonal;

        // from here on the climate decides: in ecotone worlds, the displaced climate
        x.useEco();
        x.zonal = true;
        // tree line
        float j = x.jitter();
        // krummholz (or, in oceanic ranges, mountain birch) belt straddling the mountain tree line
        if (x.montane() && x.tMax >= 9.3f + 0.3f * j && x.tMax < 10.6f + 0.3f * j
                && x.dry >= 0.8f && x.slope < 0.75f)
            return x.oceanic() ? MOUNTAIN_BIRCH_WOODLAND : KRUMMHOLZ_TREELINE;
        if (x.tMax < TREELINE_TMAX) return treeless(x);
        // oceanic lowland tree line: mountain birch between the tundra and the closed forest
        if (!x.montane() && x.t < MILD_T && x.tMax < 13.5f + 0.4f * j && x.tStd < 6f + 0.5f * j
                && x.dry >= 1.2f && x.dry < 3.0f)
            return MOUNTAIN_BIRCH_WOODLAND;
        if (x.tMax < ECOTONE_TMAX) {
            if (x.montane()) {
                if (x.slope > 0.75f) return ALPINE_SCREE;
                if (bristlecone(x)) return BRISTLECONE_PINE_WOODLAND;
                if (x.dry < 0.8f) return ALPINE_STEPPE;
                return x.patch + 0.25f * x.detail > 0.1f ? SUBALPINE_MEADOW : SUBALPINE_FOREST;
            }
            if (x.dry < 0.6f) return COLD_STEPPE;
            // cool summers alone do not make a tundra: where the winters are mild too (Chiloe, the Falklands, the
            // Faroes) the lowland carries oceanic forest and heath
            if (x.t < MILD_T) return FOREST_TUNDRA;
        }
        // open lichen woodland between the forest-tundra and the closed continental taiga
        if (x.tMax < 14.2f + 0.6f * x.patch && !x.montane() && x.tStd > 7f && x.dry >= 0.8f && x.dry < 3.0f)
            return LICHEN_WOODLAND;
        return zonal(x);
    }

    // ------------------------------------------------------------------
    // Regional variants
    // ------------------------------------------------------------------

    /** The variant of each original biome (indexed by ordinal), or null. */
    private static final TDBiome[] VARIANT_OF = new TDBiome[TDBiome.values().length];

    static {
        for (TDBiome t : TDBiome.values()) if (t.isVariant()) VARIANT_OF[t.base().ordinal()] = t;
    }

    /**
     * Noise level a variant must clear before its landform/substrate bias: with no bias a
     * variant covers about a third of its parent. Calibrated on the noise distribution.
     */
    static final float VARIANT_THRESHOLD = 0.176f;

    private static float r(float v, float lo, float hi) {
        return Math.max(0f, Math.min(1f, (v - lo) / (hi - lo)));
    }

    private static float inv(float v, float lo, float hi) {
        return 1f - r(v, lo, hi);
    }

    /** A polynya, open water in the winter ice, only where the winter wind leaves a coast or an ice shelf. */
    private static float polynyaBias(Pixel x) {
        if (x.wide && SeaIceField.testSource == null) return Float.NEGATIVE_INFINITY;
        float lee = PolynyaField.leeKm(x.mx, x.mz);
        return lee >= 30f ? Float.NEGATIVE_INFINITY : 0.25f - 0.02f * lee;   // common at the shore, rare 20 km out
    }

    private static boolean prov(Pixel x, Province a) {
        return x.province == a;
    }

    private static boolean prov(Pixel x, Province a, Province b) {
        return x.province == a || x.province == b;
    }

    /** Gain that keeps the unbiased variant share near a third after the regional term widened the distribution. */
    static final float VARIANT_GAIN = 0.899f;

    /**
     * Variant patch noise, decorrelated per parent so neighbouring biomes' variants don't line up.
     * Irregular rather than evenly spaced blobs:
     * - each parent has its own characteristic patch scale, log-uniform between 2 and 8 km;
     * - the domain is warped at 4x that scale, giving lobed, stretched patches instead of round ones;
     * - a regional term over about 8x the patch scale makes the variant common in some areas and
     *   absent in others, so patch sizes and gaps vary widely instead of alternating on/off.
     */
    static float variantNoise(Pixel x, TDBiome parent) {
        int o = parent.ordinal();
        int h = (o + 1) * 0x9E3779B9;
        float u = ((h >>> 8) & 0xFFFF) / 65535f;
        double scale = 2000.0 * Math.pow(4.0, u);
        float px = (float) (x.vmx / scale + 31.7 * o);
        float pz = (float) (x.vmz / scale - 17.3 * o);
        float wx = VARIANT_WARP.GetNoise(px * 0.25f, pz * 0.25f);
        float wz = VARIANT_WARP.GetNoise(px * 0.25f + 57.1f, pz * 0.25f - 43.9f);
        float n = VARIANT_NOISE.GetNoise(px + 0.7f * wx, pz + 0.7f * wz);
        float reg = VARIANT_REGION.GetNoise(px * 0.12f + 11.3f * o, pz * 0.12f - 7.7f * o);
        return VARIANT_GAIN * (n + 0.6f * reg);
    }

    /**
     * Replaces a biome by its regional variant where the variant's patch noise, raised or lowered
     * by the landform, substrate or climate it favours, clears {@link #VARIANT_THRESHOLD}.
     */
    static TDBiome variant(TDBiome b, Pixel x) {
        if (b == COLD_SEA && SeaIceRules.openSeas()) return b;   // open seas (WorldSeaIce): no Iceberg Alley
        TDBiome v = VARIANT_OF[b.ordinal()];
        if (v == null) return b;
        float bias = variantBias(b, x);
        if (bias == Float.NEGATIVE_INFINITY) return b;
        // the patch noise is smooth over kilometres: a finer one keeps the patches' edges from running straight
        float edge = 0.3f * EDGE_NOISE.GetNoise((float) (x.vmx / 700.0), (float) (x.vmz / 700.0));
        return variantNoise(x, b) + edge + bias > VARIANT_THRESHOLD ? v : b;
    }

    /** How strongly the place favours the variant (0 = neutral); -infinity where it cannot occur. */
    static float variantBias(TDBiome b, Pixel x) {
        final float NO = Float.NEGATIVE_INFINITY;
        return switch (b) {
            // Mediterranean & shrublands
            case DESERT_CHAPARRAL -> 0.3f * r(x.elev, 700, 1500) - 0.15f;                  // Joshua trees: high desert
            case COASTAL_SAGE_SCRUB -> 0.3f * r(x.t, 14, 19) - 0.15f;                       // succulent scrub: warmest coast
            case CHAMISE_CHAPARRAL -> 0.25f * inv(x.slope, 0.08f, 0.3f) - 0.1f + 0.1f * r(x.dry, 0.9f, 1.4f); // oak woodland: valleys, foothills
            case MARITIME_CHAPARRAL -> 0.1f * r(x.dry, 1f, 1.5f);                          // closed-cone pines: foggier
            case MONTANE_CHAPARRAL -> NO;                                                   // bristlecones: see bristlecone()
            case FYNBOS -> (prov(x, Province.SOFT_SEDIMENT, Province.ORDINARY) ? 0.15f : -0.15f) + 0.15f * inv(x.dry, 0.8f, 1.4f); // renosterveld: shale, drier
            case MALLEE -> (prov(x, Province.SANDSTONE, Province.GRANITE) ? 0.2f : -0.05f) + 0.1f * r(x.dry, 0.7f, 1.2f); // kwongan: sandplains
            // temperate rainforests
            case PERHUMID_RAINFOREST -> 0.3f * r(-x.tpiL, 0, 12) - 0.1f * r(x.slope, 0.1f, 0.3f); // maple flats: valley floors
            case REDWOOD_RAINFOREST -> 0.25f * r(-x.tpiL, 0, 20) - 0.1f * r(x.slope, 0.15f, 0.4f) - 0.05f;  // old growth: alluvial flats
            case BOREAL_RAINFOREST -> 0.35f * r(x.elev, 400, 1100) - 0.2f + 0.1f * r(x.tpiS, 0, 6);         // hemlock parkland: high ground
            case VALDIVIAN_RAINFOREST -> 0.25f * r(x.t, 11, 15) - 0.1f + 0.1f * r(x.tpiS, 0, 6);            // kauri: warmer ridges
            case CLOUD_FOREST -> 0.3f * r(x.tpiS, 0, 8) + 0.2f * r(x.elev, 2200, 3200) - 0.2f;              // elfin forest: exposed crests
            // steppes
            case COLD_STEPPE -> 0.3f * r(-x.tpiL, 0, 15) * inv(x.slope, 0.03f, 0.08f) - 0.1f + 0.1f * inv(x.dry, 0.6f, 0.9f); // saline: basin floors
            case SHORTGRASS_PRAIRIE -> prov(x, Province.SANDSTONE, Province.SOFT_SEDIMENT) ? 0.2f : -0.1f;  // sandhills: on sand
            case WARM_STEPPE -> 0.2f * inv(x.dry, 0.6f, 0.9f) - 0.1f + (x.realm == Realm.CAPE ? 0.15f : 0f); // succulent karoo
            case ALPINE_STEPPE -> 0.25f * r(x.dry, 0.5f, 0.9f) - 0.1f - 0.15f * r(x.slope, 0.1f, 0.3f);     // kobresia: moister, gentle
            case SHRUB_STEPPE -> (prov(x, Province.VOLCANIC) ? 0.3f : 0f) + 0.1f * r(x.tpiS, 0, 5) - 0.05f; // scabland: basalt
            // deserts
            case HOT_DESERT -> 0.25f * r(x.relief, 30, 150) + 0.1f * r(x.elev, 300, 1200) - 0.15f;          // hamada: plateaus
            case COLD_DESERT -> 0.3f * r(-x.tpiL, 0, 12) * inv(x.slope, 0.02f, 0.06f) - 0.1f;               // takyr: clay pans
            case COASTAL_DESERT -> 0.35f * r(x.elev, 150, 600) - 0.15f * r(x.elev, 1000, 1500) - 0.15f;     // lomas: fog belt
            case POLAR_DESERT -> 0.25f * inv(x.slope, 0.02f, 0.08f) - 0.1f;                                  // patterned ground: flats
            // bofedal (3200-5000 m, yearly mean 3 to 10 degC): by a river, or on valley floors that gather the water of
            // the slopes; under 200 mm a year the slopes give none
            case PUNA_DESERT -> x.t > 10f || x.riverDist > 200f && (x.p < 200f || !gathers(x, 10f)) ? NO
                    : 0.35f * r(-x.tpiL, 0, 15) * inv(x.slope, 0.02f, 0.07f) - 0.1f + 0.1f * r(x.dry, 0.4f, 0.8f);
            // forests
            case TROPICAL_RAINFOREST -> prov(x, Province.SANDSTONE) ? 0.15f : -0.15f;                         // kerangas: white sands
            case MONSOON_FOREST -> 0.15f * r(x.slope, 0.05f, 0.25f) - 0.05f;                                  // bamboo: slopes
            case TEMPERATE_DECIDUOUS_FOREST -> 0.15f * r(x.dry, 1.6f, 3f) + 0.1f * r(x.elev, 300, 900) - 0.1f; // beech: wetter uplands
            // burned: drier taiga. Share = years the charred snags stand (about 15) over years between fires that kill the
            // stand (DisturbanceRegimes: a fire every 100 years, 9 of 10 of them): about a seventh
            case BOREAL_FOREST -> 0.15f * inv(x.dry, 1f, 2.5f) - 0.29f;
            case SUBTROPICAL_EVERGREEN_FOREST -> 0.25f * inv(x.slope, 0.03f, 0.12f)
                    + (prov(x, Province.SANDSTONE, Province.SOFT_SEDIMENT) ? 0.1f : -0.05f) - 0.1f + 0.1f * inv(x.elev, 100, 400); // longleaf: sandy lowlands
            // plains
            case TALLGRASS_PRAIRIE -> 0.3f * r(x.relief, 20, 80) + (prov(x, Province.LIMESTONE) ? 0.15f : 0f) - 0.15f; // flint hills
            case WET_MEADOW, FLOODED_SAVANNA, FRESHWATER_MARSH, SLOT_CANYONS, HEMIBOREAL_FOREST -> 0f;
            case HEATHLAND -> (prov(x, Province.SANDSTONE, Province.SOFT_SEDIMENT) ? 0.2f : -0.05f) + 0.1f * inv(x.dry, 1.8f, 3f); // sand heath
            case FLOODED_GRASSLAND -> 0.2f * r(x.tpiS, -1, 4) + 0.15f * r(x.t, 15, 20) - 0.15f;              // palmares: rises, warm
            case SUBALPINE_MEADOW -> 0.45f * r(x.slope, 0.25f, 0.6f) - 0.25f;                                 // avalanche tracks: steep
            // tundras
            case HIGH_ARCTIC_TUNDRA -> x.wtd < 0.4f ? 0.2f : NO;                                              // wet sedge: water table at the surface
            case SHRUB_TUNDRA -> 0.4f * inv(x.wtd, 0.3f, 4f) - 0.15f;                                         // tussock: poorly drained flats
            case ALPINE_TUNDRA -> 0.3f * r(x.tpiS, 0, 8) + 0.15f * inv(x.tMax, 4, 9) - 0.15f;                // fellfield: ridges, cold
            case FOREST_TUNDRA -> NO;                                                                         // palsa: see mire()
            // savannas
            case OPEN_SAVANNA -> 0.2f * inv(x.dry, 1f, 1.4f) + 0.1f * r(x.t, 22, 27) - 0.12f;               // baobabs: dry, hot
            case WOODED_SAVANNA -> 0.2f * r(x.t, 21, 26) + 0.15f * inv(x.elev, 400, 1000) - 0.15f;           // mopane: hot lowlands
            case THORN_SAVANNA -> 0.1f * r(x.t, 20, 26) - 0.05f;                                              // spiny thicket
            case MONTANE_SAVANNA -> 0.4f * r(x.elev, 2600, 3600) - 0.25f;                                     // afroalpine: highest
            // wetlands
            case MANGROVE_FOREST -> 0.25f * inv(x.sea, 0.02f, 0.2f) - 0.1f;                                   // nipa: estuaries
            case PEAT_BOG -> NO;                                                                              // aapa mires: see mire()
            case FEN -> x.t < 3f ? NO : 0.15f * inv(x.riverDist, 60, 200) - 0.05f;                            // alder carr: milder, by water
            case DEEPWATER_SWAMP -> x.tropical() ? NO : 0.25f * r(x.tpiS, -2, 3) - 0.1f;                     // bottomland: low rises
            // polar
            case ICE_SHEET -> 0.15f * r(x.slope, 0.02f, 0.1f) - 0.1f                                          // blue ice: wind-scoured slopes,
                    - (ExactPlaces.on() ? 0.3f * r(x.slope, 0.2f, 0.35f) + 0.1f * r(x.tpiS, 10, 40) : 0f);    // in worlds of 1:1 gentle ones only and no crests
            case ICE_SHELF -> 0.3f * r(x.t, -18, -8) - 0.15f;                                                 // melt ponds: mildest shelves
            case PACK_ICE -> 0.3f * inv(x.t, -14, -6) - 0.15f;                                                // multiyear ice: coldest
            case NUNATAKS -> 0.25f * inv(x.slope, 0.4f, 0.9f) - 0.1f;                                         // dry valleys: floors
            // azonal
            // travertine: the apron below a field; inside a field's margin too where it lies on carbonate rock
            case GEOTHERMAL_FIELDS -> x.travertine ? 1f
                    : x.basement == Province.LIMESTONE && x.vs.geo < 0.35f ? 0.25f : NO;
            // mossy lava: woolly fringe-moss mats need the cool, wet, mild climate of the ocean's edge (Iceland, Jan Mayen)
            case BASALT_PLAINS -> x.t > 8.5f || x.tMax > 15f || x.tMin < -12f || x.p < 600f ? NO : 0.1f + 0.4f * r(x.p, 600, 1000);
            case LAVA_TUBES -> x.t < 10f ? NO : 0.25f * r(x.dry, 1f, 2f) - 0.15f;                                              // kipuka: wet climates, warm
            case RIPARIAN_FOREST -> x.t > 17f && x.dry < 0.8f ? 0.15f : NO;                                  // palm oasis: hot deserts only
            case ALLUVIAL_FAN -> x.t > 14f ? 0.1f : NO;                                                       // cactus bajada: warm deserts
            case BADLANDS -> 0.15f * inv(x.slope, 0.15f, 0.5f) - 0.05f;                                       // painted hills: rounded
            case KARST_STONE_FOREST -> 0.3f * inv(x.slope, 0.03f, 0.12f) - 0.1f;                              // pavement: flat
            case SALT_FLATS -> x.delta > 0f ? NO : 0.3f * r(x.tpiL, -14, -6) - 0.15f;               // gypsum dunes: basin margins
            case INSELBERGS -> prov(x, Province.GRANITE) ? 0.15f : -0.05f;                                    // balancing rocks
            // transitional
            case CORAL_REEF -> 0.2f * r(x.elev, -40, -10) - 0.1f;                                             // lagoon: shallow
            case TROPICAL_SEA -> x.elev > -45f ? 0.25f * r(x.elev, -40, -10) : NO;                            // seagrass: shallows
            case TEMPERATE_SEA -> x.elev > -60f ? 0.2f * r(x.elev, -50, -15) - 0.05f : NO;                    // kelp: rocky shallows
            case COLD_SEA -> 0.35f * inv(x.t, 4, 9) - 0.2f;                                                   // icebergs: coldest
            case POLAR_SEA -> polynyaBias(x);
            case SANDY_BEACH -> NO;                                                                           // dunes: see coast()
            case SHINGLE_BEACH -> prov(x, Province.VOLCANIC) || x.volcanic > 0.3f ? NO : -0.25f;              // black sand by a volcano: see blackSand()
            case SEA_CLIFFS -> prov(x, Province.LIMESTONE) ? 0.4f : -0.15f;                                   // chalk
            case ALPINE_SCREE -> 0.25f * inv(x.slope, 0.5f, 0.9f) + 0.1f * inv(x.t, -6, 2) - 0.12f;          // rock glacier: cold cirques
            case ALPINE_GLACIER -> 0.3f * r(-x.tpiL, 0, 40) + 0.1f * r(x.t, -8, -2) - 0.15f;                 // debris cover: valley tongues
            case SUBALPINE_FOREST -> 0.2f * r(x.tStd, 5, 9) + 0.1f * inv(x.dry, 1.2f, 2.5f) - 0.12f;         // larch-arolla: continental
            case MONTANE_CONIFER_FOREST -> 0.15f * r(x.dry, 1f, 2f) + 0.1f * r(-x.tpiS, -2, 6) - 0.2f;       // sequoias: moist draws
            case MEDITERRANEAN_WOODLAND -> 0.25f * inv(x.slope, 0.05f, 0.18f) - 0.1f;                         // dehesa: rolling plains
            case PINYON_JUNIPER_WOODLAND -> 0.2f * r(x.elev, 1800, 2500) + 0.1f * r(x.dry, 0.8f, 1f) - 0.15f; // gambel oak: higher
            // potholes: kettles in the hummocky till of the ice sheets' southern plains, nowhere else
            case MIXED_GRASS_PRAIRIE -> x.till < 0.3f ? NO : 0.35f * inv(x.relief, 10, 40);
            case SALT_MARSH -> x.highWater <= 0f && (x.delta > 0f || com.github.xandergos.terraindiffusionmc.world.WorldDeltas.all()) ? NO : 0.6f * inv(x.elev, 0.08f * x.highWater, 0.4f * x.highWater) - 0.4f;            // mudflats: under water at every tide
            case OAK_SAVANNA -> prov(x, Province.SANDSTONE, Province.GRANITE) ? 0.2f : -0.08f;                // barrens: sandy
            case ASPEN_PARKLAND -> 0.25f * r(x.dry, 1.2f, 1.7f) - 0.12f;                                      // aspen groves: moister
            case LICHEN_WOODLAND -> NO;                                                                       // muskeg: see mire()
            case EUCALYPT_FOREST -> 0.3f * inv(x.dry, 1.3f, 2f) - 0.12f;                                      // grassy woodland: drier
            // transitional biomes between zones
            case SEMI_DESERT_GRASSLAND -> (prov(x, Province.SANDSTONE, Province.SOFT_SEDIMENT) ? 0.15f : -0.1f)
                    + 0.15f * r(-x.tpiL, 2, 10);                                                              // coppice dunes: sandy basin margins
            case KRUMMHOLZ_TREELINE -> (prov(x, Province.LIMESTONE, Province.GRANITE) ? 0.1f : -0.05f)
                    + 0.2f * r(x.slope, 0.3f, 0.7f) - 0.1f;                                                   // dwarf mountain pine: steep limestone
            case MOUNTAIN_BIRCH_WOODLAND -> 0.15f * r(x.tStd, 3, 6) + 0.1f * r(-x.tpiS, 0, 6) - 0.53f;      // inland birch, with dead stands where that is chosen: continental, valley inversions; one wood in 10-20
            case THORNVELD -> (prov(x, Province.VOLCANIC, Province.SOFT_SEDIMENT) ? 0.15f : -0.08f)
                    + 0.15f * inv(x.slope, 0.01f, 0.05f) - 0.05f;                                             // black-clay turf: flat vertisols
            case FOREST_STEPPE -> (prov(x, Province.SANDSTONE, Province.SOFT_SEDIMENT) ? 0.1f : -0.1f)
                    + 0.2f * r(x.waterNear, 0.2f, 0.7f);                                                      // pine bor: sandy river terraces
            case MOUNTAIN_FOREST_STEPPE -> -0.30f;                                                            // larch burn: about one wood in 8
            case CHENOPOD_SHRUBLAND -> 0.25f * inv(x.slope, 0.01f, 0.05f) * r(x.relief, 20, 80) - 0.1f;     // gibber: stony tablelands
            case FOREST_SAVANNA_MOSAIC -> 0.25f * r(x.tpiL, 2, 12) * inv(x.slope, 0.02f, 0.06f) - 0.1f;     // bowal: flat interfluve tops
            case ESPINAL -> (prov(x, Province.SANDSTONE, Province.SOFT_SEDIMENT) ? 0.15f : -0.1f)
                    + 0.1f * inv(x.slope, 0.02f, 0.1f) - 0.05f;                                               // yatay palms: sandy soils
            case SEMI_EVERGREEN_FOREST -> 0.15f * r(x.tpiS, 0, 6)
                    + (prov(x, Province.SANDSTONE, Province.ORDINARY) ? 0.05f : -0.05f) - 0.08f;              // dry dipterocarp: laterite ridges
            case DESERT_STEPPE -> (prov(x, Province.SANDSTONE, Province.SOFT_SEDIMENT) ? 0.1f : -0.1f)
                    + 0.15f * r(-x.tpiS, 0, 5);                                                               // saxaul: sandy depressions
            default -> NO;
        };
    }

    static TDBiome sea(Pixel x) {
        if (SeaIceRules.openSeas()) return SeaIceRules.sea(x);   // open seas (WorldSeaIce)
        if (x.t < -12f && x.elev > -700f) return ICE_SHELF;
        if (x.t < -4f) return PACK_ICE;
        if (SeaIceRules.winterIce(x.t, x.tMin)) return POLAR_SEA;
        if (x.t < 11f) return COLD_SEA;
        if (x.t < 20f) return TEMPERATE_SEA;
        if (x.elev > -70f && x.t >= 22f && x.patch + 0.4f * x.detail > -0.05f) return CORAL_REEF;
        return TROPICAL_SEA;
    }

    /** Metres per block of the current world. */
    private static float blockMetres() {
        return WorldPipelineModelConfig.nativeResolution()
                / Math.max(1, com.github.xandergos.terraindiffusionmc.world.WorldScaleManager.getCurrentScale());
    }

    /**
     * The shore: cliffs, tidal flats where the coast is sheltered from the waves, else a beach as wide as the waves
     * make it and the dunes behind ({@link Shore}, the widths of {@link CoastStep}'s profile). Beyond them the land
     * biomes come down to the shore.
     */
    static TDBiome coast(Pixel x) {
        if (Float.isNaN(x.seaDist) ? !(x.sea > 0.002f) : x.seaDist >= Shore.FAR) return null;
        // without a shore distance (no topographic indices): from the sea's share of the landform window
        float d = Float.isNaN(x.seaDist) ? 960f * (1f - Math.min(1f, 2f * x.sea)) : x.seaDist;
        // waves undercut a steep shore and keep it bare; in fjords and sounds forest stands on all but the sheerest walls
        if (x.slope > 1.1f - 0.45f * r(x.exposure, 0.15f, 0.6f) && x.elev < 160f && d < 60f + x.elev) return SEA_CLIFFS;
        // tidal flats: mud settles and plants hold it where the spring tides come over a sheltered or muddy shore, up to
        // the back of the beach of an open one (at the water's edge the slope is that of the sea floor)
        if (x.elev < x.highWater && (x.slope < 0.02f || d < 45f)
                && (x.exposure < Shore.SHELTERED || d > Shore.beachWidth(x.exposure))) {
            // mangroves stand no frost: from a coldest month of 16 degC in patches among the salt marsh, from 20 alone
            if (x.tMin > 18f + 2f * Math.max(-1f, Math.min(1f, 2f * x.patch)) && x.p > 700f) return MANGROVE_FOREST;
            if (x.t >= 1f && x.dry > 0.5f) return SALT_MARSH;
        }
        if (x.t < -6f || x.slope > 0.12f) return null;   // frozen coasts take the land biome
        float wb = Shore.beachWidth(x.exposure);
        // the berm stands 1-2.5 m above the sea; at least a block
        if (d < wb && x.elev < Math.max(4f, Math.min(24f, blockMetres()))) {
            if (x.exposure < 0.1f) return null;   // no waves, no beach: the land's own plants reach the water
            if (blackSand(x.mx, x.mz)) return BLACK_SAND_BEACH;
            boolean shingle = x.t < 6.5f + 2f * x.detail || x.basement == Province.GRANITE && x.detail > -0.1f
                    || x.relief > 80f && x.detail > 0.25f;
            return shingle ? SHINGLE_BEACH : SANDY_BEACH;
        }
        // dunes: sand blown inland from an open beach over low ground, in belts wider where the shore is most exposed
        float wd = Shore.duneWidth(x.exposure) * (1f + Math.max(0f, 2f * x.detail + 1.5f * x.patch));
        if (d < wb + wd && x.elev < 12f && x.relief < 25f && x.t >= 6.5f + 2f * x.detail
                && !(x.basement == Province.GRANITE && x.detail > -0.1f))
            return blackSand(x.mx, x.mz) ? BLACK_SAND_BEACH : COASTAL_DUNE_FIELD;   // the wind blows black sand inland too
        return null;
    }

    /** Height (m) above its arm up to which a delta's ground stands in water for most of the year. */
    static final float DELTA_MARSH = 0.5f;
    /** Height (m) above its arm from which the rims (natural levees) of a delta carry forest. */
    static final float DELTA_RIM = 0.9f;

    /** Farthest (m) from its arm a natural levee reaches. */
    static final float DELTA_LEVEE = 400f;

    /**
     * Ground a river has built, the bars, islands and plain between the arms of a delta: the river's own floods keep it
     * wet, so its plants follow the height above the arm, the age and the salt of the ground and only then the rain.
     * Bare mud on the youngest bars; reeds and sedges low by the water; willow, alder and swamp forest on the rims along
     * the arms and, where it is warm, on the older ground; fen in the low basins between the arms and a raised bog in
     * them under a cool, rainy sky alone; mangrove, nipa and salt marsh as far as the sea's salt comes. In dry country
     * reeds and a gallery of trees line the arms and the basins lie as steppe or bare clay; north of the trees the whole
     * plain is sedge marsh with willow scrub on the rims. The shares of forest, marsh and bare ground were set on 35 real
     * deltas (ESA WorldCover 2021; see the wiki page Biome-Selection). Null outside deltas and on the sand the waves
     * built at their edge, which is the coast's.
     */
    static TDBiome delta(Pixel x) {
        if (!x.onDelta()) return null;
        x.wetness();   // from the pixel's own climate, for the variants
        boolean arm = x.riverDist < WaterContext.NEAR_MAX;
        // (without the plain's own water level: over the arm, and far from every arm a basin)
        float h = (!Float.isNaN(x.deltaWater) ? x.elev - x.deltaWater : arm ? x.elev - x.riverLevel : 0.3f) + 0.15f * x.detail;
        boolean low = h < DELTA_MARSH, rim = h >= DELTA_RIM;
        float age = x.deltaAge, salt = x.deltaSalt, patch = x.patch + 0.5f * x.detail;
        // the crests of old beaches carry the climate's own plants of dry sand, the youngest still dune grass
        if (x.ridge) return age < 0.15f + 0.05f * x.detail && x.t >= 6.5f ? COASTAL_DUNE_FIELD : null;
        if (age < 0.05f && h < 0.35f) return TIDAL_MUDFLATS;

        // ---- as far as the sea's salt comes ----
        if (salt > 0.1f) {
            // the river's water carries mangroves through dry climates too (Indus)
            if (x.tMin > 18f + 2f * Math.max(-1f, Math.min(1f, 2f * x.patch)) && x.p > 150f) {
                if (salt > 0.5f + 0.2f * x.detail) return MANGROVE_FOREST;
                if (x.t > 22f && x.p > 1500f && x.pCv < 100f) return NIPA_PALM_SWAMP;
            } else if (salt > 0.4f && x.tMax >= TREELINE_TMAX) {
                return low || x.dry >= 0.35f ? SALT_MARSH : SALT_FLATS;
            }
        }

        // ---- north of the trees: sedge marsh with ponds, willow scrub on the rims ----
        if (x.tMax < TREELINE_TMAX) return rim && x.tMax > 6f ? SHRUB_TUNDRA : WET_SEDGE_TUNDRA;

        // ---- dry country: what the arms do not reach stays dry ----
        if (x.dry < 0.65f && !x.tropical() || x.dry < 0.45f) {
            float reach = 150f + 500f * r(x.dry, 0.15f, 0.65f) + 100f * x.detail;
            if (arm && x.riverDist < reach) {
                if (rim) return x.riverDist < 120f ? gallery() : null;
                if (low) return x.riverDist < 90f ? REED_BED : FRESHWATER_MARSH;
            }
            if (rim) return null;
            // bare clay and salt in the desert (Colorado), more and more grass between them with the rain (Senegal, Ural)
            if (patch + (x.dry < 0.25f ? 2.5f : 0.9f) * (0.25f - x.dry) > 0f)
                return salt > 0.1f && on(SALT_FLATS) ? SALT_FLATS : TAKYR_CLAY_PAN;
            return x.t < 14f ? SALINE_STEPPE : FLOODED_GRASSLAND;
        }

        // willow, alder or swamp forest closing in on the marsh in an arm that silted up
        if (age >= WaterContext.DELTA_SILTED && (x.t >= 15f ? x.p > 1100f && !(x.tropical() && x.pCv > 60f && x.p < 1500f) : x.tMax >= ECOTONE_TMAX))
            return x.t >= 15f ? DEEPWATER_SWAMP : ALDER_CARR;

        // ---- the tropics ----
        if (x.tropical()) {
            // a long dry season without much rain lets grass and fire in (Okavango, Zambezi)
            if (x.pCv > 60f && x.p < 1500f)
                return rim ? gallery() : low || patch > 0.1f ? FRESHWATER_MARSH : FLOODED_SAVANNA;
            if (rim || age > 0.15f && !(low && patch > 0.15f)) return DEEPWATER_SWAMP;
            return FRESHWATER_MARSH;
        }

        // ---- frost-free or nearly: marsh on the young ground, swamp forest on the older (Atchafalaya) ----
        if (x.t >= 15f) {
            if (x.p > 1100f && (rim || age > 0.5f && patch > (low ? 0.05f : -0.25f))) return rim ? BOTTOMLAND_HARDWOOD_FOREST : DEEPWATER_SWAMP;
            return rim ? gallery() : FRESHWATER_MARSH;
        }

        // ---- cool climates ----
        boolean cold = x.t < 2f, forest = x.tMax >= ECOTONE_TMAX;
        if (rim) {
            if (!forest) return FOREST_TUNDRA;
            return cold && h > 1.6f ? BOREAL_FOREST : ALDER_CARR;   // alder and willow; spruce on the highest
        }
        // the old plains of the north grow over with willow and spruce (Athabasca, Northern Dvina)
        float open = (cold ? 0f : 0.45f) + (x.dry < 1.6f ? 0.3f : 0f);   // under a drier sky reeds hold it (Danube, Volga)
        if (forest && age > 0.4f && patch > (low ? open : open - 0.3f)) return ALDER_CARR;
        if (cold) return WET_MEADOW;   // sedges, with ponds
        if (!low) return WET_MEADOW;
        if (arm && x.riverDist < 90f) return REED_BED;
        // away from the arms, on ground old enough for peat
        if (age > 0.4f && x.riverDist > 250f) {
            if (age > 0.7f && x.riverDist > 600f && x.peatClimate() && x.moisture() > 2f) return mire(x);
            if (x.t < 11f && x.pCv < 60f && x.moisture() > 1.1f) return FEN;
        }
        return FRESHWATER_MARSH;
    }

    /** Trees along the arms of a delta in country too dry for forest; the climate's own biome where they are switched off. */
    private static TDBiome gallery() {
        return on(RIPARIAN_FOREST) ? RIPARIAN_FOREST : null;
    }

    /**
     * Whether the shore at world position (metres) is of black sand: its rock is volcanic (asked once per 120 m) or a
     * young volcano is near. The one answer for the biome of a beach ({@link #coast}) and for the ground of the shore's
     * profile ({@link CoastStep}).
     */
    static boolean blackSand(double mx, double mz) {
        return volcanicIntensity(mx, mz) > 0.55f
                || Volcanism.rock(120 * Math.floor(mx / 120) + 60, 120 * Math.floor(mz / 120) + 60) > VOLCANIC_ROCK;
    }

    /** Whether a toggleable azonal biome is switched on for this world. */
    private static boolean on(TDBiome b) {
        return AzonalBiomeToggles.enabled(b);
    }

    static TDBiome azonal(Pixel x) {
        boolean veryFlat = x.slope < 0.012f;

        // ---- volcanic ground (Volcanism: the young centres of arcs, rifts and hotspots, flood basalts) ----
        // In any climate above the perennial ice: hot ground stays snow-free and steams (Iceland, Kamchatka), lava
        // fields lie bare under tundra as under desert.
        Volcanism.Sample v = x.vs;
        if ((v.geo > 0f || v.apron > 0f) && on(GEOTHERMAL_FIELDS)) {
            // geothermal fields: discrete patches near a young centre, held on valley floors and gentle ground,
            // thinned on steep cone flanks
            float valley = Math.max(-1f, Math.min(1f, -x.tpiL / 15f));
            if (v.geo > 0f && x.slope < 0.35f && v.geo + 0.25f * valley - 1.5f * Math.max(0f, x.slope - 0.15f) > 0.08f)
                return GEOTHERMAL_FIELDS;
            // the travertine apron below a field: its water drains carbonate ground or is CO2-rich
            if (v.apron > 0f && x.slope < 0.2f && x.tpiL < 0f && travertineWater(x)) {
                x.travertine = true;
                return GEOTHERMAL_FIELDS;
            }
        }
        if (x.province == Province.VOLCANIC) {
            boolean basaltic = v.kind == Volcanism.Kind.RIFT || v.kind == Volcanism.Kind.HOTSPOT;
            // under rain lava turns to soil and forest within centuries, but where the summers are too cool for trees to
            // take it, it lies raw for thousands of years however wet it is (Iceland: 4 degC, 1000 mm and more)
            boolean raw = x.tMax < 13f;
            // young basaltic flank flows of shields and rift fissures: tube-fed pahoehoe
            if (basaltic && v.young > 0.15f && v.young < 0.75f && x.slope < 0.12f && (raw || x.dry < 3.5f)
                    && x.patch + 0.4f * x.detail > -0.2f && on(LAVA_TUBES)) return LAVA_TUBES;
            // fresh lava and ash round a young centre
            if (v.young > 0.3f && x.slope < 0.3f && (raw || x.dry < 3.0f) && x.patch - 0.3f * x.detail > -0.35f
                    && on(BASALT_PLAINS)) return BASALT_PLAINS;
            // flood basalt plateaus and rift lavas: bare only where the climate is dry (harrats); elsewhere they
            // weather to farmland and forest, and only the rock and the soil tell
            if ((v.kind == Volcanism.Kind.FLOOD_BASALT || v.kind == Volcanism.Kind.RIFT) && x.dry < 0.6f
                    && x.slope < 0.2f && on(BASALT_PLAINS)) return BASALT_PLAINS;
        }

        // ---- arid landforms ----
        // the floor of a closed basin in dry country: what the rivers bring in dries out to salt
        if (x.basin > 0.5f + 0.2f * x.detail && x.dry < 0.6f && x.slope < 0.02f && x.elev < x.basinFloor + 40f
                && x.tMax > 5f && on(SALT_FLATS)) return SALT_FLATS;
        // gallery forest along rivers through country too dry for forest of its own
        if (x.river + 0.25f * x.detail > 0.3f && x.dry < 1.3f && x.t > 2f && x.slope < 0.15f
                && x.tMax >= TREELINE_TMAX && on(RIPARIAN_FOREST)) return RIPARIAN_FOREST;
        if (x.dry < 0.45f && veryFlat && x.tpiL < -6f && !(x.twi < 11f) && x.tMax > 8f && on(SALT_FLATS)) return SALT_FLATS;
        if (x.dry < 0.6f && x.slope >= 0.02f && x.slope < 0.12f && x.relief > 110f && x.tpiL > -60f && x.tpiL < 15f
                && x.tMax > 12f && on(ALLUVIAL_FAN)) return ALLUVIAL_FAN;

        // ---- sandstone and soft-sediment country ----
        if (x.province == Province.SANDSTONE && x.dry < 0.85f && x.t > 4f && x.elev > 600f && x.slope < 0.3f
                && x.patch + 0.3f * x.detail > -0.1f && on(SLOT_CANYONS)) return SLOT_CANYONS;
        // badlands: dissected soft rock in dry country - gullied hills, not whole mountain ranges
        if ((x.province == Province.SOFT_SEDIMENT || x.province == Province.SANDSTONE)
                && x.dry < 0.7f && x.t > 6f && x.slope > 0.12f && x.slope < 0.9f
                && x.elev < 2200f && x.relief > 25f && x.relief < 260f
                && x.patch + 0.4f * x.detail > 0f && on(BADLANDS)) return BADLANDS;

        // ---- inselbergs: isolated steep domes rising from plains ----
        if (x.tpiL > 70f && x.slope > 0.22f && x.t > 11f && x.dry < 1.8f && x.relief < 260f
                && (x.province == Province.GRANITE || x.province == Province.SANDSTONE || x.detail > 0.35f))
            if (on(INSELBERGS)) return INSELBERGS;

        // ---- limestone karst: stone forests and towers on plateaus and lowlands, not whole ranges ----
        if (x.province == Province.LIMESTONE && x.dry > 1.1f && x.t > 9f && x.tMax > 16f
                && x.elev < 2400f && x.relief < 220f
                && (x.tpiS > 4f || x.slope > 0.06f) && on(KARST_STONE_FOREST)) return KARST_STONE_FOREST;

        // ---- wetlands: where the water table stands at the surface (GroundWater) ----
        int w = x.wetness();   // from the pixel's own climate, for the tundra and the variants too
        if (x.tMax >= TREELINE_TMAX) {
            if (w != Pixel.DRY) {
                TDBiome wl = wetland(x, w);
                if (wl != null) return wl;
            }
            if (blanketBog(x)) return PEAT_BOG;
        }

        // ---- riparian gallery forest in dry-land valley bottoms: by a river, or where the steppe's rain gathers; a desert
        // valley without a river carries no such trees ----
        if (x.dry >= 0.3f && x.dry < 1.1f && x.t > 4f && x.tpiL < -25f && x.tpiS < -4f && x.slope < 0.08f
                && x.relief > 35f && (x.riverDist < WaterContext.NEAR_MAX || x.dry >= 0.6f && gathers(x, 10.5f))
                && on(RIPARIAN_FOREST))
            return RIPARIAN_FOREST;
        return null;
    }

    /**
     * Whether a geothermal field's spring water lays down travertine below it: water that crossed carbonate rock
     * (Pamukkale, Mammoth Hot Springs), or the CO2-rich water of rift and hotspot fields in about half their springs
     * (Kenya rift, Eifel, Massif Central).
     */
    static boolean travertineWater(Pixel x) {
        if (x.basement == Province.LIMESTONE) return true;
        return x.vs.co2 && x.patch + 0.5f * x.detail > 0f;
    }

    /**
     * The wetland of wet ground: a peatland where the climate builds peat ({@link Pixel#peatClimate}), by the northern
     * mire zones; elsewhere marsh, swamp or wet grassland. Null where the ground is only wet in a season too short to
     * keep the forest or steppe out.
     */
    static TDBiome wetland(Pixel x, int wet) {
        if (wet == Pixel.WET && x.peatClimate()) return mire(x);
        // ground water keeps fens wet under less rain than a bog needs (eastern England, Poland, Polesia)
        if (wet == Pixel.WET && x.t > 2f && x.t < 10f && x.pCv < 60f && x.moisture() > 1.1f && x.fed()) return FEN;
        if (x.tropical()) {
            // even rain drowns forest; a long dry season lets grass and fire in (Llanos, Pantanal, Sudd)
            if (x.pCv > 60f) return x.t > 22f ? FLOODED_SAVANNA : FLOODED_GRASSLAND;
            return wet == Pixel.WET ? DEEPWATER_SWAMP : null;
        }
        if (wet == Pixel.SEASONAL) {
            if (x.t >= 15f) return x.dry > 1f ? FLOODED_GRASSLAND : null;
            return x.dry > 1f && x.tMax >= ECOTONE_TMAX ? WET_MEADOW : null;
        }
        if (x.t < 2f) return x.basement == Province.LIMESTONE ? FEN : WET_MEADOW;   // too dry a climate for peat to last
        // ground filled only just to the surface dries out in summer: sedge and flower meadow, not reeds in open water
        if (x.t < 15f && x.excess < 1.5f) return WET_MEADOW;
        if (x.t >= 15f && x.p > 1100f) return DEEPWATER_SWAMP;
        if (x.t >= 15f && (x.dry < 1.8f || x.moisture() < 1f)) return FLOODED_GRASSLAND;
        return FRESHWATER_MARSH;
    }

    /**
     * The peatland of the climate, by the mire zones of the north (Ruuhijarvi 1960; Moore and Bellamy 1974; Gunnarsson
     * and others' Fennoscandian and Canadian zonations): permafrost peat plateaus and palsas where the mean annual
     * temperature is below about -1 degC (Fewster et al. 2020), string-patterned aapa fens and spruce muskeg in the
     * continental boreal zone, raised bogs in the milder and oceanic one; everywhere a fen instead where the peat is fed
     * by ground water rather than by rain: on carbonate rock, at the foot of slopes and beside rivers and lakes.
     */
    static TDBiome mire(Pixel x) {
        if (x.t < PALSA_T) return x.tMax < 14.5f || x.moisture() > 4f ? PALSA_MIRE : BLACK_SPRUCE_MUSKEG;
        if (x.fed()) return FEN;
        if (x.t < 2.5f && x.tStd > 7f) return x.moisture() < 1.9f ? BLACK_SPRUCE_MUSKEG : STRING_BOG;
        return PEAT_BOG;
    }

    /** Mean annual temperature (degC) below which peat stays frozen (palsas, peat plateaus: -1 to -6 on Earth). */
    static final float PALSA_T = -1f;

    /**
     * Blanket bog: peat over whole hills under constant rain, by the climate limits of Gallego-Sala et al. (2010, Clim.
     * Res. 45, 151-162, PeatStash): warmest month below 14.5 degC, mean annual temperature above -1 degC, rain over 2.1
     * times the evaporation; on slopes peat still holds to (under about 10 degrees).
     */
    static boolean blanketBog(Pixel x) {
        return x.tMax < 14.5f && x.t > PALSA_T && x.moisture() > 2.1f && x.pCv < 45f && x.slope < 0.12f && x.relief < 60f
                && x.tStd < 6f && x.elev < 900f && x.basement != Province.LIMESTONE && !x.ridge;
    }

    static TDBiome treeless(Pixel x) {
        boolean alpine = x.montane() || x.tStd < 4f;
        if (alpine) {
            if (x.slope > 0.7f) return ALPINE_SCREE;
            if (x.elev > 3000f && x.t > 0f && x.t + 0.0062f * x.elev > 22f) {   // tropical high Andes / Altiplano
                if (x.t < 10f && x.wetness() == Pixel.WET) return BOFEDAL;   // fed by the ground water of the slopes
                if (x.dry < 0.9f) return PUNA_DESERT;
                return ALPINE_TUNDRA;
            }
            if (x.dry < 0.75f) return x.dry < 0.35f && x.elev > 3000f ? PUNA_DESERT : ALPINE_STEPPE;
            if (x.tMax < 3f) return x.slope > 0.35f ? ALPINE_SCREE : ALPINE_TUNDRA;
            return ALPINE_TUNDRA;
        }
        if (x.wetness() == Pixel.WET) return x.tMax > 8f && x.t < PALSA_T && x.peatClimate() ? PALSA_MIRE : WET_SEDGE_TUNDRA;
        if (x.p < 250f && x.tMax < 6f) return POLAR_DESERT;
        if (x.tMax < 5f) return HIGH_ARCTIC_TUNDRA;
        if (x.dry < 0.5f) return x.t < -8f ? POLAR_DESERT : COLD_STEPPE;
        return SHRUB_TUNDRA;
    }

    static TDBiome zonal(Pixel x) {
        if (x.dry < DESERT_RATIO) return desert(x);
        if (bristlecone(x)) return BRISTLECONE_PINE_WOODLAND;
        if (x.dry < STEPPE_RATIO) return semiArid(x);
        if (x.dry < SEMIHUMID_RATIO) return semiHumid(x);
        return humid(x);
    }

    static TDBiome desert(Pixel x) {
        if (x.elev > 3000f && x.t < 14f) return PUNA_DESERT;                 // high plateau deserts
        if (x.t < -2f && x.tMax < 8f) return POLAR_DESERT;                  // no warm month
        boolean coastalFog = x.coastalAir() || (x.tStd < 4f && x.t > 12f && x.t < 24f && x.elev < 500f);
        if (coastalFog && x.t > 8f) return COASTAL_DESERT;
        TDBiome margin = aridMargin(x);
        if (margin != null) return margin;
        if (x.tMin < 2f || x.t < 15f) return COLD_DESERT;
        return HOT_DESERT;
    }

    /**
     * The band straddling the desert/steppe threshold (P/Pth about 0.40-0.58): semi-desert grassland on
     * the warm side, chenopod (saltbush) shrubland in the Australasian realm, desert steppe on the cold
     * side. Null outside the band. Sand carries more grass than clay or rock in arid lands (inverse-texture
     * effect), so sandy provinces are treated as a little moister.
     */
    static TDBiome aridMargin(Pixel x) {
        if (x.mediterranean() || x.coastalAir()) return null;
        float j = x.jitter();
        float d = x.dry;
        if ((x.province == Province.SANDSTONE || x.province == Province.SOFT_SEDIMENT) && d < 0.8f) d += 0.04f;
        if (x.realm == Realm.AUSTRALASIAN) {
            if (x.t >= 12f && d >= 0.35f + 0.03f * j && d < 0.62f + 0.03f * j) return CHENOPOD_SHRUBLAND;
            return null;
        }
        if (d < 0.42f + 0.03f * j || d >= 0.57f + 0.03f * j) return null;
        boolean cold = x.tMin < 2f || x.t < 15f + j;
        if (!cold) return SEMI_DESERT_GRASSLAND;
        if (x.t >= -2f && x.elev < 3000f) return DESERT_STEPPE;
        return null;
    }

    /** Fraction-of-slope proxy for a shaded (pole-facing or hollow) site, about -1 (sunny crest) to 1 (shaded hollow). */
    static float shade(Pixel x) {
        return Math.max(-1f, Math.min(1f, -0.12f * x.tpiS + 1.2f * x.detail));
    }

    /**
     * Forest-steppe: meadow steppe with groves in ravines, along water and on shaded ground. The grove
     * pixels take the adjacent forest (temperate deciduous where warm enough, otherwise hemiboreal).
     */
    static TDBiome forestSteppe(Pixel x) {
        boolean grove = (x.tpiS < -4f && x.slope > 0.06f) || x.waterNear > 0.6f || shade(x) > 0.35f;
        if (grove) return x.t >= 7f ? TEMPERATE_DECIDUOUS_FOREST : HEMIBOREAL_FOREST;
        return FOREST_STEPPE;
    }

    /**
     * Mountain larch forest-steppe: forest on shaded slopes, steppe on sunny ones. On the dry edge only
     * the most shaded ground carries larch, on the wet edge everything but sunny slopes. Null where the
     * pixel is steppe (the caller's own steppe applies).
     */
    static TDBiome mountainForestSteppe(Pixel x) {
        if (!(x.montane() || x.elev > 1000f) || x.t < -4f || x.t > 10f) return null;
        float j = x.jitter();
        if (x.dry < 0.80f + 0.03f * j || x.dry >= 1.15f + 0.03f * j) return null;
        boolean forest;
        if (x.slope < 0.04f) forest = x.dry > 0.98f + 0.08f * j;
        else forest = shade(x) > 0.5f - 1.0f * r(x.dry, 0.80f, 1.15f);
        return forest ? MOUNTAIN_FOREST_STEPPE : null;
    }

    /**
     * Bristlecone pine woodland (White Mountains, Snake Range): the last open woodland under the tree line of dry
     * mountains, a yearly mean of about 0 to 5 degC and 250 to 500 mm that do not fall mainly in summer, winters cold
     * but not Siberian. On rocky slopes; on limestone and dolomite, where little else grows, over most of them, on other
     * rock in places.
     */
    static boolean bristlecone(Pixel x) {
        return x.realm == Realm.HOLARCTIC && x.montane() && x.t > -1.5f && x.t < 5.5f && x.tMin > -12f && x.tMax < 17f
                && x.p > 200f && x.p < 500f && x.pCv < 70f && x.dry >= 0.6f && (x.slope > 0.08f || x.relief > 120f)
                && x.tpiL > -20f && x.patch + 0.3f * x.detail > (x.province == Province.LIMESTONE ? -0.3f : 0.3f);
    }

    /** Whether water of the slopes gathers here: by the wetness index, or on maps that have none in a deep hollow. */
    private static boolean gathers(Pixel x, float twi) {
        return Float.isNaN(x.twi) ? x.tpiL < -10f : x.twi >= twi;
    }

    /** Guinean-type forest-savanna mosaic: gallery forest in valleys and along water, tall grass on interfluves. */
    static TDBiome forestSavanna(Pixel x) {
        if (x.waterNear > 0.5f || x.tpiL < -8f || x.river > 0.3f) return MONSOON_FOREST;
        return FOREST_SAVANNA_MOSAIC;
    }

    static TDBiome semiArid(Pixel x) {
        if (x.mediterranean()) {
            switch (x.realm) {
                case CAPE: return FYNBOS;
                case AUSTRALASIAN: return MALLEE;
                default:
                    if (x.coastalAir() || x.tStd < 4f) return COASTAL_SAGE_SCRUB;
                    if (x.t > 17f || x.dry < 0.7f) return DESERT_CHAPARRAL;
                    return x.elev > 1300f ? MONTANE_CHAPARRAL : CHAMISE_CHAPARRAL;
            }
        }
        float j = x.jitter();
        TDBiome margin = aridMargin(x);
        if (margin == CHENOPOD_SHRUBLAND || (margin == SEMI_DESERT_GRASSLAND && (x.tropical() || x.t >= 16f))) return margin;
        if (x.tropical()) return THORN_SAVANNA;
        TDBiome mfs = mountainForestSteppe(x);
        if (mfs != null) return mfs;
        if (margin == DESERT_STEPPE) return DESERT_STEPPE;
        // pinyon-juniper on sunny, rocky mid-mountain ground; alpine steppe keeps the flats
        if (x.elev >= 1300f && x.elev <= 2700f && x.t >= 4f && x.t <= 15f && x.dry >= 0.62f + 0.03f * j
                && x.relief > 30f && (x.tpiS > 0f || x.slope > 0.15f)) return PINYON_JUNIPER_WOODLAND;
        if (x.elev > 2600f || (x.montane() && x.t < 5f)) return ALPINE_STEPPE;
        // thornveld: warm-temperate, frost-prone acacia grassland on the moist side of the warm steppe
        boolean mallee = x.realm == Realm.AUSTRALASIAN && x.t < 20f;
        if (!mallee && x.t >= 15.5f + 0.5f * j && x.t < 22f && x.tMin >= -1f && x.tMin < 14f
                && x.dry >= 0.91f + 0.03f * j) return THORNVELD;
        if (x.t >= 16f) return mallee ? MALLEE : WARM_STEPPE;
        // forest-steppe on the moist edge of the steppe where the climate is not strongly continental
        if (x.t >= 3f && x.t < 15f && !x.montane() && x.tStd <= 7f + 0.5f * j && x.dry >= 0.92f + 0.03f * j)
            return forestSteppe(x);
        if (x.elev > 1300f && x.elev < 2700f && x.t > 5f && x.t < 14f && x.dry > 0.7f && x.relief > 50f)
            return PINYON_JUNIPER_WOODLAND;
        if (x.t > 4f && x.t < 12f && x.tMin < -3f && x.pCv < 45f) return SHRUB_STEPPE;
        if (x.t >= 7f && x.tStd > 6f) return SHORTGRASS_PRAIRIE;
        return COLD_STEPPE;
    }

    static TDBiome semiHumid(Pixel x) {
        if (x.mediterranean()) {
            switch (x.realm) {
                case CAPE: return FYNBOS;
                case AUSTRALASIAN: return x.dry < 1.25f ? MALLEE : MEDITERRANEAN_WOODLAND;
                default:
                    if (x.elev > 1300f) return MONTANE_CHAPARRAL;
                    if ((x.coastalAir() || x.tStd < 4f) && x.t < 17f) return MARITIME_CHAPARRAL;
                    return x.patch > 0.05f ? CHAMISE_CHAPARRAL : MEDITERRANEAN_WOODLAND;
            }
        }
        float j = x.jitter();
        // tropical highland grassland with scattered trees (East African and Ethiopian highlands)
        if (x.elev > 1500f && x.tropicalRegime()) return MONTANE_SAVANNA;
        if (x.tropical()) {
            if (x.elev > 1500f) return MONTANE_SAVANNA;
            if (x.dry >= 1.50f + 0.05f * j && x.pCv > 45f) return forestSavanna(x);
            return x.dry < 1.25f ? OPEN_SAVANNA : WOODED_SAVANNA;
        }
        // dry sclerophyll gum forest in the frost-light warm-temperate Australasian realm
        if (eucalypt(x) && x.dry >= 1.3f) return EUCALYPT_FOREST;
        float edge = prairieEdge(x);   // wet side of the prairie, where trees come back
        // espinal: low thorn woodland where temperate forest meets savanna in mild, not continental climates
        if (x.realm != Realm.AUSTRALASIAN && x.t >= 13.5f + 0.6f * j && x.t < 17.5f + 0.6f * j
                && x.tMin >= -1f && x.tMin <= 9f && x.tStd <= 7f + 0.5f * j
                && x.dry >= 1.10f && (x.t < 15.5f || x.dry > 1.15f + 0.04f * j)) return ESPINAL;
        if (x.t >= 15f) {
            if (x.t < 22f && x.tMin >= -1f && x.tMin < 14f && x.dry < 1.20f + 0.03f * j) return THORNVELD;
            if (x.tMin > 6f) return x.dry < 1.3f ? OPEN_SAVANNA : WOODED_SAVANNA;
            if (x.dry >= edge) return OAK_SAVANNA;   // cross timbers / post-oak savanna
            return x.dry < 1.3f ? MIXED_GRASS_PRAIRIE : TALLGRASS_PRAIRIE;
        }
        if (x.montane()) {
            TDBiome mfs = mountainForestSteppe(x);
            if (mfs != null) return mfs;
            if (x.dry < 1.15f + 0.03f * j && x.t >= -4f && x.t <= 10f) return x.t < 5f ? ALPINE_STEPPE : COLD_STEPPE;
            return montaneForest(x);
        }
        if (x.t >= 3f) {
            if (x.tStd <= 7f + 0.5f * j && x.dry < 1.25f + 0.03f * j) return forestSteppe(x);
            if (x.tStd > 7f) {
                // prairie-forest border: oak savanna on the warm side, aspen parkland on the cold side
                if (x.dry >= edge) return x.t < 5.5f ? ASPEN_PARKLAND : OAK_SAVANNA;
                if (x.t < 4.5f && x.dry >= 1.35f) return ASPEN_PARKLAND;
                return x.dry < 1.3f ? MIXED_GRASS_PRAIRIE : TALLGRASS_PRAIRIE;
            }
            return x.t >= 7f ? TEMPERATE_DECIDUOUS_FOREST : HEMIBOREAL_FOREST;
        }
        // dry continental edge of the taiga: aspen and birch groves in grassland (forest-steppe)
        if (x.tStd > 7f && x.dry < 1.35f + 0.08f * x.patch) return ASPEN_PARKLAND;
        return BOREAL_FOREST;
    }

    /**
     * Aridity ratio (P/Pth) of the wet edge of the continental grasslands: about 1.4 where the year is warm (the
     * American prairie peninsula), 1.7 where it is cold (the Canadian and Siberian forest-steppe); groves share the
     * ground over the next {@link #GROVES}. From the real Earth's ecoregions against ERA5, whose rain is a tenth over
     * the gauges there.
     */
    static float prairieEdge(Pixel x) {
        return 1.7f - 0.3f * r(x.t, 4f, 8f) + 0.08f * x.patch;
    }

    static final float GROVES = 0.35f;

    /** Warm-temperate, nearly frost-free country of the Australasian realm, where gums replace oaks and laurels. */
    static boolean eucalypt(Pixel x) {
        return x.realm == Realm.AUSTRALASIAN && x.t >= 11f && x.tMin > 1f && !x.tropical();
    }

    /** Mountain forest below the subalpine belt: pine/fir in temperate ranges, larch-spruce taiga in cold ones. */
    static TDBiome montaneForest(Pixel x) {
        if (x.tMax < 15f) return SUBALPINE_FOREST;
        return x.t < 1f ? BOREAL_FOREST : MONTANE_CONIFER_FOREST;
    }

    static TDBiome humid(Pixel x) {
        // tropical montane cloud forest, recognised by the lapse-corrected regime
        if (x.montane() && x.elev > 1000f && x.dry > 2.0f && !x.tropical() && x.tropicalRegime()) return CLOUD_FOREST;
        if (x.tropical()) {
            if (x.montane() && x.dry > 2.0f && x.t < 23f) return CLOUD_FOREST;
            float j = x.jitter();
            // the wet side of the forest-savanna mosaic
            if (x.dry < 2.1f + 0.05f * j && x.pCv > 45f && !x.montane()) return forestSavanna(x);
            // monsoon (dry deciduous) forest needs a real dry season; under plenty of rain the soil carries most of the
            // forest through it, and only some trees drop their leaves
            if (x.dry < 2.7f && x.pCv > 45f) return MONSOON_FOREST;
            if (x.pCv > 70f) return SEMI_EVERGREEN_FOREST;
            // semi-evergreen forest between the monsoon forests and the everwet rainforest
            if (x.t >= 22f && x.dry >= 2.05f && x.dry < 2.75f + 0.08f * j && x.pCv >= 35f + 3f * j)
                return SEMI_EVERGREEN_FOREST;
            // moderately wet, evenly rainy tropical margins: subtropical moist forest, not rainforest
            if (x.dry < 2.3f) return x.t < 23f ? SUBTROPICAL_EVERGREEN_FOREST : MONSOON_FOREST;
            return TROPICAL_RAINFOREST;
        }
        if (x.t >= 14f) {
            if (x.montane() && x.dry > 2.5f) return CLOUD_FOREST;
            if (x.dry > 3.0f && x.tStd < 5f && x.t < 17f) return VALDIVIAN_RAINFOREST;
            if (x.mediterranean()) return MEDITERRANEAN_WOODLAND;
            // wet sclerophyll gum forest; the wettest gullies keep subtropical rainforest
            if (eucalypt(x) && x.dry < 2.8f) return EUCALYPT_FOREST;
            // laurel / evergreen oak forest needs mild winters; hot-summer continental climates
            // with frosty winters carry deciduous hardwoods instead
            if (x.tMin < 2f) {
                if (x.montane()) return MONTANE_CONIFER_FOREST;
                if (x.tStd > 6f && x.dry < prairieEdge(x) + GROVES) return OAK_SAVANNA;
                return TEMPERATE_DECIDUOUS_FOREST;
            }
            // the moist side of the subtropical grasslands and savannas (Uruguay, the Texas prairies, the highveld's edge)
            if (!x.montane() && x.dry < 1.8f + 0.05f * x.jitter()) return x.tMin > 6f ? WOODED_SAVANNA : OAK_SAVANNA;
            return SUBTROPICAL_EVERGREEN_FOREST;
        }
        if (x.t >= 4f) {
            if (x.dry > 3.5f && x.tStd < 5.5f) {
                if (x.realm != Realm.HOLARCTIC && x.t >= 8f) return VALDIVIAN_RAINFOREST;
                if (x.t >= 9f && x.tStd < 4.5f && x.pCv > 50f) return REDWOOD_RAINFOREST;
                return PERHUMID_RAINFOREST;
            }
            if (x.mediterranean() && x.t >= 10f) {
                return x.coastalAir() && x.tStd < 4.5f ? REDWOOD_RAINFOREST : MEDITERRANEAN_WOODLAND;
            }
            if (x.tStd < 5.5f && x.tMax < 16.5f && x.dry > 1.8f && x.elev > 150f && x.elev < 1100f
                    && x.tpiS > -2f && x.patch > -0.15f) return HEATHLAND;
            if (eucalypt(x) && x.tMax >= 15f) return EUCALYPT_FOREST;
            if (x.montane()) return montaneForest(x);
            // forest side of the prairie border
            if (x.tStd > 7f && x.dry < prairieEdge(x) + GROVES) return x.t < 5.5f ? ASPEN_PARKLAND : OAK_SAVANNA;
            return x.t >= 7f ? TEMPERATE_DECIDUOUS_FOREST : HEMIBOREAL_FOREST;
        }
        if (x.dry > 3.0f && x.tStd < 7f) return BOREAL_RAINFOREST;
        if (x.montane()) return SUBALPINE_FOREST;
        if (x.tStd > 7f && x.dry < 1.7f + 0.08f * x.patch) return ASPEN_PARKLAND;
        if (x.tMax >= 17f && x.t >= 2.5f) return HEMIBOREAL_FOREST;
        return BOREAL_FOREST;
    }

    // ------------------------------------------------------------------

    static float[] computeSlopeRatio(float[] elevPadded, int H, int W, float pixelSizeM) {
        float[] slope = new float[H * W];
        int pw = W + 2;
        for (int r = 0; r < H; r++) {
            for (int c = 0; c < W; c++) {
                int b = r * pw + c;
                float a00 = elevPadded[b], a01 = elevPadded[b + 1], a02 = elevPadded[b + 2];
                float a10 = elevPadded[b + pw], a12 = elevPadded[b + pw + 2];
                float a20 = elevPadded[b + 2 * pw], a21 = elevPadded[b + 2 * pw + 1], a22 = elevPadded[b + 2 * pw + 2];
                float dx = ((a02 + 2 * a12 + a22) - (a00 + 2 * a10 + a20)) / 8f;
                float dy = ((a20 + 2 * a21 + a22) - (a00 + 2 * a01 + a02)) / 8f;
                slope[r * W + c] = (float) Math.sqrt(dx * dx + dy * dy) / pixelSizeM;
            }
        }
        return slope;
    }

    private BiomeClassifier() {}
}
