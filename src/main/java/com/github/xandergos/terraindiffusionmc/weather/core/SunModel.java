package com.github.xandergos.terraindiffusionmc.weather.core;

import com.github.xandergos.terraindiffusionmc.weather.Season;

/**
 * The sun of a place (WP2 S0, decision D3 "climate sun"). Pure Java on {@link StrictMath}, so every machine computes the
 * same values; it feeds the radiation (state) and the sky, the light level and the day-night mechanics.
 *
 * <p><b>Climate sun</b> ({@link #at}): the world has no latitude, so each place has an <i>effective</i> latitude φ_eff
 * from its climate ({@code SunField}, smoothed over ≥ 500 km), capped at {@link #PHI_MAX}. The sun then follows the
 * real astronomy of that latitude on the calendar date of the overworld clock: declination from the day of the year
 * ({@link Season}, the seasonal authority), hour angle 15° per hour from local solar noon at 12:00 of the clock (clock
 * tick 6000, the same everywhere: the world has no longitudes). Day length therefore changes with φ_eff and the date;
 * polar day and polar night happen where φ_eff + |δ| ≥ 90° − 0.833°.
 *
 * <p><b>Vanilla day</b> ({@link #atFixedDay}): the fallback when the climate sun is switched off ({@code weather.sun =
 * vanilla}): sunrise 06:00 and sunset 18:00 every day, the noon height and the energy from φ_eff and the date (the
 * behaviour before S0, on StrictMath).
 *
 * <p>The mapping from the real sun to vanilla's timeline ({@link #vanillaTickOfDay}) and to vanilla's sun angle
 * ({@link #vanillaSunAngleDeg}) lets Minecraft's own day-night machinery follow the local sun: see {@code LocalSun}.
 */
public final class SunModel {
    private SunModel() {}

    /**
     * Cap of the effective latitude (degrees). At 70° the polar night lasts about 55 days around the winter solstice and
     * the midnight sun about 70 days around the summer solstice (with refraction): the effect stays sane for play.
     */
    public static final double PHI_MAX = 70.0;
    /** Sunrise and sunset: upper limb on the horizon with standard refraction (degrees of the centre's altitude). */
    public static final double H0_DEG = -0.833;

    private static final double D2R = StrictMath.PI / 180.0, R2D = 180.0 / StrictMath.PI;

    /** Declination (degrees) on day of year doy (continuous, 0 = 1 Jan): Season's formula, on StrictMath. */
    public static double declinationDeg(double doy) {
        return 23.44 * StrictMath.sin(2 * StrictMath.PI * (doy - 80.0) / Season.DAYS_PER_YEAR);
    }

    public static double clampPhi(double phiEffDeg) {
        if (com.github.xandergos.terraindiffusionmc.world.WorldPlanet.active()) {
            // a planet: true signed latitude, up to the poles (polar day and night), southern seasons opposite
            return Double.isNaN(phiEffDeg) ? 45.0 : Math.max(-89.9, Math.min(89.9, phiEffDeg));
        }
        return Double.isNaN(phiEffDeg) ? 45.0 : Math.max(0.0, Math.min(PHI_MAX, phiEffDeg));
    }

    /** Half the day (hours from solar noon to sunset, 0..12) at latitude phi and declination dec, both degrees. */
    public static double halfDayHours(double phiDeg, double decDeg) {
        double phi = clampPhi(phiDeg) * D2R, dec = decDeg * D2R;
        double c = (StrictMath.sin(H0_DEG * D2R) - StrictMath.sin(phi) * StrictMath.sin(dec))
                / (StrictMath.cos(phi) * StrictMath.cos(dec));
        if (c <= -1.0) return 12.0;   // midnight sun
        if (c >= 1.0) return 0.0;     // polar night
        return StrictMath.acos(c) * R2D / 15.0;
    }

    /** Day length (hours, sunrise to sunset with refraction) at an effective latitude on a day of the year. */
    public static double dayLengthHours(double phiEffDeg, double doy) {
        return 2.0 * halfDayHours(phiEffDeg, declinationDeg(doy));
    }

    /** The climate sun at the overworld clock, an effective latitude (degrees) and an observer height a.s.l. (m). */
    public static SunState at(long clock, double phiEffDeg, double observerZM) {
        double doy = Season.doyContinuous(clock), h = Season.hourOfDay(clock);
        return atHour(doy, h, phiEffDeg, observerZM);
    }

