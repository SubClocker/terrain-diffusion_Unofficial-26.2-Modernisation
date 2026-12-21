package com.github.xandergos.terraindiffusionmc.weather.sun;

import com.github.xandergos.terraindiffusionmc.weather.Season;
import com.github.xandergos.terraindiffusionmc.weather.core.SolarTime;
import com.github.xandergos.terraindiffusionmc.weather.core.SunModel;
import com.github.xandergos.terraindiffusionmc.weather.core.SunState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.level.Level;

/**
 * The climate sun in Minecraft (WP2 S0, D3): every place in the overworld has its own sun, from its effective latitude
 * ({@link SunField}) and the date, and Minecraft's day-night machinery follows the local sun.
 *
 * <h2>How vanilla is made to follow it</h2>
 * Minecraft 26.2 drives the day through the overworld clock's day timeline ({@code minecraft:timeline/day}), whose
 * tracks set environment attributes (sun, moon and star angle, sky, fog and cloud colours, sky light level and factor,
 * star brightness, monsters burning, bees, creaking, eyeblossoms, fireflies, turtle eggs, cat gifts) and the villagers'
 * schedule. {@code EnvironmentAttributeSystemBuilderMixin} wraps every track sampler of a timeline on the overworld clock
 * in a positional layer ({@link LocalTimelineLayer}) that samples the track at the <i>local</i> timeline tick of the
 * queried position ({@link SunModel#vanillaTickOfDay}: the local sun's time and altitude mapped onto vanilla's day), and
 * sets the sun, moon and star angles from the phase of the local day ({@link SunModel#phaseAngleDeg}). Everything that
 * reads these attributes at a position follows the local sun with no further change; position-free reads
 * ({@code getDimensionValue}) use the world spawn.
 *
 * <h2>Server mechanics (decided and documented here)</h2>
 * <ul>
 *   <li><b>Sky darkening</b> (mob spawning light test, saplings, slimes, bats, daylight sensors, light predicates):
 *   {@code getMaxLocalRawBrightness(pos)} and {@code getEffectiveSkyBrightness(pos)} use the local darkening
 *   15 − SKY_LIGHT_LEVEL(pos) instead of the level-wide one ({@link #skyDarken}).</li>
 *   <li><b>Is it day / night</b> ({@code Level.isBrightOutside/isDarkOutside}: beds, endermen, foxes, drowned, villagers'
 *   goals, sun-fleeing goals): local to the entity being ticked, or the bed being used ({@link #withContext}); with no
 *   context (raids, village sieges, patrols, wandering traders) the world spawn's sun.</li>
 *   <li><b>Beds</b>: sleeping is allowed when the bed's local sun is down (BedRule {@code when_dark} via isDarkOutside
 *   at the bed). When enough players sleep, the clock skips to the latest local wake time among the sleepers (within 36 h,
 *   {@link #nextWake}): when the bed's sun stands as high as at vanilla's wake (12.4°), else when the bed turns bright,
 *   so a woken player cannot sleep again at once. A sleeper in polar night wakes at sunrise, else civil dawn, else the
 *   clock's 06:00, with the bed still dark, and may sleep again (each sleep skips a day); that is polar night, and
 *   accepted.</li>
 *   <li><b>Phantoms</b>: spawn near a player only where that player's local sky is dark (darkening ≥ 5).</li>
 *   <li><b>Monsters burning</b>, bees, villagers' schedule: from the local timeline tick.</li>
 *   <li><b>Daylight sensors</b>: local sky light and the local sun's zenith angle.</li>
 *   <li><b>Crops</b>: growth reads raw sky light without darkening in vanilla, so nothing changes; the mod's farming
 *   climate uses the climate sun's radiation.</li>
 *   <li><b>Calendar</b>: the overworld clock stays global (the season is the clock's); the date you see is the local
 *   date of your place ({@link #localClock}: it changes at local 06:00, the date line is at ±180°). Timeline tracks
 *   on the overworld clock that count days (moon phase, slime chance) are sampled at the local timeline tick, so their
 *   day rolls over at the local timeline's day boundary (local dawn, or local noon in polar night): still once a day and
 *   monotonic.</li>
 * </ul>
 *
 * <h2>Time zones (planet worlds)</h2>
 * A planet world has longitude, so it has local solar time ({@link SolarTime}): the clock is the solar time at
 * longitude 0, and a place is {@link #longitudeOffsetHours} = λ / 15 hours ahead (east positive). Every question above
 * is asked at the place's local clock ({@link #localClock}): the sun, the timeline (light, sky, monsters burning, bees,
 * villagers, phantoms), the shader uniforms, beds and waking, the weather's daily cycle and the date. When it is noon at
 * λ = 0 it is midnight at ±180°. For display there are nautical zones ({@link #zoneOffsetHours}, UTC−12 to UTC+12).
 * Endless worlds have no longitude: the offset is 0 and nothing changes.
 *
 * <h2>Sleeping on a server with time zones</h2>
 * The clock is shared, so a skip moves everyone's day. The vanilla rule ({@code playersSleepingPercentage}) counts only
 * the players who could sleep: a player awake under a bright local sky (who could not lie down) is left out of the
 * count instead of blocking it ({@code SleepStatusLocalMixin}). The skip goes to the latest local wake time among the
 * sleepers ({@link #wakeTick}); players elsewhere see their own day jump forward by the same amount, as everyone's
 * night does in vanilla.
 *
 * <h2>Multiplayer</h2>
 * The server knows every place's sun; each client receives its player's φ_eff and its gradient ({@code SunPayload})
 * and sees its own sun. φ_eff is smoothed over ≥ 500 km in space and eased in time on the client, so moving never
 * flickers.
 *
 * <h2>Fallback</h2>
 * {@code weather.sun = vanilla} (config) or {@code /td-weather sun mode vanilla} (per world) restores vanilla's day
 * everywhere; the radiation then uses the fixed-day sun ({@link SunModel#atFixedDay}). The climate sun is the default in
 * Terrain Diffusion worlds; other worlds stay vanilla.
 */
