package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.pipeline.FastNoiseLite;
import com.github.xandergos.terraindiffusionmc.weather.GlobalWeatherField;
import com.github.xandergos.terraindiffusionmc.weather.Season;
import com.github.xandergos.terraindiffusionmc.weather.Seasons;
import com.github.xandergos.terraindiffusionmc.weather.core.SunModel;
import com.github.xandergos.terraindiffusionmc.weather.core.Thermo;
import com.github.xandergos.terraindiffusionmc.world.WorldSeaIce;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;

import java.util.Map;

/**
 * Colours of the explorer's layers on the server: the globe and world-map textures, the map tiles of the layers the
 * page does not draw itself, and the exports. The colour ramps are the page's (it reads them from {@code /api/layers},
 * {@link ExplorerLayers}), so a layer looks the same in every view and in a file.
 *
 * <p>Colours are ARGB ints; 0 is transparent.
 */
final class ExplorerPaint {
    private ExplorerPaint() {}

    // =========================================================================
    // Ramps
    // =========================================================================

    /** A piecewise-linear colour ramp: values ascending, colours 0xRRGGBB. */
    record Ramp(double[] v, int[] rgb) {
        int at(double x) {
            if (!(x > v[0])) return rgb[0];
            for (int k = 1; k < v.length; k++) {
                if (x <= v[k]) {
                    double t = (x - v[k - 1]) / (v[k] - v[k - 1]);
                    return mix(rgb[k - 1], rgb[k], t);
                }
            }
            return rgb[rgb.length - 1];
        }

        /** As the page's stops: [[value, [r, g, b]], ...]. */
        Object[] stops() {
            Object[] o = new Object[v.length];
            for (int k = 0; k < v.length; k++)
                o[k] = new Object[]{v[k], new int[]{(rgb[k] >> 16) & 255, (rgb[k] >> 8) & 255, rgb[k] & 255}};
            return o;
        }
    }

    static Ramp ramp(double... vc) {
        int n = vc.length / 2;
        double[] v = new double[n];
        int[] c = new int[n];
        for (int k = 0; k < n; k++) { v[k] = vc[2 * k]; c[k] = (int) vc[2 * k + 1]; }
        return new Ramp(v, c);
    }

    static final Ramp HYPSO = ramp(0, 0x54965a, 200, 0x78aa5f, 600, 0xb2be78, 1200, 0xcdb47d, 2000, 0xb0875f,
            3000, 0x96786e, 4200, 0xc8c3c3, 5500, 0xfafafc);
    static final Ramp SEA = ramp(-8000, 0x0a1e5a, -4000, 0x19468c, -1000, 0x3c78be, -150, 0x78b4e1, 0, 0xaad7f5);
    static final Ramp TEMP = ramp(-40, 0x3c006e, -25, 0x283cbe, -10, 0x4696e6, 0, 0xc8ebfa, 8, 0xb4e6aa,
            16, 0xfae678, 24, 0xf5963c, 32, 0xd22828, 42, 0x6e001e);
    static final Ramp RAIN = ramp(0, 0xa05a28, 150, 0xd2aa64, 400, 0xebe18c, 800, 0x96c86e, 1500, 0x32965a,
            2500, 0x1e78aa, 4000, 0x3232a0, 6000, 0x6e1e8c);
    static final Ramp RANGE = ramp(0, 0x2878a0, 6, 0x5ab4aa, 14, 0xdcdc96, 24, 0xf0a050, 36, 0xc83c3c, 50, 0x781446);
    static final Ramp BATHY = ramp(-8000, 0x163070, -6000, 0x22428c, -4500, 0x3058a0, -3000, 0x4472b8,
            -1500, 0x5e92cd, -600, 0x7cb0de, -200, 0x9ccde9, -60, 0xb6e1ee, 0, 0xcceef2);
    static final Ramp PHYS_HYPSO = ramp(0, 0x96be87, 150, 0xacca91, 400, 0xcdd6a2, 800, 0xe2d6a6, 1400, 0xd6bc94,
            2200, 0xbea082, 3200, 0xac988a, 4200, 0xd6d2ce, 5500, 0xf8f8fa);
    /** Wind speed (m/s), as on weather charts: calm blue to gale red. */
    static final Ramp WIND = ramp(0, 0x2b3a8c, 3, 0x3b8fc2, 6, 0x48c29b, 10, 0xb7d84a, 15, 0xf2b33a, 22, 0xe8553a,
            30, 0x9b1f5a);
    /** Rain rate (mm/h), radar-like. */
    static final Ramp RAIN_NOW = ramp(0.05, 0x9be7a0, 0.5, 0x3fbf4a, 2, 0x1f8a2e, 4, 0xf0e040, 8, 0xf29a2e,
            16, 0xe0322e, 40, 0xa0145a);
    /** Snow rate (mm/h water), pale blue to violet. */
    static final Ramp SNOW_NOW = ramp(0.05, 0xdff3ff, 0.5, 0xa8d4f5, 2, 0x6ea2e8, 5, 0x6a5ad8, 12, 0x9a3ec8);
    static final Ramp PRESSURE = ramp(960, 0x5a2a8a, 990, 0x4a7ad0, 1013, 0xf2f2f2, 1030, 0xf0a050, 1050, 0xb02a2a);
    /** Ocean-floor age (Myr): young red ridges to old violet basins, as Mueller et al. (2008) colour it. */
    static final Ramp AGE = ramp(0, 0xd7301f, 15, 0xf46d43, 35, 0xfdd835, 60, 0x66bd63, 90, 0x26a69a, 125, 0x3f7fd0,
            180, 0x54278f);
    /** True-colour sea by depth (m): turquoise shelf to navy abyss. */
    static final Ramp SAT_SEA = ramp(-6000, 0x061a33, -3000, 0x0a2446, -1000, 0x0f3156, -200, 0x184867,
            -60, 0x1f6376, -20, 0x2f8087, -5, 0x4a9a95, 0, 0x6aa89c);

    // =========================================================================
    // Classes
    // =========================================================================

