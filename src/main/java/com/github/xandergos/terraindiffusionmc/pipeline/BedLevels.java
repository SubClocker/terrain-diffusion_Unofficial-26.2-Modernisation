package com.github.xandergos.terraindiffusionmc.pipeline;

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

    /** Four thousand cells of the rivers: all of a player's view and far more, so that a chunk finds the cell its tile was made with. */
    private static final Map<Key, float[]> CELLS = WorldCaches.kept(new ByteStore<>(1L << 20, n -> 4L * n.length));
    /** Cells worked out, and nanoseconds in that without the ground and with it (for probes). */
    static final long[] TIMES = new long[3];

    /** The shift (m) at world metres x, z; 0 before a world is open. {@code beds} is the rock as it lies without any shift. */
    public static float shift(double x, double z, BedLevel.Beds beds) {
        WorldPipeline p = LocalTerrainProvider.livePipeline();
        if (p == null) return 0f;
        double res = WorldPipelineModelConfig.nativeResolution(), r = z / res, c = x / res;
        int ci = (int) Math.floor(r / BedLevel.CELL), cj = (int) Math.floor(c / BedLevel.CELL);
        return BedLevel.between(cell(p, ci, cj, res, beds), r - ci * (double) BedLevel.CELL, c - cj * (double) BedLevel.CELL);
    }

    private static float[] cell(WorldPipeline p, int ci, int cj, double res, BedLevel.Beds beds) {
        int world = WorldCaches.number();
        Key key = new Key(LocalTerrainProvider.cacheStamp(), ci, cj);
        synchronized (CELLS) {
            float[] n = CELLS.get(key);
            if (n != null) return n;
        }
        float[] n = LocalTerrainProvider.withModels(() -> {
            long t0 = System.nanoTime();
            long[] ground = new long[1];
            float[] o = BedLevel.cell((i0, j0, i1, j1) -> {
                long t = System.nanoTime();
                float[] g = p.computeElevRaw(i0, j0, i1, j1);
                ground[0] += System.nanoTime() - t;
                return g;
            }, beds, ci, cj, res);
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
}
