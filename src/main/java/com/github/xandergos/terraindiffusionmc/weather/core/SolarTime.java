package com.github.xandergos.terraindiffusionmc.weather.core;

import com.github.xandergos.terraindiffusionmc.weather.Season;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;

import java.util.Locale;

/**
 * Local solar time on planet worlds (pure Java; the arithmetic behind {@code LocalSun.longitudeOffsetHours} and
 * {@code LocalSun.zoneOffsetHours}, which are the API the game uses).
 *
 * <p>A planet world has true longitude λ ({@link WorldPlanet#longitudeDeg}: east positive, the seam at ±180°). The
 * overworld clock is the solar time at λ = 0; a place's local solar time is ahead of it by λ / 15 hours:
 * <pre>  local clock = clock + 1000 · λ / 15 ticks      (an hour is 1000 ticks; clock tick 0 is 06:00)</pre>
 * so noon at 90° E comes six hours of the clock before noon at λ = 0. Everything that asks for the time of day at a
 * place uses the local clock: the sun (height, direction, day length), vanilla's day timeline (light, sky, monsters
 * burning, bees, villagers, phantoms), sleeping, the weather's daily cycle, and the date. The date changes at local
 * 06:00 (the calendar's existing convention), so it is a day later east of the seam than west of it: the seam at ±180°
 * is the date line (crossing it eastward the date goes back one day, the time of day stays).
 *
 * <p>For display there are also time zones: 24 zones of 15° centred on multiples of 15° (nautical time zones, zone
 * = round(λ / 15), UTC−12 to UTC+12 with the ±12 zone split by the date line), shown as "UTC+N". The physics uses
 * the true solar time only.
 *
 * <p>Endless worlds have no longitude: the offset is 0 everywhere and nothing changes. With the vanilla day
 * ({@code weather.sun = vanilla}) the day is the same everywhere, so the offset is 0 too ({@link #offsetHours}).
 */
public final class SolarTime {
    private SolarTime() {}

    public static final double TICKS_PER_HOUR = Season.TICKS_PER_DAY / 24.0;

    /** Hours of local solar time ahead of the clock at block x of a planet world (λ / 15), else 0. No mode check. */
    public static double longitudeHours(double blockX) {
        return WorldPlanet.active() ? WorldPlanet.longitudeDeg(blockX) / 15.0 : 0.0;
    }

    /** The nautical time zone (whole hours, −12..12) of an offset in hours: round(offset). */
    public static int zoneOf(double offsetHours) {
        long z = Math.round(offsetHours);
        return (int) Math.max(-12, Math.min(12, z));
    }

    /**
     * The offset (hours) the server's physics uses at block x: {@link #longitudeHours} while the world runs the
     * climate sun ({@link SunModel#climateMode}), 0 with the vanilla day.
     */
    public static double offsetHours(double blockX) {
        return SunModel.climateMode() ? longitudeHours(blockX) : 0.0;
    }

    /** The offset in whole ticks (the clock is counted in ticks; a tick is 3.6 s of the day, 0.015° of longitude). */
    public static long offsetTicks(double offsetHours) {
        return Math.round(offsetHours * TICKS_PER_HOUR);
    }

    /** The local clock (ticks) of a place {@code offsetHours} ahead of the clock. */
    public static long localClock(long clock, double offsetHours) {
        return clock + offsetTicks(offsetHours);
    }

    /** The local clock at block x ({@link #offsetHours}). */
    public static long localClockAt(long clock, double blockX) {
        return localClock(clock, offsetHours(blockX));
    }

    /** The local clock at world metres x (the weather's coordinates). */
    public static long localClockAtMetres(long clock, double xM) {
        return WorldPlanet.active() ? localClockAt(clock, xM / WorldPlanet.metresPerBlock()) : clock;
    }

    /** Local solar hour (0..24) at block x. */
    public static double localHour(long clock, double blockX) {
        return Season.hourOfDay(localClockAt(clock, blockX));
    }

    // ------------------------------------------------------------------
    // The weather's daily cycle
    // ------------------------------------------------------------------

    /** The overworld clock at the last server tick (set by the weather service), for {@link #dayPhaseAt}. */
    private static volatile long serverClock;
    private static volatile boolean serverClockSet;

    public static void setServerClock(long clock) {
        serverClock = clock;
        serverClockSet = true;
    }

    /** Phase of the day-night swing at a local clock: 1 at 14:00 (the warmest hour), −1 at 02:00. */
    public static float dayPhase(long localClock) {
        long tod = Math.floorMod(localClock, Season.TICKS_PER_DAY);   // 0 is 06:00
        return (float) Math.sin(2.0 * Math.PI * (tod - 2000) / (double) Season.TICKS_PER_DAY);
    }

    /**
     * The weather's day phase at world metres x: {@code day} (the caller's phase at the clock, longitude 0) where the
     * place has no longitude offset (endless worlds, the vanilla day, the self-tests), else the phase at the place's
     * local clock (from the server clock of the last tick).
     */
    public static float dayPhaseAt(float day, double xM) {
        if (!WorldPlanet.active() || !serverClockSet || !SunModel.climateMode()) return day;
        return dayPhaseAtBlock(day, xM / WorldPlanet.metresPerBlock());
    }

    /** {@link #dayPhaseAt} at block x. */
    public static float dayPhaseAtBlock(float day, double blockX) {
        if (!WorldPlanet.active() || !serverClockSet || !SunModel.climateMode()) return day;
        return dayPhase(localClockAt(serverClock, blockX));
    }

    // ------------------------------------------------------------------
    // Display
    // ------------------------------------------------------------------

    /** "UTC+7", "UTC−3" (with a plain minus), "UTC" for a zone. */
    public static String formatZone(int zone) {
        if (zone == 0) return "UTC";
        return "UTC" + (zone > 0 ? "+" : "-") + Math.abs(zone);
    }

    /** "UTC+7:24" for an offset in hours (to the minute). */
    public static String formatOffset(double offsetHours) {
        long m = Math.round(offsetHours * 60.0);
        String sign = m < 0 ? "-" : "+";
        m = Math.abs(m);
        return String.format(Locale.ROOT, "UTC%s%d:%02d", sign, m / 60, m % 60);
    }

    /** "09:56" of a clock (ticks; tick 0 is 06:00). */
    public static String formatTime(long clock) {
        long minutes = Math.floorMod(Math.floorDiv(clock * 60L, (long) TICKS_PER_HOUR) + 6L * 60L, 24L * 60L);
        return String.format(Locale.ROOT, "%02d:%02d", minutes / 60, minutes % 60);
    }
}