public final class LocalSun {
    private LocalSun() {}

    // ------------------------------------------------------------------
    // Mode and the client's φ
    // ------------------------------------------------------------------

    private static volatile boolean serverClimate;
    private static volatile boolean clientClimate;
    /** Client: φ_eff at block (x0, z0) and its gradient per block; eased toward the target. */
    private static volatile double cPhi = 45.0, cTarget = 45.0, cGx, cGz, cX0, cZ0;
    private static volatile long cLastNanos;

    /** The server's mode (set at start and by /td-weather sun mode); also sets the radiation's sun. */
    public static void setServerClimate(boolean on) {
        serverClimate = on;
        SunModel.setClimateMode(on);
    }

    public static boolean serverClimate() {
        return serverClimate;
    }

    /** Farthest the client extrapolates φ from the payload's origin along the gradient (blocks per axis). */
    static final double EXTRAPOLATE_MAX_BLOCKS = 256.0;

    /**
     * From the server's SunPayload (client thread). The eased φ is rebased onto the new origin, so φ at the camera stays
     * continuous when the origin moves (a teleport is then eased by {@link #tickClient} instead of snapping back).
     *
     * @param snap take the value at once, without easing (first value, or the sky is not on show: another dimension)
     */
    public static void setClient(boolean climate, double phi, double gxPerBlock, double gzPerBlock, double x0, double z0,
                                 boolean snap) {
        boolean wasOn = clientClimate;
        if (!wasOn || snap) {
            cPhi = SunModel.clampPhi(phi);
        } else {
            // φ the old payload gave at the new origin (bounded as in phiAtBlock), so the eased value moves with it
            cPhi = SunModel.clampPhi(cPhi + cGx * bound(x0 - cX0) + cGz * bound(z0 - cZ0));
        }
        cTarget = phi;
        cGx = gxPerBlock;
        cGz = gzPerBlock;
        cX0 = x0;
        cZ0 = z0;
        clientClimate = climate;
    }

    private static double bound(double d) {
        return Math.max(-EXTRAPOLATE_MAX_BLOCKS, Math.min(EXTRAPOLATE_MAX_BLOCKS, d));
    }

    /** The client left the world: back to vanilla until the next payload. */
    public static void resetClient() {
        clientClimate = false;
        cPhi = cTarget = 45.0;
        cGx = cGz = 0;
    }

    /** Client: ease φ toward the server's value at 2 degrees per second at most (a teleport changes the sun smoothly). */
    public static void tickClient() {
        long now = System.nanoTime();
        double dt = cLastNanos == 0 ? 0.05 : Math.min(0.5, (now - cLastNanos) / 1e9);
        cLastNanos = now;
        double d = cTarget - cPhi, step = 2.0 * dt;
        cPhi = Math.abs(d) <= step ? cTarget : cPhi + Math.signum(d) * step;
    }