    /** The climate sun at a continuous day of year and a solar hour (0..24, 12 = noon). */
    public static SunState atHour(double doy, double hour, double phiEffDeg, double observerZM) {
        double decDeg = declinationDeg(doy);
        double omega = (hour - 12.0) * 15.0 * D2R;                                        // hour angle, + afternoon
        double dayLen = 2.0 * halfDayHours(phiEffDeg, decDeg);
        return state(clampPhi(phiEffDeg) * D2R, decDeg, omega, dayLen, hour, observerZM);
    }

    /** The legacy fixed vanilla day (sunrise 06:00, sunset 18:00), for {@code weather.sun = vanilla}. */
    public static SunState atFixedDay(long clock, double phiEffDeg, double observerZM) {
        double doy = Season.doyContinuous(clock), h = Season.hourOfDay(clock);
        double decDeg = declinationDeg(doy), dec = decDeg * D2R;
        double phi = clampPhi(Math.max(-66.0, Math.min(66.0, phiEffDeg))) * D2R;   // signed on a planet
        double h0 = StrictMath.acos(Math.max(-1.0, Math.min(1.0, -StrictMath.tan(phi) * StrictMath.tan(dec))));
        double dayLen = 24.0 * h0 / StrictMath.PI;
        double omega;                                                                    // hour angle, + afternoon
        if (h >= 6.0 && h < 18.0) omega = h0 * (h - 12.0) / 6.0;
        else { double hn = h >= 18.0 ? h - 18.0 : h + 6.0; omega = h0 + (2 * StrictMath.PI - 2 * h0) * hn / 12.0; }
        SunState s = state(phi, decDeg, omega, dayLen, h, observerZM);
        return new SunState(s.altitudeDeg(), s.azimuthDeg(), s.dirX(), s.dirY(), s.dirZ(), s.dniClear(), s.globalClear(),
                12.0, 1.0, 1.0, h, decDeg);
    }

    /** Whether the world runs the climate sun (server sets it; {@link #forWorld} reads it). */
    private static volatile boolean climateMode = true;

    public static void setClimateMode(boolean on) {
        climateMode = on;
    }

    public static boolean climateMode() {
        return climateMode;
    }

    /** The sun the radiation uses: the climate sun, or the fixed vanilla day when the world runs vanilla's day. */
    public static SunState forWorld(long clock, double phiEffDeg, double observerZM) {
        return at(clock, phiEffDeg, observerZM, climateMode);
    }

    /** The sun of either mode. */
    public static SunState at(long clock, double phiEffDeg, double observerZM, boolean climate) {
        return climate ? at(clock, phiEffDeg, observerZM) : atFixedDay(clock, phiEffDeg, observerZM);
    }

    private static SunState state(double phi, double decDeg, double omega, double dayLen, double h, double observerZM) {
        double dec = decDeg * D2R;
        double sinAlt = StrictMath.sin(phi) * StrictMath.sin(dec) + StrictMath.cos(phi) * StrictMath.cos(dec) * StrictMath.cos(omega);
        sinAlt = Math.max(-1, Math.min(1, sinAlt));
        double east = -StrictMath.cos(dec) * StrictMath.sin(omega);
        double north = StrictMath.cos(phi) * StrictMath.sin(dec) - StrictMath.sin(phi) * StrictMath.cos(dec) * StrictMath.cos(omega);
        double altDeg = StrictMath.asin(sinAlt) * R2D;
        double az = (StrictMath.atan2(east, north) * R2D + 360.0) % 360.0;
        double dni = 0, glob = 0;
        if (sinAlt > 0) {
            double am = 1.0 / (sinAlt + 0.50572 * StrictMath.pow(altDeg + 6.07995, -1.6364));      // Kasten & Young 1989
            double hk = Math.max(0, Math.min(5.0, observerZM / 1000.0));                           // Laue 1970
            dni = 1353.0 * ((1 - 0.14 * hk) * StrictMath.pow(0.7, StrictMath.pow(am, 0.678)) + 0.14 * hk); // Meinel & Meinel 1976
            glob = dni * sinAlt / 0.9;                                                             // clear diffuse = 10 % of global
        }
        return new SunState(altDeg, az, east, sinAlt, -north, dni, glob, dayLen, dayLen / 12.0, (24.0 - dayLen) / 12.0, h, decDeg);
    }

    // ------------------------------------------------------------------
    // Mapping onto vanilla's day timeline (minecraft:timeline/day.json)
    // ------------------------------------------------------------------

