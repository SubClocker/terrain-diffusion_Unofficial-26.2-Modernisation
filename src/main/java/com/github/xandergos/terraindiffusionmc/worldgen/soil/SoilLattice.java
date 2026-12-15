package com.github.xandergos.terraindiffusionmc.worldgen.soil;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;

/**
 * The slowly varying soil inputs (topographic position, smoothed slope, height above water, distance
 * to water, the zonal regolith thickness blended over the biomes around and volcanic intensity),
 * computed on a 4-block lattice fixed to world coordinates and interpolated bilinearly between its
 * nodes. The lattice is the same for every chunk, so the result has no seams; it costs a sixteenth of
 * a per-column computation.
 */
final class SoilLattice {
    static final int STEP = 4;
    static final float NONE = 999f;

    /** Interpolated inputs at one column. */
    static final class Values {
        /** Topographic position: height minus the mean height around (rings of 45 and 120 m), metres. */
        float tpi;
        /** Slope over 16 blocks, rise over run. */
        float s16;
        /** Height above the lowest river or lake water within 48 blocks, blocks ({@link #NONE} if none). */
        float hand = NONE;
        /** Distance to that water, blocks. */
        float dist = NONE;
        /** Zonal regolith thickness blended over the biomes within 16 blocks, metres. */
        float zone;
        float volcanic;
    }

    private static final int F = 6;   // fields per node

    private static final class Cache {
        int cx = Integer.MIN_VALUE, cz;
        long stamp;
        double res;
        final float[] nodes = new float[5 * 5 * F];
    }

    private static final ThreadLocal<Cache> CACHE = ThreadLocal.withInitial(Cache::new);

    private SoilLattice() {
    }

    static Values values(int x, int z) {
        int cx = x >> 4, cz = z >> 4;
        long st = LocalTerrainProvider.cacheStamp();
        double res = SoilInputs.metresPerBlock();
        Cache c = CACHE.get();
        if (c.cx != cx || c.cz != cz || c.stamp != st || c.res != res) {
            for (int j = 0; j < 5; j++)
                for (int i = 0; i < 5; i++)
                    node((cx << 4) + i * STEP, (cz << 4) + j * STEP, res, c.nodes, (j * 5 + i) * F);
            c.cx = cx;
            c.cz = cz;
            c.stamp = st;
            c.res = res;
        }
        int lx = x - (cx << 4), lz = z - (cz << 4);
        int i = lx / STEP, j = lz / STEP;
        float tx = (lx - i * STEP) / (float) STEP, tz = (lz - j * STEP) / (float) STEP;
        float[] n = c.nodes;
        int a = (j * 5 + i) * F, b = a + F, d = a + 5 * F, e = d + F;
        Values v = new Values();
        v.tpi = lerp(n, a, b, d, e, 0, tx, tz);
        v.s16 = lerp(n, a, b, d, e, 1, tx, tz);
        v.hand = lerp(n, a, b, d, e, 2, tx, tz);
        v.dist = lerp(n, a, b, d, e, 3, tx, tz);
        v.zone = lerp(n, a, b, d, e, 4, tx, tz);
        v.volcanic = lerp(n, a, b, d, e, 5, tx, tz);
        return v;
    }

    private static float lerp(float[] n, int a, int b, int d, int e, int f, float tx, float tz) {
        float top = n[a + f] + (n[b + f] - n[a + f]) * tx;
        float bot = n[d + f] + (n[e + f] - n[d + f]) * tx;
        return top + (bot - top) * tz;
    }

    private static final float[] DX = new float[8], DZ = new float[8];

    static {
        for (int k = 0; k < 8; k++) {
            DX[k] = (float) Math.cos(k * Math.PI / 4);
            DZ[k] = (float) Math.sin(k * Math.PI / 4);
        }
    }

    private static void node(int x, int z, double res, float[] out, int o) {
        int h0 = SoilInputs.height(x, z);
        if (h0 == Integer.MIN_VALUE) {
            out[o] = 0f;
            out[o + 1] = 0f;
            out[o + 2] = NONE;
            out[o + 3] = NONE;
            out[o + 4] = 1f;
            out[o + 5] = 0f;
            return;
        }
        // topographic position on rings of fixed size in metres
        int r1 = Math.max(2, (int) Math.round(45.0 / res)), r2 = Math.max(3, (int) Math.round(120.0 / res));
        float m1 = 0f, m2 = 0f;
        for (int k = 0; k < 8; k++) {
            m1 += SoilInputs.height(x + Math.round(DX[k] * r1), z + Math.round(DZ[k] * r1));
            m2 += SoilInputs.height(x + Math.round(DX[k] * r2), z + Math.round(DZ[k] * r2));
        }
        out[o] = (float) ((h0 - 0.5f * (m1 + m2) / 8f) * res);
        float gx = (SoilInputs.height(x + 8, z) - SoilInputs.height(x - 8, z)) / 16f;
        float gz = (SoilInputs.height(x, z + 8) - SoilInputs.height(x, z - 8)) / 16f;
        out[o + 1] = (float) Math.sqrt(gx * gx + gz * gz);
        // height above the nearest river or lake water
        float hand = NONE, dist = NONE;
        if (SoilInputs.tileHasWater(x - 48, z - 48) || SoilInputs.tileHasWater(x + 48, z - 48)
                || SoilInputs.tileHasWater(x - 48, z + 48) || SoilInputs.tileHasWater(x + 48, z + 48)) {
            int low = Integer.MAX_VALUE;
            for (int dz = -48; dz <= 48; dz += 8) {
                for (int dx = -48; dx <= 48; dx += 8) {
                    int d2 = dx * dx + dz * dz;
                    if (d2 > 48 * 48) continue;
                    int w = SoilInputs.water(x + dx, z + dz);
                    if (w == Integer.MIN_VALUE) continue;
                    low = Math.min(low, w);
                    dist = Math.min(dist, (float) Math.sqrt(d2));
                }
            }
            if (low != Integer.MAX_VALUE) hand = Math.max(0f, h0 - low);
        }
        out[o + 2] = hand;
        out[o + 3] = dist;
        // zonal regolith blended over the biomes around (no step at biome borders)
        float zone = 0f;
        int[][] pts = {{0, 0}, {16, 0}, {-16, 0}, {0, 16}, {0, -16}};
        for (int[] p : pts) {
            SoilCatalogue.Entry e = SoilCatalogue.of(SoilInputs.biome(x + p[0], z + p[1]));
            zone += e == null || e.order() == SoilOrder.NONE ? 1f : e.zoneMetres();
        }
        out[o + 4] = zone / pts.length;
        out[o + 5] = BiomeClassifier.volcanicIntensity(x * res, z * res);
    }
}