    static final String[][] KOPPEN = {{"Af", "Tropical rainforest", "#0a3cdc"}, {"Am", "Tropical monsoon", "#2f7df0"},
            {"Aw", "Tropical savanna", "#6fb6f5"}, {"BWh", "Hot desert", "#e8463c"}, {"BWk", "Cold desert", "#f0a09a"},
            {"BSh", "Hot steppe", "#eea02c"}, {"BSk", "Cold steppe", "#f5d878"}, {"Cs", "Mediterranean", "#e6e03c"},
            {"Cw", "Subtropical, dry winter", "#9fe39a"}, {"Cfa", "Humid subtropical", "#c2ee5a"},
            {"Cfb", "Oceanic", "#63d04a"}, {"Df", "Humid continental", "#58c8ee"}, {"Dc", "Subarctic", "#1f8a8a"},
            {"ET", "Tundra", "#b4b4b4"}, {"EF", "Ice cap", "#eef2f5"}};
    static final String[][] PROVINCE = {{"ORDINARY", "Mixed sedimentary cover over basement", "#a89a80"},
            {"VOLCANIC", "Volcanic (basalt, tuff, breccia)", "#5e4b4f"}, {"SANDSTONE", "Sandstone and red beds", "#d08a4f"},
            {"LIMESTONE", "Limestone, dolomite and marl", "#b8c4cf"}, {"GRANITE", "Granite and gneiss (crystalline)", "#e3a0a6"},
            {"SOFT_SEDIMENT", "Soft sediments (clay, sand, gravel)", "#e8d68a"}};
    static final String[][] GENUS = {{"Clear", "#00000000"}, {"Cumulus", "#f6e27a"}, {"Stratocumulus", "#e8b04e"},
            {"Stratus", "#c98a5a"}, {"Nimbostratus", "#7a8fb8"}, {"Cumulonimbus", "#d0305a"}, {"Altocumulus", "#7fd18a"},
            {"Altostratus", "#3f9f6a"}, {"Cirrus", "#a8c8ff"}, {"Cirrostratus", "#6f8fe8"}, {"Fog", "#d8d8d8"}};
    static final int LOW_RGB = 0xffb040, MID_RGB = 0x50dc78, HIGH_RGB = 0x6e96ff;
    static final int CONVERGENT_RGB = 0xe0302a, DIVERGENT_RGB = 0xf5c32c, TRANSFORM_RGB = 0x37b34a;
    static final int ICE_SHEET_RGB = 0xf4f8fb, ICE_SHELF_RGB = 0xc8e0f0, SEA_ICE_RGB = 0x9fcbe8;

    // =========================================================================
    // Options
    // =========================================================================

    /** How a request wants the layers drawn (the page's choices). */
    static final class Options {
        String seasonMode = "summer";       // summer | winter | range
        String physLand = "biome";          // biome | elev
        String cloudStyle = "satellite";    // satellite | levels | type
        boolean satClouds = true;           // satellite: with clouds
        boolean satRealSun = true;          // satellite: real sun (else light from the north-west)
        boolean satNight = false;           // satellite: the night side dark (with the twilight band)
        /** Climate filter: channel name -> {lo, hi}. */
        Map<String, double[]> filter = Map.of();

        static Options of(Map<String, String> q) {
            Options o = new Options();
            o.seasonMode = q.getOrDefault("season", o.seasonMode);
            o.physLand = q.getOrDefault("phys", o.physLand);
            o.cloudStyle = q.getOrDefault("clouds", o.cloudStyle);
            o.satClouds = !"0".equals(q.get("satclouds"));
            o.satRealSun = !"nw".equals(q.get("satsun"));
            o.satNight = "1".equals(q.get("satnight"));
            String f = q.get("filter");   // ch:lo:hi,ch:lo:hi
            if (f != null && !f.isEmpty()) {
                java.util.HashMap<String, double[]> m = new java.util.HashMap<>();
                for (String part : java.net.URLDecoder.decode(f, java.nio.charset.StandardCharsets.UTF_8).split(",")) {
                    String[] s = part.split(":");
                    if (s.length != 3) continue;
                    try { m.put(s[0], new double[]{Double.parseDouble(s[1]), Double.parseDouble(s[2])}); }
                    catch (NumberFormatException ignored) { }
                }
                o.filter = m;
            }
            return o;
        }

        Options copy() {
            Options c = new Options();
            c.seasonMode = seasonMode;
            c.physLand = physLand;
            c.cloudStyle = cloudStyle;
            c.satClouds = satClouds;
            c.satRealSun = satRealSun;
            c.satNight = satNight;
            c.filter = filter;
            return c;
        }

        String key() {
            return seasonMode + physLand + cloudStyle + satClouds + satRealSun + satNight + filter.keySet() + filter.values().stream()
                    .map(a -> a[0] + ":" + a[1]).toList();
        }
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    static int mix(int a, int b, double t) {
        t = Math.max(0, Math.min(1, t));
        int r = (int) Math.round(((a >> 16) & 255) + (((b >> 16) & 255) - ((a >> 16) & 255)) * t);
        int g = (int) Math.round(((a >> 8) & 255) + (((b >> 8) & 255) - ((a >> 8) & 255)) * t);
        int bl = (int) Math.round((a & 255) + ((b & 255) - (a & 255)) * t);
        return (r << 16) | (g << 8) | bl;
    }

    static int scale(int rgb, double f) {
        int r = (int) Math.min(255, Math.max(0, Math.round(((rgb >> 16) & 255) * f)));
        int g = (int) Math.min(255, Math.max(0, Math.round(((rgb >> 8) & 255) * f)));
        int b = (int) Math.min(255, Math.max(0, Math.round((rgb & 255) * f)));
        return (r << 16) | (g << 8) | b;
    }

    static int opaque(int rgb) {
        return 0xff000000 | (rgb & 0xffffff);
    }

    static int argb(int rgb, double alpha) {
        int a = (int) Math.max(0, Math.min(255, Math.round(alpha * 255)));
        return a == 0 ? 0 : (a << 24) | (rgb & 0xffffff);
    }

    static int hex(String h) {
        return Integer.parseInt(h.substring(1, 7), 16);
    }

    static double smooth(double e0, double e1, double x) {
        double t = Math.max(0, Math.min(1, (x - e0) / (e1 - e0)));
        return t * t * (3 - 2 * t);
    }

    /** Hill shade (0.2..1.25) with light from the north-west 45 degrees up: the page's shadeAt. */
    static double shadeNW(float gx, float gz, double exag) {
        double dx = gx * exag, dz = gz * exag;
        double n = Math.sqrt(1 + dx * dx + dz * dz);
        double l = (0.5 * dx + 0.5 * dz + 0.7071) / n;
        return Math.max(0.2, Math.min(1.25, 0.35 + 0.65 * Math.pow(Math.max(0, l / 0.7071), 0.85)));
    }

