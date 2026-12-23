package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.weather.core.SolarTime;
import com.github.xandergos.terraindiffusionmc.weather.column.ColumnGrid;
import com.github.xandergos.terraindiffusionmc.weather.column.ColumnPhysics;
import com.github.xandergos.terraindiffusionmc.weather.column.ColumnView;
import com.github.xandergos.terraindiffusionmc.weather.core.RegionalSample;
import com.github.xandergos.terraindiffusionmc.weather.core.SunModel;
import com.github.xandergos.terraindiffusionmc.weather.core.SunState;
import com.github.xandergos.terraindiffusionmc.weather.core.Thermo;
import com.github.xandergos.terraindiffusionmc.weather.core.WeatherPerf;
import com.github.xandergos.terraindiffusionmc.weather.core.WeatherTime;
import com.github.xandergos.terraindiffusionmc.weather.sun.SunField;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * WP2 S1: runs the physical columns ({@link ColumnPhysics}) of the 3 km cells within ±{@link #REACH_M} of every player,
 * in model time τ (D1), on its own {@code td-weather-column} thread (daemon, MIN+1, skip-if-busy), and publishes an
 * immutable {@link ColumnView}. The legacy weather keeps the air mass, clouds, rain and wind (S2-S4 replace them); the
 * column replaces the boundary layer, the surface energy balance, the day-night temperature and humidity, fog and the
 * cloud base, everywhere they are read ({@link #overlay}, {@link #adjust}).
 *
 * <p>Switch: {@code weather.stage.1 = on | off} (default on). Off (rollback): nothing runs and every reader gets the
 * legacy values again. A frozen daylight cycle freezes τ and so the column (D8). Clock jumps up to two model days are
 * integrated (the sun follows the clock); longer ones re-spin the tiles.
 *
 * <p>Budget (D4, ≈ 5 % of one core): spin-up gets {@link #SPIN_BUDGET_NS} per run (cell by cell, nearest tiles first);
 * at most {@link #MAX_TILES} tiles, the nearest the players; the cap shrinks while the steady stepping costs more than
 * {@link #STEP_BUDGET} of a core. The server thread only reads volatile counters, never the grid.
 */
public final class ColumnEngine {
    private ColumnEngine() {}
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(ColumnEngine.class);

    /** Half-width of the simulated square around each player (m): the inner square of PLAN §6.1. */
    public static final double REACH_M = 75_000.0;
    /** Wall-time budget of the spin-up per worker run (runs come every second while tiles wait): ≈ 3.5 % of a core. */
    static final long SPIN_BUDGET_NS = 35_000_000L;
    /** Longest gap integrated (s of τ); beyond it the tiles spin up again, which costs the same (one model day). */
    static final double MAX_CATCH_UP_S = ColumnGrid.SPIN_S;
    /** Tile cap (D4): the nearest tiles to the players are kept; the cap shrinks while the stepping costs over budget. */
    static final int MAX_TILES = 64, MIN_TILES = 16;
    /** D4: the steady stepping may use this share of one core; over it the tile cap shrinks, under half of it it grows. */
    static final double STEP_BUDGET = 0.05;
    /** Tiles unwanted for more than this many worker runs are dropped. */
    static final int KEEP_RUNS = 40;

    private static final int PERF_STEP = WeatherPerf.stage("column.step"), PERF_SPIN = WeatherPerf.stage("column.spinup"),
            PERF_PUBLISH = WeatherPerf.stage("column.publish");

    private static volatile ColumnView view;
    private static volatile ColumnGrid grid = new ColumnGrid();
    private static final AtomicBoolean BUSY = new AtomicBoolean();
    private static ExecutorService executor;
    private static double lastTau = Double.NaN;
    private static long generation;
    private static volatile String status = "not started";
    /** Published by the worker at the end of each run, read by the server thread (never touches the grid). */
    private static volatile int pendingSpin, tileCount, tileCap = MAX_TILES;
    /** Server thread only: the wanted list last handed to the worker. */
    private static List<Long> lastWant = List.of();
    /** Worker only: stepping cost over the current window (ns of work, wall-clock start). */
    private static long windowWorkNs, windowStartNs;

    /** Whether the S1 column is switched on ({@code weather.stage.1}, default on). */
    public static boolean enabled() {
        return !"off".equals(com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig.readString("weather.stage.1", "on"));
    }

    /** The latest publication, null when off or before the first. */
    public static ColumnView view() {
        return view;
    }

    public static String status() {
        ColumnView v = view;
        return "column (S1): " + (enabled() ? "on" : "off") + ", " + status + (v == null ? "" : ", " + v.tileCount()
                + " tiles published, gen " + v.generation());
    }

    private static synchronized ExecutorService executor() {
        if (executor == null) {
            executor = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "td-weather-column");
                t.setDaemon(true);
                t.setPriority(Thread.MIN_PRIORITY + 1);
                return t;
            });
        }
        return executor;
    }

    /** Server thread, every tick while regional weather runs: enqueues a step when τ has advanced one step. Never blocks. */
    public static void tick(ServerLevel level, WeatherTime time) {
        if (!enabled()) {
            if (view != null) stop();
            return;
        }
        double tau = time.modelSeconds();
        long clock = time.clock();
        ColumnGrid g = grid;
        boolean due = Double.isNaN(lastTau) || tau - lastTau >= ColumnGrid.STEP_S || tau < lastTau;
        boolean second = level.getGameTime() % 20 == 0;
        if (!due && !second) return;
        double mpb = WeatherService.metresPerBlock();
        List<double[]> players = new ArrayList<>();
        for (ServerPlayer p : level.players()) players.add(new double[]{p.getX() * mpb, p.getZ() * mpb});
        List<Long> want = wanted(players, tileCap);
        // also when nothing is due: tiles still spinning up, none yet, or the players moved into other tiles (so the
        // set follows them while τ is frozen, D8)
        boolean spin = second && (pendingSpin > 0 || tileCount == 0 || !new HashSet<>(want).equals(new HashSet<>(lastWant)));
        if (!due && !spin) return;
        if (!BUSY.compareAndSet(false, true)) return;
        lastWant = want;
        double prev = lastTau;
        if (due) lastTau = tau;
        try {
            executor().execute(() -> {
                try {
                    run(g, want, clock, tau, due ? prev : Double.NaN);
                } catch (Throwable e) {
                    LOG.warn("Column step failed", e);
                } finally {
                    BUSY.set(false);
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            BUSY.set(false);
        }
    }

    /** The tile keys covering ±REACH_M around each player (world metres), nearest a player first, at most cap. */
    static List<Long> wanted(List<double[]> players, int cap) {
        Map<Long, Double> dist = new HashMap<>();
        for (double[] p : players) {
            double xM = p[0], zM = p[1];
            long tx0 = (long) Math.floor((xM - REACH_M) / ColumnView.TILE_M), tx1 = (long) Math.floor((xM + REACH_M) / ColumnView.TILE_M);
            long tz0 = (long) Math.floor((zM - REACH_M) / ColumnView.TILE_M), tz1 = (long) Math.floor((zM + REACH_M) / ColumnView.TILE_M);
            for (long tz = tz0; tz <= tz1; tz++) for (long tx = tx0; tx <= tx1; tx++) {
                double d = Math.hypot((tx + 0.5) * ColumnView.TILE_M - xM, (tz + 0.5) * ColumnView.TILE_M - zM);
                dist.merge(ColumnView.key(tx, tz), d, Math::min);
            }
        }
        List<Long> keys = new ArrayList<>(dist.keySet());
        keys.sort(Comparator.comparingDouble((Long k) -> dist.get(k)).thenComparingLong(k -> k));
        return keys.size() > cap ? List.copyOf(keys.subList(0, cap)) : keys;
    }

    private static void run(ColumnGrid cg, List<Long> want, long clock, double tau, double prevTau) {
        long start = System.nanoTime();
        cg.want(want, KEEP_RUNS, tileCap);
        if (!Double.isNaN(prevTau)) {
            double dt = tau - prevTau;
            if (dt < 0 || dt > MAX_CATCH_UP_S) cg.respinAll();
            else {
                long t0 = System.nanoTime();
                cg.step(INPUTS, clock, dt);
                long used = System.nanoTime() - t0;
                WeatherPerf.add(PERF_STEP, used);
                // the steady cost only: one-off catch-ups (sleep, /time add) are bounded by MAX_CATCH_UP_S
                if (dt <= 4 * ColumnGrid.STEP_S) windowWorkNs += used;
            }
        }
        if (cg.pendingSpinUps() > 0) {
            long t0 = System.nanoTime();
            cg.spinUpBudget(INPUTS, clock, t0 + SPIN_BUDGET_NS);
            WeatherPerf.add(PERF_SPIN, System.nanoTime() - t0);
        }
        long t0 = System.nanoTime();
        // under the lock stop() holds: a worker of a stopped grid publishes nothing, not even its counters
        synchronized (ColumnEngine.class) {
            if (grid != cg) return;
            if (enabled()) view = cg.publish(++generation, tau, clock);
            WeatherPerf.add(PERF_PUBLISH, System.nanoTime() - t0);
            adaptCap(start);
            pendingSpin = cg.pendingSpinUps();
            tileCount = cg.tileCount();
            status = tileCount + " tiles (cap " + tileCap + "), " + pendingSpin + " spinning up";
        }
        WeatherService.clearCaches();
    }

    /**
     * D4, degrade gracefully: over windows of 60 s wall time, the stepping's share of one core sets the tile cap. Over
     * {@link #STEP_BUDGET} the farthest quarter goes (the readers fall back to the legacy weather there); under half of
     * it the cap grows back by 4 tiles.
     */
    private static void adaptCap(long now) {
        if (windowStartNs == 0) { windowStartNs = now; windowWorkNs = 0; return; }
        long wall = now - windowStartNs;
        if (wall < 60_000_000_000L) return;
        double share = (double) windowWorkNs / wall;
        if (share > STEP_BUDGET) tileCap = Math.max(MIN_TILES, (int) (tileCap * 0.75));
        else if (share < 0.5 * STEP_BUDGET) tileCap = Math.min(MAX_TILES, tileCap + 4);
        windowStartNs = now;
        windowWorkNs = 0;
    }

    /** Server stops, regional weather off or the switch off: drops everything. */
    public static synchronized void stop() {
        ExecutorService e = executor;
        executor = null;
        if (e != null) e.shutdownNow();
        // the grid first: a worker still running publishes only under this lock and only for the current grid
        grid = new ColumnGrid();
        view = null;
        lastTau = Double.NaN;
        windowStartNs = 0;
        tileCap = MAX_TILES;
        lastWant = List.of();
        pendingSpin = 0;
        tileCount = 0;
        BUSY.set(false);
        status = "stopped";
    }

    // ------------------------------------------------------------------
    // Inputs: the legacy air mass, the climate, the climate sun
    // ------------------------------------------------------------------

    static final ColumnGrid.Inputs INPUTS = new ColumnGrid.Inputs() {
        @Override
        public boolean forcing(double xM, double zM, long clock, ColumnPhysics.Forcing f) {
            return ColumnEngine.forcing(xM, zM, clock, f);
        }

        @Override
        public void sun(double xM, double zM, long clock, ColumnPhysics.Forcing f) {
            SunState s = SunModel.forWorld(SolarTime.localClockAtMetres(clock, xM), f.phiDeg, Math.max(0, f.groundM));
            f.sunSin = s.dirY();
            f.swClear = s.globalClear();
        }
    };

    private static final double[][] RING = new double[8][2];
    static {
        for (int i = 0; i < 8; i++) { RING[i][0] = 12_000 * Math.cos(i * Math.PI / 4); RING[i][1] = 12_000 * Math.sin(i * Math.PI / 4); }
    }

    /** The forcing of the cell centred at world metres (x, z) at clock (worker thread); false where the climate is unknown. */
    static boolean forcing(double xM, double zM, long clock, ColumnPhysics.Forcing f) {
        var climate = WeatherService.legacyClimate();
        float tc = climate.temperature(xM, zM), p = climate.precipitation(xM, zM), elev = climate.elevation(xM, zM);
        if (Float.isNaN(tc) || Float.isNaN(elev)) return false;
        if (Float.isNaN(p)) p = 700f;
        float floor = WeatherService.legacySeaFloor(xM, zM);
        WeatherModel.Sample s = legacySample(xM, zM);
        if (s == null) return false;
        double doy = Season.doyContinuous(clock);   // a planet's hemispheres: through WorldPlanet.seasonal below
        f.groundM = Math.max(0, elev);
        f.sea = !Float.isNaN(floor) && floor < 0f;
        double ring = 0;
        int nr = 0;
        for (double[] o : RING) {
            float e = climate.elevation(xM + o[0], zM + o[1]);
            if (!Float.isNaN(e)) { ring += Math.max(0, e); nr++; }
        }
        f.tpiM = nr > 0 ? f.groundM - ring / nr : 0;
        double hi = Seasons.humidityIndex(p, tc);
        f.soilBeta = Math.max(0.03, Math.min(1.0, 0.85 * hi));
        f.inertia = 500 + 500 * f.soilBeta;
        f.albedoBare = 0.17 + 0.15 * (1 - f.soilBeta) * (1 - f.soilBeta);
        f.z0M = f.sea ? 2e-4 : 0.05 + 0.25 * f.soilBeta;
        float amp = Seasons.climateAmplitude(climate.temperatureStd(xM, zM), tc, p, elev), seaAir = SeaSurface.airSwing(amp);
        double tClimDay = tc + com.github.xandergos.terraindiffusionmc.world.WorldPlanet.seasonal(d -> Seasons.tempOffset(d, amp), doy, zM);
        f.tDeepClimC = tc + 1.0 + 0.7 * com.github.xandergos.terraindiffusionmc.world.WorldPlanet.seasonal(d -> Seasons.tempOffset(d, amp), doy - 20, zM);   // ~0.5 m: damped, ~3 weeks late
        f.sstC = f.sea ? com.github.xandergos.terraindiffusionmc.world.WorldPlanet.seasonal(d -> SeaSurface.surface(d, tc, seaAir), doy, zM) : Double.NaN;
        f.snowCover = f.sea || p < 150 ? 0 : Math.max(0, Math.min(1, (-2.0 - tClimDay) / 4.0));
        f.tRefC = tc + (s.tempAnomaly() - s.diurnal());
        f.rhAirMass = Math.max(0.1, Math.min(0.99, s.humidity()));
        f.rhFt = Math.max(0.1, Math.min(0.95, 0.25 + 0.65 * Math.max(s.mid(), 0.8f * s.cloud())));
        f.gammaFt = 0.0035;
        f.wind10 = Math.hypot(s.windU(), s.windV());
        f.low = s.cloud();
        f.mid = s.mid();
        f.high = s.high();
        f.rainMmH = 8.0 * s.rain() * s.rain();
        f.divergence = 2e-6 * (1 - 2 * Math.max(0, Math.min(1, s.rain() / 0.3)));
        f.phiDeg = SunField.phi(xM, zM);
        SunState sun = SunModel.forWorld(SolarTime.localClockAtMetres(clock, xM), f.phiDeg, f.groundM);
        f.sunSin = sun.dirY();
        f.swClear = sun.globalClear();
        return true;
    }

    /** Today's raw weather at world metres (no column adjustment): the published legacy view's, else the model's. */
    static WeatherModel.Sample legacySample(double xM, double zM) {
        if (WeatherRuntime.regional() instanceof LegacyRegionalView lv) return lv.rawSample(xM, zM);
        return null;
    }

    // ------------------------------------------------------------------
    // Readers: the legacy sample and the regional sample follow the column where it covers
    // ------------------------------------------------------------------

    /**
     * Today's weather sample at world metres with the column's day-night part: tempAnomaly − diurnal (the air mass's
     * spell and season) is kept, the diurnal part becomes the column's T2 − T_ref, and the humidity (at the day's mean
     * temperature, the legacy convention) the column's 2 m vapour. Unchanged where the column does not cover or is off.
     */
    public static WeatherModel.Sample adjust(WeatherModel.Sample s, double xM, double zM) {
        ColumnView v = view;
        if (v == null || s == null || !v.covers(xM, zM)) return s;
        float t2 = v.sample(xM, zM, ColumnView.T2), tref = v.sample(xM, zM, ColumnView.TREF), q2 = v.sample(xM, zM, ColumnView.Q2);
        float ground = v.sample(xM, zM, ColumnView.GROUND);
        if (Float.isNaN(t2) || Float.isNaN(tref)) return s;
        float d = t2 - tref;
        float spell = s.tempAnomaly() - s.diurnal();
        var climate = WeatherService.legacyClimate();
        float tc = climate.temperature(xM, zM);
        double mean = (Float.isNaN(tc) ? tref : tc + spell);
        double pHpa = Thermo.pressure(Math.max(0, ground));
        float rh = (float) Math.max(0.05, Math.min(1.0, Thermo.eFromQ(q2, pHpa) / Thermo.esatW(mean)));
        return new WeatherModel.Sample(s.rain(), s.thunder(), s.cloud(), spell + d, d, rh, s.windU(), s.windV(),
                s.form(), s.mid(), s.high(), s.lens(), s.streets(), s.open(), s.waves());
    }

    /**
     * The column's boundary layer, surface fluxes, fog, cloud base and tropopause into a regional sample at world metres
     * (after the legacy fill). Marks the sample's provenance. Nothing where the column does not cover.
     */
    public static void overlay(double xM, double zM, RegionalSample out) {
        ColumnView v = view;
        if (v == null || !v.covers(xM, zM)) return;
        float ground = v.sample(xM, zM, ColumnView.GROUND);
        float dz = out.groundM - ground;
        out.t2C = v.sample(xM, zM, ColumnView.T2) - 0.0065f * dz;
        out.q2 = v.sample(xM, zM, ColumnView.Q2);
        out.tSkinC = v.sample(xM, zM, ColumnView.TSKIN) - 0.0065f * dz;
        out.sensibleWm2 = v.sample(xM, zM, ColumnView.SENS);
        out.latentWm2 = v.sample(xM, zM, ColumnView.LAT);
        out.ustar = v.sample(xM, zM, ColumnView.USTAR);
        out.blDepthM = v.sample(xM, zM, ColumnView.BL);
        float hRes = v.sample(xM, zM, ColumnView.H_RES);
        boolean day = v.sample(xM, zM, ColumnView.DAY) >= 0.5f;
        out.residualTopM = !day && hRes > 1 ? out.groundM + hRes : Float.NaN;
        out.surfaceInversionK = day ? 0f : v.sample(xM, zM, ColumnView.SURF_INV);
        out.invBaseM = out.groundM + (day ? out.blDepthM : Math.max(out.blDepthM, hRes));
        out.invDThetaK = v.sample(xM, zM, ColumnView.INV_DTHETA);
        out.cloudBaseM = out.groundM + Math.max(30f, v.sample(xM, zM, ColumnView.LCL));
        if (out.cloudTopM < out.cloudBaseM + 200f) out.cloudTopM = out.cloudBaseM + 200f;
        float fog = v.sample(xM, zM, ColumnView.FOG);
        out.fog = fog > 0.02f ? fog : 0f;
        out.fogTopM = out.fog > 0 ? out.groundM + Math.max(5f, v.sample(xM, zM, ColumnView.FOG_TOP)) : Float.NaN;
        out.zTropM = out.groundM + v.sample(xM, zM, ColumnView.ZTROP);
        out.provenance |= RegionalSample.PROV_COLUMN;
    }
}