    public static boolean clientClimate() {
        return clientClimate;
    }

    /** Whether the climate sun rules this level now: the overworld of a world in climate mode. */
    public static boolean active(Level level) {
        if (level == null || level.dimension() != Level.OVERWORLD) return false;
        return level.isClientSide() ? clientClimate : serverClimate;
    }

    /** φ_eff (degrees) at block coordinates in a level. */
    public static double phiAtBlock(Level level, double bx, double bz) {
        if (level.isClientSide()) {
            // bounded: past a few hundred blocks (a teleport before the next payload) φ waits for the server's value
            double p = cPhi + cGx * bound(bx - cX0) + cGz * bound(bz - cZ0);
            return SunModel.clampPhi(p);
        }
        double mpb = SunWorld.metresPerBlock();
        return SunField.phi(bx * mpb, bz * mpb);
    }

    // ------------------------------------------------------------------
    // Longitude: local solar time and time zones
    // ------------------------------------------------------------------

    /**
     * Hours the local solar time at block x is ahead of the overworld clock: λ / 15 on a planet world running the
     * climate sun (east positive, ±12 at the date line), 0 elsewhere. THE offset every local time uses.
     */
    public static double longitudeOffsetHours(Level level, double bx) {
        return active(level) ? SolarTime.longitudeHours(bx) : 0.0;
    }

    /** The nautical time zone (whole hours, −12..12; round(λ / 15)) at block x, for display; 0 where there is none. */
    public static int zoneOffsetHours(Level level, double bx) {
        return SolarTime.zoneOf(longitudeOffsetHours(level, bx));
    }

    /** The local clock (ticks; tick 0 is local 06:00) at block x for the overworld clock {@code clock}. */
    public static long localClock(Level level, double bx, long clock) {
        return SolarTime.localClock(clock, longitudeOffsetHours(level, bx));
    }

    /** The local solar hour (0..24, 12 = local noon) at block (x, z) at the overworld clock {@code ticks}. */
    public static double localHour(Level level, double bx, double bz, long ticks) {
        return Season.hourOfDay(localClock(level, bx, ticks));
    }

    // ------------------------------------------------------------------
    // Local timeline tick and sun angle
    // ------------------------------------------------------------------

    /** Per-thread cache: same clock and φ within 0.01° give the same local tick. */
    private static final ThreadLocal<long[]> TICK_CACHE = ThreadLocal.withInitial(() -> new long[]{Long.MIN_VALUE, 0, 0});

    /**
     * The total ticks at which to sample the overworld day timeline for the local sun at a block: the local clock's day
     * plus the local sun's timeline tick (within half a day of the local clock).
     */
    public static long localTicks(Level level, long clock, double bx, double bz) {
        double phi = phiAtBlock(level, bx, bz);
        long lc = localClock(level, bx, clock);
        long q = Math.round(phi * 100.0);
        long[] c = TICK_CACHE.get();
        if (c[0] == lc && c[1] == q) return c[2];
        long t = SunModel.localTimelineTicks(lc, q / 100.0);
        c[0] = lc;
        c[1] = q;
        c[2] = t;
        return t;
    }

    /** The local sun at a block of a level at a clock tick (observer at sea level), at the place's local time. */
    public static SunState sunAt(Level level, long clock, double bx, double bz) {
        return SunModel.at(localClock(level, bx, clock), phiAtBlock(level, bx, bz), 0.0);
    }

    /**
     * Vanilla's sun angle (degrees) of the local sun: the phase of the local day ({@link SunModel#phaseAngleDeg}),
     * uniform in time by day and by night, above the horizon exactly while the real sun is. It feeds SUN_ANGLE,
     * MOON_ANGLE and STAR_ANGLE, and through them Iris's sunAngle and shadowAngle.
     */
    public static float sunAngleDeg(Level level, long clock, double bx, double bz) {
        double phi = phiAtBlock(level, bx, bz);
        long lc = localClock(level, bx, clock);
        return (float) SunModel.phaseAngleDeg(Season.doyContinuous(lc), Season.hourOfDay(lc), phi);
    }

    // ------------------------------------------------------------------
    // Reference position and the context position
    // ------------------------------------------------------------------

    /** The world spawn of each side, for position-free reads. */
    private static volatile double serverRefX, serverRefZ, clientRefX, clientRefZ;

