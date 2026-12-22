package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;

/**
 * The seasons of the current (legacy) weather model: a yearly cycle of temperature, rain and
 * sunshine at every place, from the climate the terrain model gives each 7.7 km cell. Pure Java,
 * stateless apart from one scale setting, safe from any thread.
 *
 * <p><b>One hemisphere.</b> The world has no latitude: everywhere January is midwinter and July
 * midsummer, as the calendar says. How strong the seasons are comes from the climate itself:
 * <ul>
 *   <li><b>Temperature.</b> The terrain model's {@code tempStd} channel is WorldClim's BIO4, the
 *   standard deviation of the 12 monthly mean temperatures (x100). For a sine-shaped year the
 *   half-range of the daily mean is about 1.43 BIO4/100, in endless worlds corrected for the terrain model's bias
 *   ({@link #climateAmplitude}): some 13 K in a continental interior, 9-10 K around the Mediterranean
 *   and in hot deserts, 8 K on a wet temperate coast, about 1 K in the wet tropics. The coldest day
 *   comes 27 days after the winter solstice in continental climates, up to 37 days in maritime and
 *   tropical ones; the sea surface has its own, smaller cycle from its warmth, coldest in early March.</li>
 *   <li><b>Rain.</b> The {@code precipStd} channel is BIO15, the coefficient of variation (%) of
 *   the monthly totals: how seasonal the rain is, not when it falls. When it falls comes from the
 *   other channels, by thresholds fitted to weather stations ({@link Rule}): winter rain where it is
 *   seasonal, warm-temperate and not too continental (Mediterranean; on planets only at the latitudes
 *   the storm tracks reach in winter alone, but then on wet mountains too), summer rain where it is warm
 *   (monsoon, savanna) and, the more continental the year, elsewhere (summer showers), rain around the turn
 *   of the year in oceanic climates. The regimes blend smoothly; the factor has a yearly mean of 1 and
 *   {@link #rainFraction} keeps the year's mean share of rainy time, so the annual totals of the climate
 *   stay about as they were.</li>
 *   <li><b>Sun.</b> An effective latitude, from the sea-level temperature and the amplitude, makes
 *   summer days hotter and winter days flatter (the day-night swing), and places the sun
 *   (the climate sun, {@code SunModel}: day length, polar day and night, twilight).</li>
 * </ul>
 */
public final class Seasons {
    private Seasons() {}

    /** Scale of the temperature seasons (config {@code weather.seasons.scale}, 0..2; 1 = the climate's own). */
    private static volatile float scale = 1f;

    /** Fallback amplitude (K) where the climate is not known, and fallback BIO15 (%). */
    static final float DEFAULT_AMPLITUDE = 8f, DEFAULT_CV = 40f;

    public static void setScale(double s) {
        scale = Double.isNaN(s) ? 1f : (float) Math.max(0.0, Math.min(2.0, s));
    }

    public static float scale() {
        return scale;
    }

    static float sm(float x, float a, float b) {
        float t = Math.max(0f, Math.min(1f, (x - a) / (b - a)));
        return t * t * (3f - 2f * t);
    }

    // ------------------------------------------------------------------
    // Temperature
    // ------------------------------------------------------------------

    /** Humidity index P/PET of a climate: annual precipitation (mm) over HydroNetwork's PET at mean temperature t. */
    public static float humidityIndex(float p, float t) {
        return p / Math.max(60f, 350f + 45f * t);
    }

    /** Half-range (K) of the daily mean over a sine-shaped year for each K of SD of its 12 monthly means. */
    private static final float DAYS_PER_SD = 1.431f;

    /**
     * How strong the seasons of a place are, where that is known: the SD (K) of its 12 monthly mean temperatures on a
     * planet. A planet's climate is its own; PlanetMap#correction puts it back after the terrain model, so the model's
     * error is no longer in it and must not be taken off again. NaN in endless worlds (and where {@code sd} is), whose
     * channel still holds that error: there the weather takes it off in {@link #climateAmplitude}, the biomes and
     * plants in {@code BiomeClassifier.correctedSeasonality}. Both ask here first, so on a planet the weather, the snow,
     * the biomes and the plants have the same warmest and coldest month.
     *
     * @param sd the climate's channel (BIO4 / 100, K)
     */
    public static float ownSd(float sd) {
        return WorldPlanet.active() && !Float.isNaN(sd) ? Math.max(0.4f, sd) : Float.NaN;
    }

