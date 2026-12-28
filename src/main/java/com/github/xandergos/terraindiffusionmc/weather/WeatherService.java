package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.weather.core.SolarTime;
import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig;
import com.github.xandergos.terraindiffusionmc.weather.core.AirModel;
import com.github.xandergos.terraindiffusionmc.weather.core.AirOut;
import com.github.xandergos.terraindiffusionmc.weather.core.ConvCell;
import com.github.xandergos.terraindiffusionmc.weather.core.LocalWindKernel;
import com.github.xandergos.terraindiffusionmc.weather.core.MicroSample;
import com.github.xandergos.terraindiffusionmc.weather.core.PointTerrain;
import com.github.xandergos.terraindiffusionmc.weather.core.RegionalSample;
import com.github.xandergos.terraindiffusionmc.weather.core.RegionalView;
import com.github.xandergos.terraindiffusionmc.weather.core.Stubs;
import com.github.xandergos.terraindiffusionmc.weather.core.SunModel;
import com.github.xandergos.terraindiffusionmc.weather.core.SunState;
import com.github.xandergos.terraindiffusionmc.weather.core.Thermo;
import com.github.xandergos.terraindiffusionmc.weather.core.WeatherTime;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.Loaded;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiomeMembership;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Runs the regional weather of a Terrain Diffusion overworld on the server: answers where it
 * rains, snows and thunders for the game's own checks (snow cover, lightning, mobs and blocks in
 * the rain), and tells every player the weather where they stand, for the sky, the rain or snow
 * they see, the clouds and the weather display: the temperature and humidity at their altitude
 * and the wind as the land around them shapes it ({@link LocalWind}).
 *
 * <p>Vanilla's single world-wide weather cycle is set aside while this runs. The {@code /weather}
 * command still works: it puts every place under clear sky, rain or thunder for its duration.
 */
public final class WeatherService {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(WeatherService.class);
    private static final float RES = WorldPipelineModelConfig.nativeResolution();
    /** Degrees C to Minecraft biome temperature (0.15 is the snow line, ~0.045 per degree). */
    public static final float MC_PER_DEGREE = 0.045f;
    /** Ticks between weather updates sent to players. */
    private static final int SEND_EVERY = 20;
    /** Ticks a cached sample stays valid, and its cell size in blocks. */
    private static final int CACHE_TICKS = 40, CACHE_BLOCKS = 64;

    private static volatile boolean active;
    private static volatile WeatherModel model;
    /** The weather carried by the wind around the players ({@link WeatherSim}), stepped on the grid worker. */
    private static volatile WeatherSim sim;
    private static volatile Thread serverThread;
    /** The {@code /weather} command in force (one immutable record, so readers never see a kind of one and an end of another). */
    private static volatile CommandOverride override = CommandOverride.NONE;
    /** Bumps with every {@code /weather} command (part of the caches' generation). */
    private static volatile long overrideGeneration;
    /** The overworld's {@link WeatherClock}, attached at the first tick after start. */
    private static volatile WeatherClock weatherClock;
    private static final ConcurrentHashMap<Long, Cached> CACHE = WorldCaches.kept(new ConcurrentHashMap<>());
    private static final ConcurrentHashMap<Long, Cached> RECENT = WorldCaches.kept(new ConcurrentHashMap<>());

    private record Cached(long tick, WeatherModel.Sample s) {
    }

    /**
     * Day of the year (0 = 1 Jan, continuous) from the overworld clock, set on the server thread every tick: the
     * season every weather query of this tick uses ({@link Seasons}). NaN before the first tick (no seasons).
     */
    private static volatile double seasonDoy = Double.NaN;
    /** The climate under each 64-block cell for {@link #temperatureAt}: {temperature, elevation, lapse}. Static. */
    private static final ConcurrentHashMap<Long, float[]> CLIMATE_CACHE = WorldCaches.kept(new ConcurrentHashMap<>());
    /** Annual normals per 64-block cell for {@link #normalsAt}: {temperature, elevation, lapse, precip, amplitude}. */
    private static final ConcurrentHashMap<Long, float[]> NORMALS = WorldCaches.kept(new ConcurrentHashMap<>());

    /**
     * A {@code /weather} command: 0 none, 1 clear, 2 rain, 3 thunder, until a game tick. {@link #apply} is today's
     * override of a weather sample.
     */
    public record CommandOverride(int kind, long until) {
        public static final CommandOverride NONE = new CommandOverride(0, 0L);

        /** Whether it is in force at a game tick. */
        public boolean active(long tick) {
            return kind != 0 && tick < until;
        }

        /** A weather sample under this command at a game tick. */
        public WeatherModel.Sample apply(WeatherModel.Sample s, long tick) {
            if (!active(tick)) return s;
            return switch (kind) {
                case 1 -> s.with(0f, 0f, Math.min(s.cloud(), 0.3f))
                        .withLayers(Math.min(s.form(), 0.3f), s.mid() * 0.3f, s.high() * 0.6f, s.lens());
                case 2 -> s.with(Math.max(s.rain(), 0.8f), s.thunder(), 1f)
                        .withLayers(s.thunder() > 0.3f ? 0f : 0.92f, Math.max(s.mid(), 0.85f), Math.max(s.high(), 0.7f), 0f);
                default -> s.with(1f, Math.max(s.thunder(), 0.8f), 1f)
                        .withLayers(0f, Math.max(s.mid(), 0.5f), Math.max(s.high(), 0.6f), 0f);
            };
        }
    }

    /** The {@code /weather} command in force (or {@link CommandOverride#NONE}). */
    public static CommandOverride currentOverride() {
        return override;
    }

    private WeatherService() {
    }

    /** Starts the weather for a Terrain Diffusion overworld with the given seed (on the server thread). */
    public static void start(long seed) {
        if (!TerrainDiffusionConfig.regionalWeather()) {
            stop();
            return;
        }
        LegacyEngine.INSTANCE.stop();
        weatherClock = null;
        WorldHooks.reset();
        model = new WeatherModel(seed);
        sim = new WeatherSim(model, GROUND);
        com.github.xandergos.terraindiffusionmc.weather.planet.GcmService.stop();
        gcmStarted = false;
        Seasons.setScale(TerrainDiffusionConfig.readDouble("weather.seasons.scale", 1.0));
        CLIMATE_CACHE.clear();
        NORMALS.clear();
        serverThread = Thread.currentThread();
        override = CommandOverride.NONE;
        CACHE.clear();
        RECENT.clear();
        AirCache.clear();
        active = true;
        LandWind.ahead();
        com.github.xandergos.terraindiffusionmc.weather.snow.Snowpack.start(SERVER == null ? null : SERVER.overworld());
    }

    public static void stop() {
        active = false;
        com.github.xandergos.terraindiffusionmc.weather.snow.Snowpack.stop();
        com.github.xandergos.terraindiffusionmc.weather.planet.GcmService.stop();
        gcmStarted = false;
        weatherClock = null;
        WeatherClock.detach();
        WorldHooks.reset();
        model = null;
        sim = null;
        LegacyEngine.INSTANCE.stop();
        ColumnEngine.stop();
        serverThread = null;
        override = CommandOverride.NONE;
        seasonDoy = Double.NaN;
        CACHE.clear();
        RECENT.clear();
        CLIMATE_CACHE.clear();
        NORMALS.clear();
        AirCache.clear();
    }

    /** Whether this level's weather is regional (the server's Terrain Diffusion overworld). */
    public static boolean governs(Level level) {
        return active && !level.isClientSide() && level.dimension() == Level.OVERWORLD;
    }

    /** True on the server thread while regional weather runs. */
    public static boolean onServerThread() {
        return active && Thread.currentThread() == serverThread;
    }

    /** Records a {@code /weather} command: clear, rain or thunder everywhere for a while. */
    public static void override(int clearTicks, int rainTicks, boolean raining, boolean thundering, long now) {
        CommandOverride o;
        if (clearTicks > 0) {
            o = new CommandOverride(1, now + clearTicks);
        } else if (raining) {
            o = new CommandOverride(thundering ? 3 : 2, now + Math.max(1, rainTicks));
        } else {
            o = CommandOverride.NONE;
        }
        override = o;
        overrideGeneration++;
        WeatherClock clock = weatherClock;
        if (clock != null) clock.bump();
        CACHE.clear();
        RECENT.clear();
        if (onServerThread()) AirCache.clear();
        // the physical driver ramps the command in and out (§5.1); today's weather takes it through the legacy view
        if (WeatherConfig.physics() == WeatherConfig.Physics.PHYSICAL) {
            WeatherRuntime.driver().setForcing(o.kind(), now / 20.0, o.kind() == 0 ? now / 20.0 : o.until() / 20.0);
        }
        LegacyEngine.INSTANCE.republish();
    }

    /** The world-wide rain level: only a {@code /weather} command in force sets one. */
    public static float worldwideRain(long tick) {
        CommandOverride o = override;
        return o.kind() >= 2 && tick < o.until() ? 1f : 0f;
    }

    /** The world-wide thunder level: only {@code /weather thunder} in force sets one. */
    public static float worldwideThunder(long tick) {
        CommandOverride o = override;
        return o.kind() == 3 && tick < o.until() ? 1f : 0f;
    }

