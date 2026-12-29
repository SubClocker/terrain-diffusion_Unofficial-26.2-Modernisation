package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;
import com.github.xandergos.terraindiffusionmc.hydro.RiverRouter;
import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.infinitetensor.FloatTensor;
import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Comparator;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Provides terrain heightmap and biome data from the local WorldPipeline.
 *
 * <p>When scale=1 the pipeline is sampled at native model resolution directly.
 * When scale>1 the pipeline is sampled at native resolution and the result is
 * bilinearly upsampled, giving 1 block = nativeResolution/scale.
 */
public final class LocalTerrainProvider {
    private static final Logger LOG = LoggerFactory.getLogger(LocalTerrainProvider.class);

    private static final float NATIVE_RESOLUTION = WorldPipelineModelConfig.nativeResolution();

    private static final FastNoiseLite ELEV_NOISE_COARSE = makeFnl(99999, 1f/24f, 3, 2f, 0.5f);
    private static final FastNoiseLite ELEV_NOISE_FINE   = makeFnl(88888, 1f/6f,  2, 2f, 0.6f);

    private static FastNoiseLite makeFnl(int seed, float freq, int oct, float lac, float gain) {
        FastNoiseLite fnl = new FastNoiseLite(seed);
        fnl.SetNoiseType(FastNoiseLite.NoiseType.Perlin);
        fnl.SetFrequency(freq);
        fnl.SetFractalType(FastNoiseLite.FractalType.FBm);
        fnl.SetFractalOctaves(oct);
        fnl.SetFractalLacunarity(lac);
        fnl.SetFractalGain(gain);
        return fnl;
    }

    public static final class HeightmapData {
        public final short[][] heightmap;
        public final short[][] biomeIds;
        /** Mean elevation (m) within ~1 km, for geology: how far the strata are uplifted. May be null. */
        public final short[][] regional;
        /** River water surface (m) per column, {@link #NO_WATER} where there is none; null when the tile has no river. */
        public final short[][] water;
        /** River current per column (angle in the high byte, 256 steps from +X towards +Z; strength in the low byte), or null. */
        public final short[][] flow;
        /** Shore zones of coast version 1 ({@link CoastStep}), H x W row-major, or null (classic worlds, inland tiles). */
        public short[] shore;
        public final int width;
        public final int height;
        /** Climate and landform on a coarse grid, for the vegetation (see {@link FloraGrid}); null when unknown. */
        public FloraGrid flora;
        /**
         * feat-desert: desert surface class per column ({@link DesertDunes}: 0 none), or null (desert version 0 and
         * tiles without desert). Set once, right after construction, by the tile generator.
         */
        public byte[][] desert;
        /**
         * Relief version 7: the river bed per channel column ({@link Riverbed}: grain size and
         * morphological unit; 0 unknown), or null. Set once, right after construction.
         */
        public byte[][] bed;
        /**
         * How fast the river's water runs per column ({@link com.github.xandergos.terraindiffusionmc.hydro.RiverHydraulics#speed};
         * 0 still or no water), or null. Set once, right after construction.
         */
        public byte[][] speed;
        /**
         * Rockfall talus per column ({@link Talus}: sorting zone, loose thickness, height of the source cliff), or null
         * (talus off, small scales). Set once, right after construction, by the tile generator.
         */
        public short[][] talus;
        /** Former glacial ice extent and its flow on the tile's native grid ({@link GlacialDeposits}), or null. */
        public GlacialDeposits.Tile glacial;

        public static final short NO_WATER = RiverCarver.NO_WATER;

        public HeightmapData(short[][] heightmap, short[][] biomeIds, int width, int height) {
            this(heightmap, biomeIds, null, null, width, height);
        }

        public HeightmapData(short[][] heightmap, short[][] biomeIds, short[][] regional, int width, int height) {
            this(heightmap, biomeIds, regional, null, width, height);
        }

        public HeightmapData(short[][] heightmap, short[][] biomeIds, short[][] regional, short[][] water,
                             int width, int height) {
            this(heightmap, biomeIds, regional, water, null, width, height);
        }

        public HeightmapData(short[][] heightmap, short[][] biomeIds, short[][] regional, short[][] water,
                             short[][] flow, int width, int height) {
            this.heightmap = heightmap;
            this.biomeIds  = biomeIds;
            this.regional  = regional;
            this.water     = water;
            this.flow      = flow;
            this.width     = width;
            this.height    = height;
        }
    }

    /**
     * A tile is a function of its block window, the world scale and the seed. All three are in
     * the key, so a tile made before the world's scale and seed were known (vanilla starts its
     * stronghold search while the level is still loading) can never be served afterwards.
     */
    private static record CacheKey(int i1, int j1, int i2, int j2, int scale, long seed, long options, int world) {
        /** Of the world that is open ({@link WorldCaches#number}). */
        CacheKey(int i1, int j1, int i2, int j2, int scale, long seed, long options) {
            this(i1, j1, i2, j2, scale, seed, options, WorldCaches.number());
        }

        boolean ofThisWorld() {
            return world == WorldCaches.number();
        }
    }
    private static record CacheEntry(HeightmapData data, AtomicLong lastAccessed) {}

    private static final int MAX_CACHE_SIZE = 64;
    private static final int MAX_CACHE_SIZE_HEADROOM = 8;
    private static final Map<CacheKey, CacheEntry> CACHE = WorldCaches.kept(new ConcurrentHashMap<>());
    private static final AtomicLong CACHE_CLOCK = new AtomicLong();
    private static final Map<CacheKey, Future<HeightmapData>> PENDING = WorldCaches.kept(new ConcurrentHashMap<>());
    /**
     * Single thread for pipeline.get() so MemoryTileStore is not accessed concurrently. Its queue is
     * ordered by {@link Job#priority}, then by arrival: what a person is waiting to see (the explorer,
     * the spawn search) and a change of world go first, then the game's tiles and the weather's
     * climate requests in the order they came; the distant view ({@link Wish#background}) after them, and
     * last what is worked out ahead of the tiles ({@link #lookAhead}, {@link Behind#last}). Every job is a function of the world alone, so the
     * order changes how long each waits and nothing else.
     */
    private static final java.util.concurrent.ThreadPoolExecutor INFERENCE_EXECUTOR = new java.util.concurrent.ThreadPoolExecutor(1, 1,
            0L, java.util.concurrent.TimeUnit.MILLISECONDS, new java.util.concurrent.PriorityBlockingQueue<>(), r -> {
        Thread t = new Thread(r, "terrain-diffusion-inference");
        t.setDaemon(true);
        return t;
    });
    /**
     * {@link Job} priorities: lower runs first. COMING, the tile a player flies towards, goes before BEHIND and BACKGROUND, because he stands before
     * it in seconds, while nobody stands still for the other two. AHEAD is what nobody has asked for yet (deltas grown before a tile needs
     * them): it stays the last of all, also behind the distant view, starts only when nothing else waits and gives way to
     * anything before the next window of a model. Any other priority may be put in between, as long as AHEAD keeps the
     * highest number and what somebody waits for stays below BACKGROUND.
     */
    private static final int INTERACTIVE = 0, TILE = 1, COMING = 2, BEHIND = 3, BACKGROUND = 4, AHEAD = 5;
    private static final AtomicLong JOB_CLOCK = new AtomicLong();
    /** The task the inference thread is at; no other thread looks at it. */
    private static Job<?> running;

    /** A task of the inference thread with its place in the queue. */
    private static class Job<T> extends FutureTask<T> implements Comparable<Job<?>> {
        volatile int priority;   // (changed only while it is not in the queue)
        final long order = JOB_CLOCK.incrementAndGet();
        private final Wish wish;
        /** Asked for ahead of time: by whom, or null. */
        volatile Behind behind;
        /** Asked for ahead of time, but by now somebody is held up without it. */
        volatile boolean wanted;

        Job(Callable<T> task, int priority) {
            this(task, priority, null);
        }

        Job(Callable<T> task, int priority, Wish wish) {
            super(task);
            this.priority = priority;
            this.wish = wish;
        }

        /** Its wish is gone: not begun any more, or ended before the next window of a model; who waits for it is told at once. */
        void letGo() {
            INFERENCE_EXECUTOR.remove(this);
            cancel(false);
        }

        /** Whether nobody waits for it any more. */
        boolean unwanted() {
            return wish != null && wish.gone;
        }

        @Override
        public void run() {
            RUNNING.set(this);
            running = this;
            try {
                super.run();
            } finally {
                running = null;
                RUNNING.remove();
            }
        }

        @Override
        public int compareTo(Job<?> o) {
            return priority != o.priority ? Integer.compare(priority, o.priority) : Long.compare(order, o.order);
        }
    }

    /**
     * The making of a tile, which several may wait for: it is let go when all of them have let go, and never while one waits
     * who did not ask in a {@link Wish}.
     */
    private static final class Tile extends Job<HeightmapData> {
        private final java.util.Set<Wish> wishes = new java.util.HashSet<>();
        private boolean needed;

        Tile(Callable<HeightmapData> task, int priority) {
            super(task, priority);
        }

        /** Somebody waits for it, with a wish or without (null). @return false when it has been let go: it is to be begun again */
        synchronized boolean waitedFor(Wish w) {
            if (isCancelled()) return false;
            if (w == null) needed = true;
            else wishes.add(w);
            return true;
        }

        @Override
        synchronized boolean unwanted() {
            if (needed || wishes.isEmpty()) return false;
            for (Wish w : wishes) if (!w.gone) return false;
            return true;
        }

        @Override
        synchronized void letGo() {
            if (unwanted()) super.letGo();
        }
    }

    /** Terrain asked for that nobody waits for any more ({@link Wish#drop}). */
    public static final class Unwanted extends RuntimeException {
        public Unwanted() {
            super("no longer wanted", null, false, false);
        }
    }

    /**
     * What the terrain asked for in {@link #forWish} is needed for. When it is dropped, whoever asked gets {@link Unwanted}:
     * work that waits for its turn is not begun, and work under way ends before the next window of a model. The windows
     * made by then are kept.
     */
    public static final class Wish {
        private final boolean background;
        private volatile boolean gone;
        /** Whether it holds for whole tiles too; else a tile once begun is made to its end. */
        private final boolean tiles;
        private final java.util.List<Job<?>> jobs = new java.util.ArrayList<>(1);

        public Wish() {
            this(false, false);
        }

        private Wish(boolean background, boolean tiles) {
            this.background = background;
            this.tiles = tiles;
        }

        /**
         * A wish nobody waits for with a game standing still: it is served last, and gives way in the middle, before the
         * next window of a model, as soon as anything else is asked for. Whoever asked gets {@link Unwanted} then too, and
         * asks again later ({@link #dropped} tells the two apart).
         */
        public static Wish background() {
            return new Wish(true, false);
        }

        /** A wish in which whole tiles ({@link LocalTerrainProvider#fetchHeightmap}) are let go too. */
        public static Wish withTiles() {
            return new Wish(false, true);
        }

        public boolean dropped() {
            return gone;
        }

        public void drop() {
            List<Job<?>> waited;
            synchronized (this) {
                gone = true;
                waited = List.copyOf(jobs);
            }
            for (Job<?> j : waited) j.letGo();
        }

        private synchronized void waitsFor(Job<?> j) {
            if (gone) throw refuse();
            jobs.add(j);
        }

        private synchronized void doneWith(Job<?> j) {
            jobs.remove(j);
        }
    }

    /**
     * What the open world wants of the land for chunks and parts of chunks that are not begun ({@link #forWorld}), and for
     * what is made again in the background: gone as soon as its server is told to stop, so that neither closing it nor opening
     * the next one waits for land nobody will see.
     */
    private static volatile Wish world = Wish.withTiles();

    /** The server of the open world stops: see {@link #world}. The next world that is opened has a wish of its own. */
    public static void dropWorld() {
        world.drop();
        endAhead();
        Coming.drop();
    }

    /** Whether {@link #dropWorld} was called and no world was opened since. */
    public static boolean worldDropped() {
        return world.gone;
    }

