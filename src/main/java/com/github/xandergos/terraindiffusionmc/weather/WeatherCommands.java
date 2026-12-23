package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.weather.core.ClimateCell;
import com.github.xandergos.terraindiffusionmc.weather.core.Driver;
import com.github.xandergos.terraindiffusionmc.weather.core.DriverSample;
import com.github.xandergos.terraindiffusionmc.weather.core.Thermo;
import com.github.xandergos.terraindiffusionmc.weather.core.WaterKind;
import com.github.xandergos.terraindiffusionmc.weather.core.WeatherPerf;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.clock.WorldClock;

import java.util.Locale;
import java.util.Optional;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/**
 * WP1's {@code /td-weather} sub-commands (FINAL_ATMOSPHERE §10.3), registered as children of the existing
 * {@code /td-weather} root (whose own report stays as it is; brigadier merges the two literals, this one has no
 * {@code executes}):
 * <ul>
 *   <li>{@code air}, {@code detail}: the contract's {@code air()} / {@code airDetail()} where the command runs;</li>
 *   <li>{@code perf}: timings of {@code air}, {@code airLite} and {@code mcTemperature} there, the cache counters and
 *   the shared stage timers;</li>
 *   <li>{@code calib}: the climate cell and the driver where the command runs (a monitor; nothing is changed);</li>
 *   <li>{@code date <day of year | MM-DD>}, {@code time <hour>}: move the overworld clock (a clock jump, §2);</li>
 *   <li>{@code driver [none|clear|rain|thunder]}: the driver's sample here, or its forcing for one game day;</li>
 *   <li>{@code selftest [id]}: the in-game tests ({@link WeatherSelfTest}).</li>
 * </ul>
 * Also WP1's runtime installs, from {@link #init()}.
 */
public final class WeatherCommands {
    private WeatherCommands() {}