    /** Exaggeration of the page's hill shade for the data's detail (coarse data have gentler slopes). */
    static double exag(ExplorerRaster.Raster r, boolean sea) {
        return switch (r.detail) {
            case PLANET -> sea ? 70 : 55;
            case CLIMATE -> sea ? 30 : 14;
            case NATIVE -> 1.6 + 0.5 * r.level;
        };
    }

    // =========================================================================
    // Climate classes
    // =========================================================================

    /** Koeppen-like zone (index into {@link #KOPPEN}): the page's rule, from the climate's yearly statistics. */
    static int koppen(double t, double sd, double p, double cv, double lat) {
        double amp = 1.414 * sd, tw = t + amp, tc = t - amp;
        if (tw < 10) return tw < 0 ? 14 : 13;
        double thr = 20 * t + 140;
        if (p < thr) return p < thr / 2 ? (t >= 18 ? 3 : 4) : (t >= 18 ? 5 : 6);
        double pdry = p / 12 * Math.max(0, 1 - 1.3 * cv / 100);
        if (tc >= 18) return pdry >= 60 ? 0 : pdry >= 100 - p / 25 ? 1 : 2;
        if (tc > 0) {
            double al = Double.isNaN(lat) ? 35 : Math.abs(lat);
            if (pdry < 30 && cv >= 55) return al > 27 && al < 47 ? 7 : 8;
            return tw >= 22 ? 9 : 10;
        }
        double warmMonths = amp > 0.01 ? 12 / Math.PI * Math.acos(Math.max(-1, Math.min(1, (10 - t) / amp))) : (t >= 10 ? 12 : 0);
        return warmMonths < 4 ? 12 : 11;
    }

    /** Ground colour from the climate alone (degC, mm, m): the page's climateGround (physical map, overview). */
    static int climateGround(double t, double p, double e) {
        double hot = clamp01((t - 8) / 14), cold = clamp01((6 - t) / 8);
        double m = p / (20 * Math.max(t + 7, 1));
        double[] at = {0.45, 0.9, 1.5, 2.4, 4.0};
        int[] col = {mix(0xddd1b6, 0xe8dabb, hot), 0xcec898, mix(0xb4c483, 0xbdbf78, hot),
                mix(mix(0x79a060, 0x568e52, hot), 0x6a9062, cold), mix(mix(0x648e5c, 0x4c8650, hot), 0x62885e, cold)};
        int c = groundRamp(at, col, m);
        c = mix(c, 0xb8bea5, clamp01((1 - t) / 5));
        if (e > 0) c = mix(c, ICE_SHEET_RGB, clamp01((-8 - t) / 4));
        return c;
    }

    /**
     * True-colour ground from the climate alone (Blue Marble tones): only a fallback where the classifier's coarse
     * ground ({@link ExplorerVegetation}) was not gathered.
     */
    static int satClimateGround(double t, double p, double e) {
        double hot = clamp01((t - 8) / 14), cold = clamp01((6 - t) / 8);
        double m = p / (20 * Math.max(t + 7, 1));
        double[] at = {0.45, 0.9, 1.5, 2.4, 4.0};
        int[] col = {mix(0xa89b80, 0xc9a777, hot), 0x9c8f62, mix(0x7d7a4a, 0x857a45, hot),
                mix(mix(0x34502a, 0x2a4722, hot), 0x1f3120, cold), mix(mix(0x2a4523, 0x1f3a1a, hot), 0x1d2e1c, cold)};
        int c = groundRamp(at, col, m);
        return mix(c, 0x6b6a4e, clamp01((1 - t) / 5));
    }

    private static int groundRamp(double[] at, int[] col, double m) {
        if (m <= at[0]) return col[0];
        for (int k = 1; k < at.length; k++) if (m < at[k]) return mix(col[k - 1], col[k], (m - at[k - 1]) / (at[k] - at[k - 1]));
        return col[col.length - 1];
    }

    static double clamp01(double v) {
        return Math.max(0, Math.min(1, v));
    }

    /** Perennial ice on land: the warmest month below the classifier's ICE_TMAX (-0.5 degC). */
    static boolean landIce(double t, double amp) {
        return t + amp < -0.5;
    }

    /** Sea ice class at sea: 2 ice shelf, 1 pack ice, 0 none (the classifier's sea rules; open-seas worlds: none). */
    static int seaIce(double t, double elev) {
        if (WorldSeaIce.openSeas()) return 0;
        if (t < -12 && elev > -700) return 2;
        return t < -4 ? 1 : 0;
    }

    // =========================================================================
    // Clouds
    // =========================================================================

    /** In-cloud optical depth of the low layer: heaps 8, layers up to 30, more where it rains, towers 60 more. */
    static float lowTau(float form, float thunder, float rain) {
        return 8f + 22f * form + 30f * (float) Math.min(1, rain / 5f) + 60f * thunder;
    }

    /** The grid-mean optical depth of all three layers (for shadows). */
    static float tau(float low, float mid, float high, float form, float thunder, float rain) {
        if (!(low >= 0)) return 0f;
        return low * lowTau(form, thunder, rain) + mid * (5f + 10f * mid) + high * (0.8f + 2.5f * high);
    }

    /** Reflectance of a cloud of optical depth tau (two-stream, asymmetry 0.85). */
    static double albedo(double tau) {
        return tau / (tau + 13.3);
    }

    private static final FastNoiseLite N_LOW = cloudNoise(0xC10D1), N_MID = cloudNoise(0xC10D2), N_HIGH = cloudNoise(0xC10D3);

    private static FastNoiseLite cloudNoise(int seed) {
        FastNoiseLite n = new FastNoiseLite(seed);
        n.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        n.SetFrequency(1f);
        n.SetFractalType(FastNoiseLite.FractalType.FBm);
        n.SetFractalOctaves(3);
        n.SetFractalLacunarity(2f);
        n.SetFractalGain(0.5f);
        return n;
    }

