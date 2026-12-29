package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.infinitetensor.FloatTensor;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig;
import com.github.xandergos.terraindiffusionmc.weather.Seasons;
import com.github.xandergos.terraindiffusionmc.weather.WeatherModel;
import com.github.xandergos.terraindiffusionmc.world.AzonalBiomeToggles;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldRivers;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.function.Supplier;

/**
 * Multi-resolution data tiles for the explorer's big map. The page draws every layer itself from these raw tiles, so
 * one tile serves all layers, the mouse-over panel, contours and the biome search. Nothing here changes the world:
 * every call only reads the pipeline, and the results are cached (least recently used, bounded by bytes) and kept
 * on disk ({@link ExplorerTileStore}).
 *
 * <p>Native tiles: level L (0..{@link #MAX_LEVEL}) has 2^L native pixels per tile pixel; tile (ti, tj) covers native
 * rows ti*256*2^L .. (ti+1)*256*2^L (i = z) and the same columns (j = x).
 *
 * <p>Climate tiles: 64 x 64 coarse cells (one cell = 256 native pixels), the climate the terrain is made from.
 */
final class ExplorerTiles {

    private ExplorerTiles() {}

    /** Tile side in pixels, and the elevation border sent around it (so hill shading has no seams). */
    static final int T = 256, PAD = 8, S = T + 2 * PAD;
    /** Finest native level is 0; at most 2^MAX_LEVEL native pixels per tile pixel. */
    static final int MAX_LEVEL = 2;
    /** Coarse cells per side of a climate tile. */
    static final int C = 64;
    /** Climate tile channels (float32 each, C*C). */
    /**
     * Channels of a climate tile. {@code sat} and {@code ground}: the satellite and physical-map colours (0xRRGGBB
     * stored as a float, exact; -1 at sea) of the biomes the game's classifier gives the cell ({@link ExplorerVegetation}).
     */
    static final String[] CLIMATE_CHANNELS = {"elev", "temp", "tstd", "precip", "pcv", "amp", "windU", "windV", "sat", "ground"};

    private static final long CACHE_BYTES = 96L << 20;
    private static final LinkedHashMap<String, byte[]> CACHE = new LinkedHashMap<>(64, 0.75f, true);
    private static long cacheBytes;
    private static final Map<String, ExplorerWants.Making> PENDING = new ConcurrentHashMap<>();

    private static volatile long windSeed = Long.MIN_VALUE;
    private static volatile double[] windBase;

    private record SettingsKey(int world, String key) {
    }

    private static volatile SettingsKey settingsKey;

    /** What the tiles depend on besides their position: a different world gives different tiles, and so do other settings. */
    static String worldKey() {
        int world = WorldCaches.number();   // (the settings of a world are read when it is opened)
        SettingsKey s = settingsKey;
        if (s == null || s.world != world) settingsKey = s = new SettingsKey(world, Integer.toHexString(
                ExplorerTileStore.settings().hashCode() * 31 + Long.hashCode(LocalTerrainProvider.settings())));
        return landKey() + "-" + s.key;
    }

    /** The world by itself: whatever its settings are, places keep their names. */
    static String landKey() {
        return Long.toUnsignedString(LocalTerrainProvider.getSeed()) + "-" + LocalTerrainProvider.getContinentSize().id
                + "-" + WorldScaleManager.getCurrentScale() + "-" + (WorldRivers.enabled() ? 1 : 0) + "-"
                + Integer.toHexString(AzonalBiomeToggles.disabledSet().hashCode())
                // a planet and an endless world of one seed are different ground (other worlds keep their key)
                + (com.github.xandergos.terraindiffusionmc.world.WorldPlanet.active()
                        ? "-p" + com.github.xandergos.terraindiffusionmc.world.WorldPlanet.version() : "");
    }

    static boolean validLevel(int level) {
        return level >= 0 && level <= MAX_LEVEL;
    }

    /** Tile indices far outside any world are refused (the pipeline would still answer, but slowly and uselessly). */
    static boolean validIndex(int level, int ti, int tj) {
        long lim = (1L << 24) >> level;   // ~16.7 M native pixels either way: far beyond a 30 M-block border at scale 1
        return Math.abs((long) ti) * T <= lim && Math.abs((long) tj) * T <= lim;
    }