    /**
     * The climate's own half-range (K) of the daily mean temperature over the year, before the config scale: from
     * BIO4 tStd (SD of the monthly means x100, NaN where unknown). On a planet that is the planet's own value
     * ({@link #ownSd}); in endless worlds the terrain model's bias is taken out. The model's
     * SD falls about 0.33 K per K of mean temperature whatever the rain (14 K below -10 degC, 7.6 at 10-15, 4.7-5.0
     * above 26): about right in cold and temperate climates, 3-4 K too high in the wet tropics (Earth 0.5-2) and too
     * low in hot deserts (Earth 5-8). So:
     * <ul>
     *   <li>warm and humid (sea-level mean 20-25 degC and up, P/PET 0.7-1.4 and up): down to 0.15 of it, so
     *   rainforests stay nearly flat and monsoon coasts keep a few K;</li>
     *   <li>hot and arid (P/PET under 0.25-0.5): up to 1.4x, but never a warmest month's mean above 38 degC
     *   (Earth's hottest);</li>
     *   <li>wet temperate (P/PET 0.8-1.5, mean 4-8 degC and up, not warm): down to 0.65x, Earth's oceanic climates.</li>
     * </ul>
     *
     * @param t    mean annual temperature at the ground (degC), NaN: 10
     * @param p    annual precipitation (mm), NaN: 700
     * @param elev ground elevation (m), NaN: 0
     */
    public static float climateAmplitude(float tStd, float t, float p, float elev) {
        float own = ownSd(tStd / 100f);
        if (!Float.isNaN(own)) return Math.min(30f, DAYS_PER_SD * own);
        if (Float.isNaN(t)) t = 10f;
        if (Float.isNaN(p)) p = 700f;
        float raw = Float.isNaN(tStd) ? DEFAULT_AMPLITUDE : DAYS_PER_SD * Math.max(0f, tStd) / 100f;
        float warm = sm(t0(t, elev), 20f, 25f), hi = humidityIndex(p, t);
        float a = raw * (1f - 0.85f * warm * sm(hi, 0.7f, 1.4f))
                * (1f - 0.35f * sm(hi, 0.8f, 1.5f) * sm(t, 4f, 8f) * (1f - warm));
        float boost = 1f + 0.4f * warm * (1f - sm(hi, 0.25f, 0.5f));
        if (boost > 1f) a = Math.max(a, Math.min(a * boost, 38f - t));
        return Math.max(0.2f, Math.min(30f, a));
    }

    /** Day of the year (0 = 1 Jan) of the coldest day: 27 days after the winter solstice inland, 37 by the sea. */
    public static float coldestDoy(float a) {
        return (355f + 27f + 10f * (1f - sm(a, 4f, 10f))) % 365f;
    }

    /**
     * The day's mean temperature against the annual mean (degC) on land, day of the year doy (NaN: no seasons), for a
     * climate amplitude ac ({@link #climateAmplitude}, before the config scale). Mean 0 over the year.
     */
    public static float tempOffset(double doy, float ac) {
        if (Double.isNaN(doy)) return 0f;
        float a = Math.min(30f, ac * scale);
        return a <= 0f ? 0f : (float) (a * Season.annualShape(doy, coldestDoy(ac)));
    }

    /** Coldest day of the sea surface: 3 March (warmest early September), some 40 days after the land. */
    static final float SEA_COLDEST_DOY = 62f;

