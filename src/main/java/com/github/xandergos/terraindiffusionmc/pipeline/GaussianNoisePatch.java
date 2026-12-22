package com.github.xandergos.terraindiffusionmc.pipeline;

import java.lang.ref.SoftReference;

/**
 * Deterministic tile-seeded Gaussian noise matching Python world_pipeline.gaussian_noise_patch.
 * Uses portable_rng (PCG64 + Marsaglia polar) and _tile_seed; same algorithm as Python.
 */
public final class GaussianNoisePatch {

    private static final int DEFAULT_TILE_H = 256;
    private static final int DEFAULT_TILE_W = 256;

    /**
     * The noise tiles last used, by seed. A window of the pipeline takes a quarter of up to four tiles, and every tile
     * serves seven to nine windows: drawn anew for each, the noise cost more than all the rest around a model run.
     * Held softly: when memory runs short they go first, and are drawn again.
     */
    private static final java.util.LinkedHashMap<TileKey, SoftReference<float[]>> TILES = new java.util.LinkedHashMap<>(64, 0.75f, true);
    /** Numbers kept in {@link #TILES}: 16 MB, two rows of decoder tiles of a wide window. */
    private static final int KEPT = 4 << 20;
    private static int kept;

    /** A tile is a function of its seed and length alone (a longer tile starts with the numbers of a shorter one). */
    private record TileKey(long seed, int length) {}

    private static float[] tile(long seed, int length) {
        TileKey key = new TileKey(seed, length);
        synchronized (TILES) {
            SoftReference<float[]> ref = TILES.get(key);
            float[] t = ref == null ? null : ref.get();
            if (t != null) return t;
        }
        float[] t = new float[length];
        PortableRng.fillStandardNormal(seed, t, 0, length);
        synchronized (TILES) {
            if (TILES.put(key, new SoftReference<>(t)) == null) kept += length;
            var it = TILES.keySet().iterator();
            while (kept > KEPT && TILES.size() > 1) {
                kept -= it.next().length;
                it.remove();
            }
        }
        return t;
    }

    /**
     * Returns a (channels, h, w) patch of standard-normal noise.
     *
     * @param baseSeed  world seed (64-bit, matches Python WorldPipeline.seed)
     * @param y0        top pixel row (can be negative)
     * @param x0        left pixel column (can be negative)
     * @param h         output height in pixels
     * @param w         output width in pixels
     * @param channels  number of channels
     * @param tileH     tile height for seeding
     * @param tileW     tile width for seeding
     * @return float array [channels][h][w] with Gaussian values
     */
    public static float[][][] generate(long baseSeed, int y0, int x0, int h, int w,
                                       int channels, int tileH, int tileW) {
        float[][][] out = new float[channels][h][w];

        int ty0 = Math.floorDiv(y0, tileH);
        int ty1 = Math.floorDiv(y0 + h - 1, tileH);
        int tx0 = Math.floorDiv(x0, tileW);
        int tx1 = Math.floorDiv(x0 + w - 1, tileW);

        for (int ty = ty0; ty <= ty1; ty++) {
            int tileY0 = ty * tileH;
            for (int tx = tx0; tx <= tx1; tx++) {
                int tileX0 = tx * tileW;

                int oy0 = Math.max(y0, tileY0);
                int oy1 = Math.min(y0 + h, tileY0 + tileH);
                int ox0 = Math.max(x0, tileX0);
                int ox1 = Math.min(x0 + w, tileX0 + tileW);

                float[] tileFlat = tile(PortableRng.tileSeed(baseSeed, ty, tx), channels * tileH * tileW);
                for (int c = 0; c < channels; c++) {
                    for (int py = oy0; py < oy1; py++) {
                        System.arraycopy(tileFlat, (c * tileH + py - tileY0) * tileW + ox0 - tileX0, out[c][py - y0], ox0 - x0, ox1 - ox0);
                    }
                }
            }
        }
        return out;
    }

    public static float[][][] generate(long baseSeed, int y0, int x0, int h, int w, int channels) {
        return generate(baseSeed, y0, x0, h, w, channels, DEFAULT_TILE_H, DEFAULT_TILE_W);
    }

    /** Generate with tile size matching the requested region (per-tile in pipeline). */
    public static float[][][] generateTileSeeded(long baseSeed, int y0, int x0, int h, int w, int channels) {
        return generate(baseSeed, y0, x0, h, w, channels, h, w);
    }
}