    /**
     * Vanilla's sun angle (degrees, 0 at the zenith, 90 in the west, 270 in the east) of a real sun direction: the
     * angle of its projection onto the east-west vertical plane, the plane vanilla's sun moves in. It is above 270 or
     * below 90 exactly when the sun is above the horizon, so vanilla's and shader packs' "is it day" tests
     * ({@code sunAngle < 0.5}) follow the real sun; it is continuous except for a sun exactly due north or south on the
     * horizon.
     */
    public static double vanillaSunAngleDeg(SunState s) {
        double a = StrictMath.atan2(-s.dirX(), s.dirY()) * R2D;
        return a < 0 ? a + 360.0 : a;
    }

    /** Ticks per table step of {@link #VANILLA_ALT}. */
    private static final int STEP = 10, N = 24000 / STEP;
    /** Vanilla's sun altitude (degrees) at clock tick i*STEP of the day, from the day timeline's eased sun angle. */
    private static final double[] VANILLA_ALT = new double[N + 1];
    /** Vanilla altitude at the edges of the timeline's flat day (ticks 730..11270) and flat night (13670..22330). */
    public static final double ALT_DAY, ALT_NIGHT;
    static {
        for (int i = 0; i <= N; i++) VANILLA_ALT[i] = vanillaAltitude(i * STEP);
        ALT_DAY = vanillaAltitude(730);
        ALT_NIGHT = vanillaAltitude(13670);
    }

    /** Cubic-bezier easing (0.362, 0.241, 0.638, 0.759) of the day timeline's sun angle: progress x → eased y. */
    static double ease(double x) {
        final double x1 = 0.362, y1 = 0.241, x2 = 0.638, y2 = 0.759;
        double lo = 0, hi = 1, s = x;
        for (int it = 0; it < 60; it++) {
            s = 0.5 * (lo + hi);
            double bx = 3 * (1 - s) * (1 - s) * s * x1 + 3 * (1 - s) * s * s * x2 + s * s * s;
            if (bx < x) lo = s; else hi = s;
        }
        return 3 * (1 - s) * (1 - s) * s * y1 + 3 * (1 - s) * s * s * y2 + s * s * s;
    }

    /** Vanilla's sun angle (degrees from the zenith toward the west) at a tick of the day (0..24000). */
    public static double vanillaAngleAtTick(double tickOfDay) {
        double u = ((tickOfDay - 6000.0) % 24000.0 + 24000.0) % 24000.0 / 24000.0;
        return 360.0 * ease(u);
    }

    /** Vanilla's sun altitude (degrees) at a tick of the day. */
    public static double vanillaAltitude(double tickOfDay) {
        double a = vanillaAngleAtTick(tickOfDay);
        return a <= 180.0 ? 90.0 - a : a - 270.0;
    }

    /**
     * The tick of vanilla's day (0..24000) at which vanilla's sun has altitude {@code altDeg}, on the morning (rising,
     * ticks 18000..30000) or the afternoon (falling, ticks 6000..18000) branch.
     */
    public static double vanillaTickForAltitude(double altDeg, boolean morning) {
        double alt = Math.max(-90.0, Math.min(90.0, altDeg));
        // afternoon: ticks 6000..18000 → table indices 600..1800, altitude falling 90 → -90
        // morning: ticks 18000..30000 → indices 1800..3000 (mod N), altitude rising -90 → 90
        int lo = morning ? 18000 / STEP : 6000 / STEP;
        int hi = lo + 12000 / STEP;
        // binary search for the bracketing table entries (monotonic on the branch)
        int a = lo, b = hi;
        while (b - a > 1) {
            int m = (a + b) >>> 1;
            double v = VANILLA_ALT[m % N];
            boolean before = morning ? v < alt : v > alt;
            if (before) a = m; else b = m;
        }
        double va = VANILLA_ALT[a % N], vb = VANILLA_ALT[b % N];
        double f = vb == va ? 0.0 : (alt - va) / (vb - va);
        double t = (a + Math.max(0.0, Math.min(1.0, f))) * STEP;
        return t % 24000.0;
    }

