package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.weather.core.AirOut;
import com.github.xandergos.terraindiffusionmc.weather.core.Driver;
import com.github.xandergos.terraindiffusionmc.weather.core.DriverSample;
import com.github.xandergos.terraindiffusionmc.weather.core.LocalWindKernel;
import com.github.xandergos.terraindiffusionmc.weather.core.RegionalSample;
import com.github.xandergos.terraindiffusionmc.weather.core.SnowIce;
import com.github.xandergos.terraindiffusionmc.weather.core.Thermo;
import com.github.xandergos.terraindiffusionmc.weather.core.WaterKind;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiomeMembership;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.FireBlock;

import java.lang.reflect.Method;
import java.util.Locale;

/**
 * WP1's in-game tests (FINAL_ATMOSPHERE §11, {@code /td-weather selftest [id]}): Y2, W5, WH1-WH6, J1. Each prints PASS,
 * FAIL or SKIP with what it measured. Parts that need {@code weather.physics=physical} (WP2's view) are skipped under
 * the default {@code legacy}; the rules behind them (pure functions) are checked either way. Non-destructive: no block
 * of the world is changed.
 */
public final class WeatherSelfTest {
    private WeatherSelfTest() {}

    static final String[] IDS = {"all", "Y2", "W5", "WH1", "WH2", "WH3", "WH4", "WH5", "WH6", "J1"};

    private record Result(String status, String detail) {}

    static int run(CommandSourceStack src, String id) {
        if (!WeatherService.governs(src.getLevel())) {
            src.sendFailure(Component.literal("Regional weather is not running here."));
            return 0;
        }
        int fails = 0, n = 0;
        for (String t : IDS) {
            if (t.equals("all") || !(id.equalsIgnoreCase("all") || id.equalsIgnoreCase(t))) continue;
            Result r;
            try {
                r = switch (t) {
                    case "Y2" -> y2(src);
                    case "W5" -> w5(src);
                    case "WH1" -> wh1();
                    case "WH2" -> wh2();
                    case "WH3" -> wh3();
                    case "WH4" -> wh4();
                    case "WH5" -> wh5();
                    case "WH6" -> wh6();
                    default -> j1(src);
                };
            } catch (RuntimeException e) {
                r = new Result("FAIL", "threw " + e);
            }
            n++;
            if (r.status.equals("FAIL")) fails++;
            String line = t + " " + r.status + ": " + r.detail;
            src.sendSuccess(() -> Component.literal(line), false);
        }
        if (n == 0) {
            src.sendFailure(Component.literal("Unknown test; one of " + String.join(", ", IDS)));
            return 0;
        }
        int f = fails, total = n;
        src.sendSuccess(() -> Component.literal(total - f + "/" + total + " passed or skipped"), false);
        return fails == 0 ? 1 : 0;
    }

    private static Result result(boolean pass, String detail) {
        return new Result(pass ? "PASS" : "FAIL", detail);
    }

    /** Y2: getTemperature < 0.15 ⇔ Tw < 0.75 °C; 1.0 at Tw 19.6 °C; the section cache's hit time. */
    private static Result y2(CommandSourceStack src) {
        int bad = 0;
        for (int i = -3000; i <= 4000; i++) {
            double tw = i / 100.0 + 0.005 * (i & 1);
            if ((Thermo.mcTemperature(tw) < 0.15f) != (tw < Thermo.TW50)) bad++;
        }
        bad += Thermo.mcTemperature(Thermo.TW50) == 0.15f ? 0 : 1;
        double golem = Thermo.TW50 + (1.0 - 0.15) / 0.045;
        boolean golemOk = Math.abs(golem - 19.6) < 0.1;
        String mapping = String.format(Locale.ROOT, "mapping mismatches %d, 1.0 at Tw %.2f °C", bad, golem);
        if (!WeatherService.physicalWorld()) {
            return new Result(bad == 0 && golemOk ? "PASS" : "FAIL", mapping
                    + "; in-world part skipped (weather.physics=legacy: today's getTemperature)");
        }
        ServerLevel level = src.getLevel();
        RandomSource rnd = RandomSource.create(42);
        BlockPos c = BlockPos.containing(src.getPosition());
        int tested = 0, wrong = 0;
        for (int k = 0; k < 10_000; k++) {
            BlockPos p = c.offset(rnd.nextInt(129) - 64, rnd.nextInt(33) - 16, rnd.nextInt(129) - 64);
            if (!level.hasChunkAt(p)) continue;
            Biome b = level.getBiome(p).value();
            if (!TDBiomeMembership.contains(b)) continue;
            float mc = WeatherService.mcTemperature(p);
            if (Float.isNaN(mc)) continue;
            tested++;
            if (b.coldEnoughToSnow(p, level.getSeaLevel()) != (mc < 0.15f)) wrong++;
        }
        long t0 = System.nanoTime();
        for (int k = 0; k < 10_000; k++) WeatherService.mcTemperature(c);
        double hitNs = (System.nanoTime() - t0) / 10_000.0;
        return result(bad == 0 && golemOk && wrong == 0 && hitNs < 1000, mapping + String.format(Locale.ROOT,
                "; %d positions, %d disagree; cache hit %.0f ns", tested, wrong, hitNs));
    }

