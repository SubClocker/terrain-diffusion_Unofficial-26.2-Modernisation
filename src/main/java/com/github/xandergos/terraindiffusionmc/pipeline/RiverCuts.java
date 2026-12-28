package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.hydro.RiverRouter;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;

import java.util.Arrays;
import java.util.Map;

/**
 * How far rivers have cut into the smooth ground, on cells of 7.5 m: what {@link HillRelief} and {@link Talus} need to
 * know of the walls of a gorge, the banks of a stream and the water at their foot. The rivers are carved by
 * {@link RiverCarver} as on the blocks, on blocks of cells that are kept, so every place has one answer whichever
 * tile asks for it. Under water the ground is taken to lie at the water's surface.
 */
final class RiverCuts {
    private RiverCuts() {
    }

    /** Cells to a native pixel. */
    static final int PER = 4;
    /** Native pixels along a block, and cells. */
    private static final int B = 64, K = B * PER;
    /** Cells along a patch of a block. */
    private static final int Q = 16;

    /** Change of the ground (m, cuts below 0) and which cells are under a river's or a lake's water. */
    record Window(float[] cut, boolean[] wet) {
    }

    private record Key(long stamp, int bi, int bj) {
    }

    /** A block as it is kept: the change of the ground in patches, null where there is none, and which cells are under water, a bit each. */
    private record Block(float[][] cut, long[] wet) {
        long bytes() {
            if (cut == null) return 0;
            long patches = 0;
            for (float[] c : cut) if (c != null) patches++;
            return patches * (4 * Q * Q + 16) + 4L * cut.length + 8L * wet.length;
        }
    }

    private static final Block NONE = new Block(null, null);
    // (the 96 blocks of a view of 16 x 16 tiles, a third of each cut by rivers)
    private static final Map<Key, Block> BLOCKS = WorldCaches.kept(new ByteStore<>(26L << 20, Block::bytes));
    /** Nanoseconds spent and blocks carved, for the probes. */
    static final long[] TIMES = new long[2];

    /** The cells of rows a0.. and columns b0.. (cells of the world), h x w, or null: no river near. */
    static Window window(WorldPipeline p, RiverRouter rivers, int a0, int b0, int h, int w, long stamp) {
        if (rivers == null) return null;
        Window out = null;
        for (int bi = Math.floorDiv(a0, K); bi <= Math.floorDiv(a0 + h - 1, K); bi++) {
            for (int bj = Math.floorDiv(b0, K); bj <= Math.floorDiv(b0 + w - 1, K); bj++) {
                Block b = block(p, rivers, bi, bj, stamp);
                if (b == NONE) continue;
                if (out == null) out = new Window(new float[h * w], new boolean[h * w]);
                int r0 = Math.max(a0, bi * K), r1 = Math.min(a0 + h, bi * K + K);
                int c0 = Math.max(b0, bj * K), n = Math.min(b0 + w, bj * K + K) - c0;
                for (int r = r0; r < r1; r++) {
                    int y = r - bi * K, x = c0 - bj * K, to = (r - a0) * w + c0 - b0;
                    for (int c = 0; c < n; c++) out.wet[to + c] = (b.wet[y * K + x + c >> 6] >>> (y * K + x + c & 63) & 1L) != 0;
                    for (int c = 0; c < n; ) {
                        int run = Math.min(n - c, Q - (x + c) % Q);
                        float[] patch = b.cut[y / Q * (K / Q) + (x + c) / Q];
                        if (patch != null) System.arraycopy(patch, y % Q * Q + (x + c) % Q, out.cut, to + c, run);
                        c += run;
                    }
                }
            }
        }
        return out;
    }