    // ------------------------------------------------------------------
    // Queries
    // ------------------------------------------------------------------

    /** The weather at block (x, z) of the overworld now. */
    public static WeatherModel.Sample at(Level level, double bx, double bz) {
        int world = WorldCaches.number();
        WeatherModel m = model;
        if (m == null) return WeatherModel.Sample.CLEAR;
        long tick = level.getGameTime();
        long key = (((long) Math.floorDiv((int) Math.floor(bx), CACHE_BLOCKS)) << 32)
                ^ (Math.floorDiv((int) Math.floor(bz), CACHE_BLOCKS) & 0xffffffffL);
        Cached c = CACHE.get(key);
        if (c != null && tick - c.tick() >= 0 && tick - c.tick() < CACHE_TICKS) return c.s();
        WeatherModel.Sample s = applyOverride(compute(m, level, bx, bz, tick), tick);
        if (CACHE.size() > 4096) CACHE.clear();
        WorldCaches.put(CACHE, key, new Cached(tick, s), world);
        return s;
    }

    private static WeatherModel.Sample compute(WeatherModel m, Level level, double bx, double bz, long tick) {
        double mpb = RES / WorldScaleManager.getCurrentScale();   // world metres per block
        WeatherSim s = sim;
        WeatherModel.Sample carried = s == null ? null : s.sample(bx * mpb, bz * mpb);
        return ColumnEngine.adjust(carried != null ? carried : m.sample(bx * mpb, bz * mpb, tick / 20.0, CLIMATE,
                dayPhase(level), seasonDoy(level)), bx * mpb, bz * mpb);
    }

    // ------------------------------------------------------------------
    // For the weather grid (WeatherGridService), from any thread
    // ------------------------------------------------------------------

    /** Whether regional weather runs (a Terrain Diffusion overworld). */
    public static boolean isActive() {
        return active && model != null;
    }

    /** World metres per block (horizontal and vertical) at the current world scale. */
    public static double metresPerBlock() {
        return RES / WorldScaleManager.getCurrentScale();
    }

    /**
     * The weather at block (x, z) at a game tick, {@code /weather} included, uncached: for the
     * weather grid's worker thread.
     *
     * @param day phase of the day-night swing ({@link #dayPhase})
     */
    public static WeatherModel.Sample sampleAt(double bx, double bz, long tick, float day) {
        WeatherModel m = model;
        if (m == null) return WeatherModel.Sample.CLEAR;
        double mpb = metresPerBlock();
        WeatherSim s = sim;
        WeatherModel.Sample carried = s == null ? null : s.sample(bx * mpb, bz * mpb);
        return ColumnEngine.adjust(applyOverride(carried != null ? carried : m.sample(bx * mpb, bz * mpb, tick / 20.0,
                CLIMATE, day, seasonDoy), tick), bx * mpb, bz * mpb);
    }

    /** Air temperature (degC) at the mean ground of block (x, z) for a weather sample there. */
    public static float groundTemperature(double bx, double bz, WeatherModel.Sample s) {
        double mpb = metresPerBlock();
        float t = CLIMATE.temperature(bx * mpb, bz * mpb);
        return (Float.isNaN(t) ? 10f : t) + s.tempAnomaly();
    }

    /**
     * How fast the weather moves over the ground at a game tick, blocks per tick (x, z).
     *
     * @deprecated the steering speed of today's model (40-120 m/s), not a wind; clouds drift with the layer winds of
     * the contract (FINAL_ATMOSPHERE §3.4). Kept one release for the legacy grid.
     */
    @Deprecated
    public static float[] driftBlocksPerTick(long tick) {
        WeatherModel m = model;
        if (m == null) return new float[]{0f, 0f};
        double[] u = m.steering(tick / 20.0);
        double k = 1.0 / (metresPerBlock() * 20.0);
        return new float[]{(float) (u[0] * k), (float) (u[1] * k)};
    }

    /** Day of the year (0 = 1 Jan, continuous) the weather uses now; NaN while regional weather has not ticked. */
    public static double seasonDoy() {
        return seasonDoy;
    }

    /** The day of the year of the overworld's clock (the server's value once it ticks, else the level's own). */
    private static double seasonDoy(Level level) {
        double d = seasonDoy;
        return Double.isNaN(d) ? Season.doyContinuous(level.getOverworldClockTime()) : d;
    }

    /**
     * The season's part of the temperature at world metres (x, z) today: the day's mean against the annual mean
     * (degC, {@link Seasons#tempOffset}); 0 before the first tick.
     */
    public static float seasonOffset(double xM, double zM) {
        return seasonOffset(seasonDoy, xM, zM);
    }

    private static float seasonOffset(double doy, double xM, double zM) {
        if (Double.isNaN(doy)) return 0f;
        double lat = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.latitudeAtMetres(zM);
        if (!Double.isNaN(lat) && Math.abs(lat) < 8) {
            // a planet near the equator: the two hemispheres' seasons blend
            float ac = climateAmplitude(xM, zM), wS = (float) com.github.xandergos.terraindiffusionmc.world.WorldPlanet.southWeight(lat);
            return (1 - wS) * Seasons.tempOffset(doy, ac) + wS * Seasons.tempOffset((doy + 182.5) % 365.0, ac);
        }
        return Seasons.tempOffset(
                com.github.xandergos.terraindiffusionmc.world.WorldPlanet.seasonDoy(doy, zM), climateAmplitude(xM, zM));
    }

    /** The climate's seasonal half-range (K) at world metres ({@link Seasons#climateAmplitude}). */
    private static float climateAmplitude(double xM, double zM) {
        return Seasons.climateAmplitude(CLIMATE.temperatureStd(xM, zM), CLIMATE.temperature(xM, zM),
                CLIMATE.precipitation(xM, zM), CLIMATE.elevation(xM, zM));
    }

    /**
     * Phase of the day-night swing at the clock (longitude 0): 1 at 14:00 (the warmest hour), -1 at 02:00. On a planet
     * world {@code WeatherModel.forcing} turns it into the phase at the place's local time ({@link SolarTime#dayPhaseAt}).
     */
    public static float dayPhase(Level level) {
        long day = Math.floorMod(level.getOverworldClockTime(), 24000L);   // 0 is 06:00
        return (float) Math.sin(2.0 * Math.PI * (day - 2000) / 24000.0);
    }

    private static WeatherModel.Sample applyOverride(WeatherModel.Sample s, long tick) {
        return override.apply(s, tick);
    }

    /**
     * The weather's rain level (0..1) at and below which no rain or snow falls. The level is a
     * smooth field: it fades in at the edge of a rain area and, once the rain has passed, out
     * over many minutes; below this nothing falls, nothing is wet and the client shows no rain.
     */
    public static final float RAIN_VISIBLE = 0.15f;

    /** Whether it rains (or snows) over block column (x, z). */
    public static boolean rainingAt(Level level, BlockPos pos) {
        if (level instanceof ServerLevel sl && onServerThread() && physical()) {
            // §7.6: precipitation of any type above 0.15 mm/h at the column's surface
            int y = Loaded.at(sl, pos) ? sl.getHeight(Heightmap.Types.MOTION_BLOCKING, pos.getX(), pos.getZ()) : pos.getY();
            return airLite(sl, pos.getX() + 0.5, y + 0.5, pos.getZ() + 0.5).precipRate() > 0.15f;
        }
        return at(level, pos.getX() + 0.5, pos.getZ() + 0.5).rain() > RAIN_VISIBLE;
    }