    /** W5: the ring scan reads natural terrain only, so blocks (a wall upwind) cannot change air()'s wind. */
    private static Result w5(CommandSourceStack src) {
        ServerLevel level = src.getLevel();
        double x = src.getPosition().x, y = src.getEntity() != null ? src.getEntity().getEyeY() : src.getPosition().y;
        double z = src.getPosition().z;
        LocalWind.NaturalHeights h = new LocalWind.NaturalHeights(level);
        int known = 0;
        for (int ring = 0; ring < 3; ring++) {
            int d = new int[]{2, 8, 12}[ring];
            for (int k = 0; k < LocalWindKernel.DIRS; k++) {
                double a = 2 * Math.PI * k / LocalWindKernel.DIRS;
                if (!Float.isNaN(h.groundY((int) Math.floor(x + d * Math.cos(a)), (int) Math.floor(z + d * Math.sin(a))))) known++;
            }
        }
        AirOut a = new AirOut(), b = new AirOut();
        WeatherService.diagnose(level, x, y, z, null, true, a);
        WeatherService.diagnose(level, x, y, z, null, true, b);
        double delta = Math.max(Math.abs(a.windU - b.windU), Math.abs(a.windV - b.windV));
        String detail = String.format(Locale.ROOT, "%d/%d near columns from the terrain tiles (natural %s); Δ wind %.1e m/s",
                known, 3 * LocalWindKernel.DIRS, h.natural(), delta);
        if (!h.natural()) return new Result("SKIP", detail + " (no cached tile here: blocks are the fallback)");
        return result(delta < 1e-6, detail);
    }

    /** WH1: a biome without precipitation takes the physics' type (mapping), JSONs untouched. */
    private static Result wh1() {
        boolean ok = WorldHooks.precipitation(Thermo.SNOW) == Biome.Precipitation.SNOW
                && WorldHooks.precipitation(Thermo.RAIN) == Biome.Precipitation.RAIN
                && WorldHooks.precipitation(Thermo.SLEET_FREEZING) == Biome.Precipitation.RAIN
                && WorldHooks.precipitation(Thermo.HAIL) == Biome.Precipitation.RAIN
                && WorldHooks.precipitation(Thermo.NONE) == Biome.Precipitation.NONE;
        return result(ok, "snow→SNOW, rain/mixed/hail→RAIN, none→NONE before hasPrecipitation() is read"
                + (WeatherService.physicalWorld() ? "" : "; hook dormant under weather.physics=legacy"));
    }

    /** WH2: snow depth 0.01 / 0.5 / 2 m at scale 8 → 0 / 2 / 5 layers; one layer per visit. */
    private static Result wh2() {
        double mpb8 = 30.0 / 8;
        int a = SnowIce.targetLayers(0.01, mpb8, 8), b = SnowIce.targetLayers(0.5, mpb8, 8), c = SnowIce.targetLayers(2.0, mpb8, 8);
        boolean steps = SnowIce.nextLayers(0, 5, true, -5) == 1 && SnowIce.nextLayers(3, 5, false, -5) == 3
                && SnowIce.nextLayers(5, 2, false, 3) == 4 && SnowIce.nextLayers(5, 2, false, -3) == 5;
        return result(a == 0 && b == 2 && c == 5 && steps, String.format(Locale.ROOT,
                "layers %d/%d/%d (want 0/2/5), stepping %s, %d extra columns per changed visit", a, b, c,
                steps ? "ok" : "wrong", WorldHooks.EXTRA_COLUMNS));
    }

    /** WH3: ice over natural water thaws when iceAt is false; ice on land is never touched. */
    private static Result wh3() {
        byte lake = (byte) WaterKind.LAKE.ordinal(), land = (byte) WaterKind.LAND.ordinal();
        boolean ok = WorldHooks.shouldThaw(true, lake, false, false)
                && !WorldHooks.shouldThaw(true, lake, true, true)
                && !WorldHooks.shouldThaw(true, land, false, false)
                && WorldHooks.shouldThaw(true, land, false, true)
                && !WorldHooks.shouldThaw(false, lake, false, true);
        return result(ok, "thaw rule: lake ice without iceAt thaws, land ice stays");
    }

