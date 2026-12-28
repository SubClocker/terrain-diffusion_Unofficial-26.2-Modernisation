package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.worldgen.BedLevel;
import java.util.Map;

/**
 * How far the beds of layered rock are moved up at a place of the open world, so that strong beds meet its walls
 * ({@link BedLevel}). Asked for by the rock model alone, once for each column, in metres of the world. The ground it goes by is
 * what the terrain models give, before any landform pass: rivers, ice and slopes wear the rock by its hardness, so they come
 * after this and not before.
 */
public final class BedLevels {
    private BedLevels() {
    }

    private record Key(long stamp, int ci, int cj) {
    }

    /** The wide nodes of {@link BedLevel#wide}, by the cell they stand at the corner of. */
    private static final Map<Key, float[]> WIDE = WorldCaches.kept(new ByteStore<>(1L << 18, n -> 4L * n.length));

    /** Four thousand cells of the rivers: all of a player's view and far more, so that a chunk finds the cell its tile was made with. */
    private static final Map<Key, float[]> CELLS = WorldCaches.kept(new ByteStore<>(1L << 20, n -> 4L * n.length));
    /** The cell asked for last: one question follows another from the same place, and need not wait for the store. */
    private static volatile Last last;

    private record Last(long stamp, int ci, int column, float[] nodes) {
    }

    /** Cells worked out, and nanoseconds in that without the ground and with it (for probes). */
    static final long[] TIMES = new long[3];

    /** The shift (m) at world metres x, z; 0 before a world is open. {@code beds} is the rock as it lies without any shift. */
    public static float shift(double x, double z, BedLevel.Beds beds) {
        WorldPipeline p = LocalTerrainProvider.livePipeline();
        if (p == null) return 0f;
        double res = WorldPipelineModelConfig.nativeResolution(), r = z / res, c = x / res;
        int ci = (int) Math.floor(r / BedLevel.CELL), cj = (int) Math.floor(c / BedLevel.CELL);
        Last l = last;
        long stamp = LocalTerrainProvider.cacheStamp();
        if (l == null || l.stamp != stamp || l.ci != ci || l.column != cj) last = l = new Last(stamp, ci, cj, cell(p, ci, cj, res, beds));
        return BedLevel.between(l.nodes, r - ci * (double) BedLevel.CELL, c - cj * (double) BedLevel.CELL);
    }

    /** The nodes of cell (ci, cj); on a planet of the same one from both sides of the line where x begins anew. */
    private static float[] cell(WorldPipeline p, int ci, int column, double res, BedLevel.Beds beds) {
        int cj = WorldPlanet.active() ? WorldPlanet.wrap(column, WorldPlanet.PERIOD_PX / BedLevel.CELL) : column;
        int world = WorldCaches.number();
        Key key = new Key(LocalTerrainProvider.cacheStamp(), ci, cj);
        synchronized (CELLS) {
            float[] n = CELLS.get(key);
            if (n != null) return n;
        }
        float[] n = LocalTerrainProvider.withModels(() -> {
            long t0 = System.nanoTime();
            long[] ground = new long[1];
            BedLevel.Beds own = WorldPlanet.active() ? once(beds, WorldPlanet.PERIOD_PX * res) : beds;
            float[] o = BedLevel.cell((i0, j0, i1, j1) -> {
                long t = System.nanoTime();
                float[] g = p.computeElevRaw(i0, j0, i1, j1);
                ground[0] += System.nanoTime() - t;
                return g;
            }, own, (i, j) -> wide(p, i, j, res, own, world), ci, cj, res);
            long t = System.nanoTime() - t0;
            TIMES[0]++;
            TIMES[1] += t - ground[0];
            TIMES[2] += t;
            return o;
        });
        synchronized (CELLS) {
            if (WorldCaches.open(world)) CELLS.put(key, n);
        }
        return n;
    }

    /** The wide shift at the corner of cell (ci, cj), by what the terrain models know of the cells around. */
    private static float wide(WorldPipeline p, int ci, int column, double res, BedLevel.Beds beds, int world) {
        int cj = WorldPlanet.active() ? WorldPlanet.wrap(column, WorldPlanet.PERIOD_PX / BedLevel.CELL) : column;
        Key key = new Key(LocalTerrainProvider.cacheStamp(), ci, cj);
        synchronized (WIDE) {
            float[] n = WIDE.get(key);
            if (n != null) return n[0];
        }
        float[] n = {BedLevel.wide((ci0, cj0, ci1, cj1) -> heights(p.getCoarseSlice(ci0, cj0, ci1, cj1).data, (ci1 - ci0) * (cj1 - cj0)), beds,
                (i, j) -> wide(p, i, j, res, beds, world), ci, cj, res)};
        synchronized (WIDE) {
            if (WorldCaches.open(world)) WIDE.put(key, n);
        }
        return n[0];
    }

    /** The mean and the low height (m) of n cells of the coarse terrain: signed square roots of metres, times the weight in channel 6. */
    private static float[][] heights(float[] coarse, int n) {
        float[][] h = new float[2][n];
        for (int k = 0; k < n; k++) {
            float w = coarse[6 * n + k], e = w > 1e-6f ? coarse[k] / w : 0f, l = w > 1e-6f ? coarse[n + k] / w : 0f;
            h[0][k] = Math.signum(e) * e * e;
            h[1][k] = Math.min(h[0][k], Math.signum(l) * l * l);
        }
        return h;
    }

    /** The rock of a planet, asked at the one x of a place that is its own. */
    private static BedLevel.Beds once(BedLevel.Beds beds, double period) {
        return new BedLevel.Beds() {
            @Override
            public void strength(double x, double z, double regional, double low, float[] out) {
                beds.strength(WorldPlanet.wrap(x, period), z, regional, low, out);
            }

            @Override
            public double level(double x, double z) {
                return beds.level(WorldPlanet.wrap(x, period), z);
            }
        };
    }
}