    /**
     * The physics' precipitation type at a block (Thermo.NONE/RAIN/SNOW/MIXED/HAIL) for BiomeMixin under
     * {@code weather.physics=physical} on the server thread; -1 elsewhere (vanilla decides).
     */
    public static int precipTypeAt(BlockPos pos) {
        MinecraftServer srv = SERVER;
        ServerLevel level = srv == null ? null : srv.overworld();
        if (level == null || !onServerThread() || !physical() || !Loaded.at(level, pos)) return -1;
        Air a = airLite(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
        return a.precipRate() > 0f ? a.precipType() : Thermo.NONE;
    }

    /** The lite diagnosis at a point, uncached, with the ground's snow and water (WorldHooks, server thread). */
    static AirOut surface(ServerLevel level, double x, double y, double z) {
        AirOut o = new AirOut();
        diagnose(level, x, y, z, null, false, o);
        return o;
    }

    /** Whether a thunderstorm stands over block column (x, z). */
    public static boolean thunderAt(Level level, int bx, int bz) {
        return at(level, bx + 0.5, bz + 0.5).thunder() > 0.3f;
    }

    /**
     * Shift of the Minecraft temperature at a block from today's weather and season (warm and cold
     * spells and the seasons move the snow line), for the server thread only; zero elsewhere (world
     * generation). The mod's biomes use {@link #weatherMcTemperature} instead; this stays for the others.
     */
    public static float temperatureShift(BlockPos pos) {
        MinecraftServer s = SERVER;
        if (!onServerThread() || s == null) return 0f;
        ServerLevel level = s.overworld();
        if (level == null) return 0f;
        return at(level, pos.getX() + 0.5, pos.getZ() + 0.5).tempAnomaly() * MC_PER_DEGREE;
    }

    /**
     * Air temperature (degC) at a block now, for the server thread only (NaN elsewhere): the climate of the place
     * carried to the block's altitude by the lapse rate, plus today's weather (spells, season, rain, the day-night
     * swing). The same arithmetic as {@link #local} without the cooling of a passing shower; the climate is taken at
     * the 64-block cell and cached (it never changes), the weather from the cached sample.
     */
    public static float temperatureAt(BlockPos pos) {
        return airAt(pos, false);
    }

    /** The day's mean air temperature (degC) at a block: {@link #temperatureAt} without the day-night swing. */
    public static float dayMeanTemperatureAt(BlockPos pos) {
        return airAt(pos, true);
    }

    /** Air temperature (degC) at and below which still water may freeze whatever the day's mean. */
    public static final float FREEZE_AIR_C = -5f;
    /** The day's mean (degC) at and below which still water may freeze; ice thaws only above {@link #ICE_THAW_MEAN_C}. */
    public static final float FREEZE_MEAN_C = -2f, ICE_THAW_MEAN_C = 0f;

    /**
     * Whether still water may freeze at a block today (server thread; true where the weather does not know, so vanilla's
     * rule stands): lakes and rivers need a day whose mean is at or below {@link #FREEZE_MEAN_C}, or a hard frost of
     * {@link #FREEZE_AIR_C}; a frosty night in a mild winter is not enough. Snow keeps the 1 degC snow line.
     */
    public static boolean mayFreezeAt(BlockPos pos) {
        float mean = dayMeanTemperatureAt(pos);
        return Float.isNaN(mean) || mean <= FREEZE_MEAN_C || temperatureAt(pos) <= FREEZE_AIR_C;
    }

    /** Whether ice made by freezing melts at a block now: the air at least {@code thawC} and the day's mean above 0. */
    public static boolean iceThawsAt(BlockPos pos, float thawC) {
        float t = temperatureAt(pos);
        return !Float.isNaN(t) && t >= thawC && dayMeanTemperatureAt(pos) > ICE_THAW_MEAN_C;
    }

    private static float airAt(BlockPos pos, boolean dayMean) {
        int world = WorldCaches.number();
        MinecraftServer srv = SERVER;
        if (!onServerThread() || srv == null) return Float.NaN;
        ServerLevel level = srv.overworld();
        if (level == null) return Float.NaN;
        double mpb = metresPerBlock();
        int cx = Math.floorDiv(pos.getX(), CACHE_BLOCKS), cz = Math.floorDiv(pos.getZ(), CACHE_BLOCKS);
        long key = (((long) cx) << 32) ^ (cz & 0xffffffffL);
        float[] c = CLIMATE_CACHE.get(key);
        if (c == null) {
            double xM = (cx + 0.5) * CACHE_BLOCKS * mpb, zM = (cz + 0.5) * CACHE_BLOCKS * mpb;
            float precip = CLIMATE.precipitation(xM, zM), temp = CLIMATE.temperature(xM, zM);
            float elev = CLIMATE.elevation(xM, zM);
            if (Float.isNaN(temp) || Float.isNaN(elev)) return Float.NaN;   // not solved yet: keep vanilla's value
            if (Float.isNaN(precip)) precip = 700f;
            float lapse = Math.max(-9.8f, Math.min(-4f, -6.5f + 0.0015f * precip)) / 1000f;
            c = new float[]{temp, elev, lapse};
            // kept only once all four coarse cells around are solved: a blend of some of them would stay for good
            if (climateSolved(xM, zM)) {
                if (CLIMATE_CACHE.size() > 16384) CLIMATE_CACHE.clear();
                WorldCaches.put(CLIMATE_CACHE, key, c, world);
            }
        }
        float altitude = (float) (Math.max(0, pos.getY() - HeightConverter.seaLevel()) * mpb);
        WeatherModel.Sample s = at(level, pos.getX() + 0.5, pos.getZ() + 0.5);
        return c[0] + c[2] * (altitude - c[1]) + s.tempAnomaly() - (dayMean ? s.diurnal() : 0f);
    }

    /**
     * The annual climate at a block (any thread): {annual mean air temperature at the block's altitude (degC), annual
     * precipitation (mm), seasonal half-range of the daily mean (K, with the configured seasons scale), P/PET}; null
     * while the climate there is not solved yet. Reads only the solved climate cells (asking for missing ones to be
     * solved off-thread, as the weather does); never runs a terrain model on the calling thread. Works without regional
     * weather. The climate of each 64-block cell is cached for good once solved.
     */
    public static float[] normalsAt(BlockPos pos) {
        int world = WorldCaches.number();
        double mpb = metresPerBlock();
        int cx = Math.floorDiv(pos.getX(), CACHE_BLOCKS), cz = Math.floorDiv(pos.getZ(), CACHE_BLOCKS);
        long key = (((long) cx) << 32) ^ (cz & 0xffffffffL);
        float[] c = NORMALS.get(key);
        if (c == null) {
            double xM = (cx + 0.5) * CACHE_BLOCKS * mpb, zM = (cz + 0.5) * CACHE_BLOCKS * mpb;
            if (!climateSolved(xM, zM)) {
                CLIMATE.temperature(xM, zM);   // asks for the missing cells
                return null;
            }
            float precip = CLIMATE.precipitation(xM, zM), temp = CLIMATE.temperature(xM, zM);
            float elev = CLIMATE.elevation(xM, zM);
            if (Float.isNaN(temp) || Float.isNaN(elev)) return null;
            if (Float.isNaN(precip)) precip = 700f;
            float lapse = Math.max(-9.8f, Math.min(-4f, -6.5f + 0.0015f * precip)) / 1000f;
            c = new float[]{temp, elev, lapse, precip, climateAmplitude(xM, zM)};
            if (NORMALS.size() > 16384) NORMALS.clear();
            WorldCaches.put(NORMALS, key, c, world);
        }
        float altitude = (float) (Math.max(0, pos.getY() - HeightConverter.seaLevel()) * mpb);
        float t = c[0] + c[2] * (altitude - c[1]);
        return new float[]{t, c[3], c[4] * Seasons.scale(), Seasons.humidityIndex(c[3], t)};
    }

    /**
     * Ground temperature (degC) {@code depth} blocks below the surface block {@code surface} (any thread): the annual
     * mean air temperature there plus the season's wave, damped and delayed with depth
     * ({@link com.github.xandergos.terraindiffusionmc.indoor.core.RoomPhysics#groundTemperature}); NaN while the climate
     * there is not solved. Cellars and earth houses lean on it.
     */
    public static float groundTemperatureAt(BlockPos surface, float depth) {
        float[] n = normalsAt(surface);
        if (n == null) return Float.NaN;
        int cx = Math.floorDiv(surface.getX(), CACHE_BLOCKS), cz = Math.floorDiv(surface.getZ(), CACHE_BLOCKS);
        float[] c = NORMALS.get((((long) cx) << 32) ^ (cz & 0xffffffffL));
        float ac = c != null ? c[4] : 0f;
        double zS = surface.getZ() * metresPerBlock();
        return com.github.xandergos.terraindiffusionmc.indoor.core.RoomPhysics.groundTemperature(n[0],
                doy -> (float) com.github.xandergos.terraindiffusionmc.world.WorldPlanet.seasonal(
                        d -> Seasons.tempOffset(d, ac), doy, zS),
                seasonDoy,
                depth);
    }

    /** The sun's azimuth (degrees clockwise from north) over block (x, z) now. */
    public static float sunAzimuthDeg(Level level, double x, double z) {
        double mpb = metresPerBlock();
        return (float) SunModel.forWorld(SolarTime.localClockAt(level.getOverworldClockTime(), x), effectiveLatitude(x * mpb, z * mpb), 0).azimuthDeg();
    }

    /** Snow falls and water freezes at and below this air temperature (degC) in the mod's biomes. */
    public static final float SNOW_LINE_C = 1f;
    /** Minecraft's snow line (biome temperature 0.15). */
    public static final float MC_SNOW_LINE = 0.15f;

    /** Minecraft biome temperature of an air temperature: 0.15 (snow, ice) at {@link #SNOW_LINE_C}, 0.045 per degC. */
    public static float mcOfCelsius(float tempC) {
        return MC_SNOW_LINE + MC_PER_DEGREE * (tempC - SNOW_LINE_C);
    }

    /**
     * Biome#getTemperature of one of the mod's biomes while the weather runs (server thread): the real air temperature
     * at the block decides snow, rain and ice, so they follow the seasons and agree with the weather display. Permanent
     * ice and sea ice are never warmer than the air ({@link #combineMc}). {@code vanilla} is the value without the
     * weather; NaN-free.
     */
    public static float weatherMcTemperature(Biome biome, BlockPos pos, float vanilla) {
        float t = temperatureAt(pos);
        return combineMc(biome, Float.isNaN(t) ? Float.NaN : mcOfCelsius(t), vanilla, temperatureShift(pos));
    }

    /**
     * One rule for every mod biome: the air temperature ({@code air}, Minecraft units, NaN where unknown) decides. Permanent
     * ice and sea ice (base temperature 0 or below, or vanilla's {@code frozen} modifier) take the colder of the air and
     * their own temperature shifted by the weather ({@code vanilla + shift}), so they are never warmer than the land
     * beside them and keep their frozen-sea patches.
     */
    public static float combineMc(Biome biome, float air, float vanilla, float shift) {
        boolean ice = biome.getBaseTemperature() <= 0f || TDBiomeMembership.isSeaIce(biome);
        if (Float.isNaN(air)) return vanilla + shift;
        return ice ? Math.min(air, vanilla + shift) : air;
    }

    /** Rain over the last ten minutes at a block (0..1), for how full and fast rivers run. */
    public static float recentRain(Level level, double bx, double bz) {
        int world = WorldCaches.number();
        WeatherModel m = model;
        if (m == null) return 0f;
        long tick = level.getGameTime();
        long bucket = tick / 200;
        long key = (((long) Math.floorDiv((int) Math.floor(bx), 256)) << 32) ^ (Math.floorDiv((int) Math.floor(bz), 256) & 0xffffffffL);
        Cached c = RECENT.get(key);
        if (c != null && c.tick() / 200 == bucket) return c.s().rain();
        double mpb = RES / WorldScaleManager.getCurrentScale();
        float sum = 0f;
        for (int k = 0; k < 4; k++) {
            sum += m.sample(bx * mpb, bz * mpb, (tick - k * 4000L) / 20.0, CLIMATE, 0f, seasonDoy(level)).rain();
        }
        WeatherModel.Sample s = applyOverride(WeatherModel.Sample.CLEAR.with(sum / 4f, 0f, 0f), tick);
        if (RECENT.size() > 1024) RECENT.clear();
        WorldCaches.put(RECENT, key, new Cached(tick, s), world);
        return s.rain();
    }

    // ------------------------------------------------------------------
    // Where a player stands
    // ------------------------------------------------------------------

    /**
     * The weather at an eye position, as the player there feels it.
     *
     * @param weather     the regional weather of the place
     * @param wind        the local wind
     * @param temperature air temperature (degC) at the eye's altitude
     * @param humidity    relative humidity (0..1)
     * @param elevation   height of the eye above sea level (m), underground or not
     */
    public record Local(WeatherModel.Sample weather, LocalWind.Result wind, float temperature, float humidity,
                        float elevation) {
    }

    /**
     * The weather at eye position (x, eyeY, z) of the overworld now (server thread). Its wind is the open-air wind of the
     * atmosphere contract at the eye (§3.2, §8: free-air profile, one terrain speed-up, natural shelter, gust intensity I),
     * times today's roof factor, which the legacy payload and its readers (HUD, sounds, shaders) keep for one release.
     * Temperature and humidity are today's.
     *
     * @deprecated a thin wrapper kept one release for the legacy payload and {@code /td-weather}'s report; use
     * {@link #air} / {@link #airDetail} (open air, no roof factor).
     */
    @Deprecated
    public static Local local(ServerLevel level, double x, double eyeY, double z) {
        WeatherModel.Sample s = at(level, x, z);
        double mpb = RES / WorldScaleManager.getCurrentScale();
        int seaY = HeightConverter.seaLevel();
        float eyeAltitude = (float) (Math.max(0, eyeY - seaY) * mpb);
        float openU, openV, gustiness;
        if (isActive() && !wrongThread()) {
            // the same open-air diagnosis as the weather2 report of this second (AirCache): one ring scan per player
            Air a = airDetail(level, x, eyeY, z).air();
            openU = a.windU();
            openV = a.windV();
            gustiness = a.gustiness();
        } else {
            AirOut open = new AirOut();
            diagnose(level, x, eyeY, z, s, true, open);
            openU = open.windU;
            openV = open.windV;
            gustiness = open.gustiness;
        }
        LocalWind.Roof roof = LocalWind.roof(level, x, eyeY, z);
        float factor = feltWindFactor(level, x, eyeY, z, roof);
        LocalWind.Result w = new LocalWind.Result(openU * factor, openV * factor, gustiness,
                roof.roofed(), roof.enclosed(), roof.surfaceY());
        float[] th = legacyThermo(level, x, eyeY, z, s, roof);
        return new Local(s, w, th[0], th[1], eyeAltitude);
    }

    /**
     * The share of the open-air wind felt at eye (x, eyeY, z): the roof and walls around it ({@link LocalWind#roof}),
     * and in a room (indoor temperature) at most the draught of its leaks and openings, not the sky light's guess (sky
     * light comes in through windows, the wind does not). Server thread.
     */
    public static float feltWindFactor(ServerLevel level, double x, double eyeY, double z) {
        return feltWindFactor(level, x, eyeY, z, LocalWind.roof(level, x, eyeY, z));
    }

    private static float feltWindFactor(ServerLevel level, double x, double eyeY, double z, LocalWind.Roof roof) {
        float factor = roof.factor();
        if (roof.roofed() && !wrongThread()) {
            float draught = com.github.xandergos.terraindiffusionmc.indoor.IndoorClimate.draughtAt(level, x, eyeY, z);
            if (!Float.isNaN(draught)) factor = Math.min(factor, draught);
        }
        return factor;
    }

    /**
     * Today's (legacy, source 3) air temperature and humidity at eye (x, eyeY, z): {@code {now, rh, dailyMean, climate}}.
     * The climate at the eye's altitude by the lapse rate of the place (steeper in dry air), the day's spell, the diurnal
     * swing and the rain's evaporative cooling; deep under rock the mean of the surface above (30% of the spells, 10% of
     * the season). {@code roof} null: open air (not roofed, not underground).
     */
    private static float[] legacyThermo(ServerLevel level, double x, double eyeY, double z, WeatherModel.Sample s,
                                        LocalWind.Roof roof) {
        double mpb = RES / WorldScaleManager.getCurrentScale();
        int seaY = HeightConverter.seaLevel();
        float altitude = (float) (Math.max(0, eyeY - seaY) * mpb);
        boolean roofed = roof != null && roof.roofed();
        // deep under rock the air keeps the mean temperature of the surface above, day and night
        boolean underground = roof != null && roof.enclosed() && !Float.isNaN(roof.surfaceY()) && roof.surfaceY() > eyeY + 4;
        if (underground) altitude = (float) (Math.max(0, roof.surfaceY() - seaY) * mpb);
        // the climate is given at the mean ground of its 8 km cell: the lapse rate (as the terrain
        // model's, steeper in dry air) carries it to the eye
        float base = legacyClimateTemperature(x, z, altitude, mpb);
        float spell = s.tempAnomaly() - s.diurnal();
        float mean = base + (underground ? undergroundSpell(spell, seasonDoy(level), x * mpb, z * mpb) : spell);
        // falling rain cools dry air more (evaporation towards the wet bulb): a savanna storm takes the
        // afternoon from the low 30s to the low 20s, rain in a wet climate cools a little less
        float now = mean + (underground ? 0f : s.diurnal() - showerCooling(s, x * mpb, z * mpb));

        // the day's moisture held fixed (its dew point), relative humidity follows the temperature:
        // high at dawn, lowest in the afternoon, saturated in rain
        float rh = underground ? Math.max(s.humidity(), 0.8f)
                : (float) Math.min(1.0, saturation(dewPoint(mean, s.humidity())) / saturation(now));
        if (!roofed && s.rain() > 0.15f) rh = Math.max(rh, 0.88f + 0.1f * s.rain());
        rh = Math.max(0.05f, Math.min(1f, rh));
        return new float[]{now, rh, mean, base};
    }

    /**
     * Under {@code weather.physics=legacy} (source 3) the point's temperature and humidity are today's ({@link #local}'s
     * arithmetic, which the HUD and {@code /td-weather} report), not {@link AirModel}'s over the legacy view; the wind,
     * cloud, sun and ground fields stay the diagnosis'. The precipitation type follows the biome as today.
     */
    private static void legacyThermoInto(ServerLevel level, double x, double y, double z, boolean ringScan, AirOut o) {
        WeatherModel.Sample s = at(level, x, z);
        float[] th = legacyThermo(level, x, y, z, s, ringScan ? LocalWind.roof(level, x, y, z) : null);
        o.tempC = th[0];
        o.humidity = th[1];
        o.tDailyMeanC = th[2];
        o.tClimC = th[3];
        double pHpa = Thermo.pressure(Math.max(0, y - HeightConverter.seaLevel()) * metresPerBlock());
        o.dewPointC = (float) Thermo.dewPoint(o.tempC, o.humidity);
        o.wetBulbC = (float) Thermo.wetBulb(o.tempC, o.humidity, pHpa);
        o.precipType = legacyPrecipType(level, x, y, z, s.rain(), o.tempC, o.humidity, pHpa);
        o.snowFraction = o.precipType == Thermo.SNOW ? 1f : 0f;
        SnowWeather.fill(o, x * metresPerBlock(), z * metresPerBlock(), (y - HeightConverter.seaLevel()) * metresPerBlock());
    }

    /**
     * What reaches the air deep under rock of the surface's departure from the annual mean (spell, the season in it):
     * 30% of the spells and 10% of the season, so caves stay near the year's mean temperature.
     */
    private static float undergroundSpell(float spell, double doy, double xM, double zM) {
        float season = seasonOffset(doy, xM, zM);
        return 0.3f * (spell - season) + 0.1f * season;
    }

    /**
     * Cooling (degC) of the air by the rain falling at world metres (x, z), beyond the weather's own
     * ({@link WeatherModel#RAIN_COOLING}): evaporation takes dry air further towards its wet bulb.
     */
    private static float showerCooling(WeatherModel.Sample s, double x, double z) {
        float shower = Math.max(0f, Math.min(1f, (s.rain() - RAIN_VISIBLE) / (1f - RAIN_VISIBLE)));
        if (shower <= 0f) return 0f;
        float precip = CLIMATE.precipitation(x, z);
        if (Float.isNaN(precip)) precip = 700f;
        float aridity = Math.max(0f, Math.min(1f, (1200f - precip) / 1000f));
        return shower * (1.5f + 4f * aridity);
    }

    /** Saturation vapour pressure (hPa) at a temperature (degC), Magnus formula. */
    private static double saturation(double t) {
        return 6.112 * Math.exp(17.62 * t / (243.12 + t));
    }

    private static double dewPoint(double t, double rh) {
        double g = Math.log(Math.max(0.01, rh)) + 17.62 * t / (243.12 + t);
        return 243.12 * g / (17.62 - g);
    }

    // ------------------------------------------------------------------
    // Point diagnosis over the runtime views (atmosphere contract, WP1)
    // ------------------------------------------------------------------

    /**
     * The atmosphere contract's diagnosis at block-space point (x, y, z) into {@code out} (server thread): the regional
     * view of {@link WeatherRuntime} (today's weather as {@link LegacyRegionalView} when no physical view runs), the
     * micro field, the ring scan over natural terrain ({@code ringScan}) and {@link AirModel}.
     *
     * @param legacy today's weather sample at the column (used for source 3), or null to sample it here
     */
    static void diagnose(ServerLevel level, double x, double y, double z, WeatherModel.Sample legacy, boolean ringScan,
                         AirOut out) {
        double mpb = metresPerBlock();
        int seaY = HeightConverter.seaLevel();
        double xM = x * mpb, zM = z * mpb, hAsl = (y - seaY) * mpb;
        long clock = level.getOverworldClockTime();
        RegionalSample r = new RegionalSample();
        List<ConvCell> cells = regionalAt(level, xM, zM, legacy, clock, r);
        MicroSample m = new MicroSample();
        WeatherRuntime.micro().sample(xM, zM, m);
        SunState sun = SunModel.forWorld(SolarTime.localClockAtMetres(clock, xM), effectiveLatitude(xM, zM), Math.max(0, hAsl));
        if (ringScan) {
            LocalWind.NaturalHeights heights = new LocalWind.NaturalHeights(level);
            float g = heights.groundY((int) Math.floor(x), (int) Math.floor(z));
            double gAsl = Float.isNaN(g) ? r.groundM : (g - seaY) * mpb;
            float[] uv = new float[2];
            AirModel.referenceWind(r, gAsl, hAsl, uv);
            PointTerrain t = new PointTerrain();
            LocalWindKernel.scan(heights, x, y, z, uv[0], uv[1], mpb, seaY, t);
            AirModel.diagnose(r, m, t, sun, cells, xM, zM, hAsl, mpb, seaY, out);
        } else {
            LocalWind.NaturalHeights heights = new LocalWind.NaturalHeights(level);
            float g = heights.groundY((int) Math.floor(x), (int) Math.floor(z));
            double gAsl = Float.isNaN(g) ? Double.NaN : (g - seaY) * mpb;
            float[] uv = new float[2];
            AirModel.referenceWind(r, Double.isNaN(gAsl) ? r.groundM : gAsl, hAsl, uv);
            out.windU = uv[0];
            out.windV = uv[1];
            out.gustiness = 0f;
            out.cloudCover = (float) SunModel.totalCover(r.cloudLow, r.cloudMid, r.cloudHigh);
            out.lowCloud = r.cloudLow;
            out.midCloud = r.cloudMid;
            out.highCloud = r.cloudHigh;
            AirModel.diagnoseLite(r, m, sun, xM, zM, hAsl, gAsl, mpb, seaY, out);
            out.sunAltitudeDeg = (float) sun.altitudeDeg();
            out.sunAzimuthDeg = (float) sun.azimuthDeg();
            double[] irr = new double[2];
            SunModel.irradiance(sun, Math.max(out.lowCloud, out.fog), out.midCloud, out.highCloud, false, irr);
            out.directBeam = (float) irr[0];
            out.diffuse = (float) irr[1];
        }
        out.yearPhase = (float) Season.yearPhase(clock);
        out.source = m.source == 0 ? 0 : m.source == 1 && r.source == 2 ? 1 : r.source;
        out.generation = WeatherRuntime.time().generation() * 31L + r.generation * 7L + m.generation;
    }

    /** The regional sample at world metres: the physical view where it covers, else today's weather (source 3). */
    private static List<ConvCell> regionalAt(ServerLevel level, double xM, double zM, WeatherModel.Sample legacy, long clock,
                                             RegionalSample out) {
        RegionalView v = WeatherRuntime.regional();
        if (v.source() <= 2 && v.covers(xM, zM)) {
            v.sample(xM, zM, out);
            return v.cells(xM, zM, 20_000);
        }
        if (v.source() == 3 && legacy == null) {
            v.sample(xM, zM, out);
            return v.cells(xM, zM, 20_000);
        }
        if (legacy != null || model != null) {
            double mpb = metresPerBlock();
            WeatherModel.Sample s = legacy != null ? legacy : at(level, xM / mpb, zM / mpb);
            // the BL lid of the published view (the sim's H), so local() and air() agree on it at the same point
            float bl = v instanceof LegacyRegionalView lv ? lv.blDepth(xM, zM) : Float.NaN;
            LegacyRegionalView.fill(s, xM, zM, level.getGameTime() / 20.0, clock, bl, v.generation(), out);
            if (v instanceof LegacyRegionalView lv) lv.physics(xM, zM, out, override.active(level.getGameTime()));
            return List.of();
        }
        v.sample(xM, zM, out);
        return List.of();
    }

    /** Today's climate (the drainage network's coarse cells), for {@link LegacyRegionalView}. */
    static WeatherModel.Climate legacyClimate() {
        return CLIMATE;
    }

    /** Today's ground elevation with the sea floor (negative at sea), NaN where unknown. */
    static float legacySeaFloor(double xM, double zM) {
        return blend(xM, zM, 3);
    }

    /** Today's lapse rate of {@code local()} (K per m) for annual precipitation P (mm). */
    static double legacyLapse(float p) {
        return Math.max(-9.8f, Math.min(-4f, -6.5f + 0.0015f * p)) / 1000f;
    }

    /** The blocks around a player as {@link LocalWind} sees them: loaded chunks, else the terrain model's tiles. */
    @SuppressWarnings("unused")
    private static LocalWind.Surroundings surroundings(ServerLevel level) {
        int scale = WorldScaleManager.getCurrentScale();
        int seaY = HeightConverter.seaLevel();
        return new LocalWind.Surroundings() {
            @Override
            public float top(int x, int z) {
                if (Loaded.at(level, x, z)) return level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
                var tile = LocalTerrainProvider.peekTile(x, z);
                if (tile == null) return Float.NaN;
                int r = Math.floorMod(z, tile.height), c = Math.floorMod(x, tile.width);
                return Math.max(HeightConverter.convertToMinecraftHeight(tile.heightmap[r][c], scale) + 1, seaY);
            }

            @Override
            public int skyLight(int x, int y, int z) {
                return level.getBrightness(LightLayer.SKY, new BlockPos(x, y, z));
            }
        };
    }

    // ------------------------------------------------------------------
    // The atmosphere contract (FINAL_ATMOSPHERE §9.1). Signatures frozen in B0; WP1 owns the bodies. The B0 bodies are
    // LEGACY: today's weather as local() and the HUD report it (source 3), nothing new computed on any tick.
    // ------------------------------------------------------------------

    /** Open-air state at a block-space point of the overworld. Server thread only (asserted). Reads immutable snapshots
     *  only, so the result is a pure function of (snapshot generations, position, clock). Hit ≤ 2 µs, miss ≤ 0.5 ms. */
    public record Air(
        float tempC,          // air temperature at (x,y,z), °C. At or below 2 m above natural ground: T2m (micro-climate, canopy
                              //   if inside it); higher: the BL/free-air profile. Below natural ground: the value 2 m above it.
        float humidity,       // relative humidity 0..1 over water at tempC; 1 inside cloud or fog
        float windU,          // m/s toward +x (east)
        float windV,          // m/s toward +z (south). Open-air wind ~10 m above local NATURAL ground (above d = 0.7·canopy),
                              //   or at the point's height if higher; terrain speed-up, shelter (≥ 8 blocks), channelling and
                              //   micro-climate winds included; NOT reduced by roofs, walls or blocks (the sibling's job)
        float gustiness,      // turbulence intensity I = σ_u/U, 0.04..0.45; expected 3 s peak = |V|·(1 + 2.5·I)
        float cloudCover,     // 1 − (1−low)(1−mid)(1−high) of the layers ABOVE the point, 0..1
        float lowCloud,       // low layer above the point 0..1; 1 when the point is inside fog or cloud
        float precipRate,     // mm/h at the point: physical (Earth-equivalent) intensity; 0 above the precipitating cloud
        int   precipType,     // 0 none, 1 rain, 2 snow, 3 sleet / freezing rain / ice pellets / wet snow, 4 hail
        float sunAltitudeDeg, // physical altitude (φ_eff, declination), sunrise/sunset at vanilla 06:00/18:00; < 0 at night
        float directBeam,     // W/m² NORMAL to the beam after cloud (and after the large-scale terrain horizon); 0 at night
        float diffuse,        // W/m² on a horizontal surface
        float yearPhase) {    // 0..1 from the date flip of 1 Jan: Season.yearPhase(clock)

        /** The Air part of an {@link AirOut} (B0 helper for the server and client diagnoses). */
        public static Air of(AirOut o) {
            return new Air(o.tempC, o.humidity, o.windU, o.windV, o.gustiness, o.cloudCover, o.lowCloud, o.precipRate,
                    o.precipType, o.sunAltitudeDeg, o.directBeam, o.diffuse, o.yearPhase);
        }
    }

    /** Same point with everything the sim knows. Never replaces Air. */
    public record AirDetail(
        Air air,
        float dewPointC, float wetBulbC, float pressureHpa, float tFreeC /*free air at the point's height*/,
        float tDailyMeanC, float tClimC /*today's climatological daily mean here*/,
        int blTopY, int cloudBaseY, int cloudTopY, int freezingLevelY, int snowLevelY, int fogTopY, // block y; Integer.MIN_VALUE if none
        float fog /*0..1*/, float visibilityM, float midCloud, float highCloud, float capCloud,
        float thunder /*0..1 flash proxy*/, float thunderDistanceM, boolean freezingRain, boolean graupel,
        float snowFraction /*p_snow 0..1*/, float accumMmPerGameSecond /*k-weighted ground accumulation*/,
        float freeU, float freeV /*V_F at the point's height*/, float lowCloudU, float lowCloudV /*low-layer drift wind*/,
        float gustPeakFactor /*1 + 2.5·I*/, float blowingSnow /*0..1*/,
        float snowDepthM, float sweMm, float soilWetness /*0..1*/, float recentRainMm /*12 game hours*/,
        byte waterKind /*WaterKind ordinal of the column*/, boolean waterFrozen, float waterTempC, float iceThicknessM,
        float waveHs, float wavePeriodS, float swellHs, float swellPeriodS, float swellDirDeg,
        float poolDeltaK, float microDeltaK, float sunAzimuthDeg, boolean terrainShaded, boolean belowGround,
        float rimeMmH, boolean hoar,
        int source /*0 fine nest, 1 physical + micro, 2 physical, 3 legacy, 4 stub*/, long generation) {

        /** The AirDetail of an {@link AirOut} (B0 helper for the server and client diagnoses). */
        public static AirDetail of(AirOut o) {
            return new AirDetail(Air.of(o), o.dewPointC, o.wetBulbC, o.pressureHpa, o.tFreeC, o.tDailyMeanC, o.tClimC,
                    o.blTopY, o.cloudBaseY, o.cloudTopY, o.freezingLevelY, o.snowLevelY, o.fogTopY,
                    o.fog, o.visibilityM, o.midCloud, o.highCloud, o.capCloud,
                    o.thunder, o.thunderDistanceM, o.freezingRain, o.graupel,
                    o.snowFraction, o.accumMmPerGameSecond, o.freeU, o.freeV, o.lowCloudU, o.lowCloudV,
                    o.gustPeakFactor, o.blowingSnow, o.snowDepthM, o.sweMm, o.soilWetness, o.recentRainMm,
                    o.waterKind, o.waterFrozen, o.waterTempC, o.iceThicknessM,
                    o.waveHs, o.wavePeriodS, o.swellHs, o.swellPeriodS, o.swellDirDeg,
                    o.poolDeltaK, o.microDeltaK, o.sunAzimuthDeg, o.terrainShaded, o.belowGround,
                    o.rimeMmH, o.hoar, o.source, o.generation);
        }
    }

    /**
     * Open-air state at a block-space point of the overworld (§9.1): {@link AirModel} over the runtime views (today's
     * weather as {@link LegacyRegionalView}, source 3, under {@code weather.physics=legacy}), with the ring scan over
     * natural terrain. Cached (per player position 20 ticks, else an LRU of 256 by 8-block cell and generation). When
     * regional weather does not run, today's {@code local()} values. Server thread only: off it, the views alone with
     * source 4 and no chunk reads (logged once).
     */
    public static Air air(ServerLevel level, double x, double y, double z) {
        return airDetail(level, x, y, z).air();
    }

    /** Same point with everything the sim knows. Never replaces Air. */
    public static AirDetail airDetail(ServerLevel level, double x, double y, double z) {
        if (wrongThread()) return offThread(level, x, y, z);
        if (!isActive()) return legacyAir(level, x, y, z, true);
        long tick = level.getGameTime(), gen = cacheGeneration();
        AirDetail d = AirCache.full(x, y, z, tick, gen);
        if (d != null) return d;
        AirOut o = new AirOut();
        diagnose(level, x, y, z, null, true, o);
        if (!physical()) legacyThermoInto(level, x, y, z, true, o);
        d = AirDetail.of(o);
        AirCache.putFull(x, y, z, tick, gen, d);
        return d;
    }

    /**
     * Temperature, humidity and precipitation only: no LocalWind ring scan (mobs, crops, BiomeMixin). ≤ 10 µs. The wind
     * fields carry the reference wind at the point (no terrain), gustiness 0, and the sun and cloud fields are filled.
     */
    public static Air airLite(ServerLevel level, double x, double y, double z) {
        if (wrongThread()) return offThread(level, x, y, z).air();
        if (!isActive()) return legacyAir(level, x, y, z, false).air();
        long tick = level.getGameTime(), gen = cacheGeneration();
        Air a = AirCache.lite(x, y, z, tick, gen);
        if (a != null) return a;
        AirOut o = new AirOut();
        diagnose(level, x, y, z, null, false, o);
        if (!physical()) legacyThermoInto(level, x, y, z, false, o);
        a = Air.of(o);
        AirCache.putLite(x, y, z, tick, gen, a);
        return a;
    }

    private static volatile boolean offThreadWarned;

    /** Not the server thread: while the weather runs, not its thread; otherwise not the server's (or no server). */
    private static boolean wrongThread() {
        if (onServerThread()) return false;
        if (isActive()) return true;
        MinecraftServer srv = SERVER;
        return srv == null || !srv.isSameThread();
    }

    /**
     * {@code air()} is server-thread only (§9.1). Off it (or while the weather does not run, off it) the answer is the
     * installed views alone, with source 4: no chunk, heightmap, light or cache is read, no ring scan, the regional and
     * micro ground instead of the natural ground. Logged once, since it means a caller on the wrong thread.
     */
    private static AirDetail offThread(ServerLevel level, double x, double y, double z) {
        if (!offThreadWarned) {
            offThreadWarned = true;
            LOG.warn("WeatherService.air() called off the server thread ({}): answered from the views only",
                    Thread.currentThread().getName(), new IllegalStateException("off-thread air()"));
        }
        double mpb = metresPerBlock();
        int seaY = HeightConverter.seaLevel();
        double xM = x * mpb, zM = z * mpb, hAsl = (y - seaY) * mpb;
        long clock = level.getOverworldClockTime();
        RegionalSample r = new RegionalSample();
        WeatherRuntime.regional().sample(xM, zM, r);
        MicroSample m = new MicroSample();
        WeatherRuntime.micro().sample(xM, zM, m);
        SunState sun = SunModel.forWorld(SolarTime.localClockAtMetres(clock, xM), effectiveLatitude(xM, zM), Math.max(0, hAsl));
        AirOut o = new AirOut();
        AirModel.diagnose(r, m, new PointTerrain(), sun, List.of(), xM, zM, hAsl, mpb, seaY, o);
        o.yearPhase = (float) Season.yearPhase(clock);
        o.source = 4;
        o.generation = WeatherRuntime.time().generation() * 31L + r.generation * 7L + m.generation;
        return AirDetail.of(o);
    }

    /** The generation the caches key on: the clock's, the views' and the override's (§9.1). */
    static long cacheGeneration() {
        long g = WeatherRuntime.time().generation();
        g = g * 1_000_003L + WeatherRuntime.regional().generation();
        g = g * 1_000_003L + WeatherRuntime.micro().generation();
        g = g * 1_000_003L + WeatherRuntime.regional().source() * 7L + WeatherRuntime.micro().source();
        return g * 1_000_003L + overrideGeneration;
    }

    /** Whether the physical regional weather drives the world (weather.physics=physical with a physical view installed). */
    /** Whether the world's hooks follow the physics (§7.6): {@link #physical()}, for the mixins. */
    public static boolean physicalWorld() {
        return isActive() && physical();
    }

    static boolean physical() {
        return WeatherRuntime.regional().source() <= 2 && WeatherConfig.physics() == WeatherConfig.Physics.PHYSICAL;   // the volatile read first: hot in BiomeMixin
    }

    /**
     * Biome#getTemperature for mod biomes: 0.15 + 0.045·(Tw − 0.75), cached per (x>>4, z>>4, y>>3), 100 ticks. Under
     * {@code weather.physics=legacy} (default): today's value as {@code BiomeMixin} gives it, {@link #weatherMcTemperature}
     * for the mod's biomes (the air temperature with the season; vanilla's frozen-ocean noise of the 5 sea-ice biomes is
     * left out). NaN off the server thread or in an unloaded chunk.
     */
    public static float mcTemperature(BlockPos pos) {
        MinecraftServer srv = SERVER;
        ServerLevel level = srv == null ? null : srv.overworld();
        if (level == null || !srv.isSameThread() || !Loaded.at(level, pos)) return Float.NaN;
        if (!physical() || !isActive()) {
            Biome biome = level.getBiome(pos).value();
            float base = biome.getBaseTemperature();
            return TDBiomeMembership.contains(biome) ? weatherMcTemperature(biome, pos, base) : base;
        }
        long tick = level.getGameTime();
        float v = AirCache.section(pos.getX(), pos.getY(), pos.getZ(), tick);
        if (!Float.isNaN(v)) return v;
        // the section's middle: x, z at the section centre, y at the middle of the 8-block band
        AirOut o = new AirOut();
        diagnose(level, (pos.getX() & ~15) + 8, (pos.getY() & ~7) + 4, (pos.getZ() & ~15) + 8, null, false, o);
        v = Thermo.mcTemperature(o.wetBulbC);
        AirCache.putSection(pos.getX(), pos.getY(), pos.getZ(), tick, v);
        return v;
    }

    /**
     * Still water frozen here now (§7.5): LAKE/SEA water with ice of 5 cm or more (rivers per §7.5). Under
     * {@code weather.physics=legacy} (default): vanilla's freezing rule as {@code tickPrecipitation} applies it today
     * ({@code Biome#shouldFreeze}, the weather's temperature shift included). False off the server thread or in an
     * unloaded chunk.
     */
    public static boolean iceAt(BlockPos pos) {
        MinecraftServer srv = SERVER;
        ServerLevel level = srv == null ? null : srv.overworld();
        if (level == null || !srv.isSameThread() || !Loaded.at(level, pos)) return false;
        if (!physical() || !isActive()) return level.getBiome(pos).value().shouldFreeze(level, pos);
        AirOut o = new AirOut();
        diagnose(level, pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5, null, false, o);
        return o.waterFrozen;
    }

    /**
     * Snow depth (m) at the natural ground: the snowpack's ({@code weather.snowpack}) or, under
     * {@code weather.physics=physical}, the physical weather's own; 0 without either.
     */
    public static float snowDepthAt(double x, double z) {
        MinecraftServer srv = SERVER;
        ServerLevel level = srv == null ? null : srv.overworld();
        if (level == null || !isActive()) return 0f;
        if (!physical() && !com.github.xandergos.terraindiffusionmc.weather.snow.Snowpack.on()) return 0f;
        LocalWind.NaturalHeights h = new LocalWind.NaturalHeights(level);
        float g = h.groundY((int) Math.floor(x), (int) Math.floor(z));
        double y = Float.isNaN(g) ? HeightConverter.seaLevel() : g;
        if (!physical()) {
            AirOut s = new AirOut();
            SnowWeather.fill(s, x * metresPerBlock(), z * metresPerBlock(), (y - HeightConverter.seaLevel()) * metresPerBlock());
            return s.snowDepthM;
        }
        AirOut o = new AirOut();
        diagnose(level, x, y + 1.0, z, null, false, o);
        return Math.max(0f, o.snowDepthM);
    }

    /**
     * Today's weather at a point as the contract's records (source 3; 4 when regional weather is not running).
     * precipRate = 8·rain² mm/h (the inverse of §9.2's rain = sqrt(P/8 mm/h)); cloud cover = today's sky cover.
     */
    private static AirDetail legacyAir(ServerLevel level, double x, double y, double z, boolean ringScan) {
        double mpb = RES / WorldScaleManager.getCurrentScale();
        int seaY = HeightConverter.seaLevel();
        float eyeAltitude = (float) (Math.max(0, y - seaY) * mpb);
        AirOut o = new AirOut();
        WeatherModel.Sample s;
        boolean underground = false;
        float altitude = eyeAltitude;
        if (ringScan) {
            Local l = local(level, x, y, z);
            LocalWind.Result w = l.wind();
            s = l.weather();
            underground = w.enclosed() && !Float.isNaN(w.surfaceY()) && w.surfaceY() > y + 4;
            if (underground) altitude = (float) (Math.max(0, w.surfaceY() - seaY) * mpb);
            o.tempC = l.temperature();
            o.humidity = l.humidity();
            o.windU = w.u();
            o.windV = w.v();
            o.gustiness = w.gustiness();
        } else {
            s = at(level, x, z);
            o.windU = s.windU();
            o.windV = s.windV();
            o.gustiness = 0f;
        }
        // local()'s climate at the height and the day's mean (the same arithmetic, in the same order)
        float base = legacyClimateTemperature(x, z, altitude, mpb);
        float spell = s.tempAnomaly() - s.diurnal();
        float mean = base + (underground ? undergroundSpell(spell, seasonDoy(level), x * mpb, z * mpb) : spell);
        if (!ringScan) {
            float now = mean + s.diurnal() - showerCooling(s, x * mpb, z * mpb);
            float rh = (float) Math.min(1.0, saturation(dewPoint(mean, s.humidity())) / saturation(now));
            if (s.rain() > 0.15f) rh = Math.max(rh, 0.88f + 0.1f * s.rain());
            o.tempC = now;
            o.humidity = Math.max(0.05f, Math.min(1f, rh));
        }
        double pHpa = Thermo.pressure(eyeAltitude);
        o.cloudCover = s.cloud();
        o.lowCloud = s.cloud();
        o.midCloud = s.mid();
        o.highCloud = s.high();
        o.precipRate = 8f * s.rain() * s.rain();
        o.precipType = legacyPrecipType(level, x, y, z, s.rain(), o.tempC, o.humidity, pHpa);
        long clock = level.getOverworldClockTime();
        double xM = x * mpb, zM = z * mpb;
        SunState sun = SunModel.forWorld(SolarTime.localClockAtMetres(clock, xM), effectiveLatitude(xM, zM), eyeAltitude);
        double[] irradiance = new double[2];
        SunModel.irradiance(sun, s.cloud(), s.mid(), s.high(), false, irradiance);
        o.sunAltitudeDeg = (float) sun.altitudeDeg();
        o.sunAzimuthDeg = (float) sun.azimuthDeg();
        o.directBeam = (float) irradiance[0];
        o.diffuse = (float) irradiance[1];
        o.yearPhase = (float) Season.yearPhase(clock);
        o.dewPointC = (float) Thermo.dewPoint(o.tempC, o.humidity);
        o.wetBulbC = (float) Thermo.wetBulb(o.tempC, o.humidity, pHpa);
        o.pressureHpa = (float) pHpa;
        o.tFreeC = Float.NaN;
        o.tDailyMeanC = mean;
        o.tClimC = base;
        o.blTopY = o.cloudBaseY = o.cloudTopY = o.freezingLevelY = o.snowLevelY = o.fogTopY = Integer.MIN_VALUE;
        o.visibilityM = Float.NaN;
        o.thunder = s.thunder();
        o.thunderDistanceM = Float.NaN;
        o.snowFraction = o.precipType == Thermo.SNOW ? 1f : 0f;
        o.accumMmPerGameSecond = o.precipRate * 72f / 3600f;
        o.freeU = o.lowCloudU = s.windU();
        o.freeV = o.lowCloudV = s.windV();
        o.gustPeakFactor = 1f + 2.5f * o.gustiness;
        o.soilWetness = Float.NaN;
        o.recentRainMm = Float.NaN;
        o.waterTempC = Float.NaN;
        o.belowGround = underground;
        SnowWeather.fill(o, xM, zM, altitude);
        o.source = isActive() ? 3 : 4;
        o.generation = 0L;
        return AirDetail.of(o);
    }

    /** Effective latitude (degrees) at world metres for the sun: the climate sun's smoothed field ({@code SunField}). */
    private static float effectiveLatitude(double xM, double zM) {
        return (float) com.github.xandergos.terraindiffusionmc.weather.sun.SunField.phi(xM, zM);
    }

    /** local()'s climate temperature (degC) at an altitude (m) over block (x, z): the same lines, in the same order. */
    private static float legacyClimateTemperature(double x, double z, float altitude, double mpb) {
        float precip = CLIMATE.precipitation(x * mpb, z * mpb);
        float temp = CLIMATE.temperature(x * mpb, z * mpb);
        float elev = CLIMATE.elevation(x * mpb, z * mpb);
        if (Float.isNaN(precip)) precip = 700f;
        if (Float.isNaN(temp)) temp = 10f;
        if (Float.isNaN(elev)) elev = altitude;
        float lapse = Math.max(-9.8f, Math.min(-4f, -6.5f + 0.0015f * precip)) / 1000f;
        return temp + lapse * (altitude - elev);
    }

    /**
     * Today's precipitation type at a point: vanilla's rain or snow of the biome there (its temperature with the weather's
     * shift); where the chunk is not loaded, the shared wet-bulb rule. 0 without rain.
     */
    private static int legacyPrecipType(ServerLevel level, double x, double y, double z, float rain, float tempC, float rh,
                                        double pHpa) {
        if (!(rain > 0f)) return Thermo.NONE;
        BlockPos pos = BlockPos.containing(x, y, z);
        MinecraftServer srv = SERVER;
        if (srv != null && srv.isSameThread() && Loaded.at(level, pos)) {   // (the biome of a chunk that is only wanted would hold the server)
            Biome.Precipitation p = level.getBiome(pos).value().getPrecipitationAt(pos, level.getSeaLevel());
            return p == Biome.Precipitation.SNOW ? Thermo.SNOW : p == Biome.Precipitation.RAIN ? Thermo.RAIN : Thermo.NONE;
        }
        return Thermo.precipType(8.0 * rain * rain, Thermo.wetBulb(tempC, rh, pHpa), tempC, 0, 0, false);
    }

    // ------------------------------------------------------------------
    // Ticking
    // ------------------------------------------------------------------

    private static volatile MinecraftServer SERVER;

    /** Whether this world's planet GCM has been started (server thread). */
    private static boolean gcmStarted;

    /**
     * Planet worlds ({@code weather.planet_gcm}): starts the whole-planet GCM once the planet is known, and gives it the
     * overworld clock every tick ({@link com.github.xandergos.terraindiffusionmc.weather.planet.GcmService}).
     */
    private static void gcmTick(MinecraftServer server, ServerLevel level) {
        if (!gcmStarted && com.github.xandergos.terraindiffusionmc.world.WorldPlanet.active()
                && com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig.planetGcm()) {
            gcmStarted = true;
            com.github.xandergos.terraindiffusionmc.weather.planet.GcmService.start(
                    server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).normalize(), level.getSeed());
        }
        if (gcmStarted) com.github.xandergos.terraindiffusionmc.weather.planet.GcmService.tick(level.getOverworldClockTime());
    }