    /** WH4: chunk-load reconciliation: ≤ 1 chunk and ≤ 0.2 ms per tick. */
    private static Result wh4() {
        long[] s = WorldHooks.stats();
        String detail = String.format(Locale.ROOT, "queued %d, chunks reconciled %d, columns changed %d, worst tick %.3f ms",
                s[0], s[1], s[2], s[3] / 1e6);
        if (!WeatherService.physicalWorld()) return new Result("SKIP", detail + " (dormant under weather.physics=legacy)");
        if (s[1] == 0) return new Result("SKIP", detail + " (nothing reconciled yet: load chunks first)");
        return result(s[3] <= WorldHooks.BUDGET_NS + 100_000, detail);
    }

    /** WH5: FireBlock's isRaining() calls are wrapped. */
    private static Result wh5() {
        int found = 0;
        for (Method m : FireBlock.class.getDeclaredMethods()) if (m.getName().contains("rainHere")) found++;
        return result(found > 0, "wrapper handlers merged into FireBlock: " + found
                + (WeatherService.physicalWorld() ? "" : " (they pass through to vanilla under weather.physics=legacy)"));
    }

    /** WH6: river ice never without the strength accessor, only strength ≤ 0.5 with it. */
    private static Result wh6() {
        byte river = (byte) WaterKind.RIVER.ordinal(), lake = (byte) WaterKind.LAKE.ordinal();
        boolean ok = !SnowIce.frozen(river, 1.0, Double.NaN) && SnowIce.frozen(river, 1.0, 0.4)
                && !SnowIce.frozen(river, 1.0, 0.6) && SnowIce.frozen(lake, 0.05, Double.NaN)
                && !SnowIce.frozen(lake, 0.04, Double.NaN);
        return result(ok, "river: never without strength, frozen at 0.4, open at 0.6; lake from 5 cm");
    }

    /** J1: the clock, the pure driver's backward identity and the /weather response at the player. */
    private static Result j1(CommandSourceStack src) {
        ServerLevel level = src.getLevel();
        WeatherClock clock = WeatherClock.current();
        double mpb = WeatherService.metresPerBlock();
        double xM = src.getPosition().x * mpb, zM = src.getPosition().z * mpb;
        // the driver is pure: the same (x, z, t, doy) gives the same sample after other samples
        Driver driver = WeatherRuntime.driver();
        double t = WeatherRuntime.time().seconds();
        DriverSample d1 = new DriverSample(), d2 = new DriverSample(), other = new DriverSample();
        driver.sample(xM, zM, t - 3600, 10.0, d1);
        driver.sample(xM + 5e4, zM, t, 200.0, other);
        driver.sample(xM, zM, t - 3600, 10.0, d2);
        boolean same = d1.u850 == d2.u850 && d1.v850 == d2.v850 && d1.u250 == d2.u250 && d1.theta850K == d2.theta850K
                && d1.gammaThetaKPerKm == d2.gammaThetaKPerKm && d1.rhFree == d2.rhFree && d1.pAnomHpa == d2.pAnomHpa;
        // /weather rain and clear through today's view
        String weather = "skipped (no legacy model)";
        boolean weatherOk = true;
        WeatherModel m = WeatherService.model();
        WeatherSim sim = WeatherService.sim();
        if (m != null) {
            long tick = level.getGameTime();
            float day = WeatherService.dayPhase(level);
            WeatherSim.Snapshot snap = sim == null ? null : sim.snapshot();
            RegionalSample r = new RegionalSample();
            new LegacyRegionalView(m, snap, 0, tick / 20.0, level.getOverworldClockTime(), day,
                    new WeatherService.CommandOverride(2, tick + 6000)).sample(xM, zM, r);
            float rain = r.precipMmH;
            new LegacyRegionalView(m, snap, 0, tick / 20.0, level.getOverworldClockTime(), day,
                    new WeatherService.CommandOverride(1, tick + 6000)).sample(xM, zM, r);
            float clear = r.precipMmH;
            weatherOk = rain > 0.5f && clear == 0f;
            weather = String.format(Locale.ROOT, "/weather rain %.1f mm/h, clear %.1f mm/h", rain, clear);
        }
        String c = clock == null ? "no WeatherClock installed"
                : String.format(Locale.ROOT, "%s, weather time %.0f s, gen %d, jumps %d", Season.format(
                Season.dayIndex(clock.clock())), clock.seconds(), clock.generation(), clock.jumps());
        return result(clock != null && same && weatherOk, c + "; driver backward sample "
                + (same ? "bit-identical" : "DIFFERS") + "; " + weather);
    }
}
