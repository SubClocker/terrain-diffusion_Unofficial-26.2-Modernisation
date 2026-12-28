package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.pipeline.FastNoiseLite;
import com.github.xandergos.terraindiffusionmc.weather.ClientPages.Column;
import com.github.xandergos.terraindiffusionmc.weather.core.AirOut;
import com.github.xandergos.terraindiffusionmc.weather.core.Thermo;

/**
 * The weather around this game's player, as the server last reported it, eased so changes come
 * on gradually. Read by the rendering hooks (sky, rain and snow, clouds) and the weather display;
 * kept in common code so the shared mixins can reach it, but written only on the client.
 *
 * <p>The server gives the mean wind where the player stands and how gusty it is there; the
 * gusts and lulls themselves, and the wind's veering about its mean, are made here, each game
 * its own, from noise on three time scales (about 20, 6 and 2 seconds).
 */
public final class ClientWeather {
    /**
     * Ticks without a report after which the server is taken not to run regional weather. 30 s: on a single-player
     * world a CPU stall holds the integrated server's packets back for seconds while the client keeps ticking, and at
     * 5 s the shaders flipped to the pack's own sky and clouds (and the cloud base to an estimate) until it caught up.
     * Leaving the world ({@link #reset()}) and changing dimension ({@link #forgetReports()}) end it at once.
     */
    private static final int STALE_TICKS = 600;

    private static volatile Thread clientThread;
    private static int sinceReport = Integer.MAX_VALUE;
    private static float targetRain, targetThunder, targetCloud, targetShift, targetU, targetV;
    private static float rain, oRain, thunder, oThunder, cloud, shift, windU, windV;
    private static float targetLocalU, targetLocalV, targetGust, targetTemp, targetHumidity, targetElevation;
    private static float localU, localV, gustiness, temperature, humidity, elevation;
    /** The wind now, gusts included (m/s, x east, z south), and the strongest of the last ten seconds. */
    private static float gustU, gustV, oGustU, oGustV, peak;
    /** This tick's and last tick's gust factor (the gust speed over the mean), for the open-air gusts. */
    private static float gustFactor = 1f, oGustFactor = 1f;
    /**
     * The open-air wind of the area around the player (m/s, x east, z south), smoothed: never sheltered by the roof or
     * walls the player stands under. Foliage sway, rain slant and the shaders' wind follow it, so walking into a house
     * does not calm the whole valley.
     */
    private static float openU, openV;
    /** Block y of the top of the column under the player (client heightmap), NaN before it is known. */
    private static volatile double obsTopY = Double.NaN;
    private static final float[] RECENT = new float[200];
    private static int recentAt;
    private static long ticks;
    private static final FastNoiseLite STRENGTH = noise(0x6057), VEER = noise(0x7EE2);
    /** The cloud layers' drift (§3.4). */
    private static final ClientPages.Drift DRIFT = new ClientPages.Drift();
    private static boolean cloudsHeld;
    /** The latest weather2 values (null before the first), its world geometry, and ticks since it came. */
    private static volatile WeatherPayload2 latest2;
    private static int since2 = Integer.MAX_VALUE;
    /**
     * Water on the ground around the player (mm): the film that wets every surface, and the water
     * standing in hollows (puddles). Filled by the rain that falls here, emptied by evaporation
     * (sun, wind, dry and warm air) and, for puddles, by soaking away.
     */
    private static float film, puddle;
    /** Dew on open surfaces (mm of water) and the surface's temperature it formed at (degC), see {@link #dewStep}. */
    private static float dewMm, dewSurfaceC = 10f;

    private ClientWeather() {
    }

    /** Called once on the client thread at start-up. */
    public static void setClientThread(Thread t) {
        clientThread = t;
    }

    public static boolean onClientThread() {
        return Thread.currentThread() == clientThread;
    }

    /** True while the server keeps reporting regional weather. */
    public static boolean active() {
        return sinceReport < STALE_TICKS;
    }

    public static void receive(WeatherPayload p) {
        targetRain = p.rain();
        targetThunder = p.thunder();
        targetCloud = p.cloud();
        targetShift = p.tempShift();
        targetU = p.windU();
        targetV = p.windV();
        targetLocalU = p.localU();
        targetLocalV = p.localV();
        targetGust = p.gustiness();
        targetTemp = p.temperature();
        targetHumidity = p.humidity();
        targetElevation = p.elevation();
        if (!active()) {   // first report: start where the weather is, not from nothing
            rain = oRain = targetRain;
            thunder = oThunder = targetThunder;
            cloud = targetCloud;
            shift = targetShift;
            windU = targetU;
            windV = targetV;
            localU = targetLocalU;
            localV = targetLocalV;
            gustiness = targetGust;
            temperature = targetTemp;
            humidity = targetHumidity;
            elevation = targetElevation;
            java.util.Arrays.fill(RECENT, 0f);
        }
        sinceReport = 0;
        // without weather2 (an older server) the cloud layers follow a column made from the regional surface wind
        if (since2 >= STALE_TICKS) {
            float[] col = ClientPages.Column.blank();
            float ground = targetElevation - 1.6f;
            ClientPages.Column.legacy(col, targetU, targetV, ground, targetTemp,
                    (float) Thermo.dewPoint(targetTemp, Math.max(0.01f, targetHumidity)));
            DRIFT.target(col, metresPerBlock(), seaLevel());
        }
    }

    /** The decoded atmosphere pages (FAR, AIR, TERRAIN), for the client diagnosis and the sibling's grids and maps. */
    private static final ClientPages.Store PAGES = new ClientPages.Store();

    /** The decoded atmosphere pages ({@code weather_grid5}); never null, pages null until received. */
    public static ClientPages.Store pages() {
        return PAGES;
    }

