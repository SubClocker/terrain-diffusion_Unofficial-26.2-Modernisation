package com.github.xandergos.terraindiffusionmc.weather;

/**
 * WP2 PLAN §5.2: the bounded calibration of the physical column's precipitation (weather.stage.4) towards the climate
 * maps, per climate class. Two factors, both fitted offline from long headless runs of the regional simulation (the
 * test world's mountains and lowlands in summer and winter, and a planet region under its GCM) and frozen here:
 *
 * <ul>
 *   <li>{@link #amount} ε: multiplies the large-scale condensation forcing so that the long-run precipitation of the
 *   class equals the climate map's (the column's own efficiency, the rain's evaporation, convection, drizzle and the
 *   orographic redistribution all lie between forcing and rain);</li>
 *   <li>{@link #fracGain} φ: widens (or narrows) the rain areas the forcing is spread over at the same amount, so that
 *   the share of the time it rains (rain level above 0.15, about 0.2 mm per model hour) equals the climate's.</li>
 * </ul>
 *
 * <p>Classes: annual precipitation (nodes 250, 500, 1000, 2000 mm, linear in log P between them, held beyond), and the
 * ground: sea, land below 800 m, land above 1600 m (linear between 800 and 1600 m). Both factors are held to [0.5, 2]
 * as the plan requires; a factor at its bound is a physics bug to fix, not to hide.
 *
 * <p>Fitted (one damped step, exponent 0.8, from the geometric mean of four 3-day runs: the test world's mountain and
 * lowland boxes in summer and winter). <b>ε is at its lower bound in every class</b>: the column rains 3-6 times the
 * climate's amount (WP2 S4 status in the wiki: the rain areas' moisture convergence and the convection in winter and
 * over mountains are the excess), so the physics stays off by default; φ is at its upper bound for wet lowland. β (sea only, 40 % of the amount's correction,
 * the plan's order) is the evaporation supply; on land the supply is Budyko-limited in {@link WeatherSimPhysics}.
 */
public final class RainCalibration {
    private RainCalibration() {}

    /** Precipitation nodes (mm a year). */
    static final double[] P_NODES = {250, 500, 1000, 2000};

    /** ε by ground class (sea, lowland, highland) and precipitation node. */
    static final double[][] AMOUNT = {
            {0.50, 0.50, 0.50, 0.54},
            {0.50, 0.50, 0.50, 0.50},
            {0.50, 0.50, 0.50, 0.50}};

    /** β (evaporation supply) by ground class and precipitation node. */
    static final double[][] EVAP = {
            {0.60, 0.61, 0.62, 0.66},
            {1.00, 1.00, 1.00, 1.00},
            {1.00, 1.00, 1.00, 1.00}};

    /** φ by ground class and precipitation node. */
    static final double[][] FRAC = {
            {0.98, 0.98, 0.98, 1.23},
            {1.31, 1.37, 1.43, 2.00},
            {1.11, 1.06, 1.02, 1.00}};

    /** ε at a place: annual precipitation (mm), land share 0..1, ground (m; the sea surface at sea). */
    public static double amount(double precip, double land, double elev) {
        return bounded(lookup(AMOUNT, precip, land, elev));
    }

    /** β at a place: the factor on the surface's moisture supply (the bulk exchange coefficient for evaporation). */
    public static double evaporation(double precip, double land, double elev) {
        return bounded(lookup(EVAP, precip, land, elev));
    }

    /** φ at a place. */
    public static double fracGain(double precip, double land, double elev) {
        return bounded(lookup(FRAC, precip, land, elev));
    }

    private static double bounded(double v) {
        return Math.max(0.5, Math.min(2.0, v));
    }

    private static double lookup(double[][] t, double precip, double land, double elev) {
        double p = Double.isNaN(precip) ? 700 : precip;
        double lp = Math.log(Math.max(P_NODES[0], Math.min(P_NODES[P_NODES.length - 1], p)));
        int i = 0;
        while (i < P_NODES.length - 2 && lp > Math.log(P_NODES[i + 1])) i++;
        double w = (lp - Math.log(P_NODES[i])) / (Math.log(P_NODES[i + 1]) - Math.log(P_NODES[i]));
        double sea = t[0][i] + w * (t[0][i + 1] - t[0][i]);
        double low = t[1][i] + w * (t[1][i + 1] - t[1][i]);
        double high = t[2][i] + w * (t[2][i + 1] - t[2][i]);
        double hw = Math.max(0, Math.min(1, ((Double.isNaN(elev) ? 0 : elev) - 800) / 800));
        double ground = low + hw * (high - low);
        double l = Double.isNaN(land) ? 1 : Math.max(0, Math.min(1, land));
        return (1 - l) * sea + l * ground;
    }
}
