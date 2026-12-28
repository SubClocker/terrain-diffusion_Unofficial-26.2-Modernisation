package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.weather.core.SolarTime;
import com.github.xandergos.terraindiffusionmc.pipeline.FastNoiseLite;

import java.util.Arrays;
import java.util.Random;

/**
 * Regional weather: a function of place (world metres) and game time, the same for every caller,
 * so neighbouring places and every player agree and nothing needs saving.
 *
 * <ul>
 *   <li><b>Moving systems.</b> A moisture field of large systems (~500 km) and rain bands
 *   (~60 km) drifts with a steering wind that changes direction and speed every game day and a
 *   half, and evolves as it goes. The climate's water for the day falls on the field's lowest
 *   part, sized so that the share of wet hours is the observed one for that amount and temperature, with observed
 *   intensities inside ({@link #rainLevel}): the long-run total is the climate's.</li>
 *   <li><b>Orography.</b> The cloud thickens up a slope and thins in the lee of a high range with today's wind;
 *   the rain's orographic pattern is the climate map's, moved about by today's wind in {@link WeatherSim}.</li>
 *   <li><b>Temperature.</b> The seasons ({@link Seasons}: the climate's own yearly cycle), warm
 *   and cold spells (a few degrees either way), cooling under rain, and a day-night swing, wide in
 *   dry climates and in summer, damped by cloud, shift the snow line up and down.</li>
 *   <li><b>Seasonal rain.</b> The amount follows the climate's rain season:
 *   dry summers and wet winters around the Mediterranean, a summer monsoon in the seasonal tropics,
 *   summer showers inland; the year's total stays the climate's.</li>
 *   <li><b>Humidity.</b> Moist air near the rain bands and in wet climates, dry air in the fair
 *   weather between them and in deserts.</li>
 *   <li><b>Thunder.</b> Convective cells in heavy rain, where it is warm and wet.</li>
 *   <li><b>Wind.</b> The steering wind plus the circulation around lows and highs.</li>
 *   <li><b>Cloud types.</b> Low cloud heaped (cumulus, towers) or layered (stratocumulus,
 *   stratus, nimbostratus) by the sun's heating, the stability of the air and steady frontal
 *   rain; fair-weather cumulus on sunny afternoons; a middle layer (altostratus in the shield
 *   ahead of the rain, altocumulus patches) and a high one (cirrus and cirrostratus further
 *   ahead still, streaks along the jet); wave clouds (lenticular) in the lee of high ranges in
 *   a strong wind.</li>
 * </ul>
 */
public final class WeatherModel {
    /**
     * Weather at a place and moment. Temperatures in degC, wind in m/s (x east, z south).
     *
     * @param tempAnomaly departure from the climate's mean temperature, the day-night swing included
     * @param diurnal     the day-night part of {@code tempAnomaly}
     * @param humidity    relative humidity (0..1) the air would have at the day's mean temperature
     * @param form        the low cloud's form: 0 heaped (cumulus, towers) .. 0.5 lumpy layer
     *                    (stratocumulus) .. 1 smooth layer (stratus, nimbostratus)
     * @param mid         cover of the middle layer (altocumulus; altostratus where thick)
     * @param high        cover of the high layer (cirrus; cirrostratus where thick)
     * @param lens        how likely wave clouds (lenticular) stand here, 0..1
     * @param streets     how much the heaped cloud is organised in rolls along the wind (cloud
     *                    streets), 0..1 ({@link WeatherSim})
     * @param open        open-cell convection: rings of cumulus around clear middles, 0..1
     * @param waves       trapped lee waves in the low cloud: bands across the wind, 0..1
     */
    public record Sample(float rain, float thunder, float cloud, float tempAnomaly, float diurnal, float humidity,
                         float windU, float windV, float form, float mid, float high, float lens,
                         float streets, float open, float waves) {
        public static final Sample CLEAR = new Sample(0f, 0f, 0f, 0f, 0f, 0.6f, 0f, 0f, 0.2f, 0f, 0f, 0f, 0f, 0f, 0f);

        public Sample with(float rain, float thunder, float cloud) {
            return new Sample(rain, thunder, cloud, tempAnomaly, diurnal, humidity, windU, windV, form, mid, high, lens,
                    streets, open, waves);
        }

        public Sample withLayers(float form, float mid, float high, float lens) {
            return new Sample(rain, thunder, cloud, tempAnomaly, diurnal, humidity, windU, windV, form, mid, high, lens,
                    streets, open, waves);
        }
    }

    /**
     * What the large-scale weather does at a place (the moving systems, the sun, the climate),
     * for {@link WeatherSim}, which carries the air and its cloud from place to place.
     *
     * @param sample   the weather this model alone gives the place
     * @param synoptic cloud of the moving systems alone (their rain bands and shields), 0..1
     * @param fairCu   fair-weather cumulus the sun's heating would raise here if its thermals reach their
     *                 condensation level (the caller checks that against its own boundary layer), 0..1
     * @param heating  how strongly the sun heats the ground now, 0..1
     * @param advU     how fast the air carries the weather, world metres per game second (x)
     * @param advV     the same towards +z
     * @param season   the season's part of {@code sample.tempAnomaly}: the day's mean against the annual mean on
     *                 land (degC, {@link Seasons#tempOffset})
     * @param seaSeason the same for the sea surface ({@link SeaSurface#surface})
     * @param ls       the large-scale precipitation forcing of the physical column ({@link LargeScale}); null only
     *                 from callers that do not ask for it
     */
    public record Forcing(Sample sample, float synoptic, float fairCu, float heating, float advU, float advV,
                          float season, float seaSeason, LargeScale ls) {
    }

    /**
     * The large-scale precipitation the physical column ({@link WeatherSimPhysics}, weather.stage.4) is forced with,
     * calibrated to the place's climate (WP2 PLAN §5.2), without the legacy model's slope and rain-shadow factors (the
     * column has its own orography, Smith &amp; Barstad):
     *
     * @param rate   the large-scale precipitation rate here and now (mm per model hour): the climate's (or, on a
     *               planet, the GCM's bias-corrected) rate for the day concentrated on the rain areas of the moving
     *               field, rate = P̄ · r₀² / E[r₀²], so that its long-term mean is the climate's
     * @param occ    the ascent occupancy (0..1) of that field: the rain areas' r₀ (the legacy rain level without the
     *               terrain factors) or, around them, the cloud shield's
     * @param frac   the share of the area under rain areas now (0..1)
     * @param target the climate's share of the time it rains on this day (the closure's target, before calibration)
     * @param mean   the climate's mean precipitation rate on this day (mm per model hour)
     * @param rhLow  planet with a running GCM: relative humidity of its lowest level (σ 0.95), else NaN
     * @param rhMid  the same at 500 hPa
     * @param rhHigh the same at 300 hPa
     * @param omega  the GCM's 500 hPa vertical velocity (Pa/s, negative rising), else NaN
     * @param u500   the GCM's 500 hPa wind (m/s, x east), else NaN
     * @param v500   the same towards +z (south)
     * @param u250   the GCM's 250 hPa wind (m/s, x east), else NaN
     * @param v250   the same towards +z (south)
     * @param day    the rate (mm per model hour) the rain here is drawn from today: the climate's for the day, or on a
     *               planet the GCM's bias-corrected rate now ({@link #rainLevel})
     */
    public record LargeScale(float rate, float occ, float frac, float target, float mean, float rhLow, float rhMid,
                             float rhHigh, float omega, float u500, float v500, float u250, float v250, float day) {
    }

    /** What the weather knows of a place: its climate and the lie of the land. NaN where unknown. */
    public interface Climate {
        /** Mean annual precipitation (mm) at world metres (x, z). */
        float precipitation(double x, double z);

        /** Mean annual temperature (degC). */
        float temperature(double x, double z);

        /** Ground elevation (m), on a scale of kilometres. */
        float elevation(double x, double z);

        /** Temperature seasonality: WorldClim BIO4, the SD of the 12 monthly means x100 ({@link Seasons}). */
        default float temperatureStd(double x, double z) {
            return Float.NaN;
        }