    /**
     * Bumps whenever the client's pages are dropped (leaving a world, changing dimension): a page decoded for an
     * earlier epoch is not stored.
     */
    private static volatile int pageEpoch;
    /** Ticks since the last page was stored; pages older than {@link #PAGE_STALE_TICKS} are dropped. */
    private static int sincePage = Integer.MAX_VALUE;
    /** About three far-page periods (400 ticks) without any page: the server no longer sends them here. */
    static final int PAGE_STALE_TICKS = 1200;

    /** The page epoch now (client thread, when a page payload arrives). */
    public static int pageEpoch() {
        return pageEpoch;
    }

    /** Drops the pages (client thread): a dimension change, or the server stopped sending them. */
    public static void dropPages() {
        pageEpoch++;
        PAGES.clear();
        sincePage = Integer.MAX_VALUE;
    }

    /** A decoded page (client thread; the decode ran on {@code td-weather-client}). */
    public static void receivePage(com.github.xandergos.terraindiffusionmc.weather.core.FieldCodec.Page page) {
        PAGES.put(page);
        sincePage = 0;
    }

    /** A decoded page of the given epoch (client thread): dropped when the pages were reset since it arrived. */
    public static void receivePage(com.github.xandergos.terraindiffusionmc.weather.core.FieldCodec.Page page, int epoch) {
        if (epoch != pageEpoch) return;
        receivePage(page);
    }

    /** The server's weather2 report (client thread). */
    public static void receive2(WeatherPayload2 p) {
        latest2 = p;
        since2 = 0;
        reports++;
        DRIFT.target(p.v(), p.mpb(), p.seaLevel());
    }

    /** Metres per block of the world: weather2's, else this side's world scale (single player, or a guess). */
    public static double metresPerBlock() {
        WeatherPayload2 p = latest2;
        return p != null && p.mpb() > 0f ? p.mpb() : WeatherService.metresPerBlock();
    }

    /** Block y of the sea surface: weather2's, else this side's world. */
    public static int seaLevel() {
        WeatherPayload2 p = latest2;
        return p != null ? p.seaLevel() : com.github.xandergos.terraindiffusionmc.world.HeightConverter.seaLevel();
    }

    /**
     * Called every client tick.
     *
     * @param clock the overworld clock ({@code getOverworldClockTime()}; 0 is 06:00), for the sun that dries the ground
     */
    public static void tick(long clock) {
        tick(clock, vanillaSunSin(clock));
    }

    /** The vanilla day's sun height (sine of its altitude, signed): 0 at 06:00 and 18:00, 1 at noon. */
    public static double vanillaSunSin(long clock) {
        return Math.sin(2.0 * Math.PI * Math.floorMod(clock, 24000L) / 24000.0);
    }

    /**
     * One client tick.
     *
     * @param sunSin sine of the sun's altitude at the player (signed: negative below the horizon), from the climate sun
     *               where it rules the overworld ({@code LocalSun.sunAt}), else {@link #vanillaSunSin}; it dries the
     *               ground and burns off the dew
     */
    public static void tick(long clock, double sunSin) {
        if (sinceReport < Integer.MAX_VALUE) sinceReport++;
        if (since2 < Integer.MAX_VALUE) since2++;
        if (sincePage < Integer.MAX_VALUE && ++sincePage >= PAGE_STALE_TICKS) dropPages();
        oRain = rain;
        oThunder = thunder;
        rain = approach(rain, targetRain, 0.01f);
        thunder = approach(thunder, targetThunder, 0.01f);
        cloud = approach(cloud, targetCloud, 0.005f);
        shift += (targetShift - shift) * 0.02f;
        windU += (targetU - windU) * 0.02f;
        windV += (targetV - windV) * 0.02f;
        // walking into the lee of a wall or out onto a ridge changes the wind within a second or two
        localU += (targetLocalU - localU) * 0.08f;
        localV += (targetLocalV - localV) * 0.08f;
        gustiness += (targetGust - gustiness) * 0.05f;
        temperature += (targetTemp - temperature) * 0.03f;
        humidity += (targetHumidity - humidity) * 0.03f;
        elevation += (targetElevation - elevation) * 0.05f;
        ticks++;
        gusts();
        // the clouds drift with their layers' winds
        DRIFT.tick(metresPerBlock(), active() && !cloudsHeld);
        // the HUD's mean wind at the player, smoothed over 40 ticks (2 s)
        WeatherPayload2 w = fresh2();
        float mean = w != null ? (float) Math.hypot(ClientPages.nz(w.v()[Column.WIND_U], 0f), ClientPages.nz(w.v()[Column.WIND_V], 0f))
                : (float) Math.hypot(localU, localV);
        float gi = w != null ? ClientPages.nz(w.v()[Column.GUST_I], gustiness) : gustiness;
        hudMean += (mean - hudMean) / 40f;
        hudI += (gi - hudI) / 40f;
        // the area's open-air wind, eased like the local wind (a second or two)
        float[] o = UVI.get();
        openWindTarget(o);
        openU += (o[0] - openU) * 0.08f;
        openV += (o[1] - openV) * 0.08f;
        groundWater(clock, (float) sunSin);
    }

    /** Rain level (the server's, 0..1) at and below which nothing falls: {@link WeatherService#RAIN_VISIBLE}. */
    private static final float VISIBLE = WeatherService.RAIN_VISIBLE;

    /**
     * The rain level as rendering sees it: 0 while nothing falls (the weather's rain level is a
     * smooth field whose edge and tail, below {@link #VISIBLE}, bring no rain), rising to 1 with
     * the heaviest rain. Vanilla's sky and rain, and shader packs' {@code rainStrength} and
     * {@code wetness}, read this.
     */
    public static float shownRain(float partialTick) {
        return shown(rain(partialTick));
    }