    static boolean validClimateIndex(int ti, int tj) {
        return Math.abs((long) ti) * C * 256 <= (1L << 24) && Math.abs((long) tj) * C * 256 <= (1L << 24);
    }

    // =========================================================================
    // Cache
    // =========================================================================

    /** Recent time to make one climate tile, ms (negative: none made yet); for export estimates. */
    static volatile double msClimate = -1;
    /** The same for a detail tile of each level, its biomes included. */
    private static final double[] MS_BASE = {-1, -1, -1}, MS_BIOMES = {-1, -1, -1};

    /** Recent time to make a detail tile of a level (ms): measured, or from another level's by its ground, or -1. */
    static double msDetail(int level) {
        synchronized (MS_BASE) {
            for (int d = 0; d <= MAX_LEVEL; d++)
                for (int l : new int[]{level + d, level - d})
                    if (l >= 0 && l <= MAX_LEVEL && MS_BASE[l] > 0)
                        return (MS_BASE[l] + Math.max(0, MS_BIOMES[l])) * Math.pow(4, level - l);
        }
        return -1;
    }

    private static void timed(String tile, double ms) {
        if (tile.startsWith("c:")) {
            msClimate = msClimate < 0 ? ms : 0.8 * msClimate + 0.2 * ms;
            return;
        }
        double[] of = tile.startsWith("b:") ? MS_BASE : MS_BIOMES;
        int l = tile.charAt(2) - '0';
        synchronized (MS_BASE) {
            of[l] = of[l] < 0 ? ms : 0.7 * of[l] + 0.3 * ms;
        }
    }

    /**
     * A tile (kind and position) of a world: from memory, from disk, or made now. {@link LocalTerrainProvider.Unwanted}
     * when the page that asked for it no longer waits ({@link ExplorerWants}) and nobody else does.
     */
    private static byte[] cached(String world, String tile, Supplier<byte[]> compute) throws Exception {
        String key = world + "|" + tile;
        ExplorerWants.Want want = ExplorerWants.current();
        ExplorerWants.Making mine;
        int opened = WorldCaches.number();
        while (true) {
            synchronized (CACHE) {
                byte[] hit = CACHE.get(key);
                if (hit != null) return hit;
            }
            mine = new ExplorerWants.Making(want);
            ExplorerWants.Making running = PENDING.putIfAbsent(key, mine);
            if (running == null) break;
            running.join(want);
            try {
                if (want != null) CompletableFuture.anyOf(running.result, want.dropped).get();
                if (want != null && want.gone() && !running.result.isDone()) throw new LocalTerrainProvider.Unwanted();
                return running.result.get();
            } catch (ExecutionException e) {
                // let go by the others just before this one asked: made anew
                if (e.getCause() instanceof LocalTerrainProvider.Unwanted u) {
                    if (want != null && want.gone()) throw u;
                    continue;
                }
                throw e.getCause() instanceof Exception ex ? ex : e;
            }
        }
        Throwable failed = null;
        byte[] data = null;
        try {
            data = ExplorerTileStore.get(world, tile);
            if (data == null) {
                long t0 = System.nanoTime();
                data = LocalTerrainProvider.forWish(mine.wish, compute::get);
                timed(tile, (System.nanoTime() - t0) / 1e6);
                if (opened == WorldCaches.number()) ExplorerTileStore.put(world, tile, data);   // (not when the world changed meanwhile)
            }
            if (opened == WorldCaches.number()) synchronized (CACHE) {
                byte[] was = CACHE.put(key, data);
                if (was != null) cacheBytes -= was.length;
                cacheBytes += data.length;
                Iterator<Map.Entry<String, byte[]>> it = CACHE.entrySet().iterator();
                while (cacheBytes > CACHE_BYTES && it.hasNext()) {
                    Map.Entry<String, byte[]> e = it.next();
                    if (e.getKey().equals(key)) continue;
                    cacheBytes -= e.getValue().length;
                    it.remove();
                }
            }
            return data;
        } catch (RuntimeException e) {
            failed = e;
            throw e.getCause() instanceof Exception ex ? ex : e;
        } catch (Error e) {
            failed = e;
            throw e;
        } finally {
            PENDING.remove(key, mine);   // before the others are told: who asks again finds it gone
            if (failed == null && data != null) mine.result.complete(data);
            else mine.result.completeExceptionally(failed != null ? failed : new IllegalStateException("not made"));
        }
    }

