package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.weather.core.MoistAdiabat;
import com.github.xandergos.terraindiffusionmc.weather.core.RegionalSample;
import com.github.xandergos.terraindiffusionmc.weather.core.SmithBarstad;
import com.github.xandergos.terraindiffusionmc.weather.core.Thermo;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The weather as air that moves: a simulation on a grid of {@link #CELL_M} cells over
 * {@link #RADIUS_M} around every player, in which each cell's air, moisture and cloud are carried
 * to the next by the wind.
 *
 * <p>{@link WeatherModel} gives the large-scale weather (the moving systems, their rain bands and
 * shields, the sun, the steering wind); this carries the air through it and lets the ground act on
 * it on the way:
 *
 * <ul>
 *   <li><b>Transport.</b> Each step, every field is taken from upwind (semi-Lagrangian, cubic and
 *   clamped so nothing new is invented between cells): the low cloud, rain and storms with the wind
 *   near the ground, the middle cloud and the high cloud with the faster winds aloft. A cloud
 *   raised in one place drifts on and lingers while the air stays moist: plumes downwind of hills,
 *   storms and their anvil cirrus carried away, rain bands that move as one.</li>
 *   <li><b>Air masses.</b> The air's temperature and moisture change only slowly on the way: over
 *   the sea towards the water's, over land towards the land's (the day's heating included). Cold
 *   air pouring off land over warmer sea is warmed and moistened from below, its boundary layer
 *   deepens with the distance over water: a clear strip off the coast, then cloud streets, then
 *   open cells further out. Warm moist air over colder water turns to stratus and fog.</li>
 *   <li><b>The ground.</b> Air rising up a slope makes cloud and rain; air sinking in the lee of a
 *   range dries out (rain shadow, foehn gaps); a strong wind over a ridge sets up lee waves.</li>
 *   <li><b>The sun.</b> Heated land raises a deep boundary layer by day and fair-weather cumulus
 *   over it, none over the cooler sea; warm, moist air over hot ground grows storms.</li>
 * </ul>
 *
 * <p>The grid is the same for every player (tiles fixed to the world), so players near each other
 * share their weather. Beyond {@link #RADIUS_M} a ring of tiles is held at the large-scale weather:
 * the air that flows in. Tiles nobody needs any more are dropped; new ones start from the
 * large-scale weather and are run forward a while before they are shown. Nothing is saved: after a
 * restart the weather starts again from the large-scale weather.
 *
 * <p>Steps run on one thread (the weather worker); {@link #sample} may be called from any thread
 * and reads the last finished step.
 */
public final class WeatherSim {
    /** Width of a cell (world metres). */
    public static final double CELL_M = 3000.0;
    /** Cells per tile side. */
    static final int TS = 32;
    static final double TILE_M = CELL_M * TS;
    /** Simulated around every player (world metres). */
    public static final double RADIUS_M = 300_000.0;
    /** Cooling (degC) of the air under the heaviest rain, as {@link WeatherModel}'s. */
    static final float RAIN_COOLING = WeatherModel.RAIN_COOLING;
    /** Width of the ring held at the large-scale weather beyond it. */
    static final double EDGE_M = 100_000.0;
    /** Halo of the padded tile (cells): the furthest a field is carried in one step is HALO − 1.6 cells. */
    private static final int HALO = 8, P = TS + 2 * HALO;
    /** Steps after which a tile nobody needs is dropped. */
    private static final int KEEP_STEPS = 48;

    // the air's state: carried by the wind. Legacy physics: AT..I. Physical (weather.stage.4): AT, Q, H the boundary
    // layer; S the convective cells; QT2, QI2 the middle layer's vapour + liquid and ice, QV3, QI3 the high layer's vapour
    // and ice (g/kg); C, R, M, I are then diagnosed each step (low cover, rain, middle and high cover)
    static final int AT = 0, Q = 1, H = 2, C = 3, R = 4, S = 5, M = 6, I = 7, QT2 = 8, QI2 = 9, QV3 = 10, QI3 = 11, NP = 12;
    // worked out from it each step (not carried)
    static final int FORM = 12, STREETS = 13, OPEN = 14, WAVES = 15,
    // physical diagnostics (weather.stage.4): lenticular, CAPE and CIN (J/kg), cloud top (m a.s.l.), precipitation and its
    // convective part (mm/h), Bourgouin energy areas (K·m), snow share, freezing level (m), middle-layer RH, inversion at
    // the boundary-layer top (K), cloud base (m a.s.l.), the day-night swing, genus code, liquid and ice paths (kg/m²)
            LENS = 16, CAPE = 17, CIN = 18, TOP = 19, PMM = 20, PCONV = 21, WNOSE = 22, CLAYER = 23, SNOWF = 24, FRZ = 25,
            RHMID = 26, INV = 27, BASE = 28, DIURN = 29, GENUS = 30, LWP = 31, IWP = 32, NS = 33;
    // the large-scale weather and the ground under each cell
    static final int F_TEQ = 0, F_HUM = 1, F_SYN = 2, F_FAIR = 3, F_RAIN = 4, F_THUN = 5, F_MID = 6, F_HIGH = 7,
            F_LENS = 8, F_AU = 9, F_AV = 10, F_WU = 11, F_WV = 12, F_HEAT = 13, F_ANOM = 14, F_DIUR = 15,
            F_FORM = 16, F_LIFT = 17, F_RIDGE = 18, F_SEAS = 19, F_SSEA = 20, F_PU = 21, F_PV = 22,
    // WP2 S3-S6: sea-level air-mass temperature (cell, and smoothed over ~50 km), Coriolis parameter, layer winds (BL,
    // geostrophic ~850 hPa, middle ~500, high ~250; m/s), orographic condensation source (kg m⁻² s⁻¹) and its uplift (m/s),
    // tropopause (m), the legacy cloud (for the swing), warm-advection ascent (m/s), the smoothed temperature gradient (K/m)
            F_TLSL = 23, F_TLS = 24, F_COR = 25, F_UBL = 26, F_VBL = 27, F_UG = 28, F_VG = 29, F_UM = 30, F_VM = 31,
            F_UH = 32, F_VH = 33, F_ORO = 34, F_WORO = 35, F_ZT = 36, F_CLEG = 37, F_WTA = 38, F_TGX = 39, F_TGZ = 40,
    // calibration (WP2 §5.2): the large-scale precipitation forcing (mm per model hour) and its rain-area occupancy
    // (WeatherModel.LargeScale), the climate's rain share for the day; a planet's GCM: relative humidity of its lowest
    // level, at 500 and 300 hPa, its 500 and 250 hPa winds (m/s; NaN off a planet); the climate's mean rate for the day
            F_LSR = 41, F_OCC = 42, F_FT = 43, F_RHB = 44, F_RH2 = 45, F_RH3 = 46, F_GU5 = 47, F_GV5 = 48, F_GU2 = 49,
            F_GV2 = 50, F_PM = 51,
    // the rate the legacy rain is drawn from today (WeatherModel.LargeScale#day, mm per model hour)
            F_PDAY = 52, NF = 53;

    /**
     * Switches of the WP2 stages in this sim ({@code weather.stage.N = on|off}): 3 layered winds (thermal wind, Ekman
     * and surface-layer winds instead of the 1.3x/1.7x rule; default on), 4 cloud and precipitation microphysics with the
     * diagnosed cloud genus (off: the legacy relaxation rules), 5 Smith-Barstad orographic condensation, 6 convection
     * (CAPE closure). 5 and 6 need 4. 4-6 default off until their rain matches the climate maps region by region (see
     * the wiki's Weather and Climate page).
     */
    static volatile boolean STAGE3 = true, STAGE4 = false, STAGE5 = false, STAGE6 = false;

    /** Reads the stage switches from the mod's configuration (defaults on; unreadable configuration keeps them). */
    static void readStages() {
        try {
            STAGE3 = TerrainDiffusionConfig.readSwitch("weather.stage.3", true);
            STAGE4 = TerrainDiffusionConfig.readSwitch("weather.stage.4", false);
            STAGE5 = TerrainDiffusionConfig.readSwitch("weather.stage.5", false);
            STAGE6 = TerrainDiffusionConfig.readSwitch("weather.stage.6", false);
        } catch (Throwable t) {
            // headless or no configuration: the defaults stand
        }
        applyStages();
    }

    /** What follows from the switches elsewhere: the moving systems' model-time speed under the physical column. */
    static void applyStages() {
        WeatherModel.systemSpeedup = STAGE4 ? SYSTEM_SPEEDUP : 1.0;
        WeatherModel.gcmHumidity = STAGE4;
    }

    /** See {@link WeatherModel#systemSpeedup}. */
    static final double SYSTEM_SPEEDUP = 9.0;

    /** What the sim knows of the ground: NaN where it is not known yet. */
    public interface Ground {
        /** Elevation (m) of the ground or, at sea, of the sea floor (negative), at world metres (x, z). */
        float elevation(double x, double z);

        /** Mean annual temperature (degC) at the mean ground. */
        float temperature(double x, double z);

        /** Mean annual precipitation (mm). */
        float precipitation(double x, double z);

        /** Temperature seasonality (WorldClim BIO4, {@link WeatherModel.Climate#temperatureStd}); NaN where unknown. */
        default float temperatureStd(double x, double z) {
            return Float.NaN;
        }

        /** Precipitation seasonality (WorldClim BIO15, %); NaN where unknown. */
        default float precipitationCv(double x, double z) {
            return Float.NaN;
        }
    }

    private static final class Tile {
        final int ti, tj;
        /** Ground elevation (m, the sea surface at sea), land (0..1), climate; NaN-free. */
        final float[] elev = new float[TS * TS], land = new float[TS * TS], tclim = new float[TS * TS],
                precip = new float[TS * TS], tstd = new float[TS * TS], pcv = new float[TS * TS];
        final boolean[] known = new boolean[TS * TS];
        final float[][] force = new float[NF][TS * TS];
        /** Climatological mean of the legacy rain's slope-and-lee factor on the rain amount (NaN: not worked out yet). */
        final float[] oroMean = new float[TS * TS];
        /** Whether {@link #oroMean} is to be worked out again (new ground upwind); the old value serves meanwhile. */
        final boolean[] oroStale = new boolean[TS * TS];
        /** Running mean (mm per model hour, over about two model days) of the legacy storms' rain over each cell. */
        final float[] convMean = new float[TS * TS];
        /** Mean sea-level air-mass temperature of the tile's 4 × 4 blocks of 8 × 8 cells, and its gradient (K/m). */
        final float[] blockT = new float[16], blockGX = new float[16], blockGZ = new float[16];
        /** Whether the blocks have been worked out (after the first {@link #blocks} that saw the tile). */
        boolean blocksReady;
        volatile float[][] state;
        boolean edge;
        long seen;
        int unknown;

        Tile(int ti, int tj) {
            this.ti = ti;
            this.tj = tj;
            java.util.Arrays.fill(oroMean, Float.NaN);
        }
    }

    private final WeatherModel model;
    private final Ground ground;
    private final Map<Long, Tile> tiles = new ConcurrentHashMap<>();
    /**
     * The held tiles once more, by a table with open addressing ({@link #tileAt}), filled anew whenever {@link #tiles}
     * changes. The map's keys hash to x ^ z, so most of them collide and it answers through trees, comparing boxed keys:
     * a fifth of the sim's time. It stays for the order in which the sums over all tiles run.
     */
    private long[] tableKeys = new long[1];
    private Tile[] table = new Tile[1];
    private long steps;
    private volatile boolean ready;
    /** Day of the year of the last step (NaN before the first). */
    private double lastDoy = Double.NaN;
    /** What readers see: the state after the last finished step, never touched again (null before the first). */
    private volatile Snapshot snapshot;

    /**
     * The sim's weather after one finished step, immutable: readers on any thread ({@link #sample}, {@link #probe},
     * {@link LegacyRegionalView}) see one step whole while the worker computes the next.
     */
    public static final class Snapshot {
        /** One tile's carried state and the forcing rows the readers use, copied at publication (wind without push). */
        private record View(float[][] state, float[] tclim, float[] land, float[] teq, float[] anom, float[] diur,
                            float[] wu, float[] wv, float[] lens, float[] surf, float[][] winds, float[] elev) {}

        private final Map<Long, View> views;
        /** Game second of the step this holds. */
        public final double time;
        /** Steps finished before this one was published (1 for the first). */
        public final long step;
        /** Whether the step was made by the physical column (weather.stage.4) and with the layered winds (stage 3). */
        public final boolean physical, layered;

        private Snapshot(Map<Long, View> views, double time, long step, boolean physical, boolean layered) {
            this.views = views;
            this.time = time;
            this.step = step;
            this.physical = physical;
            this.layered = layered;
        }

        /** Raw value of carried or diagnosed field n ({@link WeatherSim} state ids) of the cell at world metres; NaN if none. */
        public float field(double x, double z, int n) {
            x = toSim(x);
            int gi = (int) Math.floor(x / CELL_M), gj = (int) Math.floor(z / CELL_M);
            View t = view(gi, gj);
            if (t == null || n < 0 || n >= NS) return Float.NaN;
            return t.state[n][Math.floorMod(gj, TS) * TS + Math.floorMod(gi, TS)];
        }

        /**
         * The physical sim's column at world metres into a regional sample (after {@link LegacyRegionalView#fill}): the
         * layer winds (850, 500, 250 hPa and the boundary layer's), CAPE and CIN, cloud top and the stratiform/convective
         * precipitation (unless {@code keepPrecip}), the Bourgouin energy areas of the precipitation type, the freezing
         * level and the middle layer's humidity. Bilinear over the cells held; nothing where they are not
         * (or the step was not physical, or the winds legacy).
         */
        public void physics(double x, double z, RegionalSample out, boolean keepPrecip) {
            if (!physical && !layered) return;
            x = toSim(x);
            double u = x / CELL_M - 0.5, v = z / CELL_M - 0.5;
            int gi = (int) Math.floor(u), gj = (int) Math.floor(v);
            float fx = (float) (u - gi), fz = (float) (v - gj);
            float[] acc = new float[NS + W_N];
            float wsum = 0f;
            float topMax = Float.NaN;
            for (int b = 0; b <= 1; b++) {
                for (int a = 0; a <= 1; a++) {
                    View t = view(gi + a, gj + b);
                    if (t == null) continue;
                    float w = (a == 0 ? 1 - fx : fx) * (b == 0 ? 1 - fz : fz);
                    if (w <= 0f) continue;
                    int k = Math.floorMod(gj + b, TS) * TS + Math.floorMod(gi + a, TS);
                    for (int n = 0; n < NS; n++) {
                        float val = t.state[n][k];
                        if (!Float.isNaN(val)) acc[n] += w * val;
                    }
                    for (int n = 0; n < W_N; n++) acc[NS + n] += w * t.winds[n][k];
                    float top = t.state[TOP][k];
                    if (!Float.isNaN(top)) topMax = Float.isNaN(topMax) ? top : Math.max(topMax, top);
                    wsum += w;
                }
            }
            if (wsum < 0.5f) return;
            for (int n = 0; n < acc.length; n++) acc[n] /= wsum;
            out.u850 = acc[NS + W_UG];
            out.v850 = acc[NS + W_VG];
            out.u500 = acc[NS + W_UM];
            out.v500 = acc[NS + W_VM];
            out.u250 = acc[NS + W_UH];
            out.v250 = acc[NS + W_VH];
            out.uBl = acc[NS + W_UBL];
            out.vBl = acc[NS + W_VBL];
            if (!physical) return;
            out.capeJkg = acc[CAPE];
            out.cinJkg = acc[CIN];
            if (!Float.isNaN(topMax)) out.cloudTopM = Math.max(topMax, out.cloudBaseM + 200f);
            if (!keepPrecip) {
                float shower = 1f, pc = acc[PCONV], pst = Math.max(0f, acc[PMM] - pc);
                if (pc > 1e-3f) {
                    float cover = showerCover(acc[S]);
                    shower = showerMask(x, z, time, acc[NS + W_UM], acc[NS + W_VM], cover);
                    pc *= shower / cover;
                }
                out.precipMmH = pst + pc;
                out.convectiveShare = out.precipMmH > 1e-3f ? Math.min(1f, pc / out.precipMmH) : 0f;
                out.thunder = sat01(acc[S]) * sat01((acc[CAPE] - 150f) / 450f) * shower;
            }
            out.warmNoseKm = acc[WNOSE];
            out.coldLayerKm = acc[CLAYER];
            out.freezingLevelM = acc[FRZ];
            out.rhFree = acc[RHMID];
            out.anvil = sat01(acc[S]) * sat01(acc[I]);
        }

        private View view(int ci, int cj) {
            return views.get(key(Math.floorDiv(ci, TS), Math.floorDiv(cj, TS)));
        }

        /** Tiles held (for tests and the debug screen). */
        public int tileCount() {
            return views.size();
        }

        /** Whether the cells around world metres (x, z) are held (where {@link #sample} answers). */
        public boolean covers(double x, double z) {
            x = toSim(x);
            double u = x / CELL_M - 0.5, v = z / CELL_M - 0.5;
            int gi = (int) Math.floor(u), gj = (int) Math.floor(v);
            return view(gi, gj) != null && view(gi + 1, gj) != null && view(gi, gj + 1) != null
                    && view(gi + 1, gj + 1) != null;
        }

        /** Depth (m) of the boundary layer at world metres (x, z), bilinear over the cells held; NaN where none is. */
        public float blDepth(double x, double z) {
            x = toSim(x);
            double u = x / CELL_M - 0.5, v = z / CELL_M - 0.5;
            int gi = (int) Math.floor(u), gj = (int) Math.floor(v);
            float fx = (float) (u - gi), fz = (float) (v - gj);
            float acc = 0f, wsum = 0f;
            for (int b = 0; b <= 1; b++) {
                for (int a = 0; a <= 1; a++) {
                    View t = view(gi + a, gj + b);
                    if (t == null) continue;
                    float w = (a == 0 ? 1 - fx : fx) * (b == 0 ? 1 - fz : fz);
                    if (w <= 0f) continue;
                    acc += w * t.state[H][Math.floorMod(gj + b, TS) * TS + Math.floorMod(gi + a, TS)];
                    wsum += w;
                }
            }
            return wsum < 0.5f ? Float.NaN : acc / wsum;
        }

        /** See {@link WeatherSim#probe}. */
        public float[] probe(double x, double z) {
            x = toSim(x);
            int gi = (int) Math.floor(x / CELL_M), gj = (int) Math.floor(z / CELL_M);
            View t = view(gi, gj);
            if (t == null) return null;
            int k = Math.floorMod(gj, TS) * TS + Math.floorMod(gi, TS);
            float[] out = new float[NS + 4];
            for (int n = 0; n < NS; n++) out[n] = t.state[n][k];
            out[NS] = t.surf[k];
            out[NS + 1] = t.land[k];
            out[NS + 2] = (float) Math.hypot(t.wu[k], t.wv[k]);
            out[NS + 3] = dewPoint(t.state[Q][k]);
            return out;
        }

        /**
         * The legacy rain (mm/h) at sim metres (x, z) of a cell whose large-scale rain is pLs, under its storm envelope
         * S. A storm rains in showers covering {@link #showerCover} of its area (10-35 %), each living a
         * {@link #SHOWER_LIFE_S} generation (36 model minutes: a convective cell's life, Byers &amp; Braham 1949) and
         * raining through its mature stage ({@link #mature}). Inside
         * the large-scale rain the storms are the systems' embedded convection: their showers gather up to half of that
         * rain into their cores, the cell's mean kept (the systems' water, not more). Outside it they are air-mass
         * storms: their showers rain at {@link #SHOWER_I} times the day's wet-hour intensity (convective cores rain
         * several times harder than the stratiform rain around them), from the boundary layer's own water
         * ({@link WeatherSim#physics}). Before, the whole envelope rained at 0.9 S, about 6 mm/h, as long as it lived (a
         * model day), on top of the systems' rain.
         */
        private double legacyRain(double x, double z, float[] acc, double pLs) {
            float s = sat01(acc[S]);
            float cover = showerCover(s);
            float m = mature(showerMask(x, z, time, acc[NS + 6], acc[NS + 7], cover));
            double w = embedded(pLs), a = 0.5 * sat01(2f * s);
            double emb = pLs * ((1 - a) + a * m / (cover * matureMean(cover)));
            double air = pLs + m * SHOWER_I * WeatherModel.wetIntensity(acc[AT]) * sat01(2f * s);
            return w * emb + (1 - w) * air;
        }

        /** See {@link WeatherSim#sample}. */
        public WeatherModel.Sample sample(double x, double z) {
            x = toSim(x);
            double u = x / CELL_M - 0.5, v = z / CELL_M - 0.5;
            int gi = (int) Math.floor(u), gj = (int) Math.floor(v);
            float fx = (float) (u - gi), fz = (float) (v - gj);
            float[] acc = new float[NS + 8];
            float wsum = 0f;
            for (int b = 0; b <= 1; b++) {
                for (int a = 0; a <= 1; a++) {
                    int ci = gi + a, cj = gj + b;
                    View t = view(ci, cj);
                    if (t == null) continue;
                    float[][] st = t.state;
                    float w = (a == 0 ? 1 - fx : fx) * (b == 0 ? 1 - fz : fz);
                    if (w <= 0f) continue;
                    int k = Math.floorMod(cj, TS) * TS + Math.floorMod(ci, TS);
                    for (int n = 0; n < NS; n++) {
                        float val = st[n][k];
                        if (!Float.isNaN(val)) acc[n] += w * val;
                    }
                    acc[NS] += w * t.tclim[k];
                    acc[NS + 1] += w * t.diur[k];
                    acc[NS + 2] += w * t.wu[k];
                    acc[NS + 3] += w * t.wv[k];
                    acc[NS + 4] += w * t.lens[k];
                    acc[NS + 6] += w * t.winds[W_UM][k];
                    acc[NS + 7] += w * t.winds[W_VM][k];
                    wsum += w;
                }
            }
            if (wsum < 0.5f) return null;
            for (int n = 0; n < acc.length; n++) acc[n] /= wsum;
            float rain = sat01(acc[R]);
            // legacy storms: the envelope (S) as it was, the rain its showers'
            float thunder = sat01(acc[S]) * sat01(Math.max(rain, 0.9f * acc[S]) * 3f);
            if (!physical && acc[S] > 0.02f) {   // the storms' showers
                double p = legacyRain(x, z, acc, 8.0 * rain * rain);
                rain = (float) Math.sqrt(Math.min(8.0, p) / 8.0);
            }
            float shower = 1f;
            if (physical && acc[PCONV] > 1e-3f) {   // the convective rain falls in showers covering part of the cell
                float cover = showerCover(acc[S]);
                shower = showerMask(x, z, time, acc[NS + 6], acc[NS + 7], cover);
                float pst = Math.max(0f, acc[PMM] - acc[PCONV]);
                rain = sat01((float) Math.sqrt((pst + acc[PCONV] * shower / cover) / 8f));
            }
            float cloud = sat01(Math.max(physical ? Math.max(acc[C], 0.9f * shower * sat01(acc[PCONV] * 5f))
                    : Math.max(acc[C], 0.9f * acc[S]), rain));
            // the carried air is the air mass: it changes over hours of play (spells, air off the sea, cold air
            // pouring out), far slower than a game day, so it holds the day's mean, hardly any of the day-night
            // swing, and hardly any of the cooling of a shower passing over. Both come from here and now: the
            // swing from the large-scale weather's sun and cloud, the cooling from the rain falling here.
            float diurnal = physical ? acc[DIURN] : acc[NS + 1];
            // the physical column cools its air by the rain's evaporation itself (no imposed rain cooling)
            float anomaly = acc[AT] - acc[NS] + diurnal - (physical ? 0f : RAIN_COOLING * rain);
            float humidity = Math.max(0.12f, Math.min(0.97f, acc[Q] / qs(acc[AT])));
            // storms' outflow: gusts out ahead of the rain (once: the forcing's wind is stored without the model's)
            float push = 3f * rain + 4f * thunder;
            float wu = acc[NS + 2], wv = acc[NS + 3];
            float ws = (float) Math.hypot(wu, wv);
            if (ws > 1e-3f) {
                wu += push * wu / ws;
                wv += push * wv / ws;
            }
            if (physical) {   // storms: the convective cells' intensity where the column is deep and unstable enough
                thunder = sat01(acc[S]) * sat01((acc[CAPE] - 150f) / 450f) * shower;
            }
            float lens = physical ? sat01(acc[LENS]) : sat01(acc[NS + 4]);
            return new WeatherModel.Sample(rain, thunder, cloud, anomaly, diurnal, humidity, wu, wv, sat01(acc[FORM]),
                    sat01(acc[M]), sat01(acc[I]), lens, sat01(acc[STREETS]), sat01(acc[OPEN]),
                    sat01(acc[WAVES]));
        }
    }

    /** The layer winds copied into the snapshot: F_UBL.. in order (BL, 850, 500, 250 hPa; u, v). */
    static final int W_UBL = 0, W_VBL = 1, W_UG = 2, W_VG = 3, W_UM = 4, W_VM = 5, W_UH = 6, W_VH = 7, W_N = 8;

    /** The state readers see (null before the first step finishes). */
    public Snapshot snapshot() {
        return snapshot;
    }

    /** Copies what readers need of every held tile with a state (worker thread, end of a step). */
    private void publish(double t) {
        Map<Long, Snapshot.View> views = new java.util.HashMap<>(tiles.size() * 2);
        for (Map.Entry<Long, Tile> e : tiles.entrySet()) {
            Tile tile = e.getValue();
            float[][] st = tile.state;   // replaced whole by each step, never written in place
            if (st == null) continue;
            float[][] f = tile.force;
            float[] wu = new float[TS * TS], wv = new float[TS * TS], surf = new float[TS * TS];
            for (int k = 0; k < TS * TS; k++) {
                wu[k] = f[F_WU][k] - f[F_PU][k];
                wv[k] = f[F_WV][k] - f[F_PV][k];
                surf[k] = surfaceTemp(tile, f, k);
            }
            float[][] winds = new float[W_N][];
            for (int n = 0; n < W_N; n++) winds[n] = f[F_UBL + n].clone();
            views.put(e.getKey(), new Snapshot.View(st, tile.tclim.clone(), tile.land.clone(), f[F_TEQ].clone(),
                    f[F_ANOM].clone(), f[F_DIUR].clone(), wu, wv, f[F_LENS].clone(), surf, winds, tile.elev.clone()));
        }
        snapshot = new Snapshot(java.util.Collections.unmodifiableMap(views), t, steps, STAGE4, STAGE3);
    }

    public WeatherSim(WeatherModel model, Ground ground) {
        this.model = model;
        this.ground = ground;
        readStages();
    }

    /** The column physics of the worker thread (weather.stage.4). */
    private final WeatherSimPhysics phys = new WeatherSimPhysics();
    /** Smith-Barstad windows, one per player (weather.stage.5): their centre cells and sources, recomputed every few steps. */
    private static final int ORO_N = 256, ORO_EVERY = 12;
    private SmithBarstad oro;
    private float[] oroH, oroS, oroC;
    /** Nanoseconds spent in the last step's parts: forcing, blocks + orography, advection + physics. */
    public final long[] lastCost = new long[3];

    private static long key(int ti, int tj) {
        int nt = planetTiles();
        if (nt > 0) ti = Math.floorMod(ti + nt / 2, nt) - nt / 2;   // a planet: the tiles repeat round it
        return ((long) ti << 32) ^ (tj & 0xffffffffL);
    }

    /**
     * Tiles round a planet (0 when the world is not one). The sim's x on a planet is the world's, moved into the
     * canonical range and stretched by under 0.1 % so that a whole number of tiles goes round: the air is then the
     * same on both sides of the seam, and a player crossing it lands in weather that is already running.
     */
    static int planetTiles() {
        return com.github.xandergos.terraindiffusionmc.world.WorldPlanet.active()
                ? (int) Math.round(com.github.xandergos.terraindiffusionmc.world.WorldPlanet.periodMetres() / TILE_M) : 0;
    }

    /** World metres x to the sim's x (see {@link #planetTiles}). */
    static double toSim(double x) {
        int nt = planetTiles();
        if (nt == 0) return x;
        double cm = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.periodMetres();
        return com.github.xandergos.terraindiffusionmc.world.WorldPlanet.wrap(x, cm) * (nt * TILE_M / cm);
    }

    /** The sim's x to world metres. */
    static double toWorld(double xs) {
        int nt = planetTiles();
        if (nt == 0) return xs;
        return xs * com.github.xandergos.terraindiffusionmc.world.WorldPlanet.periodMetres() / (nt * TILE_M);
    }

    /** The held tile (ti, tj), or null (worker thread). */
    private Tile tileAt(int ti, int tj) {
        long k = key(ti, tj);
        int mask = table.length - 1;
        for (int i = slot(k) & mask; ; i = (i + 1) & mask) {
            Tile t = table[i];
            if (t == null || tableKeys[i] == k) return t;
        }
    }

    private static int slot(long k) {
        return (int) ((k * 0x9E3779B97F4A7C15L) >>> 40);
    }

    private void fillTable() {
        int n = Integer.highestOneBit(Math.max(8, tiles.size())) * 4;   // at most half full
        table = new Tile[n];
        tableKeys = new long[n];
        for (Map.Entry<Long, Tile> e : tiles.entrySet()) {
            int i = slot(e.getKey()) & (n - 1);
            while (table[i] != null) i = (i + 1) & (n - 1);
            table[i] = e.getValue();
            tableKeys[i] = e.getKey();
        }
    }

    /** Whether a step has finished (before that, {@link #sample} answers null everywhere). */
    public boolean ready() {
        return ready;
    }

    /** Tiles held now (for tests and the debug screen). */
    public int tileCount() {
        return tiles.size();
    }

    // ------------------------------------------------------------------
    // Stepping
    // ------------------------------------------------------------------

    /**
     * Moves the weather on by dt game seconds to game second t, around the players at world
     * metres {x, z}. Runs new ground forward a while first (spin-up), so it is shown developed.
     *
     * @param day phase of the day-night swing ({@link WeatherService#dayPhase})
     * @param doy day of the year ({@link Season#doyContinuous}; NaN for no seasons)
     */
    public synchronized void step(List<double[]> players, double t, float day, double doy, double dt) {
        if (players.isEmpty()) return;
        steps++;
        // the calendar jumped (a /time set, a long sleep): the air takes the new season at once
        boolean jump = !Double.isNaN(doy) && !Double.isNaN(lastDoy) && seasonGap(doy, lastDoy) > 2.0;
        lastDoy = doy;
        long c0 = System.nanoTime();
        List<Tile> fresh = place(players, t, day, doy);
        if (jump) {
            for (Tile tile : tiles.values()) {
                if (fresh.contains(tile)) continue;
                for (int k = 0; k < TS * TS; k++) force(tile, k, t, day, doy);
                tile.state = equilibrium(tile);
            }
        } else {
            refreshForcing(t, day, doy);
        }
        long c1 = System.nanoTime();
        // the smoothed temperature field and its gradient (thermal wind), then the new tiles' winds with it
        blocks();
        if (jump || !fresh.isEmpty()) {
            for (Tile tile : jump ? tiles.values() : fresh) {
                for (int k = 0; k < TS * TS; k++) winds(tile, k);
            }
        }
        boolean spin = !ready || jump || fresh.size() * 4 > tiles.size();
        if (STAGE4 && STAGE5 && (spin || steps % ORO_EVERY == 0)) orography(players);
        else if (!(STAGE4 && STAGE5)) clearOrography();
        long c2 = System.nanoTime();
        if (spin) {
            if (STAGE4) {
                // new ground: run it forward with the weather as it is now, long enough for the air to cross a few
                // hundred kilometres (air off a coast, plumes): 30 steps of 15 game s (18 model hours)
                for (int k = 0; k < 30; k++) advance(15.0, 15.0);
            } else {
                // new ground: run it forward an hour and a half with the weather as it is now, long
                // enough for the air to cross a few hundred kilometres (air off a coast, plumes)
                for (int k = 0; k < 60; k++) advance(80.0, 80.0);
            }
        }
        // sub-steps when the fastest air would cross more cells in one step than the halo holds (fast steering on a
        // planet's westerlies, a jet aloft): the transport stays a true semi-Lagrangian step instead of clamping speed
        int sub = (int) Math.ceil(maxDisplacement(dt) / SUB_LIMIT);
        sub = Math.max(1, Math.min(8, sub));
        for (int s = 0; s < sub; s++) advance(dt / sub, s == sub - 1 ? dt : 0);   // the columns' physics once, at the end
        lastSubsteps = sub;
        long c3 = System.nanoTime();
        lastCost[0] = c1 - c0;
        lastCost[1] = c2 - c1;
        lastCost[2] = c3 - c2;
        publish(t);
        ready = true;
    }

    // ------------------------------------------------------------------
    // WP2 S3: the smoothed temperature field, the layer winds
    // ------------------------------------------------------------------

    /** Block size (cells) of the smoothed temperature field, and the half-baseline (blocks) of its gradient. */
    private static final int BLOCK = 8, GRAD_R = 3;

    /** Each tile's block means of the sea-level air-mass temperature, then their gradients (centred, ±GRAD_R blocks). */
    private void blocks() {
        for (Tile tile : tiles.values()) {
            float[] f = tile.force[F_TLSL];
            for (int b = 0; b < 16; b++) {
                int bi = b & 3, bj = b >> 2;
                double sum = 0;
                for (int j = 0; j < BLOCK; j++) {
                    int row = (bj * BLOCK + j) * TS + bi * BLOCK;
                    for (int i = 0; i < BLOCK; i++) sum += f[row + i];
                }
                tile.blockT[b] = (float) (sum / (BLOCK * BLOCK));
            }
            tile.blocksReady = true;
        }
        double len = BLOCK * CELL_M;
        double sx = 0, sz = 0;
        int nb = 0;
        for (Tile tile : tiles.values()) {
            for (int b = 0; b < 16; b++) {
                int bx = tile.ti * 4 + (b & 3), bz = tile.tj * 4 + (b >> 2);
                tile.blockGX[b] = (float) gradient(bx, bz, 1, 0, len);
                tile.blockGZ[b] = (float) gradient(bx, bz, 0, 1, len);
                sx += tile.blockGX[b];
                sz += tile.blockGZ[b];
                nb++;
            }
        }
        meanGX = nb > 0 ? (float) (sx / nb) : 0f;
        meanGZ = nb > 0 ? (float) (sz / nb) : 0f;
    }

    /**
     * Mean temperature gradient (K/m) over all held blocks: on a planet the GCM's winds hold the large-scale thermal
     * wind, the layer winds add only the departures from this (the sub-GCM-grid structure).
     */
    private float meanGX, meanGZ;

    /** Centred difference of the block temperatures along (dx, dz) blocks, shortening the baseline where blocks are missing. */
    private double gradient(int bx, int bz, int dx, int dz, double len) {
        for (int r = GRAD_R; r >= 1; r--) {
            float a = blockT(bx + dx * r, bz + dz * r), b = blockT(bx - dx * r, bz - dz * r);
            if (!Float.isNaN(a) && !Float.isNaN(b)) return (a - b) / (2 * r * len);
        }
        float c = blockT(bx, bz);
        for (int r = GRAD_R; r >= 1; r--) {
            float a = blockT(bx + dx * r, bz + dz * r);
            if (!Float.isNaN(a) && !Float.isNaN(c)) return (a - c) / (r * len);
            float b = blockT(bx - dx * r, bz - dz * r);
            if (!Float.isNaN(b) && !Float.isNaN(c)) return (c - b) / (r * len);
        }
        return 0;
    }

    private float blockT(int bx, int bz) {
        Tile t = tileAt(Math.floorDiv(bx, 4), Math.floorDiv(bz, 4));
        if (t == null || !t.blocksReady) return Float.NaN;
        return t.blockT[Math.floorMod(bz, 4) * 4 + Math.floorMod(bx, 4)];
    }

    /** Bilinear value of a tile block field (0 mean, 1 gx, 2 gz) at cell (gi, gj); NaN where no block is held. */
    private float blockAt(int gi, int gj, int which) {
        double u = (gi + 0.5) / BLOCK - 0.5, v = (gj + 0.5) / BLOCK - 0.5;
        int bx = (int) Math.floor(u), bz = (int) Math.floor(v);
        double fx = u - bx, fz = v - bz;
        double acc = 0, wsum = 0;
        for (int b = 0; b <= 1; b++) {
            for (int a = 0; a <= 1; a++) {
                int x = bx + a, z = bz + b;
                Tile t = tileAt(Math.floorDiv(x, 4), Math.floorDiv(z, 4));
                if (t == null || !t.blocksReady) continue;
                int idx = Math.floorMod(z, 4) * 4 + Math.floorMod(x, 4);
                float val = which == 0 ? t.blockT[idx] : which == 1 ? t.blockGX[idx] : t.blockGZ[idx];
                double w = (a == 0 ? 1 - fx : fx) * (b == 0 ? 1 - fz : fz);
                acc += w * val;
                wsum += w;
            }
        }
        return wsum < 0.25 ? Float.NaN : (float) (acc / wsum);
    }

    /** Earth's rotation rate (1/s) and the smallest |f| the thermal wind and Ekman balance use (about 12 degrees). */
    static final double OMEGA = 7.2921e-5, F_MIN = 3.0e-5;
    /** Drag coefficients of the boundary-layer slab (closure): rough land (form drag included), sea. */
    static final double CD_LAND = 6e-3, CD_SEA = 2e-3;

    /**
     * WP2 S3: the cell's layer winds. The forcing's 10 m wind (its squall push taken out) is the surface wind; the
     * boundary layer's mean wind follows from it by the neutral logarithmic profile (Monin-Obukhov similarity at
     * neutral stability, z0 by land/sea); the geostrophic wind above the layer from the slab Ekman balance
     * f k × (V_g − V) = −C_D |V| V / h, i.e. V_g = V + (C_D |V| / (f h)) k × V (the surface wind backs from the
     * geostrophic by atan(C_D|V|/(fh)), 5-30 degrees); the middle and high layers add the thermal wind of the smoothed
     * temperature field, V_T = (g Δz / (f T̄)) k × ∇T (Holton 2004 §3.4). The warm-advection ascent of the free layers
     * follows from the thermodynamic equation: w = −κ g/(N² T̄) V̄·∇T. With weather.stage.3 off the legacy column rule
     * (V850 = V10/0.55 veered 30°, 500 and 250 hPa at 2.0 and 3.2 times it) stands in.
     */
    private void winds(Tile tile, int k) {
        float[][] f = tile.force;
        int gi = tile.ti * TS + (k % TS), gj = tile.tj * TS + (k / TS);
        float tls = blockAt(gi, gj, 0);
        f[F_TLS][k] = Float.isNaN(tls) ? f[F_TLSL][k] : tls;
        float gx = blockAt(gi, gj, 1), gz = blockAt(gi, gj, 2);
        if (Float.isNaN(gx) || Float.isNaN(gz)) {
            gx = 0f;
            gz = 0f;
        }
        f[F_TGX][k] = gx;
        f[F_TGZ][k] = gz;
        f[F_ZT][k] = (float) Math.max(8000, Math.min(16500, 11000 + 200 * (f[F_TLS][k] - 12)));
        double u10 = f[F_WU][k] - f[F_PU][k], v10 = f[F_WV][k] - f[F_PV][k];
        float land = tile.land[k];
        if (!STAGE3) {
            double c = Math.cos(LegacyRegionalView.BACKING), sn = Math.sin(LegacyRegionalView.BACKING);
            double u850 = (u10 * c - v10 * sn) / LegacyRegionalView.V10_RATIO, v850 = (u10 * sn + v10 * c) / LegacyRegionalView.V10_RATIO;
            f[F_UBL][k] = (float) (0.8 * u850);
            f[F_VBL][k] = (float) (0.8 * v850);
            f[F_UG][k] = (float) u850;
            f[F_VG][k] = (float) v850;
            f[F_UM][k] = (float) (2.0 * u850);
            f[F_VM][k] = (float) (2.0 * v850);
            f[F_UH][k] = (float) (3.2 * u850);
            f[F_VH][k] = (float) (3.2 * v850);
            f[F_WTA][k] = 0f;
            return;
        }
        double cor = f[F_COR][k];
        double fa = Math.max(F_MIN, Math.abs(cor)), fs = cor < 0 ? -1 : 1;
        float[][] st = tile.state;
        double h = st != null ? Math.max(250, st[H][k]) : 800;
        double z0 = land > 0.5 ? 0.1 : 2e-4;
        double ratio = Math.log(10 / z0) / Math.log(Math.max(50, 0.4 * h) / z0);
        double ub = u10 / ratio, vb = v10 / ratio;
        double sp = Math.hypot(ub, vb);
        double cd = land * CD_LAND + (1 - land) * CD_SEA;
        double rf = Math.min(1.2, cd * sp / (fa * h)) * fs;
        // k × V in (x east, z south) is (v_z, −u)
        double ug = ub + rf * vb, vg = vb - rf * ub;
        f[F_UBL][k] = (float) ub;
        f[F_VBL][k] = (float) vb;
        f[F_UG][k] = (float) ug;
        f[F_VG][k] = (float) vg;
        double tBar = 255.0;
        double cM = Thermo.G * 3200.0 / (fs * fa * tBar), cH = Thermo.G * 7500.0 / (fs * fa * tBar);
        // the free troposphere feels the temperature contrasts of the ground only as far up as their scale allows: a
        // contrast of horizontal scale L reaches about f L / N (the Rossby penetration depth; Hoskins, McIntyre &
        // Robertson 1985), so the ~150 km departures of the smoothed field from its mean over the simulated area are
        // attenuated by exp(-Δz N / (f L)) at each layer (Δz 3.2 and 7.5 km): coasts and mountain climates do not
        // make 40 m/s jets aloft; the area's mean gradient (hundreds of km) acts in full
        double pen = 0.011 / (fa * 150_000.0);
        double aM = Math.exp(-3200.0 * pen), aH = Math.exp(-7500.0 * pen);
        double dgx = gx - meanGX, dgz = gz - meanGZ;
        boolean gcm = !Float.isNaN(f[F_GU5][k]) && !Float.isNaN(f[F_GU2][k]);
        // a planet's GCM holds the large-scale thermal wind in its own 500 and 250 hPa winds: only the departures
        double mgx = gcm ? 0 : meanGX, mgz = gcm ? 0 : meanGZ;
        double gxM = mgx + aM * dgx, gzM = mgz + aM * dgz, gxH = mgx + aH * dgx, gzH = mgz + aH * dgz;
        double um, vm, uh, vh;
        if (gcm) {
            um = f[F_GU5][k] + cM * gzM;
            vm = f[F_GV5][k] - cM * gxM;
            uh = f[F_GU2][k] + cH * gzH;
            vh = f[F_GV2][k] - cH * gxH;
        } else {
            um = ug + cM * gzM;   // k × ∇T in (x east, z south) is (∂T/∂z, −∂T/∂x)
            vm = vg - cM * gxM;
            uh = ug + cH * gzH;
            vh = vg - cH * gxH;
        }
        double bm = gcm ? f[F_GU5][k] : ug, bmv = gcm ? f[F_GV5][k] : vg, bh = gcm ? f[F_GU2][k] : ug, bhv = gcm ? f[F_GV2][k] : vg;
        double lim = 45.0;
        double tm = Math.hypot(um - bm, vm - bmv), th = Math.hypot(uh - bh, vh - bhv);
        if (tm > lim) { um = bm + (um - bm) * lim / tm; vm = bmv + (vm - bmv) * lim / tm; }
        if (th > 2 * lim) { uh = bh + (uh - bh) * 2 * lim / th; vh = bhv + (vh - bhv) * 2 * lim / th; }
        f[F_UM][k] = (float) um;
        f[F_VM][k] = (float) vm;
        f[F_UH][k] = (float) uh;
        f[F_VH][k] = (float) vh;
        // warm advection by the lower-tropospheric mean wind (geostrophic and middle layer) of the free troposphere's
        // gradient (on a planet only its sub-grid departures: the GCM's large-scale ascent comes with its precipitation)
        double adv = 0.5 * (ug + um) * gxM + 0.5 * (vg + vm) * gzM;   // V·∇T (K/s)
        f[F_WTA][k] = (float) (-WeatherSimPhysics.KAPPA_WTA * Thermo.G / (1.2e-4 * tBar) * adv);
    }

    // ------------------------------------------------------------------
    // WP2 S5: orographic condensation (Smith & Barstad 2004)
    // ------------------------------------------------------------------

    private void clearOrography() {
        for (Tile tile : tiles.values()) {
            java.util.Arrays.fill(tile.force[F_ORO], 0f);
            java.util.Arrays.fill(tile.force[F_WORO], 0f);
        }
    }

    /**
     * The Smith-Barstad condensation source over a 768 km window around each player, with the window's mean geostrophic
     * wind, written to the cells nearest that player. C_w and H_w from the window's mean temperature at the ground and the
     * standard lapse rate, then scaled per cell by the saturation vapour density of its own air (cold mountains condense
     * less); the uplift w = S / C_w.
     */
    private void orography(List<double[]> players) {
        if (oro == null) {
            oro = new SmithBarstad(ORO_N, CELL_M);
            oroH = new float[ORO_N * ORO_N];
            oroS = new float[ORO_N * ORO_N];
            oroC = new float[ORO_N * ORO_N];
        }
        int np = players.size();
        int[] ci = new int[np], cj = new int[np];
        for (int p = 0; p < np; p++) {
            ci[p] = (int) Math.floor(toSim(players.get(p)[0]) / CELL_M);
            cj[p] = (int) Math.floor(players.get(p)[1] / CELL_M);
        }
        // which window each tile takes its source from: the nearest player's
        Map<Tile, Integer> owner = new java.util.HashMap<>();
        for (Tile tile : tiles.values()) {
            double cx = tile.ti * TS + TS / 2.0, cz = tile.tj * TS + TS / 2.0;
            int best = 0;
            double bd = Double.MAX_VALUE;
            for (int p = 0; p < np; p++) {
                double dd = Math.hypot(cx - ci[p], cz - cj[p]);
                if (dd < bd) { bd = dd; best = p; }
            }
            owner.put(tile, best);
        }
        int half = ORO_N / 2;
        for (int p = 0; p < np; p++) {
            final int pp = p;
            if (owner.values().stream().noneMatch(o -> o == pp)) continue;
            int oi = ci[p] - half, oj = cj[p] - half;
            double sumH = 0, su = 0, sv = 0, stl = 0, sel = 0;
            int n = 0, nw = 0;
            for (int j = 0; j < ORO_N; j++) {
                for (int i = 0; i < ORO_N; i++) {
                    int gi = oi + i, gj = oj + j;
                    Tile t = tileAt(Math.floorDiv(gi, TS), Math.floorDiv(gj, TS));
                    int idx = j * ORO_N + i;
                    if (t == null) {
                        oroH[idx] = Float.NaN;
                        continue;
                    }
                    int k = Math.floorMod(gj, TS) * TS + Math.floorMod(gi, TS);
                    oroH[idx] = t.elev[k];
                    sumH += t.elev[k];
                    n++;
                    if (((i | j) & 3) == 0 && !t.edge) {
                        su += t.force[F_UG][k];
                        sv += t.force[F_VG][k];
                        stl += t.force[F_TLS][k];
                        sel += t.elev[k];
                        nw++;
                    }
                }
            }
            if (n == 0 || nw == 0) continue;
            float mean = (float) (sumH / n);
            for (int idx = 0; idx < oroH.length; idx++) if (Float.isNaN(oroH[idx])) oroH[idx] = mean;
            double u = su / nw, v = sv / nw;
            double tRef = stl / nw - MoistAdiabat.GAMMA_STD * sel / nw;
            double pRef = Thermo.pressure(sel / nw);
            double cw = Thermo.upliftSensitivity(tRef, pRef, MoistAdiabat.GAMMA_STD);
            double hw = Thermo.vapourScaleHeight(tRef, MoistAdiabat.GAMMA_STD);
            oro.source(oroH, u, v, 0.005, 0.01, cw, hw, oroS, oroC);
            double rhoRef = Thermo.esatW(tRef) / (tRef + Thermo.T0);
            for (Map.Entry<Tile, Integer> e : owner.entrySet()) {
                if (e.getValue() != p) continue;
                Tile t = e.getKey();
                float[][] f = t.force;
                for (int k = 0; k < TS * TS; k++) {
                    int gi = t.ti * TS + (k % TS), gj = t.tj * TS + (k / TS);
                    int i = gi - oi, j = gj - oj;
                    // (a planet's tiles wrap: the window is in unwrapped cells around the player)
                    int nt = planetTiles();
                    if (nt > 0) i = Math.floorMod(gi - oi, nt * TS);
                    if (i < 0 || j < 0 || i >= ORO_N || j >= ORO_N) {
                        f[F_ORO][k] = 0f;
                        f[F_WORO][k] = 0f;
                        continue;
                    }
                    double tc = f[F_TLS][k] - MoistAdiabat.GAMMA_STD * t.elev[k];
                    double scale = Thermo.esatW(tc) / (tc + Thermo.T0) / rhoRef;
                    double src = oroS[j * ORO_N + i] * scale;
                    f[F_ORO][k] = (float) src;
                    f[F_WORO][k] = (float) (oroC[j * ORO_N + i] / Math.max(1e-6, cw));
                }
            }
        }
    }

    /** Days between two days of the year, the short way round. */
    private static double seasonGap(double a, double b) {
        double d = Math.abs(a - b) % Season.DAYS_PER_YEAR;
        return Math.min(d, Season.DAYS_PER_YEAR - d);
    }

    /** Makes the tiles the players need, marks the ring at the edge, and drops the rest. */
    private List<Tile> place(List<double[]> players, double t, float day, double doy) {
        List<Tile> fresh = new ArrayList<>();
        Map<Long, Boolean> want = new java.util.HashMap<>();
        double reach = RADIUS_M + EDGE_M;
        for (double[] pw : players) {
            double[] p = {toSim(pw[0]), pw[1]};
            int ti0 = (int) Math.floor((p[0] - reach) / TILE_M), ti1 = (int) Math.floor((p[0] + reach) / TILE_M);
            int tj0 = (int) Math.floor((p[1] - reach) / TILE_M), tj1 = (int) Math.floor((p[1] + reach) / TILE_M);
            for (int ti = ti0; ti <= ti1; ti++) {
                for (int tj = tj0; tj <= tj1; tj++) {
                    double x0 = ti * TILE_M, z0 = tj * TILE_M;
                    double dx = Math.max(0, Math.max(x0 - p[0], p[0] - x0 - TILE_M));
                    double dz = Math.max(0, Math.max(z0 - p[1], p[1] - z0 - TILE_M));
                    double d = Math.hypot(dx, dz);
                    if (d > reach) continue;
                    long k = key(ti, tj);
                    boolean active = d <= RADIUS_M;
                    want.merge(k, active, Boolean::logicalOr);
                }
            }
        }
        for (Map.Entry<Long, Boolean> e : want.entrySet()) {
            long k = e.getKey();
            Tile tile = tiles.get(k);
            if (tile == null) {
                tile = new Tile((int) (k >> 32), (int) k);
                tile.edge = !e.getValue();
                initGround(tile);
                tiles.put(k, tile);
                fresh.add(tile);
            }
            tile.edge = !e.getValue();
            tile.seen = steps;
        }
        tiles.values().removeIf(tile -> steps - tile.seen > KEEP_STEPS);
        fillTable();
        // the ground upwind of the cells beside new tiles has changed: their mean slope factor is worked out again
        for (Tile tile : fresh) {
            for (int a = -1; a <= 1; a++) {
                for (int b = -1; b <= 1; b++) {
                    Tile n = tileAt(tile.ti + a, tile.tj + b);
                    if (n != null && n != tile && !fresh.contains(n)) java.util.Arrays.fill(n.oroStale, true);
                }
            }
        }
        // the new tiles' weather: their ground first (orography needs the neighbours'), then the air
        for (Tile tile : fresh) {
            for (int k = 0; k < TS * TS; k++) force(tile, k, t, day, doy);
            tile.state = equilibrium(tile);
        }
        return fresh;
    }

    private void initGround(Tile tile) {
        int n = 0;
        for (int k = 0; k < TS * TS; k++) {
            readGround(tile, k);
            if (!tile.known[k]) n++;
        }
        tile.unknown = n;
    }

    private void readGround(Tile tile, int k) {
        double x = toWorld((tile.ti * TS + (k % TS) + 0.5) * CELL_M), z = (tile.tj * TS + (k / TS) + 0.5) * CELL_M;
        float e = ground.elevation(x, z), tc = ground.temperature(x, z), pr = ground.precipitation(x, z);
        tile.tstd[k] = ground.temperatureStd(x, z);   // NaN stays NaN: Seasons has its fallbacks
        tile.pcv[k] = ground.precipitationCv(x, z);
        tile.known[k] = !Float.isNaN(e);
        if (!tile.known[k]) {
            // unknown ground: middling land, a middling climate
            tile.elev[k] = 100f;
            tile.land[k] = 1f;
            tile.tclim[k] = Float.isNaN(tc) ? 10f : tc;
            tile.precip[k] = Float.isNaN(pr) ? 700f : pr;
            return;
        }
        // the share of land around the cell: the coast lies between the climate's 8 km cells
        float land = 0f;
        for (int a = -1; a <= 1; a += 2) {
            for (int b = -1; b <= 1; b += 2) {
                float n = ground.elevation(x + a * 0.5 * CELL_M, z + b * 0.5 * CELL_M);
                land += (Float.isNaN(n) ? e : n) > 0f ? 0.25f : 0f;
            }
        }
        tile.elev[k] = Math.max(0f, e);
        tile.land[k] = land;
        tile.tclim[k] = Float.isNaN(tc) ? 10f : tc;
        tile.precip[k] = Float.isNaN(pr) ? 700f : pr;
    }

    /** Refreshes the large-scale weather of an eighth of the cells (each every eight steps). */
    private void refreshForcing(double t, float day, double doy) {
        int phase = (int) (steps & 7);
        boolean reground = steps % 24 == 0;
        for (Tile tile : tiles.values()) {
            if (reground && tile.unknown > 0) {
                boolean exact = com.github.xandergos.terraindiffusionmc.world.ExactPlaces.on();
                for (int k = 0; k < TS * TS; k++) {
                    if (tile.known[k]) continue;
                    float was = tile.tclim[k];
                    readGround(tile, k);
                    // a 1:1 world: the air made over the stand-in ground becomes the air of this height, else a mountain starts in lowland air
                    if (exact && tile.known[k] && tile.state != null) {
                        float at = tile.state[AT][k], now = at + tile.tclim[k] - was;
                        tile.state[Q][k] *= qs(now) / qs(at);
                        tile.state[AT][k] = now;
                    }
                }
                int n = 0;
                for (boolean b : tile.known) if (!b) n++;
                tile.unknown = n;
            }
            for (int k = 0; k < TS * TS; k++) {
                if ((((k % TS) + 3 * (k / TS)) & 7) == phase) force(tile, k, t, day, doy);
            }
        }
    }

    /** Distances (m) upwind at which the highest ground is looked for. */
    private static final double[] UPWIND_M = {6000, 12000, 21000, 33000};

    /** The large-scale weather over one cell, with the ground's slope and upwind ridge from the grid. */
    private void force(Tile tile, int k, double t, float day, double doy) {
        int gi = tile.ti * TS + (k % TS), gj = tile.tj * TS + (k / TS);
        double x = (gi + 0.5) * CELL_M, z = (gj + 0.5) * CELL_M;
        float[][] f = tile.force;
        // the wind's direction: from the last forcing, or the steering wind for a new cell
        double au = f[F_AU][k], av = f[F_AV][k];
        if (au == 0 && av == 0) {
            double[] s = model.steering(t, toWorld(x), z);
            au = s[0];
            av = s[1];
        }
        double sp = Math.hypot(au, av);
        double ux = au / Math.max(1e-6, sp), uz = av / Math.max(1e-6, sp);
        float h = tile.elev[k];
        float ahead = elevationAt(x + ux * CELL_M, z + uz * CELL_M, h);
        float behind = elevationAt(x - ux * CELL_M, z - uz * CELL_M, h);
        float lift = (ahead - behind) / (float) (2 * CELL_M);
        float ridge = h;
        for (double d : UPWIND_M) {
            ridge = Math.max(ridge, elevationAt(x - ux * d, z - uz * d, h));
        }
        if (tile.oroStale[k] || Float.isNaN(tile.oroMean[k])) {
            tile.oroMean[k] = oroMean(x, z, h);
            tile.oroStale[k] = false;
        }
        float gain = STAGE4 ? (float) RainCalibration.fracGain(tile.precip[k], tile.land[k], h) : 1f;
        WeatherModel.Forcing fc = model.forcing(toWorld(x), z, t, tile.precip[k], tile.tclim[k], h, lift, ridge, day,
                tile.tstd[k], tile.pcv[k], doy, gain);
        WeatherModel.Sample s = fc.sample();
        WeatherModel.LargeScale ls = fc.ls();
        f[F_LSR][k] = ls.rate();
        f[F_OCC][k] = ls.occ();
        f[F_FT][k] = ls.target();
        f[F_PM][k] = ls.mean();
        f[F_PDAY][k] = ls.day();
        f[F_RHB][k] = ls.rhLow();
        f[F_RH2][k] = ls.rhMid();
        f[F_RH3][k] = ls.rhHigh();
        f[F_GU5][k] = ls.u500();
        f[F_GV5][k] = ls.v500();
        f[F_GU2][k] = ls.u250();
        f[F_GV2][k] = ls.v250();
        f[F_TEQ][k] = tile.tclim[k] + s.tempAnomaly();
        f[F_HUM][k] = s.humidity();
        f[F_SYN][k] = fc.synoptic();
        f[F_FAIR][k] = fc.fairCu();
        f[F_RAIN][k] = s.rain();
        f[F_THUN][k] = s.thunder();
        f[F_MID][k] = s.mid();
        f[F_HIGH][k] = s.high();
        f[F_LENS][k] = s.lens();
        // the air moves with the systems (the steering wind) and turns only partly with the local
        // circulation: clouds keep pace with the weather that makes them
        double[] steer = model.steering(t, toWorld(x), z);
        f[F_AU][k] = (float) (steer[0] + 0.35 * (fc.advU() - steer[0]));
        f[F_AV][k] = (float) (steer[1] + 0.35 * (fc.advV() - steer[1]));
        f[F_WU][k] = s.windU();
        f[F_WV][k] = s.windV();
        // the model's squall push in that wind: readers take it out, sample() adds the sim's own once
        float modelPush = 3f * s.rain() + 4f * s.thunder();
        double ss = Math.hypot(steer[0], steer[1]);
        f[F_PU][k] = (float) (modelPush * steer[0] / Math.max(1e-6, ss));
        f[F_PV][k] = (float) (modelPush * steer[1] / Math.max(1e-6, ss));
        f[F_HEAT][k] = fc.heating();
        f[F_ANOM][k] = s.tempAnomaly();
        f[F_DIUR][k] = s.diurnal();
        f[F_FORM][k] = s.form();
        f[F_LIFT][k] = lift;
        f[F_RIDGE][k] = ridge;
        f[F_SEAS][k] = fc.season();
        f[F_SSEA][k] = fc.seaSeason();
        // WP2 S3: the air mass at sea level (the day's mean, without the imposed rain cooling), the Coriolis parameter,
        // the legacy cloud (whose damping of the day-night swing the physical column replaces), then the layer winds
        f[F_TLSL][k] = f[F_TEQ][k] - s.diurnal() + RAIN_COOLING * s.rain() + (float) (MoistAdiabat.GAMMA_STD * h);
        double lat = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.latitudeAtMetres(z);
        f[F_COR][k] = (float) (Double.isNaN(lat) ? 1.0e-4 : 2 * OMEGA * Math.sin(Math.toRadians(lat)));
        f[F_CLEG][k] = s.cloud();
        winds(tile, k);
    }

    /**
     * The legacy rain's factor on the rain amount from the slope and the lee for the air's direction (ux, uz): the
     * square of the rain level's factor (1 + 0.6 up)(1 − 0.6 lee), up from the slope along the wind and lee from the
     * highest ground upwind ({@link #physics}).
     */
    static float oroFactor(float lift, float ridge, float elev) {
        float up = sat01(lift * 30f);
        float lee = Math.max(0f, Math.min(0.7f, (ridge - elev - 300f) / 1500f)) + 0.5f * sat01(-lift * 30f);
        float o = (1f + 0.6f * up) * (1f - 0.6f * Math.min(1f, lee));
        return o * o;
    }

    /** Directions of the steering wind for the climatological mean of the slope factor, and their weights. */
    private static final int OR_DIRS = 16;
    private static final float[] OR_W = new float[OR_DIRS];

    static {
        // the steering wind's directions (WeatherModel.steer): within 1.2 rad of eastward, in 15 % of the epochs turned
        // by π(0.5 + U) (blocking); the binned density, worked out once from a fixed sequence
        java.util.Random r = new java.util.Random(0x5EEDL);
        int n = 200_000;
        for (int i = 0; i < n; i++) {
            double a = (r.nextDouble() - 0.5) * 2.4;
            if (r.nextDouble() < 0.15) a += Math.PI * (0.5 + r.nextDouble());
            int b = (int) Math.floorMod(Math.round(a / (2 * Math.PI) * OR_DIRS), (long) OR_DIRS);
            OR_W[b] += 1f / n;
        }
    }

    /**
     * Climatological mean, over the steering wind's directions, of the slope-and-lee factor on the rain amount at the
     * cell centred at sim metres (x, z) of ground height h. The climate's precipitation map already holds the long-run
     * orographic pattern (wet windward slopes, dry lees): today's wind only moves rain within it, so the factor is
     * divided by its mean (before, it multiplied the climate's rain a second time: up to 2.6 times on windward slopes).
     * On a planet the trades and polar easterlies blow the other way (WeatherModel.steering).
     */
    private float oroMean(double x, double z, float h) {
        double lat = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.latitudeAtMetres(z);
        double ww = Double.isNaN(lat) ? 1.0 : WeatherModel.westerlyWeight(lat);
        float gx = (elevationAt(x + CELL_M, z, h) - elevationAt(x - CELL_M, z, h)) / (float) (2 * CELL_M);
        float gz = (elevationAt(x, z + CELL_M, h) - elevationAt(x, z - CELL_M, h)) / (float) (2 * CELL_M);
        double sum = 0, wsum = 0;
        for (int d = 0; d < OR_DIRS; d++) {
            double a = 2 * Math.PI * d / OR_DIRS;
            double w = ww * OR_W[d] + (1 - ww) * OR_W[Math.floorMod(OR_DIRS / 2 - d, OR_DIRS)];   // mirrored east-west
            if (w <= 0) continue;
            double ux = Math.cos(a), uz = Math.sin(a);
            float ridge = h;
            for (double dd : UPWIND_M) {
                ridge = Math.max(ridge, elevationAt(x - ux * dd, z - uz * dd, h));
            }
            sum += w * oroFactor((float) (ux * gx + uz * gz), ridge, h);
            wsum += w;
        }
        return (float) Math.max(0.05, sum / Math.max(1e-9, wsum));
    }

    /** Ground elevation (m) at world metres from the tiles held, else {@code fallback}. */
    private float elevationAt(double x, double z, float fallback) {
        int gi = (int) Math.floor(x / CELL_M - 0.5), gj = (int) Math.floor(z / CELL_M - 0.5);
        float fx = (float) (x / CELL_M - 0.5 - gi), fz = (float) (z / CELL_M - 0.5 - gj);
        int i = Math.floorMod(gi, TS), j = Math.floorMod(gj, TS);
        float a, b, c, d;
        if (i < TS - 1 && j < TS - 1) {   // all four in one tile
            Tile t = tileAt(Math.floorDiv(gi, TS), Math.floorDiv(gj, TS));
            int k = j * TS + i;
            a = t == null ? fallback : t.elev[k];
            b = t == null ? fallback : t.elev[k + 1];
            c = t == null ? fallback : t.elev[k + TS];
            d = t == null ? fallback : t.elev[k + TS + 1];
        } else {
            a = cellElev(gi, gj, fallback);
            b = cellElev(gi + 1, gj, fallback);
            c = cellElev(gi, gj + 1, fallback);
            d = cellElev(gi + 1, gj + 1, fallback);
        }
        return (a + (b - a) * fx) * (1 - fz) + (c + (d - c) * fx) * fz;
    }

    private float cellElev(int gi, int gj, float fallback) {
        Tile t = tileAt(Math.floorDiv(gi, TS), Math.floorDiv(gj, TS));
        return t == null ? fallback : t.elev[Math.floorMod(gj, TS) * TS + Math.floorMod(gi, TS)];
    }

    /** One step of dt game seconds: carry every field from upwind, then let the ground and the sky act. */
    /** Displacement (cells) per step up to which one transport step is taken (below the halo's HALO − 1.6). */
    private static final double SUB_LIMIT = HALO - 2.0;
    /** Transport sub-steps of the last step (1 unless the air was faster than {@link #SUB_LIMIT} cells per step). */
    public int lastSubsteps = 1;

    /** The largest displacement (cells) of any carried field over dt game seconds in the held interior tiles. */
    private double maxDisplacement(double dt) {
        double m = 0;
        boolean physical = STAGE4;
        double sc = (physical ? WeatherSimPhysics.TAU : 1.0) * dt / CELL_M;
        for (Tile tile : tiles.values()) {
            if (tile.edge) continue;
            float[][] f = tile.force;
            for (int k = 0; k < TS * TS; k++) {
                double v;
                if (physical) {
                    v = Math.max(Math.max(Math.abs(f[F_UBL][k]), Math.abs(f[F_VBL][k])),
                            Math.max(Math.max(Math.abs(f[F_UM][k]), Math.abs(f[F_VM][k])),
                                    Math.max(Math.abs(f[F_UH][k]), Math.abs(f[F_VH][k]))));
                } else {
                    // the legacy middle and high layers move 1.3 and 1.7 times as fast, or (stage 3) as the layer
                    // winds are to the boundary layer's, at most 3 times ({@link #turn})
                    double ratio = 1.7;
                    if (STAGE3) {
                        double b = Math.hypot(f[F_UBL][k], f[F_VBL][k]);
                        ratio = b < 0.5 ? 1 : Math.min(3, Math.max(Math.hypot(f[F_UM][k], f[F_VM][k]),
                                Math.hypot(f[F_UH][k], f[F_VH][k])) / b);
                        ratio = Math.max(1, ratio);
                    }
                    v = ratio * Math.max(Math.abs(f[F_AU][k]), Math.abs(f[F_AV][k]));
                }
                if (v > m) m = v;
            }
        }
        return m * sc;
    }

    /**
     * One transport step of dt game seconds, then (dtPhys &gt; 0) the columns' physics over dtPhys (the whole step's when
     * the transport is sub-stepped; the ring's tiles are stepped only then).
     */
    private void advance(double dt, double dtPhys) {
        Map<Tile, float[][]> next = new java.util.HashMap<>();
        float[] st = new float[NS];
        float[][] pad = new float[NP][P * P];
        boolean physical = STAGE4;
        phys.convection = STAGE6;
        for (Tile tile : tiles.values()) {
            if (tile.edge) {
                if (dtPhys <= 0) continue;
                if (!physical) {
                    next.put(tile, equilibrium(tile));
                } else if (tile.state == null || tile.state.length != NS
                        || ((steps + tile.ti * 3L + tile.tj) & 7) == 0) {
                    // the ring's air: the large-scale air mass, its columns stepped in place every eighth step
                    next.put(tile, tile.state == null || tile.state.length != NS ? equilibrium(tile) : edgeStep(tile, 8 * dtPhys));
                }
                continue;
            }
            // (in a 1:1 world somebody stands on the mountains: without this the air on a summit 5,800 m high was as warm as the lowland it came from)
            boolean level = !physical && com.github.xandergos.terraindiffusionmc.world.ExactPlaces.on();
            gather(tile, pad, physical || level);
            if (level) moisture(pad);
            float[][] out = new float[NS][TS * TS];
            float[][] f = tile.force;
            double lim = HALO - 1.6;
            for (int j = 0; j < TS; j++) {
                for (int i = 0; i < TS; i++) {
                    int k = j * TS + i;
                    if (physical) {
                        // each layer carried by its own wind, at the model's speed (τ = 72 t)
                        double sc = WeatherSimPhysics.TAU * dt / CELL_M;
                        carry(pad, st, i, j, f[F_UBL][k] * sc, f[F_VBL][k] * sc, lim, AT, H, Q);
                        st[AT] -= (float) (MoistAdiabat.GAMMA_STD * tile.elev[k]);
                        carry(pad, st, i, j, 0.5 * (f[F_UG][k] + f[F_UM][k]) * sc, 0.5 * (f[F_VG][k] + f[F_VM][k]) * sc, lim, S);
                        carry(pad, st, i, j, f[F_UM][k] * sc, f[F_VM][k] * sc, lim, QT2, QI2);
                        carry(pad, st, i, j, f[F_UH][k] * sc, f[F_VH][k] * sc, lim, QV3, QI3);
                        // the covers are diagnosed again by the column; its own last ones damp the day's swing
                        float[][] old = tile.state;
                        st[C] = old[C][k];
                        st[M] = old[M][k];
                        st[I] = old[I][k];
                        if (dtPhys > 0) phys.step(f, k, tile.land[k], tile.elev[k], tile.tclim[k], tile.precip[k], st, dtPhys);
                    } else {
                        double scale = dt / CELL_M;
                        double dx = Math.max(-lim, Math.min(lim, f[F_AU][k] * scale));
                        double dz = Math.max(-lim, Math.min(lim, f[F_AV][k] * scale));
                        double px = HALO + i - dx, pz = HALO + j - dz;
                        at(px, pz);
                        for (int v = AT; v <= S; v++) st[v] = cubic(pad[v]);
                        if (level) {
                            float sea = st[AT];
                            st[AT] -= (float) (MoistAdiabat.GAMMA_STD * tile.elev[k]);
                            st[Q] *= qs(st[AT]) / qs(sea);
                        }
                        double mx, mz, hx, hz;
                        if (STAGE3) {
                            // the middle and high cloud with their own winds: the low cloud's displacement turned and
                            // stretched as the layer wind is against the boundary layer's (thermal wind)
                            turn(dx, dz, f[F_UM][k], f[F_VM][k], f[F_UBL][k], f[F_VBL][k]);
                            mx = turnX;
                            mz = turnZ;
                            turn(dx, dz, f[F_UH][k], f[F_VH][k], f[F_UBL][k], f[F_VBL][k]);
                            hx = turnX;
                            hz = turnZ;
                        } else {
                            // the middle and high cloud ride the faster winds aloft
                            mx = dx * 1.3; mz = dz * 1.3; hx = dx * 1.7; hz = dz * 1.7;
                        }
                        mx = Math.max(-lim, Math.min(lim, mx)); mz = Math.max(-lim, Math.min(lim, mz));
                        hx = Math.max(-lim, Math.min(lim, hx)); hz = Math.max(-lim, Math.min(lim, hz));
                        at(HALO + i - mx, HALO + j - mz);
                        st[M] = cubic(pad[M]);
                        at(HALO + i - hx, HALO + j - hz);
                        st[I] = cubic(pad[I]);
                        if (dtPhys > 0) physics(tile, k, st, dtPhys);
                    }
                    if (dtPhys <= 0) {   // a transport-only sub-step: the diagnosed fields stay the cell's own
                        float[][] old = tile.state;
                        for (int v = NP; v < NS; v++) st[v] = old[v][k];
                    }
                    for (int v = 0; v < NS; v++) out[v][k] = st[v];
                }
            }
            next.put(tile, out);
        }
        for (Map.Entry<Tile, float[][]> e : next.entrySet()) e.getKey().state = e.getValue();
    }

    /** Fields {@code vs} of the padded tile taken from (dx, dz) cells upwind of cell (i, j) (clamped to lim). */
    private void carry(float[][] pad, float[] st, int i, int j, double dx, double dz, double lim, int... vs) {
        dx = Math.max(-lim, Math.min(lim, dx));
        dz = Math.max(-lim, Math.min(lim, dz));
        at(HALO + i - dx, HALO + j - dz);
        for (int v : vs) st[v] = cubic(pad[v]);
    }

    private double turnX, turnZ;

    /**
     * Displacement (dx, dz) multiplied by the complex ratio of wind (u, v) to (ub, vb), the ratio's size at most 3, into
     * {@link #turnX} and {@link #turnZ}.
     */
    private void turn(double dx, double dz, double u, double v, double ub, double vb) {
        double b2 = ub * ub + vb * vb;
        if (b2 < 0.25) {
            turnX = dx;
            turnZ = dz;
            return;
        }
        double re = (u * ub + v * vb) / b2, im = (v * ub - u * vb) / b2;
        if (re * re + im * im > 8.99) {   // near or past 3: its exact size
            double mag = Math.hypot(re, im);
            if (mag > 3) { re *= 3 / mag; im *= 3 / mag; }
        }
        turnX = dx * re - dz * im;
        turnZ = dx * im + dz * re;
    }

    /** The physical column of a ring tile stepped in place over dt game seconds (no transport). */
    private float[][] edgeStep(Tile tile, double dt) {
        float[][] prev = tile.state;
        float[][] out = new float[NS][TS * TS];
        float[] st = new float[NS];
        for (int k = 0; k < TS * TS; k++) {
            for (int v = 0; v < NS; v++) st[v] = prev[v][k];
            phys.step(tile.force, k, tile.land[k], tile.elev[k], tile.tclim[k], tile.precip[k], st, dt);
            for (int v = 0; v < NS; v++) out[v][k] = st[v];
        }
        return out;
    }

    /** The legacy air's vapour is carried as the relative humidity it has: reduced to sea level with the air's temperature, and restored with it at its new ground. */
    private void moisture(float[][] pad) {
        for (int o = 0; o < pad[Q].length; o++) pad[Q][o] *= qs(pad[AT][o]) / qs(pad[AT][o] - (float) (MoistAdiabat.GAMMA_STD * padHeight[o]));
    }

    /** The height of the ground (m) that each cell of the padded fields was reduced from ({@link #gather}). */
    private final float[] padHeight = new float[P * P];

    /** The carried fields of a tile and a ring of its neighbours' cells around it. */
    private void gather(Tile tile, float[][] pad, boolean reduce) {
        Tile[] around = new Tile[9];
        for (int b = -1; b <= 1; b++) {
            for (int a = -1; a <= 1; a++) around[(b + 1) * 3 + a + 1] = tileAt(tile.ti + a, tile.tj + b);
        }
        float[][] own = tile.state;
        for (int pj = 0; pj < P; pj++) {
            int cj = pj - HALO;
            int tb = cj < 0 ? -1 : (cj >= TS ? 1 : 0);
            for (int pi = 0; pi < P; pi++) {
                int ci = pi - HALO;
                int ta = ci < 0 ? -1 : (ci >= TS ? 1 : 0);
                Tile n = around[(tb + 1) * 3 + ta + 1];
                float[][] src;
                int k;
                if (n != null && n.state != null) {
                    src = n.state;
                    k = Math.floorMod(cj, TS) * TS + Math.floorMod(ci, TS);
                } else {
                    // nothing beyond: the edge cell's own value
                    src = own;
                    k = Math.max(0, Math.min(TS - 1, cj)) * TS + Math.max(0, Math.min(TS - 1, ci));
                }
                int o = pj * P + pi;
                for (int v = 0; v < NP; v++) pad[v][o] = src[v][k];
                // physical sim: the air's temperature is carried reduced to sea level (air flowing up a slope cools,
                // down one warms, by the standard lapse rate: closure, the climate's own), restored at its new ground
                if (reduce) pad[AT][o] += (float) (MoistAdiabat.GAMMA_STD * (padHeight[o] = src == own ? tile.elev[k] : n.elev[k]));
            }
        }
    }

    /** Where {@link #cubic} reads: the cell and the Catmull-Rom weights ({@link #at}). */
    private int atI, atJ;
    private final double[] wx = new double[4], wz = new double[4];

    /** Makes {@link #cubic} read at (x, z) of the padded fields. */
    private void at(double x, double z) {
        atI = (int) Math.floor(x);
        atJ = (int) Math.floor(z);
        weights(x - atI, wx);
        weights(z - atJ, wz);
    }

    /** Catmull-Rom in a padded field at the place set by {@link #at}, clamped to the four nearest values (no new extremes). */
    private float cubic(float[] a) {
        int i = atI, j = atJ;
        double x0 = wx[0], x1 = wx[1], x2 = wx[2], x3 = wx[3], sum = 0;
        for (int b = 0; b < 4; b++) {
            int o = (j - 1 + b) * P + i - 1;
            sum += wz[b] * (0.0 + x0 * a[o] + x1 * a[o + 1] + x2 * a[o + 2] + x3 * a[o + 3]);
        }
        float n0 = a[j * P + i], n1 = a[j * P + i + 1], n2 = a[(j + 1) * P + i], n3 = a[(j + 1) * P + i + 1];
        float lo = Math.min(Math.min(n0, n1), Math.min(n2, n3)), hi = Math.max(Math.max(n0, n1), Math.max(n2, n3));
        return (float) Math.max(lo, Math.min(hi, sum));
    }

    private static void weights(double t, double[] w) {
        double t2 = t * t, t3 = t2 * t;
        w[0] = 0.5 * (-t3 + 2 * t2 - t);
        w[1] = 0.5 * (3 * t3 - 5 * t2 + 2);
        w[2] = 0.5 * (-3 * t3 + 4 * t2 + t);
        w[3] = 0.5 * (t3 - t2);
    }

    // ------------------------------------------------------------------
    // Physics
    // ------------------------------------------------------------------

    /** Saturation specific humidity (g/kg) at a temperature (degC), near the ground. */
    static float qs(float t) {
        double es = 6.112 * Math.exp(17.62 * t / (243.12 + t));
        return (float) (622.0 * es / (950.0 - es));
    }

    /** Dew point (degC) of air holding q g/kg near the ground. */
    static float dewPoint(float q) {
        double es = Math.max(1e-3, q * 950.0 / (622.0 + q));
        double g = Math.log(es / 6.112);
        return (float) (243.12 * g / (17.62 - g));
    }

    private static float sat01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    // ------------------------------------------------------------------
    // Sub-grid convective showers (physical sim): where in its 3 km cell the cell's convective rain falls
    // ------------------------------------------------------------------

    /** In-shower rate of the legacy storms against the day's mean wet-hour rate ({@link WeatherModel#wetIntensity}). */
    static final double SHOWER_I = 4.0;

    /**
     * Rain of a legacy storm's shower, 0..1, from its {@link #showerMask}: only the mature stage rains. A convective
     * cell rains through its mature stage, about the middle third to half of its life (Byers &amp; Braham 1949:
     * cumulus 10-15 min, mature 15-30 min, dissipating ~30 min), so a shower rains where its generation is more than
     * half faded in: the area raining at a time is about the showers' cover, not the two crossfading generations'
     * union (about 2.5 times the cover).
     */
    static float mature(float mask) {
        return Math.max(0f, 2f * mask - 1f);
    }

    /** Mean of {@link #mature} over the area against the cover (measured on the shower lattice: 0.47-0.65). */
    static float matureMean(float cover) {
        return 0.41f + 0.7f * cover;
    }

    /** Spacing (m) of the shower lattice, life (game s) of one generation of showers. */
    private static final double SHOWER_M = 7000.0, SHOWER_LIFE_S = 30.0;

    /**
     * Area fraction of a cell's convective rain under showers (closure: updraft-downdraft cores cover ~10 % of the area
     * of shallow convection and up to ~35 % of an organised storm's; Yanai et al. 1973, Houze 1993 order of magnitude).
     */
    static float showerCover(float cells) {
        return 0.1f + 0.25f * sat01(cells);
    }

    /**
     * Whether (0..1) the point lies under one of the showers that cover the fraction {@code cover} of the area: a
     * sub-grid shape only (the cell's convective rain is the physics', the noise places it). Two crossfading generations
     * of value noise, each carried by the cloud-layer wind (u, v; m/s) for its life, so showers drift and are reborn.
     */
    static float showerMask(double x, double z, double t, float u, float v, float cover) {
        double gen = t / SHOWER_LIFE_S;
        long g0 = (long) Math.floor(gen);
        double ph = gen - g0;
        float m0 = showerGen(x, z, t, u, v, cover, g0, ph);
        float m1 = showerGen(x, z, t, u, v, cover, g0 - 1, ph + 1);
        // each generation fades in over its first half life and out over its second
        double w0 = Math.sin(Math.PI * ph * 0.5), w1 = Math.cos(Math.PI * ph * 0.5);
        return (float) (w0 * w0 * m0 + w1 * w1 * m1);
    }

    private static float showerGen(double x, double z, double t, float u, float v, float cover, long g, double age) {
        double d = age * SHOWER_LIFE_S * WeatherSimPhysics.TAU;   // model seconds this generation has drifted
        double px = (x - u * d) / SHOWER_M, pz = (z - v * d) / SHOWER_M;
        long ix = (long) Math.floor(px), iz = (long) Math.floor(pz);
        double fx = px - ix, fz = pz - iz;
        double sx = fx * fx * (3 - 2 * fx), sz = fz * fz * (3 - 2 * fz);
        double n = lerp(lerp(hash01(ix, iz, g), hash01(ix + 1, iz, g), sx), lerp(hash01(ix, iz + 1, g),
                hash01(ix + 1, iz + 1, g), sx), sz);
        // the bilinear-smoothstep value noise is roughly triangular about 0.5: threshold at its (1 - cover) quantile
        double thr = cover < 0.5 ? 1 - Math.sqrt(cover / 2) * 0.9 : Math.sqrt((1 - cover) / 2) * 0.9 + 0.05;
        double e = (n - thr) / 0.06;
        return (float) (e <= -1 ? 0 : e >= 1 ? 1 : 0.5 * (1 + e));
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    private static double hash01(long x, long z, long g) {
        long h = x * 0x9E3779B97F4A7C15L ^ z * 0xC2B2AE3D27D4EB4FL ^ g * 0x165667B19E3779F9L;
        h ^= h >>> 31;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 29;
        return (h >>> 11) * 0x1.0p-53;
    }

    /**
     * Temperature of the surface under the air: the land's (the sun's heating in it) or the sea's. The sea follows
     * its own season (smaller and later, {@link SeaSurface}) and 30% of the spells.
     */
    private static float surfaceTemp(Tile tile, float[][] f, int k) {
        float land = tile.land[k];
        float sea = tile.tclim[k] + f[F_SSEA][k] + 0.3f * (f[F_ANOM][k] - f[F_DIUR][k] - f[F_SEAS][k]);
        return land * f[F_TEQ][k] + (1f - land) * sea;
    }

    /** The state a cell's air would settle at under its large-scale weather (new and edge cells). */
    private float[][] equilibrium(Tile tile) {
        if (STAGE4) return equilibriumPhysical(tile);
        return equilibriumLegacy(tile);
    }

    /**
     * The physical column's starting state under its large-scale weather: the air mass (the sea's where it is sea), the
     * large-scale humidity in every layer, no condensate yet, then two hours of τ of its own physics in place.
     */
    private float[][] equilibriumPhysical(Tile tile) {
        float[][] out = new float[NS][TS * TS];
        float[][] f = tile.force;
        float[] st = new float[NS];
        for (int k = 0; k < TS * TS; k++) {
            float land = tile.land[k];
            double tl = f[F_TEQ][k] - f[F_DIUR][k] + RAIN_COOLING * f[F_RAIN][k];
            double sst = WeatherSimPhysics.surfaceTempSea(f, k, tile.tclim[k]);
            java.util.Arrays.fill(st, 0f);
            st[AT] = (float) (land * tl + (1 - land) * (0.5 * tl + 0.5 * sst));
            st[Q] = f[F_HUM][k] * qs(st[AT]);
            st[H] = 600f;
            double hum = f[F_HUM][k];
            double t2 = f[F_TLS][k] - MoistAdiabat.GAMMA_STD * 4500, t3 = f[F_TLS][k] - MoistAdiabat.GAMMA_STD * 9000;
            st[QT2] = (float) (1e3 * (0.15 + 0.75 * hum) * Thermo.qsat(t2, 580));
            st[QV3] = (float) (1e3 * (0.10 + 0.80 * hum) * Thermo.qFromE(Thermo.esatI(Math.min(0, t3)), 300));
            for (int it = 0; it < 2; it++) phys.step(f, k, land, tile.elev[k], tile.tclim[k], tile.precip[k], st, 50.0);
            for (int v = 0; v < NS; v++) out[v][k] = st[v];
        }
        return out;
    }

    private float[][] equilibriumLegacy(Tile tile) {
        float[][] out = new float[NS][TS * TS];
        float[][] f = tile.force;
        float[] st = new float[NS];
        for (int k = 0; k < TS * TS; k++) {
            float land = tile.land[k];
            float tsfc = surfaceTemp(tile, f, k);
            st[AT] = land * f[F_TEQ][k] + (1f - land) * (0.5f * f[F_TEQ][k] + 0.5f * tsfc);
            st[Q] = f[F_HUM][k] * qs(st[AT] - land * f[F_DIUR][k]) * (land + (1f - land) * 1.05f);
            st[H] = 350f + land * 1700f * f[F_HEAT][k];
            st[C] = Math.max(f[F_SYN][k], land * f[F_FAIR][k]);
            st[R] = f[F_RAIN][k];
            st[S] = f[F_THUN][k];
            st[M] = f[F_MID][k];
            st[I] = f[F_HIGH][k];
            // let the cell's own physics settle it (a long step: the targets, not the rates)
            physics(tile, k, st, 1e5);
            for (int v = 0; v < NS; v++) out[v][k] = st[v];
        }
        return out;
    }

    /**
     * What the ground, the sun and the large-scale weather do to a cell's air over dt game seconds
     * (rates are per game second: the game's day is 72 times shorter than a real one, its weather
     * moves accordingly), and the cloud's form and organisation that follow.
     */
    private void physics(Tile tile, int k, float[] st, double dt) {
        float[][] f = tile.force;
        float land = tile.land[k];
        float teq = f[F_TEQ][k], hum = f[F_HUM][k], heat = f[F_HEAT][k];
        float tsfc = surfaceTemp(tile, f, k);
        float wind = length(f[F_WU][k], f[F_WV][k]);
        float wf = 0.4f + 0.6f * Math.min(1f, wind / 8f);
        float d = (float) dt;

        // the air takes the surface's temperature and moisture: fast when the surface is warmer
        // (it stirs the air), slowly when colder (stable air hardly mixes); and drifts back to the
        // large-scale weather's air mass over a couple of hours
        // (every rate is stepped implicitly: stable for any step, and a long step gives the balance)
        float at = st[AT];
        float kT = (tsfc > at ? 1f / 4000f : 1f / 9000f) * wf;
        at = relax(at, d, kT, tsfc, 1f / 14400f, teq);
        float q = Math.max(0.1f, st[Q]);
        // (the forcing's humidity is at the day's mean temperature: the ground's vapour is that humidity of the day-mean
        // air, not of this hour's; at the afternoon's temperature (teq holds the day-night swing) it pumped the air up
        // to the afternoon's saturation vapour, some 40 % more water than the climate's, and the boundary layer stood at
        // its condensation level in every moist climate, day and night: low cloud nearly always)
        float qsfc = land * hum * qs(teq - f[F_DIUR][k]) + (1f - land) * 0.8f * qs(tsfc);
        float kq = (qsfc > q ? 1f / 3500f : 1f / 9000f) * wf;
        // (rain takes water out of the air as it falls; the storms' showers rain the boundary layer's own water: their
        // mean rate over the cell, P mm/h, takes P·τ/3600 kg/m² per game second out of the layer's ρ·h·q, so storms
        // can rain no more than the ground evaporates into the layer and the air brings: they die when it is spent)
        float sOld = sat01(st[S]);
        // (air-mass storms only: the storms embedded in the large-scale rain only gather its water, Snapshot.legacyRain)
        double pLs0 = 8.0 * f[F_RAIN][k] * f[F_RAIN][k] * oroFactor(f[F_LIFT][k], f[F_RIDGE][k], tile.elev[k]) / tile.oroMean[k];
        float cov = showerCover(sOld);
        double pConv = cov * matureMean(cov) * SHOWER_I * WeatherModel.wetIntensity(at) * sat01(2f * sOld) * (1 - embedded(pLs0));
        float drain = (float) (1000.0 * WeatherSimPhysics.TAU / 3600.0 / RHO_AIR * pConv
                / (Math.max(250f, st[H]) * Math.max(0.5f, q)));
        q = (q + d * (kq * qsfc + hum * qs(at) / 14400f)) / (1f + d * (kq + 1f / 14400f + st[R] / 4000f + drain));
        q = Math.min(q, 1.15f * qs(at));

        // the boundary layer: deep over heated land by day and over sea warmer than the air
        float instab = Math.max(0f, tsfc - at);
        float stable = sat01((at - tsfc + 0.5f) / 2f);
        // over land it follows the sun (thermals stir it up within the hour, it collapses at dusk);
        // over sea it deepens as long as the water heats the air from below and the air sinks
        // back slowly: cold air deepens its layer the further it goes over warm water
        float hLand = relax(st[H], d, 1f / 1500f, Math.min(3000f, 350f + 1700f * heat + 120f * instab), 0f, 0f);
        float hSea = (st[H] + d * (0.06f * instab + 400f / 9000f)) / (1f + d / 9000f);
        float h = Math.max(250f, Math.min(3000f, land * hLand + (1f - land) * hSea));

        // cloud in the boundary layer where it reaches its condensation level
        float lcl = Math.max(0f, 125f * (at - dewPoint(q)));
        float lift = f[F_LIFT][k], ridge = f[F_RIDGE][k], elev = tile.elev[k];
        float up = sat01(lift * 30f);
        float lee = Math.max(0f, Math.min(0.7f, (ridge - elev - 300f) / 1500f)) + 0.5f * sat01(-lift * 30f);
        // (at night over land the stirred layer is the shallow stable one the cooling ground makes, a few hundred
        // metres: the day's deep layer above it is a residual, no longer mixed, and makes no cloud of its own unless it
        // is saturated; taking the residual's depth, every moist night clouded over with stratocumulus)
        float hEff = h + (Math.min(h, 400f) - h) * land * stable;
        float layer = sat01((hEff - lcl) / (stable > 0.5f ? 250f : 900f));
        float cBL = layer * (0.35f + 0.65f * stable) * (1f - 0.6f * Math.min(1f, lee));
        // (fair-weather cumulus only where the thermals reach their condensation level: the convective layer's top
        // against the LCL; under it the thermals stay dry and the sky clear)
        float cFair = land * f[F_FAIR][k] * sat01((h - lcl + 100f) / 500f);
        float cSyn = f[F_SYN][k] * (1f + 0.5f * up) * (1f - 0.5f * Math.min(1f, lee));
        float upSlope = 0.35f * up * sat01((h - lcl + 400f) / 600f);
        float cGen = Math.min(1f, Math.max(cSyn, Math.max(cBL, cFair)) + upSlope);
        // cloud forms quickly, and lingers while the air stays moist (dries fast in sinking air)
        float c = st[C];
        // (it lingers only where the layer is near saturation: its condensation level not far above the stirred layer)
        float wet = sat01(1f - Math.max(0f, lcl - hEff) / 700f);
        // (heaped cloud over land lives on the sun's thermals: once the heating stops they collapse and the cumulus
        // evaporate within an hour or two of model time (some tens of game seconds; Stull 1988); only a layer
        // (stratocumulus, stratus: the cell's form) lingers while the air stays moist. Before, a cell's afternoon cumulus
        // lingered half a game day, through the night, and a moist climate's sky was never clear. Over the sea the
        // surface fluxes feed the cumulus day and night: there they fade only as the large-scale air dries, as before)
        float layered = sat01((st[FORM] - 0.3f) / 0.3f);
        float heapedDecay = 1f - land * 0.88f * (1f - layered);
        float tau = cGen > c ? 400f : 600f * (0.5f + wet) * (1f - 0.6f * Math.min(1f, lee)) * heapedDecay;
        c = relax(c, d, 1f / Math.max(60f, tau), cGen, 0f, 0f);

        // storms: the large-scale weather's, and where warm, moist air rises over hot ground or
        // cold air over a much warmer sea
        float convLand = heat * sat01((q - 8f) / 6f) * sat01((at - 14f) / 10f);
        float convSea = sat01((instab - 4f) / 6f) * sat01((q - 7f) / 6f) * 0.5f;
        // only where the air around is moist enough: dry air mixed into the plumes kills them (the rate rises from
        // nothing at 50 % to full at 80 % relative humidity: Bretherton, Peters & Back 2004, Holloway & Neelin 2009, as
        // the physical column's stage 6); before, hot dry-climate afternoons stormed most days
        float conv = (land * convLand + (1f - land) * convSea) * sat01((hum - 0.5f) / 0.3f);
        float sGen = Math.max(f[F_THUN][k], sat01((conv - 0.45f) / 0.35f) * (0.5f + 0.5f * up));
        // storms grow over a couple of hours of model time and die over about six once nothing feeds them (organised
        // systems live 6-12 h, single cells under one: Houze 2004); before, 8 and 24 model hours
        float s = st[S];
        s = relax(s, d, sGen > s ? 1f / STORM_GROW_S : 1f / STORM_DECAY_S, sGen, 0f, 0f);

        // rain: the large-scale rain (WeatherModel.rainLevel, the climate's amount), heavier where today's wind blows up
        // a slope and lighter in the lee, by the factor against its climatological mean (the climate map holds the mean
        // pattern; oroMean). It follows its forcing within the time cloud water takes to turn into rain and fall out,
        // τ_c + τ_f ≈ 2000 s of model time (Smith & Barstad 2004), about 28 game seconds: before, 200-250 game s (4-5
        // model hours) smeared every rain area into a long tail. The storms' showers are added where the air is read
        // (Snapshot.sample); drizzle from deep boundary-layer cloud is below 0.1 mm/h (Khairoutdinov & Kogan 2000) and
        // is no longer shown as 1.3 mm/h rain.
        // The storms' showers draw on the same water: what they have rained over the last days (convMean) is taken from
        // the large-scale rain, so that both together rain the day's rate, the climate's (or the GCM's) water.
        tile.convMean[k] = relax(tile.convMean[k], d, 1f / CONV_MEAN_S, (float) pConv, 0f, 0f);
        float share = Math.max(0f, 1f - tile.convMean[k] / Math.max(1e-4f, f[F_PDAY][k]));
        float pLs = (float) pLs0 * share;
        // the rain follows its source as a rate (mm/h), not as a level: the water is what is conserved (relaxing the
        // level, √(P/8), and carrying it smooths it, and the mean of its square, the rate, fell by up to a quarter)
        float r = st[R];
        float pR = relax(8f * r * r, d, 1f / RAIN_TAU_S, Math.min(8f, pLs), 0f, 0f);
        r = (float) Math.sqrt(pR / 8f);
        // only under cloud: the cell's own, or the systems' cloud that brings the rain (the cell's own lags it by hours
        // where a rain area moves in, and capped the rain there)
        r = Math.min(r, Math.max(Math.max(c, f[F_SYN][k]), s));

        // the middle and high cloud: the large-scale weather's, and storms' outflow (anvils)
        float mGen = Math.max(f[F_MID][k], 0.7f * s);
        // (they thin out over half a day of model time (700-900 game s) once the moist air that makes them has gone: ice
        // sublimates in the sinking air behind a system; before, 1200 and 1800 game s, a day to a day and a half of
        // model time, so the shield's veil trailed for a day behind every system)
        float m = relax(st[M], d, 1f / 700f, mGen, 0f, 0f);
        float iGen = Math.max(f[F_HIGH][k], 0.85f * s);
        float i = relax(st[I], d, iGen > st[I] ? 1f / 700f : 1f / 900f, iGen, 0f, 0f);

        // the low cloud's form: the large-scale weather's where its systems make the cloud, else
        // layered in stable air (stratocumulus, stratus, fog) and heaped where the air is stirred
        float unstable = sat01((tsfc - at - 0.5f) / 2.5f);
        float own = Math.max(cBL, cFair);
        float wSyn = cSyn / Math.max(1e-3f, cSyn + own);
        float simForm = 0.12f + 0.45f * stable * (1f - land * heat) + 0.35f * stable * sat01((layer - 0.5f) * 2f)
                - 0.1f * unstable;
        float form = sat01(f[F_FORM][k] * wSyn + simForm * (1f - wSyn)) * (1f - sat01(s * 2.5f));

        // organisation: rolls (streets) in a stirred layer under a strong wind while it is shallow,
        // open cells once it has deepened over a much warmer sea; lee waves in stable air over a
        // ridge in a strong wind
        float streets = unstable * sat01((wind - 2.5f) / 3f) * (1f - sat01((h - 1300f) / 600f))
                + land * heat * 0.6f * sat01((wind - 6f) / 4f) * (1f - stable);
        float open = (1f - land) * sat01((tsfc - at - 1f) / 2.5f) * sat01((h - 1200f) / 600f);
        float waves = sat01((ridge - elev - 150f) / 600f) * sat01((ridge - 250f) / 800f) * sat01((wind - 4f) / 4f)
                * (0.3f + 0.7f * stable) * (1f - sat01(s * 3f));

        st[AT] = at;
        st[Q] = q;
        st[H] = h;
        st[C] = c;
        st[R] = r;
        st[S] = s;
        st[M] = m;
        st[I] = i;
        st[FORM] = form;
        st[STREETS] = sat01(streets);
        st[OPEN] = open;
        st[WAVES] = waves;
    }

    /** Averaging time (game s) of the storms' rain over a cell, {@link Tile#convMean}: two model days. */
    static final float CONV_MEAN_S = (float) (2 * 86400 / WeatherSimPhysics.TAU);

    /** How much (0..1) a storm is embedded in large-scale rain of pLs mm/h (none below 0.1 mm/h, a wet hour). */
    static double embedded(double pLs) {
        return Math.max(0.0, Math.min(1.0, pLs / WeatherModel.WET_MM));
    }

    /** Density of the boundary layer's air (kg/m³). */
    static final double RHO_AIR = 1.2;

    /** Growth and decay times (game s) of the legacy storms: 2 and 6 hours of model time. */
    static final float STORM_GROW_S = (float) (2 * 3600 / WeatherSimPhysics.TAU), STORM_DECAY_S = (float) (6 * 3600 / WeatherSimPhysics.TAU);

    /** Response time (game s) of the legacy rain to its forcing: τ_c + τ_f ≈ 2000 model s (Smith &amp; Barstad 2004). */
    static final float RAIN_TAU_S = (float) (2000.0 / WeatherSimPhysics.TAU);

    /**
     * {@code (float) Math.hypot(x, y)}: the squares of two floats are exact in double, so the plain root is within a few
     * units of the last of 53 bits, and the exact function is only needed where that could round to another float.
     */
    private static float length(float x, float y) {
        double s = Math.sqrt((double) x * x + (double) y * y);
        float lo = (float) (s * (1 - 1e-15)), hi = (float) (s * (1 + 1e-15));
        return lo == hi ? lo : (float) Math.hypot(x, y);
    }

    /** x relaxed for d seconds towards a at rate ka and towards b at rate kb (backward Euler). */
    private static float relax(float x, float d, float ka, float a, float kb, float b) {
        return (x + d * (ka * a + kb * b)) / (1f + d * (ka + kb));
    }

    /**
     * The raw state of the cell at world metres (x, z) for debugging: air temperature, moisture
     * (g/kg), boundary layer depth (m), low cloud, rain, storm, middle, high, form, streets, open
     * cells, lee waves, then the surface temperature, land, wind speed (m/s) and the dew point;
     * null where no tile is held.
     */
    public float[] probe(double x, double z) {
        Snapshot sn = snapshot;
        return sn == null ? null : sn.probe(x, z);
    }

    // ------------------------------------------------------------------
    // Reading
    // ------------------------------------------------------------------

    /**
     * The weather at world metres (x, z) from the last finished step, or null where the sim holds
     * no tiles (or has not stepped yet).
     */
    public WeatherModel.Sample sample(double x, double z) {
        Snapshot sn = snapshot;
        return sn == null ? null : sn.sample(x, z);
    }
}