    /** Whether rain or snow falls where the player is (the client's {@code Level.isRaining()}). */
    public static boolean raining() {
        return rain > VISIBLE;
    }

    private static float shown(float r) {
        return r <= VISIBLE ? 0f : Math.min(1f, (r - VISIBLE) / (1f - VISIBLE));
    }

    /** Game hours per tick: a day of 24000 ticks is 24 hours (the calendar's time, FINAL_ATMOSPHERE §9.2). */
    private static final float HOURS_PER_TICK = 24f / 24000f;
    /**
     * Water wet surfaces hold, with the top of the soil that darkens with it (mm), and the most
     * that stands in a hollow (mm).
     */
    private static final float FILM_MM = 1.5f, PUDDLE_MM = 8f;
    /** Hollows gather the runoff of the ground around them: water in a puddle per mm of rain once surfaces are wet. */
    private static final float RUNOFF = 2.5f;
    /**
     * Water soaking into the ground (mm per game hour), on top of evaporation: from the puddles,
     * and from the wet film into the soil below (so wet ground dries even on a still, humid night).
     */
    private static final float SOAK_MM_H = 1.0f, FILM_SOAK_MM_H = 0.15f;
    /**
     * Shown rain level ({@link #shownRain}) from which rain wets the ground: the rain is drawn with
     * this much opacity and more, below it hardly at all (0.1 of the level is a rain level of
     * about 0.24, against the threshold of rain {@link #VISIBLE}).
     */
    private static final float WET_SHOWN = 0.1f;

    /**
     * Steps the water on the ground by one tick: rain (as mm per game hour, 8·rain² as in
     * {@link #legacyDetail}) wets surfaces in a few seconds and fills hollows; once it stops,
     * evaporation dries them at a rate from the sun on the ground (its height and the cloud),
     * the wind and how dry the air is, in the spirit of Penman's equation: about 0.7 mm per hour
     * at a sunny, breezy noon, 0.15 under a grey sky, a few hundredths on a still, humid night.
     * Water also soaks into the ground. Once nothing falls, in sun and wind wet ground dries in
     * about a minute and a half of play and puddles in four; under a grey sky in three and six; on
     * a still, humid night in eight and seven. Nothing dries in a frost, and puddles do not show
     * while frozen (see {@link #puddles()}).
     */
    private static void groundWater(long clock, float sunSin) {
        if (!active()) {
            film = puddle = dewMm = 0f;
            return;
        }
        float h = HOURS_PER_TICK;
        boolean snow = legacyPrecipType() == Thermo.SNOW;
        // only rain that can be seen wets the ground: the first tenth of the shown rain level (just
        // above the threshold of rain, at the tail of a shower or under an overcast's drizzle) is
        // drawn too faintly to see, and there the ground dries as after the rain
        float r = shown(rain) >= WET_SHOWN && !snow ? rain : 0f;
        float[] d = DEW_OUT.get();
        dewStep(dewMm, temperature, humidity, cloud, (float) Math.hypot(localU, localV), sunSin, r > 0f || shown(rain) > 0f, h, d);
        dewMm = d[0];
        dewSurfaceC = d[1];
        if (r > 0f) {
            float mmH = 8f * r * r;
            // even a drizzle wets surfaces within a few game minutes; what they do not hold runs into the hollows
            float wetted = Math.min(FILM_MM, film + Math.max(mmH, 2f) * h) - film;
            film += wetted;
            puddle = Math.min(PUDDLE_MM, puddle + Math.max(0f, mmH * h - wetted) * RUNOFF);
            return;
        }
        // sun on the ground: its height (sine of the local sun's altitude), thinned by the cloud
        float sunHeight = Math.max(0f, sunSin);
        float c = Math.max(0f, Math.min(1f, cloud));
        float sun = sunHeight * (1f - 0.75f * (float) Math.pow(c, 3.4));
        float t = temperature, rh = Math.max(0f, Math.min(1f, humidity));
        float vpd = (float) (6.112 * Math.exp(17.62 * t / (243.12 + t))) * (1f - rh);   // hPa
        float wind = (float) Math.hypot(localU, localV);
        float evap = 0.45f * sun + 0.008f * (1f + 0.5f * wind) * vpd;   // mm per game hour
        evap *= Math.max(0f, Math.min(1f, (t + 2f) / 4f));              // frozen: no drying
        evap = Math.max(evap, t > 0f ? 0.01f : 0f);
        film = Math.max(0f, film - (evap + (t > 0f ? FILM_SOAK_MM_H : 0f)) * h);
        puddle = Math.max(0f, puddle - (evap + (t > 0f ? SOAK_MM_H : 0f)) * h);
    }

    private static final ThreadLocal<float[]> DEW_OUT = ThreadLocal.withInitial(() -> new float[2]);
    /** Dew that gives the full sheen (mm), and the most that gathers (mm). */
    private static final float DEW_FULL_MM = 0.15f, DEW_MAX_MM = 0.4f;

