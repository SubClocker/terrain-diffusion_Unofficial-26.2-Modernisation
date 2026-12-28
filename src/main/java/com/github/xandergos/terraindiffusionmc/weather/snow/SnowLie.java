package com.github.xandergos.terraindiffusionmc.weather.snow;

import com.github.xandergos.terraindiffusionmc.pipeline.FastNoiseLite;

/**
 * How the ground of a chunk lies for its snow: which way it faces (towards the equator and the sun, or away) and whether
 * it is a hollow or a crest, on a grid of points four blocks apart that neighbouring chunks share, so nothing steps at a
 * chunk's edge. Worked out once from the terrain (not from what stands on it) and kept with the chunk.
 */
public final class SnowLie {
    /** Points a side and blocks between them. */
    static final int SIDE = 5, GAP = 4;
    public static final int BYTES = 2 * SIDE * SIDE;
    /** Blocks either side for the slope, and out to the ground around for hollows and crests. */
    private static final int REACH = 6, AROUND = 11;
    private static final float TAN_REF = (float) Math.tan(Math.toRadians(SnowBand.REF_SLOPE_DEG));
    /** Height against the ground around, per block of distance, that makes a full hollow or crest. */
    private static final float FULL_HOLLOW = 0.10f;

    /** Ground height in blocks; NaN where unknown. */
    public interface Heights {
        float at(int x, int z);
    }

    /** Facing (-127..127, 127 the full slope towards the equator), then hollow (-127) .. crest (127). */
    final byte[] g;

    SnowLie(byte[] g) {
        this.g = g;
    }

    /** The lie of the chunk whose lowest corner is (x0, z0); {@code south}: in the southern hemisphere the sun is north. */
    static SnowLie of(Heights h, int x0, int z0, boolean south) {
        byte[] g = new byte[BYTES];
        for (int j = 0; j < SIDE; j++) row(g, j, h, x0, z0, south);
        return new SnowLie(g);
    }

    /** One of the {@link #SIDE} rows of {@link #of}. */
    static void row(byte[] g, int j, Heights h, int x0, int z0, boolean south) {
        for (int i = 0; i < SIDE; i++) {
            int x = x0 + i * GAP, z = z0 + j * GAP, at = j * SIDE + i;
            float c = h.at(x, z);
            if (Float.isNaN(c)) continue;
            float n = h.at(x, z - REACH), s = h.at(x, z + REACH);
            float rise = Float.isNaN(n) ? Float.isNaN(s) ? 0f : (c - s) / REACH
                    : Float.isNaN(s) ? (n - c) / REACH : (n - s) / (2f * REACH);   // uphill to the north: faces south
            g[at] = unit((south ? -rise : rise) / TAN_REF);
            float sum = 0f;
            int have = 0;
            for (int q = 0; q < 8; q++) {
                float a = h.at(x + RING[q][0], z + RING[q][1]);
                if (Float.isNaN(a)) continue;
                sum += a;
                have++;
            }
            if (have >= 6) g[SIDE * SIDE + at] = unit((c - sum / have) / (AROUND * FULL_HOLLOW));
        }
    }

    private static final int[][] RING = new int[8][];

    static {
        for (int q = 0; q < 8; q++) {
            double a = Math.PI * q / 4;
            RING[q] = new int[]{(int) Math.round(AROUND * Math.cos(a)), (int) Math.round(AROUND * Math.sin(a))};
        }
    }

    private static byte unit(float v) {
        return (byte) Math.round(127 * Math.max(-1f, Math.min(1f, v)));
    }

    private float at(int dx, int dz, int slot) {
        int i = dx / GAP, j = dz / GAP, at = slot + j * SIDE + i;
        float fx = (dx - i * GAP) / (float) GAP, fz = (dz - j * GAP) / (float) GAP;
        float a = g[at] + (g[at + 1] - g[at]) * fx, b = g[at + SIDE] + (g[at + SIDE + 1] - g[at + SIDE]) * fx;
        return (a + (b - a) * fz) / 127f;
    }

    /** Which way the ground faces at column (dx, dz) of the chunk: -1 a slope away from the sun .. 1 towards it. */
    public float sun(int dx, int dz) {
        return at(dx, dz, 0);
    }

    /** Blocks a drift is across, and a bough. */
    private static final float DRIFT_BLOCKS = 17f, BOUGH_BLOCKS = 9f;
    private static final FastNoiseLite DRIFT = noise(DRIFT_BLOCKS), BOUGH = noise(BOUGH_BLOCKS);

    private static FastNoiseLite noise(float blocks) {
        FastNoiseLite n = new FastNoiseLite(0x5E0F);
        n.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        n.SetFractalType(FastNoiseLite.FractalType.FBm);
        n.SetFractalOctaves(2);
        n.SetFrequency(1f / blocks);
        return n;
    }

    /**
     * The rank of world column (x, z), at (dx, dz) of the chunk, among those around: even in 0..1, low in hollows, high on
     * crests, with drifts a dozen blocks across and a little scatter.
     */
    public float rank(int x, int z, int dx, int dz) {
        float q = 0.72f * at(dx, dz, SIDE * SIDE) * 1.6f + 0.62f * DRIFT.at(x, z) / 0.33f
                + 0.07f * (scatter(x, z) * 2f - 1f) * 1.7f;
        return even(q);
    }

    /**
     * The rank of world column (x, z) among the crowns around: even in 0..1, alike over a bough. The first snow so whitens
     * whole boughs, and the last to lose it are whole boughs too.
     */
    static float bough(int x, int z) {
        return even(0.62f * BOUGH.at(x, z) / 0.33f + 0.07f * (scatter(x, z) * 2f - 1f) * 1.7f);
    }

    /** Even scatter 0..1 of single columns. */
    public static float scatter(int x, int z) {
        long h = x * 0x9E3779B97F4A7C15L ^ z * 0xC2B2AE3D27D4EB4FL;
        h = (h ^ h >>> 30) * 0xbf58476d1ce4e5b9L;
        h = (h ^ h >>> 27) * 0x94d049bb133111ebL;
        return ((h ^ h >>> 31) >>> 40) / (float) (1 << 24);
    }

    /** Share of flat ground whose drift and scatter lie below -2, -1.9 .. 0 (counted over four million columns). */
    private static final float[] BELOW = {0f, 0f, 0.0002f, 0.0014f, 0.0051f, 0.0126f, 0.0240f, 0.0398f, 0.0593f, 0.0822f,
            0.1084f, 0.1377f, 0.1704f, 0.2063f, 0.2450f, 0.2855f, 0.3273f, 0.3695f, 0.4121f, 0.4556f, 0.5f};

    /** The rank of a sum of drift, scatter and lie: even in 0..1 on flat ground. */
    private static float even(float q) {
        float f = (2f - Math.min(2f, Math.abs(q))) * 10f;
        int k = Math.min(19, (int) f);
        float below = BELOW[k] + (BELOW[k + 1] - BELOW[k]) * (f - k);
        return q <= 0f ? below : 1f - below;
    }
}