    public static void setReference(Level level, double bx, double bz) {
        if (level.isClientSide()) { clientRefX = bx; clientRefZ = bz; } else { serverRefX = bx; serverRefZ = bz; }
    }

    public static double refX(Level level) {
        return level.isClientSide() ? clientRefX : serverRefX;
    }

    public static double refZ(Level level) {
        return level.isClientSide() ? clientRefZ : serverRefZ;
    }

    /** The block whose sun position-free day/night questions answer for on this thread (entity tick, bed use). */
    private static final ThreadLocal<BlockPos> CONTEXT = new ThreadLocal<>();

    public static BlockPos context() {
        return CONTEXT.get();
    }

    /** Sets the context position, returning the previous one (restore it with {@link #restoreContext}). */
    public static BlockPos withContext(BlockPos pos) {
        BlockPos old = CONTEXT.get();
        CONTEXT.set(pos);
        return old;
    }

    public static void restoreContext(BlockPos old) {
        if (old == null) CONTEXT.remove(); else CONTEXT.set(old);
    }

    // ------------------------------------------------------------------
    // Darkness
    // ------------------------------------------------------------------

    /** The local sky darkening at a block, as vanilla's level-wide value: (int) (15 − SKY_LIGHT_LEVEL). */
    public static int skyDarken(Level level, BlockPos pos) {
        float sky = level.environmentAttributes().getValue(EnvironmentAttributes.SKY_LIGHT_LEVEL, pos);
        return (int) (15.0F - sky);
    }

    /** Vanilla's isBrightOutside at a block: darkening below 4 (and not a fixed-time dimension). */
    public static boolean brightAt(Level level, BlockPos pos) {
        return !level.dimensionType().hasFixedTime() && skyDarken(level, pos) < 4;
    }

    // ------------------------------------------------------------------
    // Waking up
    // ------------------------------------------------------------------

    /**
     * The clock tick to wake up at, after {@code clock}, for sleepers at the given blocks: the latest of their local
     * wake times ({@link #nextWake} at each bed's local clock). Never earlier than the next clock second, never later
     * than 36 h ahead.
     */
    public static long wakeTick(Level level, long clock, java.util.List<BlockPos> sleepers) {
        long best = clock + 20;
        for (BlockPos p : sleepers) {
            double phi = phiAtBlock(level, p.getX() + 0.5, p.getZ() + 0.5);
            long t = wakeAt(clock, phi, longitudeOffsetHours(level, p.getX() + 0.5));
            if (t > best) best = t;
        }
        return Math.min(best, clock + 36 * 1000);
    }

    /**
     * The overworld clock tick at which a sleeper at latitude {@code phi}, {@code offsetHours} of local time ahead of
     * the clock, wakes: {@link #nextWake} on the bed's local clock, taken back to the overworld clock.
     */
    public static long wakeAt(long clock, double phi, double offsetHours) {
        long off = SolarTime.offsetTicks(offsetHours);
        return nextWake(clock + off, phi) - off;
    }

    /**
     * The clear-sky darkening (as {@link #skyDarken}) at a tick of the overworld day timeline: its
     * {@code minecraft:gameplay/sky_light_level} track multiplies the overworld's 15 by a factor with linear keyframes
     * 1 at tick 133 and 11867, 0.2667 at 13670 and 22330 (wrapping), so darkening below 4 (factor above 11/15) holds
     * from tick 23478 through 12522. Mirrors {@code data/minecraft/timeline/day.json} of 26.2; rain and thunder darken
     * further, which the wake search leaves out (waking clears the weather in vanilla too).
     */
    static int timelineDarken(double tod) {
        double t = tod < 133.0 ? tod + 24000.0 : tod, f;
        if (t <= 11867.0) f = 1.0;
        else if (t <= 13670.0) f = 1.0 + (0.26666668 - 1.0) * (t - 11867.0) / (13670.0 - 11867.0);
        else if (t <= 22330.0) f = 0.26666668;
        else f = 0.26666668 + (1.0 - 0.26666668) * (t - 22330.0) / (24133.0 - 22330.0);
        float sky = (float) (15.0 * f);
        return (int) (15.0F - sky);
    }

    static boolean brightTick(double tod) {
        return timelineDarken(tod) < 4;
    }

