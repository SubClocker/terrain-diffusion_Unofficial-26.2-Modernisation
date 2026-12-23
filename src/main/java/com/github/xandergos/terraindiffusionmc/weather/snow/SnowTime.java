package com.github.xandergos.terraindiffusionmc.weather.snow;

import com.github.xandergos.terraindiffusionmc.weather.Season;
import com.github.xandergos.terraindiffusionmc.weather.core.SolarTime;

/**
 * A moment of the snowpack's clock, and the way back from it: whole model hours (1000 ticks) of weather since the world
 * began ({@code WeatherClock}: runs with the game, sleeping and skipped time included, never back), with the overworld
 * clock (date and time of day) and the game time (the moving weather's) at that hour.
 */
public record SnowTime(long hour, long clock, long gameTime) {
    /** Ticks in a model hour. */
    public static final int TICKS = 1000;

    /** The hour {@code weatherTicks} lie in, with the overworld clock and the game time of that moment. */
    public static SnowTime of(double weatherTicks, long clock, long gameTime) {
        long h = (long) Math.floor(weatherTicks / TICKS);
        long in = (long) (weatherTicks - h * (double) TICKS);
        return new SnowTime(h, clock - in, gameTime - in);
    }

    /** The overworld clock in the middle of the {@code hours} that follow hour {@code from}. */
    long clockAt(long from, int hours) {
        return clock - (hour - from) * TICKS + hours * (TICKS / 2);
    }

    /** Game seconds of the moving weather at that moment. */
    double secondsAt(long from, int hours) {
        return (gameTime - (hour - from) * TICKS + hours * (TICKS / 2)) / 20.0;
    }

    /** Hour of the day's count (0 = 06:00) at which hour {@code h} begins, to line six-hour steps up with the clock. */
    long clockHour(long h) {
        return Math.floorDiv(clock, TICKS) - (hour - h);
    }

    static double doy(long clock) {
        return Season.doyContinuous(clock);
    }

    /** Phase of the day-night swing at world metres x at an overworld clock. */
    static float phase(long clock, double xM) {
        return SolarTime.dayPhase(SolarTime.localClockAtMetres(clock, xM));
    }
}