    /**
     * The same at the sea surface, from the sea's own mean temperature tSea (degC). The terrain model's seasonality is
     * a land climate's and means nothing over the sea, so the sea's half-range comes from its warmth alone: 0.7 K in
     * the tropics, about 4 K at 18 degC, at most 5.5 K (Earth's mid-latitude and enclosed seas 3-6 K).
     */
    public static float seaOffset(double doy, float tSea) {
        if (Double.isNaN(doy)) return 0f;
        float a = Math.max(0.7f, Math.min(5.5f, 0.45f * (27f - (Float.isNaN(tSea) ? 15f : tSea)))) * scale;
        return a <= 0f ? 0f : (float) (a * Season.annualShape(doy, SEA_COLDEST_DOY));
    }

    /** Sea-level equivalent of a mean annual temperature at a ground elevation (m). */
    public static float t0(float t, float elev) {
        return t + 0.0065f * Math.max(0f, Float.isNaN(elev) ? 0f : elev);
    }

    /**
     * Effective latitude (degrees, 0..90) of a place, for the sun only: from its sea-level mean temperature and its
     * seasonal amplitude ({@link #climateAmplitude}). Polar climates come out near their true latitude (from rough
     * station normals: Eureka 80°N about 80°, Alert 82°N 77°, Utqiagvik 71°N 69°, Vostok 78°S 89°); very continental
     * subarctic ones run high (Yakutsk 62°N about 71°), maritime ones low (Tromsø 70°N about 48°). Up to 2026-12 it
     * stopped at 70°, which cut the polar night to 55 days.
     */
    public static float phiEff(float t0, float a) {
        float pt = 62f - 1.9f * t0, pa = (float) (66.0 * (1.0 - StrictMath.exp(-a / 9.0)));
        return Math.max(0f, Math.min(90f, 0.5f * pt + 0.5f * pa));
    }

    /** cos of the season: 1 at the summer solstice (21 June), -1 at the winter solstice. */
    private static double summer(double doy) {
        return Math.cos(2 * Math.PI * (doy - 172.0) / Season.DAYS_PER_YEAR);
    }

    /**
     * Factor on the day-night swing: longer days and a higher sun in summer, up to +30% far from the equator; short
     * winter days with a low sun take up to 70% of it away from 50-70 degrees (the polar night has almost none).
     */
    public static float sunFactor(double doy, float phi) {
        if (Double.isNaN(doy)) return 1f;
        double c = summer(doy);
        return (float) (1.0 + 0.3 * sm(phi, 0f, 60f) * c - 0.4 * sm(phi, 30f, 65f) * Math.max(0.0, -c));
    }

    /** Standard deviation of the noise the warm and cold spells come from ({@code WeatherModel.warm}). */
    private static final float WARM_SD = 0.3243f;
    /** A share that is evenly spread over -1..1 has a standard deviation of 1 / sqrt(3). */
    private static final double SQRT3 = Math.sqrt(3);

    /**
     * How far the days of a month stray from its mean (standard deviation, K): 1 K in the wet tropics, some 3 K in a mild
     * climate, 6-7 K in a Siberian winter. Winds bring air from colder and from warmer places, and those differ the more
     * the greater the year's own swing is, in the cold and in winter. Fitted to 564 stations of GHCN-Daily (three quarters
     * of the spread between their months, in regions left out as well); the month's own rise or fall is not in it, and the
     * level is raised by 7 % for what the hours of a day even out.
     *
     * @param mean the day's mean temperature (degC)
     * @param a    half-range (K) of the year ({@link #climateAmplitude})
     */
    static float swing(double doy, float mean, float a) {
        double year = Math.max(0f, a), s = 1.05 * Math.exp(0.489 * Math.log1p(year) - 0.0117 * Math.max(-35f, Math.min(35f, mean)));
        return (float) (s * (1.0 - 0.13 * summer(doy) * Math.min(1.0, year / 10)));
    }

    /**
     * How closely warm spells go with moist air: not at all from 15 degC up, by 0.6 at most in the cold. There it snows
     * and rains when mild air comes in, for only that brings the water: at -20 degC precipitation falls on days 4 K milder
     * than their month, at 0 degC on slightly milder ones, in warm countries on cooler ones, which the rain's own cooling
     * accounts for (the same stations).
     */
    static float mildRain(float mean) {
        return Math.max(0f, Math.min(0.6f, 0.0155f * (15f - mean)));
    }