    /** The change of the ground (m) at the centres of cells of which {@code per} go to a native pixel, or null: no river near. */
    static float[] cut(WorldPipeline p, RiverRouter rivers, int r0, int c0, int h, int w, int per, long stamp) {
        if (rivers == null) return null;
        if (per == PER) {
            Window at = window(p, rivers, r0, c0, h, w, stamp);
            return at == null ? null : at.cut;
        }
        double g = PER / (double) per;
        int a0 = (int) Math.floor((r0 + 0.5) * g - 0.5), b0 = (int) Math.floor((c0 + 0.5) * g - 0.5);
        int ch = (int) Math.floor((r0 + h - 0.5) * g - 0.5) + 2 - a0, cw = (int) Math.floor((c0 + w - 0.5) * g - 0.5) + 2 - b0;
        Window at = window(p, rivers, a0, b0, ch, cw, stamp);
        if (at == null) return null;
        float[] out = new float[h * w];
        for (int r = 0; r < h; r++) {
            double u = (r0 + r + 0.5) * g - 0.5 - a0;
            int a = (int) u;
            float t = (float) (u - a);
            for (int c = 0; c < w; c++) {
                double v = (c0 + c + 0.5) * g - 0.5 - b0;
                int b = (int) v, o = a * cw + b;
                float s = (float) (v - b);
                out[r * w + c] = (1 - t) * ((1 - s) * at.cut[o] + s * at.cut[o + 1]) + t * ((1 - s) * at.cut[o + cw] + s * at.cut[o + cw + 1]);
            }
        }
        return out;
    }

    private static Block block(WorldPipeline p, RiverRouter rivers, int bi, int bj, long stamp) {
        Key key = new Key(stamp, bi, bj);
        synchronized (BLOCKS) {
            Block b = BLOCKS.get(key);
            if (b != null) return b;
        }
        long t0 = System.nanoTime();
        int pad = 2, n = B + 2 * pad;
        float[] e = p.get(bi * B - pad, bj * B - pad, bi * B - pad + n, bj * B - pad + n, false)[0];
        float[][] nat = new float[n][];
        for (int r = 0; r < n; r++) nat[r] = Arrays.copyOfRange(e, r * n, r * n + n);
        float[][] up = LaplacianUtils.bicubicResize(nat, n * PER, n * PER);
        float[] z = new float[K * K];
        for (int r = 0; r < K; r++) System.arraycopy(up[r + pad * PER], pad * PER, z, r * K, K);
        float[] cut = z.clone();
        // (with the rapids the tiles have, so that the slopes come down to the river as it is)
        RiverCarver.Result water = RiverCarver.carve(cut, K, K, bi * K, bj * K, PER, rivers::cell,
                WorldPipelineModelConfig.nativeResolution() / WorldScaleManager.getCurrentScale());
        long[] wet = new long[K * K / 64];
        boolean any = false;
        for (int q = 0; q < cut.length; q++) {
            boolean under = water != null && water.water()[q] != RiverCarver.NO_WATER;
            if (under) {
                wet[q >> 6] |= 1L << (q & 63);
                cut[q] = Math.max(cut[q], water.water()[q]);
            }
            cut[q] -= z[q];
            any |= under || Math.abs(cut[q]) > 0.05f;
        }
        Block out = any ? new Block(patches(cut), wet) : NONE;
        TIMES[0] += System.nanoTime() - t0;
        TIMES[1]++;
        synchronized (BLOCKS) {
            BLOCKS.put(key, out);
        }
        return out;
    }

    /** The change of a block's ground in patches of Q x Q cells, null where it is none: most of a block no river cuts. */
    private static float[][] patches(float[] cut) {
        float[][] out = new float[K / Q * (K / Q)][];
        for (int q = 0; q < cut.length; q++) {
            if (Float.floatToRawIntBits(cut[q]) == 0) continue;
            int y = q / K, x = q % K, k = y / Q * (K / Q) + x / Q;
            if (out[k] == null) out[k] = new float[Q * Q];
            out[k][y % Q * Q + x % Q] = cut[q];
        }
        return out;
    }
}
