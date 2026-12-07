package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.weather.core.ConvCell;
import com.github.xandergos.terraindiffusionmc.weather.core.Grid2;
import com.github.xandergos.terraindiffusionmc.weather.core.MicroClimate;
import com.github.xandergos.terraindiffusionmc.weather.core.MicroField;
import com.github.xandergos.terraindiffusionmc.weather.core.MicroSample;
import com.github.xandergos.terraindiffusionmc.weather.core.RegionalSample;
import com.github.xandergos.terraindiffusionmc.weather.core.RegionalView;
import com.github.xandergos.terraindiffusionmc.weather.core.Stubs;
import com.github.xandergos.terraindiffusionmc.weather.core.TerrainIndices;
import com.github.xandergos.terraindiffusionmc.weather.core.WeatherTime;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The micro-climate engine (FINAL_ATMOSPHERE §6, §10.5): 5×5 MicroTerrain tiles of 32×32 fine cells around every
 * player, stepped every 100 ticks on {@code td-weather-grid} over the regional view (the legacy weather laid over the
 * stub while there is no physical view), published as a {@link MicroField} of source 1. Runs, and publishes, only with
 * {@code weather.micro = diagnostic}; with {@code off} (the default) it does nothing and the field stays the stub.
 * Owner WP3.
 */
final class MicroEngine implements WeatherRuntime.Engine {
    static final MicroEngine INSTANCE = new MicroEngine();
    private static final Logger LOG = LoggerFactory.getLogger(MicroEngine.class);

    /** Ticks between steps (the slew limit is 2 K per step), tiles around a player (±2 = 5×5), builds per step. */
    static final int STEP_TICKS = 100, RADIUS_TILES = 2, BUILDS_PER_STEP = 3;
    /** Seconds before an unused tile is dropped, and before a tile with coarse cells is rebuilt from model tiles. */
    static final double EVICT_S = 60.0, REBUILD_S = 30.0;

    private final AtomicBoolean busy = new AtomicBoolean();
    // td-weather-grid only
    private final Map<Long, Entry> tiles = new HashMap<>();
    private double lastSec = Double.NaN;
    private int cellBlocks;
    private double mpb;
    private long generation;
    private boolean respin;
    // server thread
    private boolean published;
    /** False after stop() or with weather.micro off, so a step still queued does not publish again. */
    private volatile boolean enabled;

    private static final class Entry {
        final int tx, tz;
        TerrainIndices.Tile tile;
        final MicroClimate.State work;
        final MicroClimate.State[] pub = new MicroClimate.State[2];
        int flip, coarse;
        double builtAt, usedAt;

        Entry(int tx, int tz, TerrainIndices.Tile tile, Grid2 grid, int coarse, double now) {
            this.tx = tx;
            this.tz = tz;
            this.tile = tile;
            this.work = new MicroClimate.State(grid);
            this.pub[0] = new MicroClimate.State(grid);
            this.pub[1] = new MicroClimate.State(grid);
            this.coarse = coarse;
            this.builtAt = now;
            this.usedAt = now;
        }
    }

    private MicroEngine() {}

    @Override
    public void tick(ServerLevel level, WeatherTime time) {
        long gt = level.getGameTime();
        if (gt % STEP_TICKS != 0) return;
        if (WeatherConfig.micro() != WeatherConfig.Micro.DIAGNOSTIC) {
            enabled = false;
            if (published) {
                published = false;
                WeatherRuntime.setMicro(null);
                WeatherGridService.execute(this::clearTiles);
            }
            return;
        }
        if (!busy.compareAndSet(false, true)) return;
        List<double[]> players = new ArrayList<>();
        for (ServerPlayer p : level.players()) players.add(new double[]{p.getX(), p.getZ()});
        long clock = time.clock(), tick = gt;
        double sec = time.seconds();
        float day = WeatherService.dayPhase(level);
        double m = WeatherService.metresPerBlock();
        published = true;
        enabled = true;
        WeatherGridService.execute(() -> {
            try {
                run(players, clock, tick, day, sec, m);
            } catch (Throwable t) {
                LOG.warn("Micro-climate step failed", t);
            } finally {
                busy.set(false);
            }
        });
    }

    @Override
    public void clockJump(double fromSec, double toSec) {
        respin = true;   // read on td-weather-grid at the next step: the pools re-spin from tonight's sunset
    }

    @Override
    public void stop() {
        enabled = false;
        published = false;
        WeatherRuntime.setMicro(null);
        WeatherGridService.execute(this::clearTiles);
    }

    private void clearTiles() {
        tiles.clear();
        lastSec = Double.NaN;
    }