        /** Precipitation seasonality: WorldClim BIO15, the CV (%) of the 12 monthly totals ({@link Seasons}). */
        default float precipitationCv(double x, double z) {
            return Float.NaN;
        }
    }

    static final float SYNOPTIC_M = 500_000f, MESO_M = 90_000f, CELL_M = 9_000f, WARM_M = 900_000f;
    static final float SYNOPTIC_S = 3_600f, MESO_S = 1_500f, CELL_S = 300f, WARM_S = 6_000f;
    /** Patches of altocumulus and of fair-weather cumulus; streaks of jet-stream cirrus. */
    static final float PATCH_M = 45_000f, PATCH_S = 2_400f, JET_M = 160_000f, JET_S = 5_000f;
    /**
     * Width of the moisture band over which the systems' cloud goes from clear to overcast. It was
     * 0.15: the cover then went from under 0.1 to over 0.9 across a median 14 km and in a median
     * 2.4 minutes of play, and lay between them only 17% of the time (the sky either sunny or
     * overcast). At 0.4: 76 km, 8 minutes, 44% of the time, about as often as partly cloudy skies
     * are seen; the mean cover is unchanged.
     */
    static final float CLOUD_BAND = 0.4f;
    /** Cooling (degC) of the air under the heaviest rain, before the extra cooling of dry air ({@link WeatherService}). */
    static final float RAIN_COOLING = 2.5f;
    /** Seconds between changes of the steering wind. */
    static final float EPOCH_S = 1_800f;
    /** How fast the weather moves over the ground (world metres per game second). */
    static final float SPEED_MIN = 40f, SPEED_MAX = 120f;
    /**
     * How much faster the moving systems travel when the physical column runs (weather.stage.4; set by
     * {@link WeatherSim}): the column carries its air at the model's winds, 72 times game time (WP2 D1), about 700 world
     * metres per game second at 10 m/s, so the systems that force it must move at a model-time synoptic speed too, 5-15
     * m/s (9 × 40-120 world metres per game second / 72), or the air would cross their rain areas long before it could
     * saturate in them. A planet's GCM steering is already in model time.
     */
    static volatile double systemSpeedup = 1.0;
    /** Whether a planet's GCM sets the air's large-scale humidity (with weather.stage.4; see WeatherSim.applyStages). */
    static volatile boolean gcmHumidity = false;
    /** Weight of the cloud shield's ascent against the rain areas' in the large-scale forcing (closure). */
    static final float SHIELD_W = 0.2f;

    private final long seed;
    private final FastNoiseLite synoptic, meso, cell, warm, patches;
    /** Thresholds of the moisture field for rain fractions 0, 0.005, ..., 1. */
    private final float[] quantiles = new float[201];
    /** The same for the sub-grid texture alone ({@link #texture}), which shapes the rain of a planet's GCM. */
    private final float[] quantilesTex = new float[201];
    /**
     * E[r₀²] over the moving field at rain fractions 0, 0.005, ..., 1 (r₀ the rain level of {@link #forcing}): the
     * normalisation that makes the large-scale rate's mean the climate's ({@link LargeScale#rate}); same for the texture.
     */
    private final float[] meanR2 = new float[201], meanR2Tex = new float[201];
    /** Quantiles of the moisture field (and of the texture) at the shares (k / FINE_N)²: the rain areas' ranks. */
    private static final int FINE_N = 400;
    private final float[] fine = new float[FINE_N + 1], fineTex = new float[FINE_N + 1];

    /**
     * The steering displacement at the start of each epoch 0..n-1 (cumulative, summed in epoch order), replaced whole
     * when it grows: readers on any thread take the table they see without a lock.
     */
    private record Epochs(double[] x, double[] z) {}
    /** The last displacement asked for (game second, x, z). */
    private record Last(double t, double x, double z) {}
    /** Epochs kept in the table at most; beyond, the sum runs on from its end each time. */
    private static final int EPOCHS_MAX = 1 << 20;
    private volatile Epochs epochs = new Epochs(new double[]{0}, new double[]{0});
    private volatile Last last = new Last(Double.NaN, 0, 0);

    public WeatherModel(long seed) {
        this.seed = seed;
        synoptic = noise(seed ^ 0x51A7L, 2);
        meso = noise(seed ^ 0x3E50L, 2);
        cell = noise(seed ^ 0xCE11L, 2);
        warm = noise(seed ^ 0x7A3AL, 2);
        patches = noise(seed ^ 0xA1C0L, 2);
        // the distribution of the moisture field, for climate-true rain fractions
        Random r = new Random(seed ^ 0x9E3779B9L);
        int n = 40_000;
        float[] v = new float[n];
        for (int i = 0; i < n; i++) {
            float sx = r.nextFloat() * 1000f, sz = r.nextFloat() * 1000f, st = r.nextFloat() * 1000f;
            v[i] = moisture(sx, sz, st, sx * 7.3f, sz * 7.3f, st * 3.1f);
        }
        Arrays.sort(v);
        for (int k = 0; k <= 200; k++) quantiles[k] = v[Math.min(n - 1, (int) ((long) k * n / 200))];
        fineTable(v, fine);
        for (int i = 0; i < n; i++) {
            float sx = r.nextFloat() * 1000f, sz = r.nextFloat() * 1000f, st = r.nextFloat() * 1000f;
            v[i] = texture(sx, sz, st);
        }
        Arrays.sort(v);
        for (int k = 0; k <= 200; k++) quantilesTex[k] = v[Math.min(n - 1, (int) ((long) k * n / 200))];
        fineTable(v, fineTex);
        meanR2(v, quantilesTex, meanR2Tex);
        for (int i = 0; i < n; i++) {
            float sx = r.nextFloat() * 1000f, sz = r.nextFloat() * 1000f, st = r.nextFloat() * 1000f;
            v[i] = moisture(sx, sz, st, sx * 7.3f, sz * 7.3f, st * 3.1f);
        }
        Arrays.sort(v);
        meanR2(v, quantiles, meanR2);
    }

    /** Quantiles of the sorted samples v at the shares (k / FINE_N)², k = 0..FINE_N: fine where the rain areas lie. */
    private static void fineTable(float[] v, float[] out) {
        int n = v.length;
        for (int k = 0; k <= FINE_N; k++) {
            double u = (k / (double) FINE_N) * (k / (double) FINE_N);
            out[k] = v[(int) Math.min(n - 1, Math.round(u * (n - 1)))];
        }
    }

    /** E[r₀²] of the sorted samples v at each tabled fraction (r₀ = min(1, (threshold − m)/0.1)^0.8, see forcing). */
    private static void meanR2(float[] v, float[] q, float[] out) {
        for (int k = 0; k <= 200; k++) {
            float thr = q[k];
            double s = 0;
            for (float m : v) {
                if (m >= thr) break;
                double u = (thr - m) / 0.10;
                s += u >= 1.0 ? 1.0 : Math.pow(u, 1.6);   // (nearly all samples are past 1, and pow is slow)
            }
            out[k] = (float) Math.max(1e-6, s / v.length);
        }
    }

    private float meanR2(float f, boolean tex) {
        return quantile(tex ? meanR2Tex : meanR2, f);
    }

    private static FastNoiseLite noise(long seed, int octaves) {
        FastNoiseLite f = new FastNoiseLite((int) (seed ^ (seed >>> 32)));
        f.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        f.SetFractalType(FastNoiseLite.FractalType.FBm);
        f.SetFractalOctaves(octaves);
        f.SetFrequency(1f);
        return f;
    }

    private float moisture(float sx, float sz, float st, float mx, float mz, float mt) {
        return 0.68f * synoptic.GetNoise(sx, sz, st) + 0.32f * meso.GetNoise(mx, mz, mt);
    }

    /**
     * The rain bands' noise alone (90 km), at the spread of the whole moisture field: under a planet's GCM the GCM
     * places the systems and this only shapes the rain inside them (sub-grid detail).
     */
    private float texture(float mx, float mz, float mt) {
        return 0.75f * meso.GetNoise(mx, mz, mt);
    }

    /** Moisture threshold below which it rains a share {@code f} of the time (of the texture alone when tex). */
    private float threshold(float f, boolean tex) {
        return tex ? quantile(quantilesTex, f) : quantile(quantiles, f);
    }