    public static void setServer(MinecraftServer server) {
        SERVER = server;
    }

    /** End of a server tick: move the weather on, and tell the players in the overworld the weather where they are. */
    public static void tick(MinecraftServer server) {
        if (!active) return;
        ServerLevel level = server.overworld();
        if (level == null) return;
        seasonDoy = Season.doyContinuous(level.getOverworldClockTime());
        gcmTick(server, level);
        // the atmosphere runtime (FINAL_ATMOSPHERE §10.2): the clock, today's weather (LegacyEngine: steps the sim on
        // td-weather-legacy, publishes the source-3 view under weather.physics=legacy) and the engines' enqueue-only ticks
        Stubs.TIME.set(level.getGameTime() / 20.0, level.getOverworldClockTime());
        SolarTime.setServerClock(level.getOverworldClockTime());   // the weather's local day phase (planets)
        WeatherClock clock = weatherClock;
        if (clock == null) weatherClock = clock = WeatherClock.attach(level);
        if (clock.update(level)) {   // a clock jump (sleep, /time): today's samples are stale
            CACHE.clear();
            RECENT.clear();
            AirCache.clear();
        }
        WeatherTime time = WeatherRuntime.time();
        LegacyEngine.INSTANCE.tick(level, time);
        ColumnEngine.tick(level, time);   // WP2 S1: the physical column (weather.stage.1)
        WorldHooks.tick(level);
        com.github.xandergos.terraindiffusionmc.weather.snow.Snowpack.tick(level);
        WeatherRuntime.Engine regional = WeatherRuntime.regionalEngine();
        if (regional != LegacyEngine.INSTANCE) regional.tick(level, time);
        WeatherRuntime.microEngine().tick(level, time);
        if (level.getGameTime() % SEND_EVERY != 0) return;
        for (ServerPlayer p : level.players()) {
            if (!ServerPlayNetworking.canSend(p, WeatherPayload.TYPE)) continue;
            Local l = local(level, p.getX(), p.getEyeY(), p.getZ());
            WeatherModel.Sample s = l.weather();
            float lu = l.wind().u(), lv = l.wind().v();
            WindHazards.Test test = WindHazards.test(p);   // /td-weather hazard test: a forced felt wind
            if (test != null) {
                lu = test.u();
                lv = test.v();
            }
            ServerPlayNetworking.send(p, new WeatherPayload(s.rain(), s.thunder(), s.cloud(),
                    s.tempAnomaly() * MC_PER_DEGREE, s.windU(), s.windV(),
                    lu, lv, l.wind().gustiness(), l.temperature(), l.humidity(), l.elevation()));
        }
    }

