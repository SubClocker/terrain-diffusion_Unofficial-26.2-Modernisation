package com.github.xandergos.terraindiffusionmc.weather.core;
/** Monotonic weather time and the overworld clock, published by WeatherClock (WP1); Stubs.TIME until then. */
public interface WeatherTime {
    double seconds();     // game seconds since world start, monotonic (sleep and /time jumps included as forward steps)
    long clock();         // getOverworldClockTime() at the last server tick
    long generation();    // bumps on clock jumps, /weather forcing changes and rebuilds

    /** D1 (WP2 S0): model time runs 72 times faster than the overworld clock (a 20-minute day is 24 hours). */
    double TIME_LAPSE = 72.0;

    /** Overworld-clock seconds advanced, forward steps only (jumps included). Defaults to {@link #seconds()}. */
    default double clockSeconds() { return seconds(); }

    /** Model time τ in seconds (D1): {@link #TIME_LAPSE} × {@link #clockSeconds()}. */
    default double modelSeconds() { return TIME_LAPSE * clockSeconds(); }
}
