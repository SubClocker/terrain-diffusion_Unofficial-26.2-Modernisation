package com.github.xandergos.terraindiffusionmc.weather.snow;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.weather.Season;
import com.github.xandergos.terraindiffusionmc.weather.SnowWeather;
import com.github.xandergos.terraindiffusionmc.weather.WeatherModel;
import com.github.xandergos.terraindiffusionmc.weather.WeatherService;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The snow on the ground of a Terrain Diffusion overworld ({@code weather.snowpack}, on by default): SNOW-17
 * ({@link Snow17}) driven by the mod's weather at the points of a wide grid and every hundred metres of height
 * ({@link SnowNode}), the same whether anyone has been there or not. World generation and the blocks near players
 * ({@link SnowBlocks}) follow it, and {@link #source} tells the rest of the mod what lies.
 *
 * <p>The model runs on its own thread, once every model hour (50 seconds) for the points someone is near; the server
 * thread only reads finished pictures and asks for missing ones. World generation threads work out what they miss
 * themselves: a few milliseconds for a point of some hundred chunks.
 */
public final class Snowpack {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(Snowpack.class);

    private Snowpack() {
    }

    /** Points kept in memory, points kept in the save, and ticks after which one nobody asked for is let go. */
    static final int NODES_MAX = 1024, SAVED_MAX = 256, IDLE_TICKS = 6000;

    private static volatile boolean on;
    private static volatile SnowTime now;
    private static volatile ServerLevel level;
    private static final ConcurrentHashMap<Long, SnowNode> NODES = WorldCaches.kept(new ConcurrentHashMap<>());
    /** Bands asked for and not there yet, per point: {@code lo << 16 | hi}. */
    private static final ConcurrentHashMap<Long, Integer> WANTED = WorldCaches.kept(new ConcurrentHashMap<>());
    /** Moves when any picture changed: whoever follows the snow looks again. */
    private static final AtomicInteger EPOCH = new AtomicInteger();
    private static volatile SnowpackData data;
    private static ExecutorService worker;
    /** The number ({@link WorldCaches#number}) of the world the worker is at work for, 0 while it rests. */
    private static final AtomicInteger BUSY = new AtomicInteger();
    private static long lastHour = Long.MIN_VALUE, lastClock = Long.MIN_VALUE, calendar;
    private static final SnowSource SOURCE = Snowpack::sample, PHYSICAL = new PhysicalSnow();
    /** Figures for {@code /td-weather} and the measurements: hours stepped, nanoseconds spent, points in the last pass. */
    static volatile long passes, passNs, passMostNs, passNodes;

    // ------------------------------------------------------------------
    // Life
    // ------------------------------------------------------------------

    /** The overworld loads with regional weather (server thread, from {@code WeatherService.start}). */
    public static void start(ServerLevel overworld) {
        stop();
        if (overworld == null || !TerrainDiffusionConfig.snowpack()) return;
        level = overworld;
        data = overworld.getDataStorage().computeIfAbsent(SnowpackData.TYPE);
        calendar = Season.offsetDays();
        if (!data.sameCalendar(calendar)) data.clear(calendar);
        now = SnowWeather.now(overworld);
        worker = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "td-snowpack");
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY + 1);
            return t;
        });
        worker.execute(SnowBlocks::rehearse);
        on = true;
    }

    /** The server stops, or regional weather does. */
    public static void stop() {
        on = false;
        SnowBlocks.clear();
        ExecutorService w = worker;
        worker = null;
        if (w != null) w.shutdownNow();
        NODES.clear();
        WANTED.clear();
        BUSY.set(0);
        now = null;
        level = null;
        data = null;
        lastHour = lastClock = Long.MIN_VALUE;
        EPOCH.incrementAndGet();
    }

    /** Whether the snowpack runs (its own model: not under the physical weather, which has its own). */
    public static boolean on() {
        return on && !SnowWeather.physical();
    }

    /** Whether this level's snow is the snowpack's. */
    public static boolean governs(Level l) {
        return on() && WeatherService.governs(l);
    }

    /** Once a server tick, after the weather's clock moved. */
    public static void tick(ServerLevel overworld) {
        if (!on || overworld != level) return;
        if (SnowWeather.physical()) return;
        long clock = overworld.getOverworldClockTime(), cal = Season.offsetDays();
        SnowTime t = SnowWeather.now(overworld);
        // the date moved by hand (or the clock a day or more back): another winter altogether
        if (cal != calendar || lastClock != Long.MIN_VALUE && clock < lastClock - 24000) {
            if (BUSY.get() != 0) return;   // the worker is still at the old date: it must not keep any of it
            calendar = cal;
            now = t;
            synchronized (NODES) {
                NODES.clear();
                if (data != null) data.clear(cal);
            }
            lastHour = Long.MIN_VALUE;
            EPOCH.incrementAndGet();
        }
        lastClock = clock;
        now = t;
        int world = WorldCaches.number();
        if ((t.hour() != lastHour || !WANTED.isEmpty()) && BUSY.compareAndSet(0, world)) {
            boolean hourly = t.hour() != lastHour;
            lastHour = t.hour();
            ExecutorService w = worker;
            SnowpackData d = data;
            try {
                w.execute(() -> pass(t, hourly, world, d));
            } catch (RuntimeException e) {
                BUSY.compareAndSet(world, 0);
            }
        }
        SnowBlocks.tick(overworld);
    }

    /**
     * The worker: brings the points in use to now, makes the missing ones, packs them for saving. It ends when its world is
     * closed: what is in use from then on, and the save, are another world's.
     */
    private static void pass(SnowTime t, boolean hourly, int world, SnowpackData d) {
        long t0 = System.nanoTime();
        int done = 0;
        try {
            WeatherModel m = SnowWeather.model();
            if (m == null) return;
            SnowNode.Sky sky = sky(t);
            boolean changed = false;
            for (var e : WANTED.entrySet()) {
                if (!WorldCaches.open(world)) return;
                int w = e.getValue();
                SnowNode n = node(e.getKey(), t.gameTime(), world, d);
                if (n == null) continue;   // its climate is on its way
                WANTED.remove(e.getKey(), w);
                n.bring(m, t, w >> 16, w & 0xffff, sky);
                changed = true;
                done++;
            }
            if (hourly) {
                List<SnowNode> idle = new ArrayList<>();
                for (var e : NODES.entrySet()) {
                    if (!WorldCaches.open(world)) return;
                    SnowNode n = e.getValue();
                    if (t.gameTime() - n.used > IDLE_TICKS) {
                        idle.add(n);
                        continue;
                    }
                    SnowNode.View v = n.view();
                    if (v == null) continue;
                    if (v.hour() != t.hour()) {
                        n.bring(m, t, v.k0(), v.k0() + v.n() - 1, sky);
                        changed = true;
                        done++;
                    }
                }
                for (SnowNode n : idle) {
                    save(n, d);
                    NODES.remove(key(n.i, n.j), n);
                }
                for (SnowNode n : NODES.values()) save(n, d);
            }
            if (changed) EPOCH.incrementAndGet();
        } catch (Throwable e) {
            LOG.error("The snowpack's step failed", e);
        } finally {
            long ns = System.nanoTime() - t0;
            if (hourly) {
                passes++;
                passNs += ns;
                passMostNs = Math.max(passMostNs, ns);
                passNodes = done;
            }
            BUSY.compareAndSet(world, 0);   // (another number: it is the next world's by now)
        }
    }

    private static SnowNode.Sky sky(SnowTime t) {
        return (x, z, out) -> SnowWeather.sky(x, z, t.clock(), t.gameTime(), out);
    }

    private static void save(SnowNode n, SnowpackData d) {
        if (n == null || d == null) return;
        SnowNode.View v = n.view();
        if (v == null) return;
        d.put(key(n.i, n.j), snowy(v) ? n.pack() : null);
    }

    private static boolean snowy(SnowNode.View v) {
        for (float w : v.swe()) if (w > 0f) return true;
        return false;
    }

    // ------------------------------------------------------------------
    // Points
    // ------------------------------------------------------------------

    static long key(int i, int j) {
        return (long) i << 32 | j & 0xffffffffL;
    }

    /** The point of a key, made (from the save where it is known) when missing; null while its climate is not solved. */
    private static SnowNode node(long key, long gameTime, int world, SnowpackData d) {
        SnowNode n = NODES.get(key);
        if (n == null) {
            int i = (int) (key >> 32), j = (int) key;
            WeatherModel.Place p = SnowWeather.place((i + 0.5) * SnowNode.SPACING_M, (j + 0.5) * SnowNode.SPACING_M);
            if (p == null) return null;
            SnowNode made = new SnowNode(i, j, p);
            SnowNode.Saved s = d == null ? null : d.get(key);
            if (s != null) made.unpack(s);
            if (NODES.size() >= NODES_MAX) shrink(d);
            n = WorldCaches.putIfAbsent(NODES, key, made, world);
        }
        n.used = Math.max(n.used, gameTime);
        return n;
    }

    /** Lets a quarter of the points go, the longest unused first. */
    private static void shrink(SnowpackData d) {
        List<SnowNode> all = new ArrayList<>(NODES.values());
        all.sort(java.util.Comparator.comparingLong(a -> a.used));
        for (int q = 0; q < all.size() / 4; q++) {
            save(all.get(q), d);
            NODES.remove(key(all.get(q).i, all.get(q).j), all.get(q));
        }
    }

    /**
     * The snow around world metres (xM, zM) for heights {@code lo..hi} (m).
     *
     * @param compute work out here what is missing (world generation's threads); otherwise it is asked for and comes with
     *                a later {@link #epoch}
     * @return null while nothing is known here
     */
    static SnowField field(double xM, double zM, float lo, float hi, boolean compute) {
        int world = WorldCaches.number();
        SnowTime t = now;
        SnowpackData d = data;
        if (!on || t == null) return null;
        int k0 = SnowNode.bandBelow(lo), k1 = Math.min(SnowNode.K_MAX, SnowNode.bandBelow(hi) + 1);
        double u = xM / SnowNode.SPACING_M - 0.5, v = zM / SnowNode.SPACING_M - 0.5;
        int i0 = (int) Math.floor(u), j0 = (int) Math.floor(v);
        double fu = u - i0, fv = v - j0;
        SnowNode.View[] pic = new SnowNode.View[4];
        double[] w = new double[4];
        WeatherModel m = compute ? SnowWeather.model() : null;
        for (int q = 0; q < 4; q++) {
            int i = i0 + (q & 1), j = j0 + (q >> 1);
            w[q] = ((q & 1) == 0 ? 1 - fu : fu) * ((q >> 1) == 0 ? 1 - fv : fv);
            long key = key(i, j);
            SnowNode n = NODES.get(key);
            SnowNode.View p = n == null ? null : n.view();
            if (n != null) n.used = Math.max(n.used, t.gameTime());
            if (p != null && p.has(k0, k1) && t.hour() - p.hour() <= 2) {
                pic[q] = p;
            } else if (compute && m != null) {
                n = node(key, t.gameTime(), world, d);
                if (n != null) pic[q] = n.bring(m, t, k0, k1, sky(t));
                else want(key, k0, k1);
            } else {
                want(key, k0, k1);
                return null;   // all four or none: the picture must not change when the rest comes
            }
        }
        return SnowField.blend(pic, w, k0, k1);
    }

    private static void want(long key, int k0, int k1) {
        WANTED.merge(key, k0 << 16 | k1, (a, b) -> Math.min(a >> 16, b >> 16) << 16 | Math.max(a & 0xffff, b & 0xffff));
    }

    static int epoch() {
        return EPOCH.get();
    }

    static SnowTime now() {
        return now;
    }

    // ------------------------------------------------------------------
    // For the rest of the mod
    // ------------------------------------------------------------------

    /** The snow on the ground, from whichever model runs; {@link SnowSource#NONE} when none does. */
    public static SnowSource source() {
        return SnowWeather.physical() ? PHYSICAL : on ? SOURCE : SnowSource.NONE;
    }

    private static boolean sample(double xM, double zM, double altitudeM, SnowSource.Snow out) {
        out.clear();
        SnowTime t = now;
        if (!on || t == null) return false;
        double u = xM / SnowNode.SPACING_M - 0.5, v = zM / SnowNode.SPACING_M - 0.5;
        int i0 = (int) Math.floor(u), j0 = (int) Math.floor(v), k = SnowNode.bandBelow(altitudeM);
        double fu = u - i0, fv = v - j0, fk = Math.max(0, Math.min(1, altitudeM / SnowNode.BAND_M - k)), ws = 0;
        double depth = 0, swe = 0, cover = 0, melt = 0;
        for (int q = 0; q < 4; q++) {
            long key = key(i0 + (q & 1), j0 + (q >> 1));
            SnowNode n = NODES.get(key);
            SnowNode.View p = n == null ? null : n.view();
            if (p == null || !p.has(k, k + 1)) {
                want(key, k, k + 1);
                continue;
            }
            n.used = Math.max(n.used, t.gameTime());
            double w = ((q & 1) == 0 ? 1 - fu : fu) * ((q >> 1) == 0 ? 1 - fv : fv);
            ws += w;
            for (int b = 0; b <= 1; b++) {
                int at = (k - p.k0() + b) * SnowBand.KINDS + SnowBand.LEVEL;
                double wk = w * (b == 0 ? 1 - fk : fk);
                depth += wk * p.depth()[at];
                swe += wk * p.swe()[at];
                cover += wk * p.cover()[at];
                if (p.swe()[at] > 0f) melt += wk * p.melt()[at];
            }
        }
        if (ws <= 1e-6) return false;
        out.depthM = (float) (depth / ws);
        out.sweMm = (float) (swe / ws);
        out.cover = (float) (cover / ws);
        out.meltMmH = (float) (melt / ws);
        return true;
    }

    /** One line for {@code /td-weather}: how much runs and what it costs. */
    public static String status() {
        if (!on) return "snowpack: off";
        long p = Math.max(1, passes);
        return String.format(java.util.Locale.ROOT, "snowpack: %d points (%d in the last hour's step, %.2f ms on its thread, "
                + "most %.2f), %s", NODES.size(), passNodes, passNs / 1e6 / p, passMostNs / 1e6, SnowBlocks.status());
    }
}