    /**
     * Sub-grid shape of a cloud layer: the weather gives the cover of a cell; inside it, a noise field decides which
     * parts are cloud so that the cover is kept (only shape detail is noise). Where a pixel is larger than the shapes
     * the plain cover is returned.
     *
     * @param scaleM size of the cloud shapes (m); xM, zM the place (world metres); pixelM the ground a pixel covers
     */
    static double brokenCover(FastNoiseLite n, double cover, double scaleM, double xM, double zM, double pixelM) {
        if (cover <= 0.001) return 0;
        if (cover >= 0.999) return 1;
        double k = Math.min(1, pixelM / scaleM);
        if (k >= 1) return cover;
        double v = 0.5 + 0.62 * n.GetNoise((float) (xM / scaleM), (float) (zM / scaleM));   // about uniform 0..1
        double w = 0.06 + 0.5 * k;
        double c = clamp01((cover - v) / w + 0.5);
        return c * (1 - k) + cover * k;
    }

    /** Cloud reflectance of a pixel's three layers, with their sub-grid shapes. */
    static double cloudReflectance(float low, float mid, float high, float form, float thunder, float rain, double xM,
                                   double zM, double pixelM) {
        double sLow = 2500 * Math.pow(16, Math.max(0, Math.min(1, form)));
        double cl = brokenCover(N_LOW, low, sLow, xM, zM, pixelM);
        double cm = brokenCover(N_MID, mid, 12000, xM + 7.3e5, zM, pixelM);
        double ch = brokenCover(N_HIGH, high, 30000, xM, zM - 4.1e5, pixelM);
        double al = albedo(lowTau(form, thunder, rain)), am = albedo(5 + 10 * mid), ah = albedo(0.8 + 2.5 * high);
        return 1 - (1 - cl * al) * (1 - cm * am) * (1 - ch * ah);
    }

    // =========================================================================
    // Satellite
    // =========================================================================

    /** True-colour ground of a biome (Blue Marble / Sentinel-2 tones), from its ground class. */
    static int satBiome(int id, int province) {
        TDBiome b = TDBiome.byId(id);
        if (b == null) return -1;
        int g = ExplorerGround.satColor(b);
        if (g == ExplorerGround.SAT_ROCK && province > 0) g = mix(g, hex(PROVINCE[province - 1][2]), 0.35);
        return g;
    }

    /**
     * The satellite colour of a pixel without clouds: ground or water by depth, seasonal snow, lit by the real sun (or
     * from the north-west).
     */
    static int satGround(ExplorerRaster.Raster r, int p, Options o, double doy) {
        float e = r.elev[p];
        int water = r.water != null ? r.water[p] : 0;
        double t = r.temp[p], amp = r.amp[p];
        boolean sea = e < 0 && water != 2;
        int col;
        int biome = r.biome != null ? r.biome[p] : -1;
        if (water == 2) col = 0x1d3a4c;
        else if (water == 1) col = 0x2b4d58;
        else if (sea) {
            col = SAT_SEA.at(e);
            boolean iceBiome = biome >= 0 && TDBiome.byId(biome) != null && ExplorerGround.isIce(TDBiome.byId(biome));
            int si = biome >= 0 ? (iceBiome ? 1 : 0) : seaIce(t, e);
            if (si > 0) col = mix(col, 0xdde6ee, 0.9);
        } else {
            int g = biome >= 0 ? satBiome(biome, r.province != null ? r.province[p] : 0) : -1;
            // no biome classified here yet: the biomes the game's classifier gives the coarse climate
            if (g < 0 && r.vegSat != null) g = r.vegSat[p];
            if (g < 0) {
                g = satClimateGround(t, r.precip[p], e);
                if (landIce(t, amp)) g = 0xe9eef3;
            }
            // seasonal snow: the day's mean temperature (the season's offset on the yearly mean) below freezing
            double d = doy;
            if (r.lat != null && r.lat[p] < 0) d = (doy + 182.5) % 365.0;
            double tNow = t + amp * Season.annualShape(d, Seasons.coldestDoy((float) amp));
            double snow = smooth(-1, -6, tNow);
            if (snow > 0) {
                double lum = (((g >> 16) & 255) * 0.3 + ((g >> 8) & 255) * 0.59 + (g & 255) * 0.11) / 255.0;
                double cover = lum < 0.22 ? 0.45 : 0.92;   // dark forest canopies hold less snow in view
                g = mix(g, 0xe6ebf0, snow * cover);
            }
            col = g;
        }
        // light
        double ex = switch (r.detail) {
            case PLANET -> sea ? 25 : 40;
            case CLIMATE -> sea ? 12 : 10;
            case NATIVE -> 1.2 + 0.4 * r.level;
        };
        double f = 1 + 0.75 * (shadeNW(r.gx[p], r.gz[p], ex) - 1), dark = 0;
        if (r.castNw != null) { dark = 1 - r.castNw[p]; f *= 1 - 0.5 * dark; }
        // the real sun by day; toward the night side it hands over to the north-west light bit by bit (sun 1 to 17 degrees
        // up), so the two lights never meet in a line across the picture
        double real = o.satRealSun && r.sunU != null ? ExplorerShadows.sunShare(r.sunU[p]) : 0;
        if (real > 0) {
            double dx = r.gx[p] * ex, dz = r.gz[p] * ex;
            double n = Math.sqrt(1 + dx * dx + dz * dz);
            double cosI = (-dx * r.sunE[p] + dz * r.sunN[p] + r.sunU[p]) / n;
            double ratio = cosI / Math.max(0.12, r.sunU[p]);
            // in the shadow of other ground only the sky's light is left, a larger share of it all under a low sun
            double lit = r.castSun != null ? r.castSun[p] : 1, sky = 0.22 + 0.2 * (1 - smooth(0.1, 0.6, r.sunU[p]));
            double open = Math.max(0.18, Math.min(1.6, 0.22 + 0.78 * ratio));
            f += real * (Math.min(open, sky) + (open - Math.min(open, sky)) * lit - f);
            dark += real * (1 - lit - dark);
        }
        if (sea) return scale(col, 1 + 0.3 * (f - 1));
        // crowns shade one another: a forest seen close is mottled, not one flat green
        if (r.detail == ExplorerRaster.Detail.NATIVE && biome >= 0 && water == 0) {
            float h = ExplorerShadows.canopyHeight(biome);
            if (h > 10) f *= 1 + 0.16 * (grain(r.ni[p], r.nj[p], 1 << r.level) - 0.55);
        }
        int c = scale(col, f);
        // the light left in a shadow is the sky's: a little blue
        return dark > 0.02 ? mix(c, scale(tint(c), 1.0), 0.6 * Math.min(1, dark)) : c;
    }

