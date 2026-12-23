package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.hydro.RiverRouter;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;

import java.util.Arrays;
import java.util.LinkedHashMap;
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

    /** Change of the ground (m, cuts below 0) and which cells are under a river's or a lake's water. */
    record Window(float[] cut, boolean[] wet) {
    }

    private record Key(long stamp, int bi, int bj) {
    }

    private static final Window NONE = new Window(null, null);
    private static final Map<Key, Window> BLOCKS = WorldCaches.kept(new LinkedHashMap<Key, Window>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Key, Window> e) {
            return size() > 32;
        }
    });
    /** Nanoseconds spent and blocks carved, for the probes. */
    static final long[] TIMES = new long[2];

    /** The cells of rows a0.. and columns b0.. (cells of the world), h x w, or null: no river near. */
    static Window window(WorldPipeline p, RiverRouter rivers, int a0, int b0, int h, int w, long stamp) {
        if (rivers == null) return null;
        Window out = null;
        for (int bi = Math.floorDiv(a0, K); bi <= Math.floorDiv(a0 + h - 1, K); bi++) {
            for (int bj = Math.floorDiv(b0, K); bj <= Math.floorDiv(b0 + w - 1, K); bj++) {
                Window b = block(p, rivers, bi, bj, stamp);
                if (b == NONE) continue;
                if (out == null) out = new Window(new float[h * w], new boolean[h * w]);
                int r0 = Math.max(a0, bi * K), r1 = Math.min(a0 + h, bi * K + K);
                int c0 = Math.max(b0, bj * K), n = Math.min(b0 + w, bj * K + K) - c0;
                for (int r = r0; r < r1; r++) {
                    int from = (r - bi * K) * K + c0 - bj * K, to = (r - a0) * w + c0 - b0;
                    System.arraycopy(b.cut, from, out.cut, to, n);
                    System.arraycopy(b.wet, from, out.wet, to, n);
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

    private static Window block(WorldPipeline p, RiverRouter rivers, int bi, int bj, long stamp) {
        Key key = new Key(stamp, bi, bj);
        synchronized (BLOCKS) {
            Window b = BLOCKS.get(key);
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
        boolean[] wet = new boolean[K * K];
        boolean any = false;
        for (int q = 0; q < cut.length; q++) {
            if (water != null && water.water()[q] != RiverCarver.NO_WATER) {
                wet[q] = true;
                cut[q] = Math.max(cut[q], water.water()[q]);
            }
            cut[q] -= z[q];
            any |= wet[q] || Math.abs(cut[q]) > 0.05f;
        }
        Window out = any ? new Window(cut, wet) : NONE;
        TIMES[0] += System.nanoTime() - t0;
        TIMES[1]++;
        synchronized (BLOCKS) {
            BLOCKS.put(key, out);
        }
        return out;
    }
}