    /** One step on td-weather-grid. */
    private void run(List<double[]> players, long clock, long tick, float day, double sec, double m) {
        int cb = com.github.xandergos.terraindiffusionmc.weather.core.TerrainIndices.cellBlocks(m);
        if (cb != cellBlocks || m != mpb) {
            tiles.clear();
            cellBlocks = cb;
            mpb = m;
            lastSec = Double.NaN;
        }
        double dt = Double.isNaN(lastSec) ? 0.0 : Math.max(0.0, Math.min(60.0, sec - lastSec));
        lastSec = sec;
        if (respin) {
            respin = false;
            for (Entry e : tiles.values()) e.work.started = false;
        }
        // the tiles wanted, nearest first
        int tileBlocks = MicroTerrain.TILE * cb;
        List<long[]> wanted = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (double[] p : players) {
            int ptx = Math.floorDiv((int) Math.floor(p[0]), tileBlocks), ptz = Math.floorDiv((int) Math.floor(p[1]), tileBlocks);
            for (int dz = -RADIUS_TILES; dz <= RADIUS_TILES; dz++)
                for (int dx = -RADIUS_TILES; dx <= RADIUS_TILES; dx++) {
                    long key = key(ptx + dx, ptz + dz);
                    if (seen.add(key)) wanted.add(new long[]{ptx + dx, ptz + dz, dx * dx + dz * dz});
                }
        }
        wanted.sort((a, b) -> Long.compare(a[2], b[2]));
        int builds = 0;
        boolean rebuilt = false;
        for (long[] w : wanted) {
            long key = key((int) w[0], (int) w[1]);
            Entry e = tiles.get(key);
            if (e == null && builds < BUILDS_PER_STEP) {
                builds++;
                e = build((int) w[0], (int) w[1], cb, m, sec, null);
                if (e != null) tiles.put(key, e);
            } else if (e != null && e.coarse > 0 && !rebuilt && sec - e.builtAt > REBUILD_S) {
                rebuilt = true;
                build(e.tx, e.tz, cb, m, sec, e);
            }
            if (e != null) e.usedAt = sec;
        }
        tiles.values().removeIf(e -> sec - e.usedAt > EVICT_S);
        if (tiles.isEmpty()) {
            if (enabled) WeatherRuntime.setMicro(null);
            return;
        }
        // step every tile, then the zero-mean rule and the slew over all of them
        RegionalView view = new LegacyAwareView(WeatherRuntime.regional(), tick, day, m);
        List<MicroClimate.State> states = new ArrayList<>(tiles.size());
        for (Entry e : tiles.values()) {
            MicroClimate.stepLocal(e.tile, e.work, view, clock, sec, dt);
            states.add(e.work);
        }
        MicroClimate.finish(states, dt);
        if (!enabled) return;
        generation++;
        Map<Long, Published.Tile> snap = new HashMap<>(tiles.size() * 2);
        for (Map.Entry<Long, Entry> me : tiles.entrySet()) {
            Entry e = me.getValue();
            e.work.generation = generation;
            e.flip ^= 1;
            MicroClimate.State out = e.pub[e.flip];
            e.work.copyOutputsTo(out);
            snap.put(me.getKey(), new Published.Tile(e.tile, out));
        }
        WeatherRuntime.setMicro(new Published(snap, generation, cb * m, MicroTerrain.TILE * cb * m, tick, day));
    }

    /** Builds (or rebuilds in place, keeping the state) the indices of tile (tx, tz); null when the ground is unknown. */
    private static Entry build(int tx, int tz, int cb, double m, double now, Entry into) {
        MicroTerrain.Built b = MicroTerrain.input(tx, tz, cb, m);
        if (b == null) return into;
        Grid2 grid = MicroTerrain.tileGrid(tx, tz, cb, m);
        TerrainIndices.Tile tile = new TerrainIndices.Tile(grid);
        TerrainIndices.build(b.input(), tile);
        if (into == null) return new Entry(tx, tz, tile, grid, b.coarseCells(), now);
        into.tile = tile;
        into.coarse = b.coarseCells();
        into.builtAt = now;
        return into;
    }

    static long key(int tx, int tz) {
        return ((long) tx << 32) ^ (tz & 0xffffffffL);
    }

    /** The regional view as the pages see it: the view's samples, or the legacy weather over the stub (source 3). */
    static final class LegacyAwareView implements RegionalView {
        private final RegionalView view;
        private final long tick;
        private final float day;
        private final double mpb;
        private final ThreadLocal<float[]> scratch = ThreadLocal.withInitial(ClientPages.Column::blank);

        LegacyAwareView(RegionalView view, long tick, float day, double mpb) {
            this.view = view;
            this.tick = tick;
            this.day = day;
            this.mpb = mpb;
        }

        public int source() { return view.source(); }
        public long generation() { return view.generation(); }
        public double weatherTime() { return view.weatherTime(); }
        public boolean covers(double xM, double zM) { return view.covers(xM, zM); }
        public List<ConvCell> cells(double xM, double zM, double radiusM) { return view.cells(xM, zM, radiusM); }

        public void sample(double xM, double zM, RegionalSample out) {
            WeatherGridService.regional(view, xM / mpb, zM / mpb, tick, day, out, scratch.get());
        }
    }

    /** The published field: immutable map of tiles with their published (double-buffered) states. Any thread. */
    static final class Published implements MicroField {
        record Tile(TerrainIndices.Tile tile, MicroClimate.State state) {}

        private final Map<Long, Tile> tiles;
        private final long generation;
        private final double cellM, tileM;
        private final RegionalView view;
        private final ThreadLocal<RegionalSample> scratch = ThreadLocal.withInitial(RegionalSample::new);

        Published(Map<Long, Tile> tiles, long generation, double cellM, double tileM, long tick, float day) {
            this.tiles = tiles;
            this.generation = generation;
            this.cellM = cellM;
            this.tileM = tileM;
            this.view = new LegacyAwareView(WeatherRuntime.regional(), tick, day, WeatherService.metresPerBlock());
        }

        private Tile at(double xM, double zM) {
            return tiles.get(key((int) Math.floor(xM / tileM), (int) Math.floor(zM / tileM)));
        }

        public int source() { return 1; }
        public long generation() { return generation; }

        public boolean covers(double xM, double zM) {
            Tile t = at(xM, zM);
            return t != null && t.state().started;
        }

        public void sample(double xM, double zM, MicroSample out) {
            Tile t = at(xM, zM);
            if (t == null) {
                Stubs.neutral(out);
                return;
            }
            RegionalSample r = scratch.get();
            view.sample(xM, zM, r);
            MicroClimate.sample(t.tile(), t.state(), r, WeatherRuntime.time().clock(), xM, zM, out);
        }

        public byte waterKind(int bx, int bz) {
            return MicroTerrain.waterKindAt(bx, bz);
        }
    }
}
