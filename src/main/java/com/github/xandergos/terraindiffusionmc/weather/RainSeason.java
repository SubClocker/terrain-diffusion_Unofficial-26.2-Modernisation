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
            {1.343f, 2.809f, 0.979f, 0.584f, -0.852f, -3.767f, -0.436f, -0.019f, 0f, 0f, 0f, -3.524f, 0.538f},
            {-3.307f, 1.420f, 2.436f, -0.078f, -0.164f, -1.155f, -1.620f, -0.255f, 0f, 0f, 0f, 1.774f, 6.283f},
            {2.395f, -1.201f, 0.740f, 0.864f, 0.345f, 0.769f, 0.735f, -0.204f, 0f, 0f, 0f, 2.553f, -0.350f},
            {1.438f, -3.176f, -1.410f, 0.585f, -0.215f, 0.448f, 1.114f, -0.029f, 0f, 0f, 0f, 2.732f, -0.534f}
    }, ENDLESS = {
            {2.355f, 1.768f, -2.832f, 0.126f, 2.859f, -4.149f, -1.705f, 0.202f, 1.584f, -2.377f, -0.424f, 0f, 0f},
            {-0.662f, 0.553f, 2.780f, -0.090f, 0.848f, 0.151f, -0.439f, 0.226f, 4.092f, -1.223f, -0.273f, 0f, 0f},
            {-0.025f, 1.776f, 1.642f, 0.447f, 0.221f, 0.439f, -0.338f, -0.179f, -0.003f, -0.712f, -0.839f, 0f, 0f},
            {-0.521f, 0.558f, 3.361f, 1.431f, 2.439f, -3.065f, 0.477f, -0.089f, 0.928f, 0.746f, 3.629f, 0f, 0f}
    };
    /** Wettest day of each kind of year, as {cos, sin} of the year's circle. */
    private static final double[][] PLANET_DAY = circle(12.8, 46.3, 201.7, 296.5, 244.3), ENDLESS_DAY = circle(10.1, 49.5, 201.3, 203.5, 278.0);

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