    /**
     * A base ("b"), biome ("m") or climate ("c", level 0) tile for the distant view: what is made already, else made now under a wish of the
     * caller's, and kept on disk like any other. It never goes into the memory cache, which is the map's. A base tile of the time
     * before the water's surface was kept is made anew.
     */
    static byte[] quietly(String kind, int level, int ti, int tj, LocalTerrainProvider.Wish wish) throws Exception {
        int opened = WorldCaches.number();
        String world = worldKey(), tile = tile(kind, level, ti, tj);
        byte[] data = made(kind, level, ti, tj);
        if (data != null) return data;
        data = LocalTerrainProvider.forWish(wish, () -> switch (kind) {
            case "b" -> computeBase(level, ti, tj);
            case "m" -> computeBiomes(level, ti, tj);
            default -> computeClimate(ti, tj);
        });
        if (WorldCaches.open(opened)) ExplorerTileStore.put(world, tile, data);
        return data;
    }

    /** What {@link #quietly} gives, where it is made already (in memory or on disk); null where it is not. */
    static byte[] made(String kind, int level, int ti, int tj) {
        String world = worldKey(), tile = tile(kind, level, ti, tj);
        synchronized (CACHE) {
            byte[] hit = CACHE.get(world + "|" + tile);
            if (hit != null && whole(kind, hit)) return hit;
        }
        byte[] data = ExplorerTileStore.get(world, tile);
        return data != null && whole(kind, data) ? data : null;
    }

    private static String tile(String kind, int level, int ti, int tj) {
        return kind.equals("c") ? "c:" + ti + ":" + tj : kind + ":" + level + ":" + ti + ":" + tj;
    }

    /**
     * Whether a kept tile has all it should: base tiles of the time before the water's surface was kept lack lakes. The map shows
     * them as they are, for to look at it is no reason to run the models again; only the distant view needs new ones.
     */
    private static boolean whole(String kind, byte[] data) {
        return !kind.equals("b") || data.length > SURFACE_AT;
    }

    /** Whether a base ("b"), biome ("m") or climate ("c") tile is made already (in memory or on disk). */
    static boolean isCached(String kind, int level, int ti, int tj) {
        String world = worldKey(), tile = tile(kind, level, ti, tj);
        synchronized (CACHE) {
            if (CACHE.containsKey(world + "|" + tile)) return true;
        }
        return ExplorerTileStore.has(world, tile);
    }

    static void clear() {
        synchronized (CACHE) {
            CACHE.clear();
            cacheBytes = 0;
        }
        ExplorerTileStore.close();
    }

    private static RuntimeException wrap(Exception e) {
        return e instanceof RuntimeException r ? r : new RuntimeException(e);
    }

    // =========================================================================
    // Native tiles
    // =========================================================================

    /**
     * Base tile, little-endian: float32 elevation (m, carved by rivers) S*S with a PAD-pixel border; int16 block Y T*T;
     * uint8 water T*T (0 dry, 1 river, 2 lake); int16 mean annual temperature (0.01 degC) T*T; int16 seasonal
     * half-range (0.01 K, warmest and coldest month = mean +- this) T*T; uint16 annual precipitation (mm) T*T.
     * Then, for the distant view, the same water in full: a bit per cell whether it has some ({@link java.util.BitSet} order), and for those cells alone, in their order, int16 height of the
     * surface (m) each, then uint8 how much of the cell is under water (255: all of it) each. Older tiles end without it.
     */
    static byte[] baseTile(int level, int ti, int tj) throws Exception {
        return cached(worldKey(), "b:" + level + ":" + ti + ":" + tj, () -> {
            try {
                return computeBase(level, ti, tj);
            } catch (Exception e) {
                throw wrap(e);
            }
        });
    }

    /** Biome tile: uint8 biome id per tile pixel (T*T), as the world classifies the native pixel at its centre. */
    static byte[] biomeTile(int level, int ti, int tj) throws Exception {
        return cached(worldKey(), "m:" + level + ":" + ti + ":" + tj, () -> {
            try {
                return computeBiomes(level, ti, tj);
            } catch (Exception e) {
                throw wrap(e);
            }
        });
    }