    /**
     * The tick of vanilla's day timeline that stands for the local sun now, so that every track of the timeline (sky and
     * fog colours, sky light, star brightness, monsters burning, bees, villagers' schedule...) follows the real sun:
     * <ul>
     *   <li>while the sun is above {@link #ALT_DAY} (vanilla's flat day), the time maps linearly onto ticks 730..11270
     *   around noon (6000);</li>
     *   <li>while it is between {@link #ALT_NIGHT} and {@link #ALT_DAY} (twilight), onto the tick at which vanilla's sun
     *   has the same altitude (sunrise and sunset colours, light levels: matched by altitude);</li>
     *   <li>while it is below {@link #ALT_NIGHT} (vanilla's flat night), linearly onto ticks 13670..22330 around
     *   midnight (18000).</li>
     * </ul>
     * Where the sun never reaches one of the thresholds (polar day, white nights, polar twilight, polar night) the
     * matching linear piece is missing, and the tick jumps at local noon or midnight across a stretch of the timeline;
     * the light and sky tracks are flat there, so only villagers' schedule and other gameplay tracks skip a part.
     */
    public static double vanillaTickOfDay(double doy, double hour, double phiEffDeg) {
        double phi = clampPhi(phiEffDeg) * D2R, dec = declinationDeg(doy) * D2R;
        double sp = StrictMath.sin(phi), cp = StrictMath.cos(phi), sd = StrictMath.sin(dec), cd = StrictMath.cos(dec);
        double d = hour - 12.0;                       // hours from local noon, -12..12
        boolean morning = d < 0;
        double ad = Math.abs(d);
        double altNoon = StrictMath.asin(Math.max(-1, Math.min(1, sp * sd + cp * cd))) * R2D;
        double altMid = StrictMath.asin(Math.max(-1, Math.min(1, sp * sd - cp * cd))) * R2D;
        double hDay = crossingHours(ALT_DAY, sp, cp, sd, cd);     // hours from noon at which alt = ALT_DAY (NaN: never)
        double hNight = crossingHours(ALT_NIGHT, sp, cp, sd, cd);
        if (altNoon > ALT_DAY && ad <= hDay) {
            double f = hDay <= 0 ? 0 : ad / hDay;
            return morning ? 6000.0 - f * (6000.0 - 730.0) : 6000.0 + f * (11270.0 - 6000.0);
        }
        if (altMid < ALT_NIGHT && ad >= hNight) {
            double f = hNight >= 12 ? 1 : (ad - hNight) / (12.0 - hNight);   // 0 at the crossing, 1 at midnight
            return morning ? 22330.0 - f * (22330.0 - 18000.0) : 13670.0 + f * (18000.0 - 13670.0);
        }
        double alt = StrictMath.asin(Math.max(-1, Math.min(1, sp * sd + cp * cd * StrictMath.cos(d * 15.0 * D2R)))) * R2D;
        return vanillaTickForAltitude(alt, morning);
    }

    /** Hours from noon at which the altitude equals altDeg (12 if always above, NaN-free: 0 if always below). */
    private static double crossingHours(double altDeg, double sp, double cp, double sd, double cd) {
        double c = (StrictMath.sin(altDeg * D2R) - sp * sd) / (cp * cd);
        if (c <= -1.0) return 12.0;
        if (c >= 1.0) return 0.0;
        return StrictMath.acos(c) * R2D / 15.0;
    }

    /**
     * The total clock ticks to sample the overworld day timeline at, for the local sun: the clock's day plus the local
     * tick of day ({@link #vanillaTickOfDay}), kept within half a day of the clock so day counts (moon phase) agree.
     */
    public static long localTimelineTicks(long clock, double phiEffDeg) {
        long tod = Math.floorMod(clock, Season.TICKS_PER_DAY);
        double local = vanillaTickOfDay(Season.doyContinuous(clock), Season.hourOfDay(clock), phiEffDeg);
        double delta = local - tod;
        if (delta > 12000) delta -= 24000;
        else if (delta < -12000) delta += 24000;
        return clock + Math.round(delta);
    }

    public static double totalCover(double low, double mid, double high) { return 1 - (1 - low) * (1 - mid) * (1 - high); }
    public static double radiativeCover(double low, double mid, double high) { return 1 - (1 - low) * (1 - 0.6 * mid) * (1 - 0.3 * high); }
    public static double globalFactor(double n) { return 1 - 0.75 * StrictMath.pow(Math.max(0, Math.min(1, n)), 3.4); }   // Kasten & Czeplak
    public static double beamTransmission(double low, double mid, double high) { return (1 - low) * (1 - 0.8 * mid) * (1 - 0.35 * high); }
    /** out2 = {directBeam W/m² normal to the beam, diffuse W/m² horizontal}; low includes fog. */
    public static void irradiance(SunState s, double low, double mid, double high, boolean terrainShaded, double[] out2) {
        if (!s.up()) { out2[0] = 0; out2[1] = 0; return; }
        double glob = s.globalClear() * globalFactor(radiativeCover(low, mid, high));
        double beamSky = s.dniClear() * beamTransmission(low, mid, high);
        out2[0] = terrainShaded ? 0 : beamSky;
        out2[1] = Math.max(0, glob - beamSky * s.sinAltitude());
    }
}