    /**
     * The tick (of the local clock {@code clock}) at which a sleeper at effective latitude {@code phi} wakes, searched
     * in steps of 10 ticks (36 s of the day)
     * over the next 36 h, by the local timeline tick ({@link SunModel#localTimelineTicks}) that drives the bed's light:
     * <ol>
     *   <li>the first time the local timeline passes vanilla's wake marker (tick 0, the sun at
     *   {@code SunModel.vanillaAltitude(0)} = 12.4° in vanilla's day), so the bed is as bright as at vanilla's wake and
     *   one cannot lie down again at once;</li>
     *   <li>else (a low winter sun that never reaches that height) the first time the bed's sky turns bright
     *   ({@link #brightTick}: darkening below 4, the end of {@code isDarkOutside});</li>
     *   <li>else (the bed stays dark all day: polar night, or the polar circles' short winter days) the next sunrise
     *   ({@link SunModel#H0_DEG}), else the next civil dawn (the sun's centre rising through
     *   {@link SunModel#CIVIL_DEG}: the brightest part of a polar winter's day);</li>
     *   <li>else (deep polar night: no sunrise or civil dawn for days or weeks) the clock's next morning, 06:00 (clock
     *   tick 0, vanilla's wake time), as people in the polar night wake by the clock.</li>
     * </ol>
     * The wake marker and the brightening count only within a day of lying down (a low sun climbing out of polar night
     * may first light the bed only the day after: the next sunrise comes first then). The skip is therefore never
     * longer than to the next civil dawn or clock morning, about a day at most. In polar
     * night the bed is still dark when one wakes, so it can be slept in again at once and each sleep skips a further day.
     * That follows from polar night (as in the real Arctic there is no morning to wait for) and is accepted. In polar
     * day the bed is never dark, so one cannot sleep (as in vanilla's daytime). Sleeping in a daytime thunderstorm wakes
     * at the next morning, as in vanilla.
     */
    public static long nextWake(long clock, double phi) {
        long end = clock + 36 * 1000, day = clock + Season.TICKS_PER_DAY;   // marker and brightening: within a day
        double prevTod = Math.floorMod(SunModel.localTimelineTicks(clock, phi), Season.TICKS_PER_DAY);
        double prevAlt = SunModel.at(clock, phi, 0).altitudeDeg();
        boolean prevBright = brightTick(prevTod);
        long bright = -1, rise = -1, civil = -1;
        for (long t = clock + 10; t <= end; t += 10) {
            double tod = Math.floorMod(SunModel.localTimelineTicks(t, phi), Season.TICKS_PER_DAY);
            // wake marker: the timeline wraps from the morning's end of the day (> 18000) into its start (< 6000)
            if (prevTod > 18000.0 && tod < 6000.0 && t <= day) return t;
            boolean b = brightTick(tod);
            if (bright < 0 && b && !prevBright && t <= day) bright = t;
            if (rise < 0) {
                double a = SunModel.at(t, phi, 0).altitudeDeg();
                if (prevAlt < SunModel.H0_DEG && a >= SunModel.H0_DEG) rise = t;
                if (civil < 0 && prevAlt < SunModel.CIVIL_DEG && a >= SunModel.CIVIL_DEG) civil = t;
                prevAlt = a;
            }
            prevTod = tod;
            prevBright = b;
        }
        if (bright >= 0) return bright;
        if (rise >= 0) return rise;
        if (civil >= 0) return civil;
        long tod = Math.floorMod(clock, Season.TICKS_PER_DAY);   // clock tick 0 is 06:00
        return clock + (tod == 0 ? Season.TICKS_PER_DAY : Season.TICKS_PER_DAY - tod);
    }

    /** Next tick (step 10 ticks) at which the local sun's centre rises through {@link SunModel#H0_DEG}; else the next local noon. */
    public static long nextSunrise(long clock, double phi) {
        double prev = SunModel.at(clock, phi, 0).altitudeDeg();
        for (long t = clock + 10; t <= clock + 36 * 1000; t += 10) {
            double a = SunModel.at(t, phi, 0).altitudeDeg();
            if (prev < SunModel.H0_DEG && a >= SunModel.H0_DEG) return t;
            prev = a;
        }
        long tod = Math.floorMod(clock, Season.TICKS_PER_DAY);
        long toNoon = Math.floorMod(6000 - tod, Season.TICKS_PER_DAY);
        return clock + (toNoon == 0 ? Season.TICKS_PER_DAY : toNoon);
    }
}
