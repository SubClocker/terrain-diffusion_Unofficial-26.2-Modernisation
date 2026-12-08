package com.github.xandergos.terraindiffusionmc.body.core;

/** Water vapour: saturation pressure (Magnus, the constants of WeatherService) and dew point. Pure Java. */
public final class Psychro {
    private Psychro() {
    }

    /** Saturation vapour pressure over water at {@code t} degC, kPa. */
    public static double es(double t) {
        return 0.6112 * Math.exp(17.62 * t / (243.12 + t));
    }

    /** Dew point (degC) of vapour pressure {@code e} kPa. */
    public static double dewPoint(double e) {
        double l = Math.log(Math.max(1e-6, e) / 0.6112);
        return 243.12 * l / (17.62 - l);
    }
}