    /**
     * The warm or cold spell (K) of a place and moment: {@link #swing} strong, tied to the moist air by {@link #mildRain}.
     * A hot summer's upside is damped, so the hottest climates do not reach beyond Earth's record heat.
     *
     * @param a    half-range (K) of the year ({@link #climateAmplitude})
     * @param warm the spells' own noise
     * @param dry  share of the weather that is moister than this moment (0: the wettest)
     * @param mean the day's mean temperature without the spell (degC)
     */
    public static float spell(double doy, float a, float warm, double dry, float mean) {
        float tied = mildRain(mean);
        double n = Math.sqrt(1f - tied * tied) * warm / WARM_SD + tied * SQRT3 * (1.0 - 2.0 * dry);
        if (Double.isNaN(doy)) return (float) (6f * WARM_SD * n);
        float s = (float) (n * swing(doy, mean, a));
        return s > 0f ? s * (1f - 0.5f * sm(mean, 28f, 36f)) : s;
    }

    // ------------------------------------------------------------------
    // Precipitation
    // ------------------------------------------------------------------

    /**
     * When the rain falls, told from the climate's yearly numbers: how far a place belongs to each of five rain regimes
     * (from {@code ..0} to {@code ..1} of a quantity, smoothly) and the wettest day of each. Every number is fitted to the
     * mean months of 564 weather stations over the whole Earth (GHCN-Daily, the southern ones half a year on), each kind
     * of climate weighed by the root of its number of stations.
     *
     * @param medT0 winter rain (Mediterranean, and mountains above it): sea-level mean temperature, degC, from
     * @param medHot0 and up to
     * @param medHi0 not wetter than (P/PET)
     * @param medA0 half-range of the temperature below (K)
     * @param medCv0 uneven rain (CV of the monthly totals)
     * @param medLat0 latitude (deg), poleward of
     * @param medFar0 and equatorward of
     * @param aridHi0 warm deserts: drier than, and warmer than {@code aridT}
     * @param monT0 summer rain of warm countries: warmer than, uneven (Cv), wetter than (Hi)
     * @param contA0 summer rain inland: half-range of the temperature above
     * @param med wettest day of the year of each regime; mar: of what is left, the maritime climates
     */
    private record Rule(float medT0, float medT1, float medHot0, float medHot1, float medHi0, float medHi1, float medA0, float medA1,
                        float medCv0, float medCv1, float medLat0, float medLat1, float medFar0, float medFar1,
                        float aridHi0, float aridHi1, float aridT0, float aridT1, float monT0, float monT1, float monCv0, float monCv1,
                        float monHi0, float monHi1, float contA0, float contA1, float med, float arid, float mon, float cont, float mar) {
    }

    /** Endless worlds: no latitude to go by. */
    private static final Rule ANYWHERE = new Rule(15.3f, 16.5f, 21.2f, 25.4f, 0.74f, 0.94f, 14.7f, 16.1f, 0.30f, 0.57f, -2f, -1f, 91f, 92f,
            -0.08f, 0.30f, 19.6f, 27.9f, 20.2f, 23.1f, -0.21f, 0.65f, -0.09f, 0.05f, 2.9f, 18.8f,
            23f, 31f, 210f, 208f, 355f);
    /**
     * Planets: rain comes in winter where the storm tracks reach in winter only, between 28-34 and 44-52 degrees, however
     * wet the year is.
     */
    private static final Rule BY_LATITUDE = new Rule(15.6f, 16.6f, 28.1f, 29.7f, 1.44f, 1.68f, 14.1f, 16.2f, -0.00f, 0.67f, 27.6f, 33.6f, 43.5f, 51.5f,
            -0.12f, 0.20f, 12.5f, 18.2f, 18.6f, 24.2f, -0.19f, 0.65f, 0.03f, 0.18f, 3.9f, 17.5f,
            26f, 154f, 210f, 209f, 344f);
    /** kappa of exp(kappa cos) whose 12 monthly totals have a CV of i/100, and that shape's yearly mean. */
    private static final double[] KAPPA = new double[301], NORM = new double[301];