    /**
     * One step of the dew on open surfaces (grass, leaves, the ground), pure, for probes. On a clear, calm night the
     * surfaces radiate their warmth to the sky and cool 2 to 6 K below the air; where they fall below the dew point,
     * dew condenses on them (up to 0.07 mm per game hour; real nights give 0.2 to 0.4 mm). Cloud returns the ground's
     * long-wave radiation and wind mixes the air down to it, so an overcast or windy night gives none. Once the sun is
     * up it dries 1.5 times as fast as wet ground (leaves dry quicker than soil), so it is gone 1.5 to 2 game hours
     * after sunrise; rain washes it into the wet film.
     *
     * @param mm       dew now (mm)
     * @param airC     air temperature (degC)
     * @param rh       relative humidity 0..1
     * @param cloud    cloud cover 0..1
     * @param wind     wind speed (m/s)
     * @param sunSin   sine of the sun's altitude at the place (signed; negative below the horizon)
     * @param raining  whether rain or snow falls
     * @param hours    game hours of the step
     * @param out      x the dew after the step (mm), y the surface temperature (degC)
     */
    public static void dewStep(float mm, float airC, float rh, float cloud, float wind, float sunSin, boolean raining,
                               float hours, float[] out) {
        float td = (float) Thermo.dewPoint(airC, Math.max(0.01f, Math.min(1f, rh)));
        float sunH = sunSin;
        float night = 1f - smoothstep(-0.05f, 0.15f, sunH);   // dew keeps forming until the sun is about 8 degrees up
        float calm = 1f - smoothstep(1.5f, 4.5f, wind);
        float c = Math.max(0f, Math.min(1f, cloud));
        float clear = 1f - (float) Math.pow(c, 1.5);
        float ts = airC - (2f + 4f * clear) * calm * night;
        out[1] = ts;
        if (raining) {
            out[0] = 0f;   // the rain's film takes over
            return;
        }
        float deficit = td - ts;
        float form = deficit > 0f ? 0.07f * Math.min(1f, deficit / 2f) * (0.3f + 0.7f * calm) : 0f;
        float dry = 0f;
        if (form <= 0f) {
            float sun = Math.max(0f, sunH) * (1f - 0.75f * (float) Math.pow(c, 3.4));
            float vpd = (float) (6.112 * Math.exp(17.62 * airC / (243.12 + airC))) * (1f - Math.max(0f, Math.min(1f, rh)));
            float evap = 0.45f * sun + 0.008f * (1f + 0.5f * wind) * vpd;
            dry = 1.5f * evap + (sunH > 0f ? 0.05f : 0f);
            // frozen dew (hoar frost) sublimes slowly until it thaws
            if (ts < 0f && airC < 0f) dry *= 0.3f;
        }
        out[0] = Math.max(0f, Math.min(DEW_MAX_MM, mm + (form - dry) * hours));
    }

    private static float smoothstep(float a, float b, float x) {
        float t = Math.max(0f, Math.min(1f, (x - a) / (b - a)));
        return t * t * (3f - 2f * t);
    }

    /** Dew on open surfaces around the player, 0 (none) to 1 (a full sheen, from 0.15 mm); 0 without the weather. */
    public static float dew() {
        return active() ? Math.min(1f, dewMm / DEW_FULL_MM) : 0f;
    }

    /** How much of the dew is hoar frost (the surfaces below freezing), 0..1. */
    public static float frost() {
        return 1f - smoothstep(-1f, 0.5f, dewSurfaceC);
    }

    /** How wet the ground's surfaces are where the player is, 0 (dry) to 1 (soaked). */
    public static float groundWet() {
        return active() ? film / FILM_MM : 0f;
    }

    /** How full the hollows are, 0 (no puddles) to 1 (the most that stands); 0 while frozen. */
    public static float puddles() {
        if (!active()) return 0f;
        float thaw = Math.max(0f, Math.min(1f, (temperature + 1f) / 2f));
        return Math.min(1f, puddle / PUDDLE_MM) * thaw;
    }

    /**
     * This tick's wind: the mean, scaled by gusts and lulls and turned a little either way. The
     * spread is about the gustiness times the mean; gusts are sharper than lulls (peaks of about
     * 1.3 times the mean in the open, 1.7 times among trees and buildings); light winds wander
     * most in direction.
     */
    private static void gusts() {
        float t = ticks / 20f;
        float g = gustiness;
        float factor = gustFactor(t, 0f, g);
        float mean = (float) Math.hypot(localU, localV);
        float veer = (1.6f * g + 1.2f / (1f + mean))
                * (0.7f * VEER.GetNoise(t / 8f, 0f) + 0.3f * VEER.GetNoise(t / 3f, 50f));
        float cos = (float) Math.cos(veer), sin = (float) Math.sin(veer);
        oGustU = gustU;
        oGustV = gustV;
        oGustFactor = gustFactor;
        gustFactor = factor;
        gustU = (localU * cos - localV * sin) * factor;
        gustV = (localU * sin + localV * cos) * factor;
        RECENT[recentAt] = (float) Math.hypot(gustU, gustV);
        recentAt = (recentAt + 1) % RECENT.length;
        float p = 0f;
        for (float v : RECENT) p = Math.max(p, v);
        peak = p;
    }

    /** The gust over the mean wind at second t for a gustiness g, {@code beside} blocks beside the player across the wind. */
    static float gustFactor(float t, float beside, float g) {
        float n = 0.55f * STRENGTH.GetNoise(t / 20f, beside / 60f) + 0.30f * STRENGTH.GetNoise(t / 6f, 50f + beside / 18f)
                + 0.15f * STRENGTH.GetNoise(t / 2f, 100f + beside / 6f);
        float up = Math.max(0f, n);
        return Math.max(0.05f, 1f + 2.3f * g * n + 2.6f * g * up * up);
    }

    private static FastNoiseLite noise(int seed) {
        FastNoiseLite f = new FastNoiseLite(seed);
        f.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        f.SetFrequency(1f);
        return f;
    }

    /** The reports no longer apply (a dimension change): inactive at once, until the server reports here. */
    public static void forgetReports() {
        sinceReport = Integer.MAX_VALUE;
        since2 = Integer.MAX_VALUE;
    }