    private float threshold(float f) {
        return quantile(quantiles, f);
    }

    private static float quantile(float[] quantiles, float f) {
        float k = Math.max(0f, Math.min(200f, f * 200f));
        int k0 = (int) Math.floor(k);
        int k1 = Math.min(200, k0 + 1);
        return quantiles[k0] + (quantiles[k1] - quantiles[k0]) * (k - k0);
    }

    // ------------------------------------------------------------------
    // Steering wind
    // ------------------------------------------------------------------

    private double hash(long k, int salt) {
        long h = seed ^ (k * 0x9E3779B97F4A7C15L) ^ (salt * 0xC2B2AE3D27D4EB4FL);
        h = (h ^ (h >>> 30)) * 0xbf58476d1ce4e5b9L;
        h = (h ^ (h >>> 27)) * 0x94d049bb133111ebL;
        h ^= h >>> 31;
        return (h >>> 11) / (double) (1L << 53);
    }

    /** Steering velocity at the start of epoch k (world m/s): mostly westerly, now and then not. */
    private double[] steer(long k) {
        double ang = (hash(k, 1) - 0.5) * 2.4;          // within ~70 degrees of eastward
        if (hash(k, 2) < 0.15) ang += Math.PI * (0.5 + hash(k, 3));   // a blocking spell from elsewhere
        double sp = SPEED_MIN + (SPEED_MAX - SPEED_MIN) * hash(k, 4);
        return new double[]{sp * Math.cos(ang), sp * Math.sin(ang)};
    }

    /** How far the weather has moved by game second t: the integral of the steering wind (lock-free). */
    private double[] displacement(double t) {
        Last l = last;
        if (t == l.t) return new double[]{l.x, l.z};
        long k = (long) Math.floor(t / EPOCH_S);
        double sumX = 0, sumZ = 0;
        if (k > 0) {
            Epochs e = epochs;
            int want = (int) Math.min(k, EPOCHS_MAX);
            if (want >= e.x.length) e = grow(want);
            sumX = e.x[want];
            sumZ = e.z[want];
            for (long j = want; j < k; j++) {   // past the table: on from its end, in the same order
                double[] a = steer(j), b = steer(j + 1);
                sumX += EPOCH_S * 0.5 * (a[0] + b[0]);
                sumZ += EPOCH_S * 0.5 * (a[1] + b[1]);
            }
        }
        double dt = t - k * (double) EPOCH_S;
        double[] a = steer(k), b = steer(k + 1);
        double f = dt * dt / (2.0 * EPOCH_S);
        double x = sumX + dt * a[0] + f * (b[0] - a[0]);
        double z = sumZ + dt * a[1] + f * (b[1] - a[1]);
        last = new Last(t, x, z);
        return new double[]{x, z};
    }

    /** The epoch table grown to hold epoch {@code want} (copy-on-write; racing growers compute the same sums). */
    private Epochs grow(int want) {
        Epochs e = epochs;
        if (want < e.x.length) return e;
        int n = (int) Math.min((long) EPOCHS_MAX + 1, Math.max((long) want + 1, 2L * e.x.length));
        double[] x = Arrays.copyOf(e.x, n), z = Arrays.copyOf(e.z, n);
        for (int j = e.x.length; j < n; j++) {   // whole epochs: the mean of their end velocities
            double[] a = steer(j - 1), b = steer(j);
            x[j] = x[j - 1] + EPOCH_S * 0.5 * (a[0] + b[0]);
            z[j] = z[j - 1] + EPOCH_S * 0.5 * (a[1] + b[1]);
        }
        Epochs grown = new Epochs(x, z);
        epochs = grown;
        return grown;
    }

    /**
     * Steering velocity at game second t and world metres z (world m/s). On a planet ({@link
     * com.github.xandergos.terraindiffusionmc.world.WorldPlanet}) the general circulation sets its sense by latitude:
     * the day's flow in the westerlies (30-60 degrees), the same flow mirrored east-west in the trades and the polar
     * easterlies, and the weak, variable winds of the horse latitudes and near 60 degrees between them.
     */
    public double[] steering(double t, double zM) {
        double[] u = steering(t);
        double lat = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.latitudeAtMetres(zM);
        if (Double.isNaN(lat)) return u;
        double w = westerlyWeight(lat);
        return new double[]{u[0] * (2 * w - 1), u[1]};
    }

    /**
     * Steering velocity at game second t and world metres (x, z): on a planet whose GCM is running
     * ({@link com.github.xandergos.terraindiffusionmc.weather.planet.GcmService}, {@code weather.planet_gcm}) the GCM's
     * 850 hPa wind there; otherwise {@link #steering(double, double)}.
     */
    public double[] steering(double t, double xM, double zM) {
        if (!Double.isNaN(com.github.xandergos.terraindiffusionmc.world.WorldPlanet.latitudeAtMetres(zM))) {
            com.github.xandergos.terraindiffusionmc.weather.planet.GcmView g =
                    com.github.xandergos.terraindiffusionmc.weather.planet.GcmService.view();
            if (g != null) return g.steering(xM, zM);
        }
        return steering(t, zM);
    }

    /**
     * Rain-occupied share of a place at a precipitation rate (mm/day) of the GCM: 1 - exp(-P / this). At 2 mm/day an
     * eighth of the time, at 10 mm/day nearly half (rain falling at 1-3 mm/h where it falls).
     */
    static final double GCM_RAIN_MM = 12.0;

    /** A planet's westerly weight at a latitude: 1 in the westerlies, 0 in the trades and the polar easterlies. */
    static double westerlyWeight(double latDeg) {
        double a = Math.abs(latDeg);
        return smooth(25, 35, a) * (1 - smooth(57, 67, a));
    }

    /**
     * The sign of the Coriolis parameter at a latitude: +1 in the north (lows turn anticlockwise seen from above), -1
     * in the south, fading to 0 at the equator (f = 2 Omega sin(lat)); +1 off a planet.
     */
    public static double hemisphere(double latDeg) {
        return Double.isNaN(latDeg) ? 1.0 : Math.tanh(latDeg / 6.0);
    }

    private static double smooth(double e0, double e1, double x) {
        double q = Math.max(0, Math.min(1, (x - e0) / (e1 - e0)));
        return q * q * (3 - 2 * q);
    }

    /** A noise field anchored to the moving air at (ax, az) world metres. */
    private interface AirField {
        float at(double ax, double az);
    }

    /** Offset (m) of the easterlies' own weather pattern, so the two patterns are unrelated. */
    private static final double EASTERLY_OFFSET_M = 5.3e7;

    /**
     * A field on a planet: in the westerlies carried by the steering displacement (ax, az), in the easterlies by the
     * mirrored one (bx, bz), blended across the boundary at the same spread (the two patterns are independent).
     */
    private static float airField(AirField f, double w, double ax, double az, double bx, double bz, double cm) {
        if (w >= 1) return periodic(f, ax, az, cm);
        if (w <= 0) return periodic(f, bx, bz, cm);
        double n = Math.sqrt(w * w + (1 - w) * (1 - w));
        return (float) ((w * periodic(f, ax, az, cm) + (1 - w) * periodic(f, bx, bz, cm)) / n);
    }

    /** Width (m) of the band before a planet's seam over which the air's patterns fade into their repeat. */
    static final double SEAM_BAND_M = 1.0e6;

    /**
     * A field that repeats every {@code cm} metres in x (a planet's circumference; 0: the plane, the field as it is):
     * read at x moved into [-cm/2, cm/2), and over the last {@link #SEAM_BAND_M} before cm/2 faded into its value one
     * circumference west (variance kept), so it runs on without a step over the seam.
     */
    static float periodic(AirField f, double x, double z, double cm) {
        if (cm <= 0) return f.at(x, z);
        double u = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.wrap(x, cm);
        double dd = cm / 2 - u;
        if (dd >= SEAM_BAND_M) return f.at(u, z);
        double t = dd / SEAM_BAND_M, w = t * t * (3 - 2 * t);
        double n = Math.sqrt(w * w + (1 - w) * (1 - w));
        return (float) ((w * f.at(u, z) + (1 - w) * f.at(u - cm, z)) / n);
    }