    /** A colour under blue skylight alone. */
    private static int tint(int c) {
        int rr = (int) (((c >> 16) & 255) * 0.80), gg = (int) (((c >> 8) & 255) * 0.95), bb = Math.min(255, (int) ((c & 255) * 1.28 + 3));
        return rr << 16 | gg << 8 | bb;
    }

    /** A fixed random share (0..1) of each tile pixel, smoothed a little between neighbours. */
    private static double grain(double i, double j, int s) {
        double u = i / s, v = j / s;
        long a = (long) Math.floor(u), b = (long) Math.floor(v);
        double fu = u - a, fv = v - b;
        return (cellHash(a, b) * (1 - fu) + cellHash(a + 1, b) * fu) * (1 - fv) + (cellHash(a, b + 1) * (1 - fu) + cellHash(a + 1, b + 1) * fu) * fv;
    }

    private static double cellHash(long a, long b) {
        long h = a * 0x9E3779B97F4A7C15L ^ b * 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 32;
        h *= 0xD6E8FEB86659FD93L;
        h ^= h >>> 32;
        return (h >>> 11) * 0x1.0p-53;
    }

    /** The satellite picture of a pixel: ground, then cloud shadows and clouds when asked. */
    static int satellite(ExplorerRaster.Raster r, int p, Options o, double doy) {
        int c = satelliteLit(r, p, o, doy);
        if (o.satNight && r.sunAlt != null) {
            // the night side: sunlight fades through civil twilight, reddened near the terminator
            double alt = r.sunAlt[p];
            double day = smooth(-6, 3, alt);
            if (day < 1) {
                int warm = mix(c, 0xff8a50, 0.25 * (1 - Math.abs(2 * day - 1)));
                c = scale(warm, 0.05 + 0.95 * day);
            }
        }
        return opaque(c);
    }

    /** Thin Rayleigh haze of a nadir view: a touch of sky blue over the scene, as in true-colour composites. */
    static int haze(int c, double amount) {
        return mix(c, 0x8fb4e3, amount);
    }

    static int satelliteLit(ExplorerRaster.Raster r, int p, Options o, double doy) {
        int g = haze(satGround(r, p, o, doy), 0.06);
        if (!o.satClouds || r.low == null || r.wsrc[p] == 0) return g;
        double xM = r.nj[p] * ExplorerRaster.M_PER_NATIVE, zM = r.ni[p] * ExplorerRaster.M_PER_NATIVE;
        boolean day = r.sunU == null || r.sunU[p] > 0.02f;
        if (day && r.sLow != null) {
            double sx = xM + r.sdx[p], sz = zM + r.sdz[p];
            double refl = cloudReflectance(r.sLow[p], r.sMid[p], r.sHigh[p], r.sForm[p], r.sThunder[p], r.sRain[p], sx, sz, r.pixelM);
            g = scale(g, 1 - 0.7 * refl);
        }
        double refl = cloudReflectance(r.low[p], r.mid[p], r.high[p], r.form[p], r.thunder[p], r.rain[p], xM, zM, r.pixelM);
        if (r.fog[p] > 0) refl = Math.max(refl, 0.8 * r.fog[p]);
        if (refl <= 0.003) return g;
        double lit = r.sunU == null || !o.satRealSun ? 1 : 0.55 + 0.45 * Math.sqrt(Math.max(0, r.sunU[p]));
        // thick towers have grey flanks; thin cloud lets the ground through
        int cloud = scale(mix(0xf6f8fa, 0xc9ced6, clamp01(r.thunder[p] * 0.8 + 0.25 * r.rain[p] / 8)), lit);
        return mix(g, cloud, refl);
    }

    // =========================================================================
    // Layers
    // =========================================================================

