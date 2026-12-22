package com.github.xandergos.terraindiffusionmc.weather;

/**
 * When in the year the rain falls, told from a climate's yearly numbers. A place belongs partly to each of five kinds of
 * year, each with its wettest day; how far is a multinomial logistic function of its sea-level temperature, the half-range
 * of its temperature, its humidity and the unevenness of its rain, and on planets of how much land the winds from the west
 * and from the east have come over ({@link LandWind}): storms from the west bring the west sides of the continents their
 * rain in winter, the summer monsoon the east sides.
 *
 * <p>Fitted to the mean months of 901 weather stations over the whole Earth (GHCN-Daily, the southern ones half a year
 * on; each kind of climate weighed by the root of its number of stations). Judged by leaving out whole blocks of 10
 * degrees, a tenth of the stations at a time.
 */
final class RainSeason {
    private RainSeason() {
    }

    /** Weights of 1, T, A, H, V, TT, AA, HH, TA, TV, AV, W, E (see {@link #regime}) for the first four kinds; the fifth has none. */
    private static final float[][] PLANET = {
            {1.347f, 2.835f, 0.980f, 0.589f, -0.952f, -3.876f, -0.524f, -0.014f, 0f, 0f, 0f, -3.733f, 0.660f},
            {-3.286f, 1.371f, 2.502f, -0.104f, -0.137f, -1.141f, -2.182f, -0.284f, 0f, 0f, 0f, 1.807f, 6.591f},
            {2.414f, -1.240f, 0.961f, 0.880f, 0.414f, 0.816f, 0.673f, -0.255f, 0f, 0f, 0f, 2.692f, -0.223f},
            {1.203f, -3.500f, -1.518f, 0.663f, -0.355f, 0.441f, 1.142f, -0.086f, 0f, 0f, 0f, 2.878f, -0.412f}
    }, ENDLESS = {
            {2.309f, 1.848f, -3.154f, 0.135f, 2.893f, -4.257f, -1.601f, 0.189f, 1.776f, -2.294f, -0.329f, 0f, 0f},
            {-0.435f, 0.737f, 2.762f, -0.130f, 0.914f, 0.161f, -0.704f, 0.176f, 4.437f, -1.147f, -0.529f, 0f, 0f},
            {-0.042f, 0.837f, 3.584f, 1.371f, 2.736f, -2.932f, 0.509f, -0.201f, 0.205f, 0.700f, 4.614f, 0f, 0f},
            {-0.104f, 1.982f, 1.783f, 0.551f, 0.145f, 0.477f, -0.569f, -0.232f, -0.209f, -0.688f, -0.880f, 0f, 0f}
    };
    /** Wettest day of each kind of year, as {cos, sin} of the year's circle. */
    private static final double[][] PLANET_DAY = circle(11.8, 46.8, 202.7, 289.8, 241.2), ENDLESS_DAY = circle(9.5, 49.7, 203.8, 203.4, 272.6);

    private static double[][] circle(double... days) {
        double[][] o = new double[days.length][];
        for (int i = 0; i < o.length; i++) o[i] = new double[]{Math.cos(2 * Math.PI * days[i] / 365), Math.sin(2 * Math.PI * days[i] / 365)};
        return o;
    }

    /**
     * The rain regime, packed as in {@link Seasons#regimePhase} and {@link Seasons#regimeCv}.
     *
     * @param t0   mean temperature at sea level (degC)
     * @param a    half-range of the temperature over the year (K)
     * @param hi   humidity: rain over evaporation ({@link Seasons#humidityIndex})
     * @param cv   CV of the monthly totals
     * @param west share of land the west wind has come over (0..1), NaN in endless worlds
     * @param east the same for the east wind
     */
    static float regime(float t0, float a, float hi, float cv, float west, float east) {
        boolean planet = !Float.isNaN(west);
        float t = (Math.max(-35f, Math.min(36f, t0)) - 12f) / 10f, s = (a - 10f) / 6f;
        float h = (float) Math.max(-3.0, Math.min(1.5, Math.log(Math.max(0.02f, hi)))), v = (Math.min(150f, 100f * cv) - 50f) / 40f;
        float w = planet ? 2f * west - 1f : 0f, e = planet ? 2f * east - 1f : 0f;
        float[][] k = planet ? PLANET : ENDLESS;
        double[][] day = planet ? PLANET_DAY : ENDLESS_DAY;
        double c = day[4][0], n = day[4][1], sum = 1;
        for (int i = 0; i < 4; i++) {
            float[] q = k[i];
            double z = q[0] + t * (q[1] + q[5] * t + q[8] * s + q[9] * v) + s * (q[2] + q[6] * s + q[10] * v) + h * (q[3] + q[7] * h)
                    + v * q[4] + w * q[11] + e * q[12];
            double p = Math.exp(Math.min(60, z));
            c += p * day[i][0];
            n += p * day[i][1];
            sum += p;
        }
        double ph = Math.atan2(n, c) * 365.0 / (2 * Math.PI);
        if (ph < 0) ph += 365;
        return (float) (Math.min(364.9, ph) + 1000.0 * Math.round(100 * Math.min(3.0, cv * Math.hypot(c, n) / sum)));
    }
}