    /** Lowest share of the time it rains in a dry season, and the highest without seasons (and in a mean season). */
    static final float FRAC_FLOOR = 0.002f, FRAC_CAP = 0.7f;
    /** Steps of the table of gains: the share of the time it rains without seasons, FRAC_CAP (j/steps)^2. */
    private static final int GAIN_STEPS = 35;
    /**
     * GAIN[i][j]: the factor on the seasonal share that keeps the year's mean of the clamped share
     * ({@link #rainFraction}) at the share without seasons, FRAC_CAP (j / GAIN_STEPS)^2, for the shape of CV i/100. Where
     * the wet season saturates (a monsoon) the dry season takes the rest; where the floor adds rain (a desert's dry
     * season) the wet season gives it back.
     */
    private static final float[][] GAIN = new float[301][GAIN_STEPS + 1];

    static {
        for (int i = 0; i <= 300; i++) {
            double cv = i / 100.0, lo = 0, hi = 30;
            for (int it = 0; it < 60; it++) {
                double mid = 0.5 * (lo + hi);
                if (cvOf(mid) < cv) lo = mid;
                else hi = mid;
            }
            KAPPA[i] = 0.5 * (lo + hi);
            double s = 0;
            for (int d = 0; d < 365; d++) s += Math.exp(KAPPA[i] * Math.cos(2 * Math.PI * (d + 0.5) / 365.0));
            NORM[i] = s / 365.0;
        }
        final int days = 73;   // every fifth day: the shapes are smooth
        double[] e = new double[days];
        for (int i = 0; i <= 300; i++) {
            for (int d = 0; d < days; d++) e[d] = Math.exp(KAPPA[i] * Math.cos(2 * Math.PI * (d + 0.5) / days)) / NORM[i];
            for (int j = 1; j <= GAIN_STEPS; j++) {
                double q = j / (double) GAIN_STEPS, f = FRAC_CAP * q * q, glo = 0.05, ghi = 60;
                for (int it = 0; it < 40; it++) {
                    double g = Math.sqrt(glo * ghi), mean = 0;
                    for (int d = 0; d < days; d++) mean += clampFrac(g * f * e[d], e[d]);
                    if (mean / days < f) glo = g;
                    else ghi = g;
                }
                GAIN[i][j] = (float) Math.sqrt(glo * ghi);
            }
            GAIN[i][0] = GAIN[i][1];
        }
    }

    /** Highest share of the time it rains for a seasonal factor sP: a monsoon's wet season may rain most of the time. */
    private static double capOf(double sP) {
        double t = Math.max(0.0, Math.min(1.0, sP - 1.0));
        return FRAC_CAP + 0.15 * t * t * (3 - 2 * t);
    }

    private static double clampFrac(double v, double sP) {
        return Math.max(FRAC_FLOOR, Math.min(capOf(sP), v));
    }

    /** CV of the 12 monthly totals (per day of month) of exp(k cos) over the year. */
    private static double cvOf(double k) {
        double[] m = new double[12];
        for (int d = 0; d < 365; d++) m[Season.monthOfDoy(d)] += Math.exp(k * Math.cos(2 * Math.PI * (d + 0.5) / 365.0));
        double sum = 0;
        for (int i = 0; i < 12; i++) {
            m[i] = m[i] / Season.monthLength(i);
            sum += m[i];
        }
        double mean = sum / 12, var = 0;
        for (double x : m) var += (x - mean) * (x - mean);
        return Math.sqrt(var / 12) / mean;
    }