    /** The colour of layer {@code id} at pixel p (ARGB, 0 transparent). */
    static int colour(String id, ExplorerRaster.Raster r, int p, Options o, double doy) {
        if (!r.valid[p]) return 0;
        switch (id) {
            case "satellite": return r.elev == null ? 0 : satellite(r, p, o, doy);
            case "relief": {
                float e = r.elev[p];
                if (e < 0 && !(r.water != null && r.water[p] == 2)) return opaque(SEA.at(e));
                return opaque(scale(HYPSO.at(e), shadeNW(r.gx[p], r.gz[p], exag(r, false))));
            }
            case "elevation": {
                float e = r.elev[p];
                return opaque(e < 0 ? SEA.at(e) : HYPSO.at(e));
            }
            case "physical": return opaque(physical(r, p, o));
            case "temperature": return opaque(TEMP.at(r.temp[p]));
            case "rainfall": return opaque(RAIN.at(r.precip[p]));
            case "seasons": {
                double t = r.temp[p], a = r.amp[p];
                return opaque("range".equals(o.seasonMode) ? RANGE.at(2 * a) : TEMP.at("winter".equals(o.seasonMode) ? t - a : t + a));
            }
            case "koppen": {
                if (r.elev[p] < 0) return 0;
                int k = koppen(r.temp[p], r.tstd[p] / 100.0, r.precip[p], r.pcv[p], r.lat != null ? r.lat[p] : Double.NaN);
                return opaque(hex(KOPPEN[k][2]));
            }
            case "filter": {
                for (Map.Entry<String, double[]> f : o.filter.entrySet()) {
                    double v = switch (f.getKey()) {
                        case "elev" -> r.elev[p];
                        case "temp" -> r.temp[p];
                        case "tstd" -> r.tstd[p];
                        case "precip" -> r.precip[p];
                        case "pcv" -> r.pcv[p];
                        default -> Double.NaN;
                    };
                    if (!(v >= f.getValue()[0] && v <= f.getValue()[1])) return 0xff000000;
                }
                return 0;
            }
            case "biomes": {
                if (r.biome == null || r.biome[p] < 0) return 0;
                TDBiome b = TDBiome.byId(r.biome[p]);
                if (b == null) return 0;
                double s = r.elev[p] < 0 ? 1 : Math.max(0.6, Math.min(1.25, 0.55 + 0.5 * shadeNW(r.gx[p], r.gz[p], 1.2)));
                return opaque(scale(b.mapColor, s));
            }
            case "rivers": {
                if (r.water == null) return 0;
                return r.water[p] == 1 ? 0xff2166d9 : r.water[p] == 2 ? 0xff3d87e6 : 0;
            }
            case "ice": return ice(r, p);
            case "rock": {
                if (r.province == null || r.province[p] <= 0 || r.elev[p] < 0) return 0;
                return opaque(hex(PROVINCE[r.province[p] - 1][2]));
            }
            case "plates": {
                if (r.plate == null) return 0;
                byte b = r.boundary[p];
                if (b != 0) return opaque(b == 1 ? CONVERGENT_RGB : b == 2 ? DIVERGENT_RGB : TRANSFORM_RGB);
                int pl = r.plate[p];
                double hue = (pl * 0.618034) % 1.0;
                int c = java.awt.Color.HSBtoRGB((float) hue, r.plateCont[p] ? 0.55f : 0.35f, r.plateCont[p] ? 0.85f : 0.7f);
                return argb(c, 0.85);
            }
            case "seafloor_age": {
                if (r.age == null || r.age[p] < 0) return 0;
                return opaque(AGE.at(r.age[p]));
            }
            case "clouds": return clouds(r, p, o);
            case "temp_now": return r.t2 == null || Float.isNaN(r.t2[p]) ? 0 : opaque(TEMP.at(r.t2[p]));
            case "wind_now": {
                if (r.wu == null || Float.isNaN(r.wu[p])) return 0;
                return argb(WIND.at(Math.hypot(r.wu[p], r.wv[p])), 0.85);
            }
            case "precip_now": return precip(r, p);
            case "pressure": return r.press == null || Float.isNaN(r.press[p]) ? 0 : opaque(PRESSURE.at(r.press[p]));
            case "daynight": return r.sunAlt == null ? 0 : dayNight(r.sunAlt[p]);
            case "timezones": return r.lon == null ? 0 : timeZone(r, p);
            case "slope": {
                if (r.elev[p] < 0) return 0;
                return opaque(SLOPE.at(Math.toDegrees(Math.atan(Math.hypot(r.gx[p], r.gz[p])))));
            }
            case "daylight": return r.phi == null ? 0 : opaque(DAYLIGHT.at(SunModel.dayLengthHours(r.phi[p], doy)));
            case "continentality": {
                if (r.elev[p] < 0 || r.phi == null) return 0;
                return opaque(CONRAD.at(conrad(2 * r.amp[p], r.phi[p])));
            }
            case "treeline": {
                if (r.elev[p] < 0) return 0;
                double e = r.elev[p], tl = treeline(e, r.temp[p], r.amp[p]), sl = snowline(e, r.temp[p], r.amp[p], r.precip[p]);
                if (e >= sl) return opaque(0xe6f0fa);
                if (e >= tl) return opaque(0xc8b088);
                if (e >= tl - 400) return argb(0x6a9a58, 0.55);
                return 0;
            }
            case "growing": {
                if (r.elev[p] < 0) return 0;
                return opaque(GROW.at(growingDays(r.temp[p], r.amp[p], 5)));
            }
            case "crops": {
                if (r.elev[p] < 0 || r.phi == null) return 0;
                double[] c = crops(r.temp[p], r.amp[p], r.precip[p], r.phi[p]);
                return opaque(CROPS.at(c[0]));
            }
            case "landmasses": return landmass(r, p);
            case "ocean_basins": return oceanBasin(r, p);
            case "watersheds": return watershed(r, p);
            case "hazards": {
                ExplorerFeatures.Features f = r.feat;
                if (f == null || f.hazard == null || r.lat == null) return 0;
                double hz = f.hazard[f.cellAt(r.lat[p], r.lon[p])];
                return hz < 0.03 ? 0 : argb(HAZARD.at(hz), 0.25 + 0.6 * Math.min(1, hz * 1.5));
            }
            default: return 0;
        }
    }

    // =========================================================================
    // Derived climate layers (published rules applied to the climate the world generator is steered by)
    // =========================================================================

    static final Ramp SLOPE = ramp(0, 0xf4f4ec, 1, 0xdbe8bd, 3, 0xf1dd7a, 6, 0xeda64a, 12, 0xd65a2e, 25, 0x8e1f2c, 45, 0x3d0a14);
    static final Ramp DAYLIGHT = ramp(0, 0x080b1c, 4, 0x1f2a5c, 8, 0x4a64b0, 11, 0x9fb4d8, 12, 0xe0dcc8, 13, 0xf2d98a,
            16, 0xf2b04a, 20, 0xf08a2a, 24, 0xfff2b8);
    static final Ramp CONRAD = ramp(0, 0x2a6fb0, 15, 0x6fb0d8, 30, 0xd0e8c8, 45, 0xf2e6a0, 60, 0xf0a050, 80, 0xc0392b, 100, 0x6e1530);
    static final Ramp GROW = ramp(0, 0xe6e2d6, 30, 0xd8c48a, 90, 0xc8c860, 150, 0x8cbc58, 220, 0x4a9a48, 300, 0x247a3a, 365, 0x0e5228);
    static final Ramp CROPS = ramp(0, 0xe8e2d4, 0.15, 0xe0c890, 0.35, 0xd8d468, 0.55, 0x9cc85a, 0.75, 0x52a64a, 1, 0x1e7a34);
    static final Ramp HAZARD = ramp(0, 0xf6e27a, 0.3, 0xf2b24a, 0.6, 0xe8642e, 1, 0xa01828);
    /** Environmental lapse rate (K/m), ICAO standard atmosphere. */
    static final double LAPSE = 0.0065;

    /** Conrad's (1946) continentality index from the annual range A (K) and the latitude. */
    static double conrad(double rangeK, double latDeg) {
        return 1.7 * rangeK / Math.sin(Math.toRadians(Math.abs(latDeg) + 10)) - 14;
    }

    /** Treeline elevation (m): where the warmest month cools to 10 degC (Koeppen 1936; the 10 degC isotherm of Grace et al. 2002). */
    static double treeline(double elev, double t, double amp) {
        return elev + (t + amp - 10) / LAPSE;
    }

    /**
     * Climatic snowline, the glaciers' equilibrium-line altitude (m): the height where the summer (JJA) mean meets the
     * temperature Ohmura, Kasser and Funk (1992) found at the ELA for the precipitation P: P = 645 + 296 T + 9 T^2.
     */
    static double snowline(double elev, double t, double amp, double precip) {
        double p = Math.max(50, precip), disc = 296 * 296 - 36 * (645 - p);
        double tEla = (-296 + Math.sqrt(Math.max(0, disc))) / 18;
        double summer = t + 0.9 * amp;
        return elev + (summer - tEla) / LAPSE;
    }

