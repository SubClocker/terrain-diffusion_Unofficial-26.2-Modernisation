package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.erosion.ErosionParams;
import com.github.xandergos.terraindiffusionmc.erosion.LandscapeEvolution;
import com.github.xandergos.terraindiffusionmc.world.WorldErosion;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The Landlab-style erosion cycle of {@link LandscapeEvolution} on the model's 30 m ground, as a
 * pure function of position: the delta is computed per {@value #B} px block from the raw ground of
 * the block and a {@value #MG} px margin, so neighbouring blocks, tiles, river cells and the
 * explorer all see the same ground. The margin is the routing halo: drainage area is truncated at
 * the window edge (an open boundary, as in {@code HydroNetwork}), and only the central block is
 * used, so the truncation stays out at the margin.
 *
 * <p>The cycle runs before the glacial pass ({@link GlacialSculpt}), which overprints it; both
 * read the raw ground of their windows, so neither recurses into the other. Lakes and small
 * streams are kept, no dry channel is left below sea level, no step cuts or fills more than the
 * maximum unit, fresh rock erodes {@link ErosionParams#freshRockFactor} times faster, and
 * deposition builds alluvial fans and flat valley floors.
 *
 * <p>Off by default ({@link WorldErosion#CLASSIC}); when on, a block costs a few seconds of
 * routing on the inference thread and is then cached.
 */
final class ErosionSculpt {
    static final int B = 256, MG = 128, N = B + 2 * MG;

    private record Key(long seed, int continents, int version, int bi, int bj) {
    }

    private static final float[] NONE = new float[0];
    private static final int CACHE_BLOCKS = 12;
    private static final Map<Key, float[]> CACHE = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Key, float[]> e) {
            return size() > CACHE_BLOCKS;
        }
    };

    private ErosionSculpt() {
    }

    /** Adds the erosion delta to {@code flat}, the raw elevation of native rows i1..i2, columns j1..j2. */
    static float[] apply(WorldPipeline p, int i1, int j1, int i2, int j2, float[] flat) {
        int W = j2 - j1;
        for (int bi = Math.floorDiv(i1, B); bi <= Math.floorDiv(i2 - 1, B); bi++)
            for (int bj = Math.floorDiv(j1, B); bj <= Math.floorDiv(j2 - 1, B); bj++) {
                float[] d = block(p, bi, bj);
                if (d == NONE) continue;
                int r0 = Math.max(i1, bi * B), r1 = Math.min(i2, bi * B + B);
                int c0 = Math.max(j1, bj * B), c1 = Math.min(j2, bj * B + B);
                for (int r = r0; r < r1; r++) {
                    int src = (r - bi * B) * B - bj * B, dst = (r - i1) * W - j1;
                    for (int c = c0; c < c1; c++) flat[dst + c] += d[src + c];
                }
            }
        return flat;
    }

    private static float[] block(WorldPipeline p, int bi, int bj) {
        Key k = new Key(p.glacialSeed(), p.glacialContinents(), WorldErosion.version(), bi, bj);
        synchronized (CACHE) {
            float[] d = CACHE.get(k);
            if (d != null) return d;
        }
        float[] d = compute(p, bi, bj);
        synchronized (CACHE) {
            CACHE.put(k, d);
        }
        return d;
    }

    // ------------------------------------------------------------------------------------------

    /** The whole block delta (B*B), or NONE when the block is untouched (all sea). */
    static float[] compute(WorldPipeline p, int bi, int bj) {
        final int n = N;
        int wi0 = bi * B - MG, wj0 = bj * B - MG;
        float[] z = p.computeElevRaw(wi0, wj0, wi0 + n, wj0 + n);
        boolean anyLand = false;
        for (float v : z) {
            if (v > 0f) { anyLand = true; break; }
        }
        if (!anyLand) return NONE;   // open sea: nothing to erode
        ErosionParams params = new ErosionParams();
        params.iterations = com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig.erosionIterations();
        // Tadpole's default threshold law: erosion fades out smoothly below the threshold (Shobe
        // et al. 2017) instead of switching off at a hard drainage-area cutoff
        params.thresholdSmooth = true;
        params.criticalErosionRate = 0.2;
        // climate grounding: effective runoff from the climate maps with the same Budyko water
        // balance the river router uses (plane 0 = temperature degC, plane 2 = precipitation mm/yr)
        float[] climate = p.computeClimate(wi0, wj0, wi0 + n, wj0 + n, z, n, n);
        double[] runoff = new double[n * n];
        for (int i = 0; i < runoff.length; i++) {
            runoff[i] = com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork.runoff(
                    climate[i], climate[2 * n * n + i]) / 1000.0;   // mm/yr -> m/yr
        }
        params.runoff = runoff;
        // SPACE sediment model: sediment cover, entrainment and settling deposition on top of the
        // stream power incision (Shobe et al. 2017; Yuan et al. 2019)
        LandscapeEvolution.Result res = com.github.xandergos.terraindiffusionmc.erosion.SpaceEvolution.apply(z, n, n,
                com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig.nativeResolution(), params);
        // BRIE-style coastal barrier dynamics: overwash rollover and tidal inlet breaching
        if (com.github.xandergos.terraindiffusionmc.world.WorldFluvial.barriersOn()) {
            double cellSize = com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig.nativeResolution();
            com.github.xandergos.terraindiffusionmc.erosion.CoastalBarriers barriers =
                    new com.github.xandergos.terraindiffusionmc.erosion.CoastalBarriers();
            barriers.apply(res.elevation, n, n, cellSize);
        }
        float[] d = new float[B * B];
        for (int r = 0; r < B; r++) {
            int src = (r + MG) * n + MG, dst = r * B;
            for (int c = 0; c < B; c++) d[dst + c] = res.elevation[src + c] - z[src + c];
        }
        return d;
    }
}