    /** Drops the cached weather samples (any thread; after a sim step). */
    static void clearCaches() {
        CACHE.clear();
    }

    /**
     * The world's calendar moved ({@code /td-date}, server thread): a new clock generation and no cached point, so the
     * new date applies at once rather than when the caches age out (the sim resettles at its next step).
     */
    public static void calendarChanged() {
        WeatherClock c = WeatherClock.current();
        if (c != null) c.bump();
        CACHE.clear();
        AirCache.clear();
    }

    /** The simulated weather (null when regional weather does not run). */
    public static WeatherSim sim() {
        return sim;
    }

    /** Today's procedural weather (null when regional weather does not run). */
    static WeatherModel model() {
        return model;
    }

    // ------------------------------------------------------------------
    // Climate from the drainage network's coarse cells (solved ones only)
    // ------------------------------------------------------------------

    private static final WeatherModel.Climate CLIMATE = new WeatherModel.Climate() {
        @Override
        public float precipitation(double x, double z) {
            return blend(x, z, 2);
        }

        @Override
        public float temperature(double x, double z) {
            return blend(x, z, 1);
        }

        @Override
        public float elevation(double x, double z) {
            return blend(x, z, 0);
        }

        @Override
        public float temperatureStd(double x, double z) {
            return blend(x, z, 4);
        }

        @Override
        public float precipitationCv(double x, double z) {
            return blend(x, z, 5);
        }
    };