    /** Steering velocity at game second t (world m/s). */
    public double[] steering(double t) {
        long k = (long) Math.floor(t / EPOCH_S);
        double s = (t - k * (double) EPOCH_S) / EPOCH_S;
        double[] a = steer(k), b = steer(k + 1);
        return new double[]{a[0] + (b[0] - a[0]) * s, a[1] + (b[1] - a[1]) * s};
    }

    // ------------------------------------------------------------------
    // Sampling
    // ------------------------------------------------------------------

    /**
     * The weather at world metres (x, z) at game second t.
     *
     * @param day phase of the day-night swing: 1 at the warmest hour (early afternoon), -1 at the
     *            coldest (before dawn)
     * @param doy day of the year from the overworld clock ({@link Season#doyContinuous}); NaN for no seasons
     */
    public Sample sample(double x, double z, double t, Climate climate, float day, double doy) {
        double[] u = steering(t, x, z);
        double us = Math.hypot(u[0], u[1]);
        double ux = u[0] / Math.max(1e-6, us), uz = u[1] / Math.max(1e-6, us);

        float precip = climate.precipitation(x, z);
        float temp = climate.temperature(x, z);
        float lift = 0f, ridge = Float.NaN;
        float h = climate.elevation(x, z);
        if (!Float.isNaN(h)) {
            float ahead = climate.elevation(x + ux * 4000, z + uz * 4000);
            float behind = climate.elevation(x - ux * 4000, z - uz * 4000);
            if (!Float.isNaN(ahead) && !Float.isNaN(behind)) lift = (ahead - behind) / 8000f;
            float up1 = climate.elevation(x - ux * 15000, z - uz * 15000);
            float up2 = climate.elevation(x - ux * 35000, z - uz * 35000);
            ridge = Math.max(Float.isNaN(up1) ? h : up1, Float.isNaN(up2) ? h : up2);
        }
        return forcing(x, z, t, precip, temp, h, lift, ridge, day, climate.temperatureStd(x, z),
                climate.precipitationCv(x, z), doy).sample();
    }

    /**
     * The large-scale weather at world metres (x, z) at game second t, from what is known of the
     * place: its climate (NaN where unknown), its ground elevation h (m, NaN where unknown), the
     * slope of the ground along the steering wind (lift, metres per metre, uphill positive) and
     * the highest ground upwind (ridge, m), with the climate's seasonality (BIO4 tStd and BIO15 pCv, NaN where
     * unknown) on day of the year doy (NaN: no seasons).
     */
    public Forcing forcing(double x, double z, double t, float precip, float temp, float h, float lift, float ridge,
                           float day, float tStd, float pCv, double doy) {
        return forcing(x, z, t, precip, temp, h, lift, ridge, day, tStd, pCv, doy, 1f);
    }

