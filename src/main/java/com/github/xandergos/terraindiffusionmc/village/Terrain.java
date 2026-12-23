package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The finished ground under a plan or a road: heights, water and biomes of a block rectangle, taken from the same terrain
 * tiles the chunk generator makes the ground from. {@link #g} is the walking level (first block above the ground, under
 * water the bed); {@link #wy} the first block of air above the water ({@link #DRY} where there is none).
 */
final class Terrain {
    static final short DRY = Short.MIN_VALUE;

    /** Where tiles come from; replaceable, so that tools can lay roads and villages over made-up ground. */
    interface Source {
        Terrain tile(int tx, int tz, int size);
    }

    static final Source WORLD = Terrain::fromWorld;
    static volatile Source source = WORLD;
    private static final ConcurrentHashMap<Long, Terrain> TILES = WorldCaches.kept(new ConcurrentHashMap<>());
    private static final int MAX_TILES = 16;

    final int x0, z0, w, h;
    final short[] g, wy, biome;
    /** Sea or a lake below sea level without a river's surface: never bridged. */
    final boolean[] sea;
    /** Bog and swamp (by biome), filled in by who needs it; null elsewhere. */
    boolean[] marsh;

    Terrain(int x0, int z0, int w, int h) {
        this.x0 = x0;
        this.z0 = z0;
        this.w = w;
        this.h = h;
        int n = w * h;
        g = new short[n];
        wy = new short[n];
        biome = new short[n];
        sea = new boolean[n];
        java.util.Arrays.fill(wy, DRY);
    }

    static void clear() {
        TILES.clear();
        Country.clear();
        Border.clear();
    }

    static int size() {
        return TerrainDiffusionConfig.tileSize();
    }

    /** The first free block over the ground of a column, as the terrain was made; {@code Integer.MIN_VALUE} where that is not at hand: nothing is made for the asking. */
    static int over(int x, int z) {
        int n = size(), tx = Math.floorDiv(x, n) * n, tz = Math.floorDiv(z, n) * n;
        Terrain t = TILES.get(((long) tx << 32) ^ (tz & 0xffffffffL));
        if (t != null) return t.g[t.i(x, z)];
        if (source != WORLD) return Integer.MIN_VALUE;
        LocalTerrainProvider.HeightmapData d = LocalTerrainProvider.peekTile(x, z);
        return d == null ? Integer.MIN_VALUE : HeightConverter.convertToMinecraftHeight(d.heightmap[Math.min(d.height - 1, z - tz)][Math.min(d.width - 1, x - tx)]);
    }

    /** The terrain tile whose north-west column is (tx, tz). */
    static Terrain tile(int tx, int tz) {
        long k = ((long) tx << 32) ^ (tz & 0xffffffffL);
        Terrain t = TILES.get(k);
        if (t != null) return t;
        Home h = Home.now();
        try {
            t = source.tile(tx, tz, size());
        } catch (RuntimeException e) {   // (as when the world is being closed)
            SettlementIndex.miss();
            throw e;
        }
        if (TILES.size() >= MAX_TILES) TILES.clear();
        return h.put(TILES, k, t);
    }

    /** First block of air above the water in a column, {@link #DRY} without any. */
    static int water(int x, int z) {
        int n = size();
        Terrain t = tile(Math.floorDiv(x, n) * n, Math.floorDiv(z, n) * n);
        return t.wy[t.i(x, z)];
    }

    /** The ground of any block rectangle, put together from its tiles. */
    static Terrain box(int x0, int z0, int w, int h) {
        return box(null, x0, z0, w, h);
    }

    /** The same from other ground than the generator's: {@code from} null means the generator's. */
    static Terrain box(Source ground, int x0, int z0, int w, int h) {
        Terrain b = new Terrain(x0, z0, w, h);
        int T = size();
        for (int tz = Math.floorDiv(z0, T) * T; tz < z0 + h; tz += T)
            for (int tx = Math.floorDiv(x0, T) * T; tx < x0 + w; tx += T) {
                Terrain t = ground == null ? tile(tx, tz) : ground.tile(tx, tz, T);
                int ax = Math.max(x0, tx), bx = Math.min(x0 + w, tx + T);
                for (int z = Math.max(z0, tz); z < Math.min(z0 + h, tz + T); z++) {
                    int from = t.i(ax, z), to = b.i(ax, z), n = bx - ax;
                    System.arraycopy(t.g, from, b.g, to, n);
                    System.arraycopy(t.wy, from, b.wy, to, n);
                    System.arraycopy(t.biome, from, b.biome, to, n);
                    System.arraycopy(t.sea, from, b.sea, to, n);
                }
            }
        return b;
    }

    private static Terrain fromWorld(int tx, int tz, int T) {
        LocalTerrainProvider.HeightmapData d = LocalTerrainProvider.getInstance().fetchHeightmap(tz, tx, tz + T, tx + T);
        Terrain t = new Terrain(tx, tz, T, T);
        int seaY = HeightConverter.seaLevel();
        for (int lz = 0; lz < T; lz++)
            for (int lx = 0; lx < T; lx++) {
                int ax = Math.min(d.width - 1, lx), az = Math.min(d.height - 1, lz), i = lz * T + lx;
                int y = HeightConverter.convertToMinecraftHeight(d.heightmap[az][ax]);
                t.g[i] = (short) y;
                t.biome[i] = d.biomeIds[az][ax];
                short wv = d.water != null ? d.water[az][ax] : LocalTerrainProvider.HeightmapData.NO_WATER;
                if (wv != LocalTerrainProvider.HeightmapData.NO_WATER) {
                    int wl = HeightConverter.convertToMinecraftHeight(wv);
                    if (wl > y) t.wy[i] = (short) wl;
                } else if (y < seaY) {
                    t.wy[i] = (short) seaY;
                    t.sea[i] = true;
                }
            }
        return t;
    }

    // ------------------------------------------------------------------------------------------------- access

    boolean in(int x, int z) {
        return x >= x0 && z >= z0 && x < x0 + w && z < z0 + h;
    }

    int i(int x, int z) {
        return (z - z0) * w + (x - x0);
    }

    /** Index of the nearest column inside. */
    int near(int x, int z) {
        return i(Math.max(x0, Math.min(x0 + w - 1, x)), Math.max(z0, Math.min(z0 + h - 1, z)));
    }

    int ground(int x, int z) {
        return g[near(x, z)];
    }

    boolean wet(int x, int z) {
        return wy[near(x, z)] != DRY;
    }

    private short[] dw, dfresh, dsea;

    /** Distance to the nearest water, in half blocks (chamfer, 2 straight and 3 across), saturating. */
    short[] waterDistance() {
        if (dw == null) dw = chamfer(true, true);
        return dw;
    }

    /** The same to fresh water (rivers and lakes). */
    short[] freshDistance() {
        if (dfresh == null) dfresh = chamfer(true, false);
        return dfresh;
    }

    /** The same to the sea. */
    short[] seaDistance() {
        if (dsea == null) dsea = chamfer(false, true);
        return dsea;
    }

    private short[] fresh;

    /** Per column the first block of air above the river or lake nearest to it, {@link #DRY} where there is none on this ground. */
    short[] freshLevel() {
        if (fresh != null) return fresh;
        short[] d = freshDistance(), v = new short[w * h];
        // the nearest water of a column is that of a neighbour one step closer
        for (int i = 0; i < v.length; i++) v[i] = d[i] == 0 ? wy[i] : DRY;
        for (int turn = 0; turn < 2; turn++)
            for (int k = 0; k < v.length; k++) {
                int i = turn == 0 ? k : v.length - 1 - k;
                if (d[i] == 0) continue;
                int x = i % w, z = i / w;
                for (int e = 0; e < 9; e++) {
                    int a = x + e % 3 - 1, b = z + e / 3 - 1, j = b * w + a;
                    if (e == 4 || a < 0 || b < 0 || a >= w || b >= h || v[j] == DRY || d[j] + (e % 2 == 0 ? 3 : 2) != d[i]) continue;
                    v[i] = v[j];
                    break;
                }
            }
        return fresh = v;
    }

    private short[] chamfer(boolean fresh, boolean salt) {
        short[] d = new short[w * h];
        for (int i = 0; i < d.length; i++) d[i] = wy[i] != DRY && (sea[i] ? salt : fresh) ? 0 : (short) 16000;
        for (int z = 0; z < h; z++)
            for (int x = 0; x < w; x++) {
                int i = z * w + x, v = d[i];
                if (x > 0) v = Math.min(v, d[i - 1] + 2);
                if (z > 0) {
                    v = Math.min(v, d[i - w] + 2);
                    if (x > 0) v = Math.min(v, d[i - w - 1] + 3);
                    if (x < w - 1) v = Math.min(v, d[i - w + 1] + 3);
                }
                d[i] = (short) v;
            }
        for (int z = h - 1; z >= 0; z--)
            for (int x = w - 1; x >= 0; x--) {
                int i = z * w + x, v = d[i];
                if (x < w - 1) v = Math.min(v, d[i + 1] + 2);
                if (z < h - 1) {
                    v = Math.min(v, d[i + w] + 2);
                    if (x < w - 1) v = Math.min(v, d[i + w + 1] + 3);
                    if (x > 0) v = Math.min(v, d[i + w - 1] + 3);
                }
                d[i] = (short) v;
            }
        return d;
    }

    /** Mean ground within r columns (a square); banks only where the middle is dry. */
    double mean(double x, double z, int r) {
        int xi = (int) Math.floor(x), zi = (int) Math.floor(z), n = 0;
        double s = 0;
        for (int dz = -r; dz <= r; dz++)
            for (int dx = -r; dx <= r; dx++) {
                int i = near(xi + dx, zi + dz);
                if (wy[i] != DRY) continue;
                s += g[i];
                n++;
            }
        return n == 0 ? g[near(xi, zi)] : s / n;
    }
}