    /** Forgets everything (on leaving a world). */
    public static void reset() {
        sinceReport = Integer.MAX_VALUE;
        rain = oRain = thunder = oThunder = cloud = shift = windU = windV = 0f;
        targetRain = targetThunder = targetCloud = targetShift = targetU = targetV = 0f;
        targetLocalU = targetLocalV = targetGust = targetTemp = targetHumidity = targetElevation = 0f;
        localU = localV = gustiness = temperature = humidity = elevation = 0f;
        gustU = gustV = oGustU = oGustV = peak = 0f;
        gustFactor = oGustFactor = 1f;
        openU = openV = 0f;
        obsTopY = Double.NaN;
        java.util.Arrays.fill(RECENT, 0f);
        film = puddle = 0f;
        DRIFT.reset();
        dropPages();
        latest2 = null;
        since2 = Integer.MAX_VALUE;
        hudMean = hudI = 0f;
        cells = java.util.List.of();
        obsX = obsY = obsZ = Double.NaN;
    }

    /**
     * The temperature of the room the player is in (degC, from weather2), or NaN outdoors, from a server without indoor
     * temperature or while weather2 is stale.
     */
    public static float indoorTemperature() {
        WeatherPayload2 w = fresh2();
        return w != null ? w.v()[ClientPages.Column.INDOOR] : Float.NaN;
    }

    /** Air temperature where the player stands (degC). */
    public static float temperature() {
        return temperature;
    }

    /** Relative humidity where the player stands (0..1). */
    public static float humidity() {
        return humidity;
    }

    /** The wind now, gusts included, towards +x (east), m/s. */
    public static float gustU(float partialTick) {
        return oGustU + (gustU - oGustU) * partialTick;
    }

    /** The wind now, gusts included, towards +z (south), m/s. */
    public static float gustV(float partialTick) {
        return oGustV + (gustV - oGustV) * partialTick;
    }

    /** The mean wind where the player stands (m/s). */
    public static float meanWindSpeed() {
        return (float) Math.hypot(localU, localV);
    }

    /** The mean wind where the player stands towards +x (east), m/s. */
    public static float localWindU() {
        return localU;
    }

    /** The mean wind where the player stands towards +z (south), m/s. */
    public static float localWindV() {
        return localV;
    }

    /** Spread of gusts and lulls relative to the mean wind where the player stands. */
    public static float gustiness() {
        return gustiness;
    }

    /** Height of the player's eye above sea level (m), as the server last reported it. */
    public static float elevation() {
        return elevation;
    }

    /** The strongest gust of the last ten seconds (m/s). */
    public static float peakGust() {
        return peak;
    }

    /**
     * The open-air wind of the area around the player towards +x (east), m/s: the wind out of doors where the player
     * is, not sheltered by the player's roof or walls (terrain shelter, valleys and ridges included). For what the whole
     * view shows (foliage sway, rain slant, shader wind); {@link #localWindU} is the wind the player feels.
     */
    public static float openWindU() {
        return openU;
    }

    /** The open-air wind of the area around the player towards +z (south), m/s; see {@link #openWindU}. */
    public static float openWindV() {
        return openV;
    }

    /** The open-air mean wind speed of the area around the player (m/s); see {@link #openWindU}. */
    public static float openWindSpeed() {
        return (float) Math.hypot(openU, openV);
    }

    /** The open-air wind now with gusts and lulls (m/s): {@link #openWindSpeed} times the gusts the player feels. */
    public static float openGust(float partialTick) {
        return openWindSpeed() * (oGustFactor + (gustFactor - oGustFactor) * partialTick);
    }

    /**
     * How much of the outdoor wind reaches the player (0..1): the wind felt ({@link #meanWindSpeed}, under the roof
     * and between the walls) over the open-air wind where the player stands ({@link #hudWind}); 1 in the open, in still
     * air and while the server reports no open-air wind.
     */
    public static float shelterFactor() {
        float open = hudMean;
        if (open < 0.5f || fresh2() == null) return 1f;
        return Math.max(0f, Math.min(1f, meanWindSpeed() / open));
    }

    public static float rain(float partialTick) {
        return oRain + (rain - oRain) * partialTick;
    }

    public static float thunder(float partialTick) {
        return oThunder + (thunder - oThunder) * partialTick;
    }

    public static float cloud() {
        return cloud;
    }

    /** Shift of the Minecraft temperature around the player (moves the snow line). */
    public static float temperatureShift() {
        return active() ? shift : 0f;
    }

    /**
     * Minecraft biome temperature of the mod's biomes around the player while the server reports regional weather:
     * the air temperature where the player stands ({@link WeatherService#mcOfCelsius}), so the rain or snow drawn
     * matches the weather display; NaN otherwise (keep vanilla's).
     */
    public static float mcTemperature() {
        return active() ? WeatherService.mcOfCelsius(temperature) : Float.NaN;
    }

    public static float windU() {
        return windU;
    }

    public static float windV() {
        return windV;
    }

    /** Whether the clouds stand still from the next tick on (the game's clock is frozen). */
    public static void holdClouds(boolean hold) {
        cloudsHeld = hold;
    }

    /** How far the low clouds have drifted towards +x (blocks): {@code cloudOffset(CLOUD_LOW, partialTick, 0)}. */
    public static double cloudX(float partialTick) {
        return cloudOffset(CLOUD_LOW, partialTick, 0);
    }

    /** How far the low clouds have drifted towards +z (blocks): {@code cloudOffset(CLOUD_LOW, partialTick, 1)}. */
    public static double cloudZ(float partialTick) {
        return cloudOffset(CLOUD_LOW, partialTick, 1);
    }

    // ------------------------------------------------------------------
    // The atmosphere contract, client data side (FINAL_ATMOSPHERE §9.2). Signatures frozen in B0; WP3 owns the bodies.
    // The B0 bodies are LEGACY: the weather where the player stands as the server last reported it (the position
    // arguments are not used yet), the same numbers the HUD, the sounds and the cloud renderer read today.
    // ------------------------------------------------------------------

    public static final int CLOUD_LOW = 0, CLOUD_MID = 1, CLOUD_HIGH = 2, CLOUD_VANILLA = 3, CLOUD_CB = 4;