    /** Called once by {@link WeatherBootstrap#init()}. */
    public static void init() {
        WorldHooks.init();
        com.github.xandergos.terraindiffusionmc.weather.planet.GcmCommands.init();
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> dispatcher.register(
                literal("td-weather")
                        .then(literal("air").executes(WeatherCommands::air))
                        .then(literal("detail").executes(WeatherCommands::detail))
                        .then(literal("perf").executes(WeatherCommands::perf))
                        .then(literal("calib").executes(WeatherCommands::calib))
                        .then(literal("sounding").executes(SoundingCommand::sounding))
                        .then(literal("column").executes(SoundingCommand::column))
                        .then(WindHazardCommands.node())
                        .then(literal("date").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                                .then(argument("day", StringArgumentType.word()).executes(WeatherCommands::date)))
                        .then(literal("time").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                                .then(argument("hour", DoubleArgumentType.doubleArg(0, 24)).executes(WeatherCommands::time)))
                        .then(literal("driver").executes(c -> driver(c, null))
                                .then(argument("preset", StringArgumentType.word())
                                        .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                                        .suggests((c, b) -> {
                                            for (String s : PRESETS) if (s.startsWith(b.getRemainingLowerCase())) b.suggest(s);
                                            return b.buildFuture();
                                        })
                                        .executes(c -> driver(c, StringArgumentType.getString(c, "preset")))))
                        .then(literal("selftest").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                                .executes(c -> WeatherSelfTest.run(c.getSource(), "all"))
                                .then(argument("id", StringArgumentType.word())
                                        .suggests((c, b) -> {
                                            for (String s : WeatherSelfTest.IDS) if (s.toLowerCase(Locale.ROOT)
                                                    .startsWith(b.getRemainingLowerCase())) b.suggest(s);
                                            return b.buildFuture();
                                        })
                                        .executes(c -> WeatherSelfTest.run(c.getSource(),
                                                StringArgumentType.getString(c, "id")))))));
    }

    static final String[] PRESETS = {"none", "clear", "rain", "thunder"};
    private static final String[] TYPES = {"none", "rain", "snow", "sleet/freezing", "hail"};

    private static boolean running(CommandSourceStack src) {
        if (WeatherService.governs(src.getLevel())) return true;
        src.sendFailure(Component.literal("Regional weather is not running here (Terrain Diffusion overworld only; "
                + "see weather.regional in the config)."));
        return false;
    }

    private static double eyeY(CommandSourceStack src) {
        return src.getEntity() != null ? src.getEntity().getEyeY() : src.getPosition().y;
    }

    private static void say(CommandSourceStack src, String msg) {
        src.sendSuccess(() -> Component.literal(msg), false);
    }

    static String compassFrom(double u, double v) {
        String[] names = {"E", "SE", "S", "SW", "W", "NW", "N", "NE"};
        return names[Math.floorMod((int) Math.round(Math.atan2(-v, -u) / (Math.PI / 4)), 8)];
    }

    private static String source(int s) {
        return switch (s) {
            case 0 -> "fine nest";
            case 1 -> "physical+micro";
            case 2 -> "physical";
            case 3 -> "legacy";
            default -> "stub";
        };
    }

    private static int air(CommandContext<CommandSourceStack> c) {
        CommandSourceStack src = c.getSource();
        if (!running(src)) return 0;
        WeatherService.Air a = WeatherService.air(src.getLevel(), src.getPosition().x, eyeY(src), src.getPosition().z);
        WeatherService.AirDetail d = WeatherService.airDetail(src.getLevel(), src.getPosition().x, eyeY(src), src.getPosition().z);
        double v = Math.hypot(a.windU(), a.windV());
        say(src, String.format(Locale.ROOT,
                "%.1f °C, RH %d%%; wind %.1f m/s (%.0f km/h) from %s, I %.2f, peak %.0f km/h; cloud %d%% (low %d%%); "
                        + "%s %.2f mm/h; sun %.1f°, beam %.0f, diffuse %.0f W/m²; %s; source %s, gen %d",
                a.tempC(), Math.round(a.humidity() * 100), v, v * 3.6, compassFrom(a.windU(), a.windV()), a.gustiness(),
                v * 3.6 * (1 + 2.5 * a.gustiness()), Math.round(a.cloudCover() * 100), Math.round(a.lowCloud() * 100),
                TYPES[Math.max(0, Math.min(4, a.precipType()))], a.precipRate(), a.sunAltitudeDeg(), a.directBeam(),
                a.diffuse(), Season.format(Season.dayIndex(WeatherRuntime.time().clock())), source(d.source()),
                d.generation()));
        return 1;
    }

    private static String y(int y) {
        return y == Integer.MIN_VALUE ? "-" : Integer.toString(y);
    }

    private static int detail(CommandContext<CommandSourceStack> c) {
        CommandSourceStack src = c.getSource();
        if (!running(src)) return 0;
        WeatherService.AirDetail d = WeatherService.airDetail(src.getLevel(), src.getPosition().x, eyeY(src), src.getPosition().z);
        WeatherService.Air a = d.air();
        byte wk = d.waterKind();
        String water = wk >= 0 && wk < WaterKind.values().length ? WaterKind.values()[wk].name() : "?";
        say(src, String.format(Locale.ROOT,
                "T %.1f (free %.1f, daily mean %.1f, clim %.1f) °C, dew %.1f, wet bulb %.1f, %.0f hPa; BL top y %s, "
                        + "cloud base/top y %s/%s, freezing y %s, snow y %s, fog top y %s; fog %.2f, vis %.0f m; "
                        + "mid %d%%, high %d%%, cap %d%%; thunder %.2f at %.0f m; snow share %.2f, accum %.4f mm/s",
                a.tempC(), d.tFreeC(), d.tDailyMeanC(), d.tClimC(), d.dewPointC(), d.wetBulbC(), d.pressureHpa(),
                y(d.blTopY()), y(d.cloudBaseY()), y(d.cloudTopY()), y(d.freezingLevelY()), y(d.snowLevelY()),
                y(d.fogTopY()), d.fog(), d.visibilityM(), Math.round(d.midCloud() * 100), Math.round(d.highCloud() * 100),
                Math.round(d.capCloud() * 100), d.thunder(), d.thunderDistanceM(), d.snowFraction(),
                d.accumMmPerGameSecond()));
        say(src, String.format(Locale.ROOT,
                "free wind %.1f m/s from %s, low-cloud drift %.1f m/s from %s, gust peak ×%.2f, blowing snow %.2f; "
                        + "snow %.2f m (SWE %.0f mm), soil %.2f, rain 12 h %.1f mm; water %s%s, %.1f °C, ice %.2f m; "
                        + "pool %.1f K, micro %.1f K; sun az %.0f°%s%s; rime %.2f mm/h%s",
                Math.hypot(d.freeU(), d.freeV()), compassFrom(d.freeU(), d.freeV()),
                Math.hypot(d.lowCloudU(), d.lowCloudV()), compassFrom(d.lowCloudU(), d.lowCloudV()), d.gustPeakFactor(),
                d.blowingSnow(), d.snowDepthM(), d.sweMm(), d.soilWetness(), d.recentRainMm(), water,
                d.waterFrozen() ? " (frozen)" : "", d.waterTempC(), d.iceThicknessM(), d.poolDeltaK(), d.microDeltaK(),
                d.sunAzimuthDeg(), d.terrainShaded() ? ", terrain-shaded" : "", d.belowGround() ? ", below ground" : "",
                d.rimeMmH(), d.hoar() ? ", hoar" : ""));
        return 1;
    }

    private static int perf(CommandContext<CommandSourceStack> c) {
        CommandSourceStack src = c.getSource();
        if (!running(src)) return 0;
        ServerLevel level = src.getLevel();
        double x = src.getPosition().x, y = eyeY(src), z = src.getPosition().z;
        int n = 200;
        // misses: a fresh 8-block cell each call (beyond the near tier's 8 blocks)
        long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) WeatherService.airDetail(level, x + 17 * (i + 1), y, z + 1000);
        long miss = (System.nanoTime() - t0) / n;
        WeatherService.airDetail(level, x, y, z);
        t0 = System.nanoTime();
        for (int i = 0; i < n * 10; i++) WeatherService.air(level, x, y, z);
        long hit = (System.nanoTime() - t0) / (n * 10L);
        t0 = System.nanoTime();
        for (int i = 0; i < n; i++) WeatherService.airLite(level, x + 17 * (i + 1), y, z - 1000);
        long lite = (System.nanoTime() - t0) / n;
        BlockPos pos = BlockPos.containing(x, y, z);
        t0 = System.nanoTime();
        for (int i = 0; i < n * 10; i++) WeatherService.mcTemperature(pos);
        long mc = (System.nanoTime() - t0) / (n * 10L);
        long[] st = AirCache.stats();
        say(src, String.format(Locale.ROOT, "air miss %.1f µs, hit %.2f µs; airLite miss %.1f µs; mcTemperature %.0f ns; "
                        + "cache hits %d, misses %d; wind capped %d", miss / 1000.0, hit / 1000.0, lite / 1000.0, (double) mc,
                st[0], st[1], com.github.xandergos.terraindiffusionmc.weather.core.AirModel.cappedCount()));
        String r = WeatherPerf.report();
        if (!r.isEmpty()) say(src, r.trim());
        say(src, com.github.xandergos.terraindiffusionmc.weather.snow.Snowpack.status());
        return 1;
    }

    private static int calib(CommandContext<CommandSourceStack> c) {
        CommandSourceStack src = c.getSource();
        if (!running(src)) return 0;
        double mpb = WeatherService.metresPerBlock();
        double xM = src.getPosition().x * mpb, zM = src.getPosition().z * mpb;
        ClimateCell cell = WeatherRuntime.climate().cell(xM, zM);
        long clock = WeatherRuntime.time().clock();
        double doy = Season.doyContinuous(clock);
        say(src, String.format(Locale.ROOT,
                "climate (source %s): T(sea level) %.1f °C, β %.1f K/km, A %.1f K, coldest day %.0f, P %.0f mm "
                        + "(cv %.0f%%, peak month %d), regime %d, maritime %.2f, %.0f km to sea, φ_eff %.1f°, ground %.0f m; "
                        + "today's normal at the ground %.1f °C",
                WeatherRuntime.climate().getClass().getSimpleName(), cell.tSeaLevelC(), cell.lapseKPerKm(),
                cell.amplitudeK(), cell.coldestDoy(), cell.pAnnualMm(), cell.cvPct(), cell.peakMonth(), cell.regime(),
                cell.maritime(), cell.distSeaKm(), cell.phiEffDeg(), cell.groundMeanM(),
                cell.tClim(doy, cell.groundMeanM())));
        say(src, String.format(Locale.ROOT, "regional view: %s, gen %d, weather time %.0f s; micro: %s, gen %d; clock gen %d",
                source(WeatherRuntime.regional().source()), WeatherRuntime.regional().generation(),
                WeatherRuntime.regional().weatherTime(), source(WeatherRuntime.micro().source()),
                WeatherRuntime.micro().generation(), WeatherRuntime.time().generation()));
        return 1;
    }

    /** The overworld's default clock (26.2: clocks are registry entries of the dimension type). */
    private static Optional<Holder<WorldClock>> overworldClock(ServerLevel level) {
        return level.dimensionTypeRegistration().value().defaultClock();
    }

    private static boolean setClock(CommandSourceStack src, long ticks) {
        MinecraftServer server = src.getServer();
        ServerLevel overworld = server.overworld();
        Optional<Holder<WorldClock>> clock = overworldClock(overworld);
        if (clock.isEmpty()) {
            src.sendFailure(Component.literal("The overworld has no clock."));
            return false;
        }
        server.clockManager().setTotalTicks(clock.get(), Math.max(0, ticks));
        return true;
    }

    /** Day of year (0-based) from "1".."365" or "MM-DD"; -1 when it is neither. */
    static int parseDay(String s) {
        try {
            int dash = s.indexOf('-');
            if (dash < 0) {
                int d = Integer.parseInt(s);
                return d >= 1 && d <= Season.DAYS_PER_YEAR ? d - 1 : -1;
            }
            int m = Integer.parseInt(s.substring(0, dash)), d = Integer.parseInt(s.substring(dash + 1));
            if (m < 1 || m > 12 || d < 1 || d > Season.monthLength(m - 1)) return -1;
            return Season.monthStartDoy(m - 1) + d - 1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static int date(CommandContext<CommandSourceStack> c) {
        CommandSourceStack src = c.getSource();
        int doy = parseDay(StringArgumentType.getString(c, "day"));
        if (doy < 0) {
            src.sendFailure(Component.literal("Give a day of the year (1-365) or a date as MM-DD."));
            return 0;
        }
        long clock = src.getServer().overworld().getOverworldClockTime();
        long day = Season.dayIndex(clock);
        long year0 = Math.floorDiv(day, (long) Season.DAYS_PER_YEAR) * Season.DAYS_PER_YEAR;
        // calendar day -> clock day: the calendar is the clock's day count plus the world's offset
        long clockDay = year0 + doy - Season.offsetDays();
        while (clockDay < 0) clockDay += Season.DAYS_PER_YEAR;   // before the world's first day: the same date a year on
        long ticks = clockDay * Season.TICKS_PER_DAY + Math.floorMod(clock, Season.TICKS_PER_DAY);
        if (!setClock(src, ticks)) return 0;
        say(src, "Date set to " + Season.format(Season.dayIndex(ticks)) + " (a clock jump: the weather catches up).");
        return 1;
    }

    private static int time(CommandContext<CommandSourceStack> c) {
        CommandSourceStack src = c.getSource();
        double h = DoubleArgumentType.getDouble(c, "hour");
        long clock = src.getServer().overworld().getOverworldClockTime();
        // the date flips at 06:00 (clock multiple of 24000): hours 6..24 then 0..6 of the same date
        long within = Math.floorMod(Math.round((h - 6.0) * 1000.0), Season.TICKS_PER_DAY);
        long ticks = Math.floorDiv(clock, Season.TICKS_PER_DAY) * Season.TICKS_PER_DAY + within;
        if (!setClock(src, ticks)) return 0;
        say(src, String.format(Locale.ROOT, "Time set to %05.2f h on %s.", h, Season.format(Season.dayIndex(ticks))));
        return 1;
    }

    private static int driver(CommandContext<CommandSourceStack> c, String preset) {
        CommandSourceStack src = c.getSource();
        if (!running(src)) return 0;
        Driver driver = WeatherRuntime.driver();
        double t = WeatherRuntime.time().seconds();
        if (preset != null) {
            int kind = switch (preset.toLowerCase(Locale.ROOT)) {
                case "none" -> Driver.FORCING_NONE;
                case "clear" -> Driver.FORCING_CLEAR;
                case "rain" -> Driver.FORCING_RAIN;
                case "thunder" -> Driver.FORCING_THUNDER;
                default -> -1;
            };
            if (kind < 0) {
                src.sendFailure(Component.literal("Presets: none, clear, rain, thunder."));
                return 0;
            }
            driver.setForcing(kind, t, kind == Driver.FORCING_NONE ? t : t + Season.SECONDS_PER_DAY);
            WeatherClock clock = WeatherClock.current();
            if (clock != null) clock.bump();
            say(src, "Driver forcing: " + preset + (kind == Driver.FORCING_NONE ? "" : " for one game day")
                    + (WeatherConfig.physics() == WeatherConfig.Physics.LEGACY
                    ? " (weather.physics=legacy: only the free air above today's weather follows the driver)" : ""));
        }
        double mpb = WeatherService.metresPerBlock();
        DriverSample d = new DriverSample();
        long clk = WeatherRuntime.time().clock();
        driver.sample(src.getPosition().x * mpb, src.getPosition().z * mpb, t, Season.doyContinuous(clk), d);
        say(src, String.format(Locale.ROOT,
                "driver %s (epoch %d): V850 %.1f m/s from %s, V500 %.1f, V250 %.1f; θ850 %.1f K (T850 %.1f °C), "
                        + "Γθ %.2f K/km, tropopause %.0f m, jet %.0f m; RH free %.2f; regime %d; forcing %.2f",
                driver.getClass().getSimpleName(), driver.epoch(), Math.hypot(d.u850, d.v850), compassFrom(d.u850, d.v850),
                Math.hypot(d.u500, d.v500), Math.hypot(d.u250, d.v250), d.theta850K,
                Thermo.tFromTheta(d.theta850K, 850.0) - Thermo.T0, d.gammaThetaKPerKm, d.zTropM, d.zJetM, d.rhFree,
                d.regime, d.forcing));
        return 1;
    }
}