    /** Where in a base tile the water's surface begins; tiles made before that was kept end there. */
    static final int SURFACE_AT = S * S * 4 + T * T * (2 + 1 + 2 + 2 + 2);

    /**
     * The water of a tile's cells of s x s pixels each, from a window with {@link #PAD} cells around the tile.
     *
     * @param surface height of the water's surface (m) in each cell, {@link LocalTerrainProvider.NativeWater#NONE} where none
     * @param share   how much of the cell is under water (255: all of it)
     * @return how many cells have water
     */
    static int water(LocalTerrainProvider.NativeWater of, int s, short[] surface, byte[] share) {
        java.util.Arrays.fill(surface, LocalTerrainProvider.NativeWater.NONE);
        if (of.surface() == null) return 0;
        int wet = 0, pad = PAD * s, side = of.width();
        short[] tops = new short[s * s];
        for (int r = 0; r < T; r++) {
            for (int c = 0; c < T; c++) {
                int corner = (pad + r * s) * side + pad + c * s, sum = 0, most = 0, n = 0;
                for (int q = 0; q < s * s; q++) {
                    int under = of.share()[corner + q / s * side + q % s] & 255;
                    sum += under;
                    most = Math.max(most, under);
                }
                if (sum == 0) continue;
                // its surface: the middle one of the pixels with the most water, so a lake has one height in all its cells
                for (int q = 0; q < s * s; q++) {
                    int p = corner + q / s * side + q % s;
                    if ((of.share()[p] & 255) == most) tops[n++] = of.surface()[p];
                }
                java.util.Arrays.sort(tops, 0, n);
                surface[r * T + c] = tops[(n - 1) / 2];
                share[r * T + c] = (byte) Math.max(1, sum / (s * s));
                wet++;
            }
        }
        return wet;
    }

    private static byte[] computeBase(int level, int ti, int tj) throws Exception {
        int s = 1 << level, n = T * s;
        int i0 = ti * n, j0 = tj * n;
        int pad = PAD * s;
        int wi1 = i0 - pad, wj1 = j0 - pad, side = n + 2 * pad;
        LocalTerrainProvider.NativeWater water = LocalTerrainProvider.getPipelineWater(wi1, wj1, wi1 + side, wj1 + side);
        float[] elevN = water.elev();
        byte[] kindN = water.seen();

        // elevation of the padded tile: the mean of each s x s block
        float[] elev = new float[S * S];
        for (int r = 0; r < S; r++) {
            for (int c = 0; c < S; c++) {
                double sum = 0;
                for (int a = 0; a < s; a++) {
                    int row = (r * s + a) * side + c * s;
                    for (int b = 0; b < s; b++) sum += elevN[row + b];
                }
                elev[r * S + c] = (float) (sum / (s * s));
            }
        }
        // water: a river anywhere in the block shows (rivers stay visible zoomed out); a lake where half of it is lake
        byte[] kind = new byte[T * T];
        if (kindN != null) {
            for (int r = 0; r < T; r++) {
                for (int c = 0; c < T; c++) {
                    int river = 0, lake = 0;
                    for (int a = 0; a < s; a++) {
                        int row = (pad + r * s + a) * side + pad + c * s;
                        for (int b = 0; b < s; b++) {
                            byte k = kindN[row + b];
                            if (k == LocalTerrainProvider.NativeWater.RIVER) river++;
                            else if (k == LocalTerrainProvider.NativeWater.LAKE) lake++;
                        }
                    }
                    kind[r * T + c] = lake * 2 >= s * s ? LocalTerrainProvider.NativeWater.LAKE
                            : river > 0 ? LocalTerrainProvider.NativeWater.RIVER : lake > 0 ? LocalTerrainProvider.NativeWater.LAKE : 0;
                }
            }
        }

        // climate at the centre of each block: the coarse model's climate with the elevation term of this ground
        float[] base = LocalTerrainProvider.getPipelineClimateBase(i0, j0, i0 + n, j0 + n);
        int nn = n * n, half = s / 2;
        float seasonScale = Seasons.scale();
        short[] surface = new short[T * T];
        byte[] share = new byte[T * T];
        int wet = water(water, s, surface, share);
        ByteBuffer buf = ByteBuffer.allocate(SURFACE_AT + T * T / 8 + 3 * wet).order(ByteOrder.LITTLE_ENDIAN);
        for (float e : elev) buf.putFloat(e);
        for (int r = 0; r < T; r++) {
            for (int c = 0; c < T; c++) {
                float e = elev[(r + PAD) * S + c + PAD];
                buf.putShort((short) HeightConverter.convertToMinecraftHeight((short) Math.max(-32768, Math.min(32767, Math.round(e)))));
            }
        }
        buf.put(kind);
        short[] temp = new short[T * T], amp = new short[T * T];
        char[] precip = new char[T * T];
        for (int r = 0; r < T; r++) {
            for (int c = 0; c < T; c++) {
                int p = (r * s + half) * n + c * s + half;
                float e = elev[(r + PAD) * S + c + PAD];
                float t = base[p] + base[4 * nn + p] * Math.max(0f, e);
                float tStd = base[nn + p], pr = Math.max(0f, base[2 * nn + p]);
                float a = Math.min(30f, Seasons.climateAmplitude(tStd, t, pr, e) * seasonScale);
                temp[r * T + c] = (short) Math.max(-32768, Math.min(32767, Math.round(t * 100f)));
                amp[r * T + c] = (short) Math.max(0, Math.min(32767, Math.round(a * 100f)));
                precip[r * T + c] = (char) Math.max(0, Math.min(65535, Math.round(pr)));
            }
        }
        for (short v : temp) buf.putShort(v);
        for (short v : amp) buf.putShort(v);
        for (char v : precip) buf.putChar(v);
        byte[] has = new byte[T * T / 8];
        for (int p = 0; p < T * T; p++) if (share[p] != 0) has[p >> 3] |= 1 << (p & 7);
        buf.put(has);
        for (int p = 0; p < T * T; p++) if (share[p] != 0) buf.putShort(surface[p]);
        for (byte v : share) if (v != 0) buf.put(v);
        return buf.array();
    }