    /**
     * As {@link #forcing(double, double, double, float, float, float, float, float, float, float, float, double)}, with
     * the large-scale forcing's rain areas widened by {@code fracGain} ({@link RainCalibration}: the share of the time
     * the physical column's rain shows matches the climate's).
     */
    public Forcing forcing(double x, double z, double t, float precip, float temp, float h, float lift, float ridge,
                           float day, float tStd, float pCv, double doy, float fracGain) {
        day = SolarTime.dayPhaseAt(day, x);   // planet worlds: the day-night swing at the place's local time
        // a planet whose GCM runs: its 850 hPa wind steers, its rain places the rain, its surface wind blows, and the
        // weather's sub-grid textures drift with the latitude's mean flow (see GcmView); otherwise the noise model's
        final com.github.xandergos.terraindiffusionmc.weather.planet.GcmView gcm =
                Double.isNaN(com.github.xandergos.terraindiffusionmc.world.WorldPlanet.latitudeAtMetres(z)) ? null
                        : com.github.xandergos.terraindiffusionmc.weather.planet.GcmService.view();
        double[] d = gcm != null ? new double[]{gcm.textureShift(z), 0.0} : displacement(t);
        if (gcm == null && systemSpeedup != 1.0) d = new double[]{d[0] * systemSpeedup, d[1] * systemSpeedup};
        double[] u = gcm != null ? gcm.steering(x, z) : steering(t, z);
        double us = Math.hypot(u[0], u[1]);
        double ux = u[0] / Math.max(1e-6, us), uz = u[1] / Math.max(1e-6, us);
        if (Float.isNaN(precip)) precip = 700f;
        if (Float.isNaN(temp)) temp = 10f;
        if (Float.isNaN(lift)) lift = 0f;
        float shadow = Float.isNaN(h) || Float.isNaN(ridge) ? 0f : Math.max(0f, Math.min(0.7f, (ridge - h - 300f) / 1500f));

        // the season (Seasons): the day's mean against the year's, the share of the year's rain that falls now
        // (sP, mean 1 over the year) and the sun's strength
        float season = 0f, seaSeason = 0f, sP = 1f, sun = 1f, phi = 45f, regime = 0f, swing = 0f;
        // a planet: the southern hemisphere has the opposite season, and the sun its true latitude
        double planetLat = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.latitudeAtMetres(z);
        double doyCal = doy;
        doy = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.seasonDoy(doy, z);
        // near a planet's equator (8S-8N) every seasonal quantity is the blend of the two hemispheres' (they nearly
        // cancel there, as on Earth), so neither temperature nor rain, cloud or sun steps at the equator line
        final boolean eqBlend = !Double.isNaN(doy) && !Double.isNaN(planetLat) && Math.abs(planetLat) < 8;
        final float wS = eqBlend ? (float) com.github.xandergos.terraindiffusionmc.world.WorldPlanet.southWeight(planetLat) : 0f;
        final double dN = doyCal, dS = eqBlend ? (doyCal + 182.5) % 365.0 : doyCal;
        float sPN = 1f, sPS = 1f;
        if (!Double.isNaN(doy)) {
            swing = Seasons.climateAmplitude(tStd, temp, precip, h);
            float t0 = Seasons.t0(temp, h);
            season = Seasons.tempOffset(doy, swing);
            float seaAir = SeaSurface.airSwing(swing);
            seaSeason = SeaSurface.surface(doy, temp, seaAir) - temp;
            if (eqBlend) {
                season = (1 - wS) * Seasons.tempOffset(dN, swing) + wS * Seasons.tempOffset(dS, swing);
                seaSeason = (1 - wS) * SeaSurface.surface(dN, temp, seaAir) + wS * SeaSurface.surface(dS, temp, seaAir) - temp;
            }
            float[] land = LandWind.at(x, z);
            regime = Seasons.regime(t0, swing, precip, temp, pCv, land[0], land[1]);
            sP = Seasons.precipFactor(doy, regime);
            phi = Double.isNaN(planetLat) ? Seasons.phiEff(t0, swing) : (float) Math.abs(planetLat);
            sun = Seasons.sunFactor(doy, phi);
            if (eqBlend) {
                sPN = Seasons.precipFactor(dN, regime);
                sPS = Seasons.precipFactor(dS, regime);
                sP = (1 - wS) * sPN + wS * sPS;
                sun = (1 - wS) * Seasons.sunFactor(dN, phi) + wS * Seasons.sunFactor(dS, phi);
            }
        }
        float pEff = precip * sP;   // this season's rain, as an annual rate

        // the share of the time it rains here: the climate, then today's wind over the ground
        float frac = Math.max(0.02f, Math.min(0.45f, 0.02f + 0.16f * precip / 800f));
        frac *= Math.max(0.5f, Math.min(2f, 1f + 40f * lift)) * (1f - shadow);
        frac = Math.max(0.005f, Math.min(Seasons.FRAC_CAP, frac));
        // the season moves it within the year and keeps the year's mean (a monsoon's wet season may rain most of the time)
        if (eqBlend) frac = (1 - wS) * Seasons.rainFraction(frac, sPN, regime) + wS * Seasons.rainFraction(frac, sPS, regime);
        else if (!Double.isNaN(doy)) frac = Seasons.rainFraction(frac, sP, regime);
        // the physical column's large-scale forcing (LargeScale): the same rain areas without the slope and shadow
        // factors (its own orography does that), the climate's rate for the day spread over them
        float base0 = Math.max(0.02f, Math.min(0.45f, 0.02f + 0.16f * precip / 800f));
        float frac0 = base0, target0;
        if (eqBlend) frac0 = (1 - wS) * Seasons.rainFraction(base0, sPN, regime) + wS * Seasons.rainFraction(base0, sPS, regime);
        else if (!Double.isNaN(doy)) frac0 = Seasons.rainFraction(base0, sP, regime);
        target0 = frac0;
        double meanRate = precip * sP / 8766.0;   // mm per model hour (one model year = 8766 model hours)
        double lsRate = meanRate;
        // the rain that falls here (rainLevel): the climate's rate for the day, or the GCM's
        double dayRate = meanRate;
        final double tDay = temp + season;
        float rhLow = Float.NaN, rhMid = Float.NaN, rhHigh = Float.NaN, omega = Float.NaN;
        float u5 = Float.NaN, v5 = Float.NaN, u2 = Float.NaN, v2 = Float.NaN;
        if (gcm != null) {
            // the GCM's rain here now (bias-corrected to the place's climate; its seasons are its own)
            double pr = gcm.precip(x, z, precip);
            frac = (float) (1.0 - Math.exp(-pr / GCM_RAIN_MM));
            frac *= Math.max(0.5f, Math.min(2f, 1f + 40f * lift)) * (1f - shadow);
            frac = Math.max(0.002f, Math.min(Seasons.FRAC_CAP, frac));
            // the column's rain areas: 1 - exp(-P/P0) with P0 such that its long-term mean is the climate's share
            // (an exponential distribution of the GCM's daily rate with the climate's mean; closure), the GCM's rate
            // spread over them
            double mu = Math.max(0.05, precip / 365.0);
            frac0 = (float) (1.0 - Math.exp(-pr * base0 / (mu * (1 - base0))));
            target0 = base0;
            meanRate = precip / 8766.0;
            lsRate = pr / 24.0;
            dayRate = lsRate;
            double[] rh = gcm.relHumidity(x, z);
            rhLow = (float) rh[0];
            rhMid = (float) rh[1];
            rhHigh = (float) rh[2];
            omega = (float) gcm.omega500(x, z);
            double[] w5 = gcm.wind(x, z, 500), w2 = gcm.wind(x, z, 250);
            u5 = (float) w5[0];
            v5 = (float) -w5[1];
            u2 = (float) w2[0];
            v2 = (float) -w2[1];
        }
        frac0 = Math.max(0.002f, Math.min(0.85f, frac0 * fracGain));

        // the moisture field, carried along by the steering wind
        double ax = x - d[0], az = z - d[1];
        float sx = (float) (ax / SYNOPTIC_M), sz = (float) (az / SYNOPTIC_M), st = (float) (t / SYNOPTIC_S);
        float mx = (float) (ax / MESO_M), mz = (float) (az / MESO_M), mt = (float) (t / MESO_S);
        // a planet: the trades and polar easterlies carry their own pattern westwards (see steering(t, z))
        final double wW = Double.isNaN(planetLat) || gcm != null ? 1.0 : westerlyWeight(planetLat);
        // a planet: every pattern repeats round it (read through periodic); the plane reads them directly
        final double cm = Double.isNaN(planetLat) ? 0.0
                : com.github.xandergos.terraindiffusionmc.world.WorldPlanet.periodMetres();
        final boolean direct = cm == 0.0;
        final double bx = x + d[0] + EASTERLY_OFFSET_M, bz = z - d[1];
        final float stF = st, mtF = mt;
        AirField moistF = gcm != null ? (px, pz) -> texture((float) (px / MESO_M), (float) (pz / MESO_M), mtF)
                : (px, pz) -> moisture((float) (px / SYNOPTIC_M), (float) (pz / SYNOPTIC_M), stF,
                (float) (px / MESO_M), (float) (pz / MESO_M), mtF);
        final boolean tex = gcm != null;
        float m = direct ? moisture(sx, sz, st, mx, mz, mt) : airField(moistF, wW, ax, az, bx, bz, cm);

        // the rain: the day's rate on rain areas sized to the observed share of wet hours, with observed intensities
        // inside them (rainLevel); frac (with today's slope and shadow) shapes the cloud around them as before
        double moist = below(m, tex);
        float rain = rainLevel(moist, dayRate, tDay);
        target0 = (float) rainShare(dayRate, tDay);
        // the ascent: strongest in the rain areas (r₀²), weak over the cloud shield around them (twice their area), where
        // the rising air approaching the rain is brought to saturation (closure: frontal cloud shields are about twice
        // as wide as their rain, cf. the legacy cloud band); the climate's rate spread over both, its mean kept
        float occ = (float) Math.pow(clamp01((threshold(frac0, tex) - m) / 0.10f), 0.8);
        float fracShield = Math.min(0.9f, 2f * frac0);
        float asc = (float) Math.pow(clamp01((threshold(fracShield, tex) - m) / 0.10f), 0.8);
        lsRate *= (occ * occ + SHIELD_W * asc * asc) / (meanR2(frac0, tex) + SHIELD_W * meanR2(fracShield, tex));
        // the systems' cloud: overcast in their cores, broken over a wide fringe (tens of km, several
        // minutes of play), clear beyond; half cover where the old, narrower ramp had it, so the mean
        // cover stays as it was
        float cloud = clamp01(0.5f + (threshold(Math.min(0.85f, 2.2f * frac + 0.1f), tex) - 0.075f - m) / CLOUD_BAND);
        cloud = Math.max(cloud, rain);
        float synoptic = cloud;

        // warm and cold spells, rain-cooled air, and the day-night swing: wide where the air is dry
        // (deserts: about 8.5 degC either way under a clear sky, rainforest 3.5), damped by cloud, wider under
        // the long days of summer; a dry season dries the air like a desert's, a wet one keeps the climate's
        float warmN = direct ? warm.GetNoise((float) (ax / WARM_M), (float) (az / WARM_M), (float) (t / WARM_S))
                : airField((px, pz) -> warm.GetNoise((float) (px / WARM_M), (float) (pz / WARM_M), (float) (t / WARM_S)),
                wW, ax, az, bx, bz, cm);
        float spell = eqBlend
                ? (1 - wS) * Seasons.spell(dN, swing, warmN, moist, temp + season, h) + wS * Seasons.spell(dS, swing, warmN, moist, temp + season, h)
                : Seasons.spell(doy, swing, warmN, moist, temp + season, h);
        float aridity = clamp01((1200f - Math.min(precip, pEff)) / 1000f);
        float diurnal = (3.5f + 5f * aridity) * sun * day * (1f - 0.7f * cloud);
        float anomaly = spell + season - RAIN_COOLING * rain + diurnal;

        // humidity at the day's mean temperature: the climate's own, moister near rain and cloud,
        // drier in the fair weather far from the rain bands
        float rhBase = Math.max(0.3f, Math.min(0.8f, 0.30f + 0.5f * pEff / (pEff + 600f)));
        // a planet's GCM under the physical column (weather.stage.4): the air's humidity is its lowest level's (the air
        // mass flowing in), not the climate's guess
        if (gcmHumidity && !Float.isNaN(rhLow)) rhBase = Math.max(0.25f, Math.min(0.9f, rhLow));
        float dryAir = clamp01((m - threshold(Math.min(0.95f, 3f * frac + 0.2f), tex)) / 0.3f);
        float humidity = rhBase + (0.95f - rhBase) * Math.max(rain, 0.7f * cloud) - 0.3f * rhBase * dryAir;
        humidity = Math.max(0.12f, Math.min(0.97f, humidity));

        // thunderstorms: convective cells in heavy rain where it is warm and wet
        float c = direct ? cell.GetNoise((float) (ax / CELL_M), (float) (az / CELL_M), (float) (t / CELL_S))
                : airField((px, pz) -> cell.GetNoise((float) (px / CELL_M), (float) (pz / CELL_M), (float) (t / CELL_S)),
                wW, ax, az, bx, bz, cm);
        float unstable = clamp01((temp + anomaly - 10f) / 12f) * Math.max(0.3f, Math.min(1f, pEff / 1200f))
                * (1f + Math.max(0f, 20f * lift));
        float thunder = clamp01((rain - 0.4f) / 0.3f) * clamp01(c / 0.35f) * Math.min(1f, unstable);

        // wind: the steering flow plus the turn around lows (rain) and highs (fair weather)
        float e = 0.02f;
        float gx, gz;
        if (direct) {
            gx = (moisture(sx + e * MESO_M / SYNOPTIC_M, sz, st, mx + e, mz, mt) - m) / e;
            gz = (moisture(sx, sz + e * MESO_M / SYNOPTIC_M, st, mx, mz + e, mt) - m) / e;
        } else {
            double de = e * MESO_M;
            gx = (airField(moistF, wW, ax + de, az, bx + de, bz, cm) - m) / e;
            gz = (airField(moistF, wW, ax, az + de, bx, bz + de, cm) - m) / e;
        }
        float speed = (float) (2.5 + 5.0 * (us - SPEED_MIN) / (SPEED_MAX - SPEED_MIN));
        if (wW < 1) speed = Math.max(1.0f, speed);   // the calms between the trades and the westerlies
        // squalls: the rain bands and storm outflows blow harder
        float push = 3f * rain + 4f * thunder;
        // the turn round lows and highs. (-gz, gx) turns clockwise round a low seen from above with north (-z) up:
        // the south's sense. On a planet: anticlockwise in the north, clockwise in the south, none at the equator
        // (Coriolis). Off a planet the old single sense is kept, so endless worlds' weather is unchanged.
        float hs = (float) hemisphere(planetLat);
        float turn = Double.isNaN(planetLat) ? 1f : -hs;
        float wu = (float) (ux * speed) - 4f * gz * turn + push * (float) ux;
        float wv = (float) (uz * speed) + 4f * gx * turn + push * (float) uz;
        if (gcm != null) {
            // the GCM's near-surface wind, with the sub-grid turn round the textures' lows and the squalls' push
            double[] sw = gcm.surfaceWind(x, z);
            speed = (float) Math.max(0.5, Math.hypot(sw[0], sw[1]));
            wu = (float) sw[0] - 4f * gz * turn + push * (float) ux;
            wv = (float) sw[1] + 4f * gx * turn + push * (float) uz;
        } else if (!Double.isNaN(planetLat)) {
            // the surface branch of the cells: the trades and polar easterlies blow towards the equator, the
            // westerlies towards the pole (+z is south)
            wv += (float) (hs * 0.35 * speed * (1 - 2 * wW));
        }

        // --- cloud types ---
        float air = temp + anomaly;
        // the sun warming the ground: bubbles of rising air on a sunny afternoon (not in the cold,
        // not in very dry air, where the bubbles never reach their condensation level)
        float heating = clamp01(day) * clamp01((air + 2f) / 18f);
        float pm = direct ? patches.GetNoise((float) (ax / PATCH_M), (float) (az / PATCH_M), (float) (t / PATCH_S))
                : airField((px, pz) -> patches.GetNoise((float) (px / PATCH_M), (float) (pz / PATCH_M), (float) (t / PATCH_S)),
                wW, ax, az, bx, bz, cm);
        // fair-weather cumulus only where the thermals reach their condensation level: the convective boundary layer's
        // top (about 350 m at dawn, 2-3.5 km on a hot afternoon, deepest in dry climates, where the ground's heat goes
        // into the air rather than into evaporation) against the lifting condensation level, 125 m per K of the dew-point
        // depression (Espy); the air's vapour is the day-mean humidity's, so its dew point holds through the day while
        // the afternoon warms away from it. Under the LCL the thermals stay dry: a clear sky, as on most desert and many
        // continental summer afternoons. (Before, any warm afternoon with more than 28 % humidity raised cumulus.)
        float potentialCu = heating * clamp01((humidity - 0.2f) / 0.3f) * (0.18f + 0.22f * clamp01(pm + 0.5f))
                * (1f - 0.8f * shadow);
        float meanC = air - diurnal;
        float dewC = dewPointC(meanC, humidity);
        float lclM = 125f * Math.max(0f, air - dewC);
        float cblM = 350f + (1500f + 1500f * aridity) * heating;
        float fairCu = potentialCu * clamp01((cblM - lclM + 100f) / 500f);
        cloud = Math.max(cloud, fairCu);
        // the low cloud's form: steady rain from a front lifts a whole layer (nimbostratus); damp,
        // still air at night and in the morning, and cool air, spread it into stratocumulus and
        // stratus; the sun's heating and storms heap it up
        float frontal = clamp01((rain - 0.12f) / 0.4f) * (1f - clamp01(thunder * 3f));
        float layered = clamp01(cloud * 1.3f - 0.35f) * (1f - 0.75f * heating);
        float stratus = clamp01((humidity - 0.86f) / 0.08f) * clamp01(0.4f - day) * (1f - rain);
        float coolSea = clamp01((12f - air) / 14f) * clamp01(cloud * 2f - 0.4f) * (1f - heating);
        float form = Math.max(0.08f + 0.47f * Math.max(layered, coolSea), Math.max(0.92f * frontal, 0.96f * stratus));
        form *= 1f - clamp01(thunder * 2.5f);
        // the middle layer: altostratus in the shield ahead of (and over) the rain, altocumulus in
        // patches where the air aloft is moist enough. The shield and the high layer's veil reach
        // about as far beyond the rain as the low cloud's fringe: they once spread over the place
        // for 3.2 and 4.5 times its share of rain (in a climate of 700 mm or more, a veil of
        // cirrostratus over 94% of the time and a clear sky under 1%); now the systems' high cloud
        // covers savanna (900 mm) about 40% of the time, and its sky is clear about 10%, a desert's
        // (250 mm) a third
        float shield = clamp01((threshold(Math.min(0.9f, 1.8f * frac + 0.12f), tex) - m) / 0.18f);
        // the free troposphere's humidity (about 500 hPa): the GCM's where there is one; else the climate's (dry under
        // the subtropical highs, about 25 %, moister in wet climates), drier still in the sinking air of the fair
        // weather far from the systems (dryAir), and rising towards saturation over a broad fringe round them, where
        // the air ahead of the rain is lifted (a wider ramp than the shield's)
        float rhClim = 0.18f + 0.45f * pEff / (pEff + 500f);
        float near = clamp01((threshold(Math.min(0.95f, 2.6f * frac + 0.2f), tex) - m) / 0.35f);
        float rhDry = rhClim * (1f - 0.45f * dryAir);
        float rhAloft = !Float.isNaN(rhMid) ? Math.max(0.05f, Math.min(1f, rhMid)) : rhDry + (0.97f - rhDry) * near;
        // altocumulus where that air (with its sub-grid spread over the patches, +/-12 %) passes the critical humidity
        // of a layer cloud, 80 % (Sundqvist et al. 1989: cover 1 - sqrt((1 - RH) / (1 - RHc))); none in dry air aloft.
        // (Before: patches wherever the surface humidity passed 35 %, whatever the air aloft held.)
        float ac = 0.85f * sundqvist(rhAloft + 0.12f * pm, 0.8f);
        float mid = Math.max(shield * (0.55f + 0.45f * clamp01(rain * 2f)), ac);
        // the high layer: cirrus and cirrostratus further ahead still, and streaks along the jet where the air up there
        // is supersaturated over ice: at -40 to -55 degC ice saturation is reached at about 65-70 % relative humidity
        // over water (e_w/e_i about 1.45-1.6), and cirrus needs some 0-20 % of supersaturation over ice to form
        // (Kärcher & Lohmann 2002; Gierens et al. 1999: ice-supersaturated regions cover roughly 10-30 % of the upper
        // troposphere at mid-latitudes, few in the subtropics). The jet's streaks add their moisture (+/-15 %); dry
        // sinking air aloft has none. (Before: jet-noise cirrus in every climate, the main cause of never-clear skies.)
        float far = clamp01((threshold(Math.min(0.92f, 1.8f * frac + 0.15f), tex) - m) / 0.25f);
        float jet = direct ? patches.GetNoise((float) (ax / JET_M) + 31.7f, (float) (az / JET_M), (float) (t / JET_S))
                : airField((px, pz) -> patches.GetNoise((float) (px / JET_M) + 31.7f, (float) (pz / JET_M), (float) (t / JET_S)),
                wW, ax, az, bx, bz, cm);
        float rhUpper = !Float.isNaN(rhHigh) ? Math.max(0.05f, Math.min(1f, rhHigh)) : rhAloft;
        float rhIce = 1.5f * (rhUpper + 0.15f * jet);
        float ci = 0.7f * clamp01((rhIce - 1.05f) / 0.3f);
        float high = Math.max(far * 0.9f, ci);
        // wave clouds: in the lee of a high range, in a strong wind, with moist air aloft
        float lens = 0f;
        if (!Float.isNaN(ridge) && !Float.isNaN(h)) {
            lens = clamp01((ridge - 900f) / 1300f) * clamp01((ridge - h + 150f) / 700f)
                    * clamp01((speed - 3.5f) / 3.5f) * clamp01((humidity - 0.3f) / 0.3f)
                    * (1f - clamp01(rain * 2f)) * (1f - thunder);
        }
        // the air carries the weather at the steering speed, turning with the local wind
        double carry = us / speed;
        float advU = gcm != null ? (float) u[0] : (float) (wu * carry), advV = gcm != null ? (float) u[1] : (float) (wv * carry);
        return new Forcing(new Sample(rain, thunder, cloud, anomaly, diurnal, humidity, wu, wv, form, mid, high, lens,
                0f, 0f, 0f), synoptic, potentialCu, heating, advU, advV, season, seaSeason,
                new LargeScale((float) lsRate, Math.max(occ, asc), frac0, target0, (float) meanRate, rhLow, rhMid, rhHigh, omega,
                        u5, v5, u2, v2, (float) dayRate));
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    /** Layer-cloud cover at relative humidity rh with critical humidity rhc (Sundqvist et al. 1989); 0 below it. */
    static float sundqvist(float rh, float rhc) {
        if (rh <= rhc) return 0f;
        return 1f - (float) Math.sqrt(Math.max(0f, 1f - Math.min(rh, 1f)) / (1f - rhc));
    }

    /** Dew point (degC) of air at tC with relative humidity rh (Magnus, over water). */
    static float dewPointC(float tC, float rh) {
        double g = Math.log(Math.max(0.02, rh)) + 17.62 * tC / (243.12 + tC);
        return (float) (243.12 * g / (17.62 - g));
    }

    // ------------------------------------------------------------------
    // How often and how hard it rains (observed hourly statistics)
    // ------------------------------------------------------------------

    /**
     * Mean intensity (mm/h) of the hours with at least {@link #WET_MM} at 15 degC: the near-global hourly frequency
     * (Trenberth &amp; Zhang 2018: 11.0 % of the hours at 0.25 deg, 8.2 % over land; gauge-trained PPDIST, Beck et al.
     * 2020: 7.4 % of 3-hour periods over land, about a quarter fewer hours) against the land's mean precipitation
     * (GPCP, about 2.1 mm/day) gives 1.4-1.7 mm/h at a point at the ~20 degC under which most land rain falls.
     */
    static final double WET_I15 = 1.2;
    /**
     * Growth of the wet-hour intensity with the day's temperature (per K): the water a saturated column holds grows by
     * Clausius-Clapeyron's ~6-7 %/K, and rain rates with it (Trenberth et al. 2003); winter rain is lighter and more
     * frequent, summer rain heavier and rarer at the same amount (as station records show, e.g. KNMI De Bilt).
     */
    static final double WET_CC = 0.06;
    /** Threshold (mm/h) of a wet hour, as in the observations above. */
    static final double WET_MM = 0.1;
    /** Most of the hours it may rain (the wettest monsoon seasons, Trenberth &amp; Zhang's ITCZ: over 30 %). */
    static final double SHARE_CAP = 0.6;
    /**
     * Shape of the distribution of rain rates inside the rain areas: a stretched exponential (Weibull) with exponent 2/3,
     * the form Wilson &amp; Toumi (2005) derive for heavy rain from the product of moisture, ascent and efficiency.
     */
    static final double WEIBULL_K = 2.0 / 3.0;
    /** Rate (mm/h) of rain level 1: the contract rain = sqrt(P / 8 mm/h); heavier rain is shown as level 1. */
    static final double P_TOP = 8.0;

    /** Mean rate (mm/h) of a wet hour on a day of mean temperature tDay (degC). */
    public static double wetIntensity(double tDay) {
        double t = Double.isNaN(tDay) ? 10.0 : Math.max(-15.0, Math.min(30.0, tDay));
        return WET_I15 * Math.exp(WET_CC * (t - 15.0));
    }

    /** Share of the hours with at least 0.1 mm/h at a mean rate (mm/h) on a day of mean temperature tDay. */
    public static double rainShare(double rate, double tDay) {
        return rate > 0 ? Math.min(SHARE_CAP, rate / Math.max(LAM_G[LAM_MIN], wetIntensity(tDay))) : 0.0;
    }

    /** log λ (mm/h) of the Weibull scale for the table below. */
    private static final double LAM_LO = Math.log(0.02), LAM_HI = Math.log(40.0);
    private static final int LAM_N = 240;
    /** G(λ) = E[min(X, P_TOP)] / P(X ≥ WET_MM): the mean wet-hour rate a scale λ gives (the rising branch). */
    private static final double[] LAM_G = new double[LAM_N + 1];
    /** E[min(X, P_TOP)]: the mean rate (mm/h) over a rain area of scale λ, its nearly dry parts included. */
    private static final double[] LAM_E = new double[LAM_N + 1];
    /** Most of the field that rain areas may cover. */
    private static final double AREA_MAX = 0.9;
    private static final int LAM_MIN;

    static {
        int best = 0;
        for (int i = 0; i <= LAM_N; i++) {
            double lam = Math.exp(LAM_LO + (LAM_HI - LAM_LO) * i / LAM_N);
            double mean = 0, n = 400;
            for (int j = 0; j < n; j++) {   // E[min(X, c)] = ∫0^c S, in steps that are fine where the rates are small
                double v = (j + 0.5) / n;
                mean += survive(P_TOP * v * v * v, lam) * 3 * P_TOP * v * v / n;
            }
            LAM_E[i] = mean;
            LAM_G[i] = mean / Math.max(1e-300, survive(WET_MM, lam));
            if (LAM_G[i] < LAM_G[best]) best = i;
        }
        LAM_MIN = best;
    }

    private static double survive(double x, double lam) {
        return Math.exp(-Math.pow(x / lam, WEIBULL_K));
    }

    private static double mean(double k) {
        int i = Math.min(LAM_N - 1, (int) k);
        return LAM_E[i] + (LAM_E[i + 1] - LAM_E[i]) * (k - i);
    }

    /** Where in a rising table a value stands: its index and the way to the next one, from {@code lo} on. */
    private static double seek(double[] of, double v, int lo) {
        int hi = LAM_N;
        if (v <= of[lo]) return lo;
        if (v >= of[hi]) return hi;
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (of[mid] < v) lo = mid;
            else hi = mid;
        }
        return lo + (v - of[lo]) / (of[hi] - of[lo]);
    }

