package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.weather.GlobalWeatherField;
import com.github.xandergos.terraindiffusionmc.weather.Season;
import com.github.xandergos.terraindiffusionmc.weather.WeatherModel;
import com.github.xandergos.terraindiffusionmc.weather.WeatherRuntime;
import com.github.xandergos.terraindiffusionmc.weather.WeatherService;
import com.github.xandergos.terraindiffusionmc.weather.core.RegionalSample;
import com.github.xandergos.terraindiffusionmc.weather.core.RegionalView;
import com.github.xandergos.terraindiffusionmc.weather.core.SunModel;
import com.github.xandergos.terraindiffusionmc.weather.core.SunState;
import com.github.xandergos.terraindiffusionmc.weather.core.Thermo;
import com.github.xandergos.terraindiffusionmc.weather.sun.SunField;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The live weather for the explorer's maps: which {@link GlobalWeatherField} answers, at what time, and the sun.
 *
 * <ul>
 *   <li>A whole-planet model installed with {@link GlobalWeatherField#install} (the GCM) answers where the regional
 *   sim holds no tiles.</li>
 *   <li>Otherwise {@link Today}: with a world open and its weather running, the regional view
 *   ({@link WeatherRuntime#regional()}: today's {@code WeatherSim} over {@code WeatherModel}, or WP2's physical view)
 *   where the sim holds tiles, the large-scale model everywhere else. With no world open (browsing seeds) the
 *   large-scale model alone, at a time the page chooses.</li>
 * </ul>
 *
 * <p>The large-scale model needs the climate of every place it is asked about. The game's own climate lookup only
 * knows the cells it has solved, so the explorer hands the model its own: the planet grid on planet worlds (whole
 * planet) and its climate tiles elsewhere ({@link Climate}). Read-only: nothing here changes the weather the game runs.
 */
final class ExplorerWeather {
    private ExplorerWeather() {}

    private static volatile WeatherModel model;
    private static volatile long modelSeed = Long.MIN_VALUE;
    /** Real time (ms) the virtual clock started, for seed browsing without a world. */
    private static final long START_MS = System.currentTimeMillis();
    /** Virtual clock at START_MS: 20 June (day 170), 12:00 (clock tick 6000 is noon). */
    private static final long VIRTUAL_CLOCK0 = 170L * Season.TICKS_PER_DAY + 6000L;

    static WeatherModel model() {
        long seed = LocalTerrainProvider.getSeed();
        WeatherModel m = model;
        if (m != null && modelSeed == seed) return m;
        m = new WeatherModel(seed);
        model = m;
        modelSeed = seed;
        return m;
    }

    /** Whether the game's weather is running now (a world open with regional weather). */
    static boolean live() {
        return WeatherService.isActive() && ExplorerServer.worldOpen();
    }

    /** The overworld clock and weather seconds the maps show: the game's when it runs, else the virtual clock or a request's. */
    static long[] time(Long clockOverride) {
        if (live()) {
            long clock = WeatherRuntime.time().clock();
            double t = WeatherRuntime.regional().source() <= 3 ? WeatherRuntime.regional().weatherTime() : WeatherRuntime.time().seconds();
            return new long[]{clock, Math.round(t * 1000)};
        }
        long clock = clockOverride != null ? clockOverride
                : VIRTUAL_CLOCK0 + (System.currentTimeMillis() - START_MS) / 50L;
        // the model's game seconds run with the clock: 20 ticks a second
        return new long[]{clock, clock * 50L};
    }

    /** Phase of the day-night swing at a clock: as {@code WeatherService.dayPhase} (1 at 14:00, -1 at 02:00). */
    static float dayPhase(long clock) {
        long day = Math.floorMod(clock, 24000L);
        return (float) Math.sin(2.0 * Math.PI * (day - 2000) / 24000.0);
    }

    /** The field the maps read at a clock (null: now). */
    static GlobalWeatherField field(Long clockOverride, WeatherModel.Climate climate) {
        long[] tm = time(clockOverride);
        RegionalView regional = null;
        if (live()) {
            RegionalView r = WeatherRuntime.regional();
            if (r.source() <= 3) regional = r;
        }
        return new Today(model(), climate, regional, GlobalWeatherField.installed(), tm[1] / 1000.0, tm[0]);
    }

    /** Status for the page: what answers, the time and the date. */
    static Map<String, Object> status(Long clockOverride) {
        long[] tm = time(clockOverride);
        long clock = tm[0];
        GlobalWeatherField gcm = GlobalWeatherField.installed();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("live", live());
        m.put("clock", clock);
        m.put("seconds", tm[1] / 1000.0);
        m.put("doy", Season.doyContinuous(clock));
        m.put("hour", Season.hourOfDay(clock));
        int month = Season.month(clock);
        m.put("date", Season.dayOfMonth(clock) + " " + Season.monthName(month) + ", year " + Season.year(clock));
        double h = Season.hourOfDay(clock);
        m.put("time", String.format("%02d:%02d", (int) h, (int) Math.floor((h - Math.floor(h)) * 60)));
        m.put("sun_mode", SunModel.climateMode() ? "climate" : "vanilla");
        String src;
        if (gcm != null) src = "planet GCM" + (live() ? " + regional simulation near players" : "");
        else if (live()) src = "regional simulation (300 km around players) + large-scale model elsewhere";
        else src = "large-scale model (no world open: no regional simulation)";
        m.put("source", src);
        m.put("pressure", gcm != null);
        m.put("regional_tiles", live() ? regionalTiles() : 0);
        return m;
    }

    private static int regionalTiles() {
        try {
            RegionalView r = WeatherRuntime.regional();
            return r.source() <= 3 ? 1 : 0;
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /** The sun at world metres (x, z) at a clock: {east, north, up} unit vector and the altitude (degrees). */
    static double[] sun(double xM, double zM, long clock) {
        double phi = SunField.phi(xM, zM);
        SunState s = SunModel.at(clock, phi, 0, SunModel.climateMode());
        // dirX east, dirY up, dirZ south (MC axes)
        return new double[]{s.dirX(), -s.dirZ(), s.dirY(), s.altitudeDeg()};
    }

    /** The sun at a latitude (planet worlds; the hour is the same at every longitude, as the mod's sun has it). */
    static double[] sunAtLatitude(double latDeg, long clock) {
        SunState s = SunModel.at(clock, latDeg, 0, SunModel.climateMode());
        return new double[]{s.dirX(), -s.dirZ(), s.dirY(), s.altitudeDeg()};
    }

    // =========================================================================
    // Today's weather as a global field
    // =========================================================================

    /**
     * Today's weather for the maps: the regional view where the sim holds tiles (null view: none), an installed
     * global model next, the large-scale model with the explorer's climate elsewhere.
     */
    static final class Today implements GlobalWeatherField {
        private final WeatherModel model;
        private final WeatherModel.Climate climate;
        private final RegionalView regional;
        private final GlobalWeatherField global;
        private final double t;
        private final long clock;
        private final float day;
        private final double doy;
        private final WeatherService.CommandOverride override;
        private static final ThreadLocal<RegionalSample> SCRATCH = ThreadLocal.withInitial(RegionalSample::new);

        Today(WeatherModel model, WeatherModel.Climate climate, RegionalView regional, GlobalWeatherField global,
              double t, long clock) {
            this.model = model;
            this.climate = climate;
            this.regional = regional;
            this.global = global;
            this.t = t;
            this.clock = clock;
            this.day = dayPhase(clock);
            this.doy = Season.doyContinuous(clock);
            this.override = regional != null ? WeatherService.currentOverride() : WeatherService.CommandOverride.NONE;
        }

        @Override
        public int source() {
            return global != null ? GCM : regional != null ? SIM : MODEL;
        }

        @Override
        public boolean global() {
            return true;
        }

        @Override
        public double seconds() {
            return t;
        }

        @Override
        public long clock() {
            return clock;
        }

        @Override
        public boolean covers(double xM, double zM) {
            return true;
        }

        @Override
        public void sample(double xM, double zM, Point out) {
            out.clear();
            if (regional != null && regional.covers(xM, zM)) {
                RegionalSample rs = SCRATCH.get();
                regional.sample(xM, zM, rs);
                out.t2C = rs.t2C;
                out.u10 = rs.u10;
                out.v10 = rs.v10;
                out.cloudLow = rs.cloudLow;
                out.cloudMid = rs.cloudMid;
                out.cloudHigh = rs.cloudHigh;
                out.form = rs.form;
                out.lens = rs.lens;
                out.fog = rs.fog;
                out.precipMmH = rs.precipMmH;
                out.thunder = rs.thunder;
                double p = Thermo.pressure(Math.max(0, rs.groundM));
                double rh = Thermo.rh(rs.q2, rs.t2DailyMeanC, p);
                out.humidity = (float) rh;
                out.precipType = Thermo.precipType(rs.precipMmH, Thermo.wetBulb(rs.t2C, rh, p), rs.t2C, rs.warmNoseKm,
                        rs.coldLayerKm, false);
                out.source = SIM;
                return;
            }
            if (global != null && global.covers(xM, zM)) {
                global.sample(xM, zM, out);
                if (out.source != NONE) return;
            }
            if (Float.isNaN(climate.temperature(xM, zM))) return;
            WeatherModel.Sample s = model.sample(xM, zM, t, climate, day, doy);
            s = override.apply(s, (long) Math.floor(t * 20));
            float tc = climate.temperature(xM, zM);
            if (Float.isNaN(tc)) tc = 10f;
            float elev = climate.elevation(xM, zM);
            out.t2C = tc + s.tempAnomaly();
            out.u10 = s.windU();
            out.v10 = s.windV();
            out.cloudLow = s.cloud();
            out.cloudMid = s.mid();
            out.cloudHigh = s.high();
            out.form = s.form();
            out.lens = s.lens();
            out.precipMmH = 8f * s.rain() * s.rain();
            out.thunder = s.thunder();
            out.humidity = s.humidity();
            double p = Thermo.pressure(Float.isNaN(elev) ? 0 : Math.max(0, elev));
            out.precipType = Thermo.precipType(out.precipMmH, Thermo.wetBulb(out.t2C, s.humidity(), p), out.t2C, 0, 0, false);
            out.source = MODEL;
        }
    }

    // =========================================================================
    // Climate the model reads
    // =========================================================================

    /**
     * The climate the large-scale model reads: the planet grid on planet worlds when {@code planet}, else the
     * explorer's climate tiles (only those already made, plus any the caller loaded: no pipeline work here).
     */
    static WeatherModel.Climate climate(boolean planet) {
        if (planet && ExplorerPlanet.active()) {
            try {
                ExplorerRaster.PlanetGrid g = ExplorerRaster.PlanetGrid.get();
                if (g != null) return new PlanetClimate(g);
            } catch (Exception ignored) {
                // fall through to the tiles
            }
        }
        return new TileClimate();
    }

    /** The planet grid as the model's climate (bilinear; the sea at its surface). */
    private record PlanetClimate(ExplorerRaster.PlanetGrid g) implements WeatherModel.Climate {
        private double lat(double zM) {
            return WorldPlanet.latitudeAtMetres(zM);
        }

        private double lon(double xM, double zM) {
            double[] c = WorldPlanet.canonical(xM / WorldPlanet.metresPerBlock(), zM / WorldPlanet.metresPerBlock());
            return WorldPlanet.longitudeDeg(c[0]);
        }

        @Override
        public float precipitation(double x, double z) {
            return g.at(ExplorerRaster.PlanetGrid.PRECIP, lat(z), lon(x, z));
        }

        @Override
        public float temperature(double x, double z) {
            return g.at(ExplorerRaster.PlanetGrid.TEMP, lat(z), lon(x, z));
        }

        @Override
        public float elevation(double x, double z) {
            return Math.max(0f, g.at(ExplorerRaster.PlanetGrid.ELEV, lat(z), lon(x, z)));
        }

        @Override
        public float temperatureStd(double x, double z) {
            return g.at(ExplorerRaster.PlanetGrid.TSTD, lat(z), lon(x, z));
        }

        @Override
        public float precipitationCv(double x, double z) {
            return g.at(ExplorerRaster.PlanetGrid.PCV, lat(z), lon(x, z));
        }
    }

    /** The explorer's climate tiles already in its cache (NaN elsewhere: the model then uses its defaults). */
    private static final class TileClimate implements WeatherModel.Climate {
        private final ExplorerRaster.ClimateCells cells = new ExplorerRaster.ClimateCells(false);

        private float at(int ch, double x, double z) {
            return cells.bilinear(ch, z / ExplorerRaster.M_PER_NATIVE, x / ExplorerRaster.M_PER_NATIVE);
        }

        @Override
        public float precipitation(double x, double z) {
            return at(3, x, z);
        }

        @Override
        public float temperature(double x, double z) {
            return at(1, x, z);
        }

        @Override
        public float elevation(double x, double z) {
            float e = at(0, x, z);
            return Float.isNaN(e) ? e : Math.max(0f, e);
        }

        @Override
        public float temperatureStd(double x, double z) {
            return at(2, x, z);
        }

        @Override
        public float precipitationCv(double x, double z) {
            return at(4, x, z);
        }
    }
}
