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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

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
 * a section is rebuilt only if its colours changed visibly (by more than one step of 255).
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
    private static volatile int epoch;

    private static final Object QUEUE_LOCK = new Object();
    private static final LinkedHashSet<Long> QUEUE = new LinkedHashSet<>();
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
        epoch++;
        version++;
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
        version++;
    }

    // ------------------------------------------------------------------ chunk events (main thread)

    public static void onChunkLoad(ClientLevel level, LevelChunk chunk) {
        sampleChunk(level, chunk);
        invalidateAround(chunk.getPos().x(), chunk.getPos().z());
    }

    public static void onChunkUnload(LevelChunk chunk) {
        long key = key(chunk.getPos().x(), chunk.getPos().z());
        RAW.remove(key);
        if (FIELDS.remove(key) != null) version++;
    }

    private static void sampleChunk(ClientLevel level, LevelChunk chunk) {
        if (origGrass == null) return;
        int cx = chunk.getPos().x(), cz = chunk.getPos().z();
        int qy = QuartPos.fromBlock(Math.max(level.getMinY(), Math.min(level.getMaxY(), level.getSeaLevel())));
        int[] raw = new int[16 * RAW_PER_QUART];
        boolean any = false;
        for (int qz = 0; qz < 4; qz++) {
            for (int qx = 0; qx < 4; qx++) {
                Holder<Biome> h = chunk.getNoiseBiome((cx << 2) + qx, qy, (cz << 2) + qz);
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
                raw[s + 1] = origFoliage.getColor(b, x, z) & 0xFFFFFF;
                raw[s + 2] = origDry.getColor(b, x, z) & 0xFFFFFF;
                raw[s + 3] = origWater.getColor(b, x, z) & 0xFFFFFF;
            }
        }
        long key = key(cx, cz);
        if (any) RAW.put(key, raw);
        else RAW.remove(key);
    }

    /** Queues the fields that read this chunk for a refresh (worker thread). */
    private static void invalidateAround(int cx, int cz) {
        if (!active()) return;
        int R = reachChunks();
        synchronized (QUEUE_LOCK) {
            for (int dz = -R; dz <= R; dz++)
                for (int dx = -R; dx <= R; dx++) {
                    long k = key(cx + dx, cz + dz);
                    if (FIELDS.containsKey(k)) QUEUE.add(k);
                }
            QUEUE_LOCK.notifyAll();
        }
        ensureWorker();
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
        int e = epoch;
        if (f != null && f.epoch == e) return f;
        float[] grid = compute(cx, cz);
        if (grid == null) return null;
        Field made = new Field(TintBlur.quantise(grid), e);
        Field prev = FIELDS.putIfAbsent(key, made);
        if (prev != null && prev.epoch == e) return prev;
        if (prev != null) FIELDS.put(key, made);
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
        int ver = version;
        if (whole && memo.keys[slot] == mk && memo.ver[slot] == ver) return memo.vals[slot];
        int c = sampleField(channel, x, z, bx, bz);
        if (whole && c >= 0) {   // "no field yet" is not remembered: the chunk may arrive any moment
            memo.keys[slot] = mk;
            memo.ver[slot] = ver;
            memo.vals[slot] = c;
        }
        return c;
    }

    /** Per-thread memo of recent colours, valid while {@link #version} is unchanged. */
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
    private static volatile int version;

    private static int sampleField(int channel, double x, double z, int bx, int bz) {
        int cx = bx >> 4, cz = bz >> 4;
        long key = key(cx, cz);
        long[] lk = LAST_KEY.get();
        Field[] lf = LAST_FIELD.get();
        Field f = lf[0];
        if (lk[0] != key || f == null || f.epoch != epoch || FIELDS.get(key) != f) {
            f = field(cx, cz);
            if (f == null) return -1;
            lk[0] = key;
            lf[0] = f;
        }
        float lx = (float) (x - (cx << 4)), lz = (float) (z - (cz << 4));
        return TintBlur.colour(f.grid, channel, lx, lz, ClientSettings.blendLinear(), () -> {
            Biome sb = swampBiome;
            return sb != null ? origGrass.getColor(sb, x, z) : -1;
        });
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

    /** Refreshes queued fields in batches; rebuilds the sections of the chunks whose colours changed visibly. */
    private static void workLoop() {
        List<Long> batch = new ArrayList<>();
        while (true) {
            try {
                synchronized (QUEUE_LOCK) {
                    while (QUEUE.isEmpty()) QUEUE_LOCK.wait();
                }
                Thread.sleep(150);   // let a burst of chunk loads settle before refreshing
                synchronized (QUEUE_LOCK) {
                    batch.addAll(QUEUE);
                    QUEUE.clear();
                }
                List<Long> changed = new ArrayList<>();
                int e = epoch;
                for (long key : batch) {
                    Field old = FIELDS.get(key);
                    if (old == null) continue;   // never asked for: made on demand later
                    int cx = (int) (key >> 32), cz = (int) key;
                    float[] grid = compute(cx, cz);
                    if (grid == null) {
                        FIELDS.remove(key);
                        version++;
                        continue;
                    }
                    char[] q = TintBlur.quantise(grid);
                    if (old.epoch == e && !visiblyDifferent(old.grid, q)) continue;
                    FIELDS.put(key, new Field(q, e));
                    version++;
                    changed.add(key);
                }
                batch.clear();
                if (!changed.isEmpty()) {
                    Minecraft mc = Minecraft.getInstance();
                    mc.execute(() -> redraw(mc, changed));
                }
            } catch (InterruptedException ie) {
                return;
            } catch (Throwable t) {
                LOG.warn("Terrain Diffusion: biome colour blend worker", t);
            }
        }
    }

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

    private static void redraw(Minecraft mc, List<Long> chunks) {
        ClientLevel level = mc.level;
        if (level == null) return;
        int y0 = level.getMinSectionY(), y1 = level.getMaxSectionY();
        for (long key : chunks) {
            int cx = (int) (key >> 32), cz = (int) key;
            ClientTintCaches.invalidate(level, cx, cz);
            for (int sy = y0; sy <= y1; sy++) mc.levelExtractor.setSectionDirty(cx, sy, cz);
        }
    }

    /** Fields and samples held, for the debug/perf readout. */
    public static String stats() {
        return RAW.size() + " chunks sampled, " + FIELDS.size() + " fields";
    }
}
