package com.github.xandergos.terraindiffusionmc.weather;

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

import java.util.HashSet;
import java.util.Set;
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
 */
public final class ColumnEngine {
    private ColumnEngine() {}
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(ColumnEngine.class);

    /** Half-width of the simulated square around each player (m): the inner square of PLAN §6.1. */
    public static final double REACH_M = 75_000.0;
    /** Tiles spun up per worker run (each ≈ 256 cells × 48 steps). */
    static final int SPIN_PER_RUN = 3;
    /** Longest gap integrated (s of τ); beyond it the tiles spin up again. */
    static final double MAX_CATCH_UP_S = 2 * 86400.0;

    private static final int PERF_STEP = WeatherPerf.stage("column.step"), PERF_SPIN = WeatherPerf.stage("column.spinup"),
            PERF_PUBLISH = WeatherPerf.stage("column.publish");

    private static volatile ColumnView view;
    private static volatile ColumnGrid grid = new ColumnGrid();
    private static final AtomicBoolean BUSY = new AtomicBoolean();
    private static ExecutorService executor;
    private static double lastTau = Double.NaN;
    private static long generation;
    private static volatile String status = "not started";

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
        boolean spin = level.getGameTime() % 20 == 0 && (g.pendingSpinUps() > 0 || g.tileCount() == 0);
        if (!due && !spin) return;
        if (!BUSY.compareAndSet(false, true)) return;
        Set<Long> want = new HashSet<>();
        double mpb = WeatherService.metresPerBlock();
        for (ServerPlayer p : level.players()) wanted(p.getX() * mpb, p.getZ() * mpb, want);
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

    /** The tile keys covering ±REACH_M around world metres (x, z). */
    static void wanted(double xM, double zM, Set<Long> out) {
        long tx0 = (long) Math.floor((xM - REACH_M) / ColumnView.TILE_M), tx1 = (long) Math.floor((xM + REACH_M) / ColumnView.TILE_M);
        long tz0 = (long) Math.floor((zM - REACH_M) / ColumnView.TILE_M), tz1 = (long) Math.floor((zM + REACH_M) / ColumnView.TILE_M);
        for (long tz = tz0; tz <= tz1; tz++) for (long tx = tx0; tx <= tx1; tx++) out.add(ColumnView.key(tx, tz));
    }

    private static void run(ColumnGrid cg, Set<Long> want, long clock, double tau, double prevTau) {
        cg.want(want, 40);
        if (!Double.isNaN(prevTau)) {
            double dt = tau - prevTau;
            if (dt < 0 || dt > MAX_CATCH_UP_S) cg.respinAll();
            else {
                long t0 = System.nanoTime();
                cg.step(INPUTS, clock, dt);
                WeatherPerf.add(PERF_STEP, System.nanoTime() - t0);
            }
        }
        if (cg.pendingSpinUps() > 0) {
            long t0 = System.nanoTime();
            cg.spinUp(INPUTS, clock, SPIN_PER_RUN);
            WeatherPerf.add(PERF_SPIN, System.nanoTime() - t0);
        }
        long t0 = System.nanoTime();
        if (enabled() && grid == cg) view = cg.publish(++generation, tau, clock);
        WeatherPerf.add(PERF_PUBLISH, System.nanoTime() - t0);
        status = cg.tileCount() + " tiles, " + cg.pendingSpinUps() + " spinning up";
        WeatherService.clearCaches();
    }

    /** Server stops, regional weather off or the switch off: drops everything. */
    public static synchronized void stop() {
        ExecutorService e = executor;
        executor = null;
        if (e != null) e.shutdownNow();
        view = null;
        lastTau = Double.NaN;
        BUSY.set(false);
        status = "stopped";
        grid = new ColumnGrid();   // the old one may still finish a step on its thread; it publishes nothing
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
            SunState s = SunModel.forWorld(clock, f.phiDeg, Math.max(0, f.groundM));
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
        double doy = Season.doyContinuous(clock);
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
        float amp = Seasons.climateAmplitude(climate.temperatureStd(xM, zM), tc, p, elev);
        double tClimDay = tc + Seasons.tempOffset(doy, amp);
        f.tDeepClimC = tc + 1.0 + 0.7 * Seasons.tempOffset(doy - 20, amp);   // ~0.5 m: damped, ~3 weeks late
        f.sstC = f.sea ? tc + Seasons.seaOffset(doy, tc) : Double.NaN;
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
        SunState sun = SunModel.forWorld(clock, f.phiDeg, f.groundM);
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
