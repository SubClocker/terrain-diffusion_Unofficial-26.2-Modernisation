package com.github.xandergos.terraindiffusionmc.weather;

/**
 * WP2: registers the climate atlas, the driver and the regional engine in {@link WeatherRuntime} when
 * {@code weather.physics=physical}. S0 installs the climate sun (always; it has its own mode switch).
 */
public final class RegionalBoot {
    private RegionalBoot() {}

    /** Called once by {@link WeatherBootstrap#init()}. */
    public static void init() {
        // S0: the climate sun (per-location day from phi_eff + season), its sync payload and /td-weather sun.
        com.github.xandergos.terraindiffusionmc.weather.sun.SunWorld.init();
    }
}