    /**
     * The rain regime of a place, packed as {@code phase + 1000 * round(cvEff * 100)}: the wettest day of the year
     * (0..365) and the effective CV of the monthly totals (mixed regimes cancel to a flatter year).
     *
     * @param t0    sea-level equivalent mean temperature (degC)
     * @param a     temperature amplitude (K) at scale 1 ({@link #climateAmplitude})
     * @param p     annual precipitation (mm)
     * @param t     mean temperature at the ground (degC)
     * @param cvPct BIO15 (%), NaN where unknown
     * @param lat   latitude (deg, either sign), NaN in endless worlds
     */
    public static float regime(float t0, float a, float p, float t, float cvPct, double lat) {
        Rule r = Double.isNaN(lat) ? ANYWHERE : BY_LATITUDE;
        float cv = Float.isNaN(cvPct) ? DEFAULT_CV / 100f : Math.max(0f, Math.min(2.5f, cvPct / 100f));
        float hi = humidityIndex(p, t), pole = Double.isNaN(lat) ? 45f : (float) Math.abs(lat);
        float wMed = sm(t0, r.medT0, r.medT1) * (1f - sm(t0, r.medHot0, r.medHot1)) * (1f - sm(hi, r.medHi0, r.medHi1))
                * (1f - sm(a, r.medA0, r.medA1)) * sm(cv, r.medCv0, r.medCv1)
                * sm(pole, r.medLat0, r.medLat1) * (1f - sm(pole, r.medFar0, r.medFar1));
        float wArid = (1f - wMed) * (1f - sm(hi, r.aridHi0, r.aridHi1)) * sm(t0, r.aridT0, r.aridT1);
        float wMon = sm(t0, r.monT0, r.monT1) * sm(cv, r.monCv0, r.monCv1) * sm(hi, r.monHi0, r.monHi1) * (1f - wMed) * (1f - wArid);
        float wCont = sm(a, r.contA0, r.contA1) * (1f - wMed) * (1f - wMon) * (1f - wArid);
        float wMar = Math.max(0f, 1f - wMed - wArid - wMon - wCont);
        double c = wMed * cosD(r.med) + wArid * cosD(r.arid) + wMon * cosD(r.mon) + wCont * cosD(r.cont) + wMar * cosD(r.mar);
        double s = wMed * sinD(r.med) + wArid * sinD(r.arid) + wMon * sinD(r.mon) + wCont * sinD(r.cont) + wMar * sinD(r.mar);
        double mag = Math.min(1.0, Math.hypot(c, s));
        double ph = Math.atan2(s, c) * 365.0 / (2 * Math.PI);
        if (ph < 0) ph += 365;
        int cvi = (int) Math.round(Math.min(3.0, cv * mag) * 100.0);
        return (float) (Math.min(364.9, ph) + 1000.0 * cvi);
    }

    public static float regimePhase(float regime) {
        return regime % 1000f;
    }

    public static float regimeCv(float regime) {
        return (float) Math.floor(regime / 1000f) / 100f;
    }

    private static double cosD(float doy) {
        return Math.cos(2 * Math.PI * doy / 365.0);
    }

    private static double sinD(float doy) {
        return Math.sin(2 * Math.PI * doy / 365.0);
    }

    /** Seasonal factor on the share of the time it rains, day of the year doy: yearly mean 1. */
    public static float precipFactor(double doy, float regime) {
        if (Double.isNaN(doy)) return 1f;
        int i = Math.max(0, Math.min(300, (int) Math.floor(regime / 1000f)));
        float phase = regime - 1000f * i;
        return (float) (Math.exp(KAPPA[i] * Math.cos(2 * Math.PI * (doy - phase) / 365.0)) / NORM[i]);
    }

    /**
     * The share of the time it rains on day doy, from the share without seasons (frac, clamped to the floor and
     * {@link #FRAC_CAP} as without seasons), the seasonal factor sP ({@link #precipFactor}) and the regime: the factor
     * moves the rain within the year, a monsoon's wet season may rain up to 85% of the time, a dry season down to
     * {@link #FRAC_FLOOR}, and the gain table keeps the year's mean at frac, so the annual totals stay the climate's.
     */
    public static float rainFraction(float frac, float sP, float regime) {
        int i = Math.max(0, Math.min(300, (int) Math.floor(regime / 1000f)));
        float x = (float) Math.sqrt(Math.max(0f, Math.min(1f, frac / FRAC_CAP))) * GAIN_STEPS;
        int j = Math.min(GAIN_STEPS - 1, (int) x);
        float w = x - j, g = GAIN[i][j] + (GAIN[i][j + 1] - GAIN[i][j]) * w;
        return (float) clampFrac(g * frac * sP, sP);
    }
}