    /** Days a year with a daily mean above {@code base} degC, from a sine year of mean t and amplitude amp. */
    static double growingDays(double t, double amp, double base) {
        if (amp < 0.01) return t > base ? 365 : 0;
        double x = (base - t) / amp;
        return x <= -1 ? 365 : x >= 1 ? 0 : 365 * Math.acos(x) / Math.PI;
    }

    private static final com.github.xandergos.terraindiffusionmc.farming.FarmModel.Crop[] FIELD_CROPS = {
            com.github.xandergos.terraindiffusionmc.farming.FarmModel.Crop.WHEAT, com.github.xandergos.terraindiffusionmc.farming.FarmModel.Crop.POTATO,
            com.github.xandergos.terraindiffusionmc.farming.FarmModel.Crop.CARROT, com.github.xandergos.terraindiffusionmc.farming.FarmModel.Crop.BEETROOT,
            com.github.xandergos.terraindiffusionmc.farming.FarmModel.Crop.MELON, com.github.xandergos.terraindiffusionmc.farming.FarmModel.Crop.PUMPKIN,
            com.github.xandergos.terraindiffusionmc.farming.FarmModel.Crop.COCOA, com.github.xandergos.terraindiffusionmc.farming.FarmModel.Crop.SWEET_BERRY};

    /**
     * Crop suitability {0..1, best crop ordinal, P/PET}: the farming model's thermal response (FarmModel.Crop cardinal
     * temperatures) over a sine year (four months at the optimum make a full season), times water (P/PET, PET by
     * Thornthwaite 1948, against the crop's need) and the model's soil base from the climate.
     */
    static double[] crops(double t, double amp, double precip, double latDeg) {
        double pet = ExplorerFeatures.thornthwaite(t, amp, latDeg);
        double hi = pet > 1 ? Math.max(0, precip) / pet : 3;
        float soil = com.github.xandergos.terraindiffusionmc.farming.FarmModel.soilBaseFromClimate((float) t, (float) hi);
        double best = 0;
        int bestK = -1;
        for (com.github.xandergos.terraindiffusionmc.farming.FarmModel.Crop c : FIELD_CROPS) {
            double th = 0;
            for (int m = 0; m < 12; m++) th += c.thermal((float) (t + amp * Math.cos(2 * Math.PI * m / 12.0)));
            double season = Math.min(1, th / 4);
            double need = 0.25 + 0.6 * c.need;
            double water = clamp01((hi - 0.1) / (need - 0.1));
            double v = season * water * (0.35 + 0.65 * soil);
            if (v > best) { best = v; bestK = c.ordinal(); }
        }
        return new double[]{best, bestK, hi};
    }

    // ---- feature layers on the planet grid
    private static int featureHue(int id, double sat, double val) {
        double hue = (id * 0.618034 + 0.11) % 1.0;
        return java.awt.Color.HSBtoRGB((float) hue, (float) sat, (float) val) & 0xffffff;
    }

    static int landmass(ExplorerRaster.Raster r, int p) {
        ExplorerFeatures.Features f = r.feat;
        if (f == null || r.lat == null) return 0;
        int c = f.cellAt(r.lat[p], r.lon[p]);
        int id = f.land[c];
        if (id < 0) return 0;
        ExplorerFeatures.Landmass l = f.landmasses.get(id);
        int col = l.continent ? featureHue(id, 0.5, 0.86) : l.areaKm2 >= 2000 ? featureHue(id, 0.28, 0.9) : 0xb8b8b0;
        if ((f.edge[c] & 1) != 0) col = scale(col, 0.6);
        return opaque(col);
    }

    static int oceanBasin(ExplorerRaster.Raster r, int p) {
        ExplorerFeatures.Features f = r.feat;
        if (f == null || r.lat == null) return 0;
        int c = f.cellAt(r.lat[p], r.lon[p]);
        int id = f.basin[c];
        if (id < 0) return 0;
        int col = featureHue(id * 7 + 3, 0.45, 0.72);
        if ((f.edge[c] & 4) != 0) col = scale(col, 0.55);
        return opaque(col);
    }

    static int watershed(ExplorerRaster.Raster r, int p) {
        ExplorerFeatures.Features f = r.feat;
        if (f == null || r.lat == null) return 0;
        int c = f.cellAt(r.lat[p], r.lon[p]);
        if (f.land[c] < 0 && f.shed[c] < 0) return 0;
        int id = f.shed[c];
        if (id < 0) return opaque((f.edge[c] & 2) != 0 ? 0x8a8a84 : 0xd6d4cc);
        ExplorerFeatures.Watershed ws = f.watersheds.get(id);
        int col = ws.endorheic ? 0xe0a050 : featureHue(id * 5 + 1, 0.42, 0.88);
        if (ws.endorheic) {   // hatched
            double u = (r.ni[p] + r.nj[p]) * ExplorerRaster.M_PER_NATIVE / Math.max(1, r.pixelM * 5);
            if (((long) Math.floor(u) & 1) == 0) col = scale(col, 0.82);
        }
        if ((f.edge[c] & 2) != 0) col = scale(col, 0.45);
        return opaque(col);
    }

    static int physical(ExplorerRaster.Raster r, int p, Options o) {
        float e = r.elev[p];
        int water = r.water != null ? r.water[p] : 0;
        if (water == 2) return 0x70ace0;
        if (e < 0) {
            double s = shadeNW(r.gx[p], r.gz[p], exag(r, true));
            int c = scale(BATHY.at(e), Math.max(0.8, Math.min(1.1, 1 + 0.3 * (s - 1))));
            boolean ice = r.biome != null && r.biome[p] >= 0 ? ExplorerGround.isIce(TDBiome.byId(r.biome[p]))
                    : seaIce(r.temp[p], e) > 0;
            if (ice) c = mix(c, ICE_SHEET_RGB, 0.92);
            if (r.coast[p]) c = mix(c, 0x3a5c7a, 0.6);
            return c;
        }
        if (water == 1) return 0x468cd6;
        int g;
        if ("elev".equals(o.physLand)) g = PHYS_HYPSO.at(e);
        else if (r.biome != null && r.biome[p] >= 0 && TDBiome.byId(r.biome[p]) != null) g = ExplorerGround.groundColor(TDBiome.byId(r.biome[p]));
        else if (r.vegPhys != null && r.vegPhys[p] >= 0) g = r.vegPhys[p];
        else g = climateGround(r.temp[p], r.precip[p], e);
        double s = shadeNW(r.gx[p], r.gz[p], exag(r, false));
        g = scale(g, Math.max(0.55, Math.min(1.18, 1 + 0.72 * (s - 1))));
        if (r.coast[p]) g = mix(g, 0x3a5c7a, 0.55);
        return g;
    }