    /** The ground as the simulation sees it: the sea floor stays negative, so it knows sea from land. */
    private static final WeatherSim.Ground GROUND = new WeatherSim.Ground() {
        @Override
        public float elevation(double x, double z) {
            return blend(x, z, 3);
        }

        @Override
        public float temperature(double x, double z) {
            return blend(x, z, 1);
        }

        @Override
        public float precipitation(double x, double z) {
            return blend(x, z, 2);
        }

        @Override
        public float temperatureStd(double x, double z) {
            return blend(x, z, 4);
        }

        @Override
        public float precipitationCv(double x, double z) {
            return blend(x, z, 5);
        }
    };

    /**
     * Bilinear blend of a climate channel between cell centres; NaN where none is solved.
     * Channel 0 is the elevation with the sea at its surface, 3 the elevation with the sea floor;
     * 1 temperature, 2 precipitation, 4 temperature seasonality (BIO4), 5 precipitation seasonality (BIO15).
     */
    /** Whether all four coarse climate cells around world metres (x, z) are solved. */
    private static boolean climateSolved(double x, double z) {
        double cellM = HydroNetwork.CELL * RES;
        int a0 = (int) Math.floor(z / cellM - 0.5), b0 = (int) Math.floor(x / cellM - 0.5);
        for (int da = 0; da <= 1; da++) {
            for (int db = 0; db <= 1; db++) {
                if (LocalTerrainProvider.peekClimate(a0 + da, b0 + db) == null) return false;
            }
        }
        return true;
    }