    public record Wind(float u, float v, float gustiness) {}

    public record Sea(float hsWind, float tpWind, float hsSwell, float tpSwell, float swellDirX, float swellDirZ,
                      float fetchM, boolean onshore, byte waterKind) {}

    /**
     * Open-air state at a point (client thread; same record and semantics as the server's); never null. Near the player
     * (≤ 8 blocks) the server's weather2 values, blended to the page diagnosis over 8-24 blocks; over the AIR page
     * (96 fine cells) and the FAR page beyond, the diagnosis of {@link ClientPages#diagnose}; with neither, the legacy
     * weather at the player (source 3, 4 while the server reports nothing).
     */
    public static WeatherService.Air air(double x, double y, double z) {
        return airDetail(x, y, z).air();
    }

    /** Same point with everything known; fields the client data does not have are NaN, 0 or MIN_VALUE. */
    public static WeatherService.AirDetail airDetail(double x, double y, double z) {
        float[] v = POINT.get();
        if (!point(x, y, z, v)) return legacyDetail();
        AirOut o = new AirOut();
        o.tempC = v[Column.TEMP];
        o.humidity = v[Column.RH];
        o.windU = ClientPages.nz(v[Column.WIND_U], 0f);
        o.windV = ClientPages.nz(v[Column.WIND_V], 0f);
        o.gustiness = ClientPages.nz(v[Column.GUST_I], ClientPages.DEFAULT_GUST_I);
        o.cloudCover = ClientPages.nz(v[Column.CLOUD], 0f);
        o.lowCloud = ClientPages.nz(v[Column.LOW], 0f);
        o.precipRate = ClientPages.nz(v[Column.PRECIP], 0f);
        o.precipType = (int) ClientPages.nz(v[Column.PTYPE], 0f);
        o.sunAltitudeDeg = v[Column.SUN_ALT];
        o.directBeam = v[Column.BEAM];
        o.diffuse = v[Column.DIFFUSE];
        o.yearPhase = v[Column.YEAR_PHASE];
        o.dewPointC = v[Column.DEW];
        o.wetBulbC = v[Column.WET_BULB];
        o.pressureHpa = v[Column.PRESSURE];
        o.tFreeC = o.tDailyMeanC = o.tClimC = Float.NaN;
        o.blTopY = Integer.MIN_VALUE;
        o.cloudBaseY = iy(v[Column.CLOUD_BASE_Y]);
        o.cloudTopY = iy(v[Column.CLOUD_TOP_Y]);
        o.freezingLevelY = iy(v[Column.FREEZING_Y]);
        o.snowLevelY = o.fogTopY = Integer.MIN_VALUE;
        o.fog = ClientPages.nz(v[Column.FOG], 0f);
        o.visibilityM = v[Column.VISIBILITY];
        o.midCloud = v[Column.MID];
        o.highCloud = v[Column.HIGH];
        o.thunder = ClientPages.nz(v[Column.THUNDER], 0f);
        o.thunderDistanceM = Float.NaN;
        o.snowFraction = ClientPages.nz(v[Column.SNOW_FRACTION], o.precipType == Thermo.SNOW ? 1f : 0f);
        o.accumMmPerGameSecond = ClientPages.nz(v[Column.ACCUM], o.precipRate * 72f / 3600f);
        o.freeU = v[Column.FREE_U];
        o.freeV = v[Column.FREE_V];
        o.lowCloudU = v[Column.LOWCLOUD_U];
        o.lowCloudV = v[Column.LOWCLOUD_V];
        o.gustPeakFactor = ClientPages.nz(v[Column.GUST_PEAK], 1f + 2.5f * o.gustiness);
        o.snowDepthM = ClientPages.nz(v[Column.SNOW_DEPTH], 0f);
        o.soilWetness = o.recentRainMm = o.waterTempC = Float.NaN;
        o.waterKind = waterKindAt((int) Math.floor(x), (int) Math.floor(z));
        o.poolDeltaK = ClientPages.nz(v[Column.POOL_DK], 0f);
        o.microDeltaK = ClientPages.nz(v[Column.MICRO_DK], 0f);
        o.sunAzimuthDeg = Float.NaN;
        o.belowGround = v[Column.BELOW_GROUND] > 0.5f;
        WeatherPayload2 w = fresh2();
        o.source = w != null ? w.source() : PAGES.far() != null ? PAGES.far().source : 4;
        o.generation = generation();
        return WeatherService.AirDetail.of(o);
    }

    /** Open-air U, V and I at a point (see {@link #air}). */
    public static Wind windAt(double x, double y, double z) {
        float[] uvi = new float[3];
        windAt(x, y, z, uvi);
        return new Wind(uvi[0], uvi[1], uvi[2]);
    }

    /** Allocation-free {@link #windAt(double, double, double)}: outUVI = {U, V, I}. */
    public static void windAt(double x, double y, double z, float[] outUVI) {
        float[] v = POINT.get();
        if (!point(x, y, z, v)) {
            outUVI[0] = localU;
            outUVI[1] = localV;
            outUVI[2] = gustiness;
            return;
        }
        outUVI[0] = ClientPages.nz(v[Column.WIND_U], 0f);
        outUVI[1] = ClientPages.nz(v[Column.WIND_V], 0f);
        outUVI[2] = ClientPages.nz(v[Column.GUST_I], ClientPages.DEFAULT_GUST_I);
    }

    /**
     * The open-air wind now at a place, with the gusts and lulls the player at (hereX, hereZ) sees and feels: a gust gets
     * there as much earlier or later as the wind needs for the way, and beside the player it is a little another one.
     */
    public static float gustAt(double x, double y, double z, double hereX, double hereZ) {
        float[] uvi = UVI.get();
        windAt(x, y, z, uvi);
        double speed = Math.hypot(uvi[0], uvi[1]);
        if (speed < 0.01) return 0f;
        double u = uvi[0] / speed, v = uvi[1] / speed, dx = x - hereX, dz = z - hereZ;
        return (float) speed * gustFactor((float) (ticks / 20.0 - (dx * u + dz * v) / Math.max(speed, 1.5)), (float) (dz * u - dx * v), uvi[2]);
    }