    static int ice(ExplorerRaster.Raster r, int p) {
        float e = r.elev[p];
        if (r.biome != null && r.biome[p] >= 0) {
            TDBiome b = TDBiome.byId(r.biome[p]);
            if (b == null || !ExplorerGround.isIce(b)) return 0;
            if (!b.ocean) return opaque(ICE_SHEET_RGB);
            return opaque(b.path.contains("shelf") ? ICE_SHELF_RGB : SEA_ICE_RGB);
        }
        if (e >= 0) return landIce(r.temp[p], r.amp[p]) ? opaque(ICE_SHEET_RGB) : 0;
        int s = seaIce(r.temp[p], e);
        return s == 2 ? opaque(ICE_SHELF_RGB) : s == 1 ? opaque(SEA_ICE_RGB) : 0;
    }

    static int clouds(ExplorerRaster.Raster r, int p, Options o) {
        if (r.low == null || r.wsrc[p] == 0) return 0;
        float low = r.low[p], mid = r.mid[p], high = r.high[p];
        switch (o.cloudStyle) {
            case "levels": {
                double a = Math.max(low, Math.max(mid, high));
                if (a < 0.03) return 0;
                double s = low + mid + high;
                int c = mix(mix(LOW_RGB, MID_RGB, mid / Math.max(1e-6, low + mid)), HIGH_RGB, high / Math.max(1e-6, s));
                return argb(c, 0.25 + 0.6 * a);
            }
            case "type": {
                GlobalWeatherField.Point pt = new GlobalWeatherField.Point();
                pt.cloudLow = low; pt.cloudMid = mid; pt.cloudHigh = high; pt.form = r.form[p]; pt.fog = r.fog[p];
                pt.thunder = r.thunder[p]; pt.precipMmH = r.rain[p];
                int g = GlobalWeatherField.genus(pt);
                if (g == GlobalWeatherField.CLEAR) return 0;
                return argb(hex(GENUS[g][1]), 0.35 + 0.5 * Math.max(low, Math.max(mid, high)));
            }
            default: {
                double xM = r.nj[p] * ExplorerRaster.M_PER_NATIVE, zM = r.ni[p] * ExplorerRaster.M_PER_NATIVE;
                double refl = cloudReflectance(low, mid, high, r.form[p], r.thunder[p], r.rain[p], xM, zM, r.pixelM);
                if (r.fog[p] > 0) refl = Math.max(refl, 0.8 * r.fog[p]);
                if (refl < 0.02) return 0;
                int c = mix(0xfafbfc, 0xb9c0ca, clamp01(r.thunder[p] * 0.8 + 0.25 * r.rain[p] / 8));
                return argb(c, Math.min(1, refl * 1.15));
            }
        }
    }

    static int precip(ExplorerRaster.Raster r, int p) {
        if (r.rain == null) return 0;
        float mm = r.rain[p];
        if (!(mm >= 0.05f)) return 0;
        int type = r.ptype[p];
        int c;
        if (type == Thermo.SNOW) c = SNOW_NOW.at(mm);
        else if (type == Thermo.SLEET_FREEZING) c = mix(0xf08ac0, 0xc02a8a, clamp01(mm / 6));
        else c = RAIN_NOW.at(mm);
        if (r.thunder[p] > 0.3f) c = mix(c, 0xff2ad4, 0.35 + 0.4 * r.thunder[p]);
        return argb(c, 0.85);
    }

    /** Day, twilight bands and night by the sun's altitude (degrees). */
    static int dayNight(float alt) {
        if (alt >= 0) return alt < 0.6 ? argb(0xff9a3c, 0.35) : 0;   // the terminator: a thin warm line
        if (alt >= -6) return argb(0x0a1030, 0.28);    // civil twilight
        if (alt >= -12) return argb(0x070b24, 0.45);   // nautical
        if (alt >= -18) return argb(0x05081a, 0.6);    // astronomical
        return argb(0x020410, 0.72);                   // night
    }

    /**
     * Nautical time zones (15 degrees, centred on multiples of 15) in alternating tints, their borders, the date line
     * at +-180 degrees in red, and the day, twilights and night of the moment over them.
     */
    static int timeZone(ExplorerRaster.Raster r, int p) {
        double lat = r.lat[p], lon = r.lon[p];
        double px = ExplorerTime.pixelDegLon(r.pixelM, lat);
        int z = ExplorerTime.zone(lon);
        int base = argb((z & 1) == 0 ? 0xf2e6c8 : 0x9fb8d8, 0.30);
        if (180 - Math.abs(lon) < 0.9 * px) base = argb(0xd8202a, 0.95);                       // the date line
        else {
            double d = Math.abs(Math.IEEEremainder(lon - 7.5, 15.0));                               // to the nearest border
            if (d < 0.6 * px) base = argb(0x30343c, 0.65);
        }
        return r.sunAlt == null ? base : over(base, dayNight(r.sunAlt[p]), 1.0);
    }

    /** Puts {@code top} (ARGB) over {@code base} (ARGB) at opacity op. */
    static int over(int base, int top, double op) {
        int ta = (top >>> 24);
        double a = ta / 255.0 * op;
        if (a <= 0) return base;
        int ba = base >>> 24;
        double b = ba / 255.0;
        double oa = a + b * (1 - a);
        if (oa <= 0) return 0;
        int r = (int) Math.round((((top >> 16) & 255) * a + ((base >> 16) & 255) * b * (1 - a)) / oa);
        int g = (int) Math.round((((top >> 8) & 255) * a + ((base >> 8) & 255) * b * (1 - a)) / oa);
        int bl = (int) Math.round(((top & 255) * a + (base & 255) * b * (1 - a)) / oa);
        return ((int) Math.round(oa * 255) << 24) | (r << 16) | (g << 8) | bl;
    }
}
