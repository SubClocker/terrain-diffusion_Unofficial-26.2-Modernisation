package com.github.xandergos.terraindiffusionmc.client.tint;

import com.github.xandergos.terraindiffusionmc.client.ClientSettings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSpecialEffects;
import net.minecraft.world.level.chunk.LevelChunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Smooth biome colours (grass, foliage, dry foliage and water) for Terrain Diffusion's biomes: a
 * colour field blurred over tens of blocks instead of vanilla's box of at most 15x15 blocks.
 *
 * <p>When a chunk arrives on the client its 16 quarts (4x4-block biome cells) are sampled once with
 * vanilla's colour resolvers. A chunk's field is the Gaussian blur of the samples around it (in
 * linear light, weights renormalised over the chunks that are loaded), kept as the blurred colour of
 * its quart centres plus a one-quart apron, and read per block by bilinear interpolation: continuous,
 * no steps. Fields are made on demand by whatever thread asks for a colour (Sodium's meshing threads,
 * vanilla's section compiler), and refreshed by one low-priority worker when chunks load nearby;
 * the worker waits for a burst of chunk loads to settle, and a chunk's non-empty sections are rebuilt
 * only if its colours changed visibly (by more than one step of 255).
 *
 * <p>Read through the four {@link BiomeColors} resolvers (see {@code BiomeColorsMixin}), which both
 * vanilla and Sodium (and so Iris and shader packs, which take the vertex colour) use. Biomes of other
 * mods and vanilla's keep their own colours; so do the 3 swamp biomes' mottled grass, which fades
 * into the blend across their border.
 */
public final class TintField {
    private static final Logger LOG = LoggerFactory.getLogger("terrain-diffusion-mc");
    public static final int GRASS = 0, FOLIAGE = 1, DRY_FOLIAGE = 2, WATER = 3;
    /** Quarts of apron around a chunk's 4x4 quarts in its field: the bilinear interpolation reads one beyond. */
    private static final int N = TintBlur.N;

    /** Raw quart samples of each loaded chunk: per quart grass (-1 for swamp grass), foliage, dry foliage, water (0xRRGGBB). */
    private static final ConcurrentHashMap<Long, int[]> RAW = new ConcurrentHashMap<>();
    private static final int RAW_PER_QUART = 4;
    /** Blurred fields ({@code N x N} quarts, {@link TintBlur#OUT} channels each, 16-bit fixed point). */
    private static final ConcurrentHashMap<Long, Field> FIELDS = new ConcurrentHashMap<>();
    /** Biomes that are Terrain Diffusion's (seen in a chunk with the mod's namespace). */
    private static final Set<Biome> TD = ConcurrentHashMap.newKeySet();
    /** The original resolvers (set by the mixin before it replaces them). */
    private static volatile ColorResolver origGrass, origFoliage, origDry, origWater;
    /** A biome with vanilla's swamp grass modifier, to ask for the mottled swamp grass at a block. */
    private static volatile Biome swampBiome;
    /** Bumped when the settings change: fields made under older settings are dropped. */
    private static final AtomicInteger EPOCH = new AtomicInteger();
    /**
     * Fields being computed on demand right now (count per chunk): a chunk loading meanwhile queues them
     * for a refresh, as it does fields already made, so no field misses a neighbour that arrived while
     * it was being computed.
     */
    private static final ConcurrentHashMap<Long, Integer> IN_FLIGHT = new ConcurrentHashMap<>();
    /** The level the samples belong to: another level (dimension change, new world) starts afresh. */
    private static volatile ClientLevel sampledLevel;

    private static final Object QUEUE_LOCK = new Object();
    /** Chunks whose fields want a refresh, with the time (ns) they were last queued. */
    private static final LinkedHashMap<Long, Long> QUEUE = new LinkedHashMap<>();
    /** The worker refreshes once nothing was queued for this long (ns), or the oldest entry waited {@link #MAX_WAIT_NS}. */
    private static final long QUIET_NS = 250_000_000L, MAX_WAIT_NS = 1_000_000_000L;
    private static volatile Thread worker;

    /** A chunk's blurred quart colours, 16-bit fixed point (see {@link TintBlur#quantise}). */
    private record Field(char[] grid, int epoch) {
    }

    private TintField() {
    }

    private static long key(int cx, int cz) {
        return ((long) cx << 32) | (cz & 0xFFFFFFFFL);
    }

    public static void install(ColorResolver grass, ColorResolver foliage, ColorResolver dry, ColorResolver water) {
        origGrass = grass;
        origFoliage = foliage;
        origDry = dry;
        origWater = water;
    }

    // ------------------------------------------------------------------ settings

    /** Blur sigma (blocks) of grass and foliage; 0 when blending is off. */
    static float sigma() {
        return ClientSettings.colourBlend().sigma;
    }

    /** Whether water colours are blended (otherwise they are vanilla's, see {@link TintResolver}). */
    static boolean waterBlended() {
        return ClientSettings.waterBlend() != ClientSettings.WaterBlend.OFF;
    }

    /** Blur sigma (blocks) of water colour; 0 when water keeps vanilla's colours. */
    static float waterSigma() {
        float s = sigma();
        return switch (ClientSettings.waterBlend()) {
            case OFF -> 0f;
            case SHORT -> Math.min(s, 12f);
            case SAME -> s;
        };
    }

    public static boolean active() {
        return sigma() > 0f;
    }

    /** Whether the field supplies this biome's colours (one of the mod's). */
    static boolean covers(Biome biome) {
        return TD.contains(biome);
    }

    /** Drops every field and redraws the world (after a settings change). */
    public static void settingsChanged() {
        EPOCH.incrementAndGet();
        VERSION.incrementAndGet();
        FIELDS.clear();
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level != null) {
            level.clearTintCaches();
            mc.levelExtractor.allChanged();
        }
    }

    /** Forgets everything (leaving a world). */
    public static void reset() {
        RAW.clear();
        FIELDS.clear();
        TD.clear();
        synchronized (QUEUE_LOCK) {
            QUEUE.clear();
        }
        swampBiome = null;
        sampledLevel = null;
        VERSION.incrementAndGet();
    }

    // ------------------------------------------------------------------ chunk events (main thread)

    public static void onChunkLoad(ClientLevel level, LevelChunk chunk) {
        if (level != sampledLevel) {
            // another dimension or world: the samples held are of chunks that are not there any more
            if (sampledLevel != null) {
                RAW.clear();
                FIELDS.clear();
                synchronized (QUEUE_LOCK) {
                    QUEUE.clear();
                }
                VERSION.incrementAndGet();
            }
            sampledLevel = level;
        }
        sampleChunk(level, chunk);
        invalidateAround(chunk.getPos().x(), chunk.getPos().z());
    }

    /** The server changed a chunk's biomes (e.g. {@code /fillbiome}): sample it again. Main thread. */
    public static void onBiomesChanged(ClientLevel level, int cx, int cz) {
        if (level != sampledLevel) return;
        LevelChunk chunk = level.getChunkSource().getChunk(cx, cz, net.minecraft.world.level.chunk.status.ChunkStatus.FULL, false);
        if (chunk == null) return;
        sampleChunk(level, chunk);
        invalidateAround(cx, cz);
    }

    public static void onChunkUnload(LevelChunk chunk) {
        long key = key(chunk.getPos().x(), chunk.getPos().z());
        RAW.remove(key);
        if (FIELDS.remove(key) != null) VERSION.incrementAndGet();
    }

    private static void sampleChunk(ClientLevel level, LevelChunk chunk) {
        int cx = chunk.getPos().x(), cz = chunk.getPos().z();
        int qy = QuartPos.fromBlock(Math.max(level.getMinY(), Math.min(level.getMaxY(), level.getSeaLevel())));
        sampleChunk(cx, cz, (qx, qz) -> chunk.getNoiseBiome((cx << 2) + qx, qy, (cz << 2) + qz));
    }

    /** The biome of a chunk's quart. */
    interface Quarts {
        Holder<Biome> biome(int qx, int qz);
    }

    /** Takes the samples of a chunk whose biomes are these. */
    static void sampleChunk(int cx, int cz, Quarts quarts) {
        if (origGrass == null) return;
        int[] raw = new int[16 * RAW_PER_QUART];
        boolean any = false;
        for (int qz = 0; qz < 4; qz++) {
            for (int qx = 0; qx < 4; qx++) {
                Holder<Biome> h = quarts.biome(qx, qz);
                Biome b = h.value();
                if (!TD.contains(b) && h.unwrapKey().map(k -> "terrain-diffusion-mc".equals(k.identifier().getNamespace()))
                        .orElse(false)) {
                    TD.add(b);
                }
                any |= TD.contains(b);
                double x = (cx << 4) + 4 * qx + 2, z = (cz << 4) + 4 * qz + 2;
                int s = (qz * 4 + qx) * RAW_PER_QUART;
                boolean swamp = b.getSpecialEffects().grassColorModifier() == BiomeSpecialEffects.GrassColorModifier.SWAMP;
                if (swamp && swampBiome == null) swampBiome = b;
                raw[s] = swamp ? -1 : origGrass.getColor(b, x, z) & 0xFFFFFF;
                raw[s + 1] = (origFoliage.getColor(b, x, z) & 0xFFFFFF) | (isNarrow(h) ? TintBlur.NARROW : 0);
                raw[s + 2] = origDry.getColor(b, x, z) & 0xFFFFFF;
                raw[s + 3] = origWater.getColor(b, x, z) & 0xFFFFFF;
            }
        }
        long key = key(cx, cz);
        if (any) RAW.put(key, raw);
        else RAW.remove(key);
    }

    /**
     * The mod's narrow landform biomes (river banks, beaches, marshes, oases): strips a few quarts
     * wide that keep their own colour instead of melting into the wide blend.
     */
    private static final Set<String> NARROW_BIOMES = Set.of(
            "riparian_forest", "desert_palm_oasis", "bottomland_hardwood_forest", "alder_carr",
            "freshwater_marsh", "reed_bed", "fen", "mangrove_forest", "nipa_palm_swamp",
            "sandy_beach", "shingle_beach", "black_sand_beach", "coastal_dune_field",
            "salt_marsh", "tidal_mudflats", "sea_cliffs", "chalk_cliffs");

    private static boolean isNarrow(Holder<Biome> h) {
        return h.unwrapKey().map(k -> "terrain-diffusion-mc".equals(k.identifier().getNamespace())
                && NARROW_BIOMES.contains(k.identifier().getPath())).orElse(false);
    }

    /**
     * Queues the fields that read this chunk (made, or being made right now) for a refresh on the
     * worker thread. Called after the chunk's samples are stored, so a field being computed either
     * read them or is queued here.
     */
    private static void invalidateAround(int cx, int cz) {
        if (!active()) return;
        int R = reachChunks();
        long now = System.nanoTime();
        boolean any = false;
        synchronized (QUEUE_LOCK) {
            for (int dz = -R; dz <= R; dz++)
                for (int dx = -R; dx <= R; dx++) {
                    long k = key(cx + dx, cz + dz);
                    if (FIELDS.containsKey(k) || IN_FLIGHT.containsKey(k)) {
                        QUEUE.remove(k);
                        QUEUE.put(k, now);
                        any = true;
                    }
                }
            if (any) QUEUE_LOCK.notifyAll();
        }
        if (any) ensureWorker();
    }

    /** Kernel radius in quarts of the wider of the two blurs. */
    private static int radiusQuarts() {
        float s = Math.max(sigma(), waterSigma()) / 4f;
        return s <= 0f ? 0 : (int) Math.ceil(3f * s);
    }

    /** Chunks around a chunk whose samples its field reads. */
    private static int reachChunks() {
        return (radiusQuarts() + 1 + 3) / 4;
    }

    // ------------------------------------------------------------------ field

    /** The blurred field of a chunk, computed now from the samples loaded; null when the chunk has none. */
    private static float[] compute(int cx, int cz) {
        return TintBlur.field((x, z) -> RAW.get(key(x, z)), cx, cz, sigma(), waterSigma(), ClientSettings.blendLinear());
    }

    private static Field field(int cx, int cz) {
        long key = key(cx, cz);
        Field f = FIELDS.get(key);
        int e = EPOCH.get();
        if (f != null && f.epoch == e) return f;
        IN_FLIGHT.merge(key, 1, Integer::sum);
        Field made;
        try {
            float[] grid = compute(cx, cz);
            if (grid == null) return null;
            made = new Field(TintBlur.quantise(grid), e);
            Field prev = FIELDS.putIfAbsent(key, made);
            if (prev != null && prev.epoch == e) return prev;
            if (prev != null) FIELDS.put(key, made);
        } finally {
            IN_FLIGHT.computeIfPresent(key, (k, n) -> n <= 1 ? null : n - 1);
        }
        // the chunk unloaded while its field was computed: don't keep it
        if (!RAW.containsKey(key)) FIELDS.remove(key, made);
        return made;
    }

    private static final ThreadLocal<long[]> LAST_KEY = ThreadLocal.withInitial(() -> new long[]{Long.MIN_VALUE});
    private static final ThreadLocal<Field[]> LAST_FIELD = ThreadLocal.withInitial(() -> new Field[1]);

    /**
     * The blended colour of a channel at a block, or -1 when there is no field there (the chunk is not
     * loaded or holds none of the mod's biomes): the caller then keeps vanilla's colour.
     */
    static int sample(int channel, double x, double z) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        // Sodium asks for every column of every block layer of a section: the colour of a column is the
        // same at every height, so remember the last few hundred per thread
        boolean whole = bx == x && bz == z;
        Memo memo = MEMO.get();
        int slot = ((bx * 0x9E3779B1) ^ (bz * 0x85EBCA6B) ^ (channel * 0x27D4EB2F)) >>> (32 - Memo.BITS);
        long mk = ((long) bx << 34) ^ ((long) (bz & 0x3FFFFFFF) << 2) ^ channel;
        int ver = VERSION.get();
        if (whole && memo.keys[slot] == mk && memo.ver[slot] == ver) return memo.vals[slot];
        int c = sampleField(channel, x, z, bx, bz);
        if (whole && c >= 0) {   // "no field yet" is not remembered: the chunk may arrive any moment
            memo.keys[slot] = mk;
            memo.ver[slot] = ver;
            memo.vals[slot] = c;
        }
        return c;
    }

    /** Per-thread memo of recent colours, valid while {@link #VERSION} is unchanged. */
    private static final class Memo {
        static final int BITS = 11;
        final long[] keys = new long[1 << BITS];
        final int[] ver = new int[1 << BITS];
        final int[] vals = new int[1 << BITS];

        Memo() {
            java.util.Arrays.fill(keys, Long.MIN_VALUE);
        }
    }

    private static final ThreadLocal<Memo> MEMO = ThreadLocal.withInitial(Memo::new);
    /** Bumped whenever a published field changes or is dropped, which voids the memos. */
    private static final AtomicInteger VERSION = new AtomicInteger();
    /** Vanilla's mottled swamp grass at a block (as the game gives it: 0xFFRRGGBB). */
    private static final TintBlur.SwampColour SWAMP = (x, z) -> {
        Biome sb = swampBiome;
        ColorResolver g = origGrass;
        return sb != null && g != null ? g.getColor(sb, x, z) : -1;
    };

    private static int sampleField(int channel, double x, double z, int bx, int bz) {
        int cx = bx >> 4, cz = bz >> 4;
        long key = key(cx, cz);
        long[] lk = LAST_KEY.get();
        Field[] lf = LAST_FIELD.get();
        Field f = lf[0];
        if (lk[0] != key || f == null || f.epoch != EPOCH.get() || FIELDS.get(key) != f) {
            f = field(cx, cz);
            if (f == null) return -1;
            lk[0] = key;
            lf[0] = f;
        }
        float lx = (float) (x - (cx << 4)), lz = (float) (z - (cz << 4));
        return TintBlur.colour(f.grid, channel, lx, lz, ClientSettings.blendLinear(), SWAMP, x, z);
    }

    // ------------------------------------------------------------------ worker

    private static void ensureWorker() {
        if (worker != null) return;
        synchronized (QUEUE_LOCK) {
            if (worker != null) return;
            Thread t = new Thread(TintField::workLoop, "TD biome colour blend");
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            worker = t;
            t.start();
        }
    }

    /**
     * Refreshes queued fields in batches, once the chunk loads around them have settled (nothing queued
     * for {@link #QUIET_NS}, or the oldest waited {@link #MAX_WAIT_NS}), so a field is refreshed once per
     * burst rather than once per ring of chunks arriving; rebuilds the chunks whose colours changed visibly.
     */
    private static void workLoop() {
        List<Long> batch = new ArrayList<>();
        while (true) {
            try {
                synchronized (QUEUE_LOCK) {
                    while (true) {
                        if (QUEUE.isEmpty()) {
                            QUEUE_LOCK.wait();
                            continue;
                        }
                        long now = System.nanoTime(), oldest = Long.MAX_VALUE, newest = Long.MIN_VALUE;
                        for (long t : QUEUE.values()) {
                            oldest = Math.min(oldest, t);
                            newest = Math.max(newest, t);
                        }
                        long wait = Math.min(newest + QUIET_NS, oldest + MAX_WAIT_NS) - now;
                        if (wait <= 0) break;
                        QUEUE_LOCK.wait(Math.max(1L, wait / 1_000_000L));
                    }
                    batch.addAll(QUEUE.keySet());
                    QUEUE.clear();
                }
                List<Long> changed = new ArrayList<>();
                List<Long> retry = new ArrayList<>();
                int e = EPOCH.get();
                for (long key : batch) {
                    Field old = FIELDS.get(key);
                    if (old == null) {
                        // being made on demand right now (it may have missed a neighbour): look again later
                        if (IN_FLIGHT.containsKey(key)) retry.add(key);
                        continue;
                    }
                    int cx = (int) (key >> 32), cz = (int) key;
                    float[] grid = compute(cx, cz);
                    if (grid == null) {
                        if (FIELDS.remove(key, old)) VERSION.incrementAndGet();
                        continue;
                    }
                    char[] q = TintBlur.quantise(grid);
                    if (old.epoch == e && !visiblyDifferent(old.grid, q)) continue;
                    Field made = new Field(q, e);
                    if (!FIELDS.replace(key, old, made)) continue;   // unloaded or replaced meanwhile
                    if (!RAW.containsKey(key)) {
                        FIELDS.remove(key, made);
                        continue;
                    }
                    VERSION.incrementAndGet();
                    changed.add(key);
                }
                batch.clear();
                if (!retry.isEmpty()) {
                    long now = System.nanoTime();
                    synchronized (QUEUE_LOCK) {
                        for (long k : retry) QUEUE.putIfAbsent(k, now);
                    }
                }
                if (!changed.isEmpty()) {
                    Minecraft mc = Minecraft.getInstance();
                    synchronized (DIRTY) {
                        boolean schedule = DIRTY.isEmpty();
                        DIRTY.addAll(changed);
                        if (schedule) mc.execute(() -> redraw(mc));
                    }
                }
            } catch (InterruptedException ie) {
                return;
            } catch (Throwable t) {
                LOG.warn("Terrain Diffusion: biome colour blend worker", t);
            }
        }
    }

    /** Chunks whose colours changed, waiting for the main thread to rebuild them (each once). */
    private static final Set<Long> DIRTY = new LinkedHashSet<>();

    /** Whether any blurred quart colour differs by more than one sRGB step (or appears / disappears). */
    private static boolean visiblyDifferent(char[] a, char[] b) {
        boolean linear = ClientSettings.blendLinear();
        for (int i = 0; i < a.length; i++) {
            char x = a[i], y = b[i];
            if (x == y) continue;
            if (x == TintBlur.NONE || y == TintBlur.NONE) return true;
            float fx = x / 65534f, fy = y / 65534f;
            if (i % TintBlur.OUT == TintBlur.O_SWAMP) {
                if (Math.abs(fx - fy) > 0.004f) return true;
                continue;
            }
            int sx = linear ? TintBlur.toSrgb(fx) : Math.round(fx * 255f);
            int sy = linear ? TintBlur.toSrgb(fy) : Math.round(fy * 255f);
            if (Math.abs(sx - sy) > 1) return true;
        }
        return false;
    }

    /**
     * Drops the cached colours of the changed chunks and rebuilds their sections that hold blocks (all
     * empty sections stay as they are). With vanilla's own blend radius above 0 the blocks next to a
     * chunk read its colours too, so the neighbours are refreshed with it. Main thread.
     */
    private static void redraw(Minecraft mc) {
        Set<Long> columns = new LinkedHashSet<>();
        int blend = mc.options.biomeBlendRadius().get();
        synchronized (DIRTY) {
            for (long key : DIRTY) {
                int cx = (int) (key >> 32), cz = (int) key;
                if (blend <= 0) {
                    columns.add(key);
                    continue;
                }
                for (int dz = -1; dz <= 1; dz++)
                    for (int dx = -1; dx <= 1; dx++) columns.add(key(cx + dx, cz + dz));
            }
            DIRTY.clear();
        }
        ClientLevel level = mc.level;
        if (level == null) return;
        for (long key : columns) {
            int cx = (int) (key >> 32), cz = (int) key;
            LevelChunk chunk = level.getChunkSource().getChunk(cx, cz, net.minecraft.world.level.chunk.status.ChunkStatus.FULL, false);
            if (chunk == null) continue;
            ClientTintCaches.invalidate(level, cx, cz);
            var sections = chunk.getSections();
            for (int i = 0; i < sections.length; i++) {
                if (sections[i] == null || sections[i].hasOnlyAir()) continue;
                mc.levelExtractor.setSectionDirty(cx, level.getSectionYFromSectionIndex(i), cz);
            }
        }
    }

    /** Fields and samples held, for the debug/perf readout. */
    public static String stats() {
        return RAW.size() + " chunks sampled, " + FIELDS.size() + " fields";
    }
}
