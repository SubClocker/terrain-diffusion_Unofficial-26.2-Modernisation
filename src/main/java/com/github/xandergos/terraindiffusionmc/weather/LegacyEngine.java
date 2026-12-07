package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.weather.core.WeatherTime;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Today's weather as an engine (FINAL_ATMOSPHERE §10.3): steps {@link WeatherSim} around the players on its own
 * {@code td-weather-legacy} thread, every {@link #SIM_EVERY} ticks, one step at a time (a step still running is not
 * queued twice), and publishes a {@link LegacyRegionalView} (source 3) after each step while {@code weather.physics} is
 * {@code legacy}. Under {@code physical} it still steps the sim, which today's payloads and grid read, but publishes
 * nothing: the regional view is WP2's.
 *
 * <p>{@link #tick} runs on the server thread and only enqueues. The view is also republished when a {@code /weather}
 * command changes the override and, without players, every {@link #SIM_EVERY} ticks, so its clock stays current.
 */
public final class LegacyEngine implements WeatherRuntime.Engine {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(LegacyEngine.class);
    public static final LegacyEngine INSTANCE = new LegacyEngine();

    /** Ticks between steps of the simulation. */
    static final int SIM_EVERY = 100;
    /** Longest step (game seconds) after a stall: the weather catches up at most this much at once. */
    static final double MAX_DT_S = 30.0;

    private final AtomicBoolean busy = new AtomicBoolean();
    private final AtomicLong generation = new AtomicLong();
    private ExecutorService executor;
    /** Game second of the last step (NaN before the first). */
    private volatile double lastStepS = Double.NaN;
    /** What the last publication was made of, for {@link #republish}. */
    private volatile double lastT;
    private volatile long lastClock;
    private volatile float lastDay;

    private LegacyEngine() {}

    private synchronized ExecutorService executor() {
        if (executor == null) {
            executor = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "td-weather-legacy");
                t.setDaemon(true);
                t.setPriority(Thread.NORM_PRIORITY - 1);
                return t;
            });
        }
        return executor;
    }

    @Override
    public void tick(ServerLevel level, WeatherTime time) {
        long tick = level.getGameTime();
        if (tick % SIM_EVERY != 0) return;
        WeatherSim s = WeatherService.sim();
        WeatherModel m = WeatherService.model();
        if (s == null || m == null) return;
        double t = tick / 20.0;
        long clock = level.getOverworldClockTime();
        float day = WeatherService.dayPhase(level);
        if (level.players().isEmpty()) {
            publish(m, s.snapshot(), t, clock, day);
            return;
        }
        if (!busy.compareAndSet(false, true)) return;
        double mpb = WeatherService.metresPerBlock();
        List<double[]> players = new ArrayList<>();
        for (ServerPlayer p : level.players()) players.add(new double[]{p.getX() * mpb, p.getZ() * mpb});
        double last = lastStepS;
        double dt = Double.isNaN(last) || t <= last ? SIM_EVERY / 20.0 : Math.min(MAX_DT_S, t - last);
        boolean first = !s.ready();
        try {
            executor().execute(() -> {
                try {
                    long t0 = System.nanoTime();
                    s.step(players, t, day, dt);
                    lastStepS = t;
                    if (first) {
                        LOG.info("Weather simulation started: {} tiles around {} player(s) in {} ms", s.tileCount(),
                                players.size(), (System.nanoTime() - t0) / 1_000_000);
                    } else if (LOG.isDebugEnabled()) {
                        LOG.debug("Weather simulation step at tick {}: {} tiles in {} ms", tick, s.tileCount(),
                                (System.nanoTime() - t0) / 1_000_000);
                    }
                    if (WeatherService.sim() == s) {
                        publish(m, s.snapshot(), t, clock, day);
                        WeatherService.clearCaches();
                    }
                } catch (Throwable e) {
                    LOG.warn("Weather simulation step failed", e);
                } finally {
                    busy.set(false);
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            busy.set(false);
        }
    }

    /** Publishes a view of the sim's snapshot (any thread) while {@code weather.physics} is legacy. */
    private void publish(WeatherModel m, WeatherSim.Snapshot snapshot, double t, long clock, float day) {
        lastT = t;
        lastClock = clock;
        lastDay = day;
        if (WeatherConfig.physics() != WeatherConfig.Physics.LEGACY) return;
        if (WeatherRuntime.regional().source() < 3) return;   // a physical view is installed: never replace it
        WeatherRuntime.setRegional(new LegacyRegionalView(m, snapshot, generation.incrementAndGet(), t, clock, day,
                WeatherService.currentOverride()));
    }

    /** The {@code /weather} override changed: republish the last view with it (server thread). */
    void republish() {
        WeatherSim s = WeatherService.sim();
        WeatherModel m = WeatherService.model();
        if (s == null || m == null) return;
        publish(m, s.snapshot(), lastT, lastClock, lastDay);
    }

    /** Generation of the last published view (0 before the first). */
    long generation() {
        return generation.get();
    }

    @Override
    public void stop() {
        ExecutorService e;
        synchronized (this) {
            e = executor;
            executor = null;
        }
        if (e != null) e.shutdownNow();
        busy.set(false);
        lastStepS = Double.NaN;
        if (WeatherRuntime.regional() instanceof LegacyRegionalView) WeatherRuntime.setRegional(null);
    }
}