    /** |V| at the player smoothed over 40 ticks, m/s (the HUD's "W"). */
    public static float hudWind() {
        return hudMean;
    }

    /** The HUD's expected peak gust, m/s: hudWind()·(1 + 2.5·I). */
    public static float hudGust() {
        return hudMean * (1f + 2.5f * hudI);
    }

    /**
     * How far cloud layer {@code layer} has drifted with its wind, blocks (axis 0 = x, 1 = z), integrated every tick at
     * V/(20·mpb) blocks per tick: 10 m/s moves a layer 12 km of world per game day at every world scale (§3.4).
     */
    public static double cloudOffset(int layer, float partialTick, int axis) {
        return DRIFT.offset(layer, partialTick, axis);
    }

    /** The wind moving cloud layer {@code layer} now, m/s (axis 0 = x, 1 = z); see {@link ClientPages.Column#layerWind}. */
    public static float cloudWind(int layer, int axis) {
        return DRIFT.wind(layer, axis);
    }

    /** Precipitation type at a point (Air.precipType): the point's (see {@link #air}), else the legacy rule at the player. */
    public static int precipTypeAt(double x, double y, double z) {
        float[] v = POINT.get();
        if (!point(x, y, z, v)) return legacyPrecipType();
        return ClientPages.nz(v[Column.PRECIP], 0f) > 0f ? (int) ClientPages.nz(v[Column.PTYPE], 0f) : Thermo.NONE;
    }

    /**
     * Biome#getTemperature for mod biomes, the server's mapping (Thermo.mcTemperature of the wet-bulb temperature) at the
     * point from weather2 and the pages; NaN (keep vanilla's) when the client has neither.
     */
    public static float mcTemperatureAt(int x, int y, int z) {
        // only a physical view's temperature uses the wet-bulb mapping: under legacy physics the server keeps the biome's
        // base temperature plus the weather anomaly, and the client must agree with it on rain versus snow
        WeatherPayload2 w = fresh2();
        int source = w != null ? w.source() : PAGES.far() != null ? PAGES.far().source : 4;
        if (source > 2) return Float.NaN;
        float[] v = POINT.get();
        if (!point(x + 0.5, y + 0.5, z + 0.5, v) || Float.isNaN(v[Column.WET_BULB])) return Float.NaN;
        return Thermo.mcTemperature(v[Column.WET_BULB]);
    }

    /** WaterKind ordinal of a block column (TERRAIN page per 4×4 blocks, else the AIR page's majority); LAND if unknown. */
    public static byte waterKindAt(int x, int z) {
        return MICRO.waterKind(x, z);
    }

    /** Sea state at a column: the wind sea of the local wind over an open-sea (200 km) or lake (5 km) fetch; no swell yet. */
    public static Sea seaAt(double x, double z) {
        byte kind = waterKindAt((int) Math.floor(x), (int) Math.floor(z));
        float[] uvi = UVI.get();
        windAt(x, seaLevel() + 2, z, uvi);
        double u = Math.hypot(uvi[0], uvi[1]);
        double fetch = kind == 1 ? 200_000.0 : kind == 2 ? 5_000.0 : kind == 3 ? 200.0 : 0.0;
        double[] hs = new double[2];
        ClientPages.windSea(u, fetch, hs);
        return new Sea((float) hs[0], (float) hs[1], 0f, 0f, 0f, 0f, fetch > 0 ? (float) fetch : Float.NaN, false, kind);
    }

    /** Generation of the client's weather data: bumps with every page and weather2 report. */
    public static long generation() {
        WeatherPayload2 w = latest2;
        return Math.max(PAGES.generation(), w != null ? w.generation() : 0L) + reports;
    }

    /** The pages as a client-side regional view (FAR). */
    public static com.github.xandergos.terraindiffusionmc.weather.core.RegionalView regionalView() {
        return REGIONAL;
    }

    /** The pages as a client-side micro field (AIR, TERRAIN). */
    public static com.github.xandergos.terraindiffusionmc.weather.core.MicroField microField() {
        return MICRO;
    }

    /**
     * Block y of the top of the column under the player (client thread, every tick, from {@code WeatherClientNet}): the
     * client heightmap, so the area's open-air wind is taken above the ground when the player is in a cave or cellar.
     */
    public static void observerTop(double y) {
        obsTopY = y;
    }

    /**
     * The target of the area's open-air wind ({U, V, I}): weather2 and the pages at the player's eye (open air, no
     * roof), or the pages just above the top of the column when the eye is under the natural ground (a cave, a mine);
     * without either, the regional wind the server reports (never the sheltered wind at the player).
     */
    private static void openWindTarget(float[] out) {
        double x = obsX, y = obsY, z = obsZ, top = obsTopY;
        if (!Double.isNaN(x)) {
            float[] v = POINT.get();
            // under the natural ground (the server's word; a house or a roof does not count), else, without weather2,
            // deep under the top of the column
            WeatherPayload2 w = fresh2();
            boolean below = w != null ? w.v()[Column.BELOW_GROUND] > 0.5f : !Double.isNaN(top) && y < top - 8;
            boolean have = below && !Double.isNaN(top)
                    ? ClientPages.diagnose(PAGES, x, top + 1.6, z, v)   // over the surface: weather2 is under the rock
                    : point(x, y, z, v);
            if (have) {
                out[0] = ClientPages.nz(v[Column.WIND_U], 0f);
                out[1] = ClientPages.nz(v[Column.WIND_V], 0f);
                out[2] = ClientPages.nz(v[Column.GUST_I], gustiness);
                return;
            }
        }
        out[0] = windU;
        out[1] = windV;
        out[2] = gustiness;
    }

