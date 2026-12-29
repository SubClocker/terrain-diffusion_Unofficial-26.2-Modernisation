package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;
import com.github.xandergos.terraindiffusionmc.infinitetensor.FloatTensor;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.WorldRivers;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The world's own rivers for the explorer: where they run, how much water they carry and how wide they are, worked out
 * area by area on the explorer's own thread.
 *
 * <h2>The same rivers as the game's</h2>
 * The game lays its rivers along one drainage network ({@link HydroNetwork}, cells of 7.68 km), whose every value is a
 * function of the seed and the cell alone. This class holds a second copy of that network, fed with the same coarse
 * terrain, so what it finds is what the game carves: a cell's discharge counts its whole basin, and the river's width and
 * depth follow from it as in the world ({@link HydroNetwork#width}, {@link HydroNetwork#depth}).
 *
 * <h2>Never in the game's way</h2>
 * The game's copy of the network may only be used on the terrain pipeline's one thread, where a question about a large
 * river can take minutes (the terrain of its whole basin has to be made first) while the game's own ground waits. Here
 * only the coarse terrain itself comes from the pipeline, one window of the coarse model at a time and queued among the
 * game's tiles ({@link LocalTerrainProvider#getHydroCoarse}). All the rest runs on one low-priority thread of the
 * explorer. When the network needs terrain that is not here yet it stops ({@link Missing}); the pieces are fetched one by
 * one and the step is taken again, going on from what it had worked out.
 *
 * <h2>What is kept</h2>
 * Blocks of {@value #B} x {@value #B} finished cells ({@link Block}), and the coarse terrain they were made from, in memory
 * and with the explorer's tiles on disk ({@link ExplorerTileStore}): an area is worked out once.
 *
 * <h2>Where the land is made</h2>
 * The network knows a river's place to a cell. Once a cell's ground is finished, the terrain tells how its rivers lie there,
 * and which of them it does not have ({@link ExplorerCourses}): the lines shown follow that. How long a river is, what it
 * carries and which one is found stay the network's.
 */
final class ExplorerRivers {
    private ExplorerRivers() {}

    private static final Logger LOG = LoggerFactory.getLogger(ExplorerRivers.class);

    /** Cells per side of a block of finished cells. */
    static final int B = 32;
    /** Cells per side of a piece of coarse terrain: the spacing of the coarse model's windows. */
    private static final int W = 48;
    /** Cells around a block that the network reads to find its drainage. */
    private static final int EDGE = 24;
    /** Channels of the coarse terrain. */
    private static final int CH = 7;
    /** The directions water takes between cells ({@link HydroNetwork}: to the four sharing an edge). */
    static final int[] FLOW = {1, 3, 4, 6};
    /** Blocks of finished cells held in memory (9 KB each). */
    private static final int MAX_BLOCKS = 4096;
    /** Pieces of coarse terrain held in memory (64 KB each). */
    private static final int MAX_COARSE = 384;
    /** The worker's thread ends, and the network's working memory is given back, after this long (ms) without work. */
    private static final long IDLE_MS = 60_000;

    // =========================================================================
    // What is known of the world
    // =========================================================================

    /** Coarse terrain the network asked for is not here yet. */
    private static final class Missing extends RuntimeException {
        final List<Long> pieces;

        Missing(List<Long> pieces) {
            super(null, null, false, false);
            this.pieces = pieces;
        }
    }

    static long key(int a, int b) {
        return ((long) a << 32) ^ (b & 0xffffffffL);
    }

    static int hi(long k) {
        return (int) (k >> 32);
    }

    static int lo(long k) {
        return (int) k;
    }

    /** {@value #B} x {@value #B} finished cells, row-major. Never changes once published. */
    static final class Block {
        final int a, b;
        /** The way the water leaves (index into {@link HydroNetwork#DI}), -1 none. */
        final byte[] dir = new byte[B * B];
        /** {@link HydroNetwork}'s SEA, LAKE, ENDORHEIC and RIVER. */
        final byte[] flags = new byte[B * B];
        /** Strahler order of river cells in the world's own network. */
        final byte[] order = new byte[B * B];
        /** Discharge (m3/s). */
        final float[] q = new float[B * B];
        /** Level (m) of the valley floor, or of the water that fills it. */
        final short[] level = new short[B * B];
        /** When it was finished, counted in blocks ({@link Atlas#rev}). */
        int rev;
        /** Cells worked out so far. The worker's alone. */
        private int made;

        Block(int a, int b) {
            this.a = a;
            this.b = b;
        }

        boolean river(int k) {
            return (flags[k] & HydroNetwork.RIVER) != 0 && (flags[k] & HydroNetwork.SEA) == 0;
        }

        byte[] bytes() {
            ByteBuffer o = ByteBuffer.allocate(B * B * 9).order(ByteOrder.LITTLE_ENDIAN);
            o.put(dir).put(flags).put(order);
            for (float v : q) o.putFloat(v);
            for (short v : level) o.putShort(v);
            return o.array();
        }

        static Block of(int a, int b, byte[] data) {
            if (data == null || data.length != B * B * 9) return null;
            Block k = new Block(a, b);
            ByteBuffer in = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
            in.get(k.dir).get(k.flags).get(k.order);
            for (int i = 0; i < B * B; i++) k.q[i] = in.getFloat();
            for (int i = 0; i < B * B; i++) k.level[i] = in.getShort();
            return k;
        }
    }

    /** One cell of the network, from a finished block or the network itself. */
    record Node(int dir, int flags, float q) {
        boolean river() {
            return (flags & HydroNetwork.RIVER) != 0 && (flags & HydroNetwork.SEA) == 0;
        }

        boolean is(int f) {
            return (flags & f) != 0;
        }
    }

    /** Where the coarse terrain comes from: the terrain pipeline ({@link LocalTerrainProvider#getHydroCoarse}). */
    interface Input {
        FloatTensor get(int ci0, int cj0, int ci1, int cj1) throws Exception;
    }

    /** The rivers of one world, as far as they are known. */
    static final class Atlas {
        final String key;
        final long seed;
        final boolean planet;
        final int scale;
        /** Blocks per cell; kilometres per cell. */
        final double cs, cellKm;
        /** The number of the last block finished or read back. */
        volatile int rev;
        /** Runs of the coarse model asked for so far, and the time they took with their wait (ms). */
        volatile int runs;
        volatile long runMs;

        private final Map<Long, Block> blocks = new LinkedHashMap<>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Long, Block> e) {
                return size() > MAX_BLOCKS;
            }
        };
        /** Blocks known not to be on disk. */
        private final Set<Long> absent = new HashSet<>();

        // ---- the worker's alone
        private final Input input;
        private final HydroNetwork net;
        private final Map<Long, float[]> coarse = new LinkedHashMap<>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Long, float[]> e) {
                return size() > MAX_COARSE;
            }
        };
        /** Windows of the coarse model the pipeline has made for us and most likely still holds. */
        private final Set<Long> warm = Collections.newSetFromMap(new LinkedHashMap<>(64, 0.75f, false) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Long, Boolean> e) {
                return size() > 600;
            }
        });
        private final Map<Long, Byte> orders = new HashMap<>();
        /** The largest river cell near the mouth of a river of the planet's map, by its feature id; {@link Long#MIN_VALUE}: none. */
        private final Map<String, Long> atMouth = new HashMap<>();
        /** The river of the planet's map whose name a river of the world takes, by its {@link River#source}. */
        final Map<Long, ExplorerFeatures.River> featured = new java.util.concurrent.ConcurrentHashMap<>();
        /** The blocks being worked out, one of each task that has to wait for terrain on the way. */
        private final Map<Long, Block> making = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Long, Block> e) {
                return size() > 8;
            }
        };

        Atlas(String key) {
            this(key, LocalTerrainProvider.getSeed(), WorldPlanet.active(), WorldScaleManager.getCurrentScale(), LocalTerrainProvider::getHydroCoarse);
        }

        Atlas(String key, long seed, boolean planet, int scale, Input input) {
            this.key = key;
            this.seed = seed;
            this.planet = planet;
            this.scale = scale;
            this.input = input;
            cs = (double) HydroNetwork.CELL * scale;
            cellKm = HydroNetwork.CELL * WorldPipelineModelConfig.nativeResolution() / 1000.0;
            net = new HydroNetwork(this::slice, seed);
        }

        boolean current() {
            return key.equals(ExplorerTiles.worldKey());
        }

        // ---- places

        /** The column of the one copy of a planet's cells that is kept (-half to half way round). */
        int wrap(int cj) {
            return planet ? WorldPlanet.wrap(cj, WorldPlanet.PERIOD_CELLS) : cj;
        }

        int wrapBlock(int b) {
            return planet ? WorldPlanet.wrap(b, WorldPlanet.PERIOD_CELLS / B) : b;
        }

        /** Whether row ci lies on the planet (between its poles); every row of an endless world does. */
        boolean onWorld(int ci) {
            return !planet || ci >= -WorldPlanet.POLE_CELLS && ci < WorldPlanet.POLE_CELLS;
        }

        long blockX(int cj) {
            return Math.round((cj + 0.5) * cs);
        }

        long blockZ(int ci) {
            return Math.round((ci + 0.5) * cs);
        }

        /** Kilometres of a step from cell (ci, .) in direction d: on a planet true to the ground at that latitude. */
        double stepKm(int ci, int d) {
            double lat = planet ? WorldPlanet.areaWeight(WorldPlanet.latitudeDeg((ci + 0.5) * cs)) : 1.0;
            return Math.hypot(HydroNetwork.DJ[d] * cellKm * lat, HydroNetwork.DI[d] * cellKm);
        }

        // ---- finished blocks (any thread)

        /** A finished block (b as {@link #wrapBlock} gives it), or null when it is not known yet. Never computes. */
        Block peek(int a, int b) {
            long k = key(a, b);
            synchronized (blocks) {
                Block r = blocks.get(k);
                if (r != null) return r;
                if (absent.contains(k)) return null;
            }
            Block r = Block.of(a, b, ExplorerTileStore.get(key, "r:" + a + ":" + b));
            synchronized (blocks) {
                Block now = blocks.get(k);
                if (now != null) return now;
                if (r == null) {
                    if (absent.size() > 100_000) absent.clear();
                    absent.add(k);
                    return null;
                }
                r.rev = ++rev;
                blocks.put(k, r);
                return r;
            }
        }

        private void publish(Block r) {
            long k = key(r.a, r.b);
            synchronized (blocks) {
                absent.remove(k);
                r.rev = ++rev;
                blocks.put(k, r);
            }
            ExplorerTileStore.put(key, "r:" + r.a + ":" + r.b, r.bytes());
        }

        private boolean keptRead;

        /** Reads the finished blocks on disk back, once (for the whole-world views). */
        void readKept() {
            synchronized (this) {
                if (keptRead) return;
                keptRead = true;
            }
            int n = 0;
            for (int[] p : ExplorerTileStore.list(key, 'r')) if (n++ < MAX_BLOCKS / 2) peek(p[0], p[1]);
        }

        /** The blocks in memory. */
        List<Block> held() {
            synchronized (blocks) {
                return new ArrayList<>(blocks.values());
            }
        }

        // ---- the network (worker only)

        /** The network's view of the coarse terrain, put together from the pieces held; {@link Missing} names the rest. */
        private FloatTensor slice(int ci0, int cj0, int ci1, int cj1) {
            int h = ci1 - ci0, w = cj1 - cj0;
            int p0 = Math.floorDiv(ci0, W), p1 = Math.floorDiv(ci1 - 1, W), s0 = Math.floorDiv(cj0, W), s1 = Math.floorDiv(cj1 - 1, W);
            List<Long> gone = null;
            for (int p = p0; p <= p1; p++) for (int s = s0; s <= s1; s++) {
                long k = key(p, wrapPiece(s));
                if (!coarse.containsKey(k)) {
                    if (gone == null) gone = new ArrayList<>();
                    if (!gone.contains(k)) gone.add(k);
                }
            }
            if (gone != null) throw new Missing(gone);
            FloatTensor out = new FloatTensor(new int[]{CH, h, w});
            for (int p = p0; p <= p1; p++) for (int s = s0; s <= s1; s++) {
                float[] src = coarse.get(key(p, wrapPiece(s)));
                int r0 = Math.max(ci0, p * W), r1 = Math.min(ci1, (p + 1) * W), c0 = Math.max(cj0, s * W), c1 = Math.min(cj1, (s + 1) * W);
                for (int ch = 0; ch < CH; ch++)
                    for (int r = r0; r < r1; r++)
                        System.arraycopy(src, (ch * W + r - p * W) * W + c0 - s * W, out.data, (ch * h + r - ci0) * w + c0 - cj0, c1 - c0);
            }
            return out;
        }

        private int wrapPiece(int s) {
            return planet ? WorldPlanet.wrap(s, WorldPlanet.PERIOD_CELLS / W) : s;
        }

        /** Whether piece k of the coarse terrain is here, from disk if it is kept there. */
        private boolean have(long k) {
            if (coarse.containsKey(k)) return true;
            int p = hi(k), s = lo(k);
            byte[] kept = ExplorerTileStore.get(key, "w:" + p + ":" + s);
            if (kept != null && kept.length == CH * W * W * 4) {
                float[] f = new float[CH * W * W];
                ByteBuffer.wrap(kept).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(f);
                coarse.put(k, f);
                return true;
            }
            return false;
        }

        /**
         * One step towards piece k of the coarse terrain, which is not here: one run of the coarse model. A piece takes four
         * windows of the model, three of them shared with the pieces beside it.
         */
        private Ask ask(long k) {
            int p = hi(k), s = lo(k);
            List<int[]> cold = new ArrayList<>();
            for (int a = p - 1; a <= p; a++) for (int b = s - 1; b <= s; b++) if (!warm.contains(key(a, wrapPiece(b)))) cold.add(new int[]{a, b});
            if (cold.size() > 1) {   // a cell only this window covers: the model runs once
                int[] c = cold.get(0);
                int ci = c[0] * W + 24, cj = c[1] * W + 24;
                return new Ask(this, k, false, List.of(key(c[0], wrapPiece(c[1]))), new int[]{ci, cj, ci + 1, cj + 1});
            }
            List<Long> runs = new ArrayList<>();
            for (int[] c : cold) runs.add(key(c[0], wrapPiece(c[1])));
            return new Ask(this, k, true, runs, new int[]{p * W, s * W, (p + 1) * W, (s + 1) * W});
        }

        /** Takes in the terrain asked for. */
        private void take(Ask q) {
            warm.addAll(q.windows);
            if (!q.windows.isEmpty()) {
                runs++;
                runMs += q.ms;
            }
            if (!q.whole) return;
            float[] f = java.util.Arrays.copyOf(q.got.data, CH * W * W);
            coarse.put(q.piece, f);
            ByteBuffer o = ByteBuffer.allocate(f.length * 4).order(ByteOrder.LITTLE_ENDIAN);
            o.asFloatBuffer().put(f);
            ExplorerTileStore.put(key, "w:" + hi(q.piece) + ":" + lo(q.piece), o.array());
        }

        /**
         * Runs of the coarse model that these blocks (b not wrapped) still need at least. The network works a block out with
         * the blocks around it, from which water can come, and {@link #EDGE} cells more.
         */
        private int land(List<int[]> areas) {
            Set<Long> cold = new HashSet<>(), seen = new HashSet<>();
            int n = 0, most = 300;
            for (int[] p : areas) {
                if (n++ == most) break;
                if (peek(p[0], wrapBlock(p[1])) != null) continue;
                for (int i = Math.floorDiv((p[0] - 1) * B - EDGE, W); i <= Math.floorDiv((p[0] + 2) * B + EDGE - 1, W); i++)
                    for (int j = Math.floorDiv((p[1] - 1) * B - EDGE, W); j <= Math.floorDiv((p[1] + 2) * B + EDGE - 1, W); j++) {
                        long k = key(i, wrapPiece(j));
                        if (!seen.add(k) || coarse.containsKey(k) || ExplorerTileStore.has(key, "w:" + i + ":" + wrapPiece(j))) continue;
                        for (int a = i - 1; a <= i; a++) for (int b = j - 1; b <= j; b++) {
                            long w = key(a, wrapPiece(b));
                            if (!warm.contains(w)) cold.add(w);
                        }
                    }
            }
            return areas.size() > most ? (int) Math.min(1_000_000, (long) cold.size() * areas.size() / most) : cold.size();
        }

        private Node node(int ci, int cj) {
            int j = wrap(cj), a = Math.floorDiv(ci, B), b = Math.floorDiv(j, B);
            Block k = peek(a, b);
            if (k != null) {
                int i = (ci - a * B) * B + j - b * B;
                return new Node(k.dir[i], k.flags[i], k.q[i]);
            }
            HydroNetwork.Cell c = net.cell(ci, j);
            return new Node(c.dir(), c.flags(), c.discharge());
        }

        /** The river cell of largest discharge that drains into cell (ci, cj), or null: the way up the main stem. */
        private int[] mainDonor(int ci, int cj) {
            int[] best = null;
            float bq = -1;
            for (int d : FLOW) {
                int i = ci - HydroNetwork.DI[d], j = wrap(cj - HydroNetwork.DJ[d]);
                Node n = node(i, j);
                if (n.dir != d || !n.river()) continue;
                if (n.q > bq || n.q == bq && key(i, j) < key(best[0], best[1])) {
                    bq = n.q;
                    best = new int[]{i, j};
                }
            }
            return best;
        }

        /** Strahler's order of a river cell: 1 at its sources, one more where two rivers of the same order meet. */
        private int order(int ci, int cj) {
            Byte known = orders.get(key(ci, cj));
            if (known != null) return known;
            if (orders.size() > 2_000_000) orders.clear();
            ArrayDeque<Long> stack = new ArrayDeque<>();
            stack.push(key(ci, cj));
            Set<Long> open = new HashSet<>();
            while (!stack.isEmpty()) {
                long k = stack.peek();
                int i = hi(k), j = lo(k), max = 0, n = 0;
                boolean ready = true;
                open.add(k);
                for (int d : FLOW) {
                    int di = i - HydroNetwork.DI[d], dj = wrap(j - HydroNetwork.DJ[d]);
                    Node o = node(di, dj);
                    if (o.dir != d || !o.river()) continue;
                    long ok = key(di, dj);
                    Byte v = orders.get(ok);
                    if (v == null) {
                        if (open.contains(ok)) continue;   // a loop of receivers: opened at its outlet, never followed round
                        stack.push(ok);
                        ready = false;
                        continue;
                    }
                    if (v > max) { max = v; n = 1; } else if (v == max) n++;
                }
                if (!ready) continue;
                stack.pop();
                open.remove(k);
                orders.put(k, (byte) Math.min(20, max == 0 ? 1 : n >= 2 ? max + 1 : max));
            }
            return orders.get(key(ci, cj));
        }

        /** Works out block (a, b), b wrapped; {@link Missing} when terrain has to be fetched first. */
        private Block make(int a, int b) {
            Block r = peek(a, b);
            if (r != null) return r;
            r = making.computeIfAbsent(key(a, b), k -> new Block(a, b));
            for (; r.made < B * B; r.made++) {
                int k = r.made, ci = a * B + k / B, cj = b * B + k % B;
                if (!onWorld(ci)) {
                    r.dir[k] = -1;
                    r.flags[k] = HydroNetwork.SEA;
                    continue;
                }
                HydroNetwork.Cell c = net.cell(ci, cj);
                r.dir[k] = (byte) c.dir();
                r.flags[k] = (byte) (c.flags() & (HydroNetwork.SEA | HydroNetwork.LAKE | HydroNetwork.ENDORHEIC | HydroNetwork.RIVER));
                r.q[k] = c.discharge();
                r.level[k] = (short) Math.max(-32768, Math.min(32767, Math.round(c.level())));
                if (r.river(k)) r.order[k] = (byte) order(ci, cj);
            }
            making.remove(key(a, b));
            publish(r);
            return r;
        }

        /** Gives back the working memory (what is finished stays). */
        private void rest() {
            net.clear();
            coarse.clear();
            warm.clear();
            orders.clear();
            atMouth.clear();
            making.clear();
        }
    }

    private static volatile Atlas atlas;

    /** The rivers of the open world, or null when it has none. */
    static Atlas atlas() {
        if (!WorldRivers.enabled()) return null;
        String key = ExplorerTiles.worldKey();
        Atlas a = atlas;
        if (a != null && a.key.equals(key)) return a;
        synchronized (ExplorerRivers.class) {
            a = atlas;
            if (a != null && a.key.equals(key)) return a;
            return atlas = new Atlas(key);
        }
    }

    // =========================================================================
    // The worker
    // =========================================================================

    /** Work for the rivers' thread, taken in small steps so that it can be stopped and more urgent work goes first. */
    private abstract static class Task {
        final Atlas at;
        /** Lower goes first. */
        final int priority;
        volatile boolean stop;
        private final ArrayDeque<Long> missing = new ArrayDeque<>();
        /** Waits for terrain, and when it last had its turn. The worker's alone. */
        private boolean asleep;
        private long turn;
        private Throwable failed;

        Task(Atlas at, int priority) {
            this.at = at;
            this.priority = priority;
        }

        /** Does a small piece of the work; true when all is done. */
        abstract boolean step() throws Exception;

        /** The task has ended: done, stopped (why null) or failed. */
        void ended(String why) {}

        /** Pieces of terrain being waited for. */
        int waiting() {
            return missing.size();
        }
    }

    /** Coarse terrain asked for: made on the terrain pipeline's thread, taken in by the worker. */
    private static final class Ask {
        final Atlas at;
        final long piece;
        /** The piece itself, or only one of its windows made. */
        final boolean whole;
        /** The windows of the coarse model it runs. */
        final List<Long> windows;
        private final int[] box;
        FloatTensor got;
        Throwable failed;
        long ms;
        volatile boolean done;

        Ask(Atlas at, long piece, boolean whole, List<Long> windows, int[] box) {
            this.at = at;
            this.piece = piece;
            this.whole = whole;
            this.windows = windows;
            this.box = box;
        }

        void run() {
            long t0 = System.nanoTime();
            try {
                got = at.input.get(box[0], box[1], box[2], box[3]);
            } catch (Throwable e) {
                failed = e;
            }
            ms = (System.nanoTime() - t0) / 1_000_000;
            synchronized (TASKS) {
                done = true;
                TASKS.notifyAll();
            }
        }
    }

    /** Waits for the terrain asked for, so that the worker does not have to. */
    private static final java.util.concurrent.ThreadPoolExecutor ASKING = new java.util.concurrent.ThreadPoolExecutor(1, 1,
            IDLE_MS, java.util.concurrent.TimeUnit.MILLISECONDS, new java.util.concurrent.LinkedBlockingQueue<>(), r -> {
        Thread t = new Thread(r, "terrain-explorer-rivers-terrain");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    static {
        ASKING.allowCoreThreadTimeOut(true);
    }

    private static final List<Task> TASKS = new ArrayList<>();
    private static Thread worker;

    private static void submit(Task t) {
        synchronized (TASKS) {
            TASKS.add(t);
            if (worker == null) {
                worker = new Thread(ExplorerRivers::work, "terrain-explorer-rivers");
                worker.setDaemon(true);
                worker.setPriority(Thread.MIN_PRIORITY);
                worker.start();
            } else TASKS.notifyAll();
        }
    }

    /** Stops all work (the explorer or the world is closed). */
    static void close() {
        synchronized (TASKS) {
            for (Task t : TASKS) t.stop = true;
            TASKS.notifyAll();
        }
        synchronized (SEARCHES) {
            SEARCHES.clear();
        }
        atlas = null;
        largest = null;
        guess = null;
        view = null;
    }

    /**
     * Takes the tasks step by step: the more urgent first, equally urgent ones in turn. Only one piece of terrain is asked
     * for at a time; a task that waits for it lets the others go on, so what is known already is answered at once.
     */
    private static void work() {
        Atlas last = null;
        Ask asked = null;
        long turns = 0;
        while (true) {
            Task t = null;
            Ask came = null;
            synchronized (TASKS) {
                long until = System.currentTimeMillis() + IDLE_MS;
                while (true) {
                    if (asked != null && asked.done) {
                        came = asked;
                        asked = null;
                        break;
                    }
                    for (Task o : TASKS) {
                        if (o.asleep && !o.stop) continue;
                        if (t == null || o.priority < t.priority || o.priority == t.priority && o.turn < t.turn) t = o;
                    }
                    if (t != null) break;
                    long left = !TASKS.isEmpty() || asked != null ? IDLE_MS : until - System.currentTimeMillis();
                    if (left <= 0) {
                        worker = null;
                        if (last != null) last.rest();
                        return;
                    }
                    try {
                        TASKS.wait(TASKS.isEmpty() ? left : 250);   // one that waits for terrain may be stopped meanwhile
                    } catch (InterruptedException e) {
                        worker = null;
                        return;
                    }
                }
            }
            if (came != null) {
                if (came.failed == null && came.at.current() && came.at == last) came.at.take(came);
                synchronized (TASKS) {
                    for (Task o : TASKS) {
                        o.asleep = false;
                        if (came.failed != null && o.at == came.at && !o.missing.isEmpty() && o.missing.peek() == came.piece) o.failed = came.failed;
                    }
                }
                continue;
            }
            t.turn = ++turns;
            if (last != null && last != t.at) last.rest();
            last = t.at;
            boolean done = false;
            String why = null;
            try {
                if (t.stop) done = true;
                else if (!t.at.current()) {
                    done = true;
                    why = "Another world was opened.";
                } else if (t.failed != null) {
                    throw t.failed;
                } else if (!t.missing.isEmpty()) {
                    long k = t.missing.peek();
                    if (t.at.have(k)) t.missing.poll();
                    else {
                        t.asleep = true;
                        if (asked == null) {
                            asked = t.at.ask(k);
                            ASKING.execute(asked::run);
                        }
                    }
                } else done = t.step();
            } catch (Missing m) {
                t.missing.addAll(m.pieces);
            } catch (Throwable e) {
                LOG.warn("The explorer's river work failed", e);
                done = true;
                why = ExplorerServer.say(e);
            }
            if (done) {
                t.missing.clear();   // it may be taken up again
                t.asleep = false;
                t.failed = null;
                synchronized (TASKS) {
                    TASKS.remove(t);
                }
                try {
                    t.ended(why);
                } catch (RuntimeException e) {
                    LOG.warn("The explorer's river work did not end well", e);
                }
            }
        }
    }

    // =========================================================================
    // Rivers from end to end
    // =========================================================================

    /** A river: one main stem, up its largest branch to the source and down to the sea, a closed basin or a larger river. */
    static final class River {
        /** Cells from the source down, as far as they are known, and what they carry. */
        final List<Long> cells = new ArrayList<>();
        final List<Node> nodes = new ArrayList<>();
        /** Followed to its end. */
        boolean whole;
        /** sea, basin or river (joins a larger one); null while not known. */
        String end;
        /** The cell of the sea or the larger river it runs into. */
        long into = Long.MIN_VALUE;
        double km;
        float largest;
        /** Whether the planet river whose name it takes, if any, was looked for ({@link Atlas#featured}). */
        boolean named;

        long source() { return cells.get(0); }

        long last() { return cells.get(cells.size() - 1); }

        private Node end() { return nodes.get(nodes.size() - 1); }

        /** The river goes on to cell k. */
        private void add(Atlas at, long k, Node n) {
            if (!cells.isEmpty() && end().dir >= 0) km += at.stepKm(hi(last()), end().dir);
            cells.add(k);
            nodes.add(n);
            largest = Math.max(largest, n.q);
        }
    }

    /** Longest river followed (cells): a guard, far beyond any real one. */
    private static final int MAX_CELLS = 20_000;

    /**
     * The river through a cell, up to its source: main stems part the river cells among them, so each cell is on one.
     * Changes nothing when it stops for {@link Missing} terrain.
     */
    private static River riverAt(Atlas at, int ci, int cj, Map<Long, River> owner) {
        List<Long> up = new ArrayList<>();
        List<Node> nodes = new ArrayList<>();
        int[] c = {ci, cj};
        River r = null;
        while (c != null && up.size() < MAX_CELLS) {
            long k = key(c[0], c[1]);
            r = owner.get(k);
            if (r != null) break;
            up.add(k);
            nodes.add(at.node(c[0], c[1]));
            c = at.mainDonor(c[0], c[1]);
        }
        if (r == null) r = new River();
        for (int i = up.size() - 1; i >= 0; i--) {
            r.add(at, up.get(i), nodes.get(i));
            owner.put(up.get(i), r);
        }
        return r;
    }

    /** One step down a river from where it is known; true when it is followed to its end. */
    private static boolean follow(Atlas at, River r, Map<Long, River> owner) {
        if (r.whole) return true;
        long k = r.last();
        int ci = hi(k), cj = lo(k);
        Node n = r.end();
        if (n.dir < 0 || r.cells.size() > MAX_CELLS) {
            r.end = "basin";
            return r.whole = true;
        }
        int i = ci + HydroNetwork.DI[n.dir], j = at.wrap(cj + HydroNetwork.DJ[n.dir]);
        long down = key(i, j);
        Node next = at.node(i, j);
        if (next.river()) {
            int[] main = at.mainDonor(i, j);
            if (main != null && key(main[0], main[1]) == k && !owner.containsKey(down)) {
                r.add(at, down, next);
                owner.put(down, r);
                return false;
            }
            r.end = "river";
        } else r.end = next.is(HydroNetwork.SEA) ? "sea" : "basin";   // basin: its last water sinks there
        r.into = down;
        if (!"basin".equals(r.end)) r.km += at.stepKm(ci, n.dir);
        return r.whole = true;
    }

    // =========================================================================
    // The search
    // =========================================================================

    private static final Map<String, Search> SEARCHES = new LinkedHashMap<>();
    /**
     * The largest rivers a search follows to their ends by itself; others when the page shows them. Far downstream every
     * step needs the whole basin of what joins there, which can be more work than the search was.
     */
    private static final int FOLLOW = 10;
    /** Searches remembered (their results stay readable after they end). */
    private static final int MAX_SEARCHES = 4;
    private static int searchCount;

    /** Rivers around a place, block by block outwards. */
    static final class Search extends Task {
        final String id;
        /** The place searched from (blocks), and in cells. */
        final double x, z, oi, oj;
        /** The distance searched (km of ground the map way: blocks times metres), and the smallest width looked for (m). */
        private volatile double radiusKm;
        private volatile float minW;
        /** How far and how small to look from now on, asked for by the page and taken up by the worker; null: no change. */
        private volatile double[] reach;
        private volatile List<int[]> todo = List.of();
        private volatile int next;
        private final Set<Long> done = new HashSet<>();
        private final Map<Long, River> owner = new HashMap<>();
        private final Set<River> found = Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        private volatile String state = "running", error;
        private volatile Map<String, Object> snapshot = Map.of();
        /** The courses of the rivers listed, by their key ({@link River#source}). */
        private volatile Map<Long, Stem> courses = Map.of();
        private long snapAt;
        private boolean dirty = true;
        private final long started = System.currentTimeMillis();
        private final int runs0;
        /** Runs of the coarse model the areas left need at least ({@link Atlas#land}), and how many had been made when that was counted. */
        private volatile int[] land;
        private long landAt;
        private volatile List<River> follow = null;
        /** Stopped by the player: no more areas until it is resumed. */
        private volatile boolean halted;
        /** Rivers the page shows, by their key: followed to their ends before anything else. */
        private final Set<Long> shown = java.util.concurrent.ConcurrentHashMap.newKeySet();

        Search(Atlas at, String id, double x, double z, double radiusKm, float minW) {
            super(at, 0);
            this.id = id;
            this.x = x;
            this.z = z;
            oi = z / at.cs;
            oj = x / at.cs;
            runs0 = at.runs;
            reach(radiusKm, minW);
        }

        /** Sets how far and how small to look, and lays out the blocks, nearest first. */
        private void reach(double km, float w) {
            radiusKm = km;
            minW = w;
            double r = km / at.cellKm;
            int a0 = Math.floorDiv((int) Math.floor(oi - r), B), a1 = Math.floorDiv((int) Math.floor(oi + r), B);
            int b0 = Math.floorDiv((int) Math.floor(oj - r), B), b1 = Math.floorDiv((int) Math.floor(oj + r), B);
            if (at.planet) b1 = Math.min(b1, b0 + WorldPlanet.PERIOD_CELLS / B - 1);
            List<int[]> l = new ArrayList<>();
            for (int a = a0; a <= a1; a++) {
                if (!at.onWorld(a * B) && !at.onWorld(a * B + B - 1)) continue;
                for (int b = b0; b <= b1; b++) if (near(a, b) <= r) l.add(new int[]{a, b});
            }
            l.sort(Comparator.comparingDouble(p -> near(p[0], p[1])));
            next = 0;
            todo = l;
            land = null;
            follow = null;
            dirty = true;
        }

        /** Cells from the start to the nearest edge of a block. */
        private double near(int a, int b) {
            double di = Math.max(0, Math.max(a * B - oi, oi - (a + 1) * B)), dj = Math.max(0, Math.max(b * B - oj, oj - (b + 1) * B));
            return Math.hypot(di, dj);
        }

        /** Cells from the start to a cell's middle, the short way round a planet. */
        private double away(int ci, int cj) {
            double dj = cj + 0.5 - oj;
            if (at.planet) dj = WorldPlanet.wrap(dj, (double) WorldPlanet.PERIOD_CELLS);
            return Math.hypot(ci + 0.5 - oi, dj);
        }

        @Override
        boolean step() {
            state = "running";
            double[] to = reach;
            if (to != null) {
                reach(to[0], (float) to[1]);
                if (reach == to) reach = null;
            }
            for (long k : shown) {
                River r = owner.get(k);
                if (r != null && !r.named) {
                    end(r);
                    publish(false);
                    return false;
                }
                shown.remove(k);
            }
            if (halted) return true;
            if (next < todo.size()) {
                long now = System.currentTimeMillis();
                if (land == null || now - landAt > 3000) {
                    int made = at.runs;
                    land = new int[]{at.land(todo.subList(next, todo.size())), made};
                    landAt = System.currentTimeMillis();
                }
                int[] p = todo.get(next);
                int b = at.wrapBlock(p[1]);
                Block k = at.make(p[0], b);
                List<Integer> seeds = new ArrayList<>();
                for (int i = 0; i < B * B; i++) if (k.river(i)) seeds.add(i);
                seeds.sort((u, v) -> Float.compare(k.q[v], k.q[u]));
                for (int i : seeds) {
                    if (HydroNetwork.width(k.q[i]) < minW) break;
                    int ci = p[0] * B + i / B, cj = b * B + i % B;
                    if (away(ci, cj) > radiusKm / at.cellKm) continue;
                    River r = owner.get(key(ci, cj));
                    if (r == null) r = riverAt(at, ci, cj, owner);
                    if (found.add(r)) dirty = true;
                }
                done.add(key(p[0], b));
                next++;
                dirty = true;
                publish(false);
                return false;
            }
            // the largest are followed to their ends: how far they run, and the name they have
            if (follow == null) {
                List<River> f = new ArrayList<>(found);
                f.removeIf(r -> r.named);
                f.sort((u, v) -> Float.compare(v.largest, u.largest));
                follow = f.size() > FOLLOW ? new ArrayList<>(f.subList(0, FOLLOW)) : f;
            }
            if (!follow.isEmpty()) {
                River r = follow.get(0);
                if (end(r)) follow.remove(0);
                publish(false);
                return false;
            }
            return reach == null && shown.isEmpty();
        }

        /** Some steps towards a river's end and its name; true when both are known. */
        private boolean end(River r) {
            if (r.named) return true;
            dirty = true;
            for (int i = 0; i < 200; i++) if (follow(at, r, owner)) {
                name(at, r, owner);
                return true;
            }
            return false;
        }

        @Override
        void ended(String why) {
            publish(true);
            if (why != null) {
                error = why;
                state = "failed";
            } else state = stop || halted ? "stopped" : "done";
            if (stop) halted = true;
        }

        /** Makes the answer the page reads, at most a few times a second. */
        private void publish(boolean now) {
            long t = System.currentTimeMillis();
            if (!now && (!dirty || t - snapAt < 300)) return;
            snapAt = t;
            dirty = false;
            List<Row> rows = new ArrayList<>();
            double lim = radiusKm / at.cellKm;
            for (River r : found) {
                Row w = new Row(r);
                for (int i = 0; i < r.cells.size(); i++) {
                    long k = r.cells.get(i);
                    int ci = hi(k), cj = lo(k);
                    if (!done.contains(key(Math.floorDiv(ci, B), Math.floorDiv(cj, B)))) continue;
                    double d = away(ci, cj);
                    if (d > lim) continue;
                    Node n = r.nodes.get(i);
                    if (HydroNetwork.width(n.q) < minW) continue;
                    // a place to stand by: not where the river fills a lake or runs out into the sea
                    boolean good = !n.is(HydroNetwork.LAKE) && !(i + 1 == r.cells.size() && "sea".equals(r.end));
                    w.see(k, n.q, d, good);
                }
                if (w.wide != Long.MIN_VALUE) rows.add(w);
            }
            Set<Row> keep = new java.util.LinkedHashSet<>();
            rows.sort((u, v) -> Float.compare(v.q, u.q));
            keep.addAll(rows.subList(0, Math.min(60, rows.size())));
            rows.sort(Comparator.comparingDouble(u -> u.nearD));
            keep.addAll(rows.subList(0, Math.min(40, rows.size())));
            Map<String, String> names = ExplorerNames.all(ExplorerServer.gameServer());
            List<Object> list = new ArrayList<>();
            Map<Long, Stem> c = new HashMap<>();
            for (Row w : keep) {
                list.add(w.json(names));
                c.put(w.r.source(), Stem.of(w.r));
            }
            courses = c;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("found", rows.size());
            m.put("rivers", list);
            snapshot = m;
        }

        /**
         * Seconds the areas left will take at least: the land they still need, at the time a piece of it took on this
         * computer. A river that comes from further away needs more. -1 while no such time is known.
         */
        private long left() {
            int[] l = land;
            if (l == null || at.runs < 2 || next >= todo.size() || !"running".equals(state)) return -1;
            return Math.round(Math.max(0, l[0] - (at.runs - l[1])) * (double) at.runMs / at.runs / 1000);
        }

        Map<String, Object> json() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            m.put("state", stop && "running".equals(state) ? "stopping" : state);
            if (error != null) m.put("error", error);
            m.put("x", Math.round(x));
            m.put("z", Math.round(z));
            m.put("radius_km", radiusKm);
            m.put("min_w", minW);
            List<int[]> l = todo;
            m.put("areas_done", Math.min(next, l.size()));
            m.put("areas", l.size());
            m.put("left_s", left());
            m.put("queue_s", Math.round(LocalTerrainProvider.hydroWait()));
            List<River> f = follow;
            m.put("following", "running".equals(state) && f != null ? f.size() : 0);
            m.put("waiting", waiting());
            m.put("terrain_runs", at.runs - runs0);
            m.put("run_ms", at.runs > 0 ? Math.round((double) at.runMs / at.runs) : 0);
            m.put("seconds", Math.round((System.currentTimeMillis() - started) / 1000.0));
            m.putAll(snapshot);
            m.put("maybe", maybe());
            return m;
        }

        private List<Object> maybe = List.of();
        private Object[] maybeFor;

        /**
         * What the planet's map expects in the areas not searched yet, largest first: an estimate to show at once, which
         * goes as soon as the world's own rivers of its area are known. Empty on an endless world, which has no such map,
         * and until the map is made ({@link ExplorerFeatures#get}).
         */
        private synchronized List<Object> maybe() {
            Guess g = at.planet ? guess() : null;
            List<int[]> l = todo;
            int n = next;
            if (g == null || n >= l.size()) return List.of();
            Map<Long, Stem> known = courses;
            Object[] now = {g, l, n, minW, known, radiusKm};
            if (java.util.Arrays.equals(now, maybeFor)) return maybe;
            Set<Long> open = new HashSet<>();
            for (int[] p : l.subList(n, l.size())) open.add(key(p[0], at.wrapBlock(p[1])));
            // where the rivers found already run (squares of 4 cells, about 30 km): those are no longer a guess
            Set<Long> sure = new HashSet<>();
            for (Stem c : known.values()) {
                for (long k : c.cells) sure.add(key(Math.floorDiv(hi(k), 4), Math.floorDiv(at.wrap(lo(k)), 4)));
                if (c.into != Long.MIN_VALUE) sure.add(key(Math.floorDiv(hi(c.into), 4), Math.floorDiv(at.wrap(lo(c.into)), 4)));
            }
            Map<Integer, int[]> stems = new HashMap<>();   // stem: its widest and its nearest place (indices of g)
            Set<Integer> found = new HashSet<>();
            double lim = radiusKm / at.cellKm;
            for (int k = 0; k < g.cell.length; k++) {
                if (HydroNetwork.width(g.q[k]) < minW || !open.contains(key(Math.floorDiv(g.ci[k], B), Math.floorDiv(g.cj[k], B)))) continue;
                double d = away(g.ci[k], g.cj[k]);
                if (d > lim) continue;
                int a = Math.floorDiv(g.ci[k], 4), b = Math.floorDiv(g.cj[k], 4);
                for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++)
                    if (sure.contains(key(a + i, Math.floorDiv(at.wrap((b + j) * 4), 4)))) found.add(g.stem[k]);
                int[] w = stems.computeIfAbsent(g.stem[k], s -> new int[]{-1, -1});
                if (w[0] < 0 || g.q[k] > g.q[w[0]]) w[0] = k;
                if (w[1] < 0 || d < away(g.ci[w[1]], g.cj[w[1]])) w[1] = k;
            }
            stems.keySet().removeAll(found);
            List<Map.Entry<Integer, int[]>> all = new ArrayList<>(stems.entrySet());
            Set<Map.Entry<Integer, int[]>> keep = new java.util.LinkedHashSet<>();
            all.sort((u, v) -> Float.compare(g.q[v.getValue()[0]], g.q[u.getValue()[0]]));
            keep.addAll(all.subList(0, Math.min(20, all.size())));
            all.sort(Comparator.comparingDouble(u -> away(g.ci[u.getValue()[1]], g.cj[u.getValue()[1]])));
            keep.addAll(all.subList(0, Math.min(20, all.size())));
            Map<String, String> names = ExplorerNames.all(ExplorerServer.gameServer());
            List<Object> out = new ArrayList<>();
            for (Map.Entry<Integer, int[]> e : keep) {
                Map<String, Object> m = new LinkedHashMap<>();
                ExplorerFeatures.River f = g.named.get(e.getKey());
                m.put("id", f != null ? f.fid : "guess:" + e.getKey());
                if (f != null) m.put("name", names.getOrDefault(f.fid, ExplorerFeatures.generated(f)));
                m.put("sure", false);
                String[] as = {"wide", "near"};
                for (int i = 0; i < 2; i++) {
                    int k = e.getValue()[i];
                    Map<String, Object> p = size(at, g.q[k]);
                    p.put("x", at.blockX(g.cj[k]));
                    p.put("z", at.blockZ(g.ci[k]));
                    p.put("away", Math.round(away(g.ci[k], g.cj[k]) * at.cs));
                    m.put(as[i], p);
                }
                out.add(m);
            }
            maybeFor = now;
            return maybe = out;
        }

        /** A river as the list shows it. */
        private final class Row {
            final River r;
            float q;
            long wide = Long.MIN_VALUE, near = Long.MIN_VALUE;
            double wideD, nearD = Double.MAX_VALUE;
            float nearQ;
            boolean wideGood, nearGood;

            Row(River r) {
                this.r = r;
            }

            void see(long k, float v, double d, boolean good) {
                if (wide == Long.MIN_VALUE || good && !wideGood || good == wideGood && v > q) {
                    wide = k;
                    q = v;
                    wideD = d;
                    wideGood = good;
                }
                if (near == Long.MIN_VALUE || good && !nearGood || good == nearGood && d < nearD) {
                    near = k;
                    nearD = d;
                    nearQ = v;
                    nearGood = good;
                }
            }

            private Map<String, Object> place(long k, float v, double d) {
                Map<String, Object> m = size(at, v);
                m.put("ci", hi(k));
                m.put("cj", lo(k));
                m.put("x", at.blockX(lo(k)));
                m.put("z", at.blockZ(hi(k)));
                m.put("away", Math.round(d * at.cs));   // blocks
                if (gone(at, hi(k), lo(k), v)) m.put("gone", true);
                return m;
            }

            Map<String, Object> json(Map<String, String> names) {
                Map<String, Object> m = identity(at, r, names);
                m.put("wide", place(wide, q, wideD));
                m.put("near", place(near, nearQ, nearD));
                int[] w = {hi(wide), lo(wide)};
                Block b = at.peek(Math.floorDiv(w[0], B), Math.floorDiv(w[1], B));
                if (b != null) m.put("order", b.order[Math.floorMod(w[0], B) * B + Math.floorMod(w[1], B)]);
                if ("river".equals(r.end)) {
                    River o = owner.get(r.into);
                    if (o != null) m.put("joins", nameOf(at, o, names));
                }
                return m;
            }
        }
    }

    /** The rivers of the planet's map as main stems: which river cell belongs to which river. */
    private static final class Guess {
        final ExplorerFeatures.Features f;
        /** River cells of the map: their place in the network's cells, their discharge, and the last cell of their river. */
        final int[] cell, ci, cj, stem;
        final float[] q;
        /** Named rivers of the map by the last cell of their stem. */
        final Map<Integer, ExplorerFeatures.River> named = new HashMap<>();

        Guess(ExplorerFeatures.Features f) {
            this.f = f;
            int n = 0;
            for (int c = 0; c < f.n; c++) if (f.order[c] > 0) n++;
            cell = new int[n];
            ci = new int[n];
            cj = new int[n];
            stem = new int[n];
            q = new float[n];
            Map<Integer, Integer> main = new HashMap<>(), end = new HashMap<>();   // largest donor; the river's last cell
            int k = 0;
            for (int c = 0; c < f.n; c++) if (f.order[c] > 0) {
                double[] ij = ExplorerRaster.nativeOfGeo(f.lat(c / f.w), f.lon(c % f.w));
                cell[k] = c;
                ci[k] = (int) Math.floor(ij[0] / HydroNetwork.CELL);
                cj[k] = WorldPlanet.wrap((int) Math.floor(ij[1] / HydroNetwork.CELL), WorldPlanet.PERIOD_CELLS);
                q[k++] = f.q[c];
                int d = f.down[c];
                if (d >= 0 && f.order[d] > 0) main.merge(d, c, (u, v) -> f.q[v] > f.q[u] ? v : u);
            }
            List<Integer> path = new ArrayList<>();
            for (k = 0; k < n; k++) {
                int c = cell[k];
                path.clear();
                Integer e = null;
                while ((e = end.get(c)) == null) {
                    path.add(c);
                    int d = f.down[c];
                    if (d < 0 || f.order[d] == 0 || main.get(d) != c || path.size() > f.n) {
                        e = c;
                        break;
                    }
                    c = d;
                }
                for (int p : path) end.put(p, e);
                stem[k] = e;
            }
            for (ExplorerFeatures.River r : f.rivers) {   // largest first
                Integer e = end.get(f.cellAt(r.path[0], r.path[1]));
                if (e != null) named.putIfAbsent(e, r);
            }
        }
    }

    private static volatile Guess guess;

    /** The estimate for this planet when its map is made already, else null. */
    private static Guess guess() {
        ExplorerFeatures.Features f = ExplorerFeatures.peek();
        if (f == null) return null;
        Guess g = guess;
        if (g == null || g.f != f) guess = g = new Guess(f);
        return g;
    }

    /** Width and depth (m) and discharge (m3/s) of a river of discharge q, as the world carves it. */
    static Map<String, Object> size(Atlas at, float q) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("q", q >= 10 ? Math.round(q) : Math.round(q * 10) / 10.0);
        m.put("w", Math.round(HydroNetwork.width(q)));
        m.put("d", Math.round(HydroNetwork.bedDepth(q) * 10) / 10.0);
        return m;
    }

    /** Feature id of a river: the place of its source, which is known as soon as any of it is. */
    static String sourceId(Atlas at, long source) {
        return "river:" + at.blockX(lo(source)) + ":" + at.blockZ(hi(source));
    }

    static String nameOf(Atlas at, River r, Map<String, String> names) {
        String own = sourceId(at, r.source());
        ExplorerFeatures.River f = at.featured.get(r.source());
        String given = names.get(own);
        if (given == null && f != null) given = names.get(f.fid);
        return given != null ? given : f != null ? ExplorerFeatures.generated(f) : ExplorerFeatures.baseName(own) + " River";
    }

    private static Map<String, Object> identity(Atlas at, River r, Map<String, String> names) {
        Map<String, Object> m = new LinkedHashMap<>();
        ExplorerFeatures.River f = at.featured.get(r.source());
        m.put("key", String.valueOf(r.source()));   // text: too long for a number of the page
        m.put("id", f != null ? f.fid : sourceId(at, r.source()));
        m.put("name", nameOf(at, r, names));
        m.put("whole", r.whole);
        m.put("km", Math.round(r.km));
        if (r.end != null) m.put("end", r.end);
        return m;
    }

    /** How far (cells, about 60 km) from a river mouth of the planet's map the world's river is looked for. */
    private static final int MOUTH_REACH = 8;

    /**
     * The largest river cell of the world near the mouth of a river of the planet's map (worker only), or
     * {@link Long#MIN_VALUE}. The planet's map has cells of some 23 km and its own way of draining them, so the two mouths
     * rarely lie on the same spot.
     */
    private static long atMouth(Atlas at, ExplorerFeatures.River f) {
        Long known = at.atMouth.get(f.fid);
        if (known != null) return known;
        double mi = f.mouth.z() / at.cs, mj = f.mouth.x() / at.cs;
        long best = Long.MIN_VALUE;
        float bq = 0;
        for (int i = (int) Math.floor(mi) - MOUTH_REACH; i <= mi + MOUTH_REACH; i++) {
            for (int j = (int) Math.floor(mj) - MOUTH_REACH; j <= mj + MOUTH_REACH; j++) {
                if (!at.onWorld(i) || Math.hypot(i + 0.5 - mi, j + 0.5 - mj) > MOUTH_REACH) continue;
                Node n = at.node(i, at.wrap(j));
                if (n.river() && n.q > bq) {
                    bq = n.q;
                    best = key(i, at.wrap(j));
                }
            }
        }
        at.atMouth.put(f.fid, best);
        return best;
    }

    /** Gives a river followed to its end the name of the planet's river whose mouth it has, if there is one (worker only). */
    private static void name(Atlas at, River r, Map<Long, River> owner) {
        ExplorerFeatures.Features f = at.planet ? ExplorerFeatures.peek() : null;
        if (f != null && !at.featured.containsKey(r.source())) {
            int ci = hi(r.last()), cj = lo(r.last());
            for (ExplorerFeatures.River v : f.rivers) {   // largest first
                double dj = WorldPlanet.wrap(v.mouth.x() / at.cs - cj - 0.5, (double) WorldPlanet.PERIOD_CELLS);
                if (Math.hypot(v.mouth.z() / at.cs - ci - 0.5, dj) > 3 * MOUTH_REACH) continue;
                long k = atMouth(at, v);
                if (k == Long.MIN_VALUE || owner.get(k) != r) continue;
                at.featured.put(r.source(), v);
                break;
            }
        }
        r.named = true;
    }

    // ---- searches from outside

    /** Starts a search from block (x, z); the oldest of {@value #MAX_SEARCHES} is forgotten. */
    static Search search(double x, double z, double radiusKm, float minW) {
        Atlas at = atlas();
        if (at == null) throw new IllegalStateException("This world was made without rivers.");
        if (at.planet) x = WorldPlanet.wrap(x, (double) WorldPlanet.periodBlocks());
        Search s;
        synchronized (SEARCHES) {
            for (Search o : SEARCHES.values()) o.stop = true;   // one at a time: the page has one list
            s = new Search(at, "s" + ++searchCount, x, z, radiusKm, minW);
            SEARCHES.put(s.id, s);
            while (SEARCHES.size() > MAX_SEARCHES) SEARCHES.remove(SEARCHES.keySet().iterator().next());
        }
        submit(s);
        return s;
    }

    static Search search(String id) {
        synchronized (SEARCHES) {
            return SEARCHES.get(id);
        }
    }

    /** Goes on with a search that was stopped or is done, perhaps further out or down to smaller rivers. */
    static void resume(Search s, double radiusKm, float minW) {
        synchronized (SEARCHES) {
            for (Search o : SEARCHES.values()) if (o != s) o.stop = true;
        }
        s.reach = new double[]{radiusKm, minW};
        boolean again;
        synchronized (TASKS) {
            s.stop = false;
            s.halted = false;
            s.state = "running";
            s.error = null;
            again = !TASKS.contains(s);
        }
        if (again) submit(s);
    }

    /** The course of a river a search found (blocks x, z and width in m), from its source down; null when it is not known. */
    static Map<String, Object> course(Search s, long source) {
        Stem c = s.courses.get(source);
        if (c != null && !c.whole) {
            s.shown.add(source);
            boolean again;
            synchronized (TASKS) {
                again = !TASKS.contains(s);
                if (again) s.stop = false;
            }
            if (again) submit(s);
        }
        return c == null ? null : course(s.at, c);
    }

    /** A river as far as it was known at one moment: what a page that asks for its line gets, on the ground as it is known by then. */
    record Stem(List<Long> cells, List<Node> nodes, long into, boolean whole, double km, String end) {
        static Stem of(River r) {
            return new Stem(List.copyOf(r.cells), List.copyOf(r.nodes), r.into, r.whole, r.km, r.end);
        }
    }

    private static Map<String, Object> course(Atlas at, Stem r) {
        List<Object> pts = line(at, r, true, k -> true);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("points", pts);
        int gone = 0;
        for (Object p : pts) if (((List<?>) p).size() > 3 && ((List<?>) p).get(3).equals(2)) gone++;
        if (gone > 0) m.put("gone", gone);   // cells
        m.put("whole", r.whole);
        m.put("km", Math.round(r.km));
        if (r.end != null) m.put("end", r.end);
        return m;
    }

    /**
     * A river's places for a map (blocks x, z and width in m), from its source down, in the cells {@code in} takes: a cell's
     * middle where the network alone knows it; with a 1 behind, its course where the ground is finished; with a 2 behind, a
     * cell's middle where the ground is finished and the river is not there. {@code on}: on over the planet's seam.
     */
    static List<Object> line(Atlas at, Stem r, boolean on, java.util.function.LongPredicate in) {
        List<Object> pts = new ArrayList<>();
        long per = at.planet ? WorldPlanet.periodBlocks() : 0, px = 0;
        List<Long> all = new ArrayList<>(r.cells);
        if (on && r.into != Long.MIN_VALUE) all.add(r.into);
        float w = 0;
        int from = -1;   // the side the river comes into the cell by
        for (int i = 0; i < all.size(); i++) {
            int ci = hi(all.get(i)), cj = lo(all.get(i));
            boolean own = i < r.cells.size();
            int out = own ? ExplorerCourses.side(r.nodes.get(i).dir) : -1, came = from;
            from = ExplorerCourses.across(out);
            if (!in.test(all.get(i))) continue;
            long x = at.blockX(cj), z = at.blockZ(ci), over = 0;
            if (on && per > 0 && !pts.isEmpty()) over = Math.round((px - x) / (double) per) * per;
            px = x += over;
            if (own) w = HydroNetwork.width(r.nodes.get(i).q);
            ExplorerCourses.Cell c = ExplorerCourses.cell(at.key, ci, at.wrap(cj));
            List<double[]> way = c == null ? null : ExplorerCourses.way(c.courses(), came, out, own);
            if (way != null) {
                for (double[] p : way) pts.add(List.of(Math.round((cj + p[1]) * at.cs) + over, Math.round((ci + p[0]) * at.cs), Math.round(p[2]), 1));
            } else if (c != null && own) pts.add(List.of(x, z, Math.round(w), 2));
            else if (c == null) pts.add(List.of(x, z, Math.round(w)));
        }
        return pts;
    }

    /** Whether the ground of cell (ci, cj) is finished and has no river there of anything like q m3/s. */
    private static boolean gone(Atlas at, int ci, int cj, float q) {
        ExplorerCourses.Cell c = ExplorerCourses.cell(at.key, ci, at.wrap(cj));
        if (c == null) return false;
        for (var o : c.courses()) for (float v : o.discharge()) if (v > q / 3) return false;
        return true;
    }

    // =========================================================================
    // The largest rivers of the planet
    // =========================================================================

    /** Rivers of the planet's map listed as its largest. */
    private static final int LARGEST = 30;

    /**
     * The planet's largest rivers: those of its coarse map ({@link ExplorerFeatures}), which are only an estimate, looked
     * up one by one in the world's own network. A river counts as known when the world's largest river near its mouth has
     * been followed from end to end; two of the map's rivers can turn out to be one, or to be small.
     */
    static final class Largest extends Task {
        private final List<ExplorerFeatures.River> rivers;
        private final Map<Long, River> owner = new HashMap<>();
        /** By feature id: the world's river found, or null when there is none of any size. */
        private final Map<String, River> found = new java.util.concurrent.ConcurrentHashMap<>();
        private final Set<String> none = java.util.concurrent.ConcurrentHashMap.newKeySet();
        private final Map<String, Map<String, Object>> rows = new java.util.concurrent.ConcurrentHashMap<>();
        private final Map<Long, Stem> courses = new java.util.concurrent.ConcurrentHashMap<>();
        /** The one the page asked for first; the one being looked up. */
        private volatile String first, now;
        private volatile String error;
        private volatile boolean running;

        Largest(Atlas at, ExplorerFeatures.Features f) {
            super(at, 2);
            List<ExplorerFeatures.River> l = new ArrayList<>(f.rivers);
            l.sort((u, v) -> Double.compare(v.dischargeM3s, u.dischargeM3s));
            rivers = l.size() > LARGEST ? new ArrayList<>(l.subList(0, LARGEST)) : l;
        }

        private boolean open(ExplorerFeatures.River v) {
            return !found.containsKey(v.fid) && !none.contains(v.fid);
        }

        @Override
        boolean step() {
            ExplorerFeatures.River v = null;
            for (ExplorerFeatures.River r : rivers) if (open(r) && (v == null || r.fid.equals(first))) v = r;
            if (v == null) return true;
            now = v.fid;
            long k = atMouth(at, v);
            if (k == Long.MIN_VALUE) {
                none.add(v.fid);
                return false;
            }
            River r = owner.get(k);
            if (r == null) r = riverAt(at, hi(k), lo(k), owner);
            for (int i = 0; i < 200; i++) if (follow(at, r, owner)) {
                at.featured.putIfAbsent(r.source(), v);
                rows.put(v.fid, row(r));
                courses.put(r.source(), Stem.of(r));
                found.put(v.fid, r);
                break;
            }
            return false;
        }

        /** The widest place of a river that is not in a lake or at the sea itself. */
        private Map<String, Object> row(River r) {
            int best = -1;
            for (int i = 0; i < r.nodes.size(); i++) {
                Node n = r.nodes.get(i);
                if (n.is(HydroNetwork.LAKE) || i + 1 == r.nodes.size() && "sea".equals(r.end) && best >= 0) continue;
                if (best < 0 || n.q > r.nodes.get(best).q) best = i;
            }
            if (best < 0) best = r.nodes.size() - 1;
            long k = r.cells.get(best);
            Map<String, Object> m = size(at, r.nodes.get(best).q);
            m.put("ci", hi(k));
            m.put("cj", lo(k));
            m.put("x", at.blockX(lo(k)));
            m.put("z", at.blockZ(hi(k)));
            if (gone(at, hi(k), lo(k), r.nodes.get(best).q)) m.put("gone", true);
            return m;
        }

        @Override
        void ended(String why) {
            error = why;
            now = null;
            running = false;
        }

        Map<String, Object> json() {
            Map<String, String> names = ExplorerNames.all(ExplorerServer.gameServer());
            List<Map<String, Object>> sure = new ArrayList<>(), maybe = new ArrayList<>();
            Set<River> listed = Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            int same = 0;
            for (ExplorerFeatures.River v : rivers) {
                River r = found.get(v.fid);
                if (r != null) {
                    if (!listed.add(r)) {
                        same++;
                        continue;
                    }
                    Map<String, Object> m = identity(at, r, names);
                    m.put("wide", rows.get(v.fid));
                    m.put("sure", true);
                    sure.add(m);
                } else if (!none.contains(v.fid)) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", v.fid);
                    m.put("name", names.getOrDefault(v.fid, ExplorerFeatures.generated(v)));
                    m.put("km", Math.round(v.lengthKm));
                    Map<String, Object> w = size(at, (float) v.dischargeM3s);
                    w.put("x", v.mouth.x());
                    w.put("z", v.mouth.z());
                    m.put("wide", w);
                    m.put("sure", false);
                    m.put("now", v.fid.equals(now));
                    maybe.add(m);
                }
            }
            sure.sort((u, v) -> Double.compare(flow(v), flow(u)));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("available", true);
            m.put("state", running ? stop ? "stopping" : "running" : maybe.isEmpty() ? "done" : "idle");
            if (error != null) m.put("error", error);
            m.put("checked", rivers.size() - maybe.size());
            m.put("of", rivers.size());
            m.put("same", same);
            m.put("none", none.size());
            m.put("sure", sure);
            m.put("maybe", maybe);
            return m;
        }

        private static double flow(Map<String, Object> m) {
            return ((Number) ((Map<?, ?>) m.get("wide")).get("q")).doubleValue();
        }
    }

    private static volatile Largest largest;

    /** The planet's largest rivers as far as they are looked up; computes the planet's map on first use. Null on an endless world. */
    static Largest largest() throws java.io.IOException {
        Atlas at = atlas();
        if (at == null || !at.planet) return null;
        ExplorerFeatures.Features f = ExplorerFeatures.get();
        if (f == null) return null;
        synchronized (ExplorerRivers.class) {
            Largest l = largest;
            if (l == null || l.at != at) largest = l = new Largest(at, f);
            return l;
        }
    }

    /** Looks the listed rivers up in the world, {@code first} (a feature id, or null) before the others; or stops that. */
    static void check(Largest l, boolean go, String first) {
        if (!go) {
            l.stop = true;
            return;
        }
        if (first != null) l.first = first;
        l.stop = false;
        l.running = true;
        l.error = null;
        synchronized (TASKS) {
            if (!TASKS.contains(l)) submit(l);
        }
    }

    static Map<String, Object> course(Largest l, long source) {
        Stem c = l.courses.get(source);
        return c == null ? null : course(l.at, c);
    }

    // =========================================================================
    // The exact place in the world
    // =========================================================================

    /**
     * Where the river of cell (ci, cj) runs in the world itself, to the block: the network knows a river's place only to
     * some kilometres, its course is laid on the fine terrain ({@link com.github.xandergos.terraindiffusionmc.hydro.RiverRouter}).
     * The widest reach of the largest river in the cell, or in the next cell up or down the river when the course was laid
     * outside this one. Checked in the finished ground ({@code checked}): the middle of the river is water there. Makes
     * detail terrain, so it takes from seconds to a minute; on a request thread.
     */
    static Map<String, Object> spot(int ci, int cj) throws Exception {
        Atlas at = atlas();
        if (at == null) return Map.of("ok", false, "reason", "This world was made without rivers.");
        List<int[]> tries = new ArrayList<>();
        tries.add(new int[]{ci, at.wrap(cj)});
        Block k = at.peek(Math.floorDiv(ci, B), Math.floorDiv(at.wrap(cj), B));
        if (k != null) {
            int d = k.dir[Math.floorMod(ci, B) * B + Math.floorMod(at.wrap(cj), B)];
            if (d >= 0) tries.add(new int[]{ci + HydroNetwork.DI[d], at.wrap(cj + HydroNetwork.DJ[d])});
        }
        for (int[] c : tries) {
            var cell = LocalTerrainProvider.getRiverCells(c[0], c[1], c[0] + 1, c[1] + 1)[0];
            float best = 0;
            for (var r : cell.reaches) if (usable(r)) for (int v = 1; v + 1 < r.n; v++) if (r.level[v] > 0.5f) best = Math.max(best, r.halfWidth[v]);
            if (best <= 0) continue;
            com.github.xandergos.terraindiffusionmc.hydro.RiverRouter.Reach on = null;
            int at0 = 0;
            double near = Double.MAX_VALUE, mi = (c[0] + 0.5) * HydroNetwork.CELL - cell.oi, mj = (c[1] + 0.5) * HydroNetwork.CELL - cell.oj;
            for (var r : cell.reaches) if (usable(r)) for (int v = 1; v + 1 < r.n; v++) {
                if (r.level[v] <= 0.5f || r.halfWidth[v] < 0.97f * best) continue;
                double e = Math.hypot(r.i[v] - mi, r.j[v] - mj);
                if (e < near) { near = e; on = r; at0 = v; }
            }
            if (on == null) continue;
            double ti = on.i[at0 + 1] - on.i[at0 - 1], tj = on.j[at0 + 1] - on.j[at0 - 1], tl = Math.max(1e-6, Math.hypot(ti, tj));
            double ni = -tj / tl, nj = ti / tl;   // across the river, native pixels
            double res = WorldPipelineModelConfig.nativeResolution();
            double pi = cell.oi + (double) on.i[at0], pj = cell.oj + (double) on.j[at0];
            double[] water = across(pi, pj, ni, nj, on.halfWidth[at0] / res);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ok", true);
            m.put("x", Math.round(pj * at.scale));
            m.put("z", Math.round(pi * at.scale));
            m.put("y", com.github.xandergos.terraindiffusionmc.world.HeightConverter.convertToMinecraftHeight(
                    (short) Math.max(-32000, Math.min(32000, Math.round(on.level[at0])))));
            m.put("w", Math.round(2 * on.halfWidth[at0]));
            m.put("d", Math.round(on.depth[at0] * 10) / 10.0);
            m.put("level", Math.round(on.level[at0]));
            m.put("checked", water != null);
            if (water != null) m.put("water_w", Math.round((water[1] - water[0]) * res));
            // a place to stand: dry ground a little beyond the water's edge, on the side where it is nearer
            double edge = on.halfWidth[at0] / res, best2 = Double.MAX_VALUE;
            for (int side = 0; side < 2; side++) {
                double s = side == 0 ? -1 : 1, from = Math.max(edge, water == null ? 0 : Math.abs(water[side])) + 2;
                for (double t = from; t < from + 60 && t < best2; t++) {
                    double bi = pi + ni * s * t, bj = pj + nj * s * t;
                    int y = dryY(bi, bj);
                    if (y == Integer.MIN_VALUE) continue;
                    best2 = t;
                    m.put("bank_x", (long) Math.floor(bj * at.scale));
                    m.put("bank_y", y + 1);
                    m.put("bank_z", (long) Math.floor(bi * at.scale));
                    break;
                }
            }
            return m;
        }
        return Map.of("ok", false, "reason", "The river was laid outside this square of the map; look along it nearby.");
    }

    private static boolean usable(com.github.xandergos.terraindiffusionmc.hydro.RiverRouter.Reach r) {
        return r.n >= 3 && r.kind != com.github.xandergos.terraindiffusionmc.hydro.RiverRouter.OXBOW && !r.mouth;
    }

    /** From where to where (native pixels across, from the middle) the finished ground is water at (i, j); null: the middle is dry. */
    private static double[] across(double i, double j, double ni, double nj, double half) throws Exception {
        if (!water(i, j)) return null;
        double[] out = new double[2];
        for (int side = 0; side < 2; side++) {
            double s = side == 0 ? -1 : 1, t = 0;
            while (t < 3 * half + 8 && water(i + ni * s * (t + 0.5), j + nj * s * (t + 0.5))) t += 0.5;
            out[side] = s * t;
        }
        return out;
    }

    /** Block height of the finished ground at (i, j) (native pixels) when it is dry land there, else the smallest int. */
    private static int dryY(double i, double j) throws Exception {
        int t = ExplorerTiles.T, s = ExplorerTiles.S, pad = ExplorerTiles.PAD, pi = (int) Math.floor(i), pj = (int) Math.floor(j);
        int ti = Math.floorDiv(pi, t), tj = Math.floorDiv(pj, t), r = pi - ti * t, c = pj - tj * t;
        ByteBuffer b = ByteBuffer.wrap(ExplorerTiles.baseTile(0, ti, tj)).order(ByteOrder.LITTLE_ENDIAN);
        if (b.get(s * s * 4 + t * t * 2 + r * t + c) != 0 || b.getFloat(((r + pad) * s + c + pad) * 4) <= 0.5f) return Integer.MIN_VALUE;
        return b.getShort(s * s * 4 + (r * t + c) * 2);
    }

    private static boolean water(double i, double j) throws Exception {
        int t = ExplorerTiles.T, s = ExplorerTiles.S, pi = (int) Math.floor(i), pj = (int) Math.floor(j);
        int ti = Math.floorDiv(pi, t), tj = Math.floorDiv(pj, t);
        byte[] b = ExplorerTiles.baseTile(0, ti, tj);
        return b[s * s * 4 + t * t * 2 + (pi - ti * t) * t + pj - tj * t] != 0;
    }

    // =========================================================================
    // The map's river lines
    // =========================================================================

    /** The blocks a page has in view, worked out in the background while it keeps asking. */
    private static final class View extends Task {
        private volatile List<int[]> want = List.of();
        private volatile long asked;
        /** The smallest width (m) whose rivers are named, and the blocks to name them in. */
        private volatile float nameW;
        private volatile List<int[]> range = List.of();
        /** The largest rivers of {@link #namedFor}, as the map writes them. */
        private volatile List<Object> named = List.of();
        private volatile List<int[]> namedFor;
        private volatile float namedW;
        private int namedAt;
        private volatile int namedGround;
        private Map<Long, River> owner = new HashMap<>();

        View(Atlas at) {
            super(at, 1);
        }

        @Override
        boolean step() {
            if (System.currentTimeMillis() - asked > 8000) return true;
            for (int[] p : want) if (at.peek(p[0], p[1]) == null) {
                at.make(p[0], p[1]);
                return false;
            }
            List<int[]> r = range;
            float w = nameW;
            int ground = ExplorerCourses.rev();
            if (r != namedFor || w != namedW || at.rev != namedAt || ground != namedGround) {
                if (owner.size() > 300_000) owner = new HashMap<>();
                named = largest(at, r, w, NAMED, owner);
                namedFor = r;
                namedW = w;
                namedAt = at.rev;
                namedGround = ground;
            }
            return true;
        }

        /** Whether {@link #named} is of the range and width asked for, and of the land as it is made by now. */
        boolean ready() {
            return range == namedFor && nameW == namedW && namedGround == ExplorerCourses.rev();
        }

    }

    /** The largest rivers of the view a page last asked for (see {@link #blocks}), with their names. */
    static List<Object> named() {
        View v = view;
        return v == null || v.at != atlas ? List.of() : v.named;
    }

    private static volatile View view;
    /** The largest rivers of a view that are named. */
    private static final int NAMED = 60;
    /** Blocks a page may have worked out for its view at a time. */
    static final int MAX_VIEW = 64;

    private static boolean same(List<int[]> a, List<int[]> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) if (!java.util.Arrays.equals(a.get(i), b.get(i))) return false;
        return true;
    }

    /**
     * The known river cells of blocks a0..a1, b0..b1 (b unwrapped) finished after {@code since}, those of at least
     * {@code minQ} m3/s, packed little-endian: int32 rev, int32 blocks still to come, int32 blocks; per block int32 a, b, n
     * and n times uint16 cell, int8 direction, uint8 order, float32 discharge, largest first. With {@code want} the
     * unknown ones are worked out in the background, those in the middle first, while the page goes on asking; then the
     * rivers of at least {@code nameW} m there are named ({@link #named}).
     */
    static byte[] blocks(int a0, int b0, int a1, int b1, int since, float minQ, boolean want, float nameW) {
        Atlas at = atlas();
        if (at == null) return new byte[12];
        List<Block> l = new ArrayList<>();
        List<int[]> open = new ArrayList<>(), range = new ArrayList<>();
        int rev = at.rev;
        if (at.planet) b1 = Math.min(b1, b0 + WorldPlanet.PERIOD_CELLS / B - 1);
        if ((long) (a1 - a0 + 1) * (b1 - b0 + 1) <= 2500) {
            for (int a = a0; a <= a1; a++) for (int b = b0; b <= b1; b++) {
                if (!at.onWorld(a * B) && !at.onWorld(a * B + B - 1)) continue;
                range.add(new int[]{a, at.wrapBlock(b)});
                Block k = at.peek(a, at.wrapBlock(b));
                if (k == null) open.add(new int[]{a, at.wrapBlock(b), Math.abs(2 * a - a0 - a1) + Math.abs(2 * b - b0 - b1)});
                else l.add(k);
            }
            rev = Math.max(rev, at.rev);
        } else {
            at.readKept();
            rev = at.rev;
            l = at.held();
        }
        l.removeIf(k -> k.rev <= since);
        int pending = 0;
        if (want && !range.isEmpty() && range.size() <= MAX_VIEW) {
            open.sort(Comparator.comparingInt(p -> p[2]));
            View v = view;
            if (v == null || v.at != at) view = v = new View(at);
            if (!same(v.range, range)) v.range = range;
            v.nameW = nameW;
            v.want = open;
            v.asked = System.currentTimeMillis();
            synchronized (TASKS) {
                if (!TASKS.contains(v)) submit(v);
            }
            pending = open.size() + (v.ready() ? 0 : 1);
        }
        List<int[]> cells = new ArrayList<>();
        int size = 12;
        for (Block k : l) {
            int n = 0;
            int[] c = new int[B * B];
            for (int i = 0; i < B * B; i++) if (k.river(i) && k.q[i] >= minQ) c[n++] = i;
            Integer[] o = new Integer[n];
            for (int i = 0; i < n; i++) o[i] = c[i];
            java.util.Arrays.sort(o, (u, v) -> Float.compare(k.q[v], k.q[u]));
            int[] sorted = new int[n];
            for (int i = 0; i < n; i++) sorted[i] = o[i];
            cells.add(sorted);
            size += 12 + 8 * n;
        }
        ByteBuffer out = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
        out.putInt(rev).putInt(pending).putInt(l.size());
        for (int i = 0; i < l.size(); i++) {
            Block k = l.get(i);
            int[] c = cells.get(i);
            out.putInt(k.a).putInt(k.b).putInt(c.length);
            for (int v : c) out.putShort((short) v).put(k.dir[v]).put(k.order[v]).putFloat(k.q[v]);
        }
        return out.array();
    }

    /** For a page: how the rivers lie in the finished cells of blocks {a, b, rev} ({@link ExplorerCourses#answer}). */
    static byte[] ground(List<int[]> of, int stamp) {
        Atlas at = atlas();
        return at == null ? new byte[8] : ExplorerCourses.answer(at.key, of, stamp);
    }

    /**
     * The {@code most} largest rivers of at least width w in the known ones of blocks r: their names, sizes and courses
     * there, largest first (worker only).
     */
    private static List<Object> largest(Atlas at, List<int[]> r, float w, int most, Map<Long, River> owner) {
        Set<Long> in = new HashSet<>();
        Map<River, Float> flow = new java.util.IdentityHashMap<>();
        for (int[] p : r) if (at.peek(p[0], p[1]) != null) in.add(key(p[0], p[1]));
        for (long b : in) {
            Block k = at.peek(hi(b), lo(b));
            if (k == null) continue;
            for (int i = 0; i < B * B; i++) {
                if (!k.river(i) || HydroNetwork.width(k.q[i]) < w) continue;
                River v = riverAt(at, k.a * B + i / B, k.b * B + i % B, owner);
                flow.merge(v, k.q[i], Math::max);
            }
        }
        List<River> l = new ArrayList<>(flow.keySet());
        l.sort((u, v) -> Float.compare(flow.get(v), flow.get(u)));
        Map<String, String> names = ExplorerNames.all(ExplorerServer.gameServer());
        List<Object> out = new ArrayList<>();
        for (River v : l.subList(0, Math.min(most, l.size()))) {
            Map<String, Object> m = identity(at, v, names);
            m.putAll(size(at, flow.get(v)));
            List<Object> pts = line(at, Stem.of(v), false, c -> in.contains(key(Math.floorDiv(hi(c), B), Math.floorDiv(lo(c), B))));
            int order = 0;
            for (int i = 0; i < v.cells.size(); i++) {
                int ci = hi(v.cells.get(i)), cj = lo(v.cells.get(i));
                if (!in.contains(key(Math.floorDiv(ci, B), Math.floorDiv(cj, B)))) continue;
                Block k = at.peek(Math.floorDiv(ci, B), Math.floorDiv(cj, B));
                if (k != null) order = Math.max(order, k.order[Math.floorMod(ci, B) * B + Math.floorMod(cj, B)]);
            }
            m.put("order", order);
            m.put("points", pts);
            out.add(m);
        }
        return out;
    }

    // =========================================================================
    // A picture for the export
    // =========================================================================

    /** The world's rivers a picture can show without working anything out: what is known already. */
    static final class Picture {
        private final Atlas at;
        private final Set<Long> known = new HashSet<>();
        /** Bends to draw: width (m), then start, bend and end as native i, j (columns unwrapped with the picture's). */
        final List<double[]> bends = new ArrayList<>();
        /** The named ones, largest first, as {@link #largest} writes them. */
        List<Object> rivers = List.of();
        private final Map<String, double[]> memo = new HashMap<>();
        /** Whether the picture shows how the rivers lie where the land is made ({@link ExplorerCourses}); whether any do. */
        private final boolean fine;
        boolean laid;

        /** The picture's middle column (blocks); NaN: it shows the whole planet. */
        private final double midX;

        private Picture(Atlas at, double midX, boolean fine) {
            this.at = at;
            this.fine = fine;
            this.midX = midX;
        }

        /** Block column x of a named river as the picture's box counts it: on over the planet's seam. */
        double unwrap(double x) {
            double per = at.planet && !Double.isNaN(midX) ? WorldPlanet.periodBlocks() : 0;
            return per > 0 ? x + Math.round((midX - x) / per) * per : x;
        }

        /** Whether the rivers at native pixel (i, j) are known. */
        boolean knows(double i, double j) {
            return known.contains(key(Math.floorDiv((int) Math.floor(i / HydroNetwork.CELL), B),
                    at.wrapBlock(Math.floorDiv((int) Math.floor(j / HydroNetwork.CELL), B))));
        }

        boolean any() {
            return !known.isEmpty();
        }

        private Block block(int ci, int cj) {
            int a = Math.floorDiv(ci, B), b = at.wrapBlock(Math.floorDiv(cj, B));
            return known.contains(key(a, b)) ? at.peek(a, b) : null;
        }

        private static int index(int ci, int cj) {
            return Math.floorMod(ci, B) * B + Math.floorMod(cj, B);
        }

        private int dir(int ci, int cj) {
            Block k = block(ci, cj);
            return k == null || !k.river(index(ci, cj)) ? -1 : k.dir[index(ci, cj)];
        }

        private int[] donor(int ci, int cj) {
            int[] best = null;
            float q = -1;
            for (int d : FLOW) {
                int i = ci - HydroNetwork.DI[d], j = cj - HydroNetwork.DJ[d];
                if (dir(i, j) != d) continue;
                float v = block(i, j).q[index(i, j)];
                if (v > q) {
                    q = v;
                    best = new int[]{i, j};
                }
            }
            return best;
        }

        /** Where a river cell is drawn (cells): its middle, evened out n times along its river, as the page draws it. */
        private double[] pos(int ci, int cj, int n) {
            if (n == 0) return new double[]{ci + 0.5, cj + 0.5};
            String k = n + ":" + ci + ":" + cj;
            double[] m = memo.get(k);
            if (m != null) return m;
            double[] p = pos(ci, cj, n - 1);
            int d = dir(ci, cj);
            int[] u = donor(ci, cj);
            double[] a = u != null ? pos(u[0], u[1], n - 1) : p, b = d >= 0 ? pos(ci + HydroNetwork.DI[d], cj + HydroNetwork.DJ[d], n - 1) : p;
            m = new double[]{(a[0] + 2 * p[0] + b[0]) / 4, (a[1] + 2 * p[1] + b[1]) / 4};
            memo.put(k, m);
            return m;
        }

        /** The rivers of cell (ci, cj) on its finished ground; null: not finished, or not shown so finely. */
        private List<com.github.xandergos.terraindiffusionmc.hydro.FinishedRivers.Course> ground(int ci, int cj) {
            ExplorerCourses.Cell c = fine ? ExplorerCourses.cell(at.key, ci, at.wrap(cj)) : null;
            return c == null ? null : c.courses();
        }

        /**
         * Where a river of the network goes over from cell (ci, cj) to the next one (cells): halfway between the places they
         * are drawn at (p, n), but where one of them is finished, where the ground has it cross their side; that side's
         * middle where the ground has no river there.
         */
        private double[] over(int ci, int cj, int d, double[] p, double[] n,
                              List<com.github.xandergos.terraindiffusionmc.hydro.FinishedRivers.Course> own,
                              List<com.github.xandergos.terraindiffusionmc.hydro.FinishedRivers.Course> next) {
            if (own == null && next == null) return new double[]{(p[0] + n[0]) / 2, (p[1] + n[1]) / 2};
            int ni = ci + HydroNetwork.DI[d], nj = cj + HydroNetwork.DJ[d], side = ExplorerCourses.side(d);
            int[] x = own != null ? ExplorerCourses.crossing(own, side, true) : ExplorerCourses.crossing(next, ExplorerCourses.across(side), false);
            if (x == null) return new double[]{(ci + ni + 1) / 2.0, (cj + nj + 1) / 2.0};
            var c = (own != null ? own : next).get(x[0]);
            return new double[]{(own != null ? ci : ni) + c.row()[x[1]] / (double) ExplorerCourses.SIDE,
                    (own != null ? cj : nj) + c.col()[x[1]] / (double) ExplorerCourses.SIDE};
        }

        /** The rivers of a finished cell, b unwrapped. */
        private void lay(int ci, int cj, List<com.github.xandergos.terraindiffusionmc.hydro.FinishedRivers.Course> l, float minW) {
            laid = true;
            double c = HydroNetwork.CELL, s = c / ExplorerCourses.SIDE;
            for (var o : l) {
                int last = o.row().length - 1;
                double[] m = null;
                for (int i = 0; i <= last && last > 0; i++) {
                    double[] p = {ci * c + o.row()[i] * s, cj * c + o.col()[i] * s};
                    double[] e = i == last ? p : new double[]{(p[0] + ci * c + o.row()[i + 1] * s) / 2, (p[1] + cj * c + o.col()[i + 1] * s) / 2};
                    if (m == null) m = p;
                    if (o.width()[i] >= minW) bends.add(new double[]{o.width()[i], m[0], m[1], p[0], p[1], e[0], e[1]});
                    m = e;
                }
            }
        }

        /** The bends of block (a, b), b unwrapped. */
        private void draw(int a, int b, float minW) {
            Block k = at.peek(a, at.wrapBlock(b));
            if (k == null) return;
            double c = HydroNetwork.CELL;
            if (fine) for (int i = 0; i < B * B; i++) {
                var l = ground(a * B + i / B, b * B + i % B);
                if (l != null) lay(a * B + i / B, b * B + i % B, l, minW);
            }
            for (int i = 0; i < B * B; i++) {
                if (!k.river(i) || k.dir[i] < 0) continue;
                double w = HydroNetwork.width(k.q[i]);
                if (w < minW) continue;
                int ci = a * B + i / B, cj = b * B + i % B, d = k.dir[i], ni = ci + HydroNetwork.DI[d], nj = cj + HydroNetwork.DJ[d];
                var own = ground(ci, cj);
                var next = ground(ni, nj);
                if (own != null && next != null) continue;
                double[] p = pos(ci, cj, 3), n = pos(ni, nj, 3), m = over(ci, cj, d, p, n, own, next);
                double mi = m[0], mj = m[1];
                if (own == null && donor(ci, cj) == null) bends.add(new double[]{w, p[0] * c, p[1] * c, mi * c, mj * c, mi * c, mj * c});
                if (next != null) continue;   // on from here it lies as the ground has it
                int f = dir(ni, nj);
                double ei, ej;
                if (f >= 0) {
                    int ui = ni + HydroNetwork.DI[f], uj = nj + HydroNetwork.DJ[f];
                    double[] e = over(ni, nj, f, n, pos(ui, uj, 3), null, ground(ui, uj));
                    ei = e[0];
                    ej = e[1];
                } else if (own != null) {
                    if (ExplorerCourses.crossing(own, ExplorerCourses.side(d), true) == null) continue;   // it ended before
                    ei = mi + 0.35 * HydroNetwork.DI[d];
                    ej = mj + 0.35 * HydroNetwork.DJ[d];
                    n = new double[]{ei, ej};
                } else {
                    ei = p[0] + 0.85 * (n[0] - p[0]);
                    ej = p[1] + 0.85 * (n[1] - p[1]);
                    n = new double[]{ei, ej};
                }
                bends.add(new double[]{w, mi * c, mj * c, n[0] * c, n[1] * c, ei * c, ej * c});
            }
        }
    }

    /** Pixels a cell of the network takes at least where a picture shows how its rivers lie, as on the page (RIV_FINE). */
    private static final double FINE = 8;

    /** The river of a cell: its id, its own name and its flow there; without an id there is none. */
    record Near(String id, String own, float q) {}

    /** Which river runs through a cell, with the explorer's own name for it, after all other work; null when it cannot be told now. */
    static void near(int ci, int cj, java.util.function.Consumer<Near> then) {
        Atlas at = atlas();
        if (at == null || !at.onWorld(ci)) then.accept(new Near("", "", 0));
        else submit(new Asked(at, ci, at.wrap(cj), then));
    }

    private static final class Asked extends Task {
        private final int ci, cj;
        private final java.util.function.Consumer<Near> then;
        private final Map<Long, River> owner = new HashMap<>();
        private Near got;

        Asked(Atlas at, int ci, int cj, java.util.function.Consumer<Near> then) {
            super(at, 9);
            this.ci = ci;
            this.cj = cj;
            this.then = then;
        }

        @Override
        boolean step() {
            Node n = at.node(ci, cj);
            if (!n.river()) {
                got = new Near("", "", 0);
                return true;
            }
            River r = riverAt(at, ci, cj, owner);
            if (!follow(at, r, owner)) return false;
            name(at, r, owner);
            ExplorerFeatures.River f = at.featured.get(r.source());
            got = new Near(f != null ? f.fid : sourceId(at, r.source()), nameOf(at, r, Map.of()), n.q);
            return true;
        }

        @Override
        void ended(String why) {
            then.accept(got);
        }
    }

    /** Names an area's rivers for an export. */
    private static final class Naming extends Task {
        final List<int[]> range;
        final float minW;
        final java.util.concurrent.CompletableFuture<List<Object>> out = new java.util.concurrent.CompletableFuture<>();

        Naming(Atlas at, List<int[]> range, float minW) {
            super(at, 0);
            this.range = range;
            this.minW = minW;
        }

        @Override
        boolean step() {
            out.complete(largest(at, range, minW, 400, new HashMap<>()));
            return true;
        }

        @Override
        void ended(String why) {
            out.complete(List.of());
        }
    }

    /**
     * The known rivers of at least width minW in a native box (i0, j0, i1, j1; null: the whole planet), drawn and named;
     * null when this world has none. Works nothing out but the names, for which it waits up to a minute. kmPx: the picture's
     * scale (km per pixel), which decides whether it shows how a river lies within a cell of the network.
     */
    static Picture picture(double[] box, float minW, double kmPx, java.util.function.BooleanSupplier cancelled) {
        Atlas at = atlas();
        if (at == null) return null;
        Picture p = new Picture(at, box == null ? Double.NaN : (box[1] + box[3]) / 2 * at.scale, at.cellKm / kmPx >= FINE);
        at.readKept();
        double px = B * (double) HydroNetwork.CELL;
        int half = WorldPlanet.PERIOD_CELLS / B / 2, a0, b0, a1, b1;
        if (box == null) {
            a0 = -WorldPlanet.POLE_CELLS / B - 1;
            a1 = WorldPlanet.POLE_CELLS / B;
            b0 = -half;
            b1 = half - 1;
        } else {
            a0 = (int) Math.floor(box[0] / px);
            b0 = (int) Math.floor(box[1] / px);
            a1 = (int) Math.floor(box[2] / px);
            b1 = (int) Math.floor(box[3] / px);
        }
        List<int[]> range = new ArrayList<>(), draw = new ArrayList<>();
        Set<Long> held = new HashSet<>(), inside = new HashSet<>();
        for (Block k : at.held()) held.add(key(k.a, k.b));
        boolean few = (long) (a1 - a0 + 1) * (b1 - b0 + 1) <= 4000;
        // one more block around: a line goes on past the edge
        for (int a = a0 - 1; a <= a1 + 1; a++) for (int b = b0 - 1; b <= b1 + 1; b++) {
            int bw = at.wrapBlock(b);
            if (!held.contains(key(a, bw)) && (!few || at.peek(a, bw) == null)) continue;
            p.known.add(key(a, bw));
            if (a < a0 || a > a1 || b < b0 || b > b1) continue;
            draw.add(new int[]{a, b});
            if (inside.add(key(a, bw))) range.add(new int[]{a, bw});
        }
        for (int[] d : draw) {
            if (cancelled.getAsBoolean()) return p;
            p.draw(d[0], d[1], minW);
        }
        p.memo.clear();
        if (range.isEmpty()) return p;
        Naming n = new Naming(at, range, minW);
        submit(n);
        for (int t = 0; t < 600 && !cancelled.getAsBoolean(); t++) {
            try {
                p.rivers = n.out.get(100, java.util.concurrent.TimeUnit.MILLISECONDS);
                break;
            } catch (java.util.concurrent.TimeoutException e) {
                // still at it
            } catch (InterruptedException | java.util.concurrent.ExecutionException e) {
                break;
            }
        }
        n.stop = true;
        return p;
    }

    /** Smallest width (m) drawn at a map scale (km per pixel) when none is chosen, as the page does. */
    static float suits(double kmPx) {
        return kmPx > 12 ? 400 : kmPx > 6 ? 300 : kmPx > 3 ? 200 : kmPx > 1.6 ? 120 : kmPx > 0.8 ? 80 : 50;
    }

    /** Line width (pixels) of a river w metres wide at a map scale, as the page does. */
    static double line(double w, double kmPx) {
        return Math.max(w / 1000 / kmPx, 0.6 + 0.78 * Math.max(0, Math.log(w / 25) / Math.log(2)));
    }
}