    /** Share of the moving field below m (the inverse of the quantile table). */
    private float below(float m, boolean tex) {
        float[] q = tex ? fineTex : fine;
        if (m <= q[0]) return 0f;
        if (m >= q[FINE_N]) return 1f;
        int lo = 0, hi = FINE_N;
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (q[mid] <= m) lo = mid;
            else hi = mid;
        }
        float d = q[hi] - q[lo];
        double k = lo + (d > 0 ? (m - q[lo]) / d : 0f);
        return (float) ((k / FINE_N) * (k / FINE_N));
    }

    /**
     * Rain level (0..1, rain = sqrt(P / 8 mm/h)) where the share u of the moving field is moister ({@link #below}): the rate (mm/h) falls on the share of the moving field
     * with the lowest moisture, sized so that the hours of at least 0.1 mm/h are rate / wetIntensity of the observed
     * share; inside, the rate grows from nothing at the edge to the cores along the Weibull quantiles (the field's
     * moisture ranks the place within the rain area). The area is the one that gives the rate as its mean over the field;
     * where that would be more than {@link #AREA_MAX} of it (a wet month in the cold, whose rain is light), it rains
     * harder instead. So the long-run total is the climate's (P = moisture convergence + evaporation), wet or dry, warm or cold.
     */
    private static float rainLevel(double u, double rate, double tDay) {
        if (!(rate > 1e-6)) return 0f;
        double k = seek(LAM_G, rate / rainShare(rate, tDay), LAM_MIN), area = rate / mean(k);
        if (area > AREA_MAX) {
            area = AREA_MAX;
            k = seek(LAM_E, rate / area, 0);
        }
        double lam = Math.exp(LAM_LO + (LAM_HI - LAM_LO) * k / LAM_N);
        if (u >= area) return 0f;
        double p = lam * Math.pow(-Math.log(Math.max(1e-6, u / area)), 1.0 / WEIBULL_K);
        return (float) Math.sqrt(Math.min(P_TOP, p) / P_TOP);
    }

    /**
     * The climatological surface wind of this model (m/s, x east, z south): the mean over many epochs of the steering
     * flow's direction times the surface speed {@link #sample} gives it, before the turns around lows and highs, which
     * average out. Read-only; for maps of the prevailing wind.
     */
    public double[] prevailingWind(int epochs) {
        double su = 0, sv = 0;
        for (long k = 0; k < epochs; k++) {
            double[] u = steer(k);
            double us = Math.hypot(u[0], u[1]);
            double speed = 2.5 + 5.0 * (us - SPEED_MIN) / (SPEED_MAX - SPEED_MIN);
            su += u[0] / Math.max(1e-6, us) * speed;
            sv += u[1] / Math.max(1e-6, us) * speed;
        }
        return new double[]{su / Math.max(1, epochs), sv / Math.max(1, epochs)};
    }

    // ------------------------------------------------------------------
    // The past weather of one place (the snowpack's history, weather.snow)
    // ------------------------------------------------------------------

    /**
     * What {@link #past} needs of a place, worked out once: world metres, its climate (mean annual precipitation mm and
     * temperature degC at the ground elevation h), seasonal half-range (K), rain regime and the sun's effective latitude.
     */
    public record Place(double x, double z, float precip, float temp, float h, float amplitude, float regime, float phi) {
    }

    /** The place at world metres (x, z) with this climate (NaN where unknown, as in {@link #forcing}). */
    public static Place place(double x, double z, float precip, float temp, float h, float tStd, float pCv) {
        if (Float.isNaN(precip)) precip = 700f;
        if (Float.isNaN(temp)) temp = 10f;
        float ac = Seasons.climateAmplitude(tStd, temp, precip, h), t0 = Seasons.t0(temp, h);
        double lat = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.latitudeAtMetres(z);
        float[] land = LandWind.at(x, z);
        return new Place(x, z, precip, temp, h, ac, Seasons.regime(t0, ac, precip, temp, pCv, land[0], land[1]),
                Double.isNaN(lat) ? Seasons.phiEff(t0, ac) : (float) Math.abs(lat));
    }

    /** Game seconds in a model year: times before the world began are read this many whole years later. */
    private static final double YEAR_S = 365.0 * 1200.0;

    /**
     * Rain and temperature of {@link #forcing} at a place and game second t, for many moments at one place (the
     * snowpack runs a winter of them): the same moving systems, seasons and spells, without the terrain's effect on the
     * cloud, without the fields nothing on the ground needs, and never from a planet's GCM, which only knows its present.
     * Any thread; t may be negative.
     *
     * @param day phase of the day-night swing at the place's own time of day then ({@link SolarTime#dayPhase})
     * @param doy day of the year of the calendar
     * @param out {rain level 0..1, temperature departure from the annual mean (K, day-night swing included), the
     *            day-night part, cloud of the systems 0..1}
     */
    public void past(Place p, double t, float day, double doy, float[] out) {
        if (t < 0) t += Math.ceil(-t / YEAR_S) * YEAR_S;
        final double x = p.x, z = p.z;
        double[] d = displacement(t);
        if (systemSpeedup != 1.0) d = new double[]{d[0] * systemSpeedup, d[1] * systemSpeedup};
        final double lat = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.latitudeAtMetres(z);
        final double doyCal = doy;
        doy = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.seasonDoy(doy, z);
        final boolean eqBlend = !Double.isNaN(doy) && !Double.isNaN(lat) && Math.abs(lat) < 8;
        final float wS = eqBlend ? (float) com.github.xandergos.terraindiffusionmc.world.WorldPlanet.southWeight(lat) : 0f;
        final double dN = doyCal, dS = eqBlend ? (doyCal + 182.5) % 365.0 : doyCal;
        float season = 0f, sP = 1f, sPN = 1f, sPS = 1f, sun = 1f;
        if (eqBlend) {
            season = (1 - wS) * Seasons.tempOffset(dN, p.amplitude) + wS * Seasons.tempOffset(dS, p.amplitude);
            sPN = Seasons.precipFactor(dN, p.regime);
            sPS = Seasons.precipFactor(dS, p.regime);
            sP = (1 - wS) * sPN + wS * sPS;
            sun = (1 - wS) * Seasons.sunFactor(dN, p.phi) + wS * Seasons.sunFactor(dS, p.phi);
        } else if (!Double.isNaN(doy)) {
            season = Seasons.tempOffset(doy, p.amplitude);
            sP = Seasons.precipFactor(doy, p.regime);
            sun = Seasons.sunFactor(doy, p.phi);
        }
        float frac = Math.max(0.02f, Math.min(0.45f, 0.02f + 0.16f * p.precip / 800f));
        frac = Math.max(0.005f, Math.min(Seasons.FRAC_CAP, frac));
        if (eqBlend) frac = (1 - wS) * Seasons.rainFraction(frac, sPN, p.regime) + wS * Seasons.rainFraction(frac, sPS, p.regime);
        else if (!Double.isNaN(doy)) frac = Seasons.rainFraction(frac, sP, p.regime);
        final double rate = p.precip * sP / 8766.0, tDay = p.temp + season;

        double ax = x - d[0], az = z - d[1];
        final float st = (float) (t / SYNOPTIC_S), mt = (float) (t / MESO_S), wt = (float) (t / WARM_S);
        float m, warmN;
        if (Double.isNaN(lat)) {
            m = moisture((float) (ax / SYNOPTIC_M), (float) (az / SYNOPTIC_M), st, (float) (ax / MESO_M), (float) (az / MESO_M), mt);
            warmN = warm.GetNoise((float) (ax / WARM_M), (float) (az / WARM_M), wt);
        } else {
            double w = westerlyWeight(lat), bx = x + d[0] + EASTERLY_OFFSET_M, bz = z - d[1];
            double cm = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.periodMetres();
            m = airField((px, pz) -> moisture((float) (px / SYNOPTIC_M), (float) (pz / SYNOPTIC_M), st,
                    (float) (px / MESO_M), (float) (pz / MESO_M), mt), w, ax, az, bx, bz, cm);
            warmN = airField((px, pz) -> warm.GetNoise((float) (px / WARM_M), (float) (pz / WARM_M), wt), w, ax, az, bx, bz, cm);
        }
        double moist = below(m, false);
        float rain = rainLevel(moist, rate, tDay);
        float cloud = clamp01(0.5f + (threshold(Math.min(0.85f, 2.2f * frac + 0.1f), false) - 0.075f - m) / CLOUD_BAND);
        cloud = Math.max(cloud, rain);
        float spell = eqBlend
                ? (1 - wS) * Seasons.spell(dN, p.amplitude, warmN, moist, p.temp + season, p.h) + wS * Seasons.spell(dS, p.amplitude, warmN, moist, p.temp + season, p.h)
                : Seasons.spell(doy, p.amplitude, warmN, moist, p.temp + season, p.h);
        float aridity = clamp01((1200f - Math.min(p.precip, p.precip * sP)) / 1000f);
        float diurnal = (3.5f + 5f * aridity) * sun * day * (1f - 0.7f * cloud);
        out[0] = rain;
        out[1] = spell + season - RAIN_COOLING * rain + diurnal;
        out[2] = diurnal;
        out[3] = cloud;
    }
}