    /** Where the player's eye is (client thread, every tick, from {@code WeatherClientNet}). */
    public static void observer(double x, double y, double z) {
        obsX = x;
        obsY = y;
        obsZ = z;
    }

    /** The convective cells of the last {@code weather_cells1} (immutable; empty while there are none). */
    public static java.util.List<com.github.xandergos.terraindiffusionmc.weather.core.ConvCell> cells() {
        return cells;
    }

    /** A {@code weather_cells1} report (client thread). */
    public static void receiveCells(WeatherCellsPayload p) {
        cells = p.cells();
    }

    private static final ThreadLocal<float[]> POINT = ThreadLocal.withInitial(Column::blank),
            DIAG = ThreadLocal.withInitial(Column::blank), UVI = ThreadLocal.withInitial(() -> new float[3]);
    private static final com.github.xandergos.terraindiffusionmc.weather.core.RegionalView REGIONAL = new ClientPages.PagesRegional(PAGES);
    private static final ClientPages.PagesMicro MICRO = new ClientPages.PagesMicro(PAGES);
    private static volatile double obsX = Double.NaN, obsY = Double.NaN, obsZ = Double.NaN;
    private static volatile java.util.List<com.github.xandergos.terraindiffusionmc.weather.core.ConvCell> cells = java.util.List.of();
    private static float hudMean, hudI;
    private static long reports;

    /** One weather2 value ({@link Column} index), NaN before the first, while stale, or from a server without it. */
    public static float w2(int index) {
        WeatherPayload2 w = fresh2();
        return w != null && index >= 0 && index < w.v().length ? w.v()[index] : Float.NaN;
    }

    /** weather2 while it is fresh, else null. */
    /**
     * The regional column at the player from weather2 (cloud base a.s.l. {@code Column.CLOUD_BASE_M}, tropopause
     * {@code Column.Z_TROP}, ...), or null when there is no fresh one. Read-only.
     */
    public static float[] column() {
        WeatherPayload2 w = fresh2();
        return w == null ? null : w.v();
    }

    private static WeatherPayload2 fresh2() {
        WeatherPayload2 w = latest2;
        return w != null && since2 < STALE_TICKS ? w : null;
    }

    /** The point's Column values: weather2 near the player blended into the page diagnosis; false with neither. */
    private static boolean point(double x, double y, double z, float[] out) {
        WeatherPayload2 w = fresh2();
        float[] diag = DIAG.get();
        boolean have = ClientPages.diagnose(PAGES, x, y, z, diag);
        double d = Double.isNaN(obsX) ? 0.0
                : Math.sqrt((x - obsX) * (x - obsX) + (y - obsY) * (y - obsY) + (z - obsZ) * (z - obsZ));
        return ClientPages.blend(w != null ? w.v() : null, have ? diag : null, d, out);
    }

    private static int iy(float y) {
        return Float.isNaN(y) ? Integer.MIN_VALUE : Math.round(y);
    }

    /**
     * The weather at the player as the contract's records (source 3; 4 while the server reports nothing):
     * precipRate = 8·rain² mm/h (the inverse of §9.2's rain = sqrt(P/8 mm/h)); cloud cover = today's sky cover.
     */
    private static WeatherService.AirDetail legacyDetail() {
        AirOut o = new AirOut();
        double pHpa = Thermo.pressure(elevation);
        o.tempC = temperature;
        o.humidity = humidity;
        o.windU = localU;
        o.windV = localV;
        o.gustiness = gustiness;
        o.cloudCover = cloud;
        o.lowCloud = cloud;
        o.precipRate = 8f * rain * rain;
        o.precipType = legacyPrecipType();
        o.sunAltitudeDeg = o.directBeam = o.diffuse = o.yearPhase = Float.NaN;   // no clock on the client data side yet
        o.sunAzimuthDeg = Float.NaN;
        o.dewPointC = (float) Thermo.dewPoint(temperature, humidity);
        o.wetBulbC = (float) Thermo.wetBulb(temperature, humidity, pHpa);
        o.pressureHpa = (float) pHpa;
        o.tFreeC = o.tDailyMeanC = o.tClimC = Float.NaN;
        o.blTopY = o.cloudBaseY = o.cloudTopY = o.freezingLevelY = o.snowLevelY = o.fogTopY = Integer.MIN_VALUE;
        o.visibilityM = o.midCloud = o.highCloud = Float.NaN;
        o.thunder = thunder;
        o.thunderDistanceM = Float.NaN;
        o.snowFraction = o.precipType == Thermo.SNOW ? 1f : 0f;
        o.accumMmPerGameSecond = o.precipRate * 72f / 3600f;
        o.freeU = o.lowCloudU = windU;
        o.freeV = o.lowCloudV = windV;
        o.gustPeakFactor = 1f + 2.5f * gustiness;
        o.soilWetness = o.recentRainMm = o.waterTempC = Float.NaN;
        o.source = active() ? 3 : 4;
        o.generation = 0L;
        return WeatherService.AirDetail.of(o);
    }

    /** Rain or snow at the player by the shared wet-bulb rule (vanilla decides it from the biome, which common code cannot see). */
    private static int legacyPrecipType() {
        if (!(rain > 0f)) return Thermo.NONE;
        double tw = Thermo.wetBulb(temperature, humidity, Thermo.pressure(elevation));
        return Thermo.precipType(8.0 * rain * rain, tw, temperature, 0, 0, false);
    }

    private static float approach(float v, float target, float step) {
        return v < target ? Math.min(target, v + step) : Math.max(target, v - step);
    }
}