    private static byte[] computeBiomes(int level, int ti, int tj) throws Exception {
        int s = 1 << level, n = T * s;
        int i0 = ti * n, j0 = tj * n;
        LocalTerrainProvider.NativeBiomes nb = LocalTerrainProvider.getPipelineBiomes(i0, j0, i0 + n, j0 + n);
        short[] ids = nb.biomes();
        byte[] out = new byte[T * T];
        int half = s / 2;
        for (int r = 0; r < T; r++)
            for (int c = 0; c < T; c++)
                out[r * T + c] = (byte) ids[(r * s + half) * n + c * s + half];
        return out;
    }

    // =========================================================================
    // Climate tiles (coarse cells)
    // =========================================================================

    /** Climate tile: {@link #CLIMATE_CHANNELS} as float32 little-endian, each C*C, row-major (rows = z). */
    static byte[] climateTile(int ti, int tj) throws Exception {
        return cached(worldKey(), "c:" + ti + ":" + tj, () -> {
            try {
                return computeClimate(ti, tj);
            } catch (Exception e) {
                throw wrap(e);
            }
        });
    }

    private static byte[] computeClimate(int ti, int tj) throws Exception {
        int ci0 = ti * C - 2, cj0 = tj * C - 2, P = C + 4;
        FloatTensor slice = LocalTerrainProvider.getPipelineCoarse(ci0, cj0, ci0 + P, cj0 + P);
        int hw = P * P;
        float[][] ch = new float[6][hw];
        for (int i = 0; i < hw; i++) {
            float w = slice.data[6 * hw + i];
            for (int k = 0; k < 6; k++) {
                float raw = w > 1e-8f ? slice.data[k * hw + i] / w : 0f;
                ch[k][i] = k <= 1 ? (float) (Math.signum(raw) * raw * raw) : raw;
            }
        }
        // planet worlds: the model saw a temperature compressed towards 20 degC; put the planet's back, as the world's
        // own climate does (WorldPipeline.computeClimate), so these cells read what the biomes are classified from
        com.github.xandergos.terraindiffusionmc.pipeline.PlanetMap pm =
                LocalTerrainProvider.isPlanet() ? LocalTerrainProvider.planetMap() : null;
        if (pm != null) {
            for (int r = 0; r < P; r++)
                for (int c = 0; c < P; c++) {
                    float[] corr = pm.correction(ci0 + r, cj0 + c);
                    ch[2][r * P + c] += corr[0];
                    ch[3][r * P + c] += corr[1];
                }
        }
        float[] elev = ch[0], temp = ch[2], tStd = ch[3], precip = ch[4], pcv = ch[5];
        float seasonScale = Seasons.scale();
        double[] wind = prevailingWind();
        double cellM = 256.0 * WorldPipelineModelConfig.nativeResolution();

        ByteBuffer buf = ByteBuffer.allocate(CLIMATE_CHANNELS.length * C * C * 4).order(ByteOrder.LITTLE_ENDIAN);
        float[][] out = new float[CLIMATE_CHANNELS.length][C * C];
        for (int r = 0; r < C; r++) {
            for (int c = 0; c < C; c++) {
                int p = (r + 2) * P + c + 2, o = r * C + c;
                float e = elev[p];
                out[0][o] = e;
                out[1][o] = temp[p];
                out[2][o] = tStd[p];
                out[3][o] = Math.max(0f, precip[p]);
                out[4][o] = pcv[p];
                out[5][o] = Math.min(30f, Seasons.climateAmplitude(tStd[p], temp[p], Math.max(0f, precip[p]), e) * seasonScale);
                float[] uv = terrainWind(wind, elev, P, r + 2, c + 2, cellM);
                out[6][o] = uv[0];
                out[7][o] = uv[1];
            }
        }
        int[][] veg = ExplorerVegetation.cells(elev, temp, tStd, precip, pcv, P, 2, ci0 + 2, cj0 + 2, C);
        for (int o = 0; o < C * C; o++) {
            out[8][o] = veg[0][o];
            out[9][o] = veg[1][o];
        }
        for (float[] a : out) for (float v : a) buf.putFloat(v);
        return buf.array();
    }