    /** Does {@code task}; the terrain it asks for is let go when the server of the open world stops, and whoever waits gets {@link Unwanted}. */
    public static void forWorld(Runnable task) {
        try {
            forWish(world, () -> {
                task.run();
                return null;
            });
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Whether the terrain this thread asks for is let go: its {@link Wish}, or what it makes ahead of time ({@link Behind}).
     * What it works out then may lack something, and whoever waits for it and is not let go himself makes it himself.
     */
    public static boolean letGo() {
        Wish w = WISH.get();
        if (w != null && w.gone) return true;
        Behind b = Behind.mine();
        return b != null && b.dropped;
    }

    /** Whether land was refused to a thread since it last asked {@link #refused}. */
    private static final ThreadLocal<boolean[]> REFUSED = ThreadLocal.withInitial(() -> new boolean[1]);

    /** Whether this thread was refused land since it last asked here, whoever has caught that on the way: what it made meanwhile may lack something. */
    public static boolean refused() {
        boolean[] r = REFUSED.get();
        boolean any = r[0];
        r[0] = false;
        return any;
    }

    /** The land this thread asked for is not wanted any more. */
    private static Unwanted refuse() {
        REFUSED.get()[0] = true;
        return new Unwanted();
    }

    /** The same for a thread that works ahead of time ({@link Behind}). */
    private static java.util.concurrent.CancellationException refuseAhead() {
        REFUSED.get()[0] = true;
        return new java.util.concurrent.CancellationException("the world is closed");
    }

    private static final ThreadLocal<Wish> WISH = new ThreadLocal<>();
    private static final ThreadLocal<Job<?>> RUNNING = new ThreadLocal<>();

    static {
        com.github.xandergos.terraindiffusionmc.infinitetensor.InfiniteTensor.beforeWindow = () -> {
            Job<?> r = RUNNING.get();
            Coming.giveWay(r);
            if (r != null && (r.unwanted() || r.priority == BACKGROUND && othersWait()
                    // (whatever it is that waits, and however it came into the queue)
                    || r.priority == AHEAD && r.behind == null && !INFERENCE_EXECUTOR.getQueue().isEmpty())) throw new Unwanted();
            Behind.giveWay();   // (only for its own jobs: the distant view has a place of its own after them)
        };
        // (seconds may lie between two windows: the coast's and the glaciers' ground, the streams)
        com.github.xandergos.terraindiffusionmc.infinitetensor.InfiniteTensor.beforePiece = () -> {
            Job<?> r = RUNNING.get();
            if (r == null || r.priority != AHEAD) return;
            if (r.unwanted() || r.behind == null && !INFERENCE_EXECUTOR.getQueue().isEmpty()) throw new Unwanted();
            Behind.giveWay();
        };
    }

    /** Whether anything but the distant view stands in the inference thread's queue. */
    private static boolean othersWait() {
        return INFERENCE_EXECUTOR.getQueue().peek() instanceof Job<?> j && j.priority < BACKGROUND;
    }

    /** The wish this thread asks under; null for none. */
    static Wish wish() {
        return WISH.get();
    }

    /** Does {@code task}; the terrain this thread asks for in it can be let go with {@link Wish#drop}. */
    public static <T> T forWish(Wish wish, Callable<T> task) throws Exception {
        Wish before = WISH.get();
        WISH.set(wish);
        try {
            return task.call();
        } finally {
            if (before == null) WISH.remove();
            else WISH.set(before);
        }
    }

    private static volatile LocalTerrainProvider INSTANCE;
    private static long instanceSeed;
    /** The continent size the pipeline is built for; part of every tile's cache key, like the seed. */
    private static volatile ContinentSize instanceContinents = ContinentSize.DEFAULT;
    /** Whether the pipeline is built for a planet world. */
    private static volatile boolean instancePlanet = false;
    /** Whether the planet the pipeline is built for has its relief from the plates. */
    private static volatile int instanceTectonics = 0;
    /** {@link TerrainDiffusionConfig#landVersion()} the pipeline is built for. */
    private static volatile int instanceLand = TerrainDiffusionConfig.landVersion();

    private final WorldPipeline pipeline;

    private static final Object INIT_LOCK = new Object();

    private LocalTerrainProvider(long seed, ContinentSize continents, boolean planet, PipelineModels models) {
        this.pipeline = new WorldPipeline(seed, continents, planet, models);
    }

    /**
     * Builds the terrain for the world's seed, continent size and planet, all but the seed from the settings that are set
     * by now; does nothing when it is built for them already. The pipeline is made once; later worlds reuse it
     * ({@link #open}). A world that is being opened goes through {@link #startWorld}.
     */
    public static synchronized void init(long seed) {
        ContinentSize continents = ContinentSize.current();
        boolean planet = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.active();
        int plates = com.github.xandergos.terraindiffusionmc.world.WorldTectonics.version();
        if (INSTANCE == null || instanceSeed != seed || instanceContinents != continents || instancePlanet != planet
                || planet && instanceTectonics != plates || instanceLand != TerrainDiffusionConfig.landVersion()) startWorld(seed);
    }

    /**
     * A world is opened, its settings are set: builds the terrain for it and drops everything worked out before, always,
     * also when it is the world that was open last. Every setting and every option of the file may have changed since then,
     * and few of the caches know them all ({@link WorldCaches}).
     */
    public static synchronized void startWorld(long seed) {
        if (world.gone) world = Wish.withTiles();
        StartProgress.enter(StartProgress.Stage.MODELS);
        PipelineModels.awaitLoad();
        PipelineModels models = PipelineModels.getInstance();
        if (models == null) throw new IllegalStateException("PipelineModels failed to load");
        StartProgress.enter(StartProgress.Stage.LAND);
        if (INSTANCE == null) {
            instancePlanet = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.active();
            instanceTectonics = com.github.xandergos.terraindiffusionmc.world.WorldTectonics.version();
            instanceContinents = ContinentSize.current();
            instanceSeed = seed;
            instanceLand = TerrainDiffusionConfig.landVersion();
            modelDetailMode = TerrainDiffusionConfig.experimentalModelDetail();
            INSTANCE = new LocalTerrainProvider(seed, instanceContinents, instancePlanet, models);
            WorldCaches.empty();
            return;
        }
        LocalTerrainProvider provider = INSTANCE;
        try {
            submitToInferenceThread(() -> {
                provider.open(seed);
                return null;
            });
        } catch (Exception e) {
            throw new RuntimeException("Failed to switch the terrain seed", e);
        }
    }

    /** Tiles that are being made or wait for it. */
    public static int tilesWaiting() {
        return PENDING.size();
    }

    /**
     * The world is closed: whoever is still at work for it (chunks, villages, the explorer) puts nothing in from here on,
     * and nothing of it is left for the next one. The terrain then follows the settings that are set with no world open, as
     * soon as the tile being made is done; the server does not wait for that.
     */
    public static void closeWorld() {
        StartProgress.enter(StartProgress.Stage.NONE);
        LocalTerrainProvider provider = INSTANCE;
        if (provider == null) return;
        dropWorld();
        WorldCaches.empty();
        int closed = WorldCaches.number();
        INFERENCE_EXECUTOR.execute(new Job<Void>(() -> {
            if (WorldCaches.open(closed)) provider.open(instanceSeed);
            return null;
        }, INTERACTIVE));
    }

    /**
     * Switches to the world with this seed and the settings that are set. On the inference thread, between tiles, never
     * under a tile being computed.
     */
    private void open(long seed) {
        ContinentSize continents = ContinentSize.current();
        boolean planet = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.active();
        int plates = com.github.xandergos.terraindiffusionmc.world.WorldTectonics.version();
        int land = TerrainDiffusionConfig.landVersion();
        long t0 = System.nanoTime();
        modelDetailMode = TerrainDiffusionConfig.experimentalModelDetail();
        pipeline.setWorld(seed, continents, planet);
        aheadOf = null;
        instanceSeed = seed;
        instanceContinents = continents;
        instancePlanet = planet;
        instanceTectonics = plates;
        instanceLand = land;
        // once more: another thread may have asked about the last world while this one was made
        WorldCaches.empty();
        LOG.info("Terrain Diffusion: terrain ready for another world in {} ms", (System.nanoTime() - t0) / 1_000_000);
    }

    /** The live pipeline or null, without building one (SeaIceField, open seas). */
    static WorldPipeline livePipeline() { LocalTerrainProvider p = INSTANCE; return p == null ? null : p.pipeline; }

    public static LocalTerrainProvider getInstance() {
        if (INSTANCE != null) return INSTANCE;

        synchronized(INIT_LOCK) {
            if (INSTANCE != null) return INSTANCE;
            PipelineModels.awaitLoad();
            PipelineModels models = PipelineModels.getInstance();
            if (models == null) throw new IllegalStateException("PipelineModels failed to load");
            instancePlanet = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.active();
            instanceTectonics = com.github.xandergos.terraindiffusionmc.world.WorldTectonics.version();
            INSTANCE = new LocalTerrainProvider(0L, ContinentSize.current(), instancePlanet, models);
            instanceSeed = 0L;
            instanceContinents = ContinentSize.current();
        }

        return INSTANCE;
    }

    public static void clearCache() {
        CACHE.clear();
        PENDING.clear();
    }

    // =========================================================================
    // Explorer API — all pipeline calls routed through INFERENCE_EXECUTOR
    // =========================================================================

    /** Returns the current world seed used by the pipeline. */
    public static long getSeed() {
        return instanceSeed;
    }

    /** Returns the continent size the pipeline is built for. */
    public static ContinentSize getContinentSize() {
        return instanceContinents;
    }

    /**
     * Run elevation and climate inference on the inference thread.
     *
     * @return float[2]: [0] = elev (H*W), [1] = climate (5*H*W, or null)
     */
    public static float[][] getPipelineData(int i1, int j1, int i2, int j2, boolean withClimate) throws Exception {
        return submitToInferenceThread(() -> getInstance().pipeline.get(i1, j1, i2, j2, withClimate));
    }

    /**
     * Fetch a coarse tensor slice on the inference thread.
     * Coordinates are in coarse index units (1 unit = 256 native pixels).
     *
     * @return FloatTensor with shape [7, ci1-ci0, cj1-cj0]
     */
    public static FloatTensor getPipelineCoarse(int ci0, int cj0, int ci1, int cj1) throws Exception {
        return submitToInferenceThread(() -> getInstance().pipeline.getCoarseSlice(ci0, cj0, ci1, cj1));
    }

    /**
     * Mean heights (m) of coarse cells (rows ci0..ci1, columns cj0..cj1) as the terrain models draw them, row by row. Any thread:
     * the one that runs the models works them out itself, the others wait for it.
     */
    public static float[] coarseHeights(int ci0, int cj0, int ci1, int cj1) {
        Callable<float[]> task = () -> {
            FloatTensor t = getInstance().pipeline.getCoarseSlice(ci0, cj0, ci1, cj1);
            int n = (ci1 - ci0) * (cj1 - cj0);
            float[] out = new float[n];
            for (int k = 0; k < n; k++) {
                float w = t.data[6 * n + k], e = w > 1e-6f ? t.data[k] / w : 0f;
                out[k] = Math.signum(e) * e * e;
            }
            return out;
        };
        try {
            return onInferenceThread() ? task.call() : submitToInferenceThread(task);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("the coarse heights of cells " + ci0 + ", " + cj0, e);
        }
    }

    /**
     * Drainage of n x n coarse cells ({@link com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork#survey}): needs
     * the coarse step of the terrain models only. In a world without rivers the discharge is 0 and no cell is a river.
     */
    public static float[][] getHydroSurvey(int ci0, int cj0, int n) throws Exception {
        return submitToInferenceThread(() -> {
            float[][] s = getInstance().pipeline.hydro().survey(ci0, cj0, n);
            if (!com.github.xandergos.terraindiffusionmc.world.WorldRivers.enabled())
                for (int k = 0; k < n * n; k++) {
                    s[3][k] = 0f;
                    s[5][k] = (int) s[5][k] & com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork.SEA;
                }
            return s;
        });
    }

    /**
     * The world's settings that decide where land, climate and rivers are, as one number that is the same whenever this
     * world is opened (unlike {@link #cacheStamp}, which counts changes within a session).
     */
    public static long landStamp() {
        long o = (((com.github.xandergos.terraindiffusionmc.world.WorldRivers.enabled() ? 1 : 0) * 64L
                + com.github.xandergos.terraindiffusionmc.world.WorldTerrain.version()) * 64
                + ContinentSize.current().ordinal()) * 4
                + (com.github.xandergos.terraindiffusionmc.world.WorldTectonics.on() ? 2 : 0)
                + (com.github.xandergos.terraindiffusionmc.world.WorldPlanet.active() ? 1 : 0);
        // (worlds of the first plates keep the number they had)
        if (com.github.xandergos.terraindiffusionmc.world.WorldTectonics.version() >= com.github.xandergos.terraindiffusionmc.world.WorldTectonics.MARGINS) o |= 1L << 40;
        return (instanceSeed * 31L + WorldScaleManager.getCurrentScale()) * 1_000_003L + o;
    }

    /** Whether the calling thread is the one that runs the terrain models: it must never wait for what it makes itself. */
    public static boolean onInferenceThread() {
        return Thread.currentThread().getName().equals("terrain-diffusion-inference");
    }

    /**
     * The climate of a window of native pixels without the local elevation term ({@link WorldPipeline#getClimateBase}):
     * (5, H, W) flat, sea-level temperature, temperature SD, precipitation, precipitation CV and lapse rate. For the
     * explorer; runs on the inference thread and only reads.
     */
    public static float[] getPipelineClimateBase(int i1, int j1, int i2, int j2) throws Exception {
        return submitToInferenceThread(() -> getInstance().pipeline.getClimateBase(i1, j1, i2, j2));
    }

    /**
     * The conditioning climate of coarse rows ci0..ci1 and columns cj0..cj1
     * ({@link WorldPipeline#conditioningClimate}); null before the pipeline exists. No model runs: any thread.
     */
    public static float[][] conditioningClimate(int ci0, int cj0, int ci1, int cj1) {
        LocalTerrainProvider p = INSTANCE;
        return p == null ? null : p.pipeline.conditioningClimate(ci0, cj0, ci1, cj1);
    }

    /**
     * Change the world seed used by the pipeline and clear all caches.
     * Note: this also affects terrain generation for new Minecraft chunks.
     */
    public static void changeSeedFromExplorer(long newSeed) throws Exception {
        submitToInferenceThread(() -> {
            // (with the open world's continent size; the default with no world open)
            getInstance().open(newSeed);
            return null;
        });
    }

    /**
     * Hydrology of a block of coarse cells (rows ci0..ci1, columns cj0..cj1), solved on the
     * inference thread. For the explorer and tools; terrain generation calls the network directly.
     */
    public static com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork.Cell[] getHydroCells(
            int ci0, int cj0, int ci1, int cj1) throws Exception {
        return submitToInferenceThread(() -> {
            var net = getInstance().pipeline.hydro();
            var out = new com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork.Cell[(ci1 - ci0) * (cj1 - cj0)];
            for (int i = ci0; i < ci1; i++)
                for (int j = cj0; j < cj1; j++)
                    out[(i - ci0) * (cj1 - cj0) + (j - cj0)] = net.cell(i, j);
            return out;
        });
    }

    /** How long (s) a request of {@link #getHydroCoarse} waits behind the game's tiles before it goes ahead of them once. */
    private static final int HYDRO_PATIENCE_S = 5;
    /** When the request of {@link #getHydroCoarse} that has not had its turn yet was made ({@link System#nanoTime}); 0: none waits. */
    private static volatile long hydroAsked;

    /** Seconds a request of {@link #getHydroCoarse} has been waiting for its turn behind other terrain; 0 when none waits. */
    public static double hydroWait() {
        long t = hydroAsked;
        return t == 0 ? 0 : Math.max(0, System.nanoTime() - t) / 1e9;
    }

    /**
     * A coarse slice exactly as this world's drainage network reads it ({@link WorldPipeline#getHydroCoarse}), for the
     * explorer's own copy of the network, which does the rest of the work on its own thread. Unlike the other requests of
     * the explorer it queues among the game's tiles; only when it has waited {@value #HYDRO_PATIENCE_S} s does it take the
     * next turn. Ask for one window of the coarse model at a time, so no tile waits longer than for one run of it.
     */
    public static FloatTensor getHydroCoarse(int ci0, int cj0, int ci1, int cj1) throws Exception {
        java.util.concurrent.CompletableFuture<FloatTensor> result = new java.util.concurrent.CompletableFuture<>();
        java.util.concurrent.atomic.AtomicBoolean begun = new java.util.concurrent.atomic.AtomicBoolean();
        Callable<Void> once = () -> {
            if (!begun.compareAndSet(false, true)) return null;   // the other of the two jobs had its turn
            hydroAsked = 0;
            try {
                result.complete(getInstance().pipeline.getHydroCoarse(ci0, cj0, ci1, cj1));
            } catch (Throwable e) {
                result.completeExceptionally(e);
            }
            return null;
        };
        hydroAsked = Math.max(1, System.nanoTime());
        INFERENCE_EXECUTOR.execute(new Job<>(once, TILE));
        try {
            return result.get(HYDRO_PATIENCE_S, java.util.concurrent.TimeUnit.SECONDS);
        } catch (java.util.concurrent.TimeoutException e) {
            if (!begun.get()) INFERENCE_EXECUTOR.execute(new Job<>(once, INTERACTIVE));
            return result.get();
        } finally {
            hydroAsked = 0;
        }
    }

    /** Runs {@code task} with this world's drainage network on the inference thread and waits for it. */
    public static <T> T withHydro(java.util.function.Function<com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork, T> task)
            throws Exception {
        return submitToInferenceThread(() -> task.apply(getInstance().pipeline.hydro()));
    }

    /** River courses of a block of coarse cells (rows ci0..ci1, columns cj0..cj1), for the explorer and tools. */
    public static com.github.xandergos.terraindiffusionmc.hydro.RiverRouter.CellRivers[] getRiverCells(
            int ci0, int cj0, int ci1, int cj1) throws Exception {
        return submitToInferenceThread(() -> {
            var router = getInstance().pipeline.rivers();
            var out = new com.github.xandergos.terraindiffusionmc.hydro.RiverRouter.CellRivers[(ci1 - ci0) * (cj1 - cj0)];
            for (int i = ci0; i < ci1; i++)
                for (int j = cj0; j < cj1; j++)
                    out[(i - ci0) * (cj1 - cj0) + (j - cj0)] = router.cell(i, j);
            return out;
        });
    }

    /**
     * The rivers of coarse cell (ci, cj) as they lie on its finished ground, for a map: null where the cell is not finished,
     * a record without courses where it is and has no river. Never computes; safe from any thread. Every cell is told of as
     * it is finished: {@link com.github.xandergos.terraindiffusionmc.hydro.FinishedRivers#listen}.
     */
    public static com.github.xandergos.terraindiffusionmc.hydro.FinishedRivers finishedRivers(int ci, int cj) {
        LocalTerrainProvider p = INSTANCE;
        var r = p == null ? null : p.pipeline.rivers();
        return r == null ? null : r.finished(ci, cj);
    }

    /**
     * Elevation (m), mean temperature (degC), annual precipitation (mm), temperature seasonality
     * (BIO4) and precipitation seasonality (BIO15, %) of coarse cell (ci, cj) where the drainage
     * network has already been solved there, else null. Never computes; safe
     * from any thread.
     */
    public static float[] peekClimate(int ci, int cj) {
        LocalTerrainProvider p = INSTANCE;
        if (p == null) return null;
        var h = p.pipeline.hydro();
        if (instancePlanet) cj = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.wrap(cj, com.github.xandergos.terraindiffusionmc.world.WorldPlanet.PERIOD_CELLS);
        float[] c = h != null ? h.peekClimate(ci, cj) : null;
        PlanetMap pm = c != null && instancePlanet ? p.pipeline.planet() : null;
        if (pm != null) {   // the rivers' cells keep the climate that carves the ground; the world's own is asked for here
            float[] y = pm.yearShift(cj, ci);
            c[1] += y[0];
            c[3] = Math.max(0f, c[3] + y[1]);
        }
        return c;
    }

    /** Regions of the drainage network asked for by {@link #requestClimate} and not solved yet. */
    private static final java.util.Set<Long> CLIMATE_REQUESTS = ConcurrentHashMap.newKeySet();
    /** At most this many such regions queued at once, so they never hold up the terrain for long. */
    private static final int MAX_CLIMATE_REQUESTS = 2;

    /**
     * Has the drainage network's region holding coarse cell (ci, cj) solved on the inference thread,
     * so {@link #peekClimate} answers there afterwards. The terrain solves regions only where it makes
     * new ground: in a world loaded where all the ground is made already, the weather would otherwise
     * never know the climate. Returns at once; safe from any thread.
     */
    public static void requestClimate(int ci, int cj) {
        LocalTerrainProvider p = INSTANCE;
        if (p == null || p.pipeline.hydro() == null) return;
        if (instancePlanet) cj = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.wrap(cj, com.github.xandergos.terraindiffusionmc.world.WorldPlanet.PERIOD_CELLS);
        final int cjw = cj;
        long key = com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork.regionKey(ci, cj);
        if (CLIMATE_REQUESTS.size() >= MAX_CLIMATE_REQUESTS || !CLIMATE_REQUESTS.add(key)) return;
        solveClimate(p, ci, cjw, key, world);
    }

    /**
     * In a 1:1 world the weather looks as far as in any other, 500 km, but that is far beyond the land the player sees, and some thirty windows of the
     * coarse model: there it comes after all land that somebody waits for, gives way to it before each window, and begins again when nobody waits.
     * (What is made stays; the weather takes middling ground until it knows better, as it always did.)
     */
    private static void solveClimate(LocalTerrainProvider p, int ci, int cj, long key, Wish of) {
        boolean last = com.github.xandergos.terraindiffusionmc.world.ExactPlaces.on();
        try {
            INFERENCE_EXECUTOR.execute(new Job<Void>(() -> {
                boolean again = false;
                try {
                    var h = p.pipeline.hydro();
                    if (h != null && h.peekClimate(ci, cj) == null) h.solveRegion(ci, cj);
                } catch (Unwanted e) {
                    again = last && !of.gone;   // (else the world is being closed)
                } catch (Throwable e) {
                    LOG.warn("Could not solve the climate around coarse cell ({}, {})", ci, cj, e);
                } finally {
                    if (!again) CLIMATE_REQUESTS.remove(key);
                }
                if (again) solveClimate(p, ci, cj, key, of);
                return null;
            }, last ? BACKGROUND : TILE, of));
        } catch (java.util.concurrent.RejectedExecutionException e) {
            CLIMATE_REQUESTS.remove(key);
        }
    }

    /** Low-frequency elevation (m) at latent resolution, for the explorer and tools. */
    public static float[] getLowfreq(int li0, int lj0, int li1, int lj1) throws Exception {
        return submitToInferenceThread(() -> getInstance().pipeline.getLowfreqElevation(li0, lj0, li1, lj1));
    }

    /** Change to a random new seed; returns the new seed value. */
    public static long generateRandomSeedFromExplorer() throws Exception {
        long newSeed = new Random().nextLong();
        changeSeedFromExplorer(newSeed);
        return newSeed;
    }

    /**
     * The cached tile holding block column (x, z), or null when it has not been generated: never
     * starts generation, so it is safe on the client and in entity ticks.
     */
    public static HeightmapData peekTile(int x, int z) {
        if (instancePlanet) x = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.wrapBlockX(x);
        int tileSize = TerrainDiffusionConfig.tileSize();
        int shift = Integer.numberOfTrailingZeros(tileSize);
        int x0 = (x >> shift) << shift, z0 = (z >> shift) << shift;
        CacheEntry e = CACHE.get(new CacheKey(z0, x0, z0 + tileSize, x0 + tileSize, WorldScaleManager.getCurrentScale(),
                instanceSeed, worldOptions()));
        return e != null ? e.data : null;
    }

    /** Whether {@link #peekTile} answers for all blocks from (x0, z0) to (x1, z1). */
    public static boolean atHand(int x0, int z0, int x1, int z1) {
        int shift = Integer.numberOfTrailingZeros(TerrainDiffusionConfig.tileSize());
        for (int tz = z0 >> shift; tz <= z1 >> shift; tz++)
            for (int tx = x0 >> shift; tx <= x1 >> shift; tx++) if (peekTile(tx << shift, tz << shift) == null) return false;
        return true;
    }

    /** Tiles asked for by {@link #requestTiles} and not made yet. */
    private static final java.util.Set<CacheKey> TILE_REQUESTS = ConcurrentHashMap.newKeySet();
    /** At most this many at once, made one after the other, so that new ground never waits for more than one of them. */
    private static final int MAX_TILE_REQUESTS = 9;
    /** After a tile that could not be made: none is asked for before this time. */
    private static volatile long tileRequestsFrom = System.nanoTime();
    private static final ExecutorService TILE_REQUESTER = new java.util.concurrent.ThreadPoolExecutor(1, 1,
            30L, java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.LinkedBlockingQueue<>(), r -> {
        Thread t = new Thread(r, "terrain-diffusion-tile-requests");
        t.setDaemon(true);
        return t;
    });

    static {
        ((java.util.concurrent.ThreadPoolExecutor) TILE_REQUESTER).allowCoreThreadTimeOut(true);
    }

    /**
     * Has the tiles that hold the blocks from (x0, z0) to (x1, z1) and are not at hand made in the background, so
     * {@link #peekTile} answers there afterwards. Tiles are kept only while the game runs: in a world loaded where all
     * the ground is made already, nobody else would ever make them again. Returns at once, whether they can be made at
     * all; safe from any thread.
     */
    public static boolean requestTiles(int x0, int z0, int x1, int z1) {
        LocalTerrainProvider p = INSTANCE;
        if (p == null) return false;
        if (System.nanoTime() - tileRequestsFrom < 0) return true;
        Wish wish = world;
        int size = TerrainDiffusionConfig.tileSize();
        int shift = Integer.numberOfTrailingZeros(size);
        for (int tz = z0 >> shift; tz <= z1 >> shift; tz++) {
            for (int tx = x0 >> shift; tx <= x1 >> shift; tx++) {
                int bz = tz << shift;
                int bx = instancePlanet ? com.github.xandergos.terraindiffusionmc.world.WorldPlanet.wrapBlockX(tx << shift) : tx << shift;
                CacheKey key = new CacheKey(bz, bx, bz + size, bx + size, WorldScaleManager.getCurrentScale(), instanceSeed, worldOptions());
                if (CACHE.containsKey(key) || TILE_REQUESTS.size() >= MAX_TILE_REQUESTS || !TILE_REQUESTS.add(key)) continue;
                TILE_REQUESTER.execute(() -> {
                    try {
                        // (the world may have changed since)
                        if (INSTANCE == p && key.ofThisWorld()) forWish(wish, () -> p.fetchHeightmap(key.i1(), key.j1(), key.i2(), key.j2()));
                    } catch (Unwanted e) {
                        // (the world is being closed)
                    } catch (Throwable e) {
                        tileRequestsFrom = System.nanoTime() + 60_000_000_000L;
                        LOG.warn("Could not make the terrain tile at x={} z={} again; next try in a minute at the earliest", key.j1(), key.i1(), e);
                    } finally {
                        TILE_REQUESTS.remove(key);
                    }
                });
            }
        }
        return true;
    }

    /** Has the nearest missing tile within {@code reach} blocks of (x, z) made in the background, unless one is being made ({@link #requestTiles}). */
    public static void requestAround(int x, int z, int reach) {
        if (!TILE_REQUESTS.isEmpty()) return;
        int size = TerrainDiffusionConfig.tileSize();
        int shift = Integer.numberOfTrailingZeros(size), bx = 0, bz = 0;
        long best = Long.MAX_VALUE;
        for (int tz = z - reach >> shift; tz <= z + reach >> shift; tz++) {
            for (int tx = x - reach >> shift; tx <= x + reach >> shift; tx++) {
                int x0 = tx << shift, z0 = tz << shift;
                long dx = Math.max(0, Math.max(x0 - x, x - (x0 + size - 1))), dz = Math.max(0, Math.max(z0 - z, z - (z0 + size - 1)));
                long d = dx * dx + dz * dz;
                if (d >= best || d > (long) reach * reach || peekTile(x0, z0) != null) continue;
                best = d;
                bx = x0;
                bz = z0;
            }
        }
        if (best != Long.MAX_VALUE) requestTiles(bx, bz, bx, bz);
    }

    /**
     * Changes whenever the tiles served for a block position may change (scale, seed or biome
     * toggles), so callers may keep the last tile they fetched while it stays the same.
     */
    public static long cacheStamp() {
        return instanceSeed * 31L + WorldScaleManager.getCurrentScale() * 1_000_003L + worldOptions()
                + WorldCaches.number() * 0x9E3779B97F4A7C15L;
    }

    /** The settings of the open world that change its ground, as one number. */
    public static long settings() {
        return worldOptions();
    }

    /**
     * The world's settings that change its tiles (biomes switched off, rivers on or off, terrain
     * version, continent size, relief and biome border versions), as one number: part of every
     * tile's cache key. Each setting has its own digit (relief, once packed in a base-4 digit, has
     * long outgrown it and ran into the continent size).
     */
    private static long worldOptions() {
        int o = (((((com.github.xandergos.terraindiffusionmc.world.AzonalBiomeToggles.version() * 2
                + (com.github.xandergos.terraindiffusionmc.world.WorldRivers.enabled() ? 1 : 0)) * 8
                + com.github.xandergos.terraindiffusionmc.world.WorldTerrain.version()) * 8
                + instanceContinents.ordinal()) * 32
                + com.github.xandergos.terraindiffusionmc.world.WorldRelief.version()) * 4
                + com.github.xandergos.terraindiffusionmc.world.WorldBiomes.version()) * 2
                + com.github.xandergos.terraindiffusionmc.world.WorldGround.version();
        // bit 29 is for raw tiles (RAW_BIT), bit 30 for planets, the upper half for the later features
        return o | (instancePlanet ? 0x40000000 : 0) | (long) laterOptions() << 32;
    }

    /**
     * The versions of the features added after the ground version that change a tile, packed (0 = all classic). Each has
     * bits of its own; 28 and 30 are free, 22 is kept for work still to come, 31 the sign.
     * Plants by species, soils and disturbance are not here: they change no tile.
     */
    private static int laterOptions() {
        int f = com.github.xandergos.terraindiffusionmc.world.WorldCoast.beaches() ? 1 : 0;
        f |= com.github.xandergos.terraindiffusionmc.world.WorldSeaIce.version() << 1;       // 1 bit
        f |= com.github.xandergos.terraindiffusionmc.world.WorldDesert.version() << 2;       // 1 bit
        f |= com.github.xandergos.terraindiffusionmc.world.WorldGlacial.version() << 3;      // 2 bits
        f |= com.github.xandergos.terraindiffusionmc.world.WorldFalls.version() << 5;        // 2 bits
        f |= modelDetailMode << 7;                                                            // 2 bits
        f |= (LandscapeEvolutionPass.on() ? 1 : 0) << 9;                                     // 1 bit
        f |= (com.github.xandergos.terraindiffusionmc.world.WorldTectonics.on() ? 1 : 0) << 10;       // 1 bit
        f |= (BarrierIslands.on() ? 1 : 0) << 11;                                            // 1 bit
        f |= (com.github.xandergos.terraindiffusionmc.world.WorldSlopes.hills() ? 0 : 1) << 12;   // 1 bit (off: they are on by default)
        f |= (com.github.xandergos.terraindiffusionmc.world.WorldSlopes.talus() ? 0 : 1) << 13;   // 1 bit
        f |= (com.github.xandergos.terraindiffusionmc.world.WorldDunes.grown() ? 0 : 1) << 14;   // 1 bit (off, as above)
        f |= (CoastEvolution.on() ? 1 : 0) << 15;                                            // 1 bit
        f |= (RiverDeltas.on() ? 1 : 0) << 16;                                               // 1 bit
        f |= (com.github.xandergos.terraindiffusionmc.world.WorldBrooks.version() & 1) << 17;   // 3 bits: this one,
        f |= (com.github.xandergos.terraindiffusionmc.world.WorldBrooks.version() >> 1 & 1) << 26;  // this one,
        f |= (com.github.xandergos.terraindiffusionmc.world.WorldBrooks.version() >> 2) << 21;  // and this one
        f |= (com.github.xandergos.terraindiffusionmc.world.WorldDeltas.version() & 1) << 18;  // 2 bits (which mouths get them, and their form): this one,
        f |= (com.github.xandergos.terraindiffusionmc.world.WorldDeltas.version() >> 1) << 27;  // and this one
        f |= com.github.xandergos.terraindiffusionmc.world.WorldShapes.version() << 19;     // 1 bit
        f |= com.github.xandergos.terraindiffusionmc.world.WorldRock.version() << 24;        // 1 bit
        f |= (com.github.xandergos.terraindiffusionmc.world.WorldTectonics.version() >> 1) << 25;     // 1 bit (which plates, and their relief)
        f |= com.github.xandergos.terraindiffusionmc.world.WorldSeaDepth.version() << 20;    // 1 bit (rivers are cut in blocks)
        f |= com.github.xandergos.terraindiffusionmc.world.WorldReefs.version() << 23;       // 1 bit
        f |= (com.github.xandergos.terraindiffusionmc.world.WorldSprings.on() ? 1 : 0) << 29;     // 1 bit (their pools are laid on finished tiles: how many there are is no matter here)
        return f;
    }

    /** Whether the pipeline is built for a planet world (see {@link com.github.xandergos.terraindiffusionmc.world.WorldPlanet}). */
    public static boolean isPlanet() {
        return instancePlanet;
    }

    /** Planet worlds: the polar continent's ice biomes (see {@link PlanetMap#polarBiomes}); no-op elsewhere. */
    private void planetPolarBiomes(short[] ids, float[] elev, int i1, int j1, int H, int W, int scale) {
        PlanetMap pm = pipeline.planet();
        if (pm != null) pm.polarBiomes(ids, elev, i1, j1, H, W, scale);
    }

    /** The planet hint of the current world, or null when it is not a planet. */
    public static PlanetMap planetMap() {
        LocalTerrainProvider p = INSTANCE;
        return p == null ? null : p.pipeline.planet();
    }

    /** What the plates of the current world did to each country, or null when its rock knows of none (see {@link WorldRock}). */
    public static PlateHistory plateHistory() {
        LocalTerrainProvider p = INSTANCE;
        return p == null ? null : p.pipeline.plateHistory();
    }

    /** This world's river courses, or null when the world has no rivers. Inference thread only. */
    private com.github.xandergos.terraindiffusionmc.hydro.RiverRouter rivers() {
        return com.github.xandergos.terraindiffusionmc.world.WorldRivers.enabled() ? pipeline.rivers() : null;
    }

    /** What {@code task} makes with the terrain models: here when this is their thread, else on it. */
    static <T> T withModels(Callable<T> task) {
        try {
            return onInferenceThread() ? task.call() : submitToInferenceThread(task);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Runs a task on the inference thread and waits for it: ahead of the game's tiles, or behind them when the calling
     * thread works for later ({@link Behind}).
     */
    private static <T> T submitToInferenceThread(Callable<T> task) throws Exception {
        Behind b = Behind.mine();
        if (b != null) return b.submit(task);
        Wish wish = WISH.get();
        Job<T> job = new Job<>(task, wish != null && wish.background ? BACKGROUND : INTERACTIVE, wish);
        if (wish == null) {
            INFERENCE_EXECUTOR.execute(job);
            endAhead();
            return job.get();
        }
        wish.waitsFor(job);
        try {
            INFERENCE_EXECUTOR.execute(job);
            endAhead();
            return job.get();
        } catch (java.util.concurrent.CancellationException e) {
            throw refuse();
        } catch (java.util.concurrent.ExecutionException e) {
            // (the job came to its next window between the two steps of Wish.drop, and ended by itself)
            throw e.getCause() instanceof Unwanted ? refuse() : e;
        } finally {
            wish.doneWith(job);
        }
    }

    /** Moves a job asked for ahead of time forward; one that is running already, or done, is not in the queue any more. */
    private static void advance(Job<?> j, int priority) {
        if (j.priority == COMING && priority < COMING) Coming.need(j);
        if (j.priority <= priority || !INFERENCE_EXECUTOR.remove(j)) return;
        j.priority = priority;
        INFERENCE_EXECUTOR.execute(j);
    }

    /**
     * Work done ahead of time: everything its thread asks of the terrain models waits until no tile of the game is
     * waiting, and is laid aside between two windows of the models as soon as one comes, unless somebody needs it at once
     * ({@link #hurry}). One at a time, and beside it one in the {@link #last} place.
     */
    public static final class Behind implements AutoCloseable {
        private static volatile Behind current, last;
        private final Thread thread;
        private final int place;
        private volatile Job<?> job;
        private volatile boolean hurried, dropped;
        /** Something its thread has waited for that was made ahead of time too: by whom. */
        private volatile Behind waitsFor;

        private Behind(Thread thread, int place) {
            this.thread = thread;
            this.place = place;
        }

        /** @param worker the thread that works ahead of time, not started yet; it closes this at its end */
        public static synchronized Behind open(Thread worker) {
            if (current != null) throw new IllegalStateException("something is made ahead of time already");
            return current = new Behind(worker, BEHIND);
        }

        /**
         * The same for land that may turn out not to be needed: it stands behind everything else in the queue, also behind the
         * distant view and what is made ahead with {@link #open}, and gives way between two pieces of ground too.
         */
        public static synchronized Behind last(Thread worker) {
            if (last != null) throw new IllegalStateException("something is made in the last place already");
            return last = new Behind(worker, AHEAD);
        }

        /** What the calling thread works ahead of time for, or null. */
        public static Behind mine() {
            Thread t = Thread.currentThread();
            Behind b = current;
            if (b != null && b.thread == t) return b;
            b = last;
            return b != null && b.thread == t ? b : null;
        }

        /** Whether the calling thread works ahead of time. */
        public static boolean isCurrent() {
            return mine() != null;
        }

        /** Whether what the calling thread makes may turn out not to be needed ({@link #last}). */
        public static boolean isLast() {
            Behind b = last;
            return b != null && b.thread == Thread.currentThread();
        }

        /** The calling thread waits for what is made here ahead of time: until all of it is done it no longer lets the tiles go first. */
        public void hurry() {
            Behind me = mine();
            if (me != null) {
                me.waitsFor = this;
                if (!me.hurried) return;   // (nobody waits yet for who works ahead himself)
            }
            if (hurried) return;
            hurried = true;
            thread.setPriority(Thread.NORM_PRIORITY);
            raise();
            Behind other = waitsFor;
            if (other != null) other.hurry();
        }

        /** The world is closed: what is being made ahead of time ends with an exception. */
        public static void drop() {
            for (Behind b : new Behind[]{current, last}) {
                if (b == null) continue;
                b.dropped = true;
                b.end();
            }
        }

        private void end() {
            Job<?> j = job;
            // (a tile may have others who wait for it: it is let go with the world, see Wish)
            if (j != null && !(j instanceof Tile) && INFERENCE_EXECUTOR.remove(j)) j.cancel(false);
        }

        private void raise() {
            Job<?> j = job;
            if (j == null) return;
            j.wanted = true;
            advance(j, soon(j));
        }

        /** Its thread waits for a job that somebody else has queued. */
        private void waitsFor(Job<?> j) {
            job = j;
            if (hurried) raise();
            else if (j.priority == COMING) j.behind = this;   // (as long as nobody else waits for it, it gives way as before)
            else advance(j, place);
        }

        /** Its thread waits for a tile, which may be made to its end for others when the world is closed: the thread ends at once then. */
        private HeightmapData get(Tile t, Wish wish) throws Exception {
            while (true) {
                try {
                    return t.get(200, java.util.concurrent.TimeUnit.MILLISECONDS);
                } catch (java.util.concurrent.TimeoutException e) {
                    if (dropped || wish.gone) throw new Unwanted();
                }
            }
        }

        /** The place of what somebody waits for: a tile stands among the game's own. */
        private static int soon(Job<?> j) {
            return j instanceof Tile ? TILE : INTERACTIVE;
        }

        /** Ends a task made ahead of time; it is asked for again and finds the windows made so far. */
        private static final class GaveWay extends Error {
            GaveWay() {
                super("a tile goes first", null, false, false);
            }
        }

        /** Before every window of the models. */
        private static void giveWay() {
            Job<?> r = RUNNING.get();
            Behind b = r == null ? null : r.behind;
            if (b == null) return;
            // (a tile is let go when nobody waits for it any more, see Tile)
            if (b.dropped && !(r instanceof Tile)) throw new java.util.concurrent.CancellationException("the world is closed");
            if (!r.wanted && !b.hurried && INFERENCE_EXECUTOR.getQueue().peek() instanceof Job<?> n && n.priority < r.priority) throw new GaveWay();
        }

        private <T> T submit(Callable<T> task) throws Exception {
            while (true) {
                if (dropped) throw refuseAhead();
                Job<T> j = new Job<>(task, place);
                queue(j);
                try {
                    return j.get();
                } catch (java.util.concurrent.ExecutionException e) {
                    if (!(e.getCause() instanceof GaveWay)) throw dropped ? refuseAhead() : e;
                }
            }
        }

        /** Puts a job that nobody has queued yet into its place. */
        private void queue(Job<?> j) {
            j.behind = this;
            j.priority = place;
            INFERENCE_EXECUTOR.execute(j);
            job = j;
            if (hurried) raise();   // (before, or since the lines above)
            else if (j.wanted) advance(j, TILE);
            if (dropped) end();
        }

        @Override
        public void close() {
            synchronized (Behind.class) {
                if (current == this) current = null;
                if (last == this) last = null;
            }
            job = null;   // (what was made with it remembers who made it)
            waitsFor = null;
        }
    }

    /**
     * Fetch heightmap for a block-coordinate region (i=Z, j=X).
     * Coordinates are in block space; scale from config determines blocks per native pixel.
     * Blocks the calling thread until the tile is ready (one tile can take 10–30+ seconds).
     * If the caller is the server or a chunk worker, the game will stall until this returns.
     */
    public HeightmapData fetchHeightmap(int i1, int j1, int i2, int j2) {
        if (instancePlanet) return fetchPlanet(i1, j1, i2, j2);
        return fetchRaw(new CacheKey(i1, j1, i2, j2, WorldScaleManager.getCurrentScale(), instanceSeed,
                worldOptions()), i1, j1, i2, j2);
    }

    /** The cached tile of a key, else made now (the generator's own output for the window). */
    private HeightmapData fetchRaw(CacheKey key, int i1, int j1, int i2, int j2) {
        CacheEntry cached = CACHE.get(key);
        if (cached != null) {
            cached.lastAccessed.set(CACHE_CLOCK.incrementAndGet());
            return cached.data;
        }
        return this.genHeightmap(key, i1, j1, i2, j2);
    }

    /** Cache-key bit of a planet tile as the generator made it, before the ground over the pole is joined in. */
    private static final long RAW_BIT = 0x20000000L;
    /** Blocks before a pole over which the ground is blended with the ground on the same row half way round. */
    public static final int POLE_BAND = 256;

    /**
     * A planet's tile: every place is served from where it really is. x repeats (tiles come from [-C/2, C/2)); rows
     * past a pole are the rows the same distance before it, half way round the planet, in mirror order, so the
     * margin over a pole is exactly the ground a player arrives on; and within {@link #POLE_BAND} blocks of a pole
     * the ground is blended with the ground on the same row half way round, so it runs on over the pole line.
     */
    private HeightmapData fetchPlanet(int i1, int j1, int i2, int j2) {
        int c = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.periodBlocks();
        long zp = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.poleBlocks();
        int dj = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.wrap(j1, c) - j1;
        j1 += dj;
        j2 += dj;
        int scale = WorldScaleManager.getCurrentScale();
        CacheKey key = new CacheKey(i1, j1, i2, j2, scale, instanceSeed, worldOptions());
        CacheEntry cached = CACHE.get(key);
        if (cached != null) {
            cached.lastAccessed.set(CACHE_CLOCK.incrementAndGet());
            return cached.data;
        }
        boolean canonical = i1 >= -zp && i2 <= zp;
        HeightmapData data;
        if (canonical && i1 >= -zp + POLE_BAND && i2 <= zp - POLE_BAND) {
            return fetchRaw(key, i1, j1, i2, j2);
        } else if (canonical) {
            int half = c / 2;
            int jb = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.wrap(j1 + half, c);
            HeightmapData a = fetchRaw(new CacheKey(i1, j1, i2, j2, scale, instanceSeed, worldOptions() | RAW_BIT),
                    i1, j1, i2, j2);
            HeightmapData b = fetchRaw(new CacheKey(i1, jb, i2, jb + (j2 - j1), scale, instanceSeed,
                    worldOptions() | RAW_BIT), i1, jb, i2, jb + (j2 - j1));
            data = poleBlend(a, b, i1, j1, zp);
        } else {
            // rows past a pole (or straddling one): each run of rows from its fold, in mirror order
            HeightmapData[] parts = new HeightmapData[0];
            java.util.List<HeightmapData> list = new java.util.ArrayList<>();
            int r = i1;
            while (r < i2) {
                long m = Math.floorMod(r + zp, 4 * zp);
                boolean mir = m >= 2 * zp;
                long left = mir ? 4 * zp - m : 2 * zp - m;   // rows to the next fold line
                int n = (int) Math.min(i2 - r, left);
                if (!mir) {
                    int a1 = (int) (m - zp);
                    list.add(fetchPlanet(a1, j1, a1 + n, j2));
                } else {
                    int top = (int) (3 * zp - m);   // exclusive end of the canonical rows, read backwards
                    int jb = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.wrap(j1 + c / 2, c);
                    list.add(flipRows(fetchPlanet(top - n, jb, top, jb + (j2 - j1))));
                }
                r += n;
            }
            data = list.size() == 1 ? list.get(0) : stackRows(list.toArray(parts));
        }
        if (pipeline.getSeed() == key.seed() && worldOptions() == key.options()) {
            WorldCaches.put(CACHE, key, new CacheEntry(data, new AtomicLong(CACHE_CLOCK.incrementAndGet())), key.world());
            evictLruTo(MAX_CACHE_SIZE);
        }
        return data;
    }

    private static HeightmapData flipRows(HeightmapData d) {
        int H = d.height;
        HeightmapData o = new HeightmapData(flip(d.heightmap, H), flip(d.biomeIds, H), flip(d.regional, H), flip(d.water, H),
                flipFlow(d.flow, H), d.width, H);
        o.flora = d.flora == null ? null : d.flora.flipRows();
        if (d.desert != null) {
            o.desert = new byte[H][];
            for (int r = 0; r < H; r++) o.desert[r] = d.desert[H - 1 - r];
        }
        if (d.bed != null) {
            o.bed = new byte[H][];
            for (int r = 0; r < H; r++) o.bed[r] = d.bed[H - 1 - r];
        }
        if (d.speed != null) {
            o.speed = new byte[H][];
            for (int r = 0; r < H; r++) o.speed[r] = d.speed[H - 1 - r];
        }
        if (d.talus != null) o.talus = flip(d.talus, H);
        if (d.shore != null) {
            int W = d.width;
            o.shore = new short[H * W];
            for (int r = 0; r < H; r++) System.arraycopy(d.shore, (H - 1 - r) * W, o.shore, r * W, W);
        }
        return o;
    }

    /** The current of a tile read backwards by rows: the rows, and each direction's z turned round. */
    private static short[][] flipFlow(short[][] a, int H) {
        if (a == null) return null;
        short[][] o = new short[H][];
        for (int r = 0; r < H; r++) {
            short[] in = a[H - 1 - r], out = o[r] = new short[in.length];
            for (int c = 0; c < in.length; c++) {
                int f = in[c] & 0xffff;
                out[c] = f <= 1 ? in[c] : (short) (((256 - (f >>> 8) & 0xff) << 8) | (f & 0xff));
            }
        }
        return o;
    }

    private static short[][] flip(short[][] a, int H) {
        if (a == null) return null;
        short[][] o = new short[H][];
        for (int r = 0; r < H; r++) o[r] = a[H - 1 - r];
        return o;
    }

    private static HeightmapData stackRows(HeightmapData[] p) {
        int H = 0, W = p[0].width;
        boolean reg = true, water = false;
        for (HeightmapData d : p) {
            H += d.height;
            reg &= d.regional != null;
            water |= d.water != null;
        }
        short[][] h = new short[H][], bio = new short[H][], rg = reg ? new short[H][] : null;
        short[][] wa = water ? new short[H][] : null, fl = water ? new short[H][] : null;
        int o = 0;
        for (HeightmapData d : p) {
            for (int r = 0; r < d.height; r++, o++) {
                h[o] = d.heightmap[r];
                bio[o] = d.biomeIds[r];
                if (rg != null) rg[o] = d.regional[r];
                if (wa != null) {
                    wa[o] = d.water != null ? d.water[r] : filled(W, HeightmapData.NO_WATER);
                    fl[o] = d.flow != null ? d.flow[r] : new short[W];
                }
            }
        }
        HeightmapData out = new HeightmapData(h, bio, rg, wa, fl, W, H);
        FloraGrid[] grids = new FloraGrid[p.length];
        int[] heights = new int[p.length];
        for (int k = 0; k < p.length; k++) {
            grids[k] = p[k].flora;
            heights[k] = p[k].height;
        }
        out.flora = FloraGrid.stackRows(grids, heights);
        boolean shore = false, desert = false, bed = false, talus = false, speed = false;
        for (HeightmapData d : p) {
            shore |= d.shore != null;
            desert |= d.desert != null;
            bed |= d.bed != null;
            speed |= d.speed != null;
            talus |= d.talus != null;
        }
        if (talus) {
            out.talus = new short[H][];
            int row = 0;
            for (HeightmapData d : p) {
                for (int r = 0; r < d.height; r++, row++) out.talus[row] = d.talus != null ? d.talus[r] : new short[W];
            }
        }
        if (bed) {
            out.bed = new byte[H][];
            int row = 0;
            for (HeightmapData d : p) {
                for (int r = 0; r < d.height; r++, row++) out.bed[row] = d.bed != null ? d.bed[r] : new byte[W];
            }
        }
        if (speed) {
            out.speed = new byte[H][];
            int row = 0;
            for (HeightmapData d : p) {
                for (int r = 0; r < d.height; r++, row++) out.speed[row] = d.speed != null ? d.speed[r] : new byte[W];
            }
        }
        if (desert) {
            out.desert = new byte[H][];
            int row = 0;
            for (HeightmapData d : p) {
                for (int r = 0; r < d.height; r++, row++) out.desert[row] = d.desert != null ? d.desert[r] : new byte[W];
            }
        }
        if (shore) {
            out.shore = new short[H * W];
            int row = 0;
            for (HeightmapData d : p) {
                if (d.shore != null) System.arraycopy(d.shore, 0, out.shore, row * W, d.height * W);
                row += d.height;
            }
        }
        return out;
    }

    private static short[] filled(int n, short v) {
        short[] a = new short[n];
        java.util.Arrays.fill(a, v);
        return a;
    }

    /** Something worked out when it is first asked for, and once only. */
    private static final class Once<T> implements java.util.function.Supplier<T> {
        private java.util.function.Supplier<T> from;
        private T is;

        Once(java.util.function.Supplier<T> from) {
            this.from = from;
        }

        @Override
        public T get() {
            if (from != null) is = from.get();
            from = null;
            return is;
        }
    }

    /** Nearness to open water of the columns of a tile and a ring of one block (see {@link WaterContext#waterNear()}), or null without rivers. */
    private float[] waterNear(int i1, int j1, int H, int W, int scale) {
        float[][] near = rivers() == null ? null : WaterContext.waterNear(H + 2, W + 2, i1 - 1, j1 - 1, scale, rivers());
        return near == null ? null : near[0];
    }

    /** The lakes of the cells within four pixels of native pixels (i1, j1) to (i2, j2). */
    private List<RiverRouter.Lake> lakesNear(int i1, int j1, int i2, int j2) {
        List<RiverRouter.Lake> lakes = new ArrayList<>();
        if (rivers() == null) return lakes;
        for (int ci = Math.floorDiv(i1 - 4, HydroNetwork.CELL); ci <= Math.floorDiv(i2 + 4, HydroNetwork.CELL); ci++) {
            for (int cj = Math.floorDiv(j1 - 4, HydroNetwork.CELL); cj <= Math.floorDiv(j2 + 4, HydroNetwork.CELL); cj++) {
                lakes.addAll(rivers().cell(ci, cj).lakes);
            }
        }
        return lakes;
    }

    /**
     * Blends a tile {@code a} near a pole with {@code b}, the same rows half way round the planet: heights by
     * {@link com.github.xandergos.terraindiffusionmc.world.WorldPlanet#poleOwnWeight}, biomes and water from one or
     * the other in irregular patches (a smooth noise threshold on the weight).
     */
    private static HeightmapData poleBlend(HeightmapData a, HeightmapData b, int i1, int j1, long zp) {
        int H = a.height, W = a.width;
        short[][] h = new short[H][W], bio = new short[H][W];
        short[][] reg = a.regional == null || b.regional == null ? null : new short[H][W];
        boolean anyWater = a.water != null || b.water != null;
        short[][] water = anyWater ? new short[H][W] : null, flow = anyWater ? new short[H][W] : null;
        short[] shore = a.shore != null || b.shore != null ? new short[H * W] : null;
        byte[][] desert = a.desert != null || b.desert != null ? new byte[H][W] : null;
        byte[][] bed = a.bed != null || b.bed != null ? new byte[H][W] : null;
        byte[][] speed = a.speed != null || b.speed != null ? new byte[H][W] : null;
        short[][] talus = a.talus != null || b.talus != null ? new short[H][W] : null;
        int c = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.periodBlocks();
        for (int r = 0; r < H; r++) {
            long i = (long) i1 + r;
            double d = zp - Math.abs(i + 0.5);   // blocks from the pole line
            double w = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.poleOwnWeight(d, POLE_BAND);
            for (int col = 0; col < W; col++) {
                if (w >= 1) {
                    h[r][col] = a.heightmap[r][col];
                    bio[r][col] = a.biomeIds[r][col];
                    if (shore != null && a.shore != null) shore[r * W + col] = a.shore[r * W + col];
                    if (desert != null && a.desert != null) desert[r][col] = a.desert[r][col];
                    if (reg != null) reg[r][col] = a.regional[r][col];
                    if (water != null) {
                        water[r][col] = a.water != null ? a.water[r][col] : HeightmapData.NO_WATER;
                        flow[r][col] = a.flow != null ? a.flow[r][col] : 0;
                    }
                    if (bed != null && a.bed != null) bed[r][col] = a.bed[r][col];
                    if (speed != null && a.speed != null) speed[r][col] = a.speed[r][col];
                    if (talus != null && a.talus != null) talus[r][col] = a.talus[r][col];
                    continue;
                }
                h[r][col] = (short) Math.round(w * a.heightmap[r][col] + (1 - w) * b.heightmap[r][col]);
                if (reg != null) reg[r][col] = (short) Math.round(w * a.regional[r][col] + (1 - w) * b.regional[r][col]);
                // the patches: noise of the place, and the opposite of it half way round, so the two sides agree
                // on which ground each patch is (one side's own is the other's far)
                int x = j1 + col;
                double n = patchNoise(x, i) - patchNoise(com.github.xandergos.terraindiffusionmc.world.WorldPlanet.wrap(x + c / 2, c), i);
                HeightmapData s = w > 0.5 + 0.25 * n ? a : b;
                bio[r][col] = s.biomeIds[r][col];
                if (shore != null && s.shore != null) shore[r * W + col] = s.shore[r * W + col];
                if (desert != null && s.desert != null) desert[r][col] = s.desert[r][col];
                if (water != null) {
                    water[r][col] = s.water != null ? s.water[r][col] : HeightmapData.NO_WATER;
                    flow[r][col] = s.flow != null ? s.flow[r][col] : 0;
                }
                if (bed != null && s.bed != null) bed[r][col] = s.bed[r][col];
                if (speed != null && s.speed != null) speed[r][col] = s.speed[r][col];
                if (talus != null && s.talus != null) talus[r][col] = s.talus[r][col];
            }
        }
        HeightmapData out = new HeightmapData(h, bio, reg, water, flow, W, H);
        out.talus = talus;
        // the plants' climate: this side's (the pole's two sides have the same latitude and nearly one climate)
        out.flora = a.flora != null ? a.flora : b.flora;
        out.shore = shore;
        out.desert = desert;
        out.bed = bed;
        out.speed = speed;
        return out;
    }

    /**
     * Smooth value noise in [-1, 1] with features of about 48 blocks, from block coordinates: the threshold that
     * makes the ground of two blended tiles meet in irregular patches instead of a straight line.
     */
    static double patchNoise(long x, long z) {
        double v = 0, amp = 1, norm = 0;
        for (int o = 0; o < 2; o++) {
            double cell = o == 0 ? 48.0 : 17.0;
            double fx = x / cell, fz = z / cell;
            long gx = (long) Math.floor(fx), gz = (long) Math.floor(fz);
            double tx = fx - gx, tz = fz - gz;
            tx = tx * tx * (3 - 2 * tx);
            tz = tz * tz * (3 - 2 * tz);
            double v00 = lattice(gx, gz, o), v10 = lattice(gx + 1, gz, o);
            double v01 = lattice(gx, gz + 1, o), v11 = lattice(gx + 1, gz + 1, o);
            v += amp * ((v00 + (v10 - v00) * tx) * (1 - tz) + (v01 + (v11 - v01) * tx) * tz);
            norm += amp;
            amp *= 0.45;
        }
        return v / norm;
    }

    private static double lattice(long x, long z, int salt) {
        long h = x * 0x9E3779B97F4A7C15L ^ z * 0xC2B2AE3D27D4EB4FL ^ (salt + 1) * 0x165667B19E3779F9L;
        h = (h ^ (h >>> 30)) * 0xbf58476d1ce4e5b9L;
        h = (h ^ (h >>> 27)) * 0x94d049bb133111ebL;
        h ^= h >>> 31;
        return ((h >>> 11) / (double) (1L << 53)) * 2 - 1;
    }

    private HeightmapData genHeightmap(CacheKey key, int i1, int j1, int i2, int j2) {
        Behind ahead = Behind.mine();
        Wish own = WISH.get(), wish = ahead != null ? world : own != null && own.tiles ? own : null;
        try {
            for (boolean again = false; ; again = true) {
                if (ahead != null && ahead.dropped) throw refuseAhead();
                HeightmapData data = genHeightmap(key, i1, j1, i2, j2, wish, ahead, again);
                if (data != null) return data;
            }
        } catch (Unwanted e) {
            throw ahead != null ? refuseAhead() : e;
        }
    }

    /**
     * @param ahead what the calling thread works ahead of time for, or null
     * @param again whether it has asked for this tile just now
     * @return the tile, or null when it was let go by all who waited before, or gave way to others: to be asked for again
     */
    private HeightmapData genHeightmap(CacheKey key, int i1, int j1, int i2, int j2, Wish wish, Behind ahead, boolean again) {
        Tile task = tileJob(key, i1, j1, i2, j2, TILE);
        Tile existing = (Tile) PENDING.putIfAbsent(key, task);
        Tile toRun = existing == null ? task : existing;
        if (!toRun.waitedFor(wish) || toRun.priority == COMING && toRun.state() == Future.State.FAILED) {
            PENDING.remove(key, toRun);
            return null;
        }
        if (wish != null) {
            try {
                wish.waitsFor(toRun);
            } catch (Unwanted e) {
                if (existing == null) {
                    task.letGo();
                    // (somebody who needs it may have come to wait for it already)
                    if (task.isCancelled()) PENDING.remove(key, task);
                    else INFERENCE_EXECUTOR.execute(task);
                }
                throw e;
            }
        }
        if (existing == null) {
            int regionWidth = j2 - j1;
            int regionHeight = i2 - i1;
            if (!again) LOG.info(
                    "Terrain Diffusion ({}) uncached region requested: ({}, {})-({}, {}) size {}x{}",
                    OnnxModel.getResolvedInferenceProvider(), j1, i1, j2, i2, regionWidth, regionHeight);
            if (ahead != null) ahead.queue(toRun);
            else {
                INFERENCE_EXECUTOR.execute(toRun);
                endAhead();
            }
        } else if (ahead != null) ahead.waitsFor(toRun);
        else {
            toRun.wanted = true;   // (it may have been asked for ahead of time, or be made ahead of a player)
            advance(toRun, TILE);
        }
        try {
            return ahead == null ? toRun.get() : ahead.get(toRun, wish);
        } catch (Unwanted e) {
            throw e;   // (the tile goes on for the others)
        } catch (Exception e) {
            PENDING.remove(key, toRun);
            if (e instanceof java.util.concurrent.CancellationException || e.getCause() instanceof Unwanted) {
                if (wish != null && wish.gone) throw refuse();
                return null;   // (the others let it go just when this thread came)
            }
            // (what gave way, and what was given up with the work it was asked for)
            if (e.getCause() instanceof Behind.GaveWay || e.getCause() instanceof java.util.concurrent.CancellationException) return null;
            throw new RuntimeException("Terrain tile failed: " + key, e);
        } finally {
            if (wish != null) wish.doneWith(toRun);
        }
    }

    /** The work of making a tile; it puts the tile into the cache and itself out of {@link #PENDING}. */
    private Tile tileJob(CacheKey key, int i1, int j1, int i2, int j2, int priority) {
        int scale = key.scale();
        Tile[] self = new Tile[1];
        return self[0] = new Tile(() -> {
            // another world may have been opened since this tile was asked for: then it belongs to
            // no world any more, so it is computed for the caller but not kept
            boolean current = key.ofThisWorld() && pipeline.getSeed() == key.seed()
                    && pipeline.getContinentSize() == instanceContinents
                    && worldOptions() == (key.options() & ~RAW_BIT);
            long computedWindowCountBefore = pipeline.getTotalComputedWindowCount();
            long runsBefore = OnnxModel.totalRuns(), runNanosBefore = OnnxModel.totalRunNanos();
            long swapsBefore = OnnxModel.totalSlotSwaps(), startNanos = System.nanoTime();
            HeightmapData data = scale <= 1
                    ? handle1x(i1, j1, i2, j2)
                    : handleUpsampled(i1, j1, i2, j2, scale);
            int period = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.periodBlocks();
            if (instancePlanet && j2 == period / 2) {
                // the last tile before the seam fades into its repeat one period west, so the small-scale
                // relief (made from absolute positions) runs on without a step into the first tile
                HeightmapData west = scale <= 1
                        ? handle1x(i1, j1 - period, i2, j2 - period)
                        : handleUpsampled(i1, j1 - period, i2, j2 - period, scale);
                data = seamBlend(data, west, i1, j1);
            }
            long computedWindowCountAfter = pipeline.getTotalComputedWindowCount();

            long newlyComputedWindowCount = computedWindowCountAfter - computedWindowCountBefore;
            int regionWidth = j2 - j1;
            int regionHeight = i2 - i1;
            LOG.info(
                    "Terrain Diffusion ({}) finished generating region {}x{} ({} newly computed windows)",
                    OnnxModel.getResolvedInferenceProvider(), regionWidth, regionHeight, newlyComputedWindowCount);
            LOG.info("Terrain Diffusion tile at x={} z={}: {} ms, of which {} ms in {} model runs ({} model reloads); {} tiles waiting",
                    j1, i1, (System.nanoTime() - startNanos) / 1_000_000,
                    (OnnxModel.totalRunNanos() - runNanosBefore) / 1_000_000, OnnxModel.totalRuns() - runsBefore,
                    OnnxModel.totalSlotSwaps() - swapsBefore, Math.max(0, PENDING.size() - 1));
            if (current) {
                CACHE.put(key, new CacheEntry(data, new AtomicLong(CACHE_CLOCK.incrementAndGet())));
                evictLruTo(MAX_CACHE_SIZE);
                StartProgress.tileMade();
            }
            PENDING.remove(key, self[0]);
            if (self[0].wanted || self[0].priority <= COMING) lookAhead(i1, j1, i2, j2);   // (the deltas grow round the tiles somebody came to)
            return data;
        }, priority);
    }

    /**
     * Tiles made ahead of a player who moves, one at a time. They come after all that the game waits for, and are laid aside between two
     * windows of the models when such a thing comes. As soon as the game asks for the very tile, it counts as one of the game's. One that
     * nobody needs any more is let go.
     */
    public static final class Coming {
        private static Tile job;
        private static Wish wish;
        private static int x, z;

        static {
            WorldCaches.also(Coming.class, "job", Coming::forget);
            WorldCaches.also(Coming.class, "wish", Coming::forget);
        }

        private Coming() {
        }

        private static synchronized void forget() {
            drop();
            job = null;
            wish = null;
        }

        /** Has the tile made that holds the block (bx, bz), after dropping another that is being made ahead and that nobody waits for. */
        public static synchronized void ask(int bx, int bz) {
            LocalTerrainProvider p = INSTANCE;
            if (p == null || worldDropped()) return;
            int size = TerrainDiffusionConfig.tileSize(), shift = Integer.numberOfTrailingZeros(size);
            int x0 = bx >> shift << shift, z0 = bz >> shift << shift;
            if (instancePlanet) {
                x0 = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.wrapBlockX(x0);
                long zp = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.poleBlocks();
                // (over a pole a tile is put together from others: the game makes those itself)
                if (z0 < -zp + POLE_BAND || z0 + size > zp - POLE_BAND) return;
            }
            boolean busy = job != null && !job.isDone();
            if (busy && x == x0 && z == z0) return;
            if (busy) drop();
            CacheKey key = new CacheKey(z0, x0, z0 + size, x0 + size, WorldScaleManager.getCurrentScale(), instanceSeed, worldOptions());
            if (CACHE.containsKey(key)) return;
            Wish w = new Wish();
            Tile t = p.tileJob(key, z0, x0, z0 + size, x0 + size, COMING);
            t.waitedFor(w);
            w.waitsFor(t);
            if (PENDING.putIfAbsent(key, t) instanceof Tile made) {
                advance(made, COMING);   // (what is planned ahead of the ground may have asked for it, in the last place)
                return;
            }
            job = t;
            wish = w;
            x = x0;
            z = z0;
            INFERENCE_EXECUTOR.execute(t);
        }

        /** The corner (x, z) of the tile that is being made ahead and that nobody waits for yet, or null. */
        public static synchronized int[] at() {
            return job != null && !job.isDone() && job.priority == COMING ? new int[]{x, z} : null;
        }

        /** Lets the tile go that is being made ahead, unless the game waits for it by now. */
        public static synchronized void drop() {
            if (job == null || job.priority != COMING) return;
            wish.drop();
            // (the game may have come to wait for it just now: then it goes on)
            if (!job.isCancelled()) return;
            PENDING.values().remove(job);
            job = null;
        }

        /** The game waits for this tile now: it takes its place among the game's. */
        private static synchronized void need(Job<?> t) {
            if (t.priority != COMING) return;
            boolean waits = INFERENCE_EXECUTOR.remove(t);
            t.priority = TILE;
            if (waits) INFERENCE_EXECUTOR.execute(t);
        }

        /** Before every window of the models, on the thread that makes it: something waits that goes before. */
        private static void giveWay(Job<?> r) {
            if (r == null || r.priority != COMING || !(INFERENCE_EXECUTOR.getQueue().peek() instanceof Job<?> n) || n.priority >= COMING) return;
            synchronized (Coming.class) {
                if (r == job) drop();
            }
        }
    }

    /** What is being worked out ahead of the tiles that will need it, or null; and whether some waits for its turn. */
    private static volatile Wish aheadRuns;
    private static final java.util.concurrent.atomic.AtomicBoolean AHEAD_WAITS = new java.util.concurrent.atomic.AtomicBoolean();

    /**
     * Grows the deltas a little way on from this tile while no tile waits, so that whoever comes to one finds it ready. A tile
     * that is asked for meanwhile, or anything else, ends it before the next window of a model; what is missing is done after
     * that. It ends for good when the world's server stops ({@link #dropWorld}).
     */
    private void lookAhead(int i1, int j1, int i2, int j2) {
        if (!RiverDeltas.on()) return;
        aheadOf = new int[]{i1, j1, i2, j2};
        growAhead();
    }

    /** The blocks of the tile made last, null as long as the open world has none. On the inference thread only. */
    private int[] aheadOf;

    private void growAhead() {
        if (!AHEAD_WAITS.compareAndSet(false, true)) return;   // (one is enough: it looks for the last tile when its turn comes)
        Wish wish = new Wish();
        INFERENCE_EXECUTOR.execute(new Job<>(() -> {
            AHEAD_WAITS.set(false);
            Wish of = world;
            int[] a = aheadOf;
            if (a == null) return null;
            int scale = WorldScaleManager.getCurrentScale();
            boolean more = true;
            aheadRuns = wish;
            try {
                while (more && !wish.gone && !of.gone && INFERENCE_EXECUTOR.getQueue().isEmpty())
                    more = pipeline.deltas().ahead(Math.floorDiv(a[0], scale), Math.floorDiv(a[1], scale), Math.ceilDiv(a[2], scale), Math.ceilDiv(a[3], scale));
            } catch (Unwanted e) {
                // (it gave way; the windows made by then are kept)
            } finally {
                aheadRuns = null;
            }
            // whatever it gave way to is done first, as everything goes before AHEAD
            if (more && !of.gone) growAhead();
            return null;
        }, AHEAD, wish));
    }

    /** Something waits for the terrain: what is worked out ahead gives way before the next window of a model. */
    private static void endAhead() {
        Wish ahead = aheadRuns;
        if (ahead != null) ahead.drop();
    }

    /** Fades tile {@code a} (west part) into {@code b} (east part) across its width. */
    private static HeightmapData seamBlend(HeightmapData a, HeightmapData b, int i1, int j1) {
        int H = a.height, W = a.width;
        short[][] h = new short[H][W], bio = new short[H][W];
        short[][] reg = a.regional == null || b.regional == null ? null : new short[H][W];
        boolean anyWater = a.water != null || b.water != null;
        short[][] water = anyWater ? new short[H][W] : null, flow = anyWater ? new short[H][W] : null;
        short[] shore = a.shore != null || b.shore != null ? new short[H * W] : null;
        byte[][] desert = a.desert != null || b.desert != null ? new byte[H][W] : null;
        byte[][] bed = a.bed != null || b.bed != null ? new byte[H][W] : null;
        byte[][] speed = a.speed != null || b.speed != null ? new byte[H][W] : null;
        short[][] talus = a.talus != null || b.talus != null ? new short[H][W] : null;
        for (int c = 0; c < W; c++) {
            double t = (c + 0.5) / W;
            double w = 1 - t * t * (3 - 2 * t);
            for (int r = 0; r < H; r++) {
                // biomes and water from one tile or the other in irregular patches, not along a straight line
                HeightmapData s = w > 0.5 + 0.42 * patchNoise(j1 + c, i1 + r) ? a : b;
                h[r][c] = (short) Math.round(w * a.heightmap[r][c] + (1 - w) * b.heightmap[r][c]);
                bio[r][c] = s.biomeIds[r][c];
                if (shore != null && s.shore != null) shore[r * W + c] = s.shore[r * W + c];
                if (desert != null && s.desert != null) desert[r][c] = s.desert[r][c];
                if (reg != null) reg[r][c] = (short) Math.round(w * a.regional[r][c] + (1 - w) * b.regional[r][c]);
                if (water != null) {
                    water[r][c] = s.water != null ? s.water[r][c] : HeightmapData.NO_WATER;
                    flow[r][c] = s.flow != null ? s.flow[r][c] : 0;
                }
                if (bed != null && s.bed != null) bed[r][c] = s.bed[r][c];
                if (speed != null && s.speed != null) speed[r][c] = s.speed[r][c];
                if (talus != null && s.talus != null) talus[r][c] = s.talus[r][c];
            }
        }
        HeightmapData out = new HeightmapData(h, bio, reg, water, flow, W, H);
        out.talus = talus;
        out.flora = FloraGrid.fadeColumns(a.flora, b.flora);
        out.shore = shore;
        out.desert = desert;
        out.bed = bed;
        out.speed = speed;
        return out;
    }

    private static void evictLruTo(int maxSize) {
        int headroomHalf = MAX_CACHE_SIZE_HEADROOM / 2;
        if (CACHE.size() > maxSize + headroomHalf) {
            CACHE.entrySet().stream()
                .sorted(Comparator.comparingLong(e -> e.getValue().lastAccessed.get()))
                .limit(MAX_CACHE_SIZE_HEADROOM)
                .map(Map.Entry::getKey)
                .forEach(CACHE::remove);
        }
    }

    // =========================================================================
    // Scale == 1: block coords == native pixel coords
    // =========================================================================

    private HeightmapData handle1x(int i1, int j1, int i2, int j2) {
        NativeBiomes nb = classifyNative(i1, j1, i2, j2);
        int H = i2 - i1, W = j2 - j1;
        if (com.github.xandergos.terraindiffusionmc.world.WorldBiomes.ecotones()) {
            // natural borders: blocks are native pixels, so the elevation of the margin is read directly
            int m = BiomeClassifier.ECO_MARGIN_BLOCKS;
            float[] elevPadE = pipeline.get(i1 - m - 1, j1 - m - 1, i2 + m + 1, j2 + m + 1, false)[0];
            float[] elevE = cropChannels(elevPadE, 1, H + 2 * m + 2, W + 2 * m + 2, 1, 1, H + 2 * m, W + 2 * m);
            short[] eco = classifyEcotones(elevE, elevPadE, i1, j1, H, W, 1, NATIVE_RESOLUTION);
            if (BarrierIslands.on()) BarrierIslands.biomes(pipeline, eco, nb.elev(), nb.climate(), i1, j1, H, W, 1);
            planetPolarBiomes(eco, nb.elev(), i1, j1, H, W, 1);
            nb = new NativeBiomes(nb.elev(), eco, nb.regional(), nb.height(), nb.width(), nb.elevPadded(),
                    nb.climate(), nb.terrain());
        }
        // rivers are cut into a window one pixel wider, so the banks beside every channel are known
        float[] big = nb.elevPadded().clone();
        RiverCarver.Result rivers = RiverCarver.carve(big, H + 2, W + 2, i1 - 1, j1 - 1, 1, rivers());
        Reefs.Tile reef = Reefs.blocks(pipeline, big, nb.climate(), i1, j1, H, W, 1, true);
        if (reef != null) reef.biomes(nb.biomes());
        HeightmapData data = buildHeightmapData(cropInner(big, H, W), nb.biomes(), nb.regional(), rivers, H, W);
        if (reef != null) data.shore = reef.over(null);
        // the vegetation's climate grid is kept for every tile (cheap; nothing else reads it, so no terrain changes)
        data.flora = FloraGrid.of(nb.climate(), nb.terrain(), nb.elev(), topoIndices(i1, j1, i2, j2), H, W);
        return data;
    }

    /** Elevation (m) and biome ids of a window at native model resolution; elevPadded has one more pixel per side. */
    public record NativeBiomes(float[] elev, short[] biomes, float[] regional, int height, int width,
                               float[] elevPadded, float[] climate, float[] terrain) {}

    /**
     * Classifies a window of native pixels (i = Z, j = X) exactly as a scale-1 world would, for the
     * explorer's biome map. Runs on the inference thread.
     */
    public static NativeBiomes getPipelineBiomes(int i1, int j1, int i2, int j2) throws Exception {
        return submitToInferenceThread(() -> getInstance().classifyNative(i1, j1, i2, j2));
    }

    /**
     * Rivers and lakes of a window of native pixels (i = Z, j = X), carved as a scale-1 world
     * would carve them, for the explorer's map.
     *
     * @param elev elevation (m) with the channels and lake beds cut in
     * @param kind per pixel 0 dry, 1 river, 2 lake; null when no water lies in the window or the
     *             world has no rivers
     * @param seen    like {@code kind}, but the water as it is in the game: also what {@code kind} misses, water less than 30 m
     *                deep or over the sea (the places of settlements are chosen by {@code kind}). Null with it
     * @param surface height of that water's surface (whole m), {@link #NONE} where there is none; null with {@code kind}
     * @param share   how much of the pixel that water covers (255: all of it); null with {@code kind}
     */
    public record NativeWater(float[] elev, byte[] kind, byte[] seen, short[] surface, byte[] share, int height, int width) {
        public static final short NONE = RiverCarver.NO_WATER;
        public static final byte RIVER = 1, LAKE = 2;

        /** The share of a pixel under water, by half the width (m) of the channel through it: never none. */
        static byte share(float halfWidth) {
            return (byte) Math.max(1, Math.min(255, Math.round(255 * 2 * halfWidth / WorldPipelineModelConfig.nativeResolution())));
        }
    }

    /** See {@link NativeWater}. Runs on the inference thread. */
    public static NativeWater getPipelineWater(int i1, int j1, int i2, int j2) throws Exception {
        return submitToInferenceThread(() -> getInstance().waterNative(i1, j1, i2, j2));
    }

    /**
     * What the explorer shows of one window of native pixels (i = Z, j = X), made in a single visit to
     * the inference thread: each part is exactly what {@link #getPipelineData}, {@link #getPipelineWater}
     * and {@link #getPipelineBiomes} return, but the request waits in the queue once, not once per part,
     * and no tile of the game can push the window's model output out of the caches between the parts.
     *
     * @param elev        elevation (m), or null when not asked for
     * @param temperature mean temperature (degC), or null when not asked for
     * @param water       rivers and lakes, or null when not asked for
     * @param biomes      biomes, or null when not asked for
     */
    public record NativeDetail(float[] elev, float[] temperature, NativeWater water, NativeBiomes biomes) {}

    /** See {@link NativeDetail}. Runs on the inference thread, ahead of the game's tiles. */
    public static NativeDetail getPipelineDetail(int i1, int j1, int i2, int j2, boolean withData, boolean withWater,
                                                 boolean withBiomes) throws Exception {
        return submitToInferenceThread(() -> {
            LocalTerrainProvider p = getInstance();
            long t0 = System.nanoTime(), runs0 = OnnxModel.totalRuns(), nanos0 = OnnxModel.totalRunNanos();
            long swaps0 = OnnxModel.totalSlotSwaps();
            float[] elev = null, temperature = null;
            if (withData) {
                float[][] out = p.pipeline.get(i1, j1, i2, j2, true);
                elev = out[0];
                temperature = java.util.Arrays.copyOf(out[1], elev.length);   // the first of the climate's planes
            }
            long t1 = System.nanoTime();
            NativeWater water = withWater ? p.waterNative(i1, j1, i2, j2) : null;
            long t2 = System.nanoTime();
            NativeBiomes biomes = withBiomes ? p.classifyNative(i1, j1, i2, j2) : null;
            long t3 = System.nanoTime();
            LOG.info("Terrain explorer window {}x{} at i={} j={}: {} ms (ground {} ms, rivers {} ms, biomes {} ms), of which"
                            + " {} ms in {} model runs ({} model reloads)",
                    i2 - i1, j2 - j1, i1, j1, (t3 - t0) / 1_000_000, (t1 - t0) / 1_000_000, (t2 - t1) / 1_000_000,
                    (t3 - t2) / 1_000_000, (OnnxModel.totalRunNanos() - nanos0) / 1_000_000, OnnxModel.totalRuns() - runs0,
                    OnnxModel.totalSlotSwaps() - swaps0);
            return new NativeDetail(elev, temperature, water, biomes);
        });
    }

    /**
     * What the place of a settlement is chosen on: a window of native pixels and the rivers of the coarse cells it may
     * stand in ({@link com.github.xandergos.terraindiffusionmc.hydro.RiverRouter#sketch}). Beyond those cells no water
     * is shown. {@code dunes} is the height (m) of the desert dune on each pixel, which {@code ground} does not count; null
     * where none lies.
     */
    public record SiteGround(NativeWater ground, List<com.github.xandergos.terraindiffusionmc.hydro.RiverRouter.CellRivers> rivers,
                             float[] dunes) {}

    /**
     * {@link SiteGround} of a window, with the rivers of cells ci0..ci1 and cj0..cj1 (without the last). For one cell it
     * reads no more than this cell's finished ground and 40 pixels round it, which every tile of the game in the cell and
     * in the four cells beside reads too. Waits for the terrain models.
     */
    public static SiteGround getSiteGround(int i1, int j1, int i2, int j2, int ci0, int cj0, int ci1, int cj1) throws Exception {
        return submitToInferenceThread(() -> {
            LocalTerrainProvider p = getInstance();
            var router = p.rivers();
            List<com.github.xandergos.terraindiffusionmc.hydro.RiverRouter.CellRivers> all = new java.util.ArrayList<>();
            if (router != null) for (int ci = ci0; ci < ci1; ci++) for (int cj = cj0; cj < cj1; cj++) all.add(router.sketch(ci, cj));
            NativeWater w = p.waterNative(i1, j1, i2, j2, (a, b) -> a < ci0 || a >= ci1 || b < cj0 || b >= cj1 || router == null
                    ? null : all.get((a - ci0) * (cj1 - cj0) + b - cj0));
            float[] dunes = !com.github.xandergos.terraindiffusionmc.world.WorldDesert.on() ? null : DesertDunes.onPixels(p.pipeline,
                    instanceSeed, WorldScaleManager.getCurrentScale(), i1, j1, i2, j2,
                    (a, b, c, d) -> p.pipeline.get(a, b, c, d, false)[0], w.elev(), w.kind());
            return new SiteGround(w, all, dunes);
        });
    }

    /**
     * The ground of one cell of the river network and {@code pad} pixels round it, with the rivers of that cell alone: as
     * {@link #getSiteGround} has it, but without its dunes, for which it would read the land far upwind. Waits for the terrain models.
     */
    public static NativeWater getCellGround(int ci, int cj, int pad) throws Exception {
        final int cell = com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork.CELL, i1 = ci * cell, j1 = cj * cell;
        return submitToInferenceThread(() -> {
            LocalTerrainProvider p = getInstance();
            var router = p.rivers();
            var own = router == null ? null : router.sketch(ci, cj);
            return p.waterNative(i1 - pad, j1 - pad, i1 + cell + pad, j1 + cell + pad, (a, b) -> a == ci && b == cj ? own : null);
        });
    }

    /**
     * A square of 7.68 km as {@link SpringPlace} looks at it, on the ground {@link #getSiteGround} reads for one cell. Waits for
     * the terrain models where that ground is not there yet.
     */
    static SpringPlace.Square getSpringSquare(int ci, int cj) throws Exception {
        return submitToInferenceThread(() -> getInstance().springSquare(ci, cj));
    }

    /** {@link #getSpringSquare} for whoever is on the inference thread. */
    private SpringPlace.Square springSquare(int ci, int cj) {
        int n = com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork.CELL, i0 = ci * n, j0 = cj * n;
        var router = rivers();
        var cell = router == null ? null : router.sketch(ci, cj);
        NativeWater w = waterNative(i0, j0, i0 + n, j0 + n, (a, b) -> a == ci && b == cj ? cell : null);
        pipeline.hydro().survey(ci, cj, 1);   // (so that the climate is known, whoever asked for what before)
        float[] c = peekClimate(ci, cj);
        return new SpringPlace.Square(ci, cj, w.elev(), w.kind(), cell, RiverDeltas.on() ? pipeline.deltas().near(i0, j0, i0 + n, j0 + n) : List.of(),
                c == null ? SpringField.UNKNOWN_YEAR : c[1] + 6.5 * Math.max(0, c[0]) / 1000);
    }

    private NativeWater waterNative(int i1, int j1, int i2, int j2) {
        var router = rivers();
        return waterNative(i1, j1, i2, j2, router == null ? (a, b) -> null : router::cell);
    }

    private NativeWater waterNative(int i1, int j1, int i2, int j2, RiverCarver.Cells rivers) {
        int H = i2 - i1, W = j2 - j1;
        // one pixel wider, as for a tile, so the banks beside every channel are known
        float[] big = pipeline.get(i1 - 1, j1 - 1, i2 + 1, j2 + 1, false)[0].clone();
        RiverCarver.Exact exact = new RiverCarver.Exact((H + 2) * (W + 2), WorldScaleManager.getCurrentScale());
        RiverCarver.Result r = RiverCarver.carve(big, H + 2, W + 2, i1 - 1, j1 - 1, 1, rivers, exact);
        float[] elev = cropInner(big, H, W);
        if (r == null) return new NativeWater(elev, null, null, null, null, H, W);
        byte[] kind = new byte[H * W], seen = cropInner(exact.kind, H, W), share = new byte[H * W];
        short[] wf = cropInner(r.water(), H, W), ff = cropInner(r.flow(), H, W), surface = cropInner(exact.surface, H, W);
        float[] half = cropInner(exact.half, H, W);
        for (int p = 0; p < H * W; p++) {
            if (wf[p] != RiverCarver.NO_WATER) kind[p] = (ff[p] & 0xff) == 0 ? NativeWater.LAKE : NativeWater.RIVER;
            if (surface[p] != NativeWater.NONE) share[p] = NativeWater.share(half[p]);
        }
        return new NativeWater(elev, kind, seen, surface, share, H, W);
    }

    private NativeBiomes classifyNative(int i1, int j1, int i2, int j2) {
        int H = i2 - i1, W = j2 - j1;

        // Landform metrics need a wide elevation window; the slope stencil needs 1 pixel.
        int P = LandformMetrics.PAD;
        int bH = H + 2 * P, bW = W + 2 * P;
        float[] elevBig = pipeline.get(i1 - P, j1 - P, i2 + P, j2 + P, false)[0];
        float[] landBig = LandformMetrics.compute(elevBig, bH, bW);
        // the sea near by in a disc, as the game's ecotone worlds take it: a square window drew straight coastal borders
        System.arraycopy(LandformMetrics.seaDisc(elevBig, bH, bW), 0, landBig, 3 * bH * bW, bH * bW);
        float[] terrain = cropChannels(landBig, LandformMetrics.CHANNELS, bH, bW, P, P, H, W);
        float[] elevPadded = cropChannels(elevBig, 1, bH, bW, P - 1, P - 1, H + 2, W + 2);

        float[][] out = pipeline.get(i1, j1, i2, j2, true);
        float[] elevFlat = out[0];
        float[] climate  = out[1];

        WaterContext water = WaterContext.compute(H, W, i1, j1, 1, rivers(), pipeline.hydro());
        short[] biomeFlat = BiomeClassifier.classify(elevFlat, climate, terrain, i1, j1, elevPadded, H, W, NATIVE_RESOLUTION, water);
        if (BarrierIslands.on()) BarrierIslands.biomes(pipeline, biomeFlat, elevFlat, climate, i1, j1, H, W, 1);
        Reefs.Tile reef = Reefs.blocks(pipeline, elevPadded.clone(), climate, i1, j1, H, W, 1, false);
        if (reef != null) reef.biomes(biomeFlat);
        planetPolarBiomes(biomeFlat, elevFlat, i1, j1, H, W, 1);
        return new NativeBiomes(elevFlat, biomeFlat, regionalElevation(elevFlat, terrain, H * W), H, W, elevPadded,
                climate, terrain);
    }

    // =========================================================================
    // Scale > 1: pipeline at native res → bilinear upsample to block res
    // =========================================================================

    /**
     * 0: rule-based fine relief; 1: the experimental model detail in its place (and in place of the drainage
     * gullies); 2: model detail, drainage gullies kept. From {@code worldgen.experimental_model_detail}.
     */
    private static volatile int modelDetailMode =
            TerrainDiffusionConfig.experimentalModelDetail();
    /** Test hook: gets every upsampled tile's finished ground in metres ({i1, j1, H, W}, row-major). */
    private static volatile java.util.function.BiConsumer<int[], float[]> floatSink;

    /** Largest change the model detail makes, metres (approached smoothly). */
    private static final float MODEL_DETAIL_MAX = 10f;

    /**
     * The upsampled ground of a window plus the models' own fine relief ({@link WorldPipeline#modelDetail}):
     * none under the sea, fading in over the first 2 m above it.
     */
    private float[] withModelDetail(float[] smooth, int z0, int x0, int bH, int bW, int scale) {
        float[] d = pipeline.modelDetail(z0, x0, z0 + bH, x0 + bW, scale);
        float[] out = smooth.clone();
        for (int p = 0; p < out.length; p++) {
            float e = smooth[p];
            if (e <= 0f) continue;
            float v = MODEL_DETAIL_MAX * (float) Math.tanh(d[p] / MODEL_DETAIL_MAX);
            out[p] = e + v * Math.min(1f, e / 2f);
        }
        return out;
    }

    private HeightmapData handleUpsampled(int i1, int j1, int i2, int j2, int scale) {
        int H = i2 - i1, W = j2 - j1;
        float pixelSizeM = NATIVE_RESOLUTION / scale;

        // Convert block coords to native pixel coords
        int i1n = Math.floorDiv(i1, scale);
        int j1n = Math.floorDiv(j1, scale);
        int i2n = -Math.floorDiv(-i2, scale);
        int j2n = -Math.floorDiv(-j2, scale);

        // Native padding: 1 for the slope stencil and banks, 2 for bicubic (1 for bilinear), and 2
        // more for the coastline blur, with one to spare. Every upsampled value reads only native
        // pixels near it, so the padding changes nothing but which pixels are fetched.
        int pad = 6;
        int i1p = i1n - pad, j1p = j1n - pad;
        int i2p = i2n + pad, j2p = j2n + pad;
        int nH = i2p - i1p, nW = j2p - j1p;

        float[][] out = pipeline.get(i1p, j1p, i2p, j2p, true);
        float[] elevNativeFlat    = out[0];
        float[] climateNativeFlat = out[1];

        // Upsample elevation: (nH, nW) → (nH*scale, nW*scale); smooth (bicubic) in worlds made
        // since terrain version 2, bilinear in older ones so their new chunks still join the old
        float[][] elevNative2D = to2D(elevNativeFlat, nH, nW);
        float[][] elevUp = com.github.xandergos.terraindiffusionmc.world.WorldTerrain.smoothUpsampling()
                ? LaplacianUtils.bicubicResize(elevNative2D, nH * scale, nW * scale)
                : LaplacianUtils.bilinearResize(elevNative2D, nH * scale, nW * scale);
        if (com.github.xandergos.terraindiffusionmc.world.WorldTerrain.smoothUpsampling()) {
            smoothCoastline(elevUp, elevNative2D, nH, nW, scale);
        }

        // planet worlds: cliffed coasts, scarps and rolling uplands, raised on the smooth ground before anything
        // reads it (the wider native window is the one the landform metrics fetch below)
        int P = LandformMetrics.PAD;
        float[] elevBigEarly = null;
        // the ground before the sea cliffs and scarps, for the hills to be laid under them
        float[][] elevNoCliffs = null;
        if (PlanetCliffs.ON && scale >= 2 && pipeline.planet() != null) {
            boolean delta = RiverDeltas.on() && !pipeline.deltas().near(i1p, j1p, i2p, j2p).isEmpty();
            if (HillRelief.on(scale) || delta) {
                elevNoCliffs = new float[elevUp.length][];
                for (int r = 0; r < elevUp.length; r++) elevNoCliffs[r] = elevUp[r].clone();
            }
            elevBigEarly = pipeline.get(i1n - P, j1n - P, i2n + P, j2n + P, false)[0];
            PlanetCliffs.apply(elevUp, scale, i1p, j1p, elevBigEarly, (i2n - i1n) + 2 * P, (j2n - j1n) + 2 * P, i1n - P, j1n - P,
                    i1n, j1n, i2n, j2n, (13 + scale) / scale + 2, pipeline.planet(), rivers());
            // no cliff stands on ground a river has laid down
            if (delta) pipeline.deltas().keep(elevUp, elevNoCliffs, i1p, j1p, scale,
                    pipeline.getElevationBeforeDeltas(i1p - 1, j1p - 1, i2p + 1, j2p + 1));
        }

        // Crop offsets in the upsampled array
        int padUp   = pad * scale;
        int offsetI = i1 - i1n * scale;
        int offsetJ = j1 - j1n * scale;
        int cropI1  = padUp + offsetI;
        int cropJ1  = padUp + offsetJ;

        float[] elevSmooth = cropFlat(elevUp, cropI1,     cropJ1,     H,   W,   nH * scale, nW * scale);
        float[] elevPadded = cropFlat(elevUp, cropI1 - 1, cropJ1 - 1, H+2, W+2, nH * scale, nW * scale);

        // glacial deposit fields (former ice extent, hummocky moraine, kettles, ice flow), or null
        float[] glacial = com.github.xandergos.terraindiffusionmc.world.WorldGlacial.on()
                ? GlacialSculpt.fields(pipeline, i1p, j1p, i2p, j2p) : null;

        // Upsample climate (4, nH, nW) → (4, H, W)
        float[] climate = upsampleClimate(climateNativeFlat, nH, nW, cropI1, cropJ1, H, W, scale, nH * scale, nW * scale);
        // planet worlds: what shapes the ground reads the climate the relief was made with
        float[] carving = pipeline.reliefClimate(i1p, j1p, i2p, j2p, elevNativeFlat, climateNativeFlat);
        float[] climateRelief = carving == climateNativeFlat ? climate
                : upsampleClimate(carving, nH, nW, cropI1, cropJ1, H, W, scale, nH * scale, nW * scale);

        // Landform metrics on a wider native window, cropped to the 2-pixel window above and upsampled alike.
        int bH = (i2n - i1n) + 2 * P, bW = (j2n - j1n) + 2 * P;
        float[] elevBig = elevBigEarly != null ? elevBigEarly : pipeline.get(i1n - P, j1n - P, i2n + P, j2n + P, false)[0];
        float[] landBig = LandformMetrics.compute(elevBig, bH, bW);
        float[] landNative = cropChannels(landBig, LandformMetrics.CHANNELS, bH, bW, P - pad, P - pad, nH, nW);
        float[] terrain = upsampleChannels(landNative, LandformMetrics.CHANNELS, nH, nW, cropI1, cropJ1, H, W,
                nH * scale, nW * scale);

        // final elevation one pixel wider than the tile, for the river banks
        float[] elevSmoothBig = cropFlat(elevUp, cropI1 - 1, cropJ1 - 1, H + 2, W + 2, nH * scale, nW * scale);
        float[] elevPaddedBig = cropFlat(elevUp, cropI1 - 2, cropJ1 - 2, H + 4, W + 4, nH * scale, nW * scale);
        // experimental model detail: the models' own relief below the 30 m pixel, in place of the rule-based one
        // (before the rivers, which cut through it as they cut through the rule-based relief)
        int modelDetail = scale >= 4 ? modelDetailMode : 0;
        boolean hills = HillRelief.on(scale) && modelDetail == 0;
        float[] elevOutBig = hills ? elevSmoothBig.clone() : modelDetail != 0 ? withModelDetail(elevSmoothBig, i1 - 1, j1 - 1, H + 2, W + 2, scale)
                : addElevationNoise(elevSmoothBig, elevPaddedBig, i1 - 1, j1 - 1, H + 2, W + 2, pixelSizeM);
        // worlds with drainage gullies (ground version 1) have no striped gullies: the drainage gullies are
        // laid on after the rivers are cut, and fade out towards the water, where the stripes would
        // otherwise be left standing as combs of straight grooves at right angles to the banks
        // (only over the detailed relief, which supplies the ground without its striped gullies)
        boolean groundDetail = com.github.xandergos.terraindiffusionmc.world.WorldGround.drainageGullies()
                && com.github.xandergos.terraindiffusionmc.world.WorldRelief.detailed() && modelDetail != 1;
        float[] noGully = groundDetail ? new float[(H + 2) * (W + 2)] : null;
        if (modelDetail != 0) {
            // the model's relief has no striped gullies to swap for the drainage gullies
            if (noGully != null) System.arraycopy(elevOutBig, 0, noGully, 0, noGully.length);
        } else if (com.github.xandergos.terraindiffusionmc.world.WorldRelief.detailed()) {
            ReliefDetail.add(elevOutBig, elevSmoothBig, elevPaddedBig, climateRelief, terrain, H, W, i1 - 1, j1 - 1, pixelSizeM,
                    noGully, glacial == null ? null
                            : upsampleChannels(glacial, 3, nH, nW, cropI1, cropJ1, H, W, nH * scale, nW * scale), !hills);
        }
        if (noGully != null) System.arraycopy(noGully, 0, elevOutBig, 0, noGully.length);
        boolean desertOn = com.github.xandergos.terraindiffusionmc.world.WorldDesert.on();
        float[] preCarve = groundDetail || desertOn ? elevOutBig.clone() : null;
        RiverCarver.Result rivers = RiverCarver.carve(elevOutBig, H + 2, W + 2, i1 - 1, j1 - 1, scale, rivers());
        // the dunes come after the drainage gullies and must still know how deep the rivers alone cut
        float[] carved = groundDetail && desertOn ? elevOutBig.clone() : null;
        if (groundDetail) {
            long tg = System.nanoTime();
            int gp = GroundDetail.HALO_NATIVE;
            float[][] gw = pipeline.getRelief(i1n - gp, j1n - gp, i2n + gp, j2n + gp);
            GroundDetail.Field field = new GroundDetail.Field(gw[0], gw[1], i1n - gp, j1n - gp,
                    (i2n - i1n) + 2 * gp, (j2n - j1n) + 2 * gp);
            GroundDetail.TIMES[4] += System.nanoTime() - tg;
            float[][] plain = elevNoCliffs;
            GroundDetail.Hills over = !hills ? null : (dug, level) -> HillRelief.change(pipeline, elevUp, plain, cropI1 - 1, cropJ1 - 1,
                    H + 2, W + 2, i1 - 1, j1 - 1, scale, cacheStamp(), glacial, i1p, j1p, i2p - i1p, j2p - j1p,
                    new HillRelief.Rivers(rivers(), dug, level));
            GroundDetail.apply(elevOutBig, preCarve, noGully, rivers == null ? null : rivers.water(), field, rivers(),
                    H + 2, W + 2, i1 - 1, j1 - 1, scale, cacheStamp(), GroundDetail.debugSink(),
                    over);
        }
        Once<float[]> nearWater = new Once<>(() -> waterNear(i1, j1, H, W, scale));
        if (com.github.xandergos.terraindiffusionmc.world.WorldShapes.measured()) {
            // (here the ring of one block round the tile is as whole as the tile: dunes are laid on the tile's own blocks only,
            // so after them two tiles would not agree on the blocks along their edge)
            SingleBlocks.mend(elevOutBig, nearWater, rivers == null ? null : rivers.water(), H, W, pixelSizeM);
        }
        // feat-desert: heightmap dunes, on the finished ground (after the drainage gullies, which would otherwise
        // be cut and fanned over the sand); biomes still use elevSmooth
        DesertDunes.Tile desert = null;
        if (desertOn) {
            float[] before = preCarve;
            if (carved != null) {
                // the ground as it would be now had no river been cut: keeps the dunes clear of carved channels only
                for (int b = 0; b < carved.length; b++) carved[b] = preCarve[b] + (elevOutBig[b] - carved[b]);
                before = carved;
            }
            float[] sand = upsampleChannels(cropChannels(DesertDunes.landform(elevBig, bH, bW), LandformMetrics.CHANNELS,
                    bH, bW, P - pad, P - pad, nH, nW), LandformMetrics.CHANNELS, nH, nW, cropI1, cropJ1, H, W, nH * scale, nW * scale);
            desert = DesertDunes.apply(elevOutBig, before, elevSmoothBig, rivers == null ? null : rivers.water(),
                    climateRelief, sand, H, W, i1, j1, pixelSizeM, instanceSeed, elevUp, cropI1, cropJ1, rivers() == null ? null
                            : () -> DesertDunes.besideWater(H, W, i1, j1, scale, pixelSizeM, rivers(), elevOutBig, elevUp, cropI1, cropJ1));
        }
        // rockfall talus: where the debris of the cliffs lands (sorting zones), and the wedge it builds at their foot
        short[] talus = null;
        if (scale >= 2 && com.github.xandergos.terraindiffusionmc.world.WorldSlopes.talus()) {
            if (com.github.xandergos.terraindiffusionmc.world.WorldShapes.measured()) {
                Talus.Tile t = Talus.compute(elevBig, bH, bW, i1n - P, j1n - P, scale, i1, j1, H, W, !hills ? null
                        : HillRelief.forScree(pipeline, rivers(), scale, cacheStamp()),
                        lakesNear(i1n, j1n, i2n, j2n));
                if (t.raises()) {
                    Talus.applyRaise(elevOutBig, t, rivers == null ? null : rivers.water(), rivers == null ? null : rivers.flow(),
                            nearWater.get(), H, W, i1 - 1, j1 - 1, pixelSizeM);
                }
                talus = t.cls;
            } else {
                TalusBefore.Tile t = TalusBefore.compute(elevBig, bH, bW, i1n - P, j1n - P, scale, i1, j1, H, W, !hills ? null
                        : (z, r0, c0, gh, gw, per) -> HillRelief.benchesBefore(pipeline, rivers(), z, gh, gw, r0, c0, per, scale, cacheStamp()));
                if (t.raises()) {
                    TalusBefore.applyRaise(elevOutBig, t, rivers == null ? null : rivers.water(), waterNear(i1, j1, H, W, scale), H, W);
                }
                talus = t.cls;
            }
        }
        // beaches and coasts (coast version 1): the last height step, so nothing before it undoes the profile
        float[][] mud = com.github.xandergos.terraindiffusionmc.world.WorldCoast.beaches() ? WaterContext.delta(H, W, i1, j1, scale) : null;
        float[] noBeach = mud == null ? null : cropInner(elevOutBig, H, W);
        boolean beaches = com.github.xandergos.terraindiffusionmc.world.WorldCoast.beaches(), metre = scale == com.github.xandergos.terraindiffusionmc.world.WorldScaleManager.METRE;
        byte[] lagoon = !beaches && !metre ? null
                : pipeline.deltas().sheltered(BarrierIslands.on() ? BarrierIslands.lagoonMask(pipeline, i1n - P, j1n - P, bH, bW) : null, i1n - P, j1n - P, bH, bW);
        boolean[] dips = (beaches || metre) && scale >= 2 ? CoastStep.dips(pipeline, elevBig, i1n - P, j1n - P, bH, bW) : null;
        if (metre) SeaBed.apply(elevOutBig, rivers == null ? null : rivers.water(), dips, lagoon, mud == null ? null : mud[0], bH, bW, i1n - P, j1n - P, H, W, i1, j1, scale);
        CoastStep.Result coast = beaches ? CoastStep.apply(elevOutBig, rivers == null ? null : rivers.water(), elevUp, cropI1 - 1, cropJ1 - 1,
                elevBig, bH, bW, i1n - P, j1n - P, climateRelief, climate, H, W, i1, j1, scale, lagoon, dips, rivers()) : null;
        // atolls: where the 30 m ground is too coarse, block by block
        Reefs.Tile reef = Reefs.blocks(pipeline, elevOutBig, climate, i1, j1, H, W, scale, true);
        float[] elevOut = cropInner(elevOutBig, H, W);
        if (coast != null && mud != null) RiverDeltas.muddy(coast.zones(), elevOut, noBeach, mud);
        java.util.function.BiConsumer<int[], float[]> sink = floatSink;
        if (sink != null) sink.accept(new int[]{i1, j1, H, W}, elevOut);

        short[] biomeFlat;
        if (com.github.xandergos.terraindiffusionmc.world.WorldBiomes.ecotones()) {
            int m = BiomeClassifier.ECO_MARGIN_BLOCKS;
            float[] elevE = cropFlat(elevUp, cropI1 - m, cropJ1 - m, H + 2 * m, W + 2 * m, nH * scale, nW * scale);
            float[] elevPadE = cropFlat(elevUp, cropI1 - m - 1, cropJ1 - m - 1, H + 2 * m + 2, W + 2 * m + 2, nH * scale, nW * scale);
            biomeFlat = classifyEcotones(elevE, elevPadE, i1, j1, H, W, scale, pixelSizeM);
        } else {
            WaterContext water = WaterContext.compute(H, W, i1, j1, scale, rivers(), pipeline.hydro());
            biomeFlat = BiomeClassifier.classify(elevSmooth, climate, terrain, i1, j1, elevPadded, H, W, pixelSizeM, water);
        }
        // a barrier island's biomes follow its cross-section
        if (BarrierIslands.on()) BarrierIslands.biomes(pipeline, biomeFlat, elevOut, climate, i1, j1, H, W, scale);
        if (coast != null) coast.overrideBiomes(biomeFlat);
        if (reef != null) reef.biomes(biomeFlat);
        // after the beaches: a polar ice sheet reaches the sea as ice, not as a beach biome
        planetPolarBiomes(biomeFlat, elevSmooth, i1, j1, H, W, scale);
        if (rivers != null) {
            // in a world made before that, the beds stay as they lie in the chunks that are made, but for the new deltas'
            boolean all = com.github.xandergos.terraindiffusionmc.world.WorldDeltas.all() || com.github.xandergos.terraindiffusionmc.world.WorldBrooks.bends();
            float[][] delta = all ? null : WaterContext.delta(H, W, i1, j1, scale);
            if (all || delta != null) RiverCarver.deepen(elevOut, H, W, rivers, scale, all ? null : delta[0]);
        }
        HeightmapData data = buildHeightmapData(elevOut, biomeFlat, regionalElevation(elevSmooth, terrain, H * W), rivers, H, W);
        float[] topoNative = topoIndices(i1p, j1p, i2p, j2p);
        float[] topo = topoNative == null ? null : upsampleChannels(topoNative, TopoIndices.CHANNELS, nH, nW, cropI1, cropJ1,
                H, W, nH * scale, nW * scale);
        data.flora = FloraGrid.of(climate, terrain, elevSmooth, topo, H, W);
        if (coast != null) data.shore = coast.zones();
        if (reef != null) data.shore = reef.over(data.shore);
        if (desert != null) data.desert = desert.classes();   // feat-desert
        if (talus != null) {
            data.talus = new short[H][W];
            for (int r = 0; r < H; r++) System.arraycopy(talus, r * W, data.talus[r], 0, W);
        }
        if (glacial != null) data.glacial = new GlacialDeposits.Tile(glacial, i1p, j1p, nH, nW, scale, i1, j1);
        return data;
    }

    /**
     * Biomes of a tile of an ecotone world (see {@link com.github.xandergos.terraindiffusionmc.world.WorldBiomes}),
     * classified at quart centres by {@link BiomeClassifier#classifyEcotones}.
     *
     * @param elevE    smooth block elevation of the tile plus {@link BiomeClassifier#ECO_MARGIN_BLOCKS}
     *                 (from block row {@code i1 - m}, column {@code j1 - m}), {@code (H + 2m) x (W + 2m)}
     * @param elevPadE the same with one more block all round
     */
    private short[] classifyEcotones(float[] elevE, float[] elevPadE, int i1, int j1, int H, int W, int scale,
                                     float pixelSizeM) {
        int m = BiomeClassifier.ECO_MARGIN_BLOCKS;
        int HE = H + 2 * m, WE = W + 2 * m;
        WaterContext waterE = WaterContext.compute(HE, WE, i1 - m, j1 - m, scale, rivers(), pipeline.hydro());
        int i1n = Math.floorDiv(i1, scale), j1n = Math.floorDiv(j1, scale);
        int i2n = -Math.floorDiv(-(i1 + H), scale), j2n = -Math.floorDiv(-(j1 + W), scale);

        // the large-scale climate, wide enough for the displacement: coarse model only, no inference
        int cp = EcotoneField.climatePad(scale, m);
        int ci = i1n - cp, cj = j1n - cp, cH = (i2n - i1n) + 2 * cp, cW = (j2n - j1n) + 2 * cp;
        float[] base = pipeline.getClimateBase(ci, cj, ci + cH, cj + cW);

        // elevation and landform (round sea fraction) over a narrower window
        int lp = EcotoneField.landPad(scale, m);
        int li = i1n - lp, lj = j1n - lp, lH = (i2n - i1n) + 2 * lp, lW = (j2n - j1n) + 2 * lp;
        int P = LandformMetrics.PAD;
        int bH = lH + 2 * P, bW = lW + 2 * P;
        float[] elevBig = pipeline.get(li - P, lj - P, li + lH + P, lj + lW + P, false)[0];
        float[] landBig = LandformMetrics.compute(elevBig, bH, bW);
        System.arraycopy(LandformMetrics.seaDisc(elevBig, bH, bW), 0, landBig, 3 * bH * bW, bH * bW);
        float[] land = cropChannels(landBig, LandformMetrics.CHANNELS, bH, bW, P, P, lH, lW);
        float[] elev = cropChannels(elevBig, 1, bH, bW, P, P, lH, lW);

        EcotoneField field = new EcotoneField(base, cH, cW, ci, cj, elev, land, lH, lW, li, lj, scale);
        return BiomeClassifier.classifyEcotones(elevE, elevPadE, HE, WE, i1 - m, j1 - m, pixelSizeM, waterE, field,
                i1, j1, H, W);
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    /**
     * Smooth coastlines (terrain version 2). The model draws a shore as a sharp land-sea edge
     * sampled every 30 m, so whatever the interpolation the shoreline keeps one step per model
     * pixel: from above, a staircase of steps {@code scale} blocks long. Here the side of the
     * shore a block lies on is taken from the model elevation, capped at {@link CoastStep#COAST_CAP} metres
     * either side of the sea and blurred by about one pixel, whose zero line is a smooth curve
     * through the middle of the staircase. Blocks on the wrong side of that curve (within about a model
     * pixel of the shore) are brought to just above or just below the sea; every other height,
     * coastal cliffs included, stays as it was.
     *
     * @param up  upsampled elevation (m), changed in place
     * @param nat the native elevation it was upsampled from
     */
    private static void smoothCoastline(float[][] up, float[][] nat, int nH, int nW, int scale) {
        boolean land = false, sea = false;
        for (float[] row : nat) {
            for (float v : row) {
                if (v >= 0f) land = true; else sea = true;
            }
        }
        if (!land || !sea) return;   // no shore in this window
        float[][] side = LaplacianUtils.bicubicResize(CoastStep.shoreSide(nat, nH, nW), up.length, up[0].length);
        for (int r = 0; r < up.length; r++) {
            for (int c = 0; c < up[0].length; c++) {
                float e = up[r][c], s = side[r][c];
                if (s >= 0f && e < 0f) up[r][c] = 0f;          // land by the smooth shore: just above the sea
                else if (s < 0f && e >= 0f) up[r][c] = -1f;    // sea by the smooth shore
            }
        }
    }

    private float[] addElevationNoise(float[] elevSmooth, float[] elevPadded,
                                       int i1, int j1, int H, int W, float pixelSizeM) {
        float[] slopeGradient = sobelGradient(elevPadded, H + 2, W + 2, H, W);
        float[] elevOut = elevSmooth.clone();
        float normFactor = 40f * pixelSizeM / NATIVE_RESOLUTION;
        float ampC = 100f * pixelSizeM / NATIVE_RESOLUTION;
        float ampF = 70f  * pixelSizeM / NATIVE_RESOLUTION;
        boolean smooth = com.github.xandergos.terraindiffusionmc.world.WorldTerrain.smoothUpsampling();

        for (int r = 0; r < H; r++) {
            for (int c = 0; c < W; c++) {
                int idx = r * W + c;
                float e = elevSmooth[idx];
                if (e < 0f) continue;

                float grad = slopeGradient[idx];
                float sf = Math.min(1f, grad / normFactor);
                sf = sf * sf * (float) Math.sqrt(sf);

                int nx = j1 + c, ny = i1 + r;
                elevOut[idx] = e
                        + ELEV_NOISE_COARSE.at(nx, ny) * ampC * sf
                        + ELEV_NOISE_FINE.at(nx, ny)   * ampF * sf;
                // in smooth-coast worlds the roughening never sinks land under the sea
                if (smooth) elevOut[idx] = Math.max(0f, elevOut[idx]);
            }
        }
        return elevOut;
    }

    private static float[] sobelGradient(float[] padded, int pH, int pW, int H, int W) {
        final float[] SOBEL_X = {-1,0,1, -2,0,2, -1,0,1};
        final float[] SOBEL_Y = {-1,-2,-1, 0,0,0, 1,2,1};
        float[] result = new float[H * W];
        for (int r = 0; r < H; r++) {
            for (int c = 0; c < W; c++) {
                float dx = 0, dy = 0;
                for (int k = 0; k < 9; k++) {
                    float v = padded[(r + k/3) * pW + (c + k%3)];
                    dx += v * SOBEL_X[k];
                    dy += v * SOBEL_Y[k];
                }
                dx /= 8f; dy /= 8f;
                result[r * W + c] = (float) Math.sqrt(dx * dx + dy * dy);
            }
        }
        return result;
    }

    /**
     * The topographic indices ({@link TopoIndices}) of native rows i1..i2, columns j1..j2, for the soils and the
     * vegetation (they change no terrain), or null if they could not be worked out.
     */
    private float[] topoIndices(int i1, int j1, int i2, int j2) {
        try {
            return TopoIndices.window(pipeline, cacheStamp(), i1, j1, i2, j2);
        } catch (Unwanted e) {
            throw e;
        } catch (RuntimeException e) {
            LOG.warn("Topographic indices failed at native ({}, {})", i1, j1, e);
            return null;
        }
    }

    private static float[] upsampleClimate(float[] climNative, int nH, int nW,
                                            int cropI1, int cropJ1, int H, int W,
                                            int scale, int upH, int upW) {
        if (climNative == null) return null;
        return upsampleChannels(climNative, 4, nH, nW, cropI1, cropJ1, H, W, upH, upW);
    }

    /** Bilinearly upsample the first {@code channels} planes of a (C, nH, nW) array and crop to (channels, H, W). */
    private static float[] upsampleChannels(float[] climNative, int channels, int nH, int nW,
                                            int cropI1, int cropJ1, int H, int W, int upH, int upW) {
        return LaplacianUtils.bilinearCrop(climNative, channels, nH, nW, upH, upW, cropI1, cropJ1, H, W);
    }

    /** Crop a (C, srcH, srcW) row-major array to (C, H, W) starting at (r0, c0). */
    private static float[] cropChannels(float[] src, int channels, int srcH, int srcW, int r0, int c0, int H, int W) {
        float[] out = new float[channels * H * W];
        for (int ch = 0; ch < channels; ch++) {
            int so = ch * srcH * srcW, oo = ch * H * W;
            for (int r = 0; r < H; r++)
                System.arraycopy(src, so + (r0 + r) * srcW + c0, out, oo + r * W, W);
        }
        return out;
    }

    private static float[] cropFlat(float[][] src, int r0, int c0, int H, int W, int srcH, int srcW) {
        float[] out = new float[H * W];
        for (int r = 0; r < H; r++) {
            int sr = Math.max(0, Math.min(srcH - 1, r0 + r));
            for (int c = 0; c < W; c++)
                out[r * W + c] = src[sr][Math.max(0, Math.min(srcW - 1, c0 + c))];
        }
        return out;
    }

    private static float[][] to2D(float[] flat, int H, int W) {
        float[][] a = new float[H][W];
        for (int r = 0; r < H; r++) System.arraycopy(flat, r * W, a[r], 0, W);
        return a;
    }

    /** Elevation minus the 1 km topographic position index: the mean elevation within ~1 km. */
    private static float[] regionalElevation(float[] elev, float[] terrain, int n) {
        float[] out = new float[n];
        for (int i = 0; i < n; i++) out[i] = elev[i] - terrain[n + i];
        return out;
    }

    /** The (H, W) interior of an (H + 2, W + 2) array. */
    private static float[] cropInner(float[] big, int H, int W) {
        float[] out = new float[H * W];
        for (int r = 0; r < H; r++) System.arraycopy(big, (r + 1) * (W + 2) + 1, out, r * W, W);
        return out;
    }

    private static byte[] cropInner(byte[] big, int H, int W) {
        byte[] out = new byte[H * W];
        for (int r = 0; r < H; r++) System.arraycopy(big, (r + 1) * (W + 2) + 1, out, r * W, W);
        return out;
    }

    private static short[] cropInner(short[] big, int H, int W) {
        short[] out = new short[H * W];
        for (int r = 0; r < H; r++) System.arraycopy(big, (r + 1) * (W + 2) + 1, out, r * W, W);
        return out;
    }

    private static HeightmapData buildHeightmapData(float[] elevFlat, short[] biomeFlat, float[] regionalFlat,
                                                    RiverCarver.Result rivers, int H, int W) {
        short[][] water = null, flow = null;
        byte[][] bed = null, speed = null;
        if (rivers != null) {
            short[] wf = cropInner(rivers.water(), H, W), ff = cropInner(rivers.flow(), H, W);
            water = new short[H][W];
            flow = new short[H][W];
            if (rivers.bed() != null) bed = new byte[H][W];
            speed = new byte[H][W];
            for (int r = 0; r < H; r++) {
                System.arraycopy(wf, r * W, water[r], 0, W);
                System.arraycopy(ff, r * W, flow[r], 0, W);
                if (bed != null) System.arraycopy(rivers.bed(), (r + 1) * (W + 2) + 1, bed[r], 0, W);
                System.arraycopy(rivers.speed(), (r + 1) * (W + 2) + 1, speed[r], 0, W);
            }
        }
        short[][] heightmap = new short[H][W];
        short[][] biomeIds  = new short[H][W];
        short[][] regional  = new short[H][W];
        for (int r = 0; r < H; r++)
            for (int c = 0; c < W; c++) {
                float e = elevFlat[r * W + c];
                heightmap[r][c] = (short) Math.max(-32768, Math.min(32767, (int) Math.floor(e)));
                biomeIds[r][c]  = biomeFlat[r * W + c];
                regional[r][c]  = (short) Math.max(-32768, Math.min(32767, Math.round(regionalFlat[r * W + c])));
            }
        HeightmapData out = new HeightmapData(heightmap, biomeIds, regional, water, flow, W, H);
        out.bed = bed;
        out.speed = speed;
        return out;
    }
}