    private static float blend(double x, double z, int channel) {
        double cellM = HydroNetwork.CELL * RES;
        double u = z / cellM - 0.5, v = x / cellM - 0.5;   // rows follow z, columns x
        int a0 = (int) Math.floor(u), b0 = (int) Math.floor(v);
        double fa = u - a0, fb = v - b0;
        double sum = 0, wsum = 0;
        for (int da = 0; da <= 1; da++) {
            for (int db = 0; db <= 1; db++) {
                float[] c = LocalTerrainProvider.peekClimate(a0 + da, b0 + db);
                if (c == null) {
                    // not solved yet (a world loaded where no new ground is made): have it solved, off
                    // this thread, so the place's own climate replaces the 10 degC stand-in shortly
                    LocalTerrainProvider.requestClimate(a0 + da, b0 + db);
                    continue;
                }
                double w = (da == 0 ? 1 - fa : fa) * (db == 0 ? 1 - fb : fb);
                int idx = channel == 3 ? 0 : channel >= 4 ? channel - 1 : channel;
                if (idx >= c.length) continue;
                float val = c[idx];
                if (Float.isNaN(val)) continue;
                if (channel == 0) val = Math.max(0f, val);   // the sea surface, not the sea floor
                sum += w * val;
                wsum += w;
            }
        }
        return wsum > 1e-6 ? (float) (sum / wsum) : Float.NaN;
    }
}