    /**
     * The weather model's climatological surface wind ({@link WeatherModel#prevailingWind}) for this seed. The regional
     * weather has no geography of its own wind, so it blows the same way everywhere before the ground bends it.
     */
    static double[] prevailingWind() {
        long seed = LocalTerrainProvider.getSeed();
        double[] w = windBase;
        if (w != null && windSeed == seed) return w;
        w = new WeatherModel(seed).prevailingWind(20_000);
        windBase = w;
        windSeed = seed;
        return w;
    }

    /**
     * The prevailing wind over one coarse cell, bent by the ground: air turns along the slopes rather than up them
     * (most where the ground climbs steeply into the wind), slows over high rough land in the lee of ridges and blows
     * faster over the open sea and on exposed heights. An approximation for the map, after the same ideas as the
     * game's local wind; not the simulated weather of any day.
     */
    private static float[] terrainWind(double[] base, float[] elev, int P, int r, int c, double cellM) {
        double u = base[0], v = base[1];
        float e = elev[r * P + c];
        float ex = Math.max(0f, elev[r * P + c + 1]) - Math.max(0f, elev[r * P + c - 1]);
        float ez = Math.max(0f, elev[(r + 1) * P + c]) - Math.max(0f, elev[(r - 1) * P + c]);
        double gx = ex / (2 * cellM), gz = ez / (2 * cellM);
        double g = Math.hypot(gx, gz);
        if (g > 1e-6) {
            double nx = gx / g, nz = gz / g;
            double up = u * nx + v * nz;   // > 0: blowing uphill
            if (up > 0) {
                double k = 0.8 * Math.min(1.0, g / 0.03);
                u -= k * up * nx;
                v -= k * up * nz;
            }
        }
        // exposure: height above the surrounding ground (5 x 5 cells) speeds the wind; hollows shelter it
        double sum = 0;
        int cnt = 0;
        for (int a = -2; a <= 2; a++)
            for (int b = -2; b <= 2; b++) {
                sum += Math.max(0f, elev[(r + a) * P + c + b]);
                cnt++;
            }
        double rel = Math.max(0f, e) - sum / cnt;
        double f = e < 0 ? 1.3 : 1.0 + Math.max(-0.35, Math.min(0.5, rel / 1200.0));
        return new float[]{(float) (u * f), (float) (v * f)};
    }
}
